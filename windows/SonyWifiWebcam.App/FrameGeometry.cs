using System.Buffers.Binary;
using System.IO;

namespace SonyWifiWebcam.App;

internal readonly record struct CameraSize(int Width, int Height)
{
    internal const int MaxWidth = 1920, MaxHeight = 1080;
    internal bool Supported => Width is >= 16 and <= MaxWidth && Height is >= 16 and <= MaxHeight;
    public override string ToString() => $"{Width} × {Height}";

    // Read the JPEG frame header before asking WIC to inflate untrusted image data.
    // Skip APP/EXIF and other counted segments, never scan entropy data for a marker.
    internal static CameraSize ReadJpeg(ReadOnlySpan<byte> bytes)
    {
        if (bytes.Length < 4 || bytes[0] != 0xff || bytes[1] != 0xd8)
            throw new InvalidDataException("Missing JPEG start marker.");

        int p = 2;
        while (p < bytes.Length && bytes[p] == 0xff)
        {
            while (p < bytes.Length && bytes[p] == 0xff) p++;
            if (p >= bytes.Length) break;
            int marker = bytes[p++];
            if (marker is 0 or 0xda or 0xd8 or 0xd9) break;
            if (marker is 1 or >= 0xd0 and <= 0xd7) continue;
            if (bytes.Length - p < 2) break;
            int length = BinaryPrimitives.ReadUInt16BigEndian(bytes[p..]);
            if (length < 2 || length > bytes.Length - p) break;
            if (marker is >= 0xc0 and <= 0xc3 or >= 0xc5 and <= 0xc7 or >= 0xc9 and <= 0xcb or >= 0xcd and <= 0xcf)
            {
                if (length < 8 || bytes[p + 7] == 0 || length != 8 + 3 * bytes[p + 7]) break;
                return new CameraSize(BinaryPrimitives.ReadUInt16BigEndian(bytes[(p + 5)..]),
                    BinaryPrimitives.ReadUInt16BigEndian(bytes[(p + 3)..]));
            }
            p += length;
        }
        throw new InvalidDataException("Missing or invalid JPEG frame header.");
    }
}

internal sealed class UnsupportedCameraSize(CameraSize size) : IOException
{
    internal CameraSize Size { get; } = size;
}

internal readonly record struct ActiveArea(int X, int Y, int Width, int Height)
{
    // NV12 chroma covers 2x2 luma blocks. Round the active area to even dimensions
    // and keep both offsets even; at most a two-pixel difference between the bars.
    internal static ActiveArea Fit(CameraSize source, CameraSize target)
    {
        if (!source.Supported || !target.Supported || (target.Width | target.Height) % 2 != 0)
            throw new ArgumentOutOfRangeException(nameof(source), "Unsupported image geometry.");
        int w = target.Width, h = target.Height;
        if (source.Width * h > source.Height * w)
            h = NearestEven(source.Height * w, source.Width);
        else
            w = NearestEven(source.Width * h, source.Height);
        return new ActiveArea((target.Width - w) / 2 & ~1, (target.Height - h) / 2 & ~1, w, h);
    }

    private static int NearestEven(int numerator, int denominator)
        => Math.Max(2, (numerator + denominator) / (2 * denominator) * 2);
}

// The COM camera owns a fixed-size NV12 surface. Only the output is fitted;
// the preview retains the camera's full native resolution and aspect ratio.
internal sealed class Nv12Surface
{
    private readonly CameraSize _target;
    private readonly byte[] _frame;
    private byte[]? _inner;
    private ActiveArea _previous;

    internal Nv12Surface(CameraSize target)
    {
        if (!target.Supported || ((target.Width | target.Height) & 1) != 0)
            throw new ArgumentOutOfRangeException(nameof(target));
        _target = target;
        Bgra = new byte[target.Width * target.Height * 4];
        _frame = new byte[target.Width * target.Height * 3 / 2];
    }

    internal byte[] Bgra { get; }
    internal ActiveArea Fit(CameraSize input) => ActiveArea.Fit(input, _target);

    internal byte[] Convert(ActiveArea area)
    {
        int w = _target.Width, h = _target.Height;
        if (((area.X | area.Y | area.Width | area.Height) & 1) != 0 ||
            area.Width < 2 || area.Width > w || area.Height < 2 || area.Height > h ||
            area.X < 0 || area.Y < 0 || area.X > w - area.Width || area.Y > h - area.Height)
            throw new ArgumentOutOfRangeException(nameof(area));
        if (area.Width == w && area.Height == h)
        {
            Color.Nv12(Bgra, _frame, w, h);
            _previous = area;
            return _frame;
        }

        if (_previous != area)
        {
            _frame.AsSpan(0, w * h).Fill(16);
            _frame.AsSpan(w * h).Fill(128);
            _previous = area;
        }
        _inner ??= new byte[_frame.Length];
        Color.Nv12(Bgra, _inner, area.Width, area.Height);
        CopyPlane(0, area.Y * w + area.X, area.Height);
        CopyPlane(area.Width * area.Height, w * h + area.Y / 2 * w + area.X, area.Height / 2);
        return _frame;

        void CopyPlane(int src, int dst, int rows)
        {
            if (area.Width == w)
            {
                Buffer.BlockCopy(_inner, src, _frame, dst, rows * w);
                return;
            }
            for (int row = 0; row < rows; row++)
                Buffer.BlockCopy(_inner, src + row * area.Width, _frame, dst + row * w, area.Width);
        }
    }
}
