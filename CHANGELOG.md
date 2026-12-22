# Histórico de versões

As versões até a 0.5.5 foram de testes. Datas em 2026. "Testada no aparelho" significa o Huawei Pura 80 Pro, o único
em que o app foi usado. Numeração: `0.x.0` traz uma etapa com recursos novos; `0.x.y` é a rodada depois de um teste no aparelho,
na maioria correções.

## 0.7.2 — 22 de dezembro

O retrato e o zoom refeitos. Testada com os testes automáticos, no emulador e em fotos e vídeos de teste no computador; no
aparelho, ainda não.

**Retrato**
- Refeito do zero. Uma rede nova recorta a pessoa pelo contorno, com fios de cabelo, chapéu e óculos. Em 17 fotos comparadas com um
  recorte de referência, o erro na borda caiu de 13,2% para 7,0% nas fotos e 8,5% no visor.
- A pessoa não perde mais pedaços. O app acha o rosto e confere se a cabeça e o corpo entraram inteiros; com pouca luz, tira o
  chuvisco da imagem antes de recortar. Nas mesmas fotos, escurecidas e com chuvisco, menos de 2% da pessoa desfocou por engano.
- O contorno acompanha quem se mexe: entre um recorte e outro, o app mede o movimento da imagem e leva o contorno junto.
- O fundo desfoca pela distância. O que está perto da pessoa desfoca menos, o chão some aos poucos e o que está longe desfoca mais.
- O desfoque imita uma lente: as luzes do fundo viram discos, e a cor da pessoa não vaza para o fundo nem o contrário.
- Funciona com o celular deitado.
- Os modelos novos deixam o APK cerca de 30 MB maior. Tudo continua no celular, sem internet.

**Zoom e lentes**
- Tocar numa lente não pula mais: o zoom vai até ela numa curva só, que começa e termina devagar.
- Arrastar sobre os botões ou na régua move o zoom na velocidade do dedo. Soltar com impulso faz ele continuar e parar aos poucos.
- Quando o celular troca de lente sozinho, no meio do zoom, o app encaixa a imagem de uma na da outra, em tamanho, lugar e cor, e
  passa entre elas aos poucos.
- A ultra-angular é uma câmera separada e leva perto de meio segundo para abrir. Enquanto isso, a última imagem já começa a abrir,
  devagar, e a nova entra encaixada nela e termina o movimento. Gravando, essa troca continua impedida, porque cortaria o vídeo.
- O tamanho da ultra-angular é medido, e não o que o fabricante anuncia: a diferença dava um degrau de 9% no Pura 80 Pro.

**Descoberta do aparelho**
- Um teste novo diz se duas lentes entregam imagem ao mesmo tempo.

## 0.7.1 — 22 de dezembro

O teleprompter anda junto com a voz. Testada com os testes automáticos, no emulador e em leituras sintéticas em português; no
aparelho, ainda não.

**Teleprompter**
- O texto não espera mais o reconhecedor entregar cada palavra. Ele anda no ritmo de quem lê enquanto há voz, para quando a voz para
  e usa as palavras reconhecidas para acertar o lugar. Nas leituras de teste, o atraso típico caiu de meio segundo para perto de
  zero, e o texto ficou a no máximo uma palavra da voz em 81% do tempo; antes eram 37%.
- O ritmo é aprendido durante a leitura e guardado para a próxima.
- Numa pausa de verdade, o texto espera na palavra de onde a leitura vai continuar.
- Quem erra, para e volta ao começo da frase é entendido em duas ou três palavras, mesmo em frases compridas.
- O texto não entra sozinho na frase seguinte: espera ali se a pessoa improvisar.
- Um ventilador ou ar-condicionado ligado passava por voz, e o app achava que a pessoa nunca parava de falar.
- O reconhecedor é o mesmo, sem internet, mas entrega as palavras em passos menores.

**Ver na TV**
- Se for a TV que faz a gravação perder quadros, ela para, como antes. Quando a causa é o calor, que faz a própria câmera entregar
  menos, a imagem continua na TV.
- O Wi-Fi não entra em economia enquanto a imagem está na TV. Gravando, o app não varre a rede atrás dela, e longe do Wi-Fi nem tenta.

## 0.7.0 — 22 de dezembro

Ver na TV. Testada com os testes automáticos e no emulador; no aparelho, ainda não.

- A imagem limpa da câmera aparece numa TV com o FG Launcher 1.1, pelo Wi-Fi da casa: com o look, o retrato e o recorte, sem grade,
  zebra, foco pintado nem avisos. Fica no painel rápido, em "Ver na TV".
- Depois da primeira vez, a TV reconhece o celular sozinha quando o app abre e oferece a imagem.
- Pelo controle da TV: gravar e parar, fotografar, trocar o look, espelhar, ouvir o som num fone e passar para uma janela pequena.
- A imagem gira com o celular e chega em pé. Deitado, ela enche a TV.
- A gravação tem prioridade. A TV recebe uma cópia menor, feita à parte; se a gravação começar a perder quadros, a TV para sozinha.
- A primeira conexão pede para conferir um número nas duas telas, e tudo viaja cifrado. O app passa a declarar a permissão de internet,
  que o Android exige até para a rede da casa, e recusa endereços de fora dela. A [política de privacidade](PRIVACIDADE.md) explica.
- Com a TV mostrando a imagem, a câmera não entra em descanso.

## 0.6.0 — 22 de dezembro

