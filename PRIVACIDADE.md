# Política de privacidade do FG Cine

Última atualização: 22 de dezembro de 2026. Vale para a versão 0.7.0 e seguintes, até ser alterada aqui.

## Resumo

O FG Cine não coleta dados, não tem servidor, não tem conta e não vende nada. Tudo o que o app cria fica no celular. A única coisa
que pode sair dele é a imagem da câmera, para uma TV da sua casa, quando você usa **Ver na TV**.

## Ver na TV

Até a 0.6.0, o app não declarava a permissão de internet (`android.permission.INTERNET`). A partir da 0.7.0 ele declara, porque o
Android exige essa permissão também para falar com um aparelho da mesma rede. O que muda na prática:

- **Quem nunca usa Ver na TV** não abre nenhuma conexão: o app não procura nada na rede.
- **Só aparelhos da rede local.** O código recusa qualquer endereço de fora dela (`atHome`, em `core/monitor`).
- **Só TVs autorizadas por você.** Na primeira vez, o celular e a TV mostram um número, e os dois precisam do seu sim. "Esquecer"
  desfaz a autorização.
- **Cifrada.** Imagem, som e comandos viajam com criptografia (AES-256-GCM), com chaves novas a cada conexão.
- **Só quando alguém está vendo.** A câmera só transmite enquanto a TV mostra a imagem, e um ícone de TV fica aceso na tela do
  celular. O som do microfone só vai se for pedido na TV.
- **Nada é guardado** na TV: ela mostra a imagem e a descarta.

Depois de autorizar uma TV, o app avisa a ela, pela rede local, sempre que é aberto. Dá para desligar isso em "Avisar a TV ao abrir
o app".

## O que o app guarda no celular

- **Fotos e vídeos** que você grava, na galeria do celular (pasta `DCIM/FGCine`) ou, se você escolher, numa pasta privada do app.
- **Fichas dos clipes** (formato, câmera, calor, bateria, microfone, sincronia), em `Documents/FGCine`, para você conferir as gravações.
- **Roteiros do teleprompter** e as versões anteriores deles.
- **Ajustes** do app e o **perfil do aparelho** medido pela sonda.
- **Relatórios** do autodiagnóstico, da sonda e da procura de formatos, quando você os gera.
- **TVs autorizadas:** o nome, o último endereço na rede e a chave combinada com cada uma.

Desinstalar o app apaga a pasta privada e os ajustes. Fotos e vídeos na galeria do celular continuam lá.

## Reconhecimento de pessoas

O modo Retrato procura a silhueta de uma pessoa na imagem para desfocar o fundo, e a foto no sorriso olha se alguém está sorrindo.
As duas coisas acontecem no celular, na memória, enquanto a câmera está aberta. O app não identifica quem é a pessoa, não guarda
dados de rostos e não envia nada.

## Permissões

| Permissão | Para quê |
|---|---|
| Câmera | Fotos e vídeos. |
| Microfone | Som dos vídeos, medidor de som antes de gravar (com a câmera aberta), teleprompter que segue a voz e comandos de voz. O reconhecimento de fala acontece no celular, com um modelo que vem dentro do app; o som não é gravado para isso nem enviado a lugar nenhum. |
| Ajustes de áudio | Abrir o microfone de um fone Bluetooth, quando você o escolhe. |
| Fotos e vídeos (e armazenamento até o Android 12) | Mostrar na galeria do app o que ele mesmo gravou, inclusive numa instalação anterior. |
| Sensores em alta frequência | A sonda mede a frequência do giroscópio para o relatório. |
| Vibrar | Confirmar toques e comandos de voz. |
| Internet, Wi-Fi e rede local | Mostrar a imagem da câmera numa TV da mesma rede, quando você usa Ver na TV, e manter o Wi-Fi acordado enquanto ela aparece lá. O app não se conecta a nada fora dela. A partir do Android 17, o sistema pede uma permissão separada para isso. |

## Compartilhamento

Fora Ver na TV, o app só envia algo quando **você** usa o botão Compartilhar (de uma foto, de um vídeo ou de um relatório). Nesse
caso, o Android abre a lista de apps e o arquivo vai para o app que você escolher, sob as regras dele. Os relatórios do
autodiagnóstico e da sonda descrevem o aparelho (modelo, câmeras, formatos); confira o conteúdo antes de publicar um relatório.

## Crianças

O app não é direcionado a crianças e não coleta dados de ninguém.

## Contato e mudanças

Dúvidas e relatos: pelas issues do repositório no GitHub. Mudanças nesta política aparecem neste arquivo, com a data no topo.
