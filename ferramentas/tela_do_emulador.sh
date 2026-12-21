#!/usr/bin/env bash
# Dá ao celular emulado a tela do Pura 80 Pro. Roda depois de o AVD ser criado e antes de ele ligar: mudar o tamanho com
# ele ligado derruba a interface do sistema.
set -eu
configuracao="$HOME/.android/avd/test.avd/config.ini"
sed -i '/^hw.lcd.width/d;/^hw.lcd.height/d;/^hw.lcd.density/d;/^skin.name/d;/^skin.path/d;/^showDeviceFrame/d' "$configuracao"
printf 'hw.lcd.width=1276\nhw.lcd.height=2848\nhw.lcd.density=480\nshowDeviceFrame=no\nskin.name=1276x2848\nskin.path=_no_skin\n' >> "$configuracao"
cat "$configuracao"
