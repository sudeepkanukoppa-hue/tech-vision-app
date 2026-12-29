#!/usr/bin/env bash
set -euo pipefail

# Locate android.jar and Android build tools
SDK="${ANDROID_HOME:-/opt/android-sdk}"
if [ -f "$PWD/a30.jar" ]; then
  J="$PWD/a30.jar"
elif [ -f "$SDK/platforms/android-34/android.jar" ]; then
  J="$SDK/platforms/android-34/android.jar"
elif [ -f "$SDK/platforms/android-35/android.jar" ]; then
  J="$SDK/platforms/android-35/android.jar"
else
  echo "ERROR: android.jar not found" >&2
  exit 1
fi

BT=""
for d in "$SDK/build-tools/34.0.0" "$SDK/build-tools/35.0.0" "$SDK/build-tools/33.0.2"; do
  if [ -d "$d" ]; then BT="$d"; break; fi
done

AAPT="$(command -v aapt || echo "$BT/aapt")"
ZIPALIGN="$(command -v zipalign || echo "$BT/zipalign")"
APKSIGNER="$(command -v apksigner || echo "$BT/apksigner")"
R8_JAR="$SDK/cmdline-tools/latest/lib/r8.jar"

if [ -z "${KSPASS:-}" ] && [ -f "$PWD/keystore-password.txt" ]; then
  export KSPASS="$(tr -d '\r\n' < "$PWD/keystore-password.txt")"
fi

rm -rf obj dex gen unsigned.apk aligned.apk VisionAssistant.apk TechVision.apk
mkdir -p obj dex gen

"$AAPT" package -m -J gen -M AndroidManifest.xml -S res -I "$J"
javac -Xlint:deprecation -encoding utf-8 --release 8 -cp "$J" -d obj src/com/sudeep/va/*.java gen/com/sudeep/va/R.java

if [ -f "$R8_JAR" ] && [ -f proguard-rules.pro ]; then
  echo "Running R8 obfuscation & shrinking..."
  java -cp "$R8_JAR" com.android.tools.r8.R8 \
    --release \
    --min-api 24 \
    --lib "$J" \
    --pg-conf proguard-rules.pro \
    --pg-map-output dex/mapping.txt \
    --output dex \
    obj/com/sudeep/va/*.class
else
  echo "WARN: r8.jar not found, falling back to d8"
  "$SDK/build-tools/35.0.0/d8" --min-api 24 --lib "$J" --output dex obj/com/sudeep/va/*.class
fi

"$AAPT" package -f -0 traineddata -M AndroidManifest.xml -S res -A assets -I "$J" -F unsigned.apk
(cd dex && "$AAPT" add ../unsigned.apk classes.dex >/dev/null)
if "$ZIPALIGN" -P 16 -f 4 unsigned.apk aligned.apk 2>/dev/null; then
  echo "Aligned APK with 16KB page boundary (-P 16)"
else
  "$ZIPALIGN" -f 4 unsigned.apk aligned.apk
fi

[ -f sudeep.keystore ] || keytool -genkeypair -keystore sudeep.keystore -storepass "$KSPASS" -keypass "$KSPASS" -alias va -keyalg RSA -keysize 2048 -validity 10000 -dname CN=Sudeep
"$APKSIGNER" sign --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --ks sudeep.keystore --ks-pass env:KSPASS --out TechVision.apk aligned.apk
"$APKSIGNER" verify --verbose TechVision.apk
cp -f TechVision.apk VisionAssistant.apk
rm -f unsigned.apk aligned.apk
ls -lh TechVision.apk
