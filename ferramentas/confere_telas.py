#!/usr/bin/env python3
"""Lê as árvores de elementos das capturas e aponta o que o olho deixa passar: textos ou botões um em cima do outro,
toques pequenos demais e elementos fora da tela.

Uso: confere_telas.py PASTA [pontos por dp, padrão 3]
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

PASTA = sys.argv[1]
DP = float(sys.argv[2]) if len(sys.argv) > 2 else 3.0
TOQUE_MINIMO = 40  # dp


def limites(no):
    nums = list(map(int, re.findall(r"-?\d+", no.get("bounds", "[0,0][0,0]"))))
    return tuple(nums)


def percorre(no, pais, saida):
    x0, y0, x1, y1 = limites(no)
    texto = (no.get("text") or "").strip()
    nome = (no.get("content-desc") or "").strip()
    toque = no.get("clickable") == "true"
    if x1 > x0 and y1 > y0 and (texto or nome or toque):
        saida.append(dict(caixa=(x0, y0, x1, y1), texto=texto, nome=nome, toque=toque, pais=pais, id=id(no)))
    for filho in no:
        percorre(filho, pais + [id(no)], saida)


def cruza(a, b):
    w = min(a[2], b[2]) - max(a[0], b[0])
    h = min(a[3], b[3]) - max(a[1], b[1])
    return max(w, 0) * max(h, 0)


def area(c):
    return (c[2] - c[0]) * (c[3] - c[1])


def rotulo(n):
    return (n["texto"] or n["nome"] or "(sem nome)")[:46]


total = 0
for caminho in sorted(glob.glob(os.path.join(PASTA, "*.xml"))):
    try:
        raiz = ET.parse(caminho).getroot()
    except ET.ParseError:
        continue
    nos = []
    percorre(raiz, [], nos)
    nos = [n for n in nos if n["nome"] != "Imagem da câmera"]
    if not nos:
        continue
    largura = max(limites(filho)[2] for filho in raiz) if len(raiz) else 0
    altura = max(limites(filho)[3] for filho in raiz) if len(raiz) else 0
    achados = []
    for i, a in enumerate(nos):
        for b in nos[i + 1:]:
            if a["id"] in b["pais"] or b["id"] in a["pais"]:
                continue
            # O Compose separa um controle e o texto dele em dois nós vizinhos: um dentro do outro, com o texto no nome.
            grande, pequeno = (a, b) if area(a["caixa"]) >= area(b["caixa"]) else (b, a)
            if pequeno["texto"] and pequeno["texto"].lower() in grande["nome"].lower():
                continue
            if grande["toque"] and not grande["texto"] and not grande["nome"] and pequeno["texto"]:
                continue
            comum = cruza(a["caixa"], b["caixa"])
            menor = min(area(a["caixa"]), area(b["caixa"]))
            # Um elemento que cobre a tela toda (fundo que fecha uma folha) não conta.
            if max(area(a["caixa"]), area(b["caixa"])) > largura * altura * 0.5:
                continue
            if comum > menor * 0.08:
                achados.append(f"sobrepostos {comum * 100 // menor}%: «{rotulo(a)}» {a['caixa']} e «{rotulo(b)}» {b['caixa']}")
        x0, y0, x1, y1 = a["caixa"]
        # Cortado pela borda da tela, só aparece um pedaço: o resto entra ao rolar.
        cortado = x0 <= 0 or y0 <= 0 or x1 >= largura or y1 >= altura
        if a["toque"] and not cortado and (x1 - x0 < TOQUE_MINIMO * DP or y1 - y0 < TOQUE_MINIMO * DP):
            achados.append(f"toque pequeno {(x1 - x0) / DP:.0f}×{(y1 - y0) / DP:.0f} dp: «{rotulo(a)}»")
        if x0 < 0 or y0 < 0 or x1 > largura or y1 > altura:
            achados.append(f"fora da tela: «{rotulo(a)}» {a['caixa']}")
        if a["toque"] and not a["texto"] and not a["nome"]:
            filhos = [n for n in nos if a["id"] in n["pais"] and (n["texto"] or n["nome"])]
            if not filhos:
                achados.append(f"botão sem nome para o leitor de tela {a['caixa']}")
    if achados:
        print(f"\n{os.path.basename(caminho)[:-4]}")
        for linha in dict.fromkeys(achados):
            print("  -", linha)
        total += len(achados)
print(f"\n{total} pontos em {len(glob.glob(os.path.join(PASTA, '*.xml')))} telas")
