Câmera, gravação e interface refeitas.

## O que é o FG Cine

App de câmera para Android, gratuito e de código aberto (Apache 2.0): vídeo até 4K a 60 nas duas câmeras do Huawei Pura 80 Pro, modo Pro, 15 looks, teleprompter que segue a voz sem internet, conferência de cada gravação e galeria com projetos e arquivos privados. O app não declara a permissão de internet.

Página do app: https://maisumfernando.github.io/fg-cine/

## Novidades da 0.6.0

- **4K a 60 na câmera frontal.** A câmera não anuncia esse formato, e no Pura 80 Pro ele já vem pronto: 60,0 quadros por segundo medidos no aparelho, sem saltos. Em outros celulares, o app procura o jeito certo de pedir e só libera se a imagem conferir.
- **Modos novos:** Noite, Retrato, Luz longa, Câmera lenta (4× e 8×) e Time-lapse (5× a 300×).
- **Interface redesenhada**, em pé e deitado, com os modos e o disparador em lugar fixo.
- **Gravação mais segura:** pausar e continuar no mesmo arquivo, foto durante o vídeo e recuperação do que foi gravado se o celular desligar no meio.
- **Teleprompter** encostado na lente, no centro ou nos lados, que começa junto com a gravação.
- Alta resolução, sequência de fotos, foto no sorriso, tela como flash na selfie, medidor de som e filtro de vento.

A lista completa, com as correções, está no [histórico](https://github.com/maisumfernando/fg-cine/blob/main/CHANGELOG.md).

## Situação dos testes

- Testada com os testes automáticos, no emulador e, num pacote de teste anterior, no Huawei Pura 80 Pro (Android 12). Em outros celulares, funções podem não aparecer ou não funcionar.
- Com o celular quente, a câmera do Pura 80 Pro entrega menos quadros por conta própria. O app pede para segurar a taxa e mostra os quadros reais durante a gravação.
- O que a câmera da Huawei tem e o FG Cine não: panorâmica, vídeo com duas câmeras, abertura variável, embelezamento, documentos e adesivos.

## Instalar ou atualizar

1. Baixe o `FGCine-0.6.0.apk` abaixo, no celular.
2. Abra o arquivo e permita a instalação pelo navegador ou pelo gerenciador de arquivos, se o Android pedir.
3. **Para atualizar, instale por cima.** Desinstalar apaga os arquivos privados do app.

Celulares da Huawei podem mostrar um aviso de segurança em apps que não vêm da loja deles.

**Baixe só daqui ou pela página do app.** Como o código é aberto, qualquer pessoa pode alterar o app e distribuir com o mesmo nome. O certificado de assinatura oficial, o mesmo em todas as versões, tem o SHA-256 `c294f47e90940fae6a647eee544d3fe7f7d12dbe1735f40a720cf24d31a5d686`. Para conferir o arquivo, compare o SHA-256 com o do `.sha256` desta versão.

Requisitos: Android 10 ou mais novo, processador de 64 bits ARM (arm64-v8a).

Problemas e sugestões: [issues](https://github.com/maisumfernando/fg-cine/issues/new/choose), informando o modelo do celular, a versão do Android, a versão do app e os passos.
