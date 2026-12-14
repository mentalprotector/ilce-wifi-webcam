namespace SonyWifiWebcam.Core.Services;
public sealed class StreamConfig {
    public const int CameraWidth=1024,CameraHeight=768,CameraFps=20;
    public int Width { get; set; } = CameraWidth;
    public int Height { get; set; } = CameraHeight;
    public int FpsNumerator { get; set; } = CameraFps;
    public int FpsDenominator { get; set; } = 1;
    public int PixelFormat { get; set; } = SharedFrameBuffer.PixelFormatNV12;
    public static StreamConfig Load() => new();
}