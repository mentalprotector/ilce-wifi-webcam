package ilce.qualitylab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.Random;

/**
 * Deterministic service model using the shipping camera code for scheduling,
 * slot ownership, skip counters and adaptation. A bounded sender is represented
 * by an explicit completion delay; no synthetic result is a measured Wi-Fi rate.
 */
public final class FlowModel {
  static final class Clock implements LocalPairing.Clock {
    long ms=1000;public long now(){return ms;}
  }
  static final class Series {
    final ArrayList<Long> v=new ArrayList<Long>();
    long last,count;
    void add(long t){if(last!=0)v.add(t-last);last=t;count++;}
    long p(double fraction){
      if(v.isEmpty())return -1;
      Collections.sort(v);
      return v.get(Math.max(0,(int)Math.ceil(fraction*v.size())-1));
    }
  }
  static final long NEVER=Long.MAX_VALUE;
  static void execute(String profile, double goodput, int scene, boolean legacyCadence, int seed){
    final Clock t=new Clock();final Profiles.Mode mode=Profiles.byName(profile);
    final FrameStream stream=new FrameStream(mode,t);
    final CapturePacer pacer=new CapturePacer();
    final long end=121000;
    final Random rng=new Random(seed);
    final Series acquired=new Series(), received=new Series(), age=new Series();
    long next=1000,start=0,ready=NEVER,finish=NEVER,writeStart=0,seen=0,weight=0;
    long drop=0,legacyNext=0;
    FrameStream.Slot writing=null;
    try{
      while(stream.active()){
        long event=Math.min(next,Math.min(ready,finish));
        if(event>end||event==NEVER)break;
        t.ms=event;
        if(t.ms==finish){
          long elapsed=t.ms-writeStart;
          age.v.add(t.ms-stream.epoch-writing.captureMs);
          received.add(t.ms);weight+=writing.length;
          stream.sent(writing,elapsed);stream.release(writing);
          writing=null;finish=NEVER;
        }
        if(!stream.active())break;
        if(t.ms==next){
          start=t.ms;next=NEVER;
          // 8–14 ms acquisition; a periodic synchronous source stall in scene 2 only.
          long grab=8+rng.nextInt(7);
          if(scene==2&&acquired.count%23==7)grab+=70;
          ready=t.ms+grab;
        }
        if(t.ms==ready){
          FrameStream.Slot slot=stream.reserve();
          slot.width=mode.w;slot.height=mode.h;
          // Logically assume complete JPEGs using 80–98% of the requested cap.
          slot.length=(int)(mode.cap*1024*(.8+.18*rng.nextDouble()));
          stream.publish(slot,t.ms-stream.epoch,t.ms-start);
          acquired.add(t.ms);ready=NEVER;
          if(legacyCadence){
            int period=(1000+mode.fps/2)/mode.fps;
            if(legacyNext==0||Math.abs(legacyNext-t.ms)>period)legacyNext=t.ms;
            legacyNext=Math.max(legacyNext+period,t.ms+2);
            next=legacyNext;
          }else next=pacer.after(start,t.ms,stream.fps(),false);
        }
        if(writing==null&&(writing=stream.take(seen,0))!=null){
          drop+=writing.seq-seen-1;
          seen=writing.seq;writeStart=t.ms;
          // Simplified one-server transport, no kernel queue, no TCP retransmission
          // model. Scene 1 and 2 have 3 s of congestion per 12 s and a 110 ms spike.
          double current=goodput;
          if(scene==1||scene==2){
            if(((t.ms-1000)%12000)>=9000)current*=.65;
          }
          long ms=Math.max(1,Math.round((writing.length+280)*8/(current*1000)));
          if((scene==1||scene==2)&&received.count%149==148)ms+=110;
          finish=t.ms+ms;
        }
      }
      String status=!stream.active()?"guard_stop":"complete";
      double span=(t.ms-1000)/1000.0;
      System.out.printf(Locale.US,"%s,%s,%.1f,%d,%s,%.3f,%.3f,%.3f,%.3f,%d,%d,%d,%d,%d%n",
        legacyCadence?"beta_pacer":"lab_pacer",profile,goodput,scene,status,span,
        acquired.count/span,received.count/span,weight*8.0/span/1000000,
        received.p(.95),received.p(.99),age.p(.95),drop,stream.fps());
    }catch(Exception e){throw new AssertionError(e);}
    finally{stream.close();}
  }
  public static void main(String[] args){
    System.out.println("scheduler,profile,goodput_mbps,scene,status,simulated_seconds,acquired_per_sec,delivered_per_sec,payload_mbps,p95_arrival_ms,p99_arrival_ms,p95_simulated_age_ms,skips,final_target");
    int trials=args.length==0?1:Integer.parseInt(args[0]);
    if(trials<1||trials>128)throw new IllegalArgumentException("Expected 1..128 seeds");
    for(int trial=0;trial<trials;trial++)for(double cap:new double[]{5,6.8,8,9,10.5,12,16}){
      for(int scene=0;scene<3;scene++){
        for(String profile:new String[]{"balanced","cadence","motion","detail","fine","light","stable","adaptive","boost","high"}){
          execute(profile,cap,scene,false,71597+trial);
        }
        execute("balanced",cap,scene,true,71597+trial);
      }
    }
  }
}
