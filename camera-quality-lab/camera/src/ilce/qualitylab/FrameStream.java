package ilce.qualitylab;

import java.io.OutputStream;
import java.io.IOException;

/**
 * One UI producer, one socket consumer. Three fixed slabs: the producer can
 * acquire a slot even while a blocked consumer owns an older one. The mailbox
 * only holds the most recent complete frame. No unbounded queue and no per-
 * frame byte[] ship through the GC. A stream is never reused across clients.
 */
final class FrameStream {
  static final int MAX_JPEG=192*1024;
  static final int RESERVE=544;
  static final class Slot {
    final byte[] packet=new byte[RESERVE+MAX_JPEG+2];
    int length,padding,width,height;
    long seq,captureMs,grabMs,empty,bad;
    int target;
  }
  final Profiles.Mode mode;
  final LocalPairing.Clock clock;
  final long epoch;
  private final Slot[] pool={new Slot(),new Slot(),new Slot()};
  private Slot producer, latest, reader;
  private long frames, firstMs, lastMs, bytes, empty, bad, sumGrab, maxGrab;
  private long delivered, skipped, lastSeq;
  private int actualW,actualH, socketBuffer;
  private volatile boolean closed,pressureStop;
  private volatile int target;
  private long windowStart, windowSent, windowLost, windowSlow;
  private long windowWrite;

  FrameStream(Profiles.Mode mode, LocalPairing.Clock clock) {
    this.mode=mode; this.clock=clock; target=mode.fps;
    epoch=clock.now(); windowStart=epoch;
  }
  long relativeNow(){return Math.max(0,clock.now()-epoch);}
  boolean active(){return !closed;}
  boolean pressureStopped(){return pressureStop;}
  int fps(){return target;}
  synchronized void setSocketBuffer(int actual){socketBuffer=actual;}
  synchronized Slot reserve(){
    if(closed)return null;
    if(producer!=null)throw new IllegalStateException("Writer already active");
    for(Slot slot:pool){
      if(slot!=latest&&slot!=reader){producer=slot;return slot;}
    }
    throw new IllegalStateException("No free frame slab");
  }
  synchronized void reject(Slot slot, boolean noBuffer){
    if(slot!=producer)throw new IllegalStateException("Unexpected rejected slot");
    producer=null;
    if(closed)return;
    if(noBuffer)empty++;else bad++;
  }
  /** This must be the same slot that was filled and checked by the producer. */
  synchronized boolean publish(Slot slot,long captureMs,long grabMs) {
    if(slot!=producer)throw new IllegalStateException("Unexpected published slot");
    producer=null;
    if(closed)return false;
    if(slot.length<4||slot.length>MAX_JPEG||slot.width<=0||slot.height<=0||
       (frames>0&&(slot.width!=actualW||slot.height!=actualH))){
      bad++;return false;
    }
    slot.seq=++frames;
    slot.captureMs=captureMs;slot.grabMs=grabMs;slot.empty=empty;slot.bad=bad;
    slot.target=target;
    if(frames==1){firstMs=captureMs;actualW=slot.width;actualH=slot.height;}
    lastMs=captureMs;bytes+=slot.length;sumGrab+=grabMs;maxGrab=Math.max(grabMs,maxGrab);
    latest=slot;notifyAll();return true;
  }
  synchronized Slot take(long seen, long timeoutMs)throws InterruptedException{
    if(reader!=null)throw new IllegalStateException("Unreleased frame");
    long until=clock.now()+timeoutMs;
    while(!closed&&(latest==null||latest.seq<=seen)){
      long left=until-clock.now();
      if(left<=0)return null;
      wait(left);
    }
    return closed?null:(reader=latest);
  }
  synchronized void release(Slot slot){
    if(slot==null||slot!=reader)throw new IllegalStateException("Unknown frame lease");
    reader=null;
  }
  /** Only a signal of socket/consumer pressure. Never interpreted as an acknowledgement. */
  synchronized void sent(Slot slot,long writeMs) {
    if(slot!=reader||slot.seq<=lastSeq)throw new IllegalStateException("Stale completion");
    long loss=slot.seq-lastSeq-1;
    skipped+=loss;delivered++;lastSeq=slot.seq;
    boolean high="boost".equals(mode.name)||"high".equals(mode.name);
    if((!mode.adaptive&&!high)||closed)return;
    if(high&&writeMs>1000){pressureStop=true;close();return;}
    windowLost+=loss;windowSent++;windowWrite+=writeMs;
    if(writeMs*target>1300)windowSlow++;
    long now=clock.now();
    if(now-windowStart<(high?1500:1000))return;
    if(high){
      if(windowLost*5>windowSent+windowLost || windowSlow*2>=windowSent){
        // No covert fallback: terminate the high-rate trial on sustained pressure.
        pressureStop=true;close();
      }
    }else if(windowLost*10>windowSent+windowLost || windowSlow*5>=windowSent) {
      // Only back off on observed pressure. Cap each change rather than chasing
      // individual spikes. A slow sensor alone is not network congestion.
      int delivered=(int)((windowSent*1000+(now-windowStart)/2)/(now-windowStart));
      target=Math.max(15,Math.max(target-3,Math.min(target-1,delivered)));
    }else if(windowLost==0 && windowSlow*12<windowSent && windowWrite*target<950*windowSent){
      target=Math.min(mode.fps,target+(windowWrite*target<800*windowSent?2:1));
    }
    windowWrite=0;
    windowStart=now;windowSent=windowLost=windowSlow=0;
  }
  synchronized void close(){closed=true;latest=null;notifyAll();}
  synchronized String stats(){
    return "frames="+frames+" first_ms="+firstMs+" last_ms="+lastMs+
      " bytes="+bytes+" width="+actualW+" height="+actualH+" empty="+empty+
      " bad="+bad+" sum_grab_ms="+sumGrab+" max_grab_ms="+maxGrab+
      " sent="+delivered+" skipped="+skipped+" target="+target+
      " sndbuf="+socketBuffer;
  }

