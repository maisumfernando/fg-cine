<p align="center"><img src="docs/assets/icone-180.png" width="88" alt="Ícone do FG Cine: anel âmbar com um ponto no centro, sobre fundo preto."></p>

<h1 align="center">FG Cine</h1>

<p align="center">Aplicativo de câmera para Android, com teleprompter que segue a voz, controles manuais e conferência de cada gravação.<br>
Gratuito e de código aberto (Apache 2.0).</p>

<p align="center">
  <a href="https://maisumfernando.github.io/fg-cine/"><strong>Página do app</strong></a> ·
  <a href="../../releases">Baixar o APK</a> ·
  <a href="CHANGELOG.md">Histórico de versões</a> ·
  <a href="../../issues/new/choose">Relatar um problema</a>
</p>

> [!IMPORTANT]
> **Versão de testes, anterior à 1.0.** O FG Cine foi feito e testado **somente no Huawei Pura 80 Pro** (Android 12). Ele foi
> pensado para se adaptar ao que cada celular informa, mas isso ainda não foi comprovado em outros aparelhos: funções podem não
> aparecer ou não funcionar. Use por sua conta e risco, e mantenha cópia do que for importante.

<p align="center">
  <img src="docs/assets/capturas/01_camera_video.webp" width="200" alt="Modo Vídeo: a imagem, o formato no alto, o nível do som, os botões de zoom e os modos.">
  <img src="docs/assets/capturas/81_teleprompter_seguindo.webp" width="200" alt="Teleprompter seguindo a leitura sobre a câmera frontal.">
  <img src="docs/assets/capturas/30_pro_video.webp" width="200" alt="Modo Pro com a régua do obturador aberta e os valores de ISO, EV, branco e foco.">
  <img src="docs/assets/capturas/11_looks_cinema_ambar.webp" width="200" alt="Looks embaixo da imagem, com o Cinema Âmbar escolhido e a força ajustável.">
</p>
<p align="center"><sub>Capturas reais do app no emulador Android. As imagens dentro do visor são fotos do Pexels, e os valores medidos são ilustrativos.</sub></p>

## O que é

Um app de câmera feito sob medida para gravar vídeos para um canal no YouTube: ele mostra o que a câmera está entregando de
verdade, ajuda a controlar o calor do celular, confere cada gravação e traz um teleprompter que acompanha a fala.

