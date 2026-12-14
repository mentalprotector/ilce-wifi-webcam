using System.Diagnostics;
using System.Text;
using SonyWifiWebcam.App;

int passed = 0;
void Check(bool ok, string description)
{
    if (!ok) throw new Exception("FAIL " + description);
    Console.WriteLine($"PASS {++passed,2}  {description}");
}
void Reject<T>(Action action, string description) where T : Exception
{
    try { action(); }
    catch (T) { Check(true, description); return; }
    Check(false, description);
}
static byte[] Header(int w, int h, byte sof = 0xc0) =>
[
    0xff, 0xd8,
    0xff, 0xe1, 0, 7, 0xff,0xc0,2,3,4, // fake SOF inside APP1
    0xff, 0xff, sof, 0, 11, 8, (byte)(h >> 8), (byte)h, (byte)(w >> 8), (byte)w, 1, 1, 17, 0,
    0xff, 0xd9
];
static byte[] Part(int index, byte[] jpg) =>
    Encoding.ASCII.GetBytes($"--test\r\nContent-Type: image/jpeg\r\nContent-Length: {jpg.Length + 127}\r\n" +
        $"X-ILCE-Seq: {index}\r\nX-ILCE-Capture-Ms: {index * 50}\r\nX-ILCE-Grab-Ms: 5\r\n" +
        "X-ILCE-Age-Ms: 3\r\nX-ILCE-Prev-Write-Ms: 14\r\nX-ILCE-Empty: 0\r\nX-ILCE-Bad: 0\r\nX-ILCE-Mode: HQ\r\n\r\n")
        .Concat(jpg).Concat(new byte[127]).Concat("\r\n"u8.ToArray()).ToArray();
var target = new CameraSize(1024, 768);
var wide = new ActiveArea(0, 96, 1024, 576);
var full = new ActiveArea(0, 0, 1024, 768);
Check(CameraSize.ReadJpeg(Header(1024, 768)) == target, "APP marker skipped, SOF0 native 1024×768");
Check(CameraSize.ReadJpeg(Header(1280, 720, 0xc2)) == new CameraSize(1280, 720), "SOF2 progressive 1280×720");
Check(CameraSize.ReadJpeg(Header(1920, 1080)).Supported &&
    !CameraSize.ReadJpeg(Header(1920, 1081)).Supported &&
    !CameraSize.ReadJpeg(Header(65535, 65535)).Supported &&
    !CameraSize.ReadJpeg(Header(0, 1)).Supported, "Geometry cap checked before allocating decoded images");
Reject<InvalidDataException>(() => CameraSize.ReadJpeg([0xff,0xd8,0xff,0xe1,0,1,0xff,0xd9]), "Invalid segment length");
Reject<InvalidDataException>(() => CameraSize.ReadJpeg(Header(1024, 768)[..20]), "Truncated SOF");
Reject<InvalidDataException>(() => CameraSize.ReadJpeg(Header(1024, 768, 0xda)), "Does not scan entropy bytes for dimensions");
Check(ActiveArea.Fit(target, target) == full, "Native 4:3 fast path");
Check(ActiveArea.Fit(new(1024, 576), target) == wide, "Movie mode: 1024×576 direct with 96px bars");
Check(ActiveArea.Fit(new(1280, 720), target) == wide &&
    ActiveArea.Fit(new(1920, 1080), target) == wide, "720p/1080p sources fit without stretching or cropping");
Check(ActiveArea.Fit(new(640, 480), target) == full, "Fallback preserves 4:3");
Check(ActiveArea.Fit(new(480, 640), target) == new ActiveArea(224, 0, 576, 768), "Portrait fit");
Check(ActiveArea.Fit(target, new(1280, 720)) == new ActiveArea(160, 0, 960, 720), "Fixed 16:9 output can also fit a 4:3 source");
Reject<ArgumentOutOfRangeException>(() => ActiveArea.Fit(new(1024, 576), new(1025, 769)), "Reject odd NV12 output dimensions");
var random = new Random(7531);
for (int i = 0; i < 10_000; i++)
{
    var input = new CameraSize(random.Next(16, 1921), random.Next(16, 1081));
    var area = ActiveArea.Fit(input, target);
    if (((area.X | area.Y | area.Width | area.Height) & 1) != 0 ||
        area.X < 0 || area.Y < 0 || area.Width < 2 || area.Height < 2 ||
        area.X + area.Width > target.Width || area.Y + area.Height > target.Height ||
        Math.Abs(area.Width + area.X * 2 - target.Width) > 2 ||
        Math.Abs(area.Height + area.Y * 2 - target.Height) > 2 ||
        Math.Abs(area.Width * input.Height - area.Height * input.Width) > Math.Max(input.Width, input.Height))
        throw new Exception("Invalid generated active area " + area + " from " + input);
}
Check(true, "10,000 seeded fits keep aspect within one pixel and NV12 alignment");
var surface = new Nv12Surface(target);
for (int i = 0; i < surface.Bgra.Length; i += 4) surface.Bgra[i + 2] = 255;
foreach (var area in new[] {full, wide, new ActiveArea(224, 0, 576, 768), full, wide, wide})
{
    var output = surface.Convert(area);
    int w = target.Width, h = target.Height;
    bool ok = output.Length == w * h * 3 / 2;
    for (int y = 0; y < h; y++)
    for (int x = 0; x < w; x++)
    {
        bool active = x >= area.X && x < area.X + area.Width && y >= area.Y && y < area.Y + area.Height;
        ok &= output[y * w + x] == (active ? 82 : 16);
        if (((x | y) & 1) != 0) continue;
        int offset = w * h + (y / 2) * w + x;
        ok &= output[offset] == (active ? 90 : 128) && output[offset + 1] == (active ? 240 : 128);
    }
    Check(ok, $"Y and UV fully verified after geometry change: {area.Width}×{area.Height}");
}
Reject<ArgumentOutOfRangeException>(() => surface.Convert(new(1, 0, 1022, 768)), "Odd NV12 offset rejected");

