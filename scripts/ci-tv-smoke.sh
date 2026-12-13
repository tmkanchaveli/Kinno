#!/usr/bin/env bash
set -euo pipefail

# This script starts a disposable AVD on the dedicated Linux CI runner.
sdk="${ANDROID_HOME:?Android SDK is required}"
sdk_tools="$sdk/cmdline-tools/latest/bin"
image='system-images;android-36;android-tv;x86_64'
avd=kinno_ci_tv
export ANDROID_SERIAL=emulator-5554

"$sdk_tools/sdkmanager" --install emulator platform-tools "$image"
printf 'no\n' | "$sdk_tools/avdmanager" create avd --name "$avd" --package "$image" --device tv_1080p
if [[ ! -w /dev/kvm ]]; then
  sudo setfacl -m "u:$(id -un):rw" /dev/kvm
fi

"$sdk/emulator/emulator" -avd "$avd" -port 5554 -no-window -no-audio -no-boot-anim \
  -no-snapshot -gpu swiftshader_indirect >"${RUNNER_TEMP:?}/kinno-tv-emulator.log" 2>&1 &
emulator_pid=$!
trap 'kill "$emulator_pid" 2>/dev/null || true' EXIT

adb="$sdk/platform-tools/adb"
timeout 180 "$adb" wait-for-device
for ((i = 0; i < 90; i++)); do
  if [[ $("$adb" shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then
    break
  fi
  if ! kill -0 "$emulator_pid" 2>/dev/null; then
    tail -n 50 "$RUNNER_TEMP/kinno-tv-emulator.log"
    exit 1
  fi
  sleep 2
done
[[ $("$adb" shell getprop sys.boot_completed | tr -d '\r') == 1 ]]
[[ $("$adb" emu avd name | tr -d '\r' | head -n 1) == "$avd" ]]
[[ $("$adb" devices | awk '$2 == "device" { print $1 }') == "$ANDROID_SERIAL" ]]
[[ $("$adb" shell pm has-feature android.software.leanback | tr -d '\r') == true ]]
"$adb" shell input keyevent KEYCODE_WAKEUP
"$adb" shell wm dismiss-keyguard

tests=(
  com.nuvio.tv.ui.screens.addon.EssentialSourceChoicesTest
  com.nuvio.tv.ui.screens.home.HomeSetupPromptTest
  com.nuvio.tv.ui.screens.home.HomeFocusLegibilityTest
  com.nuvio.tv.ui.screens.detail.KinnoDetailPresentationTest
  com.nuvio.tv.ui.screens.sports.SportsPreferencesEditorTest
  com.nuvio.tv.ui.screens.sports.SportsHubNavigationTest
  com.nuvio.tv.ui.screens.livetv.ProgrammeTimelineGuideTest
  com.nuvio.tv.ui.screens.settings.PlaybackSettingsOrganizationTest
  com.nuvio.tv.ui.screens.player.PlayerOverlayFocusTest
  com.nuvio.tv.ui.screens.player.PlayerGlassDockTest
  com.nuvio.tv.ui.screens.settings.AboutLinksTest
  com.nuvio.tv.TopNavigationFocusTest
  com.nuvio.tv.ui.screens.search.DiscoverChoicesTest
  com.nuvio.tv.ui.screens.library.SavedPosterFocusTest
  com.nuvio.tv.ui.screens.livetv.LiveTvGroupNavigatorTest
  com.nuvio.tv.ui.screens.player.PlayerControlsFocusRestorerTest
)
test_filter=$(IFS=,; echo "${tests[*]}")
./gradlew :app:connectedFullDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$test_filter" --stacktrace

# A green invocation must include actual device cases from each selected class.
python3 - "${tests[@]}" <<'PY'
import pathlib
import sys
import xml.etree.ElementTree as ET

expected = set(sys.argv[1:])
executed = set()
for report in pathlib.Path("app/build/outputs/androidTest-results/connected").rglob("TEST-*.xml"):
    for case in ET.parse(report).iter("testcase"):
        if case.find("skipped") is None:
            executed.add(case.get("classname"))
missing = sorted(expected - executed)
if missing:
    raise SystemExit("Missing Android TV smoke results: " + ", ".join(missing))
PY