O FG Cine é um projeto independente de Fernando Godinho. O código foi escrito por inteligência artificial, no
[Claude Code](https://www.anthropic.com/claude-code), principalmente com o modelo Claude Opus 5.5 e, nas versões 0.5.1 a 0.5.5,
também com o Claude Fable 5.2; as versões da 0.6.0 em diante foram escritas com o Claude Opus 5.6. Fernando definiu o que o app deveria fazer, testou cada
versão no aparelho e relatou o que estava errado. O projeto não é afiliado à Huawei nem à Anthropic.

## Recursos

**Vídeo**
- 4K, 2,7K, 1080p e 720p, em HEVC ou H.264, a 24, 25, 30 ou 60 quadros por segundo, conforme a câmera em uso.
- Formatos que a câmera não anuncia, como 4K a 60 na frontal do Pura 80 Pro: no Pura já vem pronto; nos outros, o app
  pede de vários jeitos, mede, grava um trecho curto e só libera o que tiver a imagem conferida.
- Câmera lenta de 4× e 8×, e time-lapse de 5× a 300×.
- Pausar e continuar no mesmo arquivo, foto sem parar o vídeo e recuperação do que foi gravado se o celular desligar no meio.
- Conferência de cada vídeo: quadros que entraram no arquivo, imagem comparada com a da câmera e sincronia de som e imagem.
- Medidor de som antes de gravar, volume da captação e filtro de vento. Microfone USB ou com fio assume sozinho; o Bluetooth, por
  escolha (ainda não testado com fone de verdade).
- Log (FG Flat) com a LUT de volta, proporções 16:9, 21:9, 4:3 e 1:1, estabilização e som AAC.

**Foto**
- Modos Foto, Noite, Retrato e Luz longa. Alta resolução com todos os pontos do sensor.
- Retrato com recorte fino do contorno e desfoque que aumenta com a distância, mostrado ao vivo.
- Sequência ao segurar o disparador, foto no sorriso, temporizador, flash (na frontal, a tela), proporções e carimbo.

**Controles**
- Modo Pro para vídeo e foto, com réguas de ISO, obturador, compensação, branco em Kelvin e foco.
- Zoom contínuo numa régua só, da ultra-angular à tele, na velocidade do dedo e sem salto entre as lentes. Supermacro e troca
  automática para a lente macro.
- Toque para focar, arrastar para clarear ou escurecer, segurar para travar. Botões de volume como disparador.
- Grade, nível, realce de foco, zebra, histograma e dados técnicos. A interface gira com o celular.

**Cor**
- 15 looks criados para o app, com força ajustável, comparação com a imagem natural e miniatura da cena em cada um. Importação de
  LUTs `.cube`.

**Teleprompter**
- Texto encostado na câmera frontal, ou no centro, à esquerda ou à direita. Segue a voz sem internet (reconhecimento no celular,
  com o Vosk), para quando você para, espera no improviso e marca no vídeo as frases recomeçadas.
- Modos Voz, Voz e ritmo, Velocidade e Manual. Começa junto com a gravação. Roteiros com busca, pastas, favoritos e versões
  anteriores; importa texto, Markdown, Word (.docx) e PDF.

**Ver na TV**
- A imagem limpa da câmera numa TV com o [FG Launcher](https://maisumfernando.github.io/fg-launcher/), pelo Wi-Fi: com o look e o
  recorte, sem grade nem avisos. Serve para se enquadrar gravando com a câmera traseira.
- Em tela cheia ou numa janela pequena por cima de outros aplicativos da TV. Pelo controle remoto dá para gravar, parar, trocar o
  look e espelhar a imagem.
- O som do microfone, só para quem está de fone na TV. A gravação não muda em nada.

**Organização e ajuda**
- Projetos (nome nos arquivos e um álbum por projeto), galeria própria e álbum privado fora da galeria do celular.
- Comandos de voz sem internet ("gravar vídeo", "parar gravação", "tirar foto" e outros).
- Ajuda em todos os controles (segurar, ou modo ajuda), autodiagnóstico e sonda do aparelho.

## Situação e compatibilidade

| | |
|---|---|
| Versão do código | **0.7.2** |
| APK publicado | 0.7.2, de 24/12/2026 |
| Android | 10 ou mais novo (API 29) |
| Processador | 64 bits ARM (`arm64-v8a`) |
| Testado em | Huawei Pura 80 Pro (LMR-LX9), Android 12 |
| Não testado | Qualquer outro aparelho |
| Serviços do Google | Não usa |
| Internet | Não usa. A permissão existe só para mostrar a câmera numa TV da mesma rede |

A 0.6.0 foi testada com os testes automáticos, no emulador e, num pacote de teste, no Pura 80 Pro. As correções feitas a partir desse
teste estão no [histórico](CHANGELOG.md). Ver na TV, da 0.7.0, o teleprompter da 0.7.1 e o retrato e o zoom da 0.7.2 passaram nos testes automáticos e no emulador; no aparelho, ainda não.

### Limitações e problemas conhecidos

- 4K a 60 na câmera frontal funciona no Pura 80 Pro (60,0 quadros por segundo, medidos num clipe de 3 segundos) e já
  vem pronto nele. Em outro celular, o app procura o formato quando ele é escolhido; se a câmera recusa, o relatório da busca
  fica em Documentos/FGCine.
- Com o celular quente, a câmera do Pura 80 Pro baixa sozinha de 30 para 27 e depois para 24 quadros por segundo. O app pede para
  segurar a taxa (dá para desligar) e mostra os quadros reais durante a gravação. Em 4K a 60 na traseira, podem faltar alguns.
- Nos formatos que vão direto da câmera para o arquivo (4K na frontal, 4K e 2,7K a 60 na traseira), o look não entra: escolher um
  faz a resolução ou a taxa descer, com aviso.
- O retrato separa a pessoa e estima as distâncias por reconhecimento da imagem, sem medir a profundidade de verdade. Um objeto
  na mão ou um fundo da cor do cabelo ainda podem denunciar o efeito. Ele vale para fotos, não para vídeo.
- A ultra-angular do Pura 80 Pro é uma câmera separada: a passagem entre ela e a principal leva cerca de meio segundo, disfarçada
  pelo zoom, e não acontece durante a gravação.
- O que a câmera da Huawei tem e o FG Cine não: panorâmica, vídeo com duas câmeras ao mesmo tempo (o aparelho não permite a outros
  apps), abertura variável (idem), embelezamento, documentos e adesivos.
- Uma gravação antiga com o teleprompter saiu com o som atrasado, e a causa não foi confirmada. O app confere a sincronia de cada
  vídeo e avisa se algo não bate.
- O Pura 80 Pro ignora o pedido de foto com o mínimo de processamento.
- O app é feito em português do Brasil.

## Instalar

> [!WARNING]
> **Baixe só pelas [Releases deste repositório](../../releases) ou pela [página do app](https://maisumfernando.github.io/fg-cine/).** Não instale o FG Cine
> vindo de outros sites, grupos, lojas alternativas ou arquivos enviados por mensagem: como o código é aberto, qualquer pessoa
> pode alterar o app, incluir código malicioso e distribuir com o mesmo nome. Desde a 0.7.2, as versões
> oficiais são assinadas com uma chave nova; o certificado tem o SHA-256
> `90f32959e34119da1cd4be569f02073f520563dbbc40453dac91bb55fbb9d465`
> (confira com `apksigner verify --print-certs FGCine-<versão>.apk`). Com o app oficial instalado, o Android recusa instalar por
> cima uma cópia assinada por outra pessoa.

<!-- aviso-versao -->
> Quem ainda tem a 0.5.5 precisa desinstalar antes, porque a assinatura mudou depois dela. Desinstalar apaga os ajustes e os
> arquivos privados do app: copie antes o que quiser guardar.
<!-- /aviso-versao -->

1. Baixe o `FGCine-<versão>.apk` na [página de versões](../../releases) (ou pela [página do app](https://maisumfernando.github.io/fg-cine/)).
2. Abra o arquivo no celular. Na primeira vez, o Android pede para permitir a instalação pelo navegador ou pelo gerenciador de arquivos.
3. Instale, abra e dê as permissões de câmera e microfone. Depois rode o autodiagnóstico (Ajustes > Sobre o app): ele mostra o que
   funciona no seu aparelho.

Para conferir o download, compare o SHA-256 do arquivo com o publicado na versão (`.sha256`). A partir da 0.7.2, as versões são
assinadas com a mesma chave, então uma nova instala por cima da anterior sem apagar nada. Só quem ainda tem a 0.5.5 precisa
desinstalar antes, uma vez. Desinstalar apaga os arquivos privados do app.

## Compilar

Requisitos: JDK 17 e o Android SDK com a plataforma `android-37.0` e as build-tools 37. O Gradle vem pelo wrapper.

```bash
./gradlew assembleDebug          # APK de depuração em app/build/outputs/apk/debug
./gradlew testDebugUnitTest      # testes de unidade
./gradlew assembleRelease        # APK de distribuição (sem assinatura, se não houver keystore.properties)
```

Para assinar a versão de distribuição com a sua própria chave, crie um `keystore.properties` na raiz (ele não vai para o Git):

```properties
storeFile=caminho/para/sua-chave.jks
storePassword=...
keyAlias=...
keyPassword=...
```

O modelo de reconhecimento de fala em português (`vosk-model-small-pt-0.3`, Apache 2.0) já está em `modelos/vosk` e entra no APK
como asset. O arquivo `device_overrides/huawei_lmr-lx9.json` guarda o que foi medido no Pura 80 Pro.

### Organização do código

| Módulo | O que tem |
|---|---|
| `app` | Navegação, galeria, autodiagnóstico, comandos de voz |
| `feature/video` | Tela da câmera, ajustes, looks, gravação |
| `feature/teleprompter` | Teleprompter, roteiros, reconhecimento de fala |
| `core/camera` | Sessão Camera2 |
| `core/pipeline` | Visor e looks na GPU (OpenGL ES) |
| `core/encoder` | Codificação de vídeo e som, MP4 à prova de interrupção, conferência de sincronia |
| `core/audio` | Captura de som única e microfones |
| `core/color` | Looks e LUTs |
| `core/capabilities` | Sonda de capacidades e perfil do aparelho |
| `core/ml` | Recorte de pessoas, distâncias, rostos e sorriso (LiteRT) |
| `core/monitor` | Conexão cifrada com a TV e o codificador da imagem que vai para ela |
| `core/storage`, `core/thermal`, `core/help` | Arquivos, calor e bateria, catálogo de ajuda |
| `designsystem` | Cores, fontes, componentes e ícones |

## Relatar problemas e sugerir recursos

Use as [issues](../../issues/new/choose), com o modelo de relato. Informe o modelo do celular, a versão do Android, a versão do
FG Cine e os passos para o problema acontecer. O relatório do autodiagnóstico (Ajustes > Sobre o app > Autodiagnóstico)
ajuda muito; antes de anexar, confira se ele não tem nada que você não queira tornar público.

## Contribuições

Este projeto não aceita colaboradores externos. Só Fernando Godinho e o Claude, inclusive no Claude Duet, trabalham neste código.

O FG Cine **não aceita contribuições de código**: pull requests de outras pessoas são fechados automaticamente. Relatos de
problemas e sugestões são bem-vindos nas issues. Detalhes em [CONTRIBUTING.md](CONTRIBUTING.md).

## Privacidade

Sem conta, sem servidor e sem coleta. Fotos, vídeos, roteiros e relatórios ficam no celular. Só sai dele a imagem da câmera, cifrada,
para uma TV da sua rede que você autorizou. Detalhes em [PRIVACIDADE.md](PRIVACIDADE.md).

## Licença

O código original do FG Cine está sob a [Apache License 2.0](LICENSE). Avisos de atribuição em [NOTICE](NOTICE); componentes de
terceiros e as licenças deles em [LICENCAS-DE-TERCEIROS.md](LICENCAS-DE-TERCEIROS.md).

Huawei e Pura são marcas da Huawei. Claude e Claude Code são marcas da Anthropic. Os nomes aparecem só para identificar o
aparelho testado e as ferramentas usadas; nenhuma das empresas participa, patrocina ou endossa o projeto.
