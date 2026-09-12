#!/usr/bin/env bash
#
# Creates ./lockcover.keystore so that `./gradlew assembleRelease` produces an installable,
# self-signed release APK (and so reinstalling an update keeps working, as long as you keep
# reusing the same keystore).
#
#   ./tools/make-keystore.sh                 # password "lockcover"
#   ./tools/make-keystore.sh MySecretPass
#
# If you ever publish this on Google Play, generate a fresh keystore and upload the app
# signing key to Play App Signing instead - never reuse a sideload key for that.
set -euo pipefail
cd "$(dirname "$0")/.."

PASS="${1:-lockcover}"
[ -f lockcover.keystore ] && { echo "lockcover.keystore already exists, leaving it alone"; exit 0; }

keytool -genkeypair -v \
  -keystore lockcover.keystore \
  -alias lockcover \
  -keyalg RSA -keysize 2048 -validity 10950 \
  -storepass "$PASS" -keypass "$PASS" \
  -dname "CN=Lock Cover, OU=app, O=none, L=Lalgudi, ST=Tamil Nadu, C=IN"

echo "LOCKCOVER_STORE_PASS=$PASS" > keystore.properties
echo "LOCKCOVER_KEY_ALIAS=lockcover" >> keystore.properties
echo "LOCKCOVER_KEY_PASS=$PASS" >> keystore.properties
echo
echo "wrote lockcover.keystore + keystore.properties"
echo "add both to .gitignore if you intend to push this project somewhere public"
