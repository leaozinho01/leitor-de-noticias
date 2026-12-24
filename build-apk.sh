#!/usr/bin/env bash
# Compila o APK com JDK 17 + Android SDK (sem Gradle), igual ao F-Droid fará.
set -euo pipefail
cd "$(dirname "$0")"
[ -n "${JAVA_HOME:-}" ] && export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT="$SDK/build-tools/34.0.0"
[ -d "$BT" ] || BT="$SDK/build-tools/android-14"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
OUT="build"
rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/gen"
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
sed 's|<manifest |<manifest package="br.com.leaozinho01.leitornoticias" |' \
  app/src/main/AndroidManifest.xml > "$OUT/AndroidManifest.xml"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" --java "$OUT/gen" \
  --min-sdk-version 21 --target-sdk-version 34 \
  --version-code 10 --version-name 3.3.0 "$OUT/res.zip"
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -classpath "$ANDROID_JAR" -d "$OUT/classes" @"$OUT/sources.txt"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 21 --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
cd "$OUT/dex" && zip -q ../unsigned.apk classes.dex && cd ../..
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
if [ ! -f "debug.keystore" ]; then
  keytool -genkeypair -keystore "debug.keystore" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=BR" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "debug.keystore" --ks-pass pass:android \
  --key-pass pass:android --out "LeitorDeNoticias-3.3.0.apk" "$OUT/aligned.apk"
echo "APK pronto: LeitorDeNoticias-3.3.0.apk"
