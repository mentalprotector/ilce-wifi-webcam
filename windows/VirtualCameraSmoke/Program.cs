using System.Diagnostics;
using SonyWifiWebcam.Core.Services;
using SonyWifiWebcam.VCam;

if (!OperatingSystem.IsWindows()) return 2;
int seconds = args.Length == 1 && int.TryParse(args[0], out int a) ? Math.Clamp(a, 5, 120) : 25;
using var camera = new VirtualCameraManager();
try {camera.Start();}
catch (Exception ex) {Console.Error.WriteLine($"CAMERA_START_ERROR 0x{ex.HResult:X8} {ex.Message}");return 2;}
Console.WriteLine("CAMERA_START_OK: open the Sony WiFi Webcam device before timeout");
const int w=StreamConfig.CameraWidth,h=StreamConfig.CameraHeight,area=w*h;
byte[] nv12=new byte[area*3/2];
Array.Fill(nv12,(byte)128,area,area/2);
var clock=Stopwatch.StartNew();
SharedFrameBuffer? writer=null;
int n=0;
try {
  while (clock.Elapsed.TotalSeconds<seconds) {
    writer??=SharedFrameBuffer.OpenWriter();
    if(writer!=null){
      if(n==0) Console.WriteLine("MEDIA_CONSUMER_ACTIVE");
      for(int y=0;y<h;y++)for(int x=0;x<w;x++)
        nv12[y*w+x]=(byte)(16+((x/8+y/8+n*3)%220));
      writer.WriteFrame(nv12);
      n++;
    }
    Thread.Sleep(45);
  }
  Console.WriteLine($"SYNTHETIC_FRAMES_WRITTEN={n}");
  return n>1?0:3;
}
finally{writer?.Dispose();}
