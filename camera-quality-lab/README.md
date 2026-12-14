# ILCE Quality Lab — Sony α5000 camera app

The 0.10 beta camera asset uses the exact Quality Lab 0.10-lab.1 package. It runs on the Sony α5000 (ILCE-5000) and serves the original JPEG preview frames to the Windows receiver over a trusted local Wi-Fi network. This preserves the tested APK and supports installing it beside the legacy ILCE WiFi Pair application; no camera firmware is included or updated.

## Install

1. Download the signed camera APK from the project release. Launch [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE/releases) on your computer, connect a charged camera via USB, and choose **Install app → Open apk → Install selected app**.
2. Connect Sony to the same trusted local Wi-Fi as the PC. [OpenMemories: Tweak](https://github.com/ma1co/OpenMemories-Tweak) can turn on persistent Wi-Fi if needed. Do not expose the camera or port 8080 to the internet; the local stream is HTTP, not encrypted. ADB and Telnet are not required.
3. On the camera, open **ILCE Quality Lab**. Press the center button to display a pairing code. Enter the camera's IPv4 address and six-digit code in **Sony WiFi Webcam** on Windows. The app needs a single active stream reader at a time.
4. For longer sessions use a compatible mains/dummy-battery adapter and allow airflow. Stop if the camera shows a temperature warning. The app does not override thermal protection.

The release was measured at 1024×768 with 23 FPS and 8.3 Mb/s observed in the Windows receiver during one α5000 session, not a continuous-session average or guaranteed minimum. Actual FPS and JPEG bitrate depend on the scene, camera settings and Wi-Fi. The optional profiler can inspect acquisition cadence, transport and actual JPEG dimensions independently of the webcam preview. A larger requested frame size is not native 720p unless actual camera frames have those dimensions. The experimental focus build is not included.

## Rebuild or diagnose

See [camera/BUILD.md](camera/BUILD.md) for a pinned, reproducible Android API 10 build and separate signing instructions. Run `profiler/START.cmd` on Windows with Python 3.9 or later and choose **D** for diagnostics; the interactive test enters the camera's LAN address and temporary pairing code. It stores only aggregate measures, not video, live addresses or credentials. Close the Windows preview first and reconnect it after the diagnostics finish.
