#!/usr/bin/env bash
# O rascunho de uma versão, que só o dono do repositório vê. Nunca toca numa versão já publicada.
#   rascunho.sh criar DONO/REPO ETIQUETA COMMIT TÍTULO NOTAS.md ARQUIVO...
#   rascunho.sh apagar DONO/REPO ETIQUETA
set -euo pipefail; acao=$1; repo=$2; etiqueta=$3
publicada=$(gh api "repos/$repo/releases/tags/$etiqueta" --jq .id 2> /dev/null) && [[ $publicada =~ ^[0-9]+$ ]] && { echo "::error::A $etiqueta já está publicada."; exit 1; }
for id in $(gh api "repos/$repo/releases?per_page=100" --jq ".[] | select(.draft and .tag_name == \"$etiqueta\") | .id"); do gh api -X DELETE "repos/$repo/releases/$id"; echo "rascunho anterior apagado"; done
[ "$acao" = criar ] || exit 0
gh release create "$etiqueta" "${@:7}" -R "$repo" --draft --target "$4" --title "$5" --notes-file "$6" > /dev/null
echo "rascunho da $etiqueta pronto: só o dono o vê, na página de versões"
