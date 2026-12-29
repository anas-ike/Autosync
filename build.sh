#!/usr/bin/env bash
# Lightweight build: no Gradle, no AndroidX. javac + aapt2 + d8 + apksigner.
# Requires: JDK 17+, Android SDK with platforms;android-37 (or 36) and build-tools.
# Env: ANDROID_HOME (or ANDROID_SDK_ROOT), API=37, KEYSTORE, KS_PASS, KEY_ALIAS, KEY_PASS
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
API="${API:-37}"
[ -f "$SDK/platforms/android-$API/android.jar" ] || API=36
AJAR="$SDK/platforms/android-$API/android.jar"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
echo "SDK=$SDK API=$API build-tools=$BT"
mkdir -p libs build/classes build/dex dist
dl(){ [ -f "libs/$1" ] || curl -fsSL -o "libs/$1" "$2"; }
dl jsch.jar      https://repo1.maven.org/maven2/com/github/mwiede/jsch/0.2.21/jsch-0.2.21.jar
dl jcifs-ng.jar  https://repo1.maven.org/maven2/eu/agno3/jcifs/jcifs-ng/2.1.10/jcifs-ng-2.1.10.jar
dl slf4j-api.jar https://repo1.maven.org/maven2/org/slf4j/slf4j-api/2.0.16/slf4j-api-2.0.16.jar
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$AJAR" --manifest AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version "$API" \
  --version-code 22 --version-name 1.1.0-preview build/res.zip
find src -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 17 -target 17 -cp "$AJAR:libs/jsch.jar:libs/jcifs-ng.jar:libs/slf4j-api.jar" \
  -d build/classes @build/sources.txt
"$BT/d8" --release --min-api 26 --lib "$AJAR" --output build/dex \
  $(find build/classes -name '*.class') libs/jsch.jar libs/jcifs-ng.jar libs/slf4j-api.jar
cp build/unsigned.apk build/app.apk
(cd build/dex && zip -q ../app.apk classes*.dex)
"$BT/zipalign" -f 4 build/app.apk build/aligned.apk
OUT="dist/LightsAutosync-1.1.0-preview.apk"
if [ -n "${KEYSTORE:-}" ]; then
  "$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:${KS_PASS}" \
    --ks-key-alias "${KEY_ALIAS:-lights}" --key-pass "pass:${KEY_PASS:-$KS_PASS}" \
    --out "$OUT" build/aligned.apk
else
  echo "KEYSTORE not set — producing unsigned APK (set KEYSTORE/KS_PASS to sign)"
  cp build/aligned.apk "$OUT"
fi
"$BT/apksigner" verify --verbose "$OUT" || true
"$BT/aapt2" dump badging "$OUT" | head -5
ls -lh "$OUT"
