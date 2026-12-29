#!/bin/bash
# Installs Rodaje on the emulator, records a vertical take, rotates to landscape, records again,
# and keeps screenshots, logs and the videos.
set -x
mkdir -p out/videos
P=cl.kintun.rodaje
adb install -r app-release.apk > out/install.txt 2>&1
adb shell pm grant $P android.permission.CAMERA
adb shell pm grant $P android.permission.RECORD_AUDIO
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher > /dev/null 2>&1
adb logcat -c
SIZE=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
PW=${SIZE%x*}; PH=${SIZE#*x}
DENS=$(adb shell wm density | grep -oE '[0-9]+' | tail -1)
dp() { echo $(( $1 * DENS / 160 )); }

adb shell am start -n $P/.MainActivity
sleep 20
adb exec-out screencap -p > out/1_vertical.png
adb shell am start -n $P/.MainActivity --es rodaje.action look:natural
sleep 4
adb exec-out screencap -p > out/1a_natural.png
adb shell am start -n $P/.MainActivity --es rodaje.action look:brillando
sleep 4
adb exec-out screencap -p > out/1b_brillando.png
adb shell am start -n $P/.MainActivity --es rodaje.action looks
sleep 6
adb exec-out screencap -p > out/2_looks_vertical.png
adb shell input keyevent KEYCODE_BACK
sleep 2
adb shell am start -n $P/.MainActivity --es rodaje.action zoom3
sleep 4
adb exec-out screencap -p > out/2b_zoom3_vertical.png
sleep 2
adb shell am start -n $P/.MainActivity --es rodaje.action rec
sleep 15
adb exec-out screencap -p > out/3_grabando_vertical.png
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null
adb shell am start -n $P/.MainActivity --es rodaje.action stop
sleep 12
adb exec-out screencap -p > out/4_guardado_vertical.png

adb shell am start -n $P/.MainActivity --es rodaje.action zoom1
sleep 3
adb shell am start -n $P/.MainActivity --es rodaje.action formato
sleep 4
adb exec-out screencap -p > out/4b_formato_vertical.png
adb shell input keyevent KEYCODE_BACK
sleep 2
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null
adb emu rotate
sleep 12
adb exec-out screencap -p > out/5_horizontal.png
adb shell am start -n $P/.MainActivity --es rodaje.action rec
sleep 15
adb exec-out screencap -p > out/6_grabando_horizontal.png
adb shell am start -n $P/.MainActivity --es rodaje.action stop
sleep 12
adb exec-out screencap -p > out/7_guardado_horizontal.png

adb shell ls -la /sdcard/DCIM/Camera > out/videos.txt 2>&1
adb pull /sdcard/DCIM/Camera/. out/videos/ >> out/videos.txt 2>&1
adb logcat -d > out/logcat.txt
grep -E "FATAL|AndroidRuntime: |Rodaje|Recorder|VideoEncoder" out/logcat.txt | grep -v "Long monitor" | head -300 > out/errores.txt
echo "size=$SIZE density=$DENS" > out/info.txt
exit 0
