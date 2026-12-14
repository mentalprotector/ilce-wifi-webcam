# Sony α5000 Wi-Fi Webcam

**English** · [Русский](README.ru.md)

Connect your Sony α5000 (ILCE-5000) to your Windows PC as a webcam over Wi-Fi.

**0.10 Beta:** 1024 × 768. On the tested α5000, the receiver showed **23 fps at 8.3 Mb/s**, up from about **17 fps** in 0.9. These are measurements from one setup, not guaranteed rates. Native 1280 × 720 is not confirmed.

## What changed

- A faster camera-to-PC pipeline: Windows keeps the newest frame instead of letting old frames queue behind the preview.
- A simpler English-first app shows the incoming resolution, FPS, and bitrate separately from the webcam output. The preview preserves the original aspect ratio.
- The Windows virtual camera reuses its frame pool so the feed no longer stalls after a short burst. It keeps the last good frame through brief read failures and advertises the correct video format to Windows.

## Install

1. Download the camera APK and the Windows x64 ZIP from [0.10 Beta](https://github.com/mentalprotector/ilce-wifi-webcam/releases/tag/v0.10.0-beta.1). On Windows 11 x64 (22H2 or newer), install the [.NET Desktop Runtime 10 x64](https://dotnet.microsoft.com/en-us/download/dotnet/10.0#runtime-desktop-10.0) if needed.
2. On the charged Sony, save your network via **Wireless → Access Point Set.** [OpenMemories: Tweak](https://github.com/ma1co/OpenMemories-Tweak) is recommended for keeping Wi-Fi connected: **Developer → Enable Wifi**. ADB and Telnet are not needed.
3. Connect the Sony over USB. Open [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) ([Windows download](https://github.com/ma1co/Sony-PMCA-RE/releases/latest)), choose **Install app → Open apk…**, and select `ILCE-Quality-Lab-0.10-Beta.apk`. If the camera is not detected, try **Setup → USB Connection → Mass Storage**. If PMCA returns **505 / Low battery for install**, charge the battery and retry.
4. Extract the entire Windows ZIP. Close the old receiver and any app using its camera, run **Install camera.cmd** and approve the Windows prompt. Then run **App/SonyWifiWebcam.App.exe** normally. If the old component is still in use, restart Windows and run the installer before opening a camera app.
5. On the Sony, open **ILCE Quality Lab** (not the older **ILCE WiFi Pair**) and press the wheel's center button. Enter the camera's IP **without `:8080`** and its six-digit code in the Windows app. It expires after 90 seconds. When the preview appears, click **Enable webcam** and select **Sony WiFi Webcam** in your calling app. Use a separate microphone.

## Power and cooling

- For long sessions, use a compatible **NP-FW50 dummy battery and regulated mains adapter**. Keep the camera ventilated. If it shows a temperature warning, stop streaming, switch it off and [let it cool](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000226799.html).
- Use a trusted local network. The Sony uses 2.4 GHz Wi-Fi; the PC can connect to the same router by Ethernet or Wi-Fi. The stream is unencrypted: do not forward its port to the internet.

[Camera build](camera-quality-lab/camera/BUILD.md) · [Windows build](windows/README.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)
