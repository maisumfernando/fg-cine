#!/usr/bin/env bash
# O ensaio do que vem depois da assinatura: ensaio_do_depois.sh PASTA_COM_O_APK_ASSINADO_COM_A_CHAVE_DESCARTÁVEL
# Nada sai desta máquina, a não ser um rascunho com um texto dentro, criado e apagado aqui mesmo para provar que os dois passos funcionam.
set -euo pipefail; pasta=$1; P=ferramentas/publicacao; V=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts); O=c294f47e90940fae6a647eee544d3fe7f7d12dbe1735f40a720cf24d31a5d686
falha() { echo "::error::$1"; exit 1; }
volta() { git checkout -q -- docs README.md CONTRIBUTING.md "$P"; }

echo "== com a chave antiga"; test -s "$P/notas-$V.md"; python3 $P/site_e_leiame.py "$pasta" "$V" 01/01/2027; git diff --stat
soma=$(sha256sum "$pasta/FGCine-$V.apk" | cut -d' ' -f1)
grep -q "SHA-256 $soma" docs/index.html && grep -q "releases/download/v$V/FGCine-$V.apk" docs/index.html && grep -q "instala por cima" docs/index.html || falha "a página não ficou certa"
grep -q "^| APK publicado | $V, de 01/01/2027 |" README.md && ! grep -q "aviso-versao" README.md && ! grep -q "0\.5\.5-beta" README.md || falha "o leia-me não ficou certo"
! grep -q "0\.5\.5-beta\|sai em breve\|a caminho" docs/index.html || falha "a página ainda fala da versão antiga"
volta

echo "== com uma chave nova"; nova=$(cat "$pasta/impressao-descartavel.txt"); python3 $P/chave_nova.py "$nova"
sobrou=$(grep -rlI "$O" . --exclude-dir=.git --exclude-dir="$pasta" | grep -v "site_e_leiame.py\|chave_nova.py\|ensaio_do_depois.sh\|notas-0.6.0.md" || true); [ -z "$sobrou" ] || falha "a impressão digital antiga sobrou em: $sobrou"
(cd "$pasta" && [ -f SOMAS.txt ]) && bash $P/conferir_assinados.sh "$pasta" "$V" $P/impressao.txt
python3 $P/site_e_leiame.py "$pasta" "$V"; grep -q "desinstalar antes" docs/index.html && grep -q "desinstalar antes" README.md && grep -q "desinstalar antes" "$P/notas-$V.md" || falha "faltou avisar que é preciso desinstalar"
! python3 $P/chave_nova.py "$O" || falha "aceitou trocar pela mesma chave"; ! python3 $P/chave_nova.py abc || falha "aceitou uma impressão digital pela metade"
volta; [ -z "$(git status --porcelain --untracked-files=no)" ] || falha "o ensaio deixou mudanças"

echo "== publicar sem assinatura aprovada"; ! bash $P/assinatura_de.sh "$GITHUB_REPOSITORY" 0.0.0 || falha "achou uma assinatura que não existe"

echo "== o rascunho"; echo "ensaio, sem aplicativo dentro" > /tmp/ensaio.txt; e=ensaio-do-rascunho
trap 'bash $P/rascunho.sh apagar "$GITHUB_REPOSITORY" "$e"' EXIT
for i in 1 2; do bash $P/rascunho.sh criar "$GITHUB_REPOSITORY" "$e" "$GITHUB_SHA" "Ensaio do rascunho" "$P/notas-$V.md" /tmp/ensaio.txt; done
n=$(gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" --jq "[.[] | select(.tag_name == \"$e\")] | [length, (.[0].draft | tostring), (.[0].assets | length | tostring)] | map(tostring) | join(\" \")"); [ "$n" = "1 true 1" ] || falha "o rascunho saiu errado: $n"
curl -s -o /dev/null -w "quem está de fora recebe %{http_code} ao pedir o rascunho\n" "https://api.github.com/repos/$GITHUB_REPOSITORY/releases/tags/$e"
bash $P/rascunho.sh apagar "$GITHUB_REPOSITORY" "$e"; trap - EXIT
[ "$(gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" --jq "[.[] | select(.tag_name == \"$e\")] | length")" = 0 ] || falha "o rascunho do ensaio ficou"
! bash $P/rascunho.sh apagar "$GITHUB_REPOSITORY" v0.5.5-beta || falha "mexeria numa versão publicada"
echo "TUDO CERTO NO DEPOIS"
