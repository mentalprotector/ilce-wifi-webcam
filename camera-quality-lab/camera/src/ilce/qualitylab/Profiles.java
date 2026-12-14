package ilce.qualitylab;

/** Closed list. Deliberately no endpoint for arbitrary hardware options. */
final class Profiles {
  static final class Mode {
    final String name;
    final int w, h, fps, cap, rate1000, denom, sndBuf;
    final boolean movie, adaptive, sourceOnly;

    Mode(String name, int fps, int cap) {
      this(name,1024,768,fps,cap,30000,15,false,false,false,0);
    }
    Mode(String name, int w, int h, int fps, int cap, int rate1000, int denom,
         boolean movie, boolean adaptive, boolean sourceOnly, int sndBuf) {
      this.name=name; this.w=w; this.h=h; this.fps=fps;
      this.cap=cap; this.rate1000=rate1000; this.denom=denom;
      this.movie=movie; this.adaptive=adaptive; this.sourceOnly=sourceOnly; this.sndBuf=sndBuf;
    }
  }

  static final Mode DEFAULT=new Mode("balanced",24,48);
  static final Mode[] ALL=new Mode[]{
    // The enabled profiles alter only this app's preview session. No SD recording.
    DEFAULT, new Mode("stable",15,44),
    // Approximately the same nominal 960 KiB/s envelope, different trade-offs.
    new Mode("cadence",20,48), new Mode("motion",24,40), new Mode("detail",15,64),
    new Mode("light",20,40), new Mode("fine",18,52),
    // Explicit, higher-throughput experiments only (9.18 and 10.49 Mbit/s targets).
    new Mode("boost",20,56), new Mode("high",20,64),
    new Mode("adaptive",1024,768,24,48,30000,15,false,true,false,0),
    new Mode("tight",1024,768,20,48,30000,15,false,false,false,49152),
    new Mode("fw20",1024,768,20,48,20000,15,false,false,false,0),
    new Mode("fw25",1024,768,20,48,25000,15,false,false,false,0),
    new Mode("d10",1024,768,20,48,30000,10,false,false,false,0),
    new Mode("d20",1024,768,20,48,30000,20,false,false,false,0),
    // Geometry validation in the PC profiler, NOT for the 1024x768-only Windows beta.
    new Mode("natural",1024,0,20,48,30000,15,false,false,false,0),
    new Mode("smaller",960,0,20,48,30000,15,false,false,false,0),
    new Mode("wide",1024,0,20,48,30000,15,true,false,false,0),
    // Bounded camera-only probes; never start streaming a frontier size.
    new Mode("height720",1088,720,15,48,30000,15,false,false,true,0),
    new Mode("wide648",1152,648,15,48,30000,15,false,false,true,0),
    new Mode("width1280",1280,576,15,48,30000,15,false,false,true,0),
    new Mode("hd15",1280,720,15,48,15000,15,false,false,true,0)
  };
  static Mode byName(String name) {
    for(Mode mode:ALL) if(mode.name.equals(name))return mode;
    return null;
  }
  private Profiles(){}
}
