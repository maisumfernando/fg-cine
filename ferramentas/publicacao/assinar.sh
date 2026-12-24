#!/usr/bin/env bash
# Assina o APK de uma versão dentro do GitHub: assinar.sh PASTA_SEM_ASSINATURA PASTA_DE_SAÍDA IMPRESSÃO_DIGITAL.txt
# FG_CHAVE é o arquivo da chave em base64 e FG_SENHA é a senha dela. As duas vêm dos segredos do ambiente "assinatura", que só chegam aqui
# depois da aprovação do dono. FG_SENHA_DA_CHAVE só existe se o arquivo tiver duas senhas diferentes. A chave nunca toca o disco: fica na
# memória da máquina e some no fim, dê certo ou não. Nada dela vai para o registro. Veio do FG Launcher, com a escolha da chave refeita.
set +x; set -euo pipefail; umask 077; export LC_ALL=C.UTF-8
para() { echo "::error::$1"; exit 1; }
de=$1; saida=$2; digital=$(tr -d ': \r\n' < "$3" | tr A-F a-f); [ ${#digital} = 64 ] || para "A impressão digital em $3 está incompleta."
[ -n "${FG_CHAVE:-}" ] || para "Falta o segredo FG_CHAVE no ambiente assinatura."
[ -n "${FG_SENHA:-}" ] || para "Falta o segredo FG_SENHA no ambiente assinatura."
FG_SENHA=${FG_SENHA%$'\n'}; FG_SENHA=${FG_SENHA%$'\r'}; export FG_SENHA
FG_SENHA_DA_CHAVE=${FG_SENHA_DA_CHAVE:-$FG_SENHA}; FG_SENHA_DA_CHAVE=${FG_SENHA_DA_CHAVE%$'\n'}; FG_SENHA_DA_CHAVE=${FG_SENHA_DA_CHAVE%$'\r'}; export FG_SENHA_DA_CHAVE
S=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)

# 1. O arquivo é o que foi compilado nesta mesma execução.
(cd "$de" && sha256sum --strict -c SOMAS.txt) || para "O arquivo não é o que foi compilado."

# 2. A chave abre com a senha e é a da versão publicada. Com outra, quem já tem o app não conseguiria atualizar.
cofre=$(mktemp -d -p /dev/shm); trap 'rm -rf "$cofre"' EXIT; trap 'exit 1' INT TERM HUP
if ! printf %s "$FG_CHAVE" | tr -d ' \t\r\n' | base64 -d > "$cofre/chave" 2> /dev/null; then
  # Diz o que parece ter sido colado, sem mostrar nada do conteúdo: o registro é público.
  t=$(printf %s "$FG_CHAVE" | tr -d ' \t\r\n'); s=$(printf %s "$FG_SENHA" | tr -d ' \t\r\n')
  [[ $s != MII* || ${#s} -lt 1000 ]] || para "Os segredos estão trocados: a chave foi colada em FG_SENHA. Cole a chave em FG_CHAVE e a senha em FG_SENHA."
  [[ $t != *ReadAllBytes* && $t != '&{'* ]] || para "Em FG_CHAVE foi colado o comando do PowerShell, e não a chave que ele copia."
  [[ $t != MII* ]] || para "O texto em FG_CHAVE está incompleto ou tem letras a mais: começa certo, mas não é a chave inteira."
  [ ${#t} -ge 1000 ] || para "Em FG_CHAVE há um texto curto, como uma senha ou um nome, e não a chave."
  para "O texto em FG_CHAVE não começa com MII: não é a chave."
fi
unset FG_CHAVE
lista() { keytool -J-Duser.language=en -list "$@" -keystore "$cofre/chave" -storepass:env FG_SENHA 2> /dev/null; }
detalhes=$(lista -v) || para "A chave não abriu. Confira FG_CHAVE e FG_SENHA."
# O nome interno da chave não importa: vale a que tiver a impressão digital oficial.
apelido=; achada=
while IFS= read -r nome; do
  [ -n "$nome" ] || continue
  esta=$(lista -rfc -alias "$nome" | openssl x509 -outform der 2> /dev/null | sha256sum | cut -d' ' -f1) || continue
  achada=$esta; [ "$esta" != "$digital" ] || { apelido=$nome; break; }
done < <(awk '/^Alias name: /{n=substr($0,13)} /^Entry type: PrivateKeyEntry/{print n}' <<< "$detalhes")
[ -n "$achada" ] || para "Este arquivo abriu, mas não tem uma chave de assinar."
[ -n "$apelido" ] || para "Esta chave não é a da versão publicada. A impressão digital dela é $achada."

# 3. Assinar, e conferir a assinatura e o conteúdo.
mkdir -p "$saida"
for a in "$de"/*.apk; do
  n=$(basename "$a")
  "$S/apksigner" sign --ks "$cofre/chave" --ks-pass env:FG_SENHA --ks-key-alias "$apelido" --key-pass env:FG_SENHA_DA_CHAVE --v4-signing-enabled false --out "$saida/$n" "$a" > /dev/null 2>&1 ||
    { rm -f "$saida/$n"; para "$n não foi assinado. Se o arquivo da chave tem duas senhas (storePassword e keyPassword, no keystore.properties), guarde a segunda em FG_SENHA_DA_CHAVE."; }
  certos=$("$S/apksigner" verify --print-certs "$saida/$n" 2> /dev/null) && [[ $certos == *"certificate SHA-256 digest: $digital"* ]] || { rm -f "$saida/$n"; para "A assinatura de $n não confere."; }
  python3 -I - "$a" "$saida/$n" <<'P' || { rm -f "$saida/$n"; para "O conteúdo de $n mudou."; }
import re, sys, zipfile
def tudo(p): return {i.filename: (i.CRC, i.file_size, i.compress_type) for i in zipfile.ZipFile(p).infolist() if not re.fullmatch(r"META-INF/([^/]+\.(SF|RSA|DSA|EC)|MANIFEST\.MF)", i.filename)}
sys.exit(tudo(sys.argv[1]) != tudo(sys.argv[2]))
P
  echo "assinado: $n"
done
(cd "$saida" && sha256sum *.apk | tee SOMAS.txt); chmod -R a+rX "$saida"
