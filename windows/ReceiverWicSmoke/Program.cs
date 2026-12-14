using System.Diagnostics;
using System.IO;
using System.Text;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using SonyWifiWebcam.App;
using NvColor = SonyWifiWebcam.App.Color;

// Synthetic local Windows WIC validation only. No camera, registration, network,
// user images or admin privileges. Leaves no JPEGs on disk.
internal static class Program
{
    private static readonly CameraSize Target = new(1024, 768);
    private static readonly CameraSize[] Inputs =
        [Target, new(1024, 576), new(1280, 720), new(1920, 1080), new(640, 480), new(480, 640), Target];

    [STAThread]
    public static void Main(string[] args)
    {
        var images = Inputs.Select(SyntheticJpeg).ToArray();
        var surface = new Nv12Surface(Target);
        int iterations = args.Contains("--bench") ? 100 : 0;
        for (int i = 0; i < images.Length; i++)
        {
            var bytes = images[i];
            var input = Inputs[i];
            var source = CameraFrame.Decode(bytes);
            Assert(source.IsFrozen && source.PixelWidth == input.Width && source.PixelHeight == input.Height,
                "Invalid decoded preview");
            var nv12 = CameraFrame.Convert(source, surface, out var area);
            Assert(area == ActiveArea.Fit(input, Target), "Output dimensions");
            Assert(nv12.Length == Target.Width * Target.Height * 3 / 2, "NV12 byte size");
            Validate(nv12, area);
            if (input == Target)
            {
                var oldBgra = new byte[Target.Width * Target.Height * 4];
                var oldNv12 = new byte[nv12.Length];
                Reference(bytes, oldBgra, oldNv12);
                Assert(oldNv12.SequenceEqual(nv12), "Original 1024×768 conversion changed");
                if (iterations > 0 && i == 0)
                    Bench("reference native", () => Reference(bytes, oldBgra, oldNv12), iterations);
            }
            Console.WriteLine($"PASS WIC {input} ({bytes.Length:N0} bytes) → {Target}, active {area.Width} × {area.Height} at {area.X},{area.Y}");
            if (iterations > 0 && i < images.Length - 1)
                Bench("receiver " + input, () => CameraFrame.Convert(CameraFrame.Decode(bytes), surface, out _), iterations);
        }
        try
        {
            CameraFrame.Decode([0xff,0xd8,0xff,0xc0,0,11,8,255,255,255,255,1,1,17,0,0xff,0xd9]);
            throw new Exception("Oversized source passed");
        }
        catch (UnsupportedCameraSize)
        {
            Console.WriteLine("PASS oversized dimensions rejected before WIC");
        }
        DesktopWorker(images).GetAwaiter().GetResult();
        Console.WriteLine("PASS synthetic Windows receiver; no COM/camera/real Wi-Fi exercised");
    }

    private static void Assert(bool value, string message)
    {
        if (!value) throw new Exception("FAIL " + message);
    }

