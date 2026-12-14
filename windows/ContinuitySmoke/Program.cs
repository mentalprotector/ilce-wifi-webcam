using SonyWifiWebcam.VCam;

const int Size = 24;
var frames = new FrameContinuity();
long t = 100;
Require(frames.Read(Size, null, t) == null, "startup does not leak old frames");
Require(frames.Read(Size, Fill(153, true), t)?.All(x => x == 153) == true, "fresh frame published");
Require(frames.Read(Size, Fill(7, false), t + 1)?.All(x => x == 153) == true, "failed copy does not overwrite previous frame");
Require(frames.Read(Size, null, t + FrameContinuity.HoldTicks - 1)?.All(x => x == 153) == true, "short outage keeps last good frame");
Require(frames.Read(Size, null, t + FrameContinuity.HoldTicks + 1) == null, "long outage returns no frame");
Require(frames.Read(Size, Fill(189, true), t + FrameContinuity.HoldTicks + 2)?.All(x => x == 189) == true, "recovers immediately");
frames.Reset();
Require(frames.Read(Size, null, t + FrameContinuity.HoldTicks + 3) == null, "stop clears any cached frame");
frames.Read(Size, Fill(100, true), t + FrameContinuity.HoldTicks + 4);
Require(frames.Read(Size + 4, null, t + FrameContinuity.HoldTicks + 5) == null, "format change invalidates cache");
static void Require(bool good, string description)
{
    if (!good) throw new InvalidOperationException(description);
    Console.WriteLine("PASS " + description);
}
static unsafe Func<nint,int,bool> Fill(byte value, bool result) => (dest, count) =>
{
    new Span<byte>((void*)dest, count).Fill(value);
    return result;
};

