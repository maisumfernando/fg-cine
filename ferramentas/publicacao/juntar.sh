#!/usr/bin/env bash
# Põe numa pasta o APK que acabou de ser compilado, sem assinatura, e a soma dele: juntar.sh PASTA
set -euo pipefail; d=$1; mkdir -p "$d"
v=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
cp app/build/outputs/apk/release/app-release-unsigned.apk "$d/FGCine-$v.apk"
cd "$d" && sha256sum ./*.apk | sed 's# \./# #' | tee SOMAS.txt
