#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${ANDROID_JAR:?Set ANDROID_JAR to an Android API 10 android.jar}"
: "${ECJ_JAR:?Set ECJ_JAR to the Eclipse Java compiler JAR}"
: "${R8_JAR:?Set R8_JAR to the D8/R8 compiler JAR}"
AAPT2=${AAPT2:-aapt2}
OUT=${OUT:-"$PWD/dist"}
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT HUP INT TERM
mkdir -p "$tmp/classes" "$tmp/test" "$tmp/dex"
java -jar "$ECJ_JAR" -1.7 -proc:none -d "$tmp/test" src/ilce/lanprobe/LocalPairing.java test/ilce/lanprobe/LocalPairingTest.java
java -cp "$tmp/test" ilce.lanprobe.LocalPairingTest
java -jar "$ECJ_JAR" -1.7 -proc:none -classpath "$ANDROID_JAR" -d "$tmp/classes" src/ilce/lanprobe/*.java
(cd "$tmp/classes" && zip -q -r "$tmp/classes.jar" ilce)
java -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 10 --lib "$ANDROID_JAR" --output "$tmp/dex" "$tmp/classes.jar"
"$AAPT2" link -I "$ANDROID_JAR" --manifest AndroidManifest.xml -o "$tmp/base.apk" 
unsigned="$OUT/ILCE-WiFi-Pair-unsigned.apk"
cp "$tmp/base.apk" "$unsigned"
(cd "$tmp/dex" && zip -q "$unsigned" classes.dex)
unzip -tq "$unsigned"
if [ -n "${APK_KEYSTORE:-}" ]; then
  APKSIGNER=${APKSIGNER:-apksigner}
  ZIPALIGN=${ZIPALIGN:-zipalign}
  "$ZIPALIGN" -f 4 "$unsigned" "$tmp/aligned.apk"
  "$APKSIGNER" sign --ks "$APK_KEYSTORE" --min-sdk-version 10 --v1-signing-enabled true --v2-signing-enabled true --out "$OUT/ILCE-WiFi-Pair.apk" "$tmp/aligned.apk"
  "$APKSIGNER" verify --min-sdk-version 10 -v "$OUT/ILCE-WiFi-Pair.apk"
else
  printf '%s\n' "Unsigned package: $unsigned (set APK_KEYSTORE to sign with your own key)"
fi
