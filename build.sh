#!/usr/bin/env bash
set -euo pipefail
set +x
cd "$(dirname "$0")"
umask 077
sdk=$HOME/android-sdk
bt=$sdk/build-tools/36.0.0
platform=$sdk/platforms/android-36/android.jar
bash test.sh
out=$(mktemp -d build/apk.XXXXXX)
trap 'rm -rf -- "$out"' EXIT
mkdir "$out/classes" "$out/dex"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -o "$out/unsigned.apk" -I "$platform" --manifest AndroidManifest.xml --java "$out/gen" "$out/res.zip"
javac --release 8 -Xlint:-options -encoding UTF-8 -classpath "$platform" -d "$out/classes" src/core/*.java src/android/*.java "$out/gen/local/l4160/R.java"
"$bt/d8" --release --min-api 26 --lib "$platform" --output "$out/dex" "$out"/classes/local/l4160/*.class
jar --update --file "$out/unsigned.apk" -C "$out/dex" classes.dex
"$bt/zipalign" -f 4 "$out/unsigned.apk" "$out/aligned.apk"
key=.signing/release.p12
pass=.signing/store.pass
[[ -s $key && -s $pass && -s L4160-WiFi.apk ]] || { echo 'Missing 1.0 signing material or reference APK'; exit 1; }
"$bt/apksigner" sign --ks "$key" --ks-key-alias l4160 --ks-pass "file:$pass" --v4-signing-enabled false --out "$out/signed.apk" "$out/aligned.apk"
bash tests/apk.sh "$out/signed.apk"
mv -f "$out/signed.apk" L4160-WiFi-1.2.apk
