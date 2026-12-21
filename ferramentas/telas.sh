#!/usr/bin/env bash
# Prepara o celular emulado com a tela do Pura 80 Pro, instala o app, passa por todas as telas e traz as capturas.
set -u
pacote=com.fgcine.app
mkdir -p telas
adb wait-for-device
adb shell wm size 1276x2848
adb shell wm density 480
adb shell cmd overlay enable --user 0 com.android.internal.display.cutout.emulation.tall
adb shell settings put system screen_off_timeout 1800000
adb shell settings put global sysui_demo_allowed 1
adb shell svc power stayon true
sleep 4
for comando in "enter" "clock -e hhmm 0941" "battery -e level 100 -e plugged false" "network -e wifi show -e level 4" "notifications -e visible false"; do
  adb shell am broadcast -a com.android.systemui.demo -e command $comando > /dev/null
done
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
for permissao in CAMERA RECORD_AUDIO READ_EXTERNAL_STORAGE; do adb shell pm grant $pacote android.permission.$permissao; done
adb logcat -c
adb shell am instrument -w -e class "$pacote.TelasTest" "$pacote.test/androidx.test.runner.AndroidJUnitRunner" | tee telas/resultado.txt
adb logcat -d -v time > telas/registro.txt
adb pull "/sdcard/Android/data/$pacote/files/telas" telas/capturas
ls telas/capturas | head -80
! grep -q "FAILURES\|Process crashed" telas/resultado.txt