    private static byte[] SyntheticJpeg(CameraSize size)
    {
        int w = size.Width, h = size.Height;
        var pixels = new byte[w * h * 4];
        var random = new Random(7531);
        for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++)
        {
            int p = (y * w + x) * 4;
            int value = random.Next(24);
            pixels[p] = (byte)((x < w / 2 ? 72 : 195) + value);
            pixels[p + 1] = (byte)(56 + 110 * y / h + value);
            pixels[p + 2] = (byte)((x < w / 2 ? 210 : 45) + value);
            pixels[p + 3] = 255;
        }
        var bitmap = BitmapSource.Create(w, h, 96, 96, PixelFormats.Bgr32, null, pixels, w * 4);
        var encoder = new JpegBitmapEncoder { QualityLevel = 84 };
        encoder.Frames.Add(BitmapFrame.Create(bitmap));
        using var output = new MemoryStream();
        encoder.Save(output);
        return output.ToArray();
    }

    private static void Validate(byte[] frame, ActiveArea area)
    {
        int width = Target.Width, height = Target.Height;
        for (int y = 0; y < height; y++)
        for (int x = 0; x < width; x++)
        {
            bool active = x >= area.X && x < area.X + area.Width && y >= area.Y && y < area.Y + area.Height;
            var luma = frame[y * width + x];
            if (active) Assert(luma > 30, "Unexpected black inside active area");
            else
            {
                Assert(luma == 16, "Non-black Y bar");
                Assert(frame[width * height + (y / 2) * width + x] == 128, "Non-neutral chroma bar");
            }
        }
        int chroma = width * height + (area.Y + area.Height / 2) / 2 * width + area.X;
        int left = chroma + (area.Width / 4 & ~1);
        int right = chroma + (area.Width * 3 / 4 & ~1);
        Assert(frame[left] < 128 && frame[left + 1] > 128 && frame[right] > 128 && frame[right + 1] < 128,
            "Unexpected orientation or UV order");
    }

    private static void Reference(byte[] bytes, byte[] bgra, byte[] nv12)
    {
        using var stream = new MemoryStream(bytes, false);
        var image = new JpegBitmapDecoder(stream, BitmapCreateOptions.PreservePixelFormat, BitmapCacheOption.OnLoad).Frames[0];
        if (image.Format == PixelFormats.Bgr32 || image.Format == PixelFormats.Bgra32)
            image.CopyPixels(bgra, Target.Width * 4, 0);
        else new FormatConvertedBitmap(image, PixelFormats.Bgr32, null, 0).CopyPixels(bgra, Target.Width * 4, 0);
        NvColor.Nv12(bgra, nv12, Target.Width, Target.Height);
        image.Freeze();
    }

    private static void Bench(string name, Action work, int iterations)
    {
        for (int i = 0; i < 10; i++) work();
        var elapsed = new double[iterations];
        for (int i = 0; i < elapsed.Length; i++)
        {
            long start = Stopwatch.GetTimestamp();
            work();
            elapsed[i] = Stopwatch.GetElapsedTime(start).TotalMilliseconds;
        }
        Array.Sort(elapsed);
        Console.WriteLine($"BENCH {name}: n={iterations}, p50={elapsed[iterations / 2]:F2}ms, p95={elapsed[iterations * 95 / 100 - 1]:F2}ms, peak={elapsed[^1]:F2}ms; WIC decode + fit + NV12, no transport");
    }

    private static async Task DesktopWorker(byte[][] images)
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(30));
        using var ack = new SemaphoreSlim(0, 1);
        var surface = new Nv12Surface(Target);
        int n = 0;
        ReceiverStats total = default;
        await FramePump.Run(async (send, token) =>
        {
            using var linked = CancellationTokenSource.CreateLinkedTokenSource(token);
            foreach (var bytes in images)
            {
                using var input = new MemoryStream();
                input.Write(Encoding.ASCII.GetBytes($"--test\r\nContent-Type: image/jpeg\r\nContent-Length: {bytes.Length + 127}\r\nX-ILCE-Seq: 1\r\n\r\n"));
                input.Write(bytes);
                input.Write(new byte[127]);
                input.Write("\r\n--test--\r\n"u8);
                input.Position = 0;
                await CameraLink.ReadMjpeg(input, "test", send, linked);
                await ack.WaitAsync(token);
            }
        }, jpeg =>
        {
            var frame = CameraFrame.Decode(jpeg);
            var nv12 = CameraFrame.Convert(frame, surface, out var area);
            Assert(area == ActiveArea.Fit(Inputs[n++], Target), "Wrong input on worker");
            Validate(nv12, area);
            ack.Release();
            return FrameResult.Written;
        }, stats => total = stats, timeout.Token);
        Assert(n == images.Length && total.Received == n && total.Written == n && total.Replaced == 0 &&
            total.JpegBytes == images.Sum(jpeg => jpeg.Length), "Worker accounting mismatch");
        Console.WriteLine($"PASS simulated multipart → background WIC → fitted NV12 for {n} in-session size changes");
    }
}
