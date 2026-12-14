# Sony WiFi Webcam · Windows receiver

The desktop preview uses the decoded JPEG at its actual size. It accepts dimensions from 16 × 16 through 1920 × 1080 subject to the existing 1 MiB multipart limit. This is a receiver limit, not a claim that the camera can generate those sizes. The source must still be a supported WIC JPEG.

The Windows webcam remains a fixed **1024 × 768 NV12** output. It does not negotiate a new COM format. Examples:

| Camera JPEG | Image inside Windows webcam | Treatment |
|---|---|---|
| 1024 × 768 | 1024 × 768 | Same conversion as before |
| 1024 × 576 | 1024 × 576 | No resize; 96-pixel bars above and below |
| 1280 × 720 or 1920 × 1080 | 1024 × 576 | Fit down, keep aspect, same bars |
| 640 × 480 | 1024 × 768 | Fit up, no extra detail |

The status bar distinguishes **Source** and **Webcam**. Hover over the numbers for JPEG bytes, received, processed, discarded, copied to the webcam, skipped preview updates and processing / queue timing. Source Mb/s counts JPEG payload after alignment trimming, not radio traffic. Counts restart after reconnect. Rates use monotonic, roughly one-second windows; the first valid frame establishes the baseline. Webcam writes are not the calling application's frame rate.

Socket reception, WIC/NV12 conversion and UI presentation no longer run in lockstep. If conversion falls behind, one JPEG may wait while one decodes; the newest replaces the waiting image. The UI also holds at most one pending preview. This favors a live call over catching up on old frames. It does not increase the camera's native cadence. One invalid image with intact MJPEG framing can be skipped. Five consecutive invalid images stop the stream; malformed multipart boundaries, oversized input and missing JPEG delimiters fail immediately.

A lost transport can retry the **same private address and saved stream route** twice (350 ms, then 1200 ms) after the first valid decoded frame. Pairing never retries. Disconnect, a normal closing boundary, authentication refusal, invalid framing, unsupported geometry, and UI or conversion errors do not initiate retries. No image, token or URL is logged.

## Verification

Run from the Windows source directory using the .NET 10 SDK:

    dotnet run --project ProtocolSmoke -c Release
    dotnet run --project ReceiverSmoke -c Release
    dotnet run --project ReceiverWicSmoke -c Release -- --bench

The first two use in-memory fixtures, including a simulated blocked decoder. The third is Windows x64 only and uses synthetic JPEGs with WIC to verify preview dimensions, aspect fit, luma and chroma bars, unchanged native NV12 output, multipart input and background-thread conversion. The optional benchmark times the reference and new WIC pipelines, not Wi-Fi or Media Foundation. No COM registration or camera access is needed for these checks.

For manual acceptance, keep the same scene and network. Check one minute each at the known native mode and any new mode actually offered by the camera. Compare JPEG rate and source fps, replaced/invalid counts, processing time and picture aspect. Open the Windows camera in a calling app, verify image continuity separately, briefly interrupt Wi-Fi and confirm bounded recovery. Compare new and old settings by received frames, not the JPEG size requested or the Windows sample cadence.
