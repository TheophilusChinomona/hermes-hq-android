#!/usr/bin/env bash
set -euo pipefail
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
test -c /dev/kvm
sudo chown "$(id -u)" /dev/kvm
image='system-images;android-30;google_apis;x86_64'
sdkmanager --install emulator platform-tools "$image" >/dev/null
emulator -accel-check
export ANDROID_AVD_HOME="$RUNNER_TEMP/avd"
mkdir -p "$ANDROID_AVD_HOME"
avdmanager create avd --name hq-ci --device pixel_2 --package "$image" --path "$ANDROID_AVD_HOME/hq-ci.avd" <<< no
emulator -list-avds | grep -Fx hq-ci
adb start-server
emulator -avd hq-ci -port 5554 -accel on -gpu swiftshader_indirect -no-window -no-audio -no-snapshot -no-boot-anim -memory 3072 > "$RUNNER_TEMP/emulator.log" 2>&1 &
pid=$!
cleanup() {
  if (( $? != 0 )); then
    adb devices
    grep -Ei 'error|fatal|panic|failed|unknown option' "$RUNNER_TEMP/emulator.log" | tail -15 || true
  fi
  kill "$pid" 2>/dev/null || true
}
trap cleanup EXIT
export ANDROID_SERIAL=emulator-5554
sleep 5
kill -0 "$pid"
timeout 120 adb wait-for-device
timeout 240 bash -c 'until [[ $(adb shell getprop sys.boot_completed | tr -d "\r") == 1 ]]; do sleep 2; done'
adb shell input keyevent 82
adb shell wm size 720x1280
adb shell wm density 300
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb shell settings put global "$scale" 0
done
adb install -t candidate.apk
pkg=net.sitekings.hermeshq.debug
base=$(adb shell pm path "$pkg" | tr -d '\r' | cut -d: -f2)
test "$(adb shell sha256sum "$base" | cut -d' ' -f1)" = "$(sha256sum candidate.apk | cut -d' ' -f1)"
adb shell am start -W -n "$pkg/net.sitekings.hermeshq.MainActivity"
python3 .github/hq/capture.py
printf 'Verified installed Play debug APK on KVM. Gallery: %s PNGs.\n' "$(find gallery -name '*.png' | wc -l)" >> "$GITHUB_STEP_SUMMARY"
