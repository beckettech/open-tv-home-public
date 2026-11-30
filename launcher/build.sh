#!/usr/bin/env bash
# Builds build/open-tv-home.apk with the bare SDK tools (no Gradle). Installs nothing.
# Needs: JAVA_HOME (JDK 17+), ANDROID_HOME (build-tools 34.0.0, platforms/android-25).
# Signing: OTVH_KEYSTORE (path), OTVH_KEY_ALIAS, and the password in the file named by OTVH_KEYPASS_FILE.
# Keep the key outside this repo. Without them the APK is left unsigned at build/aligned.apk.
# Debug builds: OTVH_DEBUG=1 marks the app debuggable (aapt2 --debug-mode). Never set it for a release build.
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?set JAVA_HOME}" "${ANDROID_HOME:?set ANDROID_HOME}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/34.0.0"
JAR="$ANDROID_HOME/platforms/android-25/android.jar"
B=build
DEBUG=""
if [ "${OTVH_DEBUG:-}" = 1 ]; then DEBUG="--debug-mode"; fi

rm -rf "$B" && mkdir -p "$B/gen" "$B/classes" "$B/dex"
"$BT/aapt2" compile --dir res -o "$B/res.zip"
"$BT/aapt2" link -o "$B/base.apk" -I "$JAR" --manifest AndroidManifest.xml --java "$B/gen" $DEBUG \
  -A assets --min-sdk-version 25 --target-sdk-version 25 "$B/res.zip"
javac -nowarn -Xlint:-options --release 8 -classpath "$JAR" -d "$B/classes" $(find src "$B/gen" -name '*.java')
"$BT/d8" --min-api 25 --lib "$JAR" --output "$B/dex" $(find "$B/classes" -name '*.class')
cp "$B/base.apk" "$B/unsigned.apk"
if command -v zip >/dev/null 2>&1; then
  (cd "$B/dex" && zip -q -u ../unsigned.apk classes.dex)
else
  python3 -c 'import zipfile; z=zipfile.ZipFile("build/unsigned.apk","a"); z.write("build/dex/classes.dex","classes.dex"); z.close()'
fi
"$BT/zipalign" -f 4 "$B/unsigned.apk" "$B/aligned.apk"
if [ -n "${OTVH_KEYSTORE:-}" ]; then
  "$BT/apksigner" sign --ks "$OTVH_KEYSTORE" --ks-key-alias "${OTVH_KEY_ALIAS:?set OTVH_KEY_ALIAS}" \
    --ks-pass "file:${OTVH_KEYPASS_FILE:?set OTVH_KEYPASS_FILE}" --out "$B/open-tv-home.apk" "$B/aligned.apk"
  echo "built $B/open-tv-home.apk"
else
  echo "built $B/aligned.apk (unsigned: set OTVH_KEYSTORE to sign)"
fi
