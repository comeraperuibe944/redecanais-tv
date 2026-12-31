# RedeCanais TV

Aplicativo Android para assistir ao RedeCanais em Android TV, Google TV, Amazon Fire TV Stick e celular. Ele adapta a interface do site para o controle remoto, bloqueia anuncios e usa um player nativo para reproduzir os videos com suporte a ajuste de tela e troca de audio.

## Downloads (Acesso rapido)

| Plataforma | Arquivo | Link direto |
| --- | --- | --- |
| **Celular / Tablet (Android)** | `redecanais-mobile.apk` | [Baixar APK Mobile](https://github.com/comeraperuibe944/redecanais-tv/releases/latest/download/redecanais-mobile.apk) |
| **Android TV / Google TV / Fire TV Stick** | `redecanais.apk` | [Baixar APK TV](https://github.com/comeraperuibe944/redecanais-tv/releases/latest/download/redecanais.apk) |
| **Samsung TV (Tizen)** | `redecanais-tizen.wgt` | [Baixar WGT Tizen](https://github.com/comeraperuibe944/redecanais-tv/releases/latest/download/redecanais-tizen.wgt) |

Todos os arquivos ficam disponiveis na [pagina de Releases](https://github.com/comeraperuibe944/redecanais-tv/releases/latest).

## Instalacao

### Celular e Tablet (Android)

1. Toque em [Baixar APK Mobile](https://github.com/comeraperuibe944/redecanais-tv/releases/latest/download/redecanais-mobile.apk) para fazer o download.
2. Abra o arquivo `redecanais-mobile.apk` baixado.
3. Se o Android pedir, permita instalar apps desconhecidos para o seu navegador/gerenciador de arquivos e confirme a instalacao.

> O APK mobile ja vem com o pacote OTA mais recente embutido (`core v25` / `web v25`, incluindo legendas corrigidas e pular abertura) e funciona nativamente por toque.

### Fire TV Stick

1. Abra as configuracoes do Fire TV e va em Meu Fire TV, Opcoes para desenvolvedores. Se o menu nao aparecer, entre em Meu Fire TV, Informacoes, e clique sete vezes no nome do dispositivo para liberar as opcoes.
2. Em Instalar aplicativos desconhecidos, ative a permissao para o aplicativo Downloader.
3. Abra o Downloader na Fire TV, cole o link `https://github.com/comeraperuibe944/redecanais-tv/releases/latest/download/redecanais.apk` e confirme a instalacao.

### Android TV e Google TV

Instale o aplicativo Downloader pela Play Store, cole o link `https://github.com/comeraperuibe944/redecanais-tv/releases/latest/download/redecanais.apk` e confirme a instalacao quando o sistema pedir permissao.

Se preferir instalar pelo computador via ADB:

```bash
adb install -r redecanais.apk
```

## Atualizacoes automaticas

Voce so precisa instalar o APK uma vez. Quando o aplicativo abre, ele verifica em segundo plano se existe uma versao nova neste repositorio. Caso exista, ele baixa os arquivos de navegacao, bloqueio, configuracao de dominio e codigo do aplicativo, confere a assinatura digital RSA e aplica tudo sozinho na abertura seguinte ou quando nenhum video estiver tocando.

Se alguma atualizacao apresentar falha ao abrir, o aplicativo volta automaticamente para a versao anterior que estava funcionando.

## Controles basicos

* Setas do controle: navegam pelos menus, cards e opcoes.
* OK: abre o item selecionado. Segurar o botao OK alterna entre a navegacao por botoes e o modo mouse.
* Voltar: fecha menus ou retorna para a pagina anterior.
* Na TV ao vivo: use CH+ e CH-, ou os botoes de avancar e retroceder no Fire TV Stick, para trocar de canal.
* No player de video: esquerda e direita avancam ou voltam 10 segundos, cima alterna a proporcao e o corte da tela, e baixo abre a barra de opcoes e faixas de audio.

## Compilacao e publicacao

Para gerar o APK localmente (requer JDK 17 e Android SDK 34 em `~/.local/android-toolchain`):

```bash
./build.sh
```

Para compilar e publicar apenas uma atualizacao automatica sem gerar um novo APK:

```bash
./publish_ota.sh "descricao da mudanca"
```

Para gerar um novo APK e publicar nos Releases do GitHub:

```bash
./publish_release.sh
```
