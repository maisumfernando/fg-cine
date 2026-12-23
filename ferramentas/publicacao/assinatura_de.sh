#!/usr/bin/env bash
# Acha a assinatura aprovada que serve para publicar este commit: assinatura_de.sh DONO/REPO VERSÃO. Imprime o número da execução.
# Entre assinar e publicar pode passar tempo, e o texto da versão e o site podem mudar. O que vira aplicativo, não.
set -euo pipefail; repo=$1; v=$2; motivo="Não há assinatura aprovada da $v."
CODIGO=(app core feature designsystem modelos device_overrides gradle gradlew build.gradle.kts settings.gradle.kts gradle.properties ':!*/src/androidTest/*' ':!*/src/test/*')
execucoes=$(gh api "repos/$repo/actions/runs?branch=lancar/$v&status=success&per_page=30" --jq '.workflow_runs[] | select(.path == ".github/workflows/lancar.yml") | "\(.id) \(.head_sha)"')
while read -r id sha; do
  [ -n "$id" ] || continue
  git cat-file -e "$sha^{commit}" 2> /dev/null || git fetch -q origin "$sha" || { motivo="O commit assinado, $sha, não está mais no repositório."; continue; }
  git diff --quiet "$sha" HEAD -- "${CODIGO[@]}" || { motivo="O aplicativo mudou depois da assinatura da $v. Assine de novo."; continue; }
  [ "$(gh api "repos/$repo/actions/runs/$id/artifacts" --jq '[.artifacts[] | select(.name == "assinados" and (.expired | not))] | length')" -gt 0 ] || { motivo="Os arquivos assinados da $v venceram no GitHub. Assine de novo."; continue; }
  echo "$id"; exit 0
done <<< "$execucoes"
echo "::error::$motivo" >&2; exit 1
