Câmera, gravação e interface refeitas, retrato e zoom novos, teleprompter que anda com a voz e a imagem da câmera na TV.

## O que é o FG Cine

App de câmera para Android, gratuito e de código aberto (Apache 2.0): vídeo até 4K a 60 nas duas câmeras do Huawei Pura 80 Pro, modo Pro, 15 looks, teleprompter que segue a voz sem internet, conferência de cada gravação e galeria com projetos e arquivos privados. Nada do que você grava sai do celular pela internet.

Página do app: https://maisumfernando.github.io/fg-cine/

## Novidades desde a 0.5.5

- **Retrato refeito.** O app recorta a pessoa pelo contorno, com fios de cabelo, chapéu e óculos, e o fundo desfoca conforme a distância. Vale para fotos.
- **Zoom contínuo.** Tocar numa lente leva o zoom até ela sem pular, e arrastar move na velocidade do dedo.
- **4K a 60 na câmera frontal.** A câmera não anuncia esse formato, e no Pura 80 Pro ele já vem pronto. Em outros celulares, o app procura o jeito certo de pedir e só libera se a imagem conferir.
- **Teleprompter que anda com a voz:** acompanha o ritmo da leitura, para quando você para e entende a frase recomeçada. Fica encostado na lente, no centro ou nos lados, e começa junto com a gravação.
- **Ver na TV:** a imagem limpa da câmera, com o look, numa TV com o [FG Launcher](https://maisumfernando.github.io/fg-launcher/), pelo Wi-Fi da casa.
- **Modos novos:** Noite, Retrato, Luz longa, Câmera lenta (4× e 8×) e Time-lapse (5× a 300×).
- **Interface redesenhada**, em pé e deitado, com os modos e o disparador em lugar fixo.
- **Gravação mais segura:** pausar e continuar no mesmo arquivo, foto durante o vídeo e recuperação do que foi gravado se o celular desligar no meio.
- Alta resolução, sequência de fotos, foto no sorriso, tela como flash na selfie, medidor de som e filtro de vento.

A lista completa, com as correções, está no [histórico](https://github.com/maisumfernando/fg-cine/blob/main/CHANGELOG.md).

## A permissão de internet

A partir da 0.7.0, o app declara a permissão de internet, porque o Android a exige até para falar com uma TV da mesma casa. Ela só serve para o Ver na TV: o app recusa endereços de fora da rede de casa. A [política de privacidade](https://maisumfernando.github.io/fg-cine/privacidade.html) explica.

## Situação dos testes

- A 0.7.2 passou nos testes automáticos, no emulador e junto com o FG Launcher. No Huawei Pura 80 Pro (Android 12), o único celular em que o app foi testado, ela ainda não rodou. Em outros celulares, funções podem não aparecer ou não funcionar.
- Com o celular quente, a câmera do Pura 80 Pro entrega menos quadros por conta própria. O app pede para segurar a taxa e mostra os quadros reais durante a gravação.
- A ultra-angular do Pura 80 Pro é uma câmera separada: a passagem para ela leva cerca de meio segundo e não acontece durante a gravação.
- O que a câmera da Huawei tem e o FG Cine não: panorâmica, vídeo com duas câmeras, abertura variável, embelezamento, documentos e adesivos.

## Instalar ou atualizar

1. Baixe o `FGCine-0.7.2.apk` abaixo, no celular.
2. Abra o arquivo e permita a instalação pelo navegador ou pelo gerenciador de arquivos, se o Android pedir.
3. **Quem tem a 0.5.5 precisa desinstalar antes,** porque a assinatura mudou. Desinstalar apaga os ajustes e os arquivos privados do app: copie antes o que quiser guardar.

Celulares da Huawei podem mostrar um aviso de segurança em apps que não vêm da loja deles.

**Baixe só daqui ou pela página do app.** Como o código é aberto, qualquer pessoa pode alterar o app e distribuir com o mesmo nome. O certificado de assinatura oficial é novo, usado a partir desta versão, e tem o SHA-256 `90f32959e34119da1cd4be569f02073f520563dbbc40453dac91bb55fbb9d465`. Para conferir o arquivo, compare o SHA-256 com o do `.sha256` desta versão.

Requisitos: Android 10 ou mais novo, processador de 64 bits ARM (arm64-v8a).

Problemas e sugestões: [issues](https://github.com/maisumfernando/fg-cine/issues/new/choose), informando o modelo do celular, a versão do Android, a versão do app e os passos.