foreach (int fps in new[] { 15, 17, 20, 24, 25, 30 })
{
    var meter = new ReceiverMeter();
    ReceiverStats stats = default;
    for (int i = 0; i <= 3 * fps; i++)
    {
        long t = (long)i * Stopwatch.Frequency / fps;
        meter.Received(90_000);
        stats = meter.Finished(FrameResult.Written, t, t + Stopwatch.Frequency / 1000, t + Stopwatch.Frequency / 100);
        if (i == fps && (stats.Window != 1 || Math.Abs(stats.WriteFps - fps) > .001))
            throw new Exception("First-window rate bias");
    }
    Check(stats.Received == 3 * fps + 1 && stats.Written == stats.Received && stats.Pending == 0 &&
        stats.Window == 3 && Math.Abs(stats.InputFps - fps) < .001 && Math.Abs(stats.ProcessFps - fps) < .001 &&
        Math.Abs(stats.WriteFps - fps) < .001 && Math.Abs(stats.JpegMbps - .72 * fps) < .001 &&
        Math.Abs(stats.MeanWorkMs - 9) < .001 && Math.Abs(stats.PeakWaitMs - 1) < .001,
        $"Monotonic meter: {fps} fps, {.72 * fps:F2} Mb/s JPEG, 9 ms work, 1 ms wait");
}
var scheduled = new Queue<Action>();
var rendered = new List<string>();
var preview = new LatestPreview<string>(scheduled.Enqueue, rendered.Add);
for (int i = 0; i < 1_000; i++) preview.Post($"p{i}");
Check(scheduled.Count == 1 && preview.Skipped == 999, "Blocked dispatcher holds one pending update");
scheduled.Dequeue()();
preview.Post("next");
scheduled.Dequeue()();
Check(rendered.SequenceEqual(new[] { "p999", "next" }), "UI sees latest frame then resumes normally");

using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(15));
var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
using var resume = new ManualResetEventSlim();
var seen = new List<int>();
ReceiverStats last = default;
await FramePump.Run(async (send, token) =>
{
    send([0]);
    await started.Task.WaitAsync(token);
    for (int i = 1; i < 250; i++) send([(byte)i]);
    resume.Set();
}, jpeg =>
{
    if (jpeg[0] == 0)
    {
        started.TrySetResult();
        resume.Wait(timeout.Token);
    }
    seen.Add(jpeg[0]);
    return FrameResult.Written;
}, value => last = value, timeout.Token);
Check(seen.SequenceEqual(new[] {0, 249}) && last.Received == 250 && last.Replaced == 248 &&
    last.Processed == last.Written && last.Written == 2 && last.Pending == 0,
    "Decoder held: producer ingests 250 packets without waiting, stale 248 replaced, last frame drained");

var headers = new[] {Header(1024,768), Header(1024,576), Header(1280,720), Header(640,480), Header(1920,1080)};
var decoded = new List<CameraSize>();
using var ack = new SemaphoreSlim(0, 1);
await FramePump.Run(async (send, token) =>
{
    using var cts = CancellationTokenSource.CreateLinkedTokenSource(token);
    for (int i = 0; i < headers.Length; i++)
    {
        var data = Part(i, headers[i]).Concat("--test--\r\n"u8.ToArray()).ToArray();
        using var stream = new Fragmented(data);
        await CameraLink.ReadMjpeg(stream, "test", send, cts);
        await ack.WaitAsync(token);
    }
}, jpeg =>
{
    decoded.Add(CameraSize.ReadJpeg(jpeg));
    ack.Release();
    return decoded.Count == 2 ? FrameResult.Rejected : FrameResult.Preview;
}, value => last = value, timeout.Token);
Check(decoded.SequenceEqual(headers.Select(x=>CameraSize.ReadJpeg(x))) && last.Received == headers.Length &&
    last.Processed == 4 && last.Rejected == 1 && last.Replaced == 0 && last.Written == 0 && last.Pending == 0 &&
    last.JpegBytes == headers.Sum(x=>x.Length), "Fragmented camera metadata and aligned JPEGs: trimmed accounting, preview-only, recover from one rejected image");

