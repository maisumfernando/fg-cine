#!/usr/bin/env bash
# O ensaio da assinatura: chaves inventadas, a certa e as erradas. Chamado por .github/workflows/assinatura.yml.
set -euo pipefail; export LC_ALL=C.UTF-8; t=$(mktemp -d); S=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1); solto=$(ls sem-assinatura/FGCine-*.apk)
ficha=$("$S/aapt2" dump badging "$solto"); V=$(sed -n "1s/.*versionName='\([^']*\)'.*/\1/p" <<< "$ficha"); echo "versão $V"
! "$S/apksigner" verify "$solto" > /dev/null 2>&1 || { echo "O APK JÁ VEIO ASSINADO"; exit 1; }; echo "o APK compilado chega sem assinatura"
cria() { keytool -genkeypair -keystore "$t/$1" -storepass "$2" -keypass "${chave:-$2}" -alias "$3" -keyalg RSA -keysize 2048 -validity 30 -dname "CN=$1 $3" "${@:4}" 2> /dev/null; }
digital() { keytool -list -rfc -alias "$3" -keystore "$t/$1" -storepass "$2" 2> /dev/null | openssl x509 -outform der | sha256sum | cut -d' ' -f1; }
roda() { rm -rf saida; FG_CHAVE=$1 FG_SENHA=$2 FG_SENHA_DA_CHAVE=${segunda:-} bash assinar.sh "${4:-sem-assinatura}" saida "$3" > "$t/registro.txt" 2>&1 && r=0 || r=$?; cat "$t/registro.txt"
  [ -z "$(ls -d /dev/shm/tmp.* 2> /dev/null)" ] || { echo "A CHAVE FICOU NA MEMÓRIA"; exit 1; }
  for s in "${1:0:60}" "${2%$'\n'}" "${segunda:-}"; do [ -z "$s" ] || ! grep -qF -- "$s" "$t/registro.txt" || { echo "O REGISTRO MOSTRA A CHAVE OU A SENHA"; exit 1; }; done; return $r; }
aceita() { echo "== assina: $1"; roda "${@:2}" || { echo "DEVIA TER ASSINADO"; exit 1; }; bash conferir_assinados.sh saida "$V" "$4"; }
recusa() { echo "== recusa: $1"; ! roda "${@:3}" || { echo "DEVIA TER RECUSADO"; exit 1; }; grep -q "$2" "$t/registro.txt" || { echo "RECUSOU POR OUTRO MOTIVO"; exit 1; }; [ -z "$(ls saida/*.apk 2> /dev/null)" ] || { echo "SOBROU UM ASSINADO"; exit 1; }; }

# A forma provável da chave antiga: um .jks feito pelo keytool de hoje, com qualquer apelido.
senha='senha de téste $1 "x"'; cria certa.jks "$senha" fgcine; digital certa.jks "$senha" fgcine > "$t/certa.txt"; certa=$(base64 -w0 "$t/certa.jks")
aceita "arquivo .jks como o keytool faz hoje" "$certa" "$senha" "$t/certa.txt"
mv saida saida-boa; cp "$t/certa.txt" saida-boa/impressao-descartavel.txt
cria velha.jks "$senha" upload -storetype JKS; digital velha.jks "$senha" upload > "$t/velha.txt"
aceita "formato JKS antigo, texto com quebras de linha e senha com uma no fim" "$(base64 -w76 "$t/velha.jks")" "$senha"$'\n' "$t/velha.txt"
cria duas.p12 "$senha" outra -storetype PKCS12; cria duas.p12 "$senha" "fg cine"; digital duas.p12 "$senha" "fg cine" > "$t/duas.txt"
aceita "arquivo com duas chaves: acha a certa pela impressão digital" "$(base64 -w0 "$t/duas.p12")" "$senha" "$t/duas.txt"
chave=outra-senha-1 cria dupla.jks "$senha" fgcine -storetype JKS; digital dupla.jks "$senha" fgcine > "$t/dupla.txt"
segunda=outra-senha-1 aceita "arquivo com duas senhas" "$(base64 -w0 "$t/dupla.jks")" "$senha" "$t/dupla.txt"
base64 -d teste/chave.txt > "$t/windows.pfx"; keytool -list -rfc -keystore "$t/windows.pfx" -storepass 'Senha-de-teste-descartavel-1' 2> /dev/null | openssl x509 -outform der | sha256sum | cut -d' ' -f1 > "$t/windows.txt"
aceita "chave criada no Windows (PFX)" "$(cat teste/chave.txt)" 'Senha-de-teste-descartavel-1' "$t/windows.txt"

recusa "duas senhas, mas só uma guardada" "FG_SENHA_DA_CHAVE" "$(base64 -w0 "$t/dupla.jks")" "$senha" "$t/dupla.txt"
recusa "senha errada" "não abriu" "$certa" "outra senha" "$t/certa.txt"
recusa "chave de outro aplicativo" "não é a da versão publicada" "$certa" "$senha" impressao.txt
recusa "chave cortada" "não abriu\|incompleto" "${certa:0:900}" "$senha" "$t/certa.txt"
recusa "sem a chave" "FG_CHAVE" "" "$senha" "$t/certa.txt"
recusa "sem a senha" "FG_SENHA" "$certa" "" "$t/certa.txt"
keytool -exportcert -rfc -alias fgcine -keystore "$t/certa.jks" -storepass "$senha" 2> /dev/null > "$t/c.pem"; keytool -importcert -noprompt -alias so-o-certificado -file "$t/c.pem" -keystore "$t/semchave.p12" -storepass "$senha" 2> /dev/null
recusa "arquivo só com o certificado" "não tem uma chave" "$(base64 -w0 "$t/semchave.p12")" "$senha" "$t/certa.txt"
cp -r sem-assinatura trocada; echo x >> "trocada/FGCine-$V.apk"; recusa "arquivo trocado" "não é o que foi compilado" "$certa" "$senha" "$t/certa.txt" trocada

echo "== a conferência recusa"
nega() { ! bash conferir_assinados.sh "${@:2}" > "$t/nega.txt" 2>&1 || { echo "ACEITOU: $1"; exit 1; }; echo "$1: $(tail -1 "$t/nega.txt")"; }
nega "impressão digital de outro aplicativo" saida-boa "$V" impressao.txt
nega "versão diferente" saida-boa 9.9.9 "$t/certa.txt"
nega "APK sem assinatura" sem-assinatura "$V" "$t/certa.txt"

echo "== ambiente sem proteção"; ! bash ambiente_protegido.sh "$GITHUB_REPOSITORY" ambiente-que-nao-existe || { echo "ACEITOU UM AMBIENTE QUE NÃO EXISTE"; exit 1; }
echo "TUDO CERTO NA ASSINATURA"
