#!/usr/bin/env bash
# Test only on a disposable emulator named explicitly by serial.
set -euo pipefail
[[ ${1:-} =~ ^emulator-[0-9]+$ ]] || { echo "Expected an emulator serial"; exit 2; }
device=(adb -s "$1")
[[ $("${device[@]}" shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
dir=$(mktemp -d)
"${device[@]}" install -r android/build/outputs/apk/debug/android-debug.apk
"${device[@]}" install -r android/build/outputs/apk/androidTest/debug/android-debug-androidTest.apk
if (( $("${device[@]}" shell getprop ro.build.version.sdk | tr -d '\r') >= 33 )); then
    "${device[@]}" shell pm grant app.transfur android.permission.POST_NOTIFICATIONS
fi
callback=$("${device[@]}" forward tcp:0 tcp:49496 | tr -d '\r')
[[ $callback =~ ^[0-9]+$ ]]
java -cp 'desktop/build/classes/java/test:desktop/build/install/desktop/lib/*' app.transfur.AndroidFixture "$dir/access" "$callback" &
fixture=$!
ports=()
cleanup() {
    kill "$fixture" 2>/dev/null || true
    "${device[@]}" forward --remove "tcp:$callback" || true
    for port in "${ports[@]}"; do "${device[@]}" reverse --remove "tcp:$port"; done
}
trap cleanup EXIT
for i in {1..60}; do [[ -s $dir/access ]] && break; sleep 0.25; done
read -r pin key prefix invite < "$dir/access"
"${device[@]}" reverse --no-rebind tcp:49495 tcp:49495
ports+=(49495)
"${device[@]}" reverse --no-rebind tcp:49494 tcp:49495
ports+=(49494)
"${device[@]}" shell am instrument -w -e testPin "$pin" -e testKey "$key" -e testFolder "$prefix" -e testInvite "$invite" \
  app.transfur.test/androidx.test.runner.AndroidJUnitRunner | tee "$dir/results"
grep -q 'OK (10 tests)' "$dir/results"
