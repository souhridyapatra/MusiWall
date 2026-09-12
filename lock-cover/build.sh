#!/usr/bin/env bash
#
# Builds a signed, installable APK using only the Android SDK build-tools: no Gradle, no
# Android Studio, no internet after the SDK is installed. The Gradle project in this
# repository produces the same app if you prefer Android Studio.
#
#   ANDROID_HOME=/path/to/sdk ./build.sh            -> build/lockcover.apk
#   ANDROID_HOME=...  ./build.sh release            -> also writes LockCover-<version>.apk
#
set -euo pipefail
cd "$(dirname "$0")"

PKG="com.lockwall.music"
VERSION_CODE="${VERSION_CODE:-1}"
VERSION_NAME="${VERSION_NAME:-1.0}"
BUILD_TOOLS="${BUILD_TOOLS:-35.0.0}"
PLATFORM="${PLATFORM:-android-35}"
MIN_SDK="${MIN_SDK:-24}"
TARGET_SDK="${TARGET_SDK:-35}"
KS_ALIAS="lockcover"
KS_PASS="${KS_PASS:-lockcover}"

ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$ANDROID_HOME" ]; then
  echo "error: set ANDROID_HOME to your Android SDK directory" >&2
  exit 2
fi
BT="$ANDROID_HOME/build-tools/$BUILD_TOOLS"
AJ="$ANDROID_HOME/platforms/$PLATFORM/android.jar"
for tool in aapt2 d8 zipalign apksigner keytool; do
  if [ ! -e "$BT/$tool" ] && ! command -v "$tool" >/dev/null 2>&1; then
    echo "error: $tool not found (need build-tools;$BUILD_TOOLS)" >&2
    exit 2
  fi
done
[ -f "$AJ" ] || { echo "error: missing platform $PLATFORM ($AJ)" >&2; exit 2; }

OUT=build/manual
rm -rf "$OUT"
mkdir -p "$OUT/bin" "$OUT/obj" "$OUT/dex" "$OUT/apk"

echo "==> resources"
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"

# The manifest keeps the package attribute out for AGP (it uses `namespace`), so put it
# back in a throwaway copy for aapt2.
sed "s|<manifest \(.*\)>|<manifest package=\"$PKG\" \1>|" app/src/main/AndroidManifest.xml \
  > "$OUT/AndroidManifest.xml"

"$BT/aapt2" link -o "$OUT/apk/base.apk" \
  --manifest "$OUT/AndroidManifest.xml" \
  -I "$AJ" \
  --java "$OUT/obj" \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  "$OUT/res.zip"

echo "==> java"
find app/src/main/java "$OUT/obj" -name '*.java' | sort > "$OUT/sources.txt"
if ! javac -nowarn -Xlint:none -encoding UTF-8 \
  -source 8 -target 8 \
  -bootclasspath "$AJ" \
  -classpath "$AJ" \
  -d "$OUT/bin" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1; then
  echo "error: compilation failed" >&2
  grep -E "error|warning" "$OUT/javac.log" | grep -v "bootstrap class path" >&2
  exit 1
fi

echo "==> dex"
find "$OUT/bin" -name '*.class' | sort > "$OUT/classes.txt"
[ -s "$OUT/classes.txt" ] || { echo "error: javac produced no .class files" >&2; exit 1; }
if ! "$BT/d8" --release --lib "$AJ" --min-api "$MIN_SDK" \
  --output "$OUT/dex" @"$OUT/classes.txt" > "$OUT/d8.log" 2>&1; then
  tail -20 "$OUT/d8.log" >&2
  echo "error: dexing failed" >&2
  exit 1
fi
[ -f "$OUT/dex/classes.dex" ] || { echo "error: d8 wrote no classes.dex" >&2; exit 1; }

echo "==> package"
cp "$OUT/apk/base.apk" "$OUT/apk/unsigned.apk"
python3 - "$OUT/apk/unsigned.apk" "$OUT/dex/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    names = z.namelist()
    if 'classes.dex' in names:
        raise SystemExit('classes.dex already present')
    z.write(dex, 'classes.dex')
PY

"$BT/zipalign" -f 4 "$OUT/apk/unsigned.apk" "$OUT/apk/aligned.apk"

echo "==> signing"
if [ ! -f build/debug.keystore ]; then
  mkdir -p build
  keytool -genkeypair -v -keystore build/debug.keystore -alias "$KS_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10950 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=Lock Cover, OU=app, O=none, L=none, ST=none, C=IN" >/dev/null 2>&1
fi
mkdir -p build
"$BT/apksigner" sign \
  --ks build/debug.keystore --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false \
  --out build/lockcover.apk "$OUT/apk/aligned.apk"

"$BT/apksigner" verify --verbose --print-certs build/lockcover.apk | sed -n '1,12p'

if [ "${1:-}" = "release" ]; then
  cp build/lockcover.apk "LockCover-$VERSION_NAME.apk"
  echo "==> wrote LockCover-$VERSION_NAME.apk"
fi

echo "==> verifying"
AAPT2="$BT/aapt2" python3 tools/verify_apk.py build/lockcover.apk

SIZE=$(du -h build/lockcover.apk | cut -f1)
echo "==> done: build/lockcover.apk ($SIZE)"
