#!/usr/bin/env bash
# Prepara o celular emulado, instala o app, passa por todas as telas e traz as capturas. O tamanho da tela é o do Pura
# 80 Pro e vem da configuração do emulador (ferramentas/tela_do_emulador.sh), antes de ele ligar.
set -u
pacote=com.fgcine.app
mkdir -p telas
adb wait-for-device
adb shell wm size; adb shell wm density
# O furo da câmera no meio do alto da tela.
adb shell cmd overlay enable --user 0 com.android.internal.display.cutout.emulation.tall
adb shell cmd overlay enable --user 0 com.android.internal.systemui.navbar.gestural
adb shell settings put system screen_off_timeout 1800000
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell svc power stayon true
sleep 6
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
for permissao in CAMERA RECORD_AUDIO READ_EXTERNAL_STORAGE; do adb shell pm grant $pacote android.permission.$permissao; done
adb logcat -c
adb shell am instrument -w -e class "$pacote.TelasTest" "$pacote.test/androidx.test.runner.AndroidJUnitRunner" | tee telas/resultado.txt
adb shell am instrument -w -e class "$pacote.DiagnosticoTest" "$pacote.test/androidx.test.runner.AndroidJUnitRunner" | tee -a telas/resultado.txt
adb logcat -d -v time > telas/registro.txt
echo "--- autodiagnóstico ---"
adb shell cat "/sdcard/Android/data/$pacote/files/diagnostico.txt"
echo "--- registro do app ---"
grep -E "FGCine|AndroidRuntime|FATAL|fg-" telas/registro.txt | grep -v "chatty" | cut -c1-260 | tail -220
adb pull "/sdcard/Android/data/$pacote/files/telas" telas/capturas > /dev/null
ls telas/capturas | wc -l
! grep -q "FAILURES\|Process crashed" telas/resultado.txt
