#!/usr/bin/env bash
# Install a debug build on every tablet connected over USB (or the serials
# given), granting the Bluetooth permissions up front.
#
#   ./gradlew :patient:assembleDebug :hub:assembleDebug
#   tools/install.sh patient            # every connected device
#   tools/install.sh hub R58M12ABCDE    # one device by serial (adb devices)
#
# Afterwards, on each patient tablet: open the app, pick its tablet number
# (1..patientTablets in config/clinic.json), and accept the screen-pin prompt.
set -euo pipefail

APP=${1:?usage: tools/install.sh patient|hub [serial...]}; shift || true
[[ $APP == patient || $APP == hub ]] || { echo "first argument must be patient or hub"; exit 1; }
ADB=${ADB:-$(command -v adb || echo "$HOME/Android/Sdk/platform-tools/adb")}
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APK="$ROOT/$APP/build/outputs/apk/debug/$APP-debug.apk"
[[ -f $APK ]] || { echo "APK not found; build first: ./gradlew :$APP:assembleDebug"; exit 1; }

if [[ $# -gt 0 ]]; then serials=("$@"); else
    mapfile -t serials < <("$ADB" devices | awk 'NR>1 && $2=="device"{print $1}')
fi
[[ ${#serials[@]} -gt 0 ]] || { echo "no device connected (check: adb devices)"; exit 1; }

for S in "${serials[@]}"; do
    echo "== $S: installing $APP"
    "$ADB" -s "$S" install -r -g "$APK" >/dev/null   # -g grants runtime permissions
    "$ADB" -s "$S" shell am start -n "org.surveyhub.$APP/.MainActivity" >/dev/null
done
echo "done (${#serials[@]} device(s))"
