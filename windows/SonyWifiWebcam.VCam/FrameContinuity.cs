using System.Diagnostics;
namespace SonyWifiWebcam.VCam;

// Never promote a partially copied sample. After a successful frame, bridge
// short producer stalls; startup and prolonged outages still produce black.
internal sealed class FrameContinuity
{
    internal static readonly long HoldTicks = 3 * Stopwatch.Frequency;
    private byte[]? _good, _candidate;
    private long _lastGood;
    private bool _ready;

    internal unsafe byte[]? Read(int size, Func<nint, int, bool>? copy, long now)
    {
        if (_candidate?.Length != size)
        {
            _candidate = new byte[size]; _good = new byte[size]; _ready = false;
        }
        if (copy != null)
        {
            fixed (byte* p = _candidate)
            {
                for (int attempt = 0; attempt < 3; attempt++)
                {
                    if (copy((nint)p, size))
                    {
                        (_candidate, _good) = (_good, _candidate);
                        _lastGood = now; _ready = true;
                        break;
                    }
                    if (attempt < 2) Thread.SpinWait(100);
                }
            }
        }
        return _ready && now - _lastGood <= HoldTicks ? _good : null;
    }

    internal void Reset()
    {
        _ready = false;
        if (_good != null) Array.Clear(_good);
        if (_candidate != null) Array.Clear(_candidate);
    }
}

