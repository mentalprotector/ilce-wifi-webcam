<p align="center">
  <img src="docs/app-icon.svg" alt="" width="72" height="72">
</p>

<h1 align="center">ILCE WiFi Webcam</h1>

<p align="center">Use your Sony α5000 (ILCE-5000) as a Windows webcam over Wi-Fi.</p>

<p align="center">
  <a href="https://github.com/mentalprotector/ilce-wifi-webcam/releases/download/v0.10.0-beta.2/Sony-WiFi-Webcam-0.10-Beta.2-Windows-x64.zip"><strong>Windows x64</strong></a>
  · <a href="https://github.com/mentalprotector/ilce-wifi-webcam/releases/download/v0.10.0-beta.2/ILCE-WiFi-Webcam-0.10-Beta.2.apk"><strong>Sony APK</strong></a>
  · <a href="https://github.com/mentalprotector/ilce-wifi-webcam/releases/tag/v0.10.0-beta.2">0.10 Beta 2</a>
</p>

<p align="center"><strong>English</strong> · <a href="README.ru.md">Русский</a></p>

<p align="center">
  <img src="docs/windows-preview.png" width="920" alt="Dark ILCE WiFi Webcam window with a large preview, camera status, and stream readings">
  <br>
  <sub>The new Windows app with a synthetic preview.</sub>
</p>

## What it does

**1024 × 768 at 23 fps and 8.3 Mb/s.** The Windows receiver showed those numbers in one α5000 session. In 0.9 it averaged about 17 fps. Your frame rate and bitrate depend on the scene, camera settings, and network.

- **The Sony opens straight into live preview.** It shows `Ready` when the camera can accept a connection and `Connected` while the PC receives the stream. Press the physical **MENU** button for **Wi-Fi / Focus / Stream**; press it again to return to preview.
- **Choose focus, motion, or detail.** **Focus** shows the modes the camera reports for the current session, including **MF** when available. **Stream** offers **Motion**, **Balanced**, and **Detail**. A new profile takes effect after the PC disconnects, so choosing it won't interrupt the current stream.
- **The Windows app gives the image most of the window.** IP and pairing are under **Camera settings**; stream readings stay visible below the preview. The receiver favors fresh frames, and the virtual webcam holds the last good frame through brief read interruptions.

## Quick start

**You’ll need:** a Sony α5000, a USB data cable, a trusted local network, and Windows 11 x64 (22H2 or newer) with the [.NET Desktop Runtime 10 x64](https://dotnet.microsoft.com/en-us/download/dotnet/10.0#runtime-desktop-10.0).

1. **Install the APK on the Sony.** Charge the camera, connect it over USB, and open [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE/releases/latest). Select **Install app → Open apk… → Install selected app**. If PMCA can't see the camera, try **USB Connection → Mass Storage**. If it reports **505 / Low battery for install**, charge the battery and retry.
2. **Connect the Sony to your router.** Save your network under **Wireless → Access Point Set.** The Sony uses 2.4 GHz Wi-Fi; the PC can connect to the same router by Ethernet. For persistent Wi-Fi, you can install [OpenMemories: Tweak](https://github.com/ma1co/OpenMemories-Tweak) and enable **Developer → Enable Wifi**. You don't need ADB or Telnet.
3. **Install the Windows camera component.** Extract the whole ZIP. Close the old receiver and any app using the webcam, run `Install camera.cmd`, and approve the Windows prompt. Then launch `App/SonyWifiWebcam.App.exe` normally. If the component is still in use, restart Windows and run the installer before opening a camera app.
4. **Pair and turn on the webcam.** Open **ILCE WiFi Webcam** on the Sony, then select **MENU → Wi-Fi → Show pairing code**. In the Windows app, open **Camera settings**, enter the shown IP without `:8080` and the six-digit code, and click **Connect**. Click **Enable webcam** and select **Sony WiFi Webcam** in your calling app. Choose a separate microphone.

## Power and network

- For long sessions, use a compatible **NP-FW50 dummy battery and regulated mains adapter**. Keep the camera ventilated. If it shows a temperature warning, stop streaming, switch it off and [let it cool](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000226799.html).
- The stream is unencrypted. Use a trusted local network and don't forward the camera's port to the internet.

[Camera build](camera-quality-lab/camera/BUILD.md) · [Windows build](windows/README.md) · [Changelog](CHANGELOG.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)
