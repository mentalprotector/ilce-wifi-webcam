package ilce.qualitylab;

import android.app.Activity;
import android.content.*;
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
import ilce.qualitylab.Profiles.Mode;

public final class Probe extends Activity implements SurfaceHolder.Callback {
  final Handler ui=new Handler();

  static final String SONY="com.sony.scalar.hardware.";
  final LabMenu menu=new LabMenu();
  LabOverlay panel;
  static final Mode[] MENU_PROFILES={Profiles.byName("motion"),Profiles.DEFAULT,Profiles.byName("detail")};
  Mode pendingMode,switchingMode;
  String profileNote="";
  volatile int streamingSize;
  volatile long streamingSizeAt;
  final java.util.List<String> focusModes=new java.util.ArrayList<String>();
  String focusMode="";
  SurfaceHolder surface;
  WifiManager wifi;
  Camera camera;
  Object cameraEx,sequence;
  Method grab;
  boolean enabledWifi;
  volatile boolean active;
  volatile long session;
  volatile ServerSocket server;
  final java.util.Set<Socket> clients=java.util.Collections.synchronizedSet(new java.util.HashSet<Socket>());
  final java.util.concurrent.Semaphore limit=new java.util.concurrent.Semaphore(4);
  final java.util.concurrent.atomic.AtomicBoolean busy=new java.util.concurrent.atomic.AtomicBoolean();
  volatile Socket liveClient;
  volatile long writingSince=0, lastClientAt=0;
  boolean noSleep;
  volatile Mode mode=Profiles.DEFAULT;
  volatile FrameStream capture;
  volatile boolean ready, reopening, pressureStop;
  volatile int linkKib;
  boolean movie;
  final CapturePacer pacer=new CapturePacer();
  final ByteBuffer direct=ByteBuffer.allocateDirect(FrameStream.MAX_JPEG);
  Method readBuffer,bufferSize,releaseBuffer;
  byte[] fallback;
  private static final LocalPairing.Clock TIMER=new LocalPairing.Clock(){
    public long now(){return SystemClock.elapsedRealtime();}
  };
  volatile LocalPairing pairing;
  final SecureRandom pairingRandom=new SecureRandom();
  volatile String cameraIp="",network="Starting",preview="Waiting";
  String pairingUiError="";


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

    FrameLayout l=new FrameLayout(this);
    SurfaceView v=new SurfaceView(this);
    l.addView(v,new FrameLayout.LayoutParams(-1,-1));
    panel=new LabOverlay(this);
    l.addView(panel,new FrameLayout.LayoutParams(-1,-1));setContentView(l);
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
      new LocalPairing(token,pairingRandom,TIMER):null;
    menu.reset();pairingUiError="";profileNote="";streamingSize=0;streamingSizeAt=0;
    pendingMode=menuProfile(pref.getString("user-profile","balanced"));
    switchingMode=null;
    mode=Profiles.DEFAULT; movie=false; ready=false; reopening=false; pressureStop=false;
    lastClientAt=0;writingSince=0;
    Intent i=new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
    i.putExtra("package_name",getPackageName());i.putExtra("class_name",getComponentName().getClassName());sendBroadcast(i);
    cameraIp="";network="Starting Wi-Fi";preview="Waiting for preview";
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

