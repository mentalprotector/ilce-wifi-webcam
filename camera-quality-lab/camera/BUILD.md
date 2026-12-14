# Rebuild or audit ILCE Quality Lab 0.10-lab.1

This tree targets Android **API 10** (2.3.x), not Android version 10. Run commands from the archive root on Linux. Only camera/src and the manifest enter the APK. The application uses the stock Sony classes reflectively: no Sony library or firmware is included. This camera-side prerelease is based on the project's [beta camera code](https://github.com/mentalprotector/ilce-wifi-webcam).

## Provenance of the ready package

- App id: ilce.qualitylab, versionCode 1, versionName 0.10-lab.1. Independent lab certificate, not the previous beta's key.
- Signed APK: **34a61ae0e103914e2027a44c3dacfe54c2a3d41077d4d6fca9205dba8fa2d40e** (33,185 bytes).
- DEX: **6a489d2fcea06619884b01ab4cec7997f65ad634bdecf38c76255128e31e421c** (035).
- Lab signing certificate SHA-256: **23b90cc05ec73ca1833250447aed72078e0a1e877c0795c7a07fdbd19b312162**.
- Android apksig verified v1 and v2 from min API 10. This verifies package structure and signature, not acceptance by a specific Sony firmware.

The source ZIP has no APK, private key, passwords or Android SDK binaries. A local rebuild signed with a different key will not update an installed lab package. Use your own unrelated lab identity for local work; if needed remove **only** the old lab package after saving any measurements. Do not remove the working beta. Never bundle signing material.

## Toolchain used

JDK 21, Linux zip/unzip and the following binaries. Use absolute paths; camera/build.sh changes directory. Only the API 10 android.jar is on the application boot classpath. Desktop ImageIO is limited to host tests.

| Input | SHA-256 |
| --- | --- |
| [Android 10/public/android.jar from AOSP](https://android.googlesource.com/platform/prebuilts/sdk/+/refs/heads/main/10/public/android.jar) | 0160896aafd1da1d3fdd9cf3a3dd0d6c9ab7ac98fffeaba8ebf44ccdc2e37356 |
| Eclipse ECJ 3.37.0 | cde026ff966b48b5e5f148b6f041ceff3cf4f85cf75155f4ec0f40e4ee14b545 |
| D8/R8 8.3.37 | 900dfbc649519969fc5a4c7520d6b7355338e565fa1249874e0190b8d61b1199 |
| aapt2 2.19-12006047 | 5c2d1f8c7a78809bddac9be986b28f1d59c5d7bc6d3c28ce58a6dd13ff328bd5 |
| Android apksig used for independent verification | c070ed1394629d74641aa0906f60b2ffa1ee77e6366a1f93437f59717b1aeb89 |

AOSP's ?format=TEXT download requires base64 decoding before checking the digest. A local SDK API 10 platform jar is another option; verify the result independently. See [D8](https://developer.android.com/tools/d8), [aapt2](https://developer.android.com/tools/aapt2), [zipalign](https://developer.android.com/tools/zipalign) and [apksigner](https://developer.android.com/tools/apksigner).

## Build

    export ANDROID_JAR=/absolute/path/to/api10/android.jar
    export ECJ_JAR=/absolute/path/to/ecj.jar
    export R8_JAR=/absolute/path/to/r8.jar
    export AAPT2=/absolute/path/to/aapt2
    sh camera/build.sh
    unzip -p camera/dist/ILCE-Quality-Lab-unsigned.apk classes.dex | sha256sum

The script runs the independent Java pairing and pipeline tests before compiling against API 10. A successful unsigned build is **not installable**. With zipalign and apksigner on PATH the optional signing step is:

    APK_KEYSTORE=/private/path/to/your-own-lab-store sh camera/build.sh
    apksigner verify --min-sdk-version 10 --verbose --print-certs camera/dist/ILCE-Quality-Lab.apk
    python3 -B build-helpers/check_apk.py camera/dist/ILCE-Quality-Lab.apk

Use an RSA lab identity and a v1 signature for legacy Android. The verifier script expects the RSA v1 signature metadata, checks the old java.nio.Buffer return descriptors and detects test double leakage. It is not a cryptography verifier. ZIP dates and certificates may differ, so compare classes.dex instead of expecting identical rebuilt APK archives.

## Reproduce the tests without a camera

These commands exercise the sender and parser, not the actual sensor, Wi-Fi driver, virtual camera or Android runtime:

    python3 -S -B -m unittest discover -v -s build-helpers
    sh build-helpers/model.sh > flow.csv
    sh build-helpers/model.sh 32 | python3 -B build-helpers/summarize_flow.py > synthetic-flow.json
    python3 -B build-helpers/host_integration.py --ecj "$ECJ_JAR" --diagnose
    python3 -B build-helpers/host_integration.py --ecj "$ECJ_JAR" --full
    python3 -B build-helpers/host_integration.py --ecj "$ECJ_JAR" --extended
    python3 -B build-helpers/check_chart.py
    python3 -B build-helpers/codec_curves.py

Host integration needs JDK 21, ECJ and Pillow for its preflight decode. It builds generated Android and Sony stand-ins under a temporary directory, listens on an ephemeral localhost port, and drives the real Java request handler and real Python client. It runs in real time; allow several minutes for each long suite. Optional --output DIRECTORY saves synthetic aggregate reports. The installed camera and default START.cmd → D require **no Pillow**. Only separate host experiments use Pillow, NumPy (encoder survey) and Inkscape (chart rasterization). The measured synthetic environment used Python 3.12.16, Pillow 13.0.0, NumPy 2.3.5. No dependencies are automatically installed.

For hardware interpretation see ../README.md. A desktop fixture deliberately returning an empty buffer at larger sizes is a control for the diagnostic code, never camera evidence.
