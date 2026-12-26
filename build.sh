#!/bin/bash
# Builds kino-today.apk without Gradle. Needs ANDROID_HOME, REPO, VERSION, key.p12 and KEY_PASS.
set -euo pipefail
cd "$(dirname "$0")"
BT=$(ls -d "$ANDROID_HOME"/build-tools/3[4-9]* | sort -V | tail -1); JAR=$(ls -d "$ANDROID_HOME"/platforms/android-3[4-9]/android.jar | sort -V | tail -1)
rm -rf out; mkdir -p out/src out/classes; cp -r app/src/. out/src
sed -i "s|@REPO@|$REPO|" out/src/tv/kino/today/RefreshJob.java
"$BT/aapt2" compile --dir app/res -o out/res.zip
"$BT/aapt2" link out/res.zip -o out/raw.apk -I "$JAR" --manifest app/AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 28 --version-code "$VERSION" --version-name "1.$VERSION"
javac -encoding UTF-8 --release 11 -cp "$JAR" -d out/classes $(find out/src -name '*.java')
"$BT/d8" --release --min-api 26 --lib "$JAR" --output out $(find out/classes -name '*.class')
(cd out && zip -q raw.apk classes.dex)
"$BT/zipalign" -f 4 out/raw.apk out/aligned.apk
"$BT/apksigner" sign --ks key.p12 --ks-type PKCS12 --ks-pass env:KEY_PASS --out kino-today.apk out/aligned.apk
"$BT/apksigner" verify --print-certs kino-today.apk; ls -l kino-today.apk
