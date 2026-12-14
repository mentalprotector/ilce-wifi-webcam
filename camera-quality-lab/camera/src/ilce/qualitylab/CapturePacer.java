package ilce.qualitylab;

/** UI Looper pacing with bounded phase correction; no busy spin or catch-up burst. */
final class CapturePacer {
  private int rate;
  private long due, earliestRetry;
  private boolean retry;
  void reset(){rate=0;due=earliestRetry=0;retry=false;}
  /**
   * start and end must both use Android uptimeMillis, the Handler time base.
   * Keep the original deadline if a grab finishes late. Never append a full
   * extra frame period to an already slow synchronous grab. A single empty
   * poll may be retried early, at most five times/sec in normal operation.
   */
  long after(long start,long end,int fps,boolean empty) {
    if(fps<1||fps>60||end<start)throw new IllegalArgumentException("Invalid capture clock");
    long period=(1000000+fps/2)/fps; // fixed-point microseconds
    if(rate!=fps||due==0){rate=fps;due=start*1000;retry=false;}
    if(!retry)due+=period;
    if(!retry&&empty&&end>=earliestRetry&&due/1000-end>=16){
      retry=true;earliestRetry=end+200;
      return end+8;
    }
    retry=false;
    long now=end*1000;
    if(due<now+2000)due=now+2000;
    // If the UI was delayed, don't follow two published frames in a burst.
    due=Math.max(due,start*1000+(period*2/3));
    return (due+500)/1000;
  }
}
