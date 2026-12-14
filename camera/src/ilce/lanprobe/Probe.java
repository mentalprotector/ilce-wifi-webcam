package ilce.lanprobe;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.hardware.Camera;
import android.net.wifi.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.ByteBuffer;
import android.util.Log;
import java.security.SecureRandom;
import java.util.Locale;

public final class Probe extends Activity implements SurfaceHolder.Callback {
  final Handler ui=new Handler();
  final Object frameLock=new Object();
  static final String SONY="com.sony.scalar.hardware.";
  TextView panel;
  SurfaceHolder surface;
  WifiManager wifi;
  Camera camera;
  Object cameraEx,sequence;
  Method grab;
  boolean enabledWifi;
  volatile boolean active, streaming;
  volatile long session;
  volatile ServerSocket server;
  final java.util.Set<Socket> clients=java.util.Collections.synchronizedSet(new java.util.HashSet<Socket>());
  final java.util.concurrent.Semaphore limit=new java.util.concurrent.Semaphore(4);
  final java.util.concurrent.atomic.AtomicBoolean busy=new java.util.concurrent.atomic.AtomicBoolean();
  volatile Socket liveClient;
  volatile long writingSince=0, lastClientAt=0;
  boolean noSleep;
  volatile String preset="Balanced";

  volatile LocalPairing pairing;
  final SecureRandom pairingRandom=new SecureRandom();
  volatile String cameraIp="",network="Starting",preview="Waiting";
  String pairingUiError="";
  long pairingPressedAt=-1;
  byte[] jpeg;
  long frameNo,totalBytes,firstAt,lastAt;
  int width,height;
  volatile int wantedW=1024,wantedH=768,rate=24,jpegCap=48;
  volatile boolean movie;
  static final class Mode {
    final int w,h,fps,cap; final boolean movie;
    Mode(int w,int h,int fps,int cap){this(w,h,fps,cap,false);}
    Mode(int w,int h,int fps,int cap,boolean movie){this.w=w;this.h=h;this.fps=fps;this.cap=cap;this.movie=movie;}
  }

  long polls,empty,nonJpeg;
  volatile int lastBytes;
  volatile String rawHead="-", depth="not requested", frameClass="-";
  final ByteBuffer direct=ByteBuffer.allocateDirect(2*1024*1024);
  Method readBuffer,bufferSize;


