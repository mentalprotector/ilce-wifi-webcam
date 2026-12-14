using System.Diagnostics;
using System.Threading.Channels;

namespace SonyWifiWebcam.App;

internal enum FrameResult { Preview, Written, Rejected }

internal readonly record struct ReceiverStats(
    long Received, long JpegBytes, long Processed, long Written, long Replaced, long Rejected,
    double InputFps, double JpegMbps, double ProcessFps, double WriteFps,
    double MeanWorkMs, double PeakWorkMs, double PeakWaitMs, long Window)
{
    internal long Pending => Received - Processed - Replaced - Rejected;
}

// One per connection. Only the producer and the single decoder touch this meter.
// Bytes count trimmed JPEG data, not multipart headers, padding, TCP or Wi-Fi overhead.
internal sealed class ReceiverMeter
{
    private readonly object _gate = new();
    private long _received, _bytes, _processed, _written, _replaced, _rejected;
    private long _sampleTime, _receivedAtSample, _bytesAtSample, _processedAtSample, _writtenAtSample;
    private long _work, _workCount, _peakWork, _peakWait;
    private ReceiverStats _rates;

    internal void Received(int bytes)
    {
        lock (_gate)
        {
            _received++;
            _bytes += bytes;
        }
    }

    internal void Replaced() { lock (_gate) _replaced++; }

    internal ReceiverStats Finished(FrameResult result, long received, long started, long completed)
    {
        lock (_gate)
        {
            if (result == FrameResult.Rejected) _rejected++;
            else
            {
                _processed++;
                if (result == FrameResult.Written) _written++;
            }

            // Establish the first completed sample as t=0. Counting that frame in
            // the first interval would overstate a 25 fps stream as 26 writes/s.
            if (_processed + _rejected == 1)
            {
                _sampleTime = completed;
                _receivedAtSample = _received;
                _bytesAtSample = _bytes;
                _processedAtSample = _processed;
                _writtenAtSample = _written;
            }
            _peakWait = Math.Max(_peakWait, started - received);
            _peakWork = Math.Max(_peakWork, completed - started);
            _work += completed - started;
            _workCount++;
            double elapsed = (completed - _sampleTime) / (double)Stopwatch.Frequency;
            if (elapsed >= 1)
            {
                double ms = 1000d / Stopwatch.Frequency;
                _rates = _rates with
                {
                    InputFps = (_received - _receivedAtSample) / elapsed,
                    JpegMbps = (_bytes - _bytesAtSample) * 8e-6 / elapsed,
                    ProcessFps = (_processed - _processedAtSample) / elapsed,
                    WriteFps = (_written - _writtenAtSample) / elapsed,
                    MeanWorkMs = _work * ms / _workCount,
                    PeakWorkMs = _peakWork * ms,
                    PeakWaitMs = _peakWait * ms,
                    Window = _rates.Window + 1
                };
                _sampleTime = completed;
                _receivedAtSample = _received;
                _bytesAtSample = _bytes;
                _processedAtSample = _processed;
                _writtenAtSample = _written;
                _work = _workCount = _peakWork = _peakWait = 0;
            }
            return _rates with
            {
                Received = _received, JpegBytes = _bytes, Processed = _processed,
                Written = _written, Replaced = _replaced, Rejected = _rejected
            };
        }
    }
}

internal static class FramePump
{
    private readonly record struct Packet(byte[] Jpeg, long Arrived);

    // One JPEG decoding, at most one waiting. Never block the network on WIC, NV12,
    // a slow dispatcher or a camera consumer. Finish the last packet on normal EOF.
    internal static async Task Run(
        Func<Action<byte[]>, CancellationToken, Task> receive,
        Func<byte[], FrameResult> process,
        Action<ReceiverStats> report,
        CancellationToken cancel)
    {
        using var lifetime = CancellationTokenSource.CreateLinkedTokenSource(cancel);
        var meter = new ReceiverMeter();
        var queue = Channel.CreateBounded<Packet>(new BoundedChannelOptions(1)
        {
            SingleWriter = true, SingleReader = true, AllowSynchronousContinuations = false,
            FullMode = BoundedChannelFullMode.DropOldest
        }, _ => meter.Replaced());

        async Task Consume()
        {
            try
            {
                await foreach (var packet in queue.Reader.ReadAllAsync(lifetime.Token).ConfigureAwait(false))
                {
                    lifetime.Token.ThrowIfCancellationRequested();
                    long start = Stopwatch.GetTimestamp();
                    var result = process(packet.Jpeg);
                    var stats = meter.Finished(result, packet.Arrived, start, Stopwatch.GetTimestamp());
                    if (result != FrameResult.Rejected && !lifetime.IsCancellationRequested)
                        report(stats);
                }
            }
            catch
            {
                // A failed decoder must release a blocked ReadAsync, not wait for another JPEG.
                lifetime.Cancel();
                throw;
            }
        }

        Task consumer = Consume();
        try
        {
            await receive(jpeg =>
            {
                lifetime.Token.ThrowIfCancellationRequested();
                long now = Stopwatch.GetTimestamp();
                meter.Received(jpeg.Length);
                queue.Writer.TryWrite(new Packet(jpeg, now));
            }, lifetime.Token).ConfigureAwait(false);
        }
        finally
        {
            queue.Writer.TryComplete();
            // Always join the decoder, including on timeout/disconnect, before disposing the MMF.
            await consumer.ConfigureAwait(false);
        }
    }
}

// Coalesce pending previews independently of webcam output. A stalled dispatcher
// can own one image and one callback, never a queue of obsolete full-size bitmaps.
internal sealed class LatestPreview<T>(Action<Action> schedule, Action<T> display) where T : class
{
    private readonly object _gate = new();
    private T? _pending;
    private long _skipped;
    internal long Skipped { get { lock (_gate) return _skipped; } }

    internal void Post(T value)
    {
        bool scheduleOne;
        lock (_gate)
        {
            scheduleOne = _pending == null;
            if (!scheduleOne) _skipped++;
            _pending = value;
        }
        if (scheduleOne) schedule(Deliver);
    }

    private void Deliver()
    {
        T current;
        lock (_gate) { current = _pending!; _pending = null; }
        display(current);
    }
}
