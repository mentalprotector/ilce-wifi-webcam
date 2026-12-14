package ilce.qualitylab;

/**
 * Five-second throughput control, paired clients only. Zero reads from Sony's
 * frame API. Same TCP path as live preview, pre-generated non-image payload.
 */
final class LinkPattern {
  static final int COUNT=100, INTERVAL_MS=50;
  final byte[] packet;
  static int kib(String name){
    if("40".equals(name))return 40;
    if("48".equals(name))return 48;
    if("56".equals(name))return 56;
    if("64".equals(name))return 64;
    return 0;
  }
  LinkPattern(int kib,int sndbuf) {
    if(kib!=40&&kib!=48&&kib!=56&&kib!=64)throw new IllegalArgumentException("Invalid control size");
    packet=new byte[kib*1024];
    // Deterministic non-secret bytes, no frame or device memory.
    int state=0x5ab14c31;
    for(int i=24;i<packet.length;i++){
      state^=state<<13;state^=state>>>17;state^=state<<5;
      packet[i]=(byte)state;
    }
    packet[0]='I';packet[1]='L';packet[2]='C';packet[3]='1';
    put(16,packet.length);put(20,sndbuf);
  }
  void mark(int index,long relativeMs,long previousWriteMs){
    put(4,index);put(8,(int)relativeMs);put(12,(int)previousWriteMs);
  }
  private void put(int offset,int value){
    packet[offset]=(byte)(value>>>24);packet[offset+1]=(byte)(value>>>16);
    packet[offset+2]=(byte)(value>>>8);packet[offset+3]=(byte)value;
  }
}
