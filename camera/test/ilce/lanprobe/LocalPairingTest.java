package ilce.lanprobe;

import java.io.ByteArrayInputStream;
import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public final class LocalPairingTest {
  private static final String TOKEN="0123456789abcdef0123456789abcdef";
  private static final String OTHER="fedcba9876543210fedcba9876543210";
  private static final FakeClock time=new FakeClock();
  private static final class FakeClock implements LocalPairing.Clock {
    long v=10000;
    public long now(){return v;}
  }
  private static final class Predictable extends SecureRandom {
    private static final long serialVersionUID=1L;
    public int nextInt(int n){return 1234;}
  }
  private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
  private static LocalPairing.Reply request(LocalPairing p,String headers,String data)throws Exception {
    ByteArrayInputStream in=new ByteArrayInputStream((headers+"\r\n\r\n"+data).getBytes("US-ASCII"));
    return p.pair(LocalPairing.readRequest(in),in);
  }
  private static final String BASE="POST /pair HTTP/1.1\r\nHost: 192.168.10.5:8080\r\n"+
    "Content-Type: application/x-www-form-urlencoded; charset=UTF-8\r\nContent-Length: 11";
  private static LocalPairing.Reply pin(LocalPairing p,String v)throws Exception{return request(p,BASE,"code="+v);}
  private static boolean status(LocalPairing.Reply r,int code){return r.status.startsWith(code+" ");}
  public static void main(String[] args)throws Exception {
    LocalPairing p=new LocalPairing(TOKEN,new Predictable(),time);
    check(status(pin(p,"001234"),403),"closed pairing");
    p.open();
    check("001234".equals(p.display().code)&&p.display().seconds==90,"code and TTL, leading zeros");
    check(status(request(p,"GET /pair HTTP/1.1",""),405),"POST only");
    check(status(request(p,BASE.replace("application/x-www-form-urlencoded","application/json"),"code=001234"),415),"form only");
    check(status(request(p,BASE.replace("Length: 11","Length: 999"),"code=001234"),400),"bounded body");
    check(status(request(p,BASE+"\r\nTransfer-Encoding: chunked","code=001234"),400),"no ambiguous transfer length");
    check(status(request(p,BASE,"code=001"),400),"truncated body");
    check(status(pin(p,"0012xx"),400),"strict six digits");
    try{request(p,BASE+"\r\nContent-Length: 11","code=001234");throw new AssertionError("duplicate length accepted");}
    catch(LocalPairing.BadRequest duplicate){}
    for(int i=0;i<4;i++){LocalPairing.Reply r=pin(p,"400400");check(status(r,403)&&!r.body.contains(TOKEN),"bad code");}
    check(status(pin(p,"400400"),429)&&p.display().locked,"effective rate limit");
    check(status(pin(p,"001234"),429),"valid guess cannot bypass lock");
    p.open();
    time.v+=90000;
    check(p.display().code==null&&status(pin(p,"001234"),403),"PIN expires exactly at deadline");
    p.open();
    LocalPairing.Reply valid=pin(p,"001234");
    check(status(valid,200)&&valid.body.equals("/"+TOKEN+"/mjpeg"),"wire contract and actual stream path");
    check(p.display().paired&&p.display().code==null&&status(pin(p,"001234"),403),"one time code");
    p.open();
    check(pin(p,"001234").body.equals(valid.body),"explicit pairing grants existing token");
    p.replaceToken(OTHER);
    check(p.root().equals("/"+OTHER)&&status(pin(p,"001234"),403),"reset revokes old endpoint and clears code");
    p.open();
    final CountDownLatch start=new CountDownLatch(1);
    final AtomicInteger wins=new AtomicInteger(),trials=new AtomicInteger();
    final LocalPairing same=p;
    Thread[] workers=new Thread[2];
    for(int i=0;i<workers.length;i++){
      workers[i]=new Thread(new Runnable(){public void run(){try{
        start.await();LocalPairing.Reply rr=pin(same,"001234");
        if(status(rr,200)&&rr.body.equals("/"+OTHER+"/mjpeg"))wins.incrementAndGet();
        trials.incrementAndGet();
      }catch(Exception e){throw new AssertionError(e);}}});
      workers[i].start();
    }
    start.countDown();
    for(Thread w:workers)w.join();
    check(trials.get()==2&&wins.get()==1,"concurrent replay rejected");
    p.close();p.open();
    check(p.display().code==null&&status(pin(p,"001234"),403),"stopped server cannot pair");
    check(LocalPairing.isToken(LocalPairing.freshToken(new SecureRandom())),"128-bit path shape");
    System.out.println("PASS: closed/expired; content/size/parser; locked; success/replay; reset/concurrency");
  }
}