Câmera, gravação e interface refeitas. Testada no emulador, com os testes automáticos e, num pacote de teste, no aparelho: o
autodiagnóstico gravou 4K a 60 na câmera frontal com 60,0 quadros por segundo, sem saltos e com a imagem conferida.

**Câmera e formatos**
- O app avisa a câmera, ao abrir, que o uso é vídeo e em que taxa, com as mesmas indicações que o sistema da Huawei usa. Era o que
  faltava para pedir formatos que ela não anuncia, como 4K a 60 na frontal. O app tenta cada jeito de pedir (14, alguns sem a
  estabilização), mede os quadros, grava um teste e só libera o que tiver a imagem conferida. Se a câmera entrega a taxa mas a
  imagem sai estragada, ele repete o pedido com os quadros passando pela GPU. No Pura 80 Pro, o 4K a 60 da frontal já vem pronto,
  com o pedido que funcionou no aparelho.
- Zoom numa régua só, da ultra-angular ao fim da tele, sem escolher câmera. 1080p a 60 na frontal, pela câmera lenta dela.
- Trocar de modo ou de ajuste não fecha mais a câmera: a imagem desfoca por um instante e volta no formato novo.
- O foco espera acertar antes de travar, e volta ao automático quando o celular aponta para outro lugar.
- Branco em Kelvin de verdade, e ISO ou obturador automáticos quando só o outro está na mão.

**Modos novos**
- Noite (vários quadros alinhados e somados), Retrato (desfoque ao vivo), Luz longa (trânsito, pintura com luz, água e estrelas),
  Câmera lenta (4× e 8×) e Time-lapse (5× a 300×).
- Foto em alta resolução, sequência de fotos ao segurar o disparador, foto no sorriso, tela como flash na selfie e carimbo.

**Gravação**
- Pausar e continuar no mesmo arquivo. Foto sem parar o vídeo.
- O vídeo é guardado aos poucos: se o celular desligar ou o app fechar no meio, o que já foi gravado é recuperado na próxima abertura.
- Nenhum quadro se perde quando o codificador se atrasa: a imagem espera por ele, e o fim do vídeo não é cortado.
- Medidor de som antes de gravar, volume da captação e filtro de vento.

**Interface**
- Redesenhada. Nada mais fica por cima da imagem além do que depende dela; os modos e o disparador têm lugar fixo; os avisos
  aparecem um por vez e empurram os outros em vez de cobri-los.
- Painel rápido, réguas do Pro com o valor parado no meio, ajustes em páginas, looks sem cobrir a imagem, com comparação e
  miniaturas que acompanham a cena.
- Teleprompter com o texto encostado na lente, no centro, à esquerda ou à direita, e que começa junto com a gravação. Seguindo a
  voz, a linha fica parada enquanto é lida e o texto sobe quando a leitura passa para a de baixo.
- Galeria com escolha de vários arquivos e álbuns no título. Editor de roteiros com as marcações acima do teclado; escrevendo, só o
  texto fica na tela.
- Se a câmera entrega menos quadros do que o pedido durante a gravação, a taxa de agora aparece ao lado do tempo.
- O autodiagnóstico não abre mais sozinho por cima do pedido de permissão.
- O formato no alto da tela e as folhas que sobem de baixo respeitam o canto redondo e o furo da câmera. Num aviso longo, o botão vai
  para baixo do texto.

**Correções**
- O toque no disparador não se perde mais enquanto a câmera abre ou uma foto está sendo salva.
- Trocar de microfone podia travar o som por 1,5 segundo. O look nas fotos era aplicado devagar no processador; agora é na GPU.
- Avisos comuns não aparecem mais como alerta vermelho. O foco em 16:9 caía num ponto diferente do tocado.
- Ligar um controle ou um teclado Bluetooth no meio de uma gravação não a interrompe mais.
- O som é alinhado pelo relógio que a câmera usa de verdade, medido na hora, e não pelo que ela declara.
- Uma foto que sai do álbum privado volta para o dia em que foi tirada, em vez de aparecer em "Hoje".
- No teleprompter, o reconhecimento de voz carrega também quando se troca para um modo de voz com o texto já na tela, o resumo da
  leitura não conta o tempo parado, e o roteiro de exemplo apagado não volta. O editor guarda o texto ao sair do app.
- Com a câmera em descanso, o celular volta a apagar a tela sozinho.

**Do teste no aparelho**
- Sair da câmera lenta (ou do 1080p a 60 da frontal) para outro modo travava a câmera por alguns segundos. O app agora espera os
  últimos quadros e fecha a câmera antes de trocar.
- 720p a 60 na frontal derrubava a câmera do sistema e saiu da lista. Se ela cair por qualquer motivo, o app espera voltar e reabre
  sozinho.
- 1080p a 60 na traseira saía a 30 quadros quando a imagem passava pela GPU. O app percebe isso no visor, antes de gravar, e passa
  a usar outro caminho.
- As fotos noturnas e de luz longa não usavam a exposição longa no Pura 80 Pro, porque a câmera não anuncia que a aceita. O app
  agora pede e confere no quadro seguinte.
- O autodiagnóstico faz o mesmo pedido que o app, começa pelas fotos, espera o celular esfriar, anota o calor de cada teste e não
  conta como falha o que não pôde testar porque a câmera do sistema caiu.
- A sonda dizia que o 4K a 60 da traseira não existia, mesmo tendo gravado nele.
- O app não pede mais para ver todos os apps instalados: pergunta só pelos componentes de câmera da Huawei.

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
