<p align="center"><img src="docs/assets/icone-180.png" width="88" alt="Ícone do FG Cine: anel âmbar com um ponto no centro, sobre fundo preto."></p>

<h1 align="center">FG Cine</h1>

<p align="center">Aplicativo de câmera para Android, com teleprompter que segue a voz, controles manuais e conferência de cada gravação.<br>
Gratuito, de código aberto (Apache 2.0) e <strong>ainda em versão de testes</strong>.</p>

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
  <img src="docs/assets/capturas/01_camera_video.webp" width="200" alt="Modo Vídeo com o painel de quadros reais, bateria, temperatura e tempo restante.">
  <img src="docs/assets/capturas/81_teleprompter_seguindo.webp" width="200" alt="Teleprompter seguindo a leitura sobre a câmera frontal.">
  <img src="docs/assets/capturas/30_pro_video.webp" width="200" alt="Modo Pro com ISO, obturador, EV, branco e foco.">
  <img src="docs/assets/capturas/11_looks_cinema_ambar.webp" width="200" alt="Painel de looks com o look Cinema Âmbar e a intensidade.">
</p>
<p align="center"><sub>Capturas reais do app no emulador Android. As imagens dentro do visor são fotos ilustrativas do Pexels.</sub></p>

## O que é

Um app de câmera feito sob medida para gravar vídeos para um canal no YouTube: ele mostra o que a câmera está entregando de
verdade, ajuda a controlar o calor do celular, confere cada gravação e traz um teleprompter que acompanha a fala.