  static Class<?> clazz(String name)throws Exception { return Class.forName(name); }
  static Object call(Object o,String name,Class<?>[] types,Object... a)throws Exception {
    return o.getClass().getMethod(name,types).invoke(o,a);
  }
  static Object invoke(Object o,String name)throws Exception {return call(o,name,new Class<?>[0]);}
  static String problem(Throwable t){
    while(t instanceof InvocationTargetException && t.getCause()!=null)t=t.getCause();
    return t.getClass().getSimpleName()+": "+String.valueOf(t.getMessage());
  }
  public void onCreate(Bundle b){
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    FrameLayout l=new FrameLayout(this);
    SurfaceView v=new SurfaceView(this);
    l.addView(v,new FrameLayout.LayoutParams(-1,-1));
    panel=new TextView(this);panel.setTextSize(14);panel.setTextColor(Color.WHITE);panel.setBackgroundColor(0xc0000000);
    l.addView(panel,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));setContentView(l);
    v.getHolder().setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);v.getHolder().addCallback(this);
    wifi=(WifiManager)getApplicationContext().getSystemService(Context.WIFI_SERVICE);
  }
  protected void onResume(){
    super.onResume();active=true;session++;
    SharedPreferences pref=getSharedPreferences("private-webcam",MODE_PRIVATE);
    final String oldToken=pref.getString("stream-token","");
    final boolean stored=LocalPairing.isToken(oldToken);
    final String token=stored?oldToken:LocalPairing.freshToken(pairingRandom);
    pairing=stored||pref.edit().putString("stream-token",token).commit()?
      new LocalPairing(token,pairingRandom,new LocalPairing.Clock(){
        public long now(){return SystemClock.elapsedRealtime();}
      }):null;
    pairingPressedAt=-1;pairingUiError="";
    boolean smooth=pref.getBoolean("balanced",true);
    lastClientAt=0;writingSince=0;
    Intent i=new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
    i.putExtra("package_name",getPackageName());i.putExtra("class_name",getComponentName().getClassName());sendBroadcast(i);
    synchronized(frameLock){jpeg=null;frameNo=totalBytes=firstAt=lastAt=polls=empty=nonJpeg=0;width=height=lastBytes=0;}
    cameraIp="";network="Starting Wi-Fi";preview="Waiting for preview";movie=false;wantedW=1024;wantedH=768;rate=smooth?24:15;jpegCap=smooth?48:44;preset=smooth?"Balanced":"Stable";rawHead="-";frameClass="-";
    configureDisplay();
    if(surface!=null && surface.getSurface().isValid()) openCamera();
    try{
      if(pairing==null){network="Could not save webcam access";}
      else if(wifi==null){network="Wi-Fi service missing";}
      else{
        int state=wifi.getWifiState();
        if(state!=WifiManager.WIFI_STATE_ENABLED && state!=WifiManager.WIFI_STATE_ENABLING){
          enabledWifi=wifi.setWifiEnabled(true);
          if(!enabledWifi)network="Could not enable Wi-Fi";
        }
        deadline=SystemClock.elapsedRealtime()+25000;ui.post(watchWifi);
      }
    }catch(Throwable t){network="Wi-Fi: "+problem(t);}
    ui.post(render);
  }
  long deadline;
  final Runnable watchWifi=new Runnable(){public void run(){
    if(!active)return;
    try{
      WifiInfo info=wifi.getConnectionInfo();
      int ip=info==null?0:info.getIpAddress();
      if(ip!=0){
        InetAddress addr=InetAddress.getByAddress(new byte[]{(byte)ip,(byte)(ip>>>8),(byte)(ip>>>16),(byte)(ip>>>24)});
        if(addr.isSiteLocalAddress() && NetworkInterface.getByInetAddress(addr)!=null){
          listen(addr,pairing,session);return;
        }
      }
      if(SystemClock.elapsedRealtime()<deadline){
        network="Waiting for saved router Wi-Fi...";ui.postDelayed(this,500);
      }else network="No router IP after 25 seconds";
    }catch(Throwable t){network="Wi-Fi: "+problem(t);}
  }};
  public void surfaceCreated(SurfaceHolder h){surface=h;if(active)openCamera();}
  public void surfaceChanged(SurfaceHolder h,int f,int w,int he){}
  public void surfaceDestroyed(SurfaceHolder h){surface=null;closeCamera();}
  void configureDisplay(){
    try{
      String name="com.sony.scalar.sysutil.didep.Gpelibrary";
      Class<?> gpe=clazz(name), type=clazz(name+"$GS_FRAMEBUFFER_TYPE");
      gpe.getMethod("changeFrameBufferPixel",type).invoke(null,type.getField("RGBA4444").get(null));
      depth="RGBA4444";
      Log.i("ILCEProbe","local display format RGBA4444 selected");
    }catch(Throwable e){depth=problem(e);Log.e("ILCEProbe","local display setup failed",e);}
  }
  void openCamera(){
    if(cameraEx!=null || surface==null)return;
    try{
      Class<?> ex=clazz(SONY+"CameraEx");Class<?> seq=clazz(SONY+"CameraSequence");
      Class<?> opt=clazz(SONY+"CameraSequence$Options");
      cameraEx=ex.getMethod("open",Integer.TYPE,clazz(SONY+"CameraEx$OpenOptions")).invoke(null,0,null);
      camera=(Camera)invoke(cameraEx,"getNormalCamera");camera.setPreviewDisplay(surface);camera.startPreview();
      startSequence();
      preview="Camera ready; request JPEG on PC";Log.i("ILCEProbe","CameraSequence started; standard JPEG");ui.post(pump);
    }catch(Throwable t){preview="Preview: "+problem(t);closeCamera();}
  }
  void startSequence()throws Exception{
    Class<?> ex=clazz(SONY+"CameraEx"),seq=clazz(SONY+"CameraSequence"),opt=clazz(SONY+"CameraSequence$Options");
      sequence=seq.getMethod("open",ex).invoke(null,cameraEx);Object o=opt.getConstructor().newInstance();
      Method set=opt.getMethod("setOption",String.class,Integer.TYPE);
      set.invoke(o,opt.getField("PREVIEW_FRAME_WIDTH").get(null),wantedW);
      set.invoke(o,opt.getField("PREVIEW_FRAME_HEIGHT").get(null),wantedH);
      set.invoke(o,opt.getField("PREVIEW_FRAME_MAX_NUM").get(null),1);
      set.invoke(o,opt.getField("PREVIEW_FRAME_RATE").get(null),30000);
      set.invoke(o,"PREVIEW_FRAME_FORMAT",0x100);
      if(jpegCap>0){
        set.invoke(o,"JPEG_COMPRESS_RATE_DENOM",15);
        set.invoke(o,"JPEG_COMPRESS_MAX_SIZE",jpegCap);
      }
      seq.getMethod("startPreviewSequence",opt).invoke(sequence,o);
      grab=seq.getMethod("getPreviewSequenceFrames",Integer.TYPE);
  }
  void closeSequence(){
    ui.removeCallbacks(pump);nextTick=0;
    if(sequence!=null){try{invoke(sequence,"stopPreviewSequence");}catch(Throwable ignored){}try{invoke(sequence,"release");}catch(Throwable ignored){}sequence=null;}
  }
  void clearSample(){
    synchronized(frameLock){jpeg=null;frameNo=totalBytes=firstAt=lastAt=polls=empty=nonJpeg=0;width=height=lastBytes=0;frameLock.notifyAll();}
    rawHead="-";
  }
  void applyProfile(Mode m) throws Exception {
    clearSample();wantedW=m.w;wantedH=m.h;rate=m.fps;jpegCap=m.cap;
    startSequence();
    preview="Mode loaded; requested size is not proof of actual size";
    ui.post(pump);
  }
  String selectMode(final Mode nextMode,final long generation)throws InterruptedException{
    final java.util.concurrent.CountDownLatch done=new java.util.concurrent.CountDownLatch(1);
    final java.util.concurrent.atomic.AtomicBoolean expired=new java.util.concurrent.atomic.AtomicBoolean(false);
    final String[] error=new String[1];
    ui.post(new Runnable(){public void run(){
      boolean async=false;
      try{
        if(!active||session!=generation||cameraEx==null){error[0]="Camera not ready";return;}
        closeSequence();clearSample();
        if(nextMode.movie==movie){applyProfile(nextMode);return;}
        Class<?> exClass=clazz(SONY+"CameraEx"),optClass=clazz(SONY+"CameraEx$OpenOptions"),callbackClass=clazz(SONY+"CameraEx$OpenCallback");
        Object options=optClass.getConstructor().newInstance();
        optClass.getMethod("setRecordingMode",Integer.TYPE).invoke(options,nextMode.movie?1:0);
        try{optClass.getMethod("setInheritSetting",Boolean.TYPE).invoke(options,true);}catch(Throwable ignored){}
        try{optClass.getMethod("setPreview",Boolean.TYPE).invoke(options,true);}catch(Throwable ignored){}
        Object callback=java.lang.reflect.Proxy.newProxyInstance(callbackClass.getClassLoader(),new Class<?>[]{callbackClass},new InvocationHandler(){
          public Object invoke(Object proxy,Method method,final Object[] args) {
            if(!"onReopened".equals(method.getName())) {
              if("hashCode".equals(method.getName()))return System.identityHashCode(proxy);
              if("equals".equals(method.getName()))return args!=null&&args.length==1&&proxy==args[0];
              return "ILCE Probe reopen callback";
            }
            ui.post(new Runnable(){public void run(){
              try{
                if(!active||session!=generation){error[0]="Camera session closed";return;}
                if(args==null||args.length!=1||args[0]==null)throw new IOException("Sony reopen did not return a camera");
                cameraEx=args[0];movie=nextMode.movie;
                camera=(Camera)Probe.invoke(cameraEx,"getNormalCamera");
                if(expired.get())return;
                applyProfile(nextMode);
                Log.i("ILCEProbe", "CameraEx reopened; movie="+movie+"; no recording requested");
              }catch(Throwable e){error[0]=problem(e);preview="Reopen: "+error[0];closeSequence();}
              finally{done.countDown();}
            }});
            return null;
          }
        });
        preview="Reopening Sony camera in "+(nextMode.movie?"movie preview":"still preview");
        exClass.getMethod("reopen",optClass,callbackClass).invoke(cameraEx,options,callback);
        async=true;
      }catch(Throwable e){error[0]=problem(e);preview="Mode: "+error[0];closeSequence();}
      finally{if(!async)done.countDown();}
    }});
    if(done.await(7,java.util.concurrent.TimeUnit.SECONDS))return error[0];
    expired.set(true);return "Sony mode switch timed out";
  }
  void closeCamera(){
    closeSequence();
    if(camera!=null){try{camera.stopPreview();}catch(Throwable ignored){}camera=null;}
    if(cameraEx!=null){try{invoke(cameraEx,"release");}catch(Throwable ignored){}cameraEx=null;}
    synchronized(frameLock){jpeg=null;frameLock.notifyAll();}
  }
  long nextTick;
  final Runnable pump=new Runnable(){public void run(){
    if(!active || sequence==null)return;
    long t=SystemClock.elapsedRealtime();Object[] refs=null;
    try{
      if(streaming){
        polls++;
        refs=(Object[])grab.invoke(sequence,1);
        if(refs==null||refs.length==0||refs[0]==null)empty++;
        else{
          Object frame=refs[0];
          if(frameClass.equals("-")){
            frameClass=frame.getClass().getName();
            Log.i("ILCEProbe","first preview buffer class="+frameClass);
          }
          if(bufferSize==null || !bufferSize.getDeclaringClass().isInstance(frame))bufferSize=frame.getClass().getMethod("getSize");
          int n=((Integer)bufferSize.invoke(frame)).intValue();
          if(n>0 && n<=direct.capacity()){
            byte[] b;
            try{
              if(readBuffer==null || !readBuffer.getDeclaringClass().isInstance(frame))readBuffer=frame.getClass().getMethod("read",ByteBuffer.class);
              ((java.nio.Buffer)direct).clear();
              int actual=((Integer)readBuffer.invoke(frame,direct)).intValue();
              if(actual<=0 || actual>direct.capacity())throw new IOException("invalid ByteBuffer return "+actual);
              ((java.nio.Buffer)direct).position(0);b=new byte[actual];direct.get(b);
            }catch(NoSuchMethodException unavailable){
              b=new byte[n]; call(frame,"read",new Class<?>[]{byte[].class},b);
            }
            lastBytes=b.length;
            if(b.length>=4 && (frameNo==0 || frameNo%100==0))rawHead=String.format(Locale.US,"%02x%02x%02x%02x",b[0]&255,b[1]&255,b[2]&255,b[3]&255);
            if(b.length>=4 && (b[0]&255)==255 && (b[1]&255)==216){
              synchronized(frameLock){
                if(width==0 || frameNo%100==0){
                  BitmapFactory.Options bo=new BitmapFactory.Options();bo.inJustDecodeBounds=true;
                  BitmapFactory.decodeByteArray(b,0,b.length,bo);
                  if(bo.outWidth>0 && bo.outHeight>0){
                    width=bo.outWidth;height=bo.outHeight;
                    if(frameNo==0)Log.i("ILCEProbe","first decoded JPEG header "+width+"x"+height+" bytes="+b.length);
                  }
                }
                if(width>0&&height>0){jpeg=b;if(firstAt==0)firstAt=t;lastAt=t;frameNo++;totalBytes+=b.length;frameLock.notifyAll();}
                else nonJpeg++;
              }
            }else nonJpeg++;
          }else{lastBytes=n;nonJpeg++;}
        }
      }
    }catch(Throwable err){preview="Frame: "+problem(err);}
    finally{if(refs!=null)for(Object ref:refs)if(ref!=null)try{invoke(ref,"release");}catch(Throwable ignored){}}
    if(streaming){
      int period=(1000+rate/2)/rate;
      long now=SystemClock.uptimeMillis();
      if(nextTick==0 || Math.abs(nextTick-now)>period)nextTick=now;
      nextTick+=period;
      if(nextTick<now+2)nextTick=now+2;
      ui.postAtTime(this,nextTick);
    }else{
      nextTick=0;
      ui.postDelayed(this,65);
    }
  }};
  void listen(final InetAddress addr,final LocalPairing gate,final long generation){
    new Thread(new Runnable(){public void run(){
      ServerSocket ss=null;
      try{
        ss=new ServerSocket();ss.setReuseAddress(true);ss.bind(new InetSocketAddress(addr,8080),2);
        if(!active||generation!=session)return;
        server=ss;
        cameraIp=addr.getHostAddress();
        network="Router Wi-Fi ready";
        while(active && generation==session){
          final Socket peer=ss.accept();
          if(!peer.getInetAddress().isSiteLocalAddress()||!limit.tryAcquire()){
            try{peer.close();}catch(IOException ignored){}continue;
          }
          clients.add(peer);
          if(!active || generation!=session){clients.remove(peer);limit.release();peer.close();continue;}
          new Thread(new Runnable(){public void run(){
            try{
              peer.setTcpNoDelay(true);
              handle(peer,gate,generation);
            }catch(Exception e){
              if(active&&generation==session)Log.d("ILCEWebcam","client closed: "+e.getClass().getSimpleName());
            }finally{
              clients.remove(peer);limit.release();
              try{peer.close();}catch(IOException ignored){}
            }
          }},"webcam-client").start();
        }
      }catch(IOException err){if(active && generation==session){cameraIp="";network="HTTP: "+problem(err);}}
      finally{if(ss!=null)try{ss.close();}catch(IOException ignored){}}
    }},"ilce-probe-server").start();
  }
  static void print(OutputStream o,String s)throws IOException{o.write(s.getBytes("US-ASCII"));}
  void handle(Socket peer,LocalPairing gate,long generation)throws Exception{
    peer.setSoTimeout(2500);
    InputStream in=new BufferedInputStream(peer.getInputStream());OutputStream out=new BufferedOutputStream(peer.getOutputStream());
    LocalPairing.Request req;
    try{req=LocalPairing.readRequest(in);}
    catch(LocalPairing.BadRequest malformed){
      respond(out,"400 Bad Request","text/plain","Invalid request".getBytes("US-ASCII"));
      return;
    }
    if(req==null||!active||generation!=session)return;
    if("/pair".equals(req.path)){
      LocalPairing.Reply reply=gate.pair(req,in);
      respond(out,reply.status,"text/plain",reply.body.getBytes("US-ASCII"));
      return;
    }
    String path="GET".equals(req.method)?req.path:"";
    String root=gate.root();
    if(path.equals(root)){
      String p=preset;
      String h="<meta charset=utf-8><meta name=viewport content='width=device-width'><title>ILCE WiFi Webcam</title>"
        +"<style>body{background:#121619;color:#f1f5f4;font:17px sans-serif;max-width:720px;margin:9vh auto;padding:0 20px}a{color:#9ce3ce}article{background:#1d2528;border:1px solid #334247;border-radius:14px;padding:20px;margin-top:20px}code{overflow-wrap:anywhere}small{color:#b4c3c4}</style>"
        +"<h1>Sony WiFi Webcam</h1><p>1024 × 768 · "+p+" · "+(liveClient!=null?"On air":"Ready")+"</p>"
        +"<article><strong>Diagnostics</strong><p><a href='"+root+"/mjpeg'>Preview</a> · <a href='"+root+"/frame.jpg'>Single frame</a></p></article>"
        +"<article><strong>Modes</strong><p><a href='"+root+"/mode/balanced'>Balanced</a> — up to 24 fps</p>"
        +"<p><a href='"+root+"/mode/stable'>Stable</a> — lower bandwidth, up to 15 fps</p>"
        +"<small>Stop the active preview in the receiver before changing mode. Do not publish this URL.</small></article>"
        +"<p><a href='"+root+"/stats'>Diagnostics</a> · <a href='"+root+"/bench'>Camera-only test</a></p>";
      respond(out,"200 OK","text/html; charset=utf-8",h.getBytes("UTF-8"));return;
    }
    if(path.equals(root+"/stats")){respond(out,"200 OK","text/plain",stats().getBytes("UTF-8"));return;}
    boolean choice=path.equals(root+"/mode/balanced")||path.equals(root+"/mode/stable");
    boolean bench=path.equals(root+"/bench");
    boolean still=path.equals(root+"/frame.jpg");
    boolean live=path.equals(root+"/mjpeg");
    if(!choice&&!bench&&!still&&!live){respond(out,"404 Not Found","text/plain",new byte[0]);return;}
    if(!busy.compareAndSet(false,true)){
      respond(out,"409 Conflict","text/plain","Camera busy. Stop the active viewer before switching mode or opening another preview.".getBytes("US-ASCII"));
      return;
    }
    try{
      if(choice){
        final boolean smooth=path.endsWith("balanced");
        String err=selectMode(new Mode(1024,768,smooth?24:15,smooth?48:44),generation);
        if(err==null){
          preset=smooth?"Balanced":"Stable";
          getSharedPreferences("private-webcam",MODE_PRIVATE).edit().putBoolean("balanced",smooth).commit();
          print(out,"HTTP/1.1 303 See Other\r\nCache-Control: no-store\r\nLocation: "+root+"\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");
          out.flush();
        }else respond(out,"503 Service Unavailable","text/plain",err.getBytes("UTF-8"));
        return;
      }
      lastClientAt=SystemClock.elapsedRealtime();
      if(bench){
        clearSample();streaming=true;
        Thread.sleep(5000);streaming=false;
        respond(out,"200 OK","text/plain",stats().getBytes("UTF-8"));return;
      }
      if(live)liveClient=peer;
      long seen;
      synchronized(frameLock){seen=frameNo;}
      streaming=true;
      byte[] b=next(seen,generation,7500);
      if(b==null){respond(out,"503 Service Unavailable","text/plain",("No decodable JPEG in 7.5s\n"+stats()).getBytes("UTF-8"));return;}
      if(still){respond(out,"200 OK","image/jpeg",b);return;}
      print(out,"HTTP/1.1 200 OK\r\nConnection: close\r\nCache-Control: no-store\r\nContent-Type: multipart/x-mixed-replace; boundary=frame\r\n\r\n");
      while(b!=null && active && generation==session){
        synchronized(frameLock){seen=frameNo;}
        writingSince=SystemClock.elapsedRealtime();
        try{print(out,"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "+b.length+"\r\n\r\n");out.write(b);print(out,"\r\n");out.flush();}
        finally{writingSince=0;}
        lastClientAt=SystemClock.elapsedRealtime();
        b=next(seen,generation,3500);
      }
    }finally{
      streaming=false;liveClient=null;writingSince=0;busy.set(false);
    }
  }
  byte[] next(long seen,long generation,int timeout)throws InterruptedException{
    synchronized(frameLock){long until=SystemClock.elapsedRealtime()+timeout;while(active && generation==session && (frameNo<=seen||jpeg==null)){long left=until-SystemClock.elapsedRealtime();if(left<=0)return null;frameLock.wait(left);}return active && generation==session?jpeg:null;}
  }
  static void respond(OutputStream out,String c,String mime,byte[] b)throws IOException{
    print(out,"HTTP/1.1 "+c+"\r\nConnection: close\r\nCache-Control: no-store\r\nContent-Type: "+mime+"\r\nContent-Length: "+b.length+"\r\n\r\n");out.write(b);out.flush();
  }
  String stats(){synchronized(frameLock){double fps=lastAt>firstAt?(frameNo-1)*1000.0/(lastAt-firstAt):0.0;return "Camera source: "+(movie?"movie preview":"still preview")+"\nRequested "+wantedW+"x"+wantedH+"; target "+rate+" fps; JPEG budget "+jpegCap+" (0=default)\nSource JPEG fps: "+String.format(Locale.US,"%.1f",fps)+"\nMean JPEG bytes: "+(frameNo==0?0:totalBytes/frameNo)+"\nDisplay mode: "+depth+"\nActual JPEG: "+width+"x"+height+"\nFrames: "+frameNo+"\nJPEG bytes: "+totalBytes+"\nFirst-to-last ms: "+(lastAt-firstAt)+"\nPolls="+polls+" empty="+empty+" nonJPEG="+nonJpeg+" lastBytes="+lastBytes+" prefix="+rawHead+"\nBuffer class: "+frameClass+"\n"+preview+"\n";}}
  void keepSonyAwake(boolean need){
    if(need==noSleep)return;
    try{
      Intent i=new Intent("com.android.server.DAConnectionManagerService.apo");
      i.putExtra("apo_info",need?"APO/NO":"APO/NORMAL");sendBroadcast(i);
      if(need)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
      else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
      noSleep=need;
      Log.i("ILCEWebcam",need?"Sony sleep guard requested":"Sony sleep timer restored");
    }catch(Throwable e){Log.w("ILCEWebcam","Sony sleep guard unavailable",e);}
  }
  final Runnable render=new Runnable(){public void run(){if(!active)return;
    long now=SystemClock.elapsedRealtime();
    Socket p=liveClient;long since=writingSince;
    if(p!=null&&since!=0&&now-since>2300){try{p.close();}catch(IOException ignored){}}
    LocalPairing gate=pairing;
    LocalPairing.Display code=gate==null?null:gate.display();
    keepSonyAwake(streaming || (code!=null&&code.code!=null) || (lastClientAt>0&&now-lastClientAt<12000));
    boolean ready=cameraIp.length()>0;
    String state=liveClient!=null?"ON AIR":(ready?"READY":"CONNECTING");
    String how=pairingUiError.length()>0?pairingUiError:
      code!=null&&code.code!=null?"CODE: "+code.code+"  ("+code.seconds+"s)":
      code!=null&&code.locked?"Too many tries. Press Center for new code.":
      code!=null&&code.paired?"PAIRED  |  Center: new code":"Center: show pairing code";
    panel.setText("SONY WIFI WEBCAM  |  "+state+"\n"+preset+"  /  1024x768"
      +(ready?"\nIP: "+cameraIp+"\n"+how:"\n"+network)
      +"\nHold Center: forget PCs  |  DEL: exit");
    ui.postDelayed(this,450);
  }};
  boolean isExit(KeyEvent e){
    if(e.getKeyCode()==KeyEvent.KEYCODE_BACK||e.getKeyCode()==KeyEvent.KEYCODE_MENU)return true;
    try{Class<?> k=clazz("com.sony.scalar.sysutil.ScalarInput");return e.getScanCode()==k.getField("ISV_KEY_DELETE").getInt(null)||e.getScanCode()==k.getField("ISV_KEY_SK2").getInt(null);}catch(Throwable ignored){return false;}
  }
  boolean isPairKey(KeyEvent e){
    int scan=e.getScanCode();
    return e.getKeyCode()==KeyEvent.KEYCODE_DPAD_CENTER||e.getKeyCode()==KeyEvent.KEYCODE_ENTER||
      scan==232||scan==520; // Sony ScalarInput.ISV_KEY_ENTER and ISV_KEY_FN.
  }
  public boolean onKeyDown(int k,KeyEvent e){
    if(isExit(e))return true;
    if(isPairKey(e)){
      if(e.getRepeatCount()==0)pairingPressedAt=SystemClock.elapsedRealtime();
      return true;
    }
    return super.onKeyDown(k,e);
  }
  public boolean onKeyUp(int k,KeyEvent e){
    if(isExit(e)){
      finish();
      startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      return true;
    }
    if(isPairKey(e)){
      long start=pairingPressedAt;pairingPressedAt=-1;
      if(start>=0&&!e.isCanceled()&&active&&pairing!=null&&cameraIp.length()>0){
        pairingUiError="";
        if(SystemClock.elapsedRealtime()-start>=1500){
          String token=LocalPairing.freshToken(pairingRandom);
          if(!getSharedPreferences("private-webcam",MODE_PRIVATE).edit().putString("stream-token",token).commit()){
            pairingUiError="Could not revoke access; try again";
            return true;
          }
          pairing.replaceToken(token);
          closeClients();
        }
        pairing.open();
        ui.removeCallbacks(render);ui.post(render);
      }
      return true;
    }
    return super.onKeyUp(k,e);
  }
  void closeClients(){
    synchronized(clients){for(Socket p:clients)try{p.close();}catch(IOException ignored){}}
  }
  protected void onPause(){
    active=false;session++;streaming=false;ui.removeCallbacks(watchWifi);ui.removeCallbacks(render);
    try{if(server!=null)server.close();}catch(IOException ignored){}server=null;
    LocalPairing gate=pairing;pairing=null;cameraIp="";pairingPressedAt=-1;
    if(gate!=null)gate.close();
    closeClients();
    keepSonyAwake(false);
    closeCamera();
    if(enabledWifi && wifi!=null)try{wifi.setWifiEnabled(false);}catch(Throwable ignored){}
    enabledWifi=false;
    super.onPause();
  }
}