      Log.i("ILCEQuality","local display format RGBA4444 selected");
    }catch(Throwable e){Log.e("ILCEQuality","local display setup failed",e);}
  }
  String focusStatus="";
  int focusEpoch;
  void readFocus(){
    focusModes.clear();focusMode="";
    if(camera!=null)try{
      Camera.Parameters p=camera.getParameters();
      if(p!=null){
        String current=p.getFocusMode();
        focusMode=current==null?"":current;
        focusModes.addAll(FocusControls.choices(p.getSupportedFocusModes()));
      }
    }catch(RuntimeException ignored){}
  }
  void refreshFocus(){focusEpoch++;focusStatus="";readFocus();}
  void applyFocus(String next){
    if(camera==null||reopening||switchingMode!=null){focusStatus="Camera not ready";return;}
    try{
      Camera.Parameters p=camera.getParameters();
      if(next.equals(p.getFocusMode())){readFocus();focusStatus="";return;}
      if(!FocusControls.choices(p.getSupportedFocusModes()).contains(next)){
        readFocus();focusStatus="Mode not reported by Sony";return;
      }
      focusEpoch++;
      if("auto".equals(p.getFocusMode()))try{camera.cancelAutoFocus();}catch(RuntimeException ignored){}
      p.setFocusMode(next);
      camera.setParameters(p);
      readFocus();
      focusStatus=next.equals(focusMode)?"":"Camera did not apply that mode";
    }catch(RuntimeException ex){readFocus();focusStatus="Camera refused that mode";}
  }
  void focusOnce(){
    if(camera==null||reopening||switchingMode!=null)return;
    try{
      if(!"auto".equals(camera.getParameters().getFocusMode())){
        focusStatus="Select AF-S first";return;
      }
      final Camera current=camera;
      final int epoch=++focusEpoch;
      current.cancelAutoFocus();
      focusStatus="Focusing...";
      current.autoFocus(new Camera.AutoFocusCallback(){
        public void onAutoFocus(final boolean success,Camera sender){
          ui.post(new Runnable(){public void run(){
            if(current==camera&&epoch==focusEpoch)
              focusStatus=success?"AF-S acquired":"AF-S did not acquire";
          }});
        }
      });
    }catch(RuntimeException ex){focusStatus="AF-S unavailable";}
  }
  void openCamera(){
    if(cameraEx!=null || surface==null || !active)return;
    try{
      Class<?> ex=clazz(SONY+"CameraEx");
      cameraEx=ex.getMethod("open",Integer.TYPE,clazz(SONY+"CameraEx$OpenOptions")).invoke(null,0,null);
      movie=false;reopening=false;
      camera=(Camera)invoke(cameraEx,"getNormalCamera");
      camera.setPreviewDisplay(surface);camera.startPreview();
      applyProfile(Profiles.DEFAULT);refreshFocus();
    }catch(Throwable t){preview="Preview: "+problem(t);closeCamera();}
  }
  void applyProfile(Mode next)throws Exception{
    if(movie!=next.movie)throw new IOException("Wrong preview mode");
    Class<?> ex=clazz(SONY+"CameraEx"),seq=clazz(SONY+"CameraSequence"),opt=clazz(SONY+"CameraSequence$Options");
    sequence=seq.getMethod("open",ex).invoke(null,cameraEx);
    Object o=opt.getConstructor().newInstance();
    Method set=opt.getMethod("setOption",String.class,Integer.TYPE);
    set.invoke(o,opt.getField("PREVIEW_FRAME_WIDTH").get(null),next.w);
    set.invoke(o,opt.getField("PREVIEW_FRAME_HEIGHT").get(null),next.h);
    set.invoke(o,opt.getField("PREVIEW_FRAME_MAX_NUM").get(null),1);
    set.invoke(o,opt.getField("PREVIEW_FRAME_RATE").get(null),next.rate1000);
    set.invoke(o,"PREVIEW_FRAME_FORMAT",0x100);
    set.invoke(o,"JPEG_COMPRESS_RATE_DENOM",next.denom);
    set.invoke(o,"JPEG_COMPRESS_MAX_SIZE",next.cap);
    seq.getMethod("startPreviewSequence",opt).invoke(sequence,o);
    grab=seq.getMethod("getPreviewSequenceFrames",Integer.TYPE);
    mode=next;pacer.reset();ready=true;preview="Ready";
    ui.removeCallbacks(pump);ui.post(pump);
  }
  void closeSequence(){
    ready=false;ui.removeCallbacks(pump);pacer.reset();
    if(sequence!=null){
      try{invoke(sequence,"stopPreviewSequence");}catch(Throwable ignored){}
      try{invoke(sequence,"release");}catch(Throwable ignored){}
      sequence=null;
    }
  }
  /** Serializes Sony mode changes on the camera's UI thread, not a TCP worker. */
  String selectMode(final Mode nextMode,final long generation)throws InterruptedException{
    if(!active||session!=generation||reopening)return "Camera not ready";
    if(ready&&mode==nextMode)return null;
    final java.util.concurrent.CountDownLatch done=new java.util.concurrent.CountDownLatch(1);
    final java.util.concurrent.atomic.AtomicBoolean expired=new java.util.concurrent.atomic.AtomicBoolean(false);
    final String[] error=new String[1];
    ui.post(new Runnable(){public void run(){
      boolean async=false;
      try{
        if(expired.get()||!active||session!=generation||cameraEx==null||reopening||capture!=null){
          error[0]="Camera not ready";return;
        }
        closeSequence();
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
              return "ILCE Quality Lab callback";
            }
            ui.post(new Runnable(){public void run(){
              try{
                if(!active||session!=generation||cameraEx==null||!reopening){
                  error[0]="Camera session closed";return;
                }
                reopening=false;
                if(args==null||args.length!=1||args[0]==null)throw new IOException("No camera");
                cameraEx=args[0];movie=nextMode.movie;
                camera=(Camera)Probe.invoke(cameraEx,"getNormalCamera");
                if(expired.get()){preview="Restart Quality Lab";return;}
                applyProfile(nextMode);refreshFocus();
              }catch(Throwable e){error[0]="Reopen failed";preview="Restart Quality Lab";closeSequence();}
              finally{done.countDown();}
            }});
            return null;
          }
        });
        preview="Switching preview";reopening=true;
        exClass.getMethod("reopen",optClass,callbackClass).invoke(cameraEx,options,callback);async=true;
      }catch(Throwable e){reopening=false;error[0]="Mode unavailable";preview="Profile unavailable";closeSequence();}
      finally{if(!async)done.countDown();}
    }});
    if(done.await(7,java.util.concurrent.TimeUnit.SECONDS))return error[0];
    expired.set(true);return "Sony mode switch timed out";
  }
  void stopStream(){
    FrameStream stream=capture;
    if(stream!=null)stream.close();
    capture=null;
  }
  void closeCamera(){
    focusEpoch++;focusStatus="";focusMode="";focusModes.clear();
    stopStream();closeSequence();reopening=false;
    if(camera!=null){try{camera.stopPreview();}catch(Throwable ignored){}camera=null;}
    if(cameraEx!=null){try{invoke(cameraEx,"release");}catch(Throwable ignored){}cameraEx=null;}
    fallback=null;readBuffer=null;bufferSize=null;releaseBuffer=null;
  }
  /** The direct buffer is reused. Keep calls bound to java.nio.Buffer for Android 2.3. */
  int copyFrame(Object frame,FrameStream.Slot slot)throws Exception{
    if(bufferSize==null||!bufferSize.getDeclaringClass().isInstance(frame)){
      bufferSize=frame.getClass().getMethod("getSize");
      try{readBuffer=frame.getClass().getMethod("read",ByteBuffer.class);}
      catch(NoSuchMethodException unavailable){readBuffer=null;}
    }
    int size=((Integer)bufferSize.invoke(frame)).intValue();
    if(size<4||size>direct.capacity())return -1;
    if(readBuffer!=null){
      ((java.nio.Buffer)direct).clear();
      int n=((Integer)readBuffer.invoke(frame,direct)).intValue();
      if(n<4||n>size+Jpeg.MAX_PAD||n>direct.capacity())return -1;
      ((java.nio.Buffer)direct).position(0);
      direct.get(slot.packet,FrameStream.RESERVE,n);
      return n;
    }
    if(fallback==null||fallback.length!=size)fallback=new byte[size];
    Object count=call(frame,"read",new Class<?>[]{byte[].class},fallback);
    int n=count instanceof Integer?((Integer)count).intValue():size;
    if(n<4||n>size)return -1;
    System.arraycopy(fallback,0,slot.packet,FrameStream.RESERVE,n);
    return n;
  }
  void releaseRefs(Object[] refs){
    if(refs==null)return;
    for(Object ref:refs)if(ref!=null)try{
      if(releaseBuffer==null||!releaseBuffer.getDeclaringClass().isInstance(ref))releaseBuffer=ref.getClass().getMethod("release");
      releaseBuffer.invoke(ref);
    }catch(Throwable ignored){}
  }
  final Runnable pump=new Runnable(){public void run(){
    if(!active||!ready||sequence==null)return;
    final FrameStream stream=capture;
    if(stream==null||!stream.active()){
      pacer.reset();ui.postDelayed(this,55);return;
    }
    long start=SystemClock.uptimeMillis();Object[] refs=null;
    boolean empty=false;FrameStream.Slot slot=stream.reserve();
    if(slot!=null){
      try{
        refs=(Object[])grab.invoke(sequence,1);
        empty=refs==null||refs.length==0||refs[0]==null;
        if(!empty){
          int n=copyFrame(refs[0],slot);
          long when=stream.relativeNow(), elapsed=SystemClock.uptimeMillis()-start;
          // Return Sony memory before header inspection or network publication.
          releaseRefs(refs);refs=null;
          if(Jpeg.inspect(slot,n)){
            stream.publish(slot,when,elapsed);
            slot=null;
          }
        }
      }catch(Throwable err){preview="Capture unavailable";}
      finally{releaseRefs(refs);if(slot!=null)stream.reject(slot,empty);}
    }
    long now=SystemClock.uptimeMillis();
    if(stream==capture&&stream.active())ui.postAtTime(this,pacer.after(start,now,stream.fps(),empty));
    else{pacer.reset();ui.postDelayed(this,55);}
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
    final String root=gate.root();
    final boolean post="POST".equals(req.method);
    final boolean get="GET".equals(req.method);
    final String modeRoot=root+"/lab/profile/",checkRoot=root+"/lab/check/";
    final String linkRoot=root+"/lab/link/";
    final int link=post&&req.path.startsWith(linkRoot)?LinkPattern.kib(req.path.substring(linkRoot.length())):0;
    final boolean change=post&&req.path.startsWith(modeRoot);
    final boolean check=post&&req.path.startsWith(checkRoot);
    final boolean view=get&&req.path.equals(root+"/mjpeg");
    if(get&&req.path.equals(root+"/lab/info")){
      FrameStream stream=capture;
      String body="lab=1 mode="+mode.name+" ready="+(ready?1:0)+" busy="+(busy.get()?1:0)+
        " pressure_stop="+(pressureStop?1:0)+
        " stream_class="+probeClass("com.sony.scalar.media.MediaRecorder$StreamBuffer")+
        " writer_event="+probeClass("com.sony.scalar.media.MediaRecorder$OnStreamWriteListener")+
        " codec_class="+probeClass("android.media.MediaCodec")+
        " update_method="+hasMethod(SONY+"CameraSequence","updatePreviewSequence")+
        " recorder_buffer="+hasMethod("com.sony.scalar.media.MediaRecorder","setStreamBuffer")+
        (stream==null?"":" "+stream.stats());
      respondText(out,"200 OK",body);return;
    }
    if(!view&&!check&&!change&&link==0){respondText(out,"404 Not Found","Not found");return;}
    if(post&&(req.encoded||!"0".equals(req.length))){respondText(out,"400 Bad Request","No body expected");return;}
    final Mode requested=check||change?Profiles.byName(req.path.substring((check?checkRoot:modeRoot).length())):null;
    if(post&&link==0&&(requested==null||(requested.sourceOnly&&!check))){
      respondText(out,"400 Bad Request","Unknown or check-only profile");return;
    }
    if(!busy.compareAndSet(false,true)){
      respondText(out,"409 Conflict","Stop the active viewer");return;
    }
    FrameStream own=null;
    try{
      if(!active||generation!=session||!root.equals(gate.root()))return;
      lastClientAt=SystemClock.elapsedRealtime();
      if(link!=0){
        linkKib=link;pressureStop=false;liveClient=peer;
        try{testLink(peer,out,link,generation,gate,root);}finally{linkKib=0;}
        return;
      }
      final Mode before=mode;
      if(change){
        String error=selectMode(requested,generation);
        if(error!=null){
          // A rejected setting must not strand an otherwise working preview.
          if(active&&generation==session&&!reopening)selectMode(before,generation);
          respondText(out,"503 Service Unavailable","Profile unavailable");return;
        }
        pressureStop=false;respondText(out,"200 OK","lab=1 mode="+requested.name);return;
      }
      if(check){
        String result="unsupported=1";
        boolean restored=false;
        try{
          if(selectMode(requested,generation)==null&&ready&&root.equals(gate.root())){
            own=new FrameStream(requested,TIMER);
            capture=own;
            long deadline=TIMER.now()+4000;
            while(active&&generation==session&&root.equals(gate.root())&&own.active()){
              long left=deadline-TIMER.now();if(left<=0)break;
              Thread.sleep(Math.min(100,left));
            }
            result=own.stats()+" duration_ms="+own.relativeNow()+" interrupted="+(own.active()?0:1);
          }
        }finally{
          if(own!=null){own.close();if(capture==own)capture=null;}
          if(active&&generation==session&&!reopening)restored=selectMode(before,generation)==null;
        }
        respondText(out,"200 OK","lab=1 mode="+requested.name+" restore="+(restored?1:0)+" "+result);return;
      }
      if(!ready||mode.sourceOnly||reopening){respondText(out,"503 Service Unavailable","Preview unavailable");return;}
      own=new FrameStream(mode,TIMER);
      try{
        if(own.mode.sndBuf!=0)peer.setSendBufferSize(own.mode.sndBuf);
        own.setSocketBuffer(peer.getSendBufferSize());
      }catch(SocketException unavailable){
        if(own.mode.sndBuf!=0){respondText(out,"503 Service Unavailable","Socket option unavailable");return;}
      }
      liveClient=peer;pressureStop=false;capture=own;
      long seen=0,previous=0;
      while(active&&generation==session&&root.equals(gate.root())&&own.active()){
        FrameStream.Slot slot=own.take(seen,seen==0?5500:3000);
        if(slot==null){
          if(seen==0)respondText(out,"503 Service Unavailable","No JPEG from this preview mode");
          return;
        }
        try{
          if(!active||generation!=session||!root.equals(gate.root())||!own.active())return;
          if(seen==0){
            print(out,"HTTP/1.1 200 OK\r\nConnection: close\r\nCache-Control: no-store\r\nContent-Type: multipart/x-mixed-replace; boundary=frame\r\n\r\n");
            out.flush();
          }
          // Read the sequence from the leased JPEG, never from a later global count.
          seen=slot.seq;
          long start=SystemClock.elapsedRealtime();writingSince=start;
          try{own.write(out,slot,previous);}
          finally{writingSince=0;}
          lastClientAt=SystemClock.elapsedRealtime();previous=lastClientAt-start;
          streamingSize=(slot.width<<16)|slot.height;streamingSizeAt=lastClientAt;
          own.sent(slot,previous);
          if(own.pressureStopped()){pressureStop=true;preview="Wi-Fi load: stopped";}
        }finally{own.release(slot);}
      }
    }finally{
      if(own!=null){own.close();if(capture==own)capture=null;}
      if(liveClient==peer){liveClient=null;writingSince=0;}
      busy.set(false);
    }
  }
  void testLink(Socket peer, OutputStream out,int kib,long generation,LocalPairing gate,String root)throws Exception{
    int socketBuffer=0;
    try{socketBuffer=peer.getSendBufferSize();}catch(SocketException ignored){}
    LinkPattern sample=new LinkPattern(kib,socketBuffer);
    print(out,"HTTP/1.1 200 OK\r\nConnection: close\r\nCache-Control: no-store\r\nContent-Type: application/octet-stream\r\nContent-Length: "+
         (sample.packet.length*LinkPattern.COUNT)+"\r\n\r\n");
    out.flush();
    long start=TIMER.now(),previousWrite=0,due=start;
    for(int i=0;i<LinkPattern.COUNT;i++){
      long wait=due-TIMER.now();if(wait>0)Thread.sleep(wait);
      if(!active||session!=generation||!root.equals(gate.root())||peer.isClosed())return;
      long now=TIMER.now();
      if(now-start>6500){pressureStop=true;return;}
      sample.mark(i,now-start,previousWrite);writingSince=now;
      try{out.write(sample.packet);out.flush();}finally{writingSince=0;}
      lastClientAt=TIMER.now();previousWrite=lastClientAt-now;
      if(previousWrite>750){pressureStop=true;return;}
      due=Math.max(due+LinkPattern.INTERVAL_MS,now+45);
    }
  }
  static int probeClass(String name){
    try{Class.forName(name,false,Probe.class.getClassLoader());return 1;}
    catch(ClassNotFoundException e){return 0;}catch(Throwable ignored){return -1;}
  }
  static int hasMethod(String name,String method){
    try{
      for(Method m:Class.forName(name,false,Probe.class.getClassLoader()).getDeclaredMethods())
        if(method.equals(m.getName()))return 1;
      return 0;
    }catch(Throwable ignored){return -1;}
  }
  static void respondText(OutputStream out,String status,String body)throws IOException{
    respond(out,status,"text/plain",body.getBytes("US-ASCII"));
  }
  static void respond(OutputStream out,String c,String mime,byte[] b)throws IOException{
    print(out,"HTTP/1.1 "+c+"\r\nConnection: close\r\nCache-Control: no-store\r\nContent-Type: "+mime+"\r\nContent-Length: "+b.length+"\r\n\r\n");out.write(b);out.flush();
  }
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
  static Mode menuProfile(String name){
    for(Mode p:MENU_PROFILES)if(p.name.equals(name))return p;
    return Profiles.DEFAULT;
  }
  static String profileLabel(Mode p){
    if("motion".equals(p.name))return "Motion";
    if("detail".equals(p.name))return "Detail";
    if(p==Profiles.DEFAULT)return "Balanced";
    return p.name;
  }
  String inputSize(){
    int data=streamingSize;
    if(data!=0&&liveClient!=null&&TIMER.now()-streamingSizeAt<3000)
      return (data>>>16)+" x "+(data&65535);
    return "";
  }
  void queueProfile(Mode next){
    if(switchingMode!=null){profileNote="Wait for the profile check";return;}
    if(next==mode){pendingMode=null;profileNote="";saveProfile(next);return;}
    pendingMode=next;profileNote="";
    maybeApplyPending();
  }
  void saveProfile(Mode next){
    if(!getSharedPreferences("private-webcam",MODE_PRIVATE).edit().putString("user-profile",next.name).commit())
      profileNote="Applied for this session; could not save";
  }
  void maybeApplyPending(){
    final Mode next=pendingMode;
    if(next==null||switchingMode!=null||!active||cameraEx==null||reopening||!ready||capture!=null)return;
    if(next==mode){pendingMode=null;return;}
    if(next.movie!=movie){pendingMode=null;profileNote="Restart app before changing this mode";return;}
    if(!busy.compareAndSet(false,true))return;
    final Mode previous=mode;
    final long generation=session;
    final String beforeFocus=focusMode;
    pendingMode=null;switchingMode=next;
    new Thread(new Runnable(){public void run(){
      boolean validated=false,restored=false;
      FrameStream trial=null;
      try{
        if(selectMode(next,generation)==null&&active&&session==generation){
          trial=new FrameStream(next,TIMER);capture=trial;
          int good=0;
          long seen=0,end=TIMER.now()+2800;
          while(good<3&&trial.active()&&generation==session){
            long remaining=end-TIMER.now();if(remaining<=0)break;
            FrameStream.Slot slot=trial.take(seen,remaining);
            if(slot==null)break;
            try{
              seen=slot.seq;
              if(slot.width!=next.w||slot.height!=next.h)break;
              good++;
            }finally{trial.release(slot);}
          }
          validated=good==3;
        }
      }catch(InterruptedException ignored){}
      finally{
        if(trial!=null){trial.close();if(capture==trial)capture=null;}
        if(!validated&&active&&session==generation&&!reopening)try{
          restored=selectMode(previous,generation)==null;
          if(!restored)restored=selectMode(Profiles.DEFAULT,generation)==null;
        }catch(InterruptedException ignored){}
        final boolean success=validated, fallbackOk=restored;
        ui.post(new Runnable(){public void run(){
          busy.set(false);
          if(!active||session!=generation)return;
          switchingMode=null;
          readFocus();
          if(success){
            profileNote=!beforeFocus.equals(focusMode)?"Profile applied; focus mode changed":
              "manual".equals(focusMode)?"Profile applied; check manual focus":"Profile applied";
            saveProfile(next);
          }else profileNote=fallbackOk?"Profile unavailable; previous stream restored":"Profile unavailable; restart app";
          repaint();
        }});
      }
    }},"local-profile").start();
  }

  String viewState(){
    if(linkKib>0||switchingMode!=null)return "Checking";
    if(liveClient!=null)return "Connected";
    if(capture!=null)return "Checking";
    if(cameraIp.length()==0)return "Wi-Fi";
    return ready?"Ready":"Starting";
  }
  String previewStatusLine(){
    String state=viewState();
    if("Connected".equals(state)||"Ready".equals(state)){
      String size=inputSize();
      return profileLabel(mode)+(size.length()>0?"  |  "+size:"");
    }
    if("Wi-Fi".equals(state))return network;
    if("Starting".equals(state))return preview;
    return "Checking preview";
  }
  String currentPairing(){
    LocalPairing gate=pairing;
    LocalPairing.Display code=gate==null?null:gate.display();
    if(pairingUiError.length()>0)return pairingUiError;
    if(code!=null&&code.code!=null)return "Code   "+code.code+"   ("+code.seconds+" s)";
    if(code!=null&&code.locked)return "Too many tries. Show a new code.";
    return code!=null&&code.paired?"PC paired":"Show a code to pair a PC";
  }
  String tabTitle(){
    if(menu.tab==LabMenu.CONNECT)return cameraIp.length()==0?"Camera connection":"Camera IP   "+cameraIp;
    if(menu.tab==LabMenu.FOCUS)return FocusControls.label(focusMode);
    return "Active: "+profileLabel(mode);
  }
  String tabSubtitle(){
    if(menu.tab==LabMenu.CONNECT)return cameraIp.length()==0?network:currentPairing();
    if(menu.tab==LabMenu.FOCUS){
      if(focusStatus.length()>0)return focusStatus;
      if("manual".equals(focusMode))return "Turn the lens ring; check preview";
      if(!focusModes.contains("manual"))return "Sony did not list MF in this session";
      return "Select a mode, or run AF-S once";
    }
    if(switchingMode!=null)return "Checking "+profileLabel(switchingMode)+"...";
    if(pendingMode!=null)return "Pending: "+profileLabel(pendingMode);
    String geometry=inputSize();
    if(!geometry.isEmpty())return "Received from Sony: "+geometry;
    return "FPS targets, not guaranteed rates";
  }
  int visibleRows(){
    if(menu.tab==LabMenu.FOCUS)return focusModes.size()+("auto".equals(focusMode)?1:0);
    return 3;
  }
  String rowLabel(int row){
    if(menu.tab==LabMenu.CONNECT)return new String[]{"Show pairing code","Forget paired PCs...","Exit webcam..."}[row];
    if(menu.tab==LabMenu.STREAM){
      Mode p=MENU_PROFILES[row];
      return profileLabel(p)+"   "+p.fps+" fps / "+p.cap+" KiB";
    }
    return row==focusModes.size()?"Focus once (AF-S)":FocusControls.label(focusModes.get(row));
  }
  boolean rowActive(int row){
    if(menu.tab==LabMenu.STREAM)return mode==MENU_PROFILES[row];
    return menu.tab==LabMenu.FOCUS&&row<focusModes.size()&&focusMode.equals(focusModes.get(row));
  }
  String menuFooter(){
    if(menu.tab==LabMenu.STREAM){
      if(pendingMode!=null)return "Close PC preview to apply; select current to cancel";
      if(profileNote.length()>0)return profileNote;
      return "Motion: lower data   |   Detail: larger JPEGs";
    }
    if(menu.tab==LabMenu.FOCUS&&"manual".equals(focusMode))return "MENU hides settings to check the full preview";
    return "MENU / BACK: preview";
  }
  void repaint(){if(panel!=null){menu.clamp(visibleRows());panel.invalidate();}}
  final Runnable render=new Runnable(){public void run(){if(!active)return;
    long now=SystemClock.elapsedRealtime();
    Socket p=liveClient;long since=writingSince;
    if(p!=null&&since!=0&&now-since>2300){try{p.close();}catch(IOException ignored){}}
    LocalPairing gate=pairing;
    LocalPairing.Display code=gate==null?null:gate.display();
    keepSonyAwake(capture!=null || (code!=null&&code.code!=null) || (lastClientAt>0&&now-lastClientAt<12000));
    maybeApplyPending();
    repaint();
    ui.postDelayed(this,450);
  }};
  static final int LEFT=1,RIGHT=2,UP=3,DOWN=4,CENTER=5,BACK=6,MENU=7,DELETE=8;
  int keyAction(int k,KeyEvent e){
    int scan=e.getScanCode();
    if(k==KeyEvent.KEYCODE_DPAD_LEFT)return LEFT;
    if(k==KeyEvent.KEYCODE_DPAD_RIGHT)return RIGHT;
    if(k==KeyEvent.KEYCODE_DPAD_UP)return UP;
    if(k==KeyEvent.KEYCODE_DPAD_DOWN)return DOWN;
    if(k==KeyEvent.KEYCODE_DPAD_CENTER||k==KeyEvent.KEYCODE_ENTER)return CENTER;
    if(k==KeyEvent.KEYCODE_BACK)return BACK;
    if(k==KeyEvent.KEYCODE_MENU)return MENU;
    if(k==KeyEvent.KEYCODE_DEL)return DELETE;
    if(scan==0)return 0;
    try{
      Class<?> c=clazz("com.sony.scalar.sysutil.ScalarInput");
      String[] fields={"ISV_KEY_LEFT","ISV_KEY_RIGHT","ISV_KEY_UP","ISV_KEY_DOWN","ISV_KEY_ENTER","ISV_KEY_SK2","ISV_KEY_MENU","ISV_KEY_DELETE"};
      for(int i=0;i<fields.length;i++)try{
        if(c.getField(fields[i]).getInt(null)==scan)return i+1;
      }catch(Exception ignored){}
    }catch(Throwable ignored){}
    return scan==232||scan==520?CENTER:0;
  }
  public boolean onKeyDown(int k,KeyEvent e){
    return keyAction(k,e)!=0||super.onKeyDown(k,e);
  }
  public boolean onKeyUp(int k,KeyEvent e){
    final int action=keyAction(k,e);
    if(action==0)return super.onKeyUp(k,e);
    if(!active||e.isCanceled())return true;
    if(!menu.shown&&action!=MENU)return true;
    if(action==BACK)menu.back();
    else if(action==MENU)menu.toggle();
    else if(action==DELETE){if(menu.confirm==LabMenu.NONE)menu.ask(LabMenu.EXIT);}
    else if(action==LEFT||action==RIGHT)menu.tabs(action==LEFT?-1:1);
    else if(action==UP||action==DOWN)menu.steps(action==UP?-1:1,visibleRows());
    else if(action==CENTER)chooseRow();
    repaint();
    return true;
  }
  void chooseRow(){
    if(menu.confirm!=LabMenu.NONE){
      int choice=menu.accept();
      if(choice==LabMenu.EXIT){
        finish();
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      }else if(choice==LabMenu.FORGET)showPairing(true);
      return;
    }
    if(!menu.shown)return;
    final int row=menu.row;
    if(menu.tab==LabMenu.CONNECT){
      if(row==0)showPairing(false);
      if(row==1)menu.ask(LabMenu.FORGET);
      if(row==2)menu.ask(LabMenu.EXIT);
    }else if(menu.tab==LabMenu.FOCUS){
      if(row<focusModes.size())applyFocus(focusModes.get(row));
      else if("auto".equals(focusMode))focusOnce();
    }else if(row<MENU_PROFILES.length)queueProfile(MENU_PROFILES[row]);
  }
  void showPairing(boolean forget){
    if(pairing==null||cameraIp.length()==0){pairingUiError="Connect camera to saved router Wi-Fi";return;}
    pairingUiError="";
    if(forget){
      String token=LocalPairing.freshToken(pairingRandom);
      if(!getSharedPreferences("private-webcam",MODE_PRIVATE).edit().putString("stream-token",token).commit()){
        pairingUiError="Could not revoke access; try again";return;
      }
      pairing.replaceToken(token);
      stopStream();closeClients();
    }
    pairing.open();
  }
  void closeClients(){
    synchronized(clients){for(Socket p:clients)try{p.close();}catch(IOException ignored){}}
  }
  protected void onPause(){
    active=false;session++;stopStream();ui.removeCallbacks(watchWifi);ui.removeCallbacks(render);
    try{if(server!=null)server.close();}catch(IOException ignored){}server=null;
    LocalPairing gate=pairing;pairing=null;cameraIp="";pendingMode=null;switchingMode=null;
    if(gate!=null)gate.close();
    closeClients();
    keepSonyAwake(false);
    closeCamera();
    if(enabledWifi && wifi!=null)try{wifi.setWifiEnabled(false);}catch(Throwable ignored){}
    enabledWifi=false;
    super.onPause();
  }
}