  /** Writes **one** contiguous multipart part using the slab's spare prefix/suffix. */
  void write(OutputStream out, Slot slot,long previousWrite)throws IOException{
    final byte[] data=slot.packet;
    int p=ascii(data,0,"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ");
    p=digit(data,p,slot.length);
    p=field(data,p,"\r\nX-ILCE-Seq: ",slot.seq);
    p=field(data,p,"\r\nX-ILCE-Capture-Ms: ",slot.captureMs);
    p=field(data,p,"\r\nX-ILCE-Grab-Ms: ",slot.grabMs);
    p=field(data,p,"\r\nX-ILCE-Age-Ms: ",Math.max(0,relativeNow()-slot.captureMs));
    p=field(data,p,"\r\nX-ILCE-Prev-Write-Ms: ",previousWrite);
    p=field(data,p,"\r\nX-ILCE-Empty: ",slot.empty);
    p=field(data,p,"\r\nX-ILCE-Bad: ",slot.bad);
    p=field(data,p,"\r\nX-ILCE-Target-Fps: ",slot.target);
    p=field(data,p,"\r\nX-ILCE-Pad: ",slot.padding);
    p=field(data,p,"\r\nX-ILCE-Sndbuf: ",socketBuffer);
    p=ascii(data,p,"\r\nX-ILCE-Mode: ");
    p=ascii(data,p,mode.name);
    p=ascii(data,p,"\r\n\r\n");
    System.arraycopy(data,0,data,RESERVE-p,p);
    data[RESERVE+slot.length]=13;data[RESERVE+slot.length+1]=10;
    out.write(data,RESERVE-p,p+slot.length+2);
    out.flush();
  }
  private static int field(byte[] out,int p,String key,long value)throws IOException{
    return digit(out,ascii(out,p,key),value);
  }
  private static int ascii(byte[] out,int p,String s)throws IOException{
    if(s.length()>RESERVE-p)throw new IOException("Header overflow");
    for(int i=0;i<s.length();i++)out[p++]=(byte)s.charAt(i);
    return p;
  }
  private static int digit(byte[] out,int p,long value)throws IOException{
    if(value<0)throw new IOException("Invalid telemetry");
    int first=p;
    do{
      if(p==RESERVE)throw new IOException("Header overflow");
      out[p++]=(byte)(48+value%10);value/=10;
    }while(value!=0);
    for(int i=first,j=p-1;i<j;i++,j--){
      byte t=out[i];out[i]=out[j];out[j]=t;
    }
    return p;
  }
}
