#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
bt=$HOME/android-sdk/build-tools/36.0.0
apk=${1:-L4160-WiFi-1.2.apk}
[[ -s "$apk" ]] || { echo 'Missing signed APK'; exit 1; }
"$bt/apksigner" verify --min-sdk-version 26 --verbose "$apk"
"$bt/zipalign" -c 4 "$apk"
info=$("$bt/aapt2" dump badging "$apk")
grep -E '^(package:|minSdkVersion:|targetSdkVersion:|application-label:|launchable-activity:|uses-permission:)' <<<"$info"
grep -q "package: name='local.l4160' versionCode='3' versionName='1.2'" <<<"$info"
cert() { "$bt/apksigner" verify --print-certs "$1" | grep '^Signer #1 certificate SHA-256 digest:'; }
original=$(cert L4160-WiFi.apk)
[[ -n $original && $original == "$(cert "$apk")" ]]
[[ $original == "$(cert L4160-WiFi-1.1.apk)" ]]
echo 'Signer matches 1.0 and 1.1'
grep -q "minSdkVersion:'26'" <<<"$info"
grep -q "targetSdkVersion:'36'" <<<"$info"
grep -q "launchable-activity: name='local.l4160.MainActivity'" <<<"$info"
grep -q "application-label:'L4160 Wi-Fi'" <<<"$info"
permissions=$(grep '^uses-permission:' <<<"$info" | cut -d "'" -f 2 | sort)
[[ $permissions == $'android.permission.ACCESS_NETWORK_STATE\nandroid.permission.ACCESS_WIFI_STATE\nandroid.permission.CHANGE_WIFI_MULTICAST_STATE\nandroid.permission.INTERNET' ]]
entries=$(jar tf "$apk")
grep -qx classes.dex <<<"$entries"
if grep -Eiq 'signing|\.p12|\.jks|\.pass|\.java|tests/' <<<"$entries"; then exit 1; fi
strings=$("$bt/aapt2" dump resources "$apk")
for phrase in 'Данное приложение было разработано специально для' 'Владимира П.' 'Декабрь 2026 года.'; do
    grep -Fq "$phrase" <<<"$strings" || { echo "Missing dedication: $phrase"; exit 1; }
done
echo 'Dedication and date found in APK'
sha256sum "$apk"
