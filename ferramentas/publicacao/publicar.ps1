# Publica uma versão do FG Cine para todo mundo baixar.
#
# O que faz, nesta ordem: monta o APK de distribuição, confere se ele leva a assinatura oficial, espera a sua confirmação,
# cria a versão no GitHub com o APK e o SHA-256 e atualiza o site e o README. A chave e as senhas ficam só neste computador, em
# keystore.properties: o script não as lê nem as mostra, quem as usa é o Gradle.
#
# Uso, na pasta do projeto:
#   powershell -ExecutionPolicy Bypass -File ferramentas\publicacao\publicar.ps1
#
# -Ensaiar faz tudo menos publicar: monta, confere e mostra como ficariam o site e o README.
param(
    [switch]$Ensaiar,
    [string]$Certificado = 'c294f47e90940fae6a647eee544d3fe7f7d12dbe1735f40a720cf24d31a5d686'
)
$ErrorActionPreference = 'Stop'
$repositorio = 'maisumfernando/fg-cine'
$raiz = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
Set-Location $raiz
$utf8 = New-Object System.Text.UTF8Encoding($false)

function Passo($texto) { Write-Host ''; Write-Host "== $texto" -ForegroundColor Yellow }
function Parar($texto) { Write-Host ''; Write-Host "PAROU: $texto" -ForegroundColor Red; exit 1 }

# O PowerShell trata qualquer aviso de um programa como erro; aqui o que vale é o código de saída.
function Rodar($programa, [string[]]$argumentos) {
    $antes = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $saida = & $programa @argumentos 2>&1 | ForEach-Object { "$_" } } finally { $ErrorActionPreference = $antes }
    return @{ Codigo = $LASTEXITCODE; Texto = ($saida -join "`n") }
}

# ---------- 1. o código ----------
Passo '1 de 6: conferindo o código'
if (-not (Get-Command git -ErrorAction SilentlyContinue)) { Parar 'o Git não foi encontrado neste computador.' }
if (-not $Ensaiar) {
    $ramo = (Rodar git @('rev-parse', '--abbrev-ref', 'HEAD')).Texto.Trim()
    if ($ramo -ne 'main') { Parar "a pasta está no ramo '$ramo'. Rode: git checkout main" }
    if ((Rodar git @('status', '--porcelain', '--untracked-files=no')).Texto.Trim()) { Parar 'há arquivos alterados nesta pasta que não estão no GitHub. Rode: git status' }
    $puxar = Rodar git @('pull', '--ff-only')
    if ($puxar.Codigo -ne 0) { Parar "não deu para atualizar a pasta com o GitHub:`n$($puxar.Texto)" }
}
$gradle = [IO.File]::ReadAllText("$raiz\app\build.gradle.kts")
$versao = [regex]::Match($gradle, 'versionName = "([^"]+)"').Groups[1].Value
if (-not $versao) { Parar 'não achei o número da versão em app\build.gradle.kts.' }
$notas = "$raiz\ferramentas\publicacao\notas-$versao.md"
if (-not (Test-Path $notas)) { Parar "faltam as notas da versão: $notas" }
Write-Host "Versão $versao"

# ---------- 2. a chave ----------
Passo '2 de 6: procurando a chave de assinatura'
if (-not (Test-Path "$raiz\keystore.properties")) {
    Parar "não achei o keystore.properties em $raiz. Ele fica na pasta do projeto usada nas versões anteriores: rode o script nela."
}
Write-Host 'Encontrada.'

# ---------- 3. o APK ----------
Passo '3 de 6: montando o APK (leva alguns minutos)'
if (-not $env:JAVA_HOME -and -not (Get-Command java -ErrorAction SilentlyContinue)) {
    $jbr = @("$env:ProgramFiles\Android\Android Studio\jbr", "$env:LOCALAPPDATA\Programs\Android Studio\jbr") | Where-Object { Test-Path "$_\bin\java.exe" } | Select-Object -First 1
    if (-not $jbr) { Parar 'o Java não foi encontrado. Instale o Android Studio ou o JDK 17.' }
    $env:JAVA_HOME = $jbr
}
$saida = "$raiz\app\build\outputs\apk\release\app-release.apk"
if (Test-Path $saida) { Remove-Item $saida }
$antes = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
& "$raiz\gradlew.bat" ':app:assembleRelease' '--console=plain'
$codigo = $LASTEXITCODE
$ErrorActionPreference = $antes
if ($codigo -ne 0) { Parar 'a montagem falhou. O motivo está nas linhas acima.' }
if (-not (Test-Path $saida)) { Parar 'o APK saiu sem assinatura. Confira os caminhos dentro do keystore.properties.' }

