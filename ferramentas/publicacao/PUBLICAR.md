# Assinar e publicar pelo GitHub

Nada vai a público sem o comando do Fernando. A chave e a senha ficam com ele: ele mesmo as põe no GitHub, e ninguém as pede nem as
recebe. O processo é o do FG Launcher. O `publicar.ps1`, que assina no computador, ficou como reserva.

1. **Preparar, uma vez só (Fernando).** Em **Settings**, **Environments**, criar o ambiente `assinatura`: **Required reviewers** com o
   usuário dele, **Prevent self-review** desmarcado, e em **Deployment branches and tags** só `lancar/*`. Nele, guardar dois segredos:
   `FG_CHAVE`, o arquivo da chave como texto, e `FG_SENHA`, a senha. Se o `keystore.properties` tiver um `keyPassword` diferente do
   `storePassword`, guardar também o `keyPassword` em `FG_SENHA_DA_CHAVE`. O repositório tem de estar público: no plano gratuito, o
   revisor e os segredos de ambiente não existem num repositório privado.
2. **Só se a chave for nova.** Criada a chave, `python3 ferramentas/publicacao/chave_nova.py IMPRESSÃO_DIGITAL` troca a impressão digital
   em todos os textos e avisa que é preciso desinstalar a 0.5.5. A impressão digital não é segredo.
3. **Compilar.** Enviar o código fechado a `lancar/X.Y.Z`, **só depois do passo 1**: um ambiente que não existe seria criado sem proteção.
   O GitHub compila, testa e para, à espera da aprovação, por até 30 dias.
4. **Assinar (Fernando).** Em **Actions**, **Lançar versão**, **Review deployments**: marcar `assinatura` e clicar em **Approve and
   deploy**. O APK oficial fica num rascunho na página de versões, que só ele vê, para instalar e experimentar. Se algo estiver
   errado, a página diz o motivo em vermelho.
5. **Publicar, só com o comando dele.** Enviar o código a `publicar/X.Y.Z`. O GitHub confere que o aplicativo é o mesmo que foi assinado,
   cria a versão com `notas-X.Y.Z.md` e baixa tudo de volta. Antes, reler nas notas a situação dos testes.
6. **Página e leia-me.** Levar o código ao `main`, baixar o APK publicado para uma pasta, rodar
   `python3 ferramentas/publicacao/site_e_leiame.py PASTA X.Y.Z`, ler o que mudou e enviar. Depois, abrir a página e baixar por ela.

O ensaio disto tudo, com chaves descartáveis, é o fluxo **Conferir a assinatura**: roda quando a mensagem do commit traz `[assinatura]`.
