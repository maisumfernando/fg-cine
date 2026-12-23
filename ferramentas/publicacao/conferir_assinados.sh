#!/usr/bin/env bash
# Confere o APK assinado antes de entregar ou publicar: conferir_assinados.sh PASTA VERSÃO IMPRESSÃO_DIGITAL.txt
set -euo pipefail; p=$1; v=$2; digital=$(tr -d ': \r\n' < "$3" | tr A-F a-f); S=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
para() { echo "::error::$1"; exit 1; }
a="$p/FGCine-$v.apk"; [ -s "$a" ] || para "Não achei o FGCine-$v.apk."
(cd "$p" && sha256sum --strict -c SOMAS.txt)
certos=$("$S/apksigner" verify --print-certs "$a" 2> /dev/null) || para "O APK não está assinado."
grep -q "certificate SHA-256 digest: $digital" <<< "$certos" || para "O APK foi assinado com outra chave."
"$S/zipalign" -c 4 "$a" || para "O APK está desalinhado."
ficha=$("$S/aapt2" dump badging "$a"); echo "${ficha%%$'\n'*}"
grep -q "^package: name='com.fgcine.app' .*versionName='$v'" <<< "$ficha" || para "Não é o FG Cine oficial na versão $v."
! grep -q "^application-debuggable" <<< "$ficha" || para "É uma versão de teste."
grep -q "^native-code: 'arm64-v8a'$" <<< "$ficha" || para "Os processadores não são os da versão oficial."
echo "tudo certo com o FGCine-$v.apk"
