#!/usr/bin/env bash
set -euo pipefail

FLAVOR="${1:-direct}"
if [ "$FLAVOR" != "direct" ] && [ "$FLAVOR" != "play" ]; then
  echo "ERROR: Invalid flavor '$FLAVOR'. Use 'direct' or 'play'." >&2
  exit 1
fi

echo "=== Building Tech Vision flavor: $FLAVOR ==="

# Locate android.jar and Android build tools (prefer Android 16 / API 36)
SDK="${ANDROID_HOME:-/opt/android-sdk}"
if [ -f "$PWD/a30.jar" ]; then
  J="$PWD/a30.jar"
elif [ -f "$SDK/platforms/android-36/android.jar" ]; then
  J="$SDK/platforms/android-36/android.jar"
elif [ -f "$SDK/platforms/android-35/android.jar" ]; then
  J="$SDK/platforms/android-35/android.jar"
elif [ -f "$SDK/platforms/android-34/android.jar" ]; then
  J="$SDK/platforms/android-34/android.jar"
else
  echo "ERROR: android.jar not found" >&2
  exit 1
fi

BT=""
for d in "$SDK/build-tools/36.0.0" "$SDK/build-tools/35.0.0" "$SDK/build-tools/34.0.0" "$SDK/build-tools/33.0.2"; do
  if [ -d "$d" ]; then BT="$d"; break; fi
done

AAPT="$(command -v aapt || echo "$BT/aapt")"
ZIPALIGN="$(command -v zipalign || echo "$BT/zipalign")"
APKSIGNER="$(command -v apksigner || echo "$BT/apksigner")"
R8_JAR="$SDK/cmdline-tools/latest/lib/r8.jar"

if [ -z "${KSPASS:-}" ] && [ -f "$PWD/keystore-password.txt" ]; then
  export KSPASS="$(tr -d '\r\n' < "$PWD/keystore-password.txt")"
fi

if [ "$FLAVOR" = "play" ]; then
  OUT_APK="TechVision-Play.apk"
else
  OUT_APK="TechVision-Direct.apk"
fi

rm -rf obj dex gen gen_manifest unsigned.apk aligned.apk "$OUT_APK"
if [ "$FLAVOR" = "direct" ]; then
  rm -f VisionAssistant.apk TechVision.apk
fi
mkdir -p obj dex gen gen_manifest

# Prepare manifest (for play flavor, strip REQUEST_INSTALL_PACKAGES, upi query, and ActivationActivity)
MANIFEST="AndroidManifest.xml"
if [ "$FLAVOR" = "play" ]; then
  python3 - <<'PY'
import re
with open("AndroidManifest.xml", "r", encoding="utf-8") as f:
    xml = f.read()
xml = re.sub(r'\s*<uses-permission\s+android:name="android\.permission\.REQUEST_INSTALL_PACKAGES"\s*/>', '', xml)
xml = re.sub(r'\s*<uses-permission\s+android:name="android\.permission\.READ_MEDIA_IMAGES"\s*/>', '', xml)
xml = re.sub(r'\s*<uses-permission\s+android:name="android\.permission\.READ_MEDIA_VIDEO"\s*/>', '', xml)
xml = re.sub(r'\s*<intent>\s*<action\s+android:name="android\.intent\.action\.VIEW"\s*/>\s*<data\s+android:scheme="upi"\s*/>\s*</intent>', '', xml, flags=re.S)
xml = re.sub(r'\s*<activity\s+android:name="\.ActivationActivity".*?</activity>', '', xml, flags=re.S)
with open("gen_manifest/AndroidManifest.xml", "w", encoding="utf-8") as f:
    f.write(xml)
PY
  MANIFEST="gen_manifest/AndroidManifest.xml"
fi

"$AAPT" package -m -J gen -M "$MANIFEST" -S res -I "$J"
javac -Xlint:deprecation -encoding utf-8 --release 8 -cp "$J" -d obj \
  src/com/sudeep/va/*.java \
  "flavors/$FLAVOR/com/sudeep/va/FlavorConfig.java" \
  gen/com/sudeep/va/R.java

if [ -f "$R8_JAR" ] && [ -f proguard-rules.pro ]; then
  echo "Running R8 obfuscation & shrinking..."
  java -cp "$R8_JAR" com.android.tools.r8.R8 \
    --release \
    --min-api 26 \
    --lib "$J" \
    --pg-conf proguard-rules.pro \
    --pg-map-output dex/mapping.txt \
    --output dex \
    obj/com/sudeep/va/*.class
else
  echo "WARN: r8.jar not found, falling back to d8"
  "$BT/d8" --min-api 26 --lib "$J" --output dex obj/com/sudeep/va/*.class
fi

"$AAPT" package -f -0 traineddata -M "$MANIFEST" -S res -A assets -I "$J" -F unsigned.apk
(cd dex && "$AAPT" add ../unsigned.apk classes.dex >/dev/null)
if "$ZIPALIGN" -P 16 -f 4 unsigned.apk aligned.apk 2>/dev/null; then
  echo "Aligned APK with 16KB page boundary (-P 16)"
else
  "$ZIPALIGN" -f 4 unsigned.apk aligned.apk
fi

[ -f sudeep.keystore ] || keytool -genkeypair -keystore sudeep.keystore -storepass "$KSPASS" -keypass "$KSPASS" -alias va -keyalg RSA -keysize 2048 -validity 10000 -dname CN=Sudeep
"$APKSIGNER" sign --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --ks sudeep.keystore --ks-pass env:KSPASS --out "$OUT_APK" aligned.apk
"$APKSIGNER" verify --verbose "$OUT_APK"
if [ "$FLAVOR" = "direct" ]; then
  cp -f "$OUT_APK" TechVision.apk
  cp -f "$OUT_APK" VisionAssistant.apk
fi
rm -rf unsigned.apk aligned.apk gen_manifest
ls -lh "$OUT_APK"
