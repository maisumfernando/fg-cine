# Histórico de versões

Todas as versões são de testes (anteriores à 1.0). Datas em 2026. "Testada no aparelho" significa o Huawei Pura 80 Pro, o único
em que o app foi usado. Numeração: `0.x.0` traz uma etapa com recursos novos; `0.x.y` é a rodada depois de um teste no aparelho,
na maioria correções.

## 0.5.5-beta — 14 de novembro

Sincronia de som e imagem e looks. Testada no emulador e com os testes automáticos; ainda não no aparelho.

- Cada clipe passa por uma conferência de sincronia ao ser salvo: a duração da imagem contra o tempo real, e o começo e o fim do
  som contra a imagem. Se algo não bate, o resumo do clipe avisa com os números; os dados também vão para a ficha do clipe.
- O arquivo começa com som: a gravação espera o microfone e só aceita quadros captados depois do primeiro bloco de som.
- Nos formatos em que a câmera entrega os quadros direto ao codificador, o app descobre em que relógio a imagem chegou e alinha o som.
- Um look escolhido sempre entra no arquivo. Antes, em 4K na frontal e em 4K ou 2.7K a 60 na traseira, ele aparecia só no visor.
- Os níveis de qualidade Alta e Máxima mostravam o mesmo número quando passavam do limite do codificador; agora ficam em 50, 80 e
  100 Mbps nesses formatos, com explicação na tela.

## 0.5.4-beta — 10 de novembro

- Câmera frontal em 4K a 30. A frontal do Pura 80 Pro não anuncia 4K, mas o autodiagnóstico gravou e conferiu a imagem nesse formato.

## 0.5.3-beta — 10 de novembro

- O seletor dos comandos de voz atrasava e às vezes não mudava; abrir e fechar o reconhecimento saiu da tarefa que desenha a tela.
- Toques seguidos (modo, lente, virar câmera, ajuste) não empilham mais reaberturas da câmera; aparece "Abrindo a câmera…".
- A opção de 60 quadros por segundo não some mais: quando a proporção ou o log a impedem, ela aparece com o motivo.
- Barra preta no meio dos controles do Pro foto corrigida; tela mais leve (as medições não redesenham a tela inteira).
- Microfone de fone Bluetooth passa o dispositivo certo ao Android.

## 0.5.2-beta — 10 de novembro

- Câmera frontal que não abria com 4K escolhido.

## 0.5.1-beta — 10 de novembro

Revisão de ponta a ponta depois do primeiro teste da 0.5.0 no aparelho.

- Looks com o celular deitado numa tira ao lado, sem cobrir a imagem. Zoom com pinça e dois toques na galeria.
- Flash e luz contínua; clarear e escurecer arrastando depois de tocar para focar; temporizador que cancela.
- Galeria com abertura direta da última captura, vídeo tocando no app e apagar sem sair da tela cheia.
- Correções: barra de cima que não cabia, prévia em 21:9, ajustes que rebaixavam a resolução, voltar que encerrava a gravação, e outras.

## 0.5.0-beta — 9 de novembro

- Proporções de foto e vídeo com recorte real no arquivo; supermacro e macro automático; Pro para foto; foto natural; gravação em log.
- Projetos (nome nos arquivos e álbum próprio), galeria com álbuns e filtros, arquivos privados fora da galeria do celular.
- Comandos de voz sem internet. Câmera em espera depois de 3 minutos parada.
- Conferência da imagem mais rígida e contagem dos quadros que entraram no arquivo; salvamento de emergência com calor extremo,
  bateria no fim ou falta de espaço.
- As versões experimentais 0.4.1 e 0.4.2 foram descartadas; a 0.5.0 parte da 0.4.0.

## 0.4.0-beta — 4 de novembro

Primeira beta com todas as funções.

- Modos Foto, Vídeo, Pro e Prompter; grade, realce de foco, zebra e histograma; 15 looks e importação de `.cube`; botões de volume.
- Teleprompter que segue a voz sem internet, com modos, navegação, aparência, biblioteca de roteiros e importação de TXT,
  Markdown, Word e PDF.
- Galeria própria e autodiagnóstico. Cada clipe é conferido contra amostras do que a câmera viu.

## 0.2.3-fase1 — 4 de novembro

- Manter a taxa com calor (12 min 33 s em 4K24 sem perder quadro, no aparelho). 4K a 60. Microfones USB e com fio.

## 0.2.1-fase1 — 4 de novembro

- Apagar a tela ao gravar, aviso antes de gravar quando a câmera já está abaixo da taxa, nível de calor no painel, linha do tempo do calor em cada clipe.

## 0.2.0-fase1 — 4 de novembro

- Primeira versão que filma: até 4K, HEVC ou H.264, áudio AAC, lentes, toque para focar, painel com taxa real e ajuda em todos os controles.

## 0.1.1-fase0 e 0.1.0-fase0 — 4 de novembro

- Sonda de capacidades: descobre câmeras, formatos, codificadores e microfones do aparelho, grava testes e gera relatório. Ainda não filmava.
