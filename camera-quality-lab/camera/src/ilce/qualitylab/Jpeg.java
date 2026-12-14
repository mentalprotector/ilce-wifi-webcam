package ilce.qualitylab;

/** Bounded, allocation-free SOF and Sony padding check. Not a full JPEG decoder. */
final class Jpeg {
  static final int MAX_PAD=510;  // 512 byte tail including EOI, like the paired desktop.
  static final int MAX_W=2048, MAX_H=1536;

  static boolean inspect(FrameStream.Slot slot, int n) {
    final byte[] b=slot.packet;
    final int start=FrameStream.RESERVE;
    if(n<15||n>FrameStream.MAX_JPEG||u(b,start)!=255||u(b,start+1)!=216)return false;
    final int end=start+n;
    int pos=start+2, w=0, h=0;
    while(pos+4<=end) {
      if(u(b,pos++)!=255)return false;
      while(pos<end&&u(b,pos)==255)pos++;
      if(pos+3>end)return false;
      int tag=u(b,pos++);
      if(tag==0||tag==216||tag==217)return false;
      if(tag==1||(tag>=208&&tag<=215))continue;
      int length=word(b,pos);
      if(length<2||length>end-pos)return false;
      if(tag>=192&&tag<=207&&tag!=196&&tag!=200&&tag!=204) {
        if(w!=0||length<11||u(b,pos+2)!=8)return false;
        int channels=u(b,pos+7);
        if(channels<1||channels>4||length!=8+3*channels)return false;
        h=word(b,pos+3);w=word(b,pos+5);
        if(w<=0||h<=0||w>MAX_W||h>MAX_H)return false;
      }
      pos+=length;
      if(tag==218) {
        if(w==0||length<8||pos>=end-2)return false;
        // Byte stuffing excludes FF D9 from the encoded scan. Skip all APP/EXIF
        // segments above, then take the first EOI in the bounded Sony tail.
        for(int i=Math.max(pos+1,end-2-MAX_PAD);i<=end-2;i++){
          if(u(b,i)==255 && u(b,i+1)==217){
            slot.length=i+2-start;slot.padding=n-slot.length;
            slot.width=w;slot.height=h;
            return true;
          }
        }
        return false;
      }
    }
    return false;
  }
  private static int u(byte[] b,int i){return b[i]&255;}
  private static int word(byte[] b,int i){return (u(b,i)<<8)|u(b,i+1);}
  private Jpeg(){}
}
