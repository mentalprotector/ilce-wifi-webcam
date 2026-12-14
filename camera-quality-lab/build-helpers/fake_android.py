"""Tiny Android test doubles generated ONLY in the host JVM's temporary source tree.
These classes are intentionally excluded from the Android build. No vendor binaries.
"""
from pathlib import Path

CLASS_FILES = {
    "android.graphics.Color": "public class Color {public static final int WHITE=-1;}",
    "android.os.Bundle": "public class Bundle {}",
    "android.os.SystemClock": """public class SystemClock {
        public static long uptimeMillis(){return System.nanoTime()/1000000;}
        public static long elapsedRealtime(){return uptimeMillis();}
    }""",
    "android.os.Handler": """
    import java.util.concurrent.*;
    import java.util.*;
    public class Handler {
        private final ScheduledThreadPoolExecutor q=new ScheduledThreadPoolExecutor(1);
        private final Map<Runnable,ScheduledFuture<?>> pending=new HashMap<>();
        public volatile Throwable failure;
        public synchronized void removeCallbacks(Runnable r){
            ScheduledFuture<?> f=pending.remove(r);if(f!=null)f.cancel(false);
        }
        public void post(Runnable r){postDelayed(r,0);}
        public void postAtTime(Runnable r,long at){postDelayed(r,Math.max(0,at-SystemClock.uptimeMillis()));}
        public synchronized void postDelayed(final Runnable r,long delay){
            pending.put(r,q.schedule(new Runnable(){public void run(){
              synchronized(Handler.this){pending.remove(r);}
              try{r.run();}catch(Throwable t){failure=t;}
            }},delay,TimeUnit.MILLISECONDS));
        }
        public void sync(final Runnable r)throws Exception{
          q.submit(r).get(4,TimeUnit.SECONDS);
          if(failure!=null)throw new AssertionError("UI callback failed");
        }
        public void shutdown(){q.shutdownNow();}
    }""",
    "android.net.wifi.WifiInfo": "public class WifiInfo { public int getIpAddress(){return 0;} }",
    "android.net.wifi.WifiManager": """
      public class WifiManager {
        public static final int WIFI_STATE_ENABLED=3,WIFI_STATE_ENABLING=2;
        public int getWifiState(){return WIFI_STATE_ENABLED;}
        public boolean setWifiEnabled(boolean state){throw new AssertionError("No host Wi-Fi writes");}
        public WifiInfo getConnectionInfo(){return null;}
      }
    """,
    "android.content.ComponentName": """public class ComponentName {
        public String getClassName(){return "ilce.qualitylab.Probe";}
    }""",
    "android.content.Intent": """public class Intent {
        public static final String ACTION_MAIN="main",CATEGORY_HOME="home";
        public static final int FLAG_ACTIVITY_NEW_TASK=1;
        public String action,value;
        public Intent(String a){action=a;}
        public Intent addCategory(String s){return this;}
        public Intent addFlags(int n){return this;}
        public Intent putExtra(String k,String v){value=v;return this;}
    }""",
    "android.content.SharedPreferences": """public class SharedPreferences {
        public class Editor {
            String pending;
            public Editor putString(String k,String v){pending=v;return this;}
            public boolean commit(){token=pending;return true;}
        }
        String token;
        public Editor edit(){return new Editor();}
        public String getString(String k,String d){return token==null?d:token;}
    }""",
    "android.content.Context": """public class Context {
        public static final String WIFI_SERVICE="wifi";
        public static final int MODE_PRIVATE=0;
        private final SharedPreferences preferences=new SharedPreferences();
        public Object getSystemService(String service){return null;}
        public SharedPreferences getSharedPreferences(String name,int flags){return preferences;}
        public Context getApplicationContext(){return this;}
        public String getPackageName(){return "ilce.qualitylab";}
        public ComponentName getComponentName(){return new ComponentName();}
    }""",
    "android.app.Activity": """
       import android.content.*;import android.os.*;import android.view.*;
       public class Activity extends Context {
         public volatile boolean sleepSuppressed;
         private final Window window=new Window();
         public Window getWindow(){return window;}
         public void setContentView(Object v){}
         public void onCreate(Bundle b){}
         protected void onPause(){}
         protected void onResume(){}
         public void finish(){}
         public void startActivity(Intent i){}
         public void sendBroadcast(Intent i){
            if(i.action.endsWith(".apo"))sleepSuppressed="APO/NO".equals(i.value);
         }
         public boolean onKeyDown(int k,KeyEvent e){return false;}
         public boolean onKeyUp(int k,KeyEvent e){return false;}
       }
    """,
    "android.hardware.Camera": """public class Camera {
       public static volatile int previews;
       public void setPreviewDisplay(android.view.SurfaceHolder s){}
       public void startPreview(){previews++;}
       public void stopPreview(){previews--;}
    }""",
    "android.view.KeyEvent": """public class KeyEvent {
       public static final int KEYCODE_BACK=1,KEYCODE_MENU=2,KEYCODE_DPAD_CENTER=3,KEYCODE_ENTER=4;
       public int getScanCode(){return 0;}public int getKeyCode(){return KEYCODE_DPAD_CENTER;}
       public int getRepeatCount(){return 0;}public boolean isCanceled(){return false;}
    }""",
    "android.view.Window": """public class Window {
       public int flags;public void addFlags(int f){flags|=f;}public void clearFlags(int f){flags&=~f;}
    }""",
    "android.view.WindowManager": """public class WindowManager {
       public static final class LayoutParams {public static final int FLAG_KEEP_SCREEN_ON=1;}
    }""",
    "android.view.Gravity": "public class Gravity {public static final int TOP=0;}",
    "android.view.SurfaceHolder": """public class SurfaceHolder {
       public interface Callback{}
       public static final int SURFACE_TYPE_PUSH_BUFFERS=3;
       public void setType(int t){}public void addCallback(Callback c){}
       public SurfaceHolder getSurface(){return this;}public boolean isValid(){return true;}
    }""",
    "android.view.SurfaceView": """public class SurfaceView {
       public SurfaceView(Object o){}private final SurfaceHolder h=new SurfaceHolder();
       public SurfaceHolder getHolder(){return h;}
    }""",
    "android.widget.TextView": """public class TextView {
       public TextView(Object o){}public void setTextSize(int n){}public void setTextColor(int n){}
       public void setBackgroundColor(int n){}public void setText(String s){text=s;}
       private String text="";public String getText(){return text;}
    }""",
    "android.widget.FrameLayout": """public class FrameLayout {
       public FrameLayout(Object o){}public void addView(Object v,LayoutParams p){}
       public static final class LayoutParams {public LayoutParams(int a,int b){}public LayoutParams(int a,int b,int c){}}
    }""",
    "android.util.Log": """public class Log {
       public static void i(String k,String v){}public static void d(String k,String v){}
       public static void w(String k,String v,Throwable t){}public static void e(String k,String v,Throwable t){}
    }""",
    "com.sony.scalar.sysutil.didep.Gpelibrary": """public class Gpelibrary {
       public enum GS_FRAMEBUFFER_TYPE {RGBA4444};
       public static void changeFrameBufferPixel(GS_FRAMEBUFFER_TYPE opt){}
    }""",
    "com.sony.scalar.hardware.CameraEx": """
       public class CameraEx {
         final android.hardware.Camera camera=new android.hardware.Camera();
         public boolean movie;
         public static int switched;
         public static class OpenOptions {
           int mode;
           public void setRecordingMode(int m){mode=m;}
           public void setInheritSetting(boolean b){}
           public void setPreview(boolean b){}
         }
         public interface OpenCallback {void onReopened(CameraEx c);}
         public static CameraEx open(int id,OpenOptions opt){return new CameraEx();}
         public android.hardware.Camera getNormalCamera(){return camera;}
         public void reopen(OpenOptions opt,OpenCallback callback){
            movie=opt.mode==1;switched++;callback.onReopened(this);
         }
         public void release(){}
       }""",
    "com.sony.scalar.hardware.CameraSequence": """
       import java.util.*;
       import java.util.concurrent.atomic.*;
       import java.nio.*;
       import java.awt.image.BufferedImage;
       import java.io.*;
       import javax.imageio.ImageIO;
       public class CameraSequence {
         public static class Options {
           public static final String PREVIEW_FRAME_WIDTH="w",PREVIEW_FRAME_HEIGHT="h",
             PREVIEW_FRAME_MAX_NUM="max",PREVIEW_FRAME_RATE="fps";
           final Map<String,Integer> v=new HashMap<>();
           public void setOption(String key,int val){v.put(key,val);}
         }
         public static final AtomicInteger created=new AtomicInteger(), released=new AtomicInteger(),
             openCount=new AtomicInteger(), closedCount=new AtomicInteger();
         public static volatile int counter;
         public static final class Frame {
           final byte[] payload;boolean closed;
           Frame(byte[] b){payload=b;created.incrementAndGet();}
           public int getSize(){return payload.length;}
           public int read(ByteBuffer b){
             if(!b.isDirect())throw new AssertionError("Expected direct buffer");
             b.put(payload);return payload.length;
           }
           public void release(){
             if(closed)throw new AssertionError("Double release");
             released.incrementAndGet();closed=true;
           }
         }
         CameraEx ex; boolean unsupported, closed; byte[][] frames;
         public static CameraSequence open(CameraEx ex){
           CameraSequence seq=new CameraSequence();seq.ex=ex;openCount.incrementAndGet();return seq;
         }
         public void startPreviewSequence(Options o)throws IOException{
           if(o.v.get("PREVIEW_FRAME_FORMAT")!=256||o.v.get("max")!=1||
                o.v.get("JPEG_COMPRESS_MAX_SIZE")>64)throw new AssertionError("Bad profile");
           int w=o.v.get("w"),h=o.v.get("h");
           if(w>1024){unsupported=true;return;} // a negative fixture, NOT Sony evidence
           if(h==0)h=ex.movie?576:w==1024?680:640;
           frames=new byte[4][];
           for(int i=0;i<frames.length;i++){
             BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
             java.awt.Graphics2D g=image.createGraphics();
             for(int stripe=0;stripe<w;stripe+=9){
               int v=(stripe+i*15)%255;
               g.setColor(new java.awt.Color(v,255-v,(stripe/2)%255));g.fillRect(stripe,0,9,h);
             }
             g.dispose();
             ByteArrayOutputStream data=new ByteArrayOutputStream();
             ImageIO.write(image,"jpg",data);
             byte[] jpg=data.toByteArray();
             frames[i]=Arrays.copyOf(jpg, jpg.length+new int[]{127,0,84,59}[i]);
           }
         }
         public Object[] getPreviewSequenceFrames(int n){
           if(closed)throw new AssertionError("Grab after release");
           if(unsupported)return new Object[0];
           counter++;
           // A deterministic empty return every 41st call exercises sparse retry.
           if(counter%41==0)return new Object[0];
           return new Object[]{new Frame(frames[counter%frames.length])};
         }
         public void stopPreviewSequence(){closed=true;}
         public void release(){closedCount.incrementAndGet();frames=null;}
         public void updatePreviewSequence(Options o){}
       }"""
}


def generate(root):
    for name, body in CLASS_FILES.items():
        package, cls = name.rsplit(".", 1)
        file = Path(root) / package.replace(".", "/") / (cls + ".java")
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text("package " + package + ";\n" + body + "\n", encoding="utf-8")
