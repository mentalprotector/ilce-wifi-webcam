using System.IO;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace SonyWifiWebcam.App;

internal static class CameraFrame
{
    internal static BitmapSource Decode(byte[] jpeg)
    {
        var size = CameraSize.ReadJpeg(jpeg);
        if (!size.Supported) throw new UnsupportedCameraSize(size);
        using var stream = new MemoryStream(jpeg, false);
        var decoder = new JpegBitmapDecoder(stream, BitmapCreateOptions.PreservePixelFormat, BitmapCacheOption.OnLoad);
        var frame = decoder.Frames[0];
        if (frame.PixelWidth != size.Width || frame.PixelHeight != size.Height)
            throw new InvalidDataException("JPEG dimensions changed during decoding.");
        frame.Freeze();
        return frame;
    }

    internal static byte[] Convert(BitmapSource frame, Nv12Surface output, out ActiveArea area)
    {
        area = output.Fit(new CameraSize(frame.PixelWidth, frame.PixelHeight));
        BitmapSource fitted = frame;
        if (frame.PixelWidth != area.Width || frame.PixelHeight != area.Height)
        {
            fitted = new TransformedBitmap(frame, new ScaleTransform(
                (double)area.Width / frame.PixelWidth, (double)area.Height / frame.PixelHeight));
            if (fitted.PixelWidth != area.Width || fitted.PixelHeight != area.Height)
                throw new InvalidDataException("Could not fit the webcam frame.");
        }
        if (fitted.Format != PixelFormats.Bgr32 && fitted.Format != PixelFormats.Bgra32)
            fitted = new FormatConvertedBitmap(fitted, PixelFormats.Bgr32, null, 0);
        fitted.CopyPixels(output.Bgra, area.Width * 4, 0);
        return output.Convert(area);
    }
}
