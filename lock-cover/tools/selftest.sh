#!/usr/bin/env bash
#
# JVM unit tests for the pure logic in the app (no device, no emulator).
#   ANDROID_HOME=/path/to/sdk ./tools/selftest.sh
#
set -euo pipefail
cd "$(dirname "$0")/.."

PLATFORM="${PLATFORM:-android-35}"
ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$ANDROID_HOME" ] || { echo "error: set ANDROID_HOME" >&2; exit 2; }
AJ="$ANDROID_HOME/platforms/$PLATFORM/android.jar"
[ -f "$AJ" ] || { echo "error: missing $AJ" >&2; exit 2; }

OUT=build/test
rm -rf "$OUT"
mkdir -p "$OUT"

# The app sources plus the test, compiled against the framework stub jar. R.java comes from
# build/manual/obj when aapt2 has run; if it is absent, generate it so MainActivity compiles.
if [ ! -f build/manual/obj/com/lockwall/music/R.java ]; then
  echo "note: run ./build.sh first (needs R.java) - generating resources only"
  mkdir -p build/manual/obj build/manual/apk
  BT="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-35.0.0}"
  "$BT/aapt2" compile --dir app/src/main/res -o build/manual/res.zip
  # Same injection build.sh does: the source manifest has no package attribute (AGP takes it
  # from `namespace`), but aapt2 needs one to know what package to put R.java in.
  sed "s|<manifest \(.*\)>|<manifest package=\"com.lockwall.music\" \1>|" \
    app/src/main/AndroidManifest.xml > build/manual/AndroidManifest.xml
  "$BT/aapt2" link -o build/manual/apk/base.apk -I "$AJ" --java build/manual/obj \
    --manifest build/manual/AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 build/manual/res.zip
fi

# SelfTestRunner.java is the JUnit entry point and needs the junit jar, which only the Gradle
# build has; on the bare JVM we run SelfTest.main() directly.
find app/src/main/java build/manual/obj -name '*.java' | sort > "$OUT/sources.txt"
find app/src/test/java -name 'SelfTest.java' >> "$OUT/sources.txt"
if ! javac -nowarn -Xlint:none -encoding UTF-8 -source 8 -target 8 \
  -bootclasspath "$AJ" -classpath "$AJ" -d "$OUT" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1; then
  echo "error: test compile failed" >&2
  grep -v "bootstrap class path" "$OUT/javac.log" >&2
  exit 1
fi
[ -f "$OUT/com/lockwall/music/SelfTest.class" ] || { echo "error: tests did not compile" >&2; exit 1; }

echo "==> running SelfTest on the JVM"
java -cp "$OUT:$AJ" com.lockwall.music.SelfTest
