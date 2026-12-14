package ilce.qualitylab;

import android.hardware.Camera;
import android.view.KeyEvent;
import com.sony.scalar.hardware.CameraSequence;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public final class HostMenu {
  static int checks;
  static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);checks++;}
  static void key(Probe p,int k){
    check(p.onKeyDown(k,new KeyEvent()),"key down handled");
    check(p.onKeyUp(k,new KeyEvent()),"key up handled");
  }
  static void snap(Probe p,String name){
    try{
      BufferedImage im=new BufferedImage(480,320,BufferedImage.TYPE_INT_RGB);
      Graphics2D g=im.createGraphics();
      g.setPaint(new GradientPaint(0,0,new Color(72,101,114),480,320,new Color(45,48,62)));
      g.fillRect(0,0,480,320);
      g.setColor(new Color(112,146,153));g.fillRect(349,81,104,181);
      g.setColor(new Color(211,178,132));g.fillOval(370,114,64,64);
      g.setColor(new Color(34,63,76));g.fillOval(347,180,102,90);
      p.panel.onDraw(new android.graphics.Canvas(g));g.dispose();
      ImageIO.write(im,"png",new File(name));
    }catch(Exception e){throw new AssertionError(e);}
  }
  static void waitForProfile(final Probe p)throws Exception{
    long end=System.nanoTime()+7_000_000_000L;
    while(System.nanoTime()<end){
      final boolean[] done={false};
      p.ui.sync(new Runnable(){public void run(){done[0]=p.switchingMode==null;}});
      if(done[0])return;
      Thread.sleep(35);
    }
    throw new AssertionError("Profile switch timed out");
  }
  public static void main(String[] args) throws Exception {
    final Probe p=new Probe();
    try{
      p.ui.sync(new Runnable(){public void run(){
        p.onCreate(new android.os.Bundle());p.surfaceCreated(new android.view.SurfaceHolder());p.onResume();
        p.cameraIp="Fixture";
        check(!p.menu.shown,"preview is the first screen");
        check("Ready".equals(p.viewState()),"preview Ready without viewer");
        snap(p,"out/simulated-preview-ready.png");
        key(p,KeyEvent.KEYCODE_DPAD_RIGHT);key(p,KeyEvent.KEYCODE_DPAD_DOWN);
        key(p,KeyEvent.KEYCODE_DPAD_CENTER);key(p,KeyEvent.KEYCODE_BACK);key(p,KeyEvent.KEYCODE_DEL);
        check(!p.menu.shown&&p.menu.confirm==LabMenu.NONE&&p.pairing.display().code==null,
          "only MENU opens settings; no hidden actions");
        key(p,KeyEvent.KEYCODE_MENU);
        check(p.menu.shown&&p.menu.tab==LabMenu.CONNECT,"MENU opens Wi-Fi");
        check(p.onKeyUp(KeyEvent.KEYCODE_DPAD_CENTER,new KeyEvent()),"show pairing code");
        check(p.pairing.display().code!=null,"pair code opens");
        final String root=p.pairing.root();
        // Equivalent gate state of a real HTTP viewer: capture and socket owner leased by server.
        p.busy.set(true);
        final FrameStream current=new FrameStream(p.mode,new LocalPairing.Clock(){
          public long now(){return android.os.SystemClock.elapsedRealtime();}
        });
        p.capture=current;
        p.liveClient=new java.net.Socket();
        check("Connected".equals(p.viewState()),"preview Connected when viewer owns stream");
        key(p,KeyEvent.KEYCODE_BACK);
        check(!p.menu.shown&&p.capture==current&&p.liveClient!=null,"Back restores preview without disconnect");
        snap(p,"out/simulated-preview-connected.png");
        key(p,KeyEvent.KEYCODE_MENU);
        final Object sequence=p.sequence;
        key(p,KeyEvent.KEYCODE_DPAD_RIGHT);
        check(p.menu.tab==LabMenu.FOCUS,"Focus tab");
        check("Manual Focus (MF)".equals(p.rowLabel(2)),"explicit MF");
        key(p,KeyEvent.KEYCODE_DPAD_DOWN);key(p,KeyEvent.KEYCODE_DPAD_DOWN);
        check("auto".equals(p.focusMode),"navigation does not move lens");
        key(p,KeyEvent.KEYCODE_DPAD_CENTER);
        check("manual".equals(p.focusMode)&&p.tabSubtitle().startsWith("Turn the lens ring"),"MF readback and ring hint");
        snap(p,"out/simulated-focus.png");
        key(p,KeyEvent.KEYCODE_MENU);check(!p.menu.shown,"preview is visible");
        key(p,KeyEvent.KEYCODE_MENU);check(p.menu.shown,"preview toggles back");
        key(p,KeyEvent.KEYCODE_DPAD_UP);key(p,KeyEvent.KEYCODE_DPAD_UP);
        final Camera lens=p.camera;lens.refused=true;
        key(p,KeyEvent.KEYCODE_DPAD_CENTER);
        check(p.focusStatus.contains("did not apply")&&"manual".equals(p.focusMode),"no false readback");
        lens.refused=false;
        key(p,KeyEvent.KEYCODE_DPAD_CENTER);
        p.menu.row=p.focusModes.size();key(p,KeyEvent.KEYCODE_DPAD_CENTER);
        check(lens.triggerCount==1,"explicit one-shot AF");
        lens.awaitCallback=true;p.focusOnce();check(lens.triggerCount==2,"async one-shot AF requested");
        android.hardware.Camera.AutoFocusCallback old=lens.pending;
        lens.noManual=true;p.readFocus();
        check(!p.focusModes.contains("manual"),"unsupported MF not shown");
        p.applyFocus("manual");
        check("auto".equals(p.focusMode)&&p.focusStatus.contains("not reported"),"unsupported MF blocked");
        lens.noManual=false;p.readFocus();p.applyFocus("manual");
        old.onAutoFocus(true,lens);
        key(p,KeyEvent.KEYCODE_DPAD_RIGHT);
        check(p.menu.tab==LabMenu.STREAM,"Stream tab");
        key(p,KeyEvent.KEYCODE_DPAD_CENTER); // Motion selected, but no teardown.
        check("motion".equals(p.pendingMode.name)&&p.capture==current&&p.sequence==sequence&&current.active(),"profile deferred while PC views");
        check(root.equals(p.pairing.root()),"no pairing revocation");
        key(p,KeyEvent.KEYCODE_DPAD_DOWN);key(p,KeyEvent.KEYCODE_DPAD_CENTER);
        check(p.pendingMode==null,"select current to cancel pending");
        key(p,KeyEvent.KEYCODE_DPAD_UP);key(p,KeyEvent.KEYCODE_DPAD_CENTER);
        snap(p,"out/simulated-stream.png");
        try{p.liveClient.close();}catch(java.io.IOException e){throw new AssertionError(e);}
        p.liveClient=null;current.close();p.capture=null;p.busy.set(false);
        p.maybeApplyPending();
        check(p.switchingMode!=null,"idle test starts");
      }});
      waitForProfile(p);
      p.ui.sync(new Runnable(){public void run(){
        check("motion".equals(p.mode.name)&&p.capture==null&&!p.busy.get(),"profile applied and gate freed");
        check("manual".equals(p.focusMode),"profile switch keeps the same camera and MF mode");
        check(!p.focusStatus.contains("acquired"),"stale AF callback ignored");
        check("motion".equals(p.getSharedPreferences("private-webcam",0).getString("user-profile","")),"accepted profile persisted");
        CameraSequence.rejectCap=64;
        p.menu.row=2;key(p,KeyEvent.KEYCODE_DPAD_CENTER);
      }});
      waitForProfile(p);
      p.ui.sync(new Runnable(){public void run(){
        CameraSequence.rejectCap=0;
        check("motion".equals(p.mode.name)&&p.profileNote.contains("restored"),"empty source restored prior mode");
        check("motion".equals(p.getSharedPreferences("private-webcam",0).getString("user-profile","")),"failed profile not persisted");
        key(p,KeyEvent.KEYCODE_BACK);check(!p.menu.shown,"Back returns to preview from Stream");
        key(p,KeyEvent.KEYCODE_MENU);check(p.menu.shown&&p.menu.tab==LabMenu.STREAM,"reopen last tab");
        key(p,KeyEvent.KEYCODE_DEL);check(p.menu.confirm==LabMenu.EXIT,"delete asks before exit only in settings");
        key(p,KeyEvent.KEYCODE_BACK);check(p.menu.confirm==LabMenu.NONE&&p.menu.shown&&p.active,"cancel doesn't end stream");
        key(p,KeyEvent.KEYCODE_MENU);check(!p.menu.shown,"Menu closes settings, remains active");
        p.onPause();
      }});
      p.ui.sync(new Runnable(){public void run(){
        check(CameraSequence.openCount.get()==CameraSequence.closedCount.get(),"all native sequence lifetimes closed");
        check(CameraSequence.created.get()==CameraSequence.released.get(),"all native frames released");
        check(p.getWindow().flags==0&&!p.sleepSuppressed,"restore sleep");
      }});
      System.out.println("PASS: "+checks+" menu, focus, deferred stream profile, fallback, resource checks");
    }finally{p.ui.shutdown();}
  }
}
