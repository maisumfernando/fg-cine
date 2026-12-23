#!/usr/bin/env bash
# O ambiente da assinatura tem revisor e só aceita os ramos lancar/*? Sem isso, a chave seria usada sem ninguém aprovar. ambiente_protegido.sh DONO/REPOSITÓRIO AMBIENTE
set -euo pipefail
ficha=$(curl -fsS -H "Authorization: Bearer $GH_TOKEN" -H "Accept: application/vnd.github+json" "https://api.github.com/repos/$1/environments/$2") || { echo "::error::O ambiente $2 não existe ou não pôde ser lido."; exit 1; }
jq -e '[.protection_rules[]? | select(.type == "required_reviewers") | .reviewers[]?] | length > 0' <<< "$ficha" > /dev/null || { echo "::error::O ambiente $2 está sem revisor. Marque Required reviewers antes de assinar."; exit 1; }
jq -e '.deployment_branch_policy.custom_branch_policies == true' <<< "$ficha" > /dev/null || { echo "::error::O ambiente $2 aceita qualquer ramo. Deixe só lancar/*."; exit 1; }
echo "o ambiente $2 tem revisor e ramos escolhidos"
