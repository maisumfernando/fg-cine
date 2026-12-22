#!/usr/bin/env python3
"""Escreve as capturas no próprio registro da execução, em texto (base64), para conferir sem baixar o anexo."""
import base64
import glob
import gzip
import io
import os
import sys

from PIL import Image

LINHA = 3000


def imprimir(tipo, nome, dados):
    texto = base64.b64encode(dados).decode()
    print(f"@@{tipo} {nome} {len(texto)}")
    for i in range(0, len(texto), LINHA):
        print("@=" + texto[i:i + LINHA])
    print("@@FIM")


pasta = sys.argv[1]
for caminho in sorted(glob.glob(os.path.join(pasta, "*.png"))):
    imagem = Image.open(caminho).convert("RGB")
    saida = io.BytesIO()
    # As do site são maiores e vão para a página: menos compressão.
    imagem.save(saida, "WEBP", quality=84 if imagem.width > 1000 else 72, method=4)
    imprimir("IMG", os.path.basename(caminho)[:-4], saida.getvalue())
arvores = io.BytesIO()
with gzip.GzipFile(fileobj=arvores, mode="wb") as z:
    for caminho in sorted(glob.glob(os.path.join(pasta, "*.xml"))):
        z.write(f"\n@@@ARQUIVO {os.path.basename(caminho)}\n".encode())
        z.write(open(caminho, "rb").read())
imprimir("XML", "arvores", arvores.getvalue())
