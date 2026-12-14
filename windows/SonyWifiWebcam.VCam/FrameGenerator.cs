using System.Diagnostics;
using DirectN;
using SonyWifiWebcam.Core.Services;
using SonyWifiWebcam.VCam.Utilities;

namespace SonyWifiWebcam.VCam;

/// <summary>
/// Frame generator that reads NV12 frames from shared memory and delivers them directly
/// to the allocator sample. The COM server owns the Global\ shared memory buffer —
/// created at source activation time using dimensions from StreamConfig.
/// Falls back to a black test pattern when no live frame is available.
/// </summary>
public class FrameGenerator : IDisposable
{
    private bool _disposed;
    private ulong _frameCount;
    private SharedFrameBuffer? _sharedBuffer;
    private readonly FrameContinuity _continuity = new();
    private readonly object _frameLock = new();
    private Func<nint, int, bool>? _readFrame;
    private int _sharedPixelFormat = SharedFrameBuffer.PixelFormatNV12;

    public ulong FrameCount => _frameCount;

    // Not used in NV12-native path; kept for potential future GPU converter
    public void SetD3DManager(object manager, uint width, uint height) { }
    public void EnsureConverter(uint width, uint height) { }

    /// <summary>
    /// Create the shared memory buffer at source activation time (early, not lazy).
    /// </summary>
    public void CreateBuffer(StreamConfig? config)
    {
        if (_sharedBuffer != null) return;
        if (config == null || config.Width <= 0 || config.Height <= 0) return;

        try
        {
            _sharedBuffer = SharedFrameBuffer.CreateOwner(
                config.Width, config.Height,
                config.FpsNumerator, config.FpsDenominator,
                config.PixelFormat);
            _sharedPixelFormat = config.PixelFormat;
            _readFrame = _sharedBuffer.TryReadFrame;
            EventProvider.LogInfo($"SharedFrameBuffer created: {config.Width}x{config.Height} " +
                $"@ {config.FpsNumerator}/{config.FpsDenominator} fps, pixfmt={config.PixelFormat}");
        }
        catch (Exception ex)
        {
            EventProvider.LogError($"Failed to create shared buffer: {ex.Message}");
        }
    }

    /// <summary>
    /// Fill the allocator sample with live stream data (NV12 or RGB32).
    /// </summary>
    public IComObject<IMFSample> Generate(IComObject<IMFSample> sample, Guid format, uint width, uint height)
    {
        try
        {
            ArgumentNullException.ThrowIfNull(sample);

            int frameSize;
            if (format == MFConstants.MFVideoFormat_NV12)
                frameSize = (int)(width * height * 3 / 2);
            else
                frameSize = (int)(width * height * 4);

            // NV12→NV12: direct copy (zero conversion — fast path!)
            // Shared memory has NV12 data, output wants NV12 — just memcpy.
            if (format == MFConstants.MFVideoFormat_NV12 && _sharedPixelFormat == SharedFrameBuffer.PixelFormatNV12)
            {
                return DirectCopy(sample, width, height, frameSize);
            }

            // RGB32 requested but shared memory has NV12 — fallback to green
            return FillFallback(sample, format, width, height, frameSize);
        }
        catch (Exception e)
        {
            EventProvider.LogError(e.ToString());
            throw;
        }
    }

    /// <summary>
    /// Fast path: read NV12 from shared memory directly into allocator buffer.
    /// No per-frame cache copy — only caches on torn reads (rare).
    /// </summary>
    private unsafe IComObject<IMFSample> DirectCopy(IComObject<IMFSample> sample, uint width, uint height, int frameSize)
    {
        using var buffer = sample.GetBufferByIndex(0);

        buffer.WithLock((scanline, length, _) =>
        {
            if (length < frameSize) throw new InvalidOperationException("The NV12 sample buffer is too small.");
            lock (_frameLock)
            {
                var ready = _continuity.Read(frameSize, _readFrame, Stopwatch.GetTimestamp());
                if (ready != null) ready.AsSpan().CopyTo(new Span<byte>((void*)scanline, frameSize));
                else FillNV12Black(scanline, width, height);
            }
        });

        buffer.Object.SetCurrentLength((uint)frameSize).ThrowOnError();
        _frameCount++;
        return sample;
    }

    /// <summary>
    /// Convert NV12 for RGB32 requests, or fill black before the first good frame.
    /// </summary>
    private IComObject<IMFSample> FillFallback(IComObject<IMFSample> sample, Guid format, uint width, uint height, int frameSize)
    {
        using var buffer = sample.GetBufferByIndex(0);
        buffer.WithLock((scanline, length, _) =>
        {
            if (length < frameSize) throw new InvalidOperationException("The sample buffer is too small.");
            if (format == MFConstants.MFVideoFormat_NV12)
                FillNV12Black(scanline, width, height);
            else
                lock (_frameLock) FillRgb(scanline, (int)width, (int)height);
        });
        buffer.Object.SetCurrentLength((uint)frameSize).ThrowOnError();
        _frameCount++;
        return sample;
    }

    private unsafe void FillRgb(nint target, int width, int height)
    {
        int area = width * height;
        var dst = new Span<byte>((void*)target, area * 4);
        var src = _continuity.Read(area * 3 / 2, _readFrame, Stopwatch.GetTimestamp());
        if (src == null)
        {
            dst.Clear();
            for (int i = 3; i < dst.Length; i += 4) dst[i] = 255;
            return;
        }
        for (int y=0;y<height;y++)
        for (int x=0;x<width;x++)
        {
            int p=y*width+x, chroma=area+(y/2)*width+(x&~1), o=p*4;
            int l=298*(src[p]-16), u=src[chroma]-128, v=src[chroma+1]-128;
            dst[o]=(byte)Math.Clamp((l+516*u+128)>>8,0,255);
            dst[o+1]=(byte)Math.Clamp((l-100*u-208*v+128)>>8,0,255);
            dst[o+2]=(byte)Math.Clamp((l+409*v+128)>>8,0,255);
            dst[o+3]=255;
        }
    }

    /// <summary>NV12 black: Y=16 (limited range black), UV=128 (neutral chroma).</summary>
    private static unsafe void FillNV12Black(nint scanline, uint width, uint height)
    {
        byte* ptr = (byte*)scanline;
        uint ySize = width * height;
        uint uvSize = ySize / 2;
        new Span<byte>(ptr, (int)ySize).Fill(16);         // Y plane
        new Span<byte>(ptr + ySize, (int)uvSize).Fill(128); // UV plane
    }

    public void Reset() { lock (_frameLock) _continuity.Reset(); }

    public void Dispose()
    {
        if (!_disposed)
        {
            _disposed = true;
            lock (_frameLock)
            {
                _continuity.Reset();
                _readFrame = null;
                _sharedBuffer?.Dispose();
            }
            GC.SuppressFinalize(this);
        }
    }
}
