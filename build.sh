#!/bin/bash
export LANG=C.UTF-8 LC_ALL=C.UTF-8
# 手动编译打包（无 Gradle）：aapt2 + javac + d8 + zipalign + apksigner
set -e
export JAVA_HOME="$HOME/workspace/tools/jdk17"
export ANDROID_HOME="$HOME/workspace/tools/android-sdk"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
PROJ="$(cd "$(dirname "$0")" && pwd)"
BUILD="$PROJ/build"
rm -rf "$BUILD"
mkdir -p "$BUILD/compiled_res" "$BUILD/classes" "$BUILD/dex"

echo "== aapt2 compile res =="
"$BT/aapt2" compile --dir "$PROJ/app/src/main/res" -o "$BUILD/compiled_res/"

echo "== aapt2 link =="
"$BT/aapt2" link \
  -o "$BUILD/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$PROJ/app/src/main/AndroidManifest.xml" \
  -A "$PROJ/app/src/main/assets" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code 61 \
  --version-name 1.60 \
  "$BUILD"/compiled_res/*.flat

echo "== javac =="
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 \
  -bootclasspath "$ANDROID_JAR" \
  -d "$BUILD/classes" \
  $(find "$PROJ/app/src/main/java" -name "*.java") 2>&1 | grep -v "bootstrap\|deprecat" || true

echo "== d8 =="
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output "$BUILD/dex" \
  $(find "$BUILD/classes" -name "*.class")

echo "== add dex =="
cd "$BUILD/dex" && zip -q "$BUILD/unsigned.apk" classes.dex

echo "== zipalign =="
"$BT/zipalign" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

echo "== sign (debug key) =="
KEY="$PROJ/debug.keystore"
if [ ! -f "$KEY" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEY" -storepass android \
    -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
fi
mkdir -p "$HOME/workspace/your_files"
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --key-pass pass:android \
  --out "$HOME/workspace/your_files/足迹地图.apk" "$BUILD/aligned.apk"

echo "== verify =="
"$BT/apksigner" verify --verbose "$HOME/workspace/your_files/足迹地图.apk" | head -5
"$BT/aapt2" dump badging "$HOME/workspace/your_files/足迹地图.apk" | head -8
ls -lh "$HOME/workspace/your_files/足迹地图.apk"
echo BUILD_OK
