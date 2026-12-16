#!/bin/bash
# Installs Rodaje on the emulator, opens it, records a take and keeps screenshots and logs.
set -x
mkdir -p out
P=cl.kintun.rodaje
adb install -r app-release.apk > out/install.txt 2>&1
adb shell pm grant $P android.permission.CAMERA
adb shell pm grant $P android.permission.RECORD_AUDIO
adb logcat -c
adb shell am start -n $P/.MainActivity
sleep 20
adb exec-out screencap -p > out/1_camara.png
SIZE=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
A=${SIZE%x*}; B=${SIZE#*x}
if [ "$A" -gt "$B" ]; then W=$A; H=$B; else W=$B; H=$A; fi
DENS=$(adb shell wm density | grep -oE '[0-9]+' | tail -1)
adb shell am start -n $P/.MainActivity --es rodaje.action looks
sleep 6
adb exec-out screencap -p > out/2_looks.png
adb shell input tap $(( W / 8 )) $(( H / 2 ))
sleep 2
adb shell am start -n $P/.MainActivity --es rodaje.action rec
sleep 20
adb exec-out screencap -p > out/3_grabando.png
X=$(( W - (12 + 6 + 29) * DENS / 160 ))
Y=$(( H / 2 + 8 * DENS / 160 ))
adb shell input tap $X $Y
sleep 12
adb exec-out screencap -p > out/4_guardado.png
adb shell ls -la /sdcard/DCIM/Camera > out/videos.txt 2>&1
adb logcat -d > out/logcat.txt
grep -E "FATAL|AndroidRuntime: |Rodaje|Recorder|VideoEncoder" out/logcat.txt | grep -v "Long monitor" | head -300 > out/errores.txt
echo "size=$SIZE density=$DENS stoptap=$X,$Y" > out/info.txt
exit 0
