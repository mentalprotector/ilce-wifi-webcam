package ilce.qualitylab;

import java.io.*;
import java.util.Arrays;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** All frames are locally generated; no camera, phone or LAN required. */
public final class PipelineTest {
  static int checks;
  static void check(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}
  static final class Clock implements LocalPairing.Clock {
    volatile long value=1000;
    public long now(){return value;}
  }
  static final class Out extends ByteArrayOutputStream {
    int writes;
    public void write(byte[] b,int off,int n){writes++;super.write(b,off,n);}
  }
  static byte[] testJpeg()throws Exception{
    BufferedImage image=new BufferedImage(1024,768,BufferedImage.TYPE_INT_RGB);
    for(int y=0;y<768;y++)for(int x=0;x<1024;x++)image.setRGB(x,y,((x*3&255)<<16)|((y*5&255)<<8)|((x^y)&255));
    ByteArrayOutputStream buf=new ByteArrayOutputStream();
    ImageIO.write(image,"jpg",buf);
    return buf.toByteArray();
  }
  static void padded()throws Exception{
    byte[] jpeg=testJpeg();
    FrameStream.Slot slot=new FrameStream.Slot();
    int start=FrameStream.RESERVE;
    for(int pad:new int[]{0,1,59,75,84,115,126,127,128,255,510}){
      System.arraycopy(jpeg,0,slot.packet,start,jpeg.length);
      Arrays.fill(slot.packet,start+jpeg.length,start+jpeg.length+pad,(byte)23);
      if(pad>4){slot.packet[start+jpeg.length+2]=(byte)255;slot.packet[start+jpeg.length+3]=(byte)217;}
      check(Jpeg.inspect(slot,jpeg.length+pad),"ignored valid JPEG");
      check(slot.width==1024&&slot.height==768&&slot.length==jpeg.length&&slot.padding==pad,"bad dimensions/pad cut");
    }
    check(!Jpeg.inspect(slot,jpeg.length-2),"missing EOI accepted");
    check(!Jpeg.inspect(slot,-1)&&!Jpeg.inspect(slot,FrameStream.MAX_JPEG+1),"unsafe size");
    Arrays.fill(slot.packet,start+jpeg.length,start+jpeg.length+511,(byte)0);
    check(!Jpeg.inspect(slot,jpeg.length+511),"excessive padding");
    slot.packet[start]=0;
    check(!Jpeg.inspect(slot,jpeg.length),"bad SOI");
    // Early EOI embedded in a legal APP segment must not truncate the payload.
    byte[] shortImage={-1,-40,-1,-31,0,5,-1,-39,7,-1,-64,0,11,8,0,1,0,1,1,1,17,0,-1,-38,0,8,1,1,0,0,63,0,44,-1,-39};
    System.arraycopy(shortImage,0,slot.packet,start,shortImage.length);
    check(Jpeg.inspect(slot,shortImage.length)&&slot.length==shortImage.length,"APP marker mistaken for EOI");
    slot.packet[start+4]=127;
    check(!Jpeg.inspect(slot,shortImage.length),"invalid segment length");
    java.util.Random fuzz=new java.util.Random(748);
    for(int t=0;t<5000;t++){
      int len=fuzz.nextInt(1024);
      for(int i=0;i<len;i++)slot.packet[start+i]=(byte)fuzz.nextInt(256);
      slot.packet[start]=(byte)255;slot.packet[start+1]=(byte)216;
      Jpeg.inspect(slot,len);
    }
    System.out.println("PASS: JPEG header, Sony padding 0–510, malformed lengths, 5,000 deterministic fuzz inputs");
  }
  static void publish(FrameStream stream,int tag,int size,long now)throws Exception{
    FrameStream.Slot slot=stream.reserve();
    slot.length=size;slot.width=1024;slot.height=768;
    Arrays.fill(slot.packet,FrameStream.RESERVE,FrameStream.RESERVE+size,(byte)tag);
    if(!stream.publish(slot,now,5))throw new AssertionError("not published");
  }
  static void wireAndLeases()throws Exception{
    Clock clock=new Clock();
    FrameStream stream=new FrameStream(Profiles.DEFAULT,clock);
    FrameStream.Slot empty=stream.reserve();stream.reject(empty,true);
    FrameStream.Slot bad=stream.reserve();stream.reject(bad,false);
    byte[] jpeg=testJpeg();
    FrameStream.Slot a=stream.reserve();
    System.arraycopy(jpeg,0,a.packet,FrameStream.RESERVE,jpeg.length);
    check(Jpeg.inspect(a,jpeg.length),"wire JPEG");
    clock.value+=20;
    stream.publish(a,stream.relativeNow(),5);
    FrameStream.Slot first=stream.take(0,0);
    byte[] stable=Arrays.copyOfRange(first.packet,FrameStream.RESERVE,FrameStream.RESERVE+first.length);
    for(int i=2;i<=45;i++)publish(stream,i,45000,i*50);
    check(first.seq==1&&Arrays.equals(stable,Arrays.copyOfRange(first.packet,FrameStream.RESERVE,FrameStream.RESERVE+first.length)),
          "slow writer saw torn data");
    check(first.empty==1&&first.bad==1,"capture counters should be attached to payload");
    Out out=new Out();clock.value+=14;
    stream.write(out,first,19);
    byte[] part=out.toByteArray();
    int n=part.length-jpeg.length-2;
    String headers=new String(part,0,n,"US-ASCII");
    check(n>0&&n<=FrameStream.RESERVE&&out.writes==1,"expected one contiguous write");
    check(headers.startsWith("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "+jpeg.length+"\r\n"),"invalid MIME prefix");
    check(headers.endsWith("X-ILCE-Mode: balanced\r\n\r\n")&&headers.split("\r\n").length<16,"reader header limit");
    check(headers.contains("X-ILCE-Seq: 1\r\n")&&headers.contains("X-ILCE-Capture-Ms: 20\r\n")
      &&headers.contains("X-ILCE-Age-Ms: 14\r\n")&&headers.contains("X-ILCE-Prev-Write-Ms: 19\r\n"),"wrong timing fields");
    check(Arrays.equals(jpeg,Arrays.copyOfRange(part,n,n+jpeg.length)),"JPEG recompressed or modified");
    check(part[part.length-1]==10&&part[part.length-2]==13,"missing part CRLF");
    check(ImageIO.read(new ByteArrayInputStream(part,n,jpeg.length)).getWidth()==1024,"host cannot decode");
    stream.sent(first,1);stream.release(first);
    FrameStream.Slot last=stream.take(1,0);
    check(last.seq==45,"waiting frame skipped or stale");
    stream.sent(last,3);stream.release(last);
    check(stream.stats().contains("skipped=43"),"incorrect loss accounting");
    check(stream.take(45,0)==null,"duplicate delivery");
    stream.close();
    check(stream.take(0,0)==null&&stream.reserve()==null,"retained frame after close");

    // Structural upper bound for numeric header growth. No allocations on normal writes.
    FrameStream huge=new FrameStream(Profiles.byName("adaptive"),clock);
    FrameStream.Slot h=huge.reserve();h.width=1;h.height=1;h.length=FrameStream.MAX_JPEG;
    huge.publish(h,0,Long.MAX_VALUE);
    h.seq=h.bad=h.empty=h.captureMs=Long.MAX_VALUE;
    huge.write(new ByteArrayOutputStream(),h,Long.MAX_VALUE);
    System.out.println("PASS: atomic slot/sequence, single-write multipart, host decode, overloaded latest-only, bounded headers");
  }
  static void concurrent()throws Exception{
    final FrameStream pipe=new FrameStream(Profiles.DEFAULT,new Clock());
    final int last=15000;
    final AtomicReference<Throwable> error=new AtomicReference<Throwable>();
    final CountDownLatch start=new CountDownLatch(1);
    Thread producer=new Thread(new Runnable(){public void run(){
      try{
        start.await();
        for(int i=1;i<=last;i++){
          publish(pipe,i,39000+(i%11)*64,i*50L);
          if((i%8)==0)Thread.yield();
        }
      }catch(Throwable e){error.set(e);pipe.close();}
    }});
    Thread consumer=new Thread(new Runnable(){public void run(){
      try{
        start.await();long seen=0;
        while(seen<last){
          FrameStream.Slot got=pipe.take(seen,500);
          if(got==null)throw new AssertionError("unexpected close");
          if(got.seq<=seen)throw new AssertionError("nonmonotonic sequence");
          seen=got.seq;Thread.yield();
          for(int i=0;i<got.length;i+=257){
            if(got.packet[i+FrameStream.RESERVE]!=(byte)seen)throw new AssertionError("torn leased payload");
          }
          pipe.sent(got,3);pipe.release(got);
        }
      }catch(Throwable e){error.set(e);pipe.close();}
    }});
    producer.start();consumer.start();start.countDown();
    producer.join(8000);consumer.join(8000);pipe.close();
    check(!producer.isAlive()&&!consumer.isAlive(),"pool race deadlock");
    if(error.get()!=null)throw new AssertionError(error.get());
    System.out.println("PASS: 15,000 concurrent frame publications with slow lease reader; no torn payload");
  }
  static void cadence()throws Exception{
    for(int fps:new int[]{15,18,20,24,25,30}){
      CapturePacer p=new CapturePacer();
      long t=9313371;
      for(int i=0;i<600;i++){
        long next=p.after(t,t+5,fps,false);
        check(next-t>=1000/fps&&next-t<=1000/fps+1,"period drift");
        t=next;
      }
      check(Math.abs(t-9313371-600000/fps)<=2,"absolute phase drift");
      long afterStall=p.after(t,t+92,fps,false);
      check(afterStall==t+94,"late capture got an extra blank interval");
    }
    CapturePacer p=new CapturePacer();
    long t=p.after(100,101,20,true);
    check(t==109,"empty retry");
    check(p.after(t,t+1,20,true)==150,"empty retry changed phase");
    check(p.after(150,152,20,true)==200,"unbounded retry loop");
    Clock c=new Clock();FrameStream s=new FrameStream(Profiles.byName("adaptive"),c);
    int tag=0;
    for(int i=0;i<120;i++){
      c.value+=100;publish(s,++tag,10,i*100);FrameStream.Slot slot=s.take(tag-1,0);
      s.sent(slot,90);s.release(slot);
    }
    check(s.fps()==15,"adaptive did not back off or exceeded floor");
    for(int i=0;i<1000;i++){
      c.value+=50;publish(s,++tag,10,i*50);FrameStream.Slot slot=s.take(tag-1,0);
      s.sent(slot,2);s.release(slot);
    }
    check(s.fps()==24,"adaptive recovery");
    FrameStream high=new FrameStream(Profiles.byName("boost"),c);
    publish(high,1,200,0);FrameStream.Slot highSlot=high.take(0,0);
    high.sent(highSlot,1001);high.release(highSlot);
    check(high.pressureStopped()&&!high.active(),"high mode did not cut off sustained write");
    high=new FrameStream(Profiles.byName("high"),c);
    for(int j=0;j<20&&high.active();j++){
      c.value+=100;publish(high,j,200,j*100);publish(high,j+1,200,j*100+10);
      highSlot=high.take(2*j,0);high.sent(highSlot,4);high.release(highSlot);
    }
    check(high.pressureStopped()&&!high.active(),"high mode did not cut off sustained skipped frames");
    System.out.println("PASS: 3,600 cadence intervals, bounded empty retry, stall recovery, adaptive 24 → 15 → 24");
  }
  static void profiles(){
    java.util.HashSet<String> names=new java.util.HashSet<String>();
    for(Profiles.Mode p:Profiles.ALL){
      check(names.add(p.name)&&Profiles.byName(p.name)==p,"ambiguous profile");
      check(p.name.matches("[a-z0-9]{1,15}"),"unsafe mode token");
      check(p.fps>=15&&p.fps<=24&&p.cap>=40&&p.cap<=64,"unbounded payload");
      check(p.w<=1024||p.sourceOnly,"untested wide stream");
    }
    check(Profiles.byName("../other")==null&&Profiles.byName("")==null,"open profile selector");
    System.out.println("PASS: closed list of "+names.size()+" named profiles; unknown modes rejected");
  }
  public static void main(String[] args)throws Exception{
    profiles();padded();wireAndLeases();concurrent();cadence();
    for(int size:new int[]{40,48,56,64}){
      LinkPattern q=new LinkPattern(size,16384);q.mark(49,2450,27);
      java.nio.ByteBuffer h=java.nio.ByteBuffer.wrap(q.packet);
      check(h.getInt()==0x494c4331 && h.getInt()==49 && h.getInt()==2450 && h.getInt()==27
          &&h.getInt()==size*1024&&h.getInt()==16384,"synthetic header");
      check(q.packet.length==size*1024&&LinkPattern.kib(""+size)==size,"synthetic control size");
    }
    check(LinkPattern.kib("0")==0&&LinkPattern.kib("65")==0&&LinkPattern.kib("40/xx")==0,"unbounded link control rejected");
    System.out.println("PASS: "+checks+" assertions");
  }
}
