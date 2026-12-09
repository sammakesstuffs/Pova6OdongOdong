#!/usr/bin/env bash
# Builds Pova 6 Odong Odong without Gradle: aapt2 + javac + d8 + apksigner.
# Needs: JDK 17+, Android SDK with platforms;android-34 and build-tools;35.0.0.
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT="$SDK/build-tools/${BUILD_TOOLS:-35.0.0}"
AJ="$SDK/platforms/${PLATFORM:-android-34}/android.jar"
[ -f "$AJ" ] || { echo "android.jar not found at $AJ (set ANDROID_HOME)"; exit 1; }
[ -x "$BT/aapt2" ] || { echo "build-tools not found at $BT (set BUILD_TOOLS)"; exit 1; }
[ -f assets/povaled ] || { echo "assets/povaled missing: build it first (see README, 'LED helper')"; exit 1; }

rm -rf build && mkdir -p build/classes build/dex

echo "[1/5] compiling resources"
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml -A assets \
    build/res.zip --java build/gen --auto-add-overlay

echo "[2/5] compiling java"
javac --release 8 -nowarn -cp "$AJ" -d build/classes $(find src build/gen -name "*.java")

echo "[3/5] dexing"
"$BT/d8" --min-api 29 --lib "$AJ" --output build/dex $(find build/classes -name '*.class')

echo "[4/5] packaging"
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk

echo "[5/5] signing"
KS="${KEYSTORE:-debug.keystore}"
if [ ! -f "$KS" ]; then
    keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias pova \
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Pova Lights" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:${KS_PASS:-android}" --key-pass "pass:${KEY_PASS:-android}" \
    --out PovaLights.apk build/aligned.apk
"$BT/apksigner" verify PovaLights.apk
ls -l PovaLights.apk
