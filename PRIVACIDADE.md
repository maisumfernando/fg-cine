# Política de privacidade do FG Cine

Última atualização: 21 de dezembro de 2026. Vale para a versão 0.6.0-beta e seguintes, até ser alterada aqui.

## Resumo

O FG Cine não coleta, não envia e não vende dados. Ele não declara a permissão de internet (`android.permission.INTERNET`), e
sem ela o Android não deixa o app abrir conexões de rede. Tudo o que o app cria fica no celular.

## O que o app guarda no celular

- **Fotos e vídeos** que você grava, na galeria do celular (pasta `DCIM/FGCine`) ou, se você escolher, numa pasta privada do app.
- **Fichas dos clipes** (formato, câmera, calor, bateria, microfone, sincronia), em `Documents/FGCine`, para você conferir as gravações.
- **Roteiros do teleprompter** e as versões anteriores deles.
- **Ajustes** do app e o **perfil do aparelho** medido pela sonda.
- **Relatórios** do autodiagnóstico, da sonda e da procura de formatos, quando você os gera.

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
| Ver os apps instalados | A sonda de capacidades procura o motor de câmera do fabricante. A lista não sai do celular. |
| Sensores em alta frequência | A sonda mede a frequência do giroscópio para o relatório. |
| Vibrar | Confirmar toques e comandos de voz. |

## Compartilhamento

O app só envia algo para fora quando **você** usa o botão Compartilhar (de uma foto, de um vídeo ou de um relatório). Nesse
caso, o Android abre a lista de apps e o arquivo vai para o app que você escolher, sob as regras dele. Os relatórios do
autodiagnóstico e da sonda descrevem o aparelho (modelo, câmeras, formatos); confira o conteúdo antes de publicar um relatório.

## Crianças

O app não é direcionado a crianças e não coleta dados de ninguém.

## Contato e mudanças

Dúvidas e relatos: pelas issues do repositório no GitHub. Mudanças nesta política aparecem neste arquivo, com a data no topo.