try
{
    await FramePump.Run(async (send, token) => { send([1]); await Task.Delay(-1, token); },
        _ => throw new InvalidDataException("decoder failure"), _ => { }, timeout.Token);
    throw new Exception("Decoder failure swallowed");
}
catch (InvalidDataException ex) when (ex.Message == "decoder failure")
{
    Check(true, "Decoder failure cancels blocked socket and preserves the original error");
}
try
{
    await FramePump.Run((send, token) => { send([1]); throw new EndOfStreamException("network failure"); },
        _ => FrameResult.Preview, _ => { }, timeout.Token);
    throw new Exception("Network failure swallowed");
}
catch (EndOfStreamException ex) when (ex.Message == "network failure")
{
    Check(true, "Source failure joins worker and propagates");
}
using var stop = new CancellationTokenSource();
try
{
    await FramePump.Run(async (send, token) => { stop.Cancel(); await Task.Delay(-1, token); },
        _ => throw new Exception("Unexpected decoder invocation"), _ => { }, stop.Token);
    throw new Exception("Cancellation swallowed");
}
catch (OperationCanceledException) when (stop.IsCancellationRequested)
{
    Check(true, "Disconnect while idle releases reader and decoder");
}
var attempts = new List<CancellationToken>();
var backoffs = new List<int>();
var retries = new List<int>();
await StreamSession.Run((video, token) =>
{
    if (attempts.Any(t => !t.IsCancellationRequested)) throw new Exception("Stale UI callback allowed");
    attempts.Add(token);
    switch (attempts.Count)
    {
        case 1:
            video();
            return StreamSession.Network(() => throw new EndOfStreamException(), token);
        case 2:
            return StreamSession.Network(() => throw new HttpRequestException(), token);
        default:
            video();
            return Task.CompletedTask;
    }
}, retries.Add, timeout.Token, (delay, token) => { backoffs.Add(delay); return Task.CompletedTask; });
Check(attempts.Count == 3 && attempts.All(t=>t.IsCancellationRequested) &&
    retries.SequenceEqual(new[] {1,2}) && backoffs.SequenceEqual(new[] {350,1200}),
    "Bounded reconnect after valid video: previous preview invalidated, backoff then recovery");

static Task NoDelay(int delay, CancellationToken token) => Task.CompletedTask;
int failures = 0;
try
{
    await StreamSession.Run((video, token) =>
    {
        failures++;
        video();
        return StreamSession.Network(() => throw new OperationCanceledException("internal socket timeout"), token);
    }, _ => { }, timeout.Token, NoDelay);
    throw new Exception("Expected final timeout");
}
catch (OperationCanceledException ex) when (ex.Message == "internal socket timeout")
{
    Check(failures == 3, "At most two reconnects even when a flaky camera gives one frame per attempt");
}
foreach (var failure in new Exception[]
{
    new InvalidDataException("rejected saved pairing"),
    new UnsupportedCameraSize(new CameraSize(9999,9999)),
    new IOException("local output error"),
    new HttpRequestException("cannot reach camera before first video")
})
{
    int count = 0;
    try
    {
        await StreamSession.Run((video, token) =>
        {
            count++;
            if (failure is not HttpRequestException) video();
            if (failure.GetType() == typeof(IOException)) throw failure;
            return StreamSession.Network(() => throw failure, token);
        }, _ => { }, timeout.Token, NoDelay);
        throw new Exception("Expected error: " + failure.Message);
    }
    catch (Exception ex) when (ReferenceEquals(ex, failure))
    {
        Check(count == 1, $"No retry: {failure.GetType().Name}");
    }
}
using var abortRetry = new CancellationTokenSource();
int stoppedAttempts = 0;
try
{
    await StreamSession.Run((video, token) =>
    {
        stoppedAttempts++;
        video();
        return StreamSession.Network(() => throw new IOException(), token);
    }, _ => abortRetry.Cancel(), abortRetry.Token, NoDelay);
    throw new Exception("Cancellation ignored");
}
catch (OperationCanceledException) when (abortRetry.IsCancellationRequested)
{
    Check(stoppedAttempts == 1, "Explicit disconnect suppresses subsequent reconnects");
}

Console.WriteLine($"ReceiverSmoke: {passed} checks passed.");

sealed class Fragmented(byte[] source) : MemoryStream(source)
{
    public override ValueTask<int> ReadAsync(Memory<byte> b, CancellationToken token = default)
        => base.ReadAsync(b[..Math.Min(3, b.Length)], token);
}
