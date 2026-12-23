#!/usr/bin/env python3
"""Só se a chave antiga não aparecer: põe a impressão digital da chave nova em tudo o que a cita. chave_nova.py IMPRESSÃO_DIGITAL

A impressão digital não é segredo. A chave e a senha nunca passam por aqui. Rode antes de enviar o código a lancar/X.Y.Z."""
import pathlib, re, sys

raiz = pathlib.Path(__file__).resolve().parents[2]
nova = re.sub(r"[^0-9a-f]", "", sys.argv[1].lower())
if len(nova) != 64:
    sys.exit("PAROU: a impressão digital tem 64 letras e números.")
versao = re.search(r'versionName = "([^"]+)"', (raiz / "app/build.gradle.kts").read_text(encoding="utf-8"))[1]
antiga = "c294f47e90940fae6a647eee544d3fe7f7d12dbe1735f40a720cf24d31a5d686"
if nova == antiga:
    sys.exit("Esta já é a impressão digital das versões publicadas: não há nada para trocar.")
notas = f"ferramentas/publicacao/notas-{versao}.md"

# O que cada texto dizia, e o que passa a dizer. {antiga} e {nova} são as impressões digitais.
trocas = {
    "README.md": [
        ("Todas as versões oficiais são assinadas com a\n> mesma chave; o certificado tem o SHA-256\n> `{antiga}`",
         f"Desde a {versao}, as versões\n> oficiais são assinadas com uma chave nova; o certificado tem o SHA-256\n> `{{nova}}`"),
        ("As versões são assinadas com a\nmesma chave, então uma nova instala por cima da anterior sem apagar nada. **Não desinstale para atualizar:** desinstalar apaga\nos arquivos privados do app.",
         f"A partir da {versao}, as versões são\nassinadas com a mesma chave, então uma nova instala por cima da anterior sem apagar nada. Só quem ainda tem a 0.5.5 precisa\ndesinstalar antes, uma vez. Desinstalar apaga os arquivos privados do app."),
    ],
    "CONTRIBUTING.md": [("`{antiga}`", "`{nova}`")],
    "docs/index.html": [
        ("Todas as versões oficiais são assinadas com a mesma chave.", f"Desde a {versao}, as versões oficiais são assinadas com uma chave nova. As versões até a 0.5.5 têm a assinatura antiga."),
        ("{antiga}", "{nova}"),
    ],
    notas: [
        ("O certificado de assinatura oficial, o mesmo em todas as versões, tem o SHA-256 `{antiga}`.",
         f"O certificado de assinatura oficial é novo, usado a partir desta versão, e tem o SHA-256 `{{nova}}`."),
        ("3. **Para atualizar, instale por cima.** Desinstalar apaga os arquivos privados do app.",
         "3. **Quem tem a 0.5.5 precisa desinstalar antes,** porque a assinatura mudou. Desinstalar apaga os ajustes e os arquivos privados do app: copie antes o que quiser guardar."),
    ],
    "ferramentas/publicacao/publicar.ps1": [("{antiga}", "{nova}")],
}
prontos = {}
for arquivo, pares in trocas.items():
    texto = (raiz / arquivo).read_bytes().decode("utf-8")
    fim = "\r\n" if "\r\n" in texto else "\n"
    texto = texto.replace("\r\n", "\n")
    for de, para in pares:
        de, para = de.replace("{antiga}", antiga), para.replace("{nova}", nova)
        if texto.count(de) != 1:
            sys.exit(f"PAROU, sem mudar nada: em {arquivo}, o trecho aparece {texto.count(de)} vezes, e devia aparecer uma:\n{de}")
        texto = texto.replace(de, para)
    prontos[arquivo] = texto.replace("\n", fim)
for arquivo, texto in prontos.items():
    (raiz / arquivo).write_bytes(texto.encode("utf-8"))
(raiz / "ferramentas/publicacao/impressao.txt").write_text(":".join(nova[i:i + 2] for i in range(0, 64, 2)).upper() + "\n")
print("impressão digital trocada em: " + ", ".join([*prontos, "ferramentas/publicacao/impressao.txt"]))
