namespace SonyWifiWebcam.App;
internal static class Color
{
    // BGR32/BGRA -> limited-range NV12 (BT.601); 2x2 average chroma.
    internal static void Nv12(byte[] input,byte[] output,int w,int h)
    {
        int area=w*h;
        for(int y=0;y<h;y+=2) for(int x=0;x<w;x+=2) {
            int p=y*w+x,a=p*4,b=a+4,c=a+w*4,d=c+4;
            output[p]=Y(input,a); output[p+1]=Y(input,b);
            output[p+w]=Y(input,c); output[p+w+1]=Y(input,d);
            int blue=(input[a]+input[b]+input[c]+input[d]+2)>>2;
            int green=(input[a+1]+input[b+1]+input[c+1]+input[d+1]+2)>>2;
            int red=(input[a+2]+input[b+2]+input[c+2]+input[d+2]+2)>>2;
            int uv=area+(y/2)*w+x;
            output[uv]=(byte)(((-38*red-74*green+112*blue+128)>>8)+128);
            output[uv+1]=(byte)(((112*red-94*green-18*blue+128)>>8)+128);
        }
    }
    private static byte Y(byte[] x,int i) => (byte)(((66*x[i+2]+129*x[i+1]+25*x[i]+128)>>8)+16);
}
