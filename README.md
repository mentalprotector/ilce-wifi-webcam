# Sony α5000 Wi-Fi Webcam

**English** · [Русский](README.ru.md)

Connect your Sony α5000 (ILCE-5000) to your Windows PC as a webcam over Wi-Fi.

**Current performance: 1024 × 768 at 17 fps on average.**

## What you need

- [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) ([download](https://github.com/ma1co/Sony-PMCA-RE/releases/latest)): installs the APK on the camera over USB.
- [OpenMemories: Tweak](https://github.com/ma1co/OpenMemories-Tweak) ([download](https://github.com/ma1co/OpenMemories-Tweak/releases/latest)): recommended for keeping the camera connected to Wi-Fi.
- [Download the beta](https://github.com/mentalprotector/ilce-wifi-webcam/releases/tag/v0.9.0-beta.1): `ILCE-WiFi-Pair-v0.9.apk` for the camera and the Windows ZIP for the PC.
- Windows 11 x64 (22H2 or newer) with the [.NET Desktop Runtime 10 x64](https://dotnet.microsoft.com/en-us/download/dotnet/10.0#runtime-desktop-10.0).
- A charged camera battery, a USB data cable, and a trusted local network. The camera uses 2.4 GHz Wi-Fi; the PC can connect to the same router by Ethernet or Wi-Fi.

## Setup

1. **Install the APK.** Connect the camera via USB. In Sony-PMCA-RE, open **Install app**, select `ILCE-WiFi-Pair-v0.9.apk`, and click **Install selected app**. If the camera is not detected, try **Setup → USB Connection → Mass Storage**. If PMCA reports `505 — Low battery for install`, recharge the battery and retry.
2. **Connect the camera to Wi-Fi.** On the Sony, go to **Wireless → Access Point Set.** and save your network. To keep Wi-Fi connected, install OpenMemories: Tweak through PMCA and turn on **Developer → Enable Wifi**. ADB and Telnet are not needed.
3. **Set up Windows.** Extract the whole ZIP. Run `Install camera.cmd` once and approve the Windows administrator prompt. Then open `App/SonyWifiWebcam.App.exe` normally.
4. **Pair the camera.** Open **ILCE WiFi Pair** from the camera's application list and press the center of the control wheel. On the PC, enter the displayed IP address **without `:8080`** and the six-digit code. Click **Подключить** (Connect). The code expires after 90 seconds; press the center button again for a new one.
5. **Use it as a webcam.** When the preview appears, click **Включить веб-камеру** (Enable webcam), then select **Sony WiFi Webcam** in your video app. Choose a separate microphone. Leave both apps open while using the camera. Once paired, reconnect without entering a code unless the address or pairing has changed.

## Power and cooling

- For long sessions, power the camera from the wall using a compatible **NP-FW50 dummy battery and regulated AC adapter**, such as the [Sony AC-PW20](https://www.sony.co.uk/electronics/support/e-mount-body-ilce-5000-series/ilce-5000l/specifications).
- Keep airflow around the camera. If it shows a temperature warning, stop streaming, turn it off, and [let it cool](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000226799.html). Do not bypass thermal protection.
- Use only a trusted local network. The stream is unencrypted; do not forward port 8080 to the internet.

[Build the camera app](camera/BUILD.md) · [Build for Windows](windows/README.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)
