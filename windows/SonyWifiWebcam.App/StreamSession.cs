using System.IO;
using System.Net.Http;
using System.Runtime.ExceptionServices;

namespace SonyWifiWebcam.App;

// Only transport failures after valid video are recoverable. Never retry a PIN,
// a rejected saved pairing, invalid framing, unsupported geometry, WIC, MMF or UI errors.
internal static class StreamSession
{
    internal const int RetryLimit = 2;
    private sealed class Interrupted(Exception cause) : Exception("Camera connection interrupted.", cause);

    internal static async Task Network(Func<Task> read, CancellationToken token)
    {
        try { await read().ConfigureAwait(false); }
        catch (Exception ex) when (!token.IsCancellationRequested &&
            ex is HttpRequestException or IOException or OperationCanceledException &&
            ex is not (InvalidDataException or UnsupportedCameraSize))
        {
            throw new Interrupted(ex);
        }
    }

    // Invoked on the UI context; each child stream runs off that context.
    internal static async Task Run(Func<Action, CancellationToken, Task> stream,
        Action<int> reconnecting, CancellationToken cancel,
        Func<int, CancellationToken, Task>? wait = null)
    {
        wait ??= Task.Delay;
        int seenVideo = 0;
        for (int retries = 0; ; retries++)
        {
            cancel.ThrowIfCancellationRequested();
            using var attempt = CancellationTokenSource.CreateLinkedTokenSource(cancel);
            try
            {
                await stream(() => Interlocked.Exchange(ref seenVideo, 1), attempt.Token);
                return; // Normal closing boundary is an intentional stop.
            }
            catch (Interrupted ex)
            {
                cancel.ThrowIfCancellationRequested();
                if (Volatile.Read(ref seenVideo) == 0 || retries >= RetryLimit)
                    ExceptionDispatchInfo.Capture(ex.InnerException!).Throw();
            }
            finally
            {
                // Invalidate queued UI work from the previous stream before reconnecting.
                attempt.Cancel();
            }
            cancel.ThrowIfCancellationRequested();
            reconnecting(retries + 1);
            await wait(retries == 0 ? 350 : 1200, cancel);
        }
    }
}
