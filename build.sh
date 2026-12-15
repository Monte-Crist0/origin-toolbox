#!/usr/bin/env bash
# Builds toolbox.apk with plain SDK tools (no Gradle). Run from Git Bash.
set -euo pipefail
cd "$(dirname "$0")"

# Android SDK with build-tools 36.0.0 and platform 36, and a JDK 17+.
SDK=${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}
BT=$SDK/build-tools/36.0.0
JAR=$SDK/platforms/android-36/android.jar
JB=${JAVA_HOME:?set JAVA_HOME to a JDK 17+}/bin
w() { cygpath -w "$1"; }

rm -rf out && mkdir -p out/classes out/dex

mkdir -p out/res
"$BT/aapt2.exe" compile --dir res -o out/res/res.zip
"$BT/aapt2.exe" link -o out/base.apk -I "$(w $JAR)" --manifest AndroidManifest.xml \
    --min-sdk-version 28 --target-sdk-version 35 out/res/res.zip

"$JB/javac" --release 8 -Xlint:-options -cp "$(w $JAR)" -d out/classes $(find src -name '*.java')

"$JB/java" -cp "$(w $BT/lib/d8.jar)" com.android.tools.r8.D8 --release --min-api 28 \
    --lib "$(w $JAR)" --output "$(w out/dex)" $(find out/classes -name '*.class' | while read f; do w "$f"; done)

(cd out/dex && "$JB/jar" uf ../base.apk classes.dex)

"$BT/zipalign.exe" -f -p 4 out/base.apk out/aligned.apk

# Signing. Releases: TOOLBOX_KEYSTORE and TOOLBOX_KS_PASS point at the release key, kept outside
# the repository. Otherwise a debug key is created once next to this script (git-ignored).
KS=${TOOLBOX_KEYSTORE:-debug.keystore}
PASS=${TOOLBOX_KS_PASS:-android}
if [ ! -f "$KS" ]; then
    [ -n "${TOOLBOX_KEYSTORE:-}" ] && { echo "Keystore not found: $KS" >&2; exit 1; }
    "$JB/keytool" -genkeypair -keystore "$KS" -alias debug -keyalg RSA -keysize 2048 \
        -validity 10000 -storepass "$PASS" -keypass "$PASS" -dname "CN=Toolbox debug" >/dev/null
fi
"$JB/java" -jar "$(w $BT/lib/apksigner.jar)" sign --ks "$(w "$KS")" --ks-pass "pass:$PASS" \
    --out out/toolbox.apk out/aligned.apk

echo "Built: $(w "$PWD/out/toolbox.apk")"

