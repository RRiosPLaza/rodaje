#!/bin/bash
# Installs Rodaje on the emulator, opens it, records a short take and keeps screenshots and logs.
set -x
mkdir -p out
P=cl.kintun.rodaje
adb install -r app-release.apk > out/install.txt 2>&1
adb shell pm grant $P android.permission.CAMERA
adb shell pm grant $P android.permission.RECORD_AUDIO
adb logcat -c
adb shell am start -n $P/.MainActivity
sleep 15
adb exec-out screencap -p > out/1_camara.png
adb shell am start -n $P/.MainActivity --es rodaje.action looks
sleep 5
adb exec-out screencap -p > out/2_looks.png
adb shell input keyevent KEYCODE_BACK
adb shell am start -n $P/.MainActivity --es rodaje.action rec
sleep 8
adb exec-out screencap -p > out/3_grabando.png
SIZE=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
A=${SIZE%x*}; B=${SIZE#*x}
if [ "$A" -gt "$B" ]; then W=$A; H=$B; else W=$B; H=$A; fi
DENS=$(adb shell wm density | grep -oE '[0-9]+' | tail -1)
X=$(( W - (12 + 6 + 29) * DENS / 160 ))
Y=$(( H / 2 ))
adb shell input tap $X $Y
sleep 5
adb exec-out screencap -p > out/4_guardado.png
adb shell content query --uri content://media/external/video/media --projection _display_name:relative_path:duration > out/videos.txt 2>&1
adb logcat -d > out/logcat.txt
grep -E "FATAL|AndroidRuntime|Rodaje|CameraX|SurfaceProcessor" out/logcat.txt | head -300 > out/errores.txt
echo "size=$SIZE density=$DENS tap=$X,$Y" > out/info.txt
exit 0