# ---------- 4. a assinatura ----------
Passo '4 de 6: conferindo a assinatura'
$sdks = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk")
if (Test-Path "$raiz\local.properties") {
    $linha = [regex]::Match([IO.File]::ReadAllText("$raiz\local.properties"), '(?m)^sdk\.dir=(.+)$').Groups[1].Value.Trim()
    if ($linha) { $sdks = @($linha.Replace('\\', '\').Replace('\:', ':')) + $sdks }
}
$apksigner = $sdks | Where-Object { $_ -and (Test-Path "$_\build-tools") } |
    ForEach-Object { Get-ChildItem "$_\build-tools" -Directory | Sort-Object { [version](($_.Name -split '-')[0]) } -Descending } |
    ForEach-Object { "$($_.FullName)\apksigner.bat" } | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $apksigner) { Parar 'não achei o apksigner, que vem com as build-tools do Android SDK.' }
$conferencia = Rodar $apksigner @('verify', '--print-certs', $saida)
if ($conferencia.Codigo -ne 0) { Parar "a assinatura não é válida:`n$($conferencia.Texto)" }
$encontrado = [regex]::Match($conferencia.Texto, 'certificate SHA-256 digest: ([0-9a-f]{64})').Groups[1].Value
if ($encontrado -ne $Certificado) {
    Parar "esta não é a assinatura oficial. Quem já tem o app não conseguiria atualizar.`nEsperada: $Certificado`nEncontrada: $encontrado"
}
Write-Host 'É a assinatura oficial.'

$pasta = "$raiz\build\publicar"
New-Item -ItemType Directory -Force $pasta | Out-Null
$nome = "FGCine-$versao.apk"
$apk = "$pasta\$nome"
Copy-Item $saida $apk -Force
$hash = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLower()
[IO.File]::WriteAllText("$apk.sha256", "$hash  $nome`n", $utf8)
$tamanho = (Get-Item $apk).Length
$megas = ($tamanho / 1MB).ToString('0.0', [Globalization.CultureInfo]::GetCultureInfo('pt-BR'))
Write-Host "Arquivo: $apk ($megas MB)"
Write-Host "SHA-256: $hash"

# ---------- 5. a versão no GitHub ----------
$etiqueta = "v$versao"
$pagina = "https://github.com/$repositorio/releases/tag/$etiqueta"
$link = "https://github.com/$repositorio/releases/download/$etiqueta/$nome"
Passo '5 de 6: publicando no GitHub'
function NoAr($url) {
    try { return [long]"$((Invoke-WebRequest $url -Method Head -UseBasicParsing).Headers['Content-Length'])" } catch { return 0 }
}
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
if ($Ensaiar) {
    Write-Host 'Ensaio: nada foi publicado.'
} elseif ((NoAr $link) -gt 0) {
    # Uma tentativa anterior parou no meio: vale o arquivo que as pessoas já baixam, e não o que acabou de ser montado.
    Write-Host 'Esta versão já está no GitHub. Falta só o site: vou usar o arquivo publicado.'
    Invoke-WebRequest $link -OutFile $apk -UseBasicParsing
    if ((Rodar $apksigner @('verify', '--print-certs', $apk)).Texto -notmatch $Certificado) { Parar 'o arquivo publicado não tem a assinatura oficial. Apague a versão no GitHub.' }
    $hash = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLower()
    $megas = ((Get-Item $apk).Length / 1MB).ToString('0.0', [Globalization.CultureInfo]::GetCultureInfo('pt-BR'))
} else {
    Write-Host 'Antes de continuar, vale instalar este APK no seu celular e gravar um vídeo: ele entra por cima do que você já tem.'
    Write-Host "Ao confirmar, a versão $versao fica disponível para qualquer pessoa."
    if ((Read-Host "Digite PUBLICAR para continuar") -cne 'PUBLICAR') { Parar "nada foi publicado. O APK assinado ficou em $apk" }
    $comGh = (Get-Command gh -ErrorAction SilentlyContinue) -and ((Rodar gh @('auth', 'status')).Codigo -eq 0)
    if ($comGh) {
        $criada = Rodar gh @('release', 'create', $etiqueta, $apk, "$apk.sha256", '--repo', $repositorio, '--target', 'main', '--title', "FG Cine $versao", '--notes-file', $notas, '--latest')
        if ($criada.Codigo -ne 0) { Parar "o GitHub recusou:`n$($criada.Texto)" }
    } else {
        [IO.File]::ReadAllText($notas) | Set-Clipboard
        Start-Process "https://github.com/$repositorio/releases/new?tag=$etiqueta&target=main&title=FG%20Cine%20$versao"
        Start-Process explorer.exe $pasta
        Write-Host ''
        Write-Host 'Abri a página do GitHub e a pasta com os arquivos. Na página:'
        Write-Host '  1. Clique no campo grande de descrição e cole (Ctrl+V): o texto já está copiado.'
        Write-Host "  2. Arraste os dois arquivos da pasta ($nome e $nome.sha256) para a caixa de baixo e espere subirem."
        Write-Host '  3. Deixe marcado "Set as the latest release" e clique em "Publish release".'
        [void](Read-Host 'Depois de publicar, volte aqui e aperte Enter')
    }
    $chegou = $false
    foreach ($tentativa in 1..10) {
        if ((NoAr $link) -eq $tamanho) { $chegou = $true; break }
        Start-Sleep -Seconds 6
    }
    if (-not $chegou) { Parar "o arquivo ainda não aparece em $link. Confira a página da versão e rode o script de novo." }
    Write-Host "No ar: $pagina"
}

# ---------- 6. o site e o README ----------
Passo '6 de 6: atualizando o site e o README'
$data = (Get-Date).ToString('dd/MM/yyyy')
function Campo($html, $campo, $texto) {
    $padrao = New-Object regex ('(<(\w+)[^>]*data-campo="' + $campo + '"[^>]*>)(.*?)(</\2>)'), 'Singleline'
    if ($padrao.Matches($html).Count -ne 1) { Parar "o campo '$campo' não está na página do jeito esperado." }
    return $padrao.Replace($html, [Text.RegularExpressions.MatchEvaluator] { param($m) $m.Groups[1].Value + $texto + $m.Groups[4].Value })
}
function Endereco($html, $campo, $url) {
    $padrao = New-Object regex ('(data-campo="' + $campo + '" href=")[^"]*(")')
    if ($padrao.Matches($html).Count -ne 1) { Parar "o link '$campo' não está na página do jeito esperado." }
    return $padrao.Replace($html, [Text.RegularExpressions.MatchEvaluator] { param($m) $m.Groups[1].Value + $url + $m.Groups[2].Value })
}
$html = [IO.File]::ReadAllText("$raiz\docs\index.html")
$html = Campo $html 'versao' "Versão $versao"
$html = Campo $html 'versao-curta' $versao
$html = Campo $html 'arquivo' $nome
$html = Campo $html 'dados' "$megas MB, publicado em $data"
$html = Campo $html 'aviso-versao' 'Quem já tem o FG Cine instala por cima: os vídeos e os ajustes continuam no lugar.'
$html = Campo $html 'sha256' "SHA-256 $hash"
$html = [regex]::Replace($html, '("softwareVersion":")[^"]*(")', "`${1}$versao`${2}")
$html = Endereco $html 'apk' $link
$html = Endereco $html 'release' $pagina
[IO.File]::WriteAllText("$raiz\docs\index.html", $html, $utf8)

$leia = [IO.File]::ReadAllText("$raiz\README.md")
$linhaApk = New-Object regex '(?m)^\| APK publicado \|[^\r\n]*'
if ($linhaApk.Matches($leia).Count -ne 1) { Parar 'a linha "APK publicado" não está no README do jeito esperado.' }
$leia = $linhaApk.Replace($leia, "| APK publicado | $versao, de $data |")
$leia = [regex]::Replace($leia, '(?s)<!-- aviso-versao -->.*?<!-- /aviso-versao -->\r?\n\r?\n', '')
[IO.File]::WriteAllText("$raiz\README.md", $leia, $utf8)

if ($Ensaiar) {
    Write-Host 'Ensaio: o site e o README mudaram só nesta pasta. Para desfazer: git checkout docs README.md'
    exit 0
}
foreach ($comando in @(@('add', 'docs/index.html', 'README.md'), @('commit', '-m', "Site e README: $versao publicada"), @('push', 'origin', 'main'))) {
    $feito = Rodar git $comando
    if ($feito.Codigo -ne 0) { Parar "a versão já está publicada, mas o site não foi atualizado (git $($comando[0])):`n$($feito.Texto)" }
}
Write-Host ''
Write-Host "Pronto. A $versao está publicada." -ForegroundColor Green
Write-Host "Versão: $pagina"
Write-Host 'Site: https://maisumfernando.github.io/fg-cine/ (leva um ou dois minutos para mudar)'
