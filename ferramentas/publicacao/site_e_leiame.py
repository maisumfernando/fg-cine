#!/usr/bin/env python3
"""Atualiza a página e o leia-me depois que uma versão foi publicada: site_e_leiame.py PASTA_COM_O_APK VERSÃO [DD/MM/AAAA]

Faz o que o último passo do publicar.ps1 fazia no computador. Só muda os arquivos desta pasta: enviar ao main é outro passo."""
import datetime, hashlib, pathlib, re, sys

raiz = pathlib.Path(__file__).resolve().parents[2]
pasta, versao = pathlib.Path(sys.argv[1]), sys.argv[2]
data = sys.argv[3] if len(sys.argv) > 3 else datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=-3))).strftime("%d/%m/%Y")
nome, repo = f"FGCine-{versao}.apk", "https://github.com/maisumfernando/fg-cine"
apk = (pasta / nome).read_bytes()
soma, megas = hashlib.sha256(apk).hexdigest(), f"{len(apk) / 2**20:.1f}".replace(".", ",")
ANTIGA = "c294f47e90940fae6a647eee544d3fe7f7d12dbe1735f40a720cf24d31a5d686"
mesma = (raiz / "ferramentas/publicacao/impressao.txt").read_text().strip().replace(":", "").lower() == ANTIGA


def ler(arquivo):
    """O texto com quebras simples, e a quebra que o arquivo usava, para o Git não ver o arquivo inteiro como mudado."""
    texto = arquivo.read_bytes().decode("utf-8")
    return texto.replace("\r\n", "\n"), "\r\n" if "\r\n" in texto else "\n"


def um(padrao, troca, texto, o_que):
    novo, n = re.subn(padrao, troca, texto, flags=re.S | re.M)
    if n != 1:
        sys.exit(f"PAROU: {o_que} aparece {n} vezes, e devia aparecer uma.")
    return novo


pagina = raiz / "docs/index.html"
html, fim_html = ler(pagina)
campos = {
    "versao": f"Versão {versao}", "versao-curta": versao, "arquivo": nome, "dados": f"{megas} MB, publicado em {data}", "sha256": f"SHA-256 {soma}",
    "aviso-versao": "Quem já tem o FG Cine instala por cima: os vídeos e os ajustes continuam no lugar." if mesma else
    "Quem ainda tem a 0.5.5 precisa desinstalar antes, porque a assinatura mudou depois dela. Ao desinstalar, você perde o que está dentro do app: ajustes, roteiros do teleprompter, LUTs importados e galeria privada. Copie antes o que quiser guardar. Os vídeos e fotos que estão na galeria do celular continuam.",
}
for campo, texto in campos.items():
    html = um(rf'(<(\w+)[^>]*data-campo="{campo}"[^>]*>)(.*?)(</\2>)', lambda m: m[1] + texto + m[4], html, f'o campo "{campo}"')
html = um(r'("softwareVersion":")[^"]*(")', lambda m: m[1] + versao + m[2], html, "softwareVersion")
for campo, url in (("apk", f"{repo}/releases/download/v{versao}/{nome}"), ("release", f"{repo}/releases/tag/v{versao}")):
    html = um(rf'(data-campo="{campo}" href=")[^"]*(")', lambda m: m[1] + url + m[2], html, f'o link "{campo}"')
pagina.write_bytes(html.replace("\n", fim_html).encode("utf-8"))

leiame = raiz / "README.md"
md, fim_md = ler(leiame)
md = um(r"^\| APK publicado \|[^\n]*", lambda m: f"| APK publicado | {versao}, de {data} |", md, 'a linha "APK publicado"')
aviso = "" if mesma else ("<!-- aviso-versao -->\n> Quem ainda tem a 0.5.5 precisa desinstalar antes, porque a assinatura mudou depois dela. Desinstalar apaga os ajustes e os\n"
                          "> arquivos privados do app: copie antes o que quiser guardar.\n<!-- /aviso-versao -->\n\n")
if "<!-- aviso-versao -->" in md or aviso:
    md = um(r"<!-- aviso-versao -->.*?<!-- /aviso-versao -->\n\n", lambda m: aviso, md, "o aviso da versão")
leiame.write_bytes(md.replace("\n", fim_md).encode("utf-8"))
print(f"página e leia-me na {versao}: {megas} MB, {data}, {soma}" + ("" if mesma else ", com o aviso de assinatura nova"))