O FG Cine é um projeto independente de Fernando Godinho. O código foi escrito por inteligência artificial, no
[Claude Code](https://www.anthropic.com/claude-code), principalmente com o modelo Claude Opus 5.5 e, nas versões 0.5.1 a 0.5.5,
também com o Claude Fable 5.2. Fernando definiu o que o app deveria fazer, testou cada versão no aparelho e relatou o que estava
errado. O projeto não é afiliado à Huawei nem à Anthropic.

## Recursos

**Vídeo**
- 4K, 2.7K, 1080p e 720p, em HEVC ou H.264, a 24, 25, 30 ou 60 quadros por segundo, conforme a câmera em uso. No Pura 80 Pro:
  4K a 60 na traseira e 4K a 30 na frontal.
- Painel com quadros por segundo reais, bateria, temperatura e nível de calor do sistema, tempo que ainda cabe no armazenamento
  e microfone em uso.
- Manter a taxa quando o celular esquenta, apagar a tela durante a gravação e aviso antes de gravar se a câmera já estiver
  abaixo do pedido.
- Conferência de cada clipe: quadros que entraram no arquivo, amostras da imagem comparadas com o arquivo e sincronia de som e imagem.
- Microfone USB ou com fio assume sozinho; microfone Bluetooth por escolha nos ajustes (ainda não testado com fone de verdade).
- Gravação em log (FG Flat) com a LUT de volta, proporções 16:9, 21:9, 4:3 e 1:1, estabilização, áudio AAC.

**Controles**
- Modo Pro para vídeo e foto: ISO, obturador, compensação de exposição, balanço de branco e foco manual.
- Bandeja de lentes, zoom por pinça, supermacro e troca automática para a lente macro.
- Toque para focar, arrastar para clarear ou escurecer, toque longo para travar.
- Grade, realce de foco, zebra e histograma. Interface que gira com o celular deitado.

**Cor**
- 15 looks criados para o app, com intensidade ajustável e miniatura da cena em cada um. Importação de LUTs `.cube`.

**Teleprompter**
- Texto sobre a câmera frontal, perto da lente. Segue a voz sem internet (reconhecimento no celular, com o Vosk), para quando
  você para, espera no improviso e marca no clipe as frases recomeçadas.
- Modos Voz, Voz + ritmo, Velocidade e Manual. Biblioteca de roteiros com busca, pastas, favoritos e versões anteriores;
  importa texto, Markdown, Word (.docx) e PDF.

**Foto, galeria e organização**
- Foto no maior tamanho da câmera, proporções, temporizador, flash, botões de volume como disparador.
- Projetos (nome nos arquivos e um álbum por projeto), galeria própria e arquivos privados fora da galeria do celular.

**Outros**
- Comandos de voz sem internet ("gravar vídeo", "parar gravação", "tirar foto" e outros).
- Ajuda em todos os controles (toque longo ou modo ajuda), autodiagnóstico e sonda de capacidades do aparelho.

## Situação e compatibilidade

| | |
|---|---|
| Versão atual | **0.5.5-beta** (pré-lançamento) |
| Android | 10 ou mais novo (API 29) |
| Processador | 64 bits ARM (`arm64-v8a`) |
| Testado em | Huawei Pura 80 Pro (LMR-LX9), Android 12 |
| Não testado | Qualquer outro aparelho |
| Serviços do Google | Não usa |
| Internet | O app não declara a permissão de internet |

A 0.5.5 foi testada com os testes automáticos e no emulador; a versão anterior (0.5.4) foi a última usada no Pura 80 Pro.

### Limitações e problemas conhecidos

- Estabilização de vídeo ainda simples.
- Em 4K a 60, o último autodiagnóstico no Pura 80 Pro mediu 58,5 quadros por segundo, com alguns quadros faltando (o app avisa).
- Uma gravação com o teleprompter saiu com o som atrasado; o problema foi intermitente e a causa ainda não foi confirmada.
  Desde a 0.5.5 o app confere a sincronia de cada clipe e avisa no resumo.
- Um clipe interrompido de repente (celular desligado no meio) não pode ser aberto.
- O Pura 80 Pro ignora o pedido de foto com o mínimo de processamento.
- Nos formatos que vão direto ao codificador (4K na frontal, 4K e 2.7K a 60 na traseira), escolher um look faz o app gravar pelo
  caminho que aplica a cor, e a resolução ou a taxa desce (com aviso).
- O app é feito em português do Brasil.

## Instalar

> [!WARNING]
> **Baixe só pelas [Releases deste repositório](../../releases) ou pela [página do app](https://maisumfernando.github.io/fg-cine/).** Não instale o FG Cine
> vindo de outros sites, grupos, lojas alternativas ou arquivos enviados por mensagem: como o código é aberto, qualquer pessoa
> pode alterar o app, incluir código malicioso e distribuir com o mesmo nome. Todas as versões oficiais são assinadas com a
> mesma chave; o certificado tem o SHA-256
> `c294f47e90940fae6a647eee544d3fe7f7d12dbe1735f40a720cf24d31a5d686`
> (confira com `apksigner verify --print-certs FGCine-<versão>.apk`). Com o app oficial instalado, o Android recusa instalar por
> cima uma cópia assinada por outra pessoa.

1. Baixe o `FGCine-<versão>.apk` na [página de versões](../../releases) (ou pela [página do app](https://maisumfernando.github.io/fg-cine/)).
2. Abra o arquivo no celular. Na primeira vez, o Android pede para permitir a instalação pelo navegador ou pelo gerenciador de arquivos.
3. Instale, abra e dê as permissões de câmera e microfone. Na primeira abertura, rode o autodiagnóstico: ele mostra o que funciona no seu aparelho.

Para conferir o download, compare o SHA-256 do arquivo com o publicado na versão (`.sha256`). As versões são assinadas com a
mesma chave, então uma nova instala por cima da anterior sem apagar nada. **Não desinstale para atualizar:** desinstalar apaga
os arquivos privados do app.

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
| `core/encoder` | Codificação de vídeo e som, gravação MP4, conferência de sincronia |
| `core/audio` | Captura de som única e microfones |
| `core/color` | Looks e LUTs |
| `core/capabilities` | Sonda de capacidades e perfil do aparelho |
| `core/storage`, `core/thermal`, `core/help`, `core/ml` | Arquivos, calor e bateria, catálogo de ajuda, apoio |
| `designsystem` | Cores, fontes, componentes e ícones |

## Relatar problemas e sugerir recursos

Use as [issues](../../issues/new/choose), com o modelo de relato. Informe o modelo do celular, a versão do Android, a versão do
FG Cine e os passos para o problema acontecer. O relatório do autodiagnóstico (Ajustes > Mais > Autodiagnóstico > Compartilhar)
ajuda muito; antes de anexar, confira se ele não tem nada que você não queira tornar público.

## Contribuições

O FG Cine **não aceita contribuições de código**: pull requests de outras pessoas são fechados automaticamente. Relatos de
problemas e sugestões são bem-vindos nas issues. Detalhes em [CONTRIBUTING.md](CONTRIBUTING.md).

## Privacidade

O app não declara a permissão de internet: o Android não o deixa abrir conexões de rede. Fotos, vídeos, roteiros e relatórios
ficam no celular. Detalhes em [PRIVACIDADE.md](PRIVACIDADE.md).

## Licença

O código original do FG Cine está sob a [Apache License 2.0](LICENSE). Avisos de atribuição em [NOTICE](NOTICE); componentes de
terceiros e as licenças deles em [LICENCAS-DE-TERCEIROS.md](LICENCAS-DE-TERCEIROS.md).

Huawei e Pura são marcas da Huawei. Claude e Claude Code são marcas da Anthropic. Os nomes aparecem só para identificar o
aparelho testado e as ferramentas usadas; nenhuma das empresas participa, patrocina ou endossa o projeto.
