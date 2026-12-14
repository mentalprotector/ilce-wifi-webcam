package ilce.qualitylab;

import android.os.Bundle;
import android.view.*;
import java.util.concurrent.*;
import java.net.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicInteger;
import com.sony.scalar.hardware.CameraSequence;
import com.sony.scalar.hardware.CameraEx;

/**
 * Test-only loopback host. Calls the actual Probe lifecycle, pair request handler,
 * preview pump, multipart writer, mode switch and cleanup. No Android/Wi-Fi emulator.
 */
public final class HostProbe {
  public static void main(String[] args)throws Exception{
    final Probe p=new Probe();
    final ServerSocket stub=new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"));
    final AtomicInteger failures=new AtomicInteger();
    final ExecutorService work=Executors.newFixedThreadPool(4);
    p.ui.sync(new Runnable(){public void run(){
      p.onCreate(new Bundle());p.surfaceCreated(new SurfaceHolder());p.onResume();
      p.cameraIp="Fixture";p.onKeyUp(KeyEvent.KEYCODE_MENU,new KeyEvent());p.onKeyUp(KeyEvent.KEYCODE_DPAD_CENTER,new KeyEvent());
    }});
    Thread listener=new Thread(new Runnable(){public void run(){
      try{
        while(!stub.isClosed()){
          final Socket sock=stub.accept();p.clients.add(sock);
          work.execute(new Runnable(){public void run(){
            try { p.handle(sock,p.pairing,p.session); }
            catch(SocketException closedByClient){}
            catch(EOFException end){}
            catch(Throwable failure){failures.incrementAndGet();}
            finally {p.clients.remove(sock);try{sock.close();}catch(IOException ignored){}}
          }});
        }
      }catch(IOException e){if(!stub.isClosed())failures.incrementAndGet();}
    }});
    listener.start();
    // Exchanged with the test process via an anonymous pipe; never printed in reports.
    System.out.println(stub.getLocalPort()+" "+p.pairing.display().code);
    System.out.flush();
    BufferedReader input=new BufferedReader(new InputStreamReader(System.in,"US-ASCII"));
    while(true){
      String task=input.readLine();
      if(task==null||"end".equals(task))break;
      if("state".equals(task)){
        p.ui.sync(new Runnable(){public void run(){}});
        System.out.println("live="+(p.capture!=null?1:0)+" awake="+(p.sleepSuppressed?1:0)+" grabs="+CameraSequence.counter);
        System.out.flush();
      }
    }
    stub.close();listener.join(3000);
    p.ui.sync(new Runnable(){public void run(){p.onPause();}});
    work.shutdown();work.awaitTermination(6,TimeUnit.SECONDS);
    p.ui.shutdown();
    int created=CameraSequence.created.get(),released=CameraSequence.released.get();
    int opened=CameraSequence.openCount.get(),closed=CameraSequence.closedCount.get();
    boolean lifecycle=p.capture==null&&!p.sleepSuppressed&&p.getWindow().flags==0&&
      p.clients.isEmpty()&&p.cameraEx==null&&android.hardware.Camera.previews==0;
    boolean ok=created>0&&created==released&&opened==closed&&failures.get()==0&&lifecycle;
    System.out.println("ok="+(ok?1:0)+" created="+created+" released="+released+
        " opened="+opened+" closed="+closed+" reopens="+CameraEx.switched+
        " failures="+failures.get()+" paused_clean="+(lifecycle?1:0));
    System.out.flush();
    if(!ok)System.exit(1);
  }
}
