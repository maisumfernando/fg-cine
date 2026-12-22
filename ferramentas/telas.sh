#!/usr/bin/env bash
# Prepara o celular emulado, instala o app, passa por todas as telas e traz as capturas. O tamanho da tela é o do Pura
# 80 Pro e vem da configuração do emulador (ferramentas/tela_do_emulador.sh), antes de ele ligar.
set -u
pacote=com.fgcine.app
mkdir -p telas
adb wait-for-device
adb shell wm size; adb shell wm density
# Sem o recorte de tela emulado: no Android 12 ele derruba a interface do sistema em seguida, e a janela de erro dela fica
# por cima de tudo.
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell cmd overlay enable --user 0 com.android.internal.systemui.navbar.gestural
adb shell settings put system screen_off_timeout 1800000
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell svc power stayon true
sleep 6
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
for permissao in CAMERA RECORD_AUDIO READ_EXTERNAL_STORAGE; do adb shell pm grant $pacote android.permission.$permissao; done
lancador=$(ls lancador/app/build/outputs/apk/completa/debug/*.apk 2>/dev/null | head -1)
if [ -n "$lancador" ]; then
  adb install -r -g "$lancador"
  adb shell appops set com.fglauncher.app SYSTEM_ALERT_WINDOW allow
  # Já apresentado, em português, e com a câmera do celular numa janela: em tela cheia, ele cobriria o FG Cine.
  echo '{"onboarded":true,"language":"pt-BR","cineOpen":"float","cineSize":2,"homeGuard":false}' > /tmp/config.json
  adb push /tmp/config.json /data/local/tmp/config.json
  adb shell "run-as com.fglauncher.app mkdir -p files; run-as com.fglauncher.app cp /data/local/tmp/config.json files/config.json; run-as com.fglauncher.app ls -l files"
fi
adb logcat -c
testar() { adb shell am instrument -w -e class "$pacote.$1" "$pacote.test/androidx.test.runner.AndroidJUnitRunner" | tee -a telas/resultado.txt; }
for teste in ${TESTES:-ImagemTest RetratoTest LentesTest TelasTest AparelhoTest TvTest VozTest DiagnosticoTest}; do testar "$teste"; done
adb logcat -d -v time > telas/registro.txt
echo "--- autodiagnóstico ---"
adb shell cat "/sdcard/Android/data/$pacote/files/diagnostico.txt"
echo "--- teleprompter ---"
adb shell cat "/sdcard/Android/data/$pacote/files/voz.txt"; echo
echo "--- registro do app ---"
grep -E "[VDIWE]/FGCine" telas/registro.txt | grep -v "FGCineTeste.*\[" | cut -c7-280 | tail -260
echo "--- registro do FG Launcher ---"
grep -E "[VDIWE]/FG +\(" telas/registro.txt | cut -c7-280 | tail -60
echo "--- quedas e câmera ---"
grep -E "AndroidRuntime|FATAL|E/Camera|E/Emulated|E/ACodec|E/MediaCodec" telas/registro.txt | cut -c7-240 | tail -60
adb pull "/sdcard/Android/data/$pacote/files/telas" telas/capturas > /dev/null
ls telas/capturas | wc -l
! grep -q "FAILURES\|Process crashed" telas/resultado.txt
