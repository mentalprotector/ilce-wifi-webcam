# Camera build

Use a JDK, `zip`, `unzip`, an Android API 10 `android.jar`, ECJ capable of compiling Java 7 class files, and Android Build Tools (`aapt2`, `zipalign`, `apksigner`). D8 can be run from its R8 JAR. These dependencies and signing credentials are not distributed in this repository.

```sh
ANDROID_JAR=/path/to/api10/android.jar \
ECJ_JAR=/path/to/ecj.jar \
R8_JAR=/path/to/r8.jar \
AAPT2=/path/to/aapt2 \
./camera/build.sh
```

This runs pairing tests, compiles Java and DEX, then produces an unsigned APK in `camera/dist`. To make an installable build, also provide `APK_KEYSTORE=/path/to/your-keystore` and ensure `zipalign` and `apksigner` are on PATH (or set `ZIPALIGN` and `APKSIGNER`). Use a private key of your own. Independently signed builds cannot update an existing copy with the same package name but a different signer.
