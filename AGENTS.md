# Instrucoes do Projeto (RedeCanais TV)

Este arquivo serve de guia para qualquer agente de IA (Antigravity, Gemini, Claude, Codex ou sessoes remotas) que for trabalhar no repositorio `comeraperuibe944/redecanais-tv`.

## Visao Geral

Aplicativo Android para assistir ao RedeCanais em Android TV, Google TV, Amazon Fire TV Stick e celular.
O projeto nao usa Gradle: tudo e compilado diretamente com `aapt2`, `javac`, `d8`, `zipalign` e `apksigner` via `build.sh`.

## Arquitetura OTA (Atualizacao Automatica sem Novo APK)

O aplicativo e dividido em duas partes para que usuarios leigos (como TVs e Fire TV Stick) instalem o APK uma unica vez e recebam todas as atualizacoes automaticamente:

1. **Casco permanente (`src_shell/bi/redecanais/app/`)**
   - Compilado no `classes.dex` principal do APK.
   - Contem `MainActivity`, `ShellHost`, `AppDelegate`, `OtaManager`, `OtaVerifier`, `OtaPublicKey`, `OtaConfig` e `ApkFileProvider`.
   - Nao altere `ShellHost` ou `AppDelegate` de forma incompativel sem necessidade, pois isso exigiria gerar e instalar um novo APK (`minShellVersion`).
   - Verifica `ota/manifest.json` em segundo plano (`raw.githubusercontent.com` com fallback para `cdn.jsdelivr.net`), valida SHA-256 e assinatura RSA-2048 (`SHA256withRSA`), carrega `ota/core.jar` em modo somente leitura via `DexClassLoader` e possui rollback automatico caso alguma atualizacao falhe ao abrir.

2. **Nucleo dinamico (`src_core/bi/redecanais/app/core/`)**
   - Contem `CoreController` (implementa `AppDelegate`), `NativeVideoOverlay` e `CursorOverlayView`.
   - Compilado exclusivamente para `ota/core.jar` (ZIP contendo apenas `classes.dex`, sem classes de `src_shell/`).
   - Quase toda mudanca de logica, player, controles remotos ou layout deve ser feita aqui.

3. **Configuracao e scripts web (`ota/`)**
   - `ota/config.json`: `startUrl`, `googleFallbackUrl`, `blockedUrlPatterns`, `tvChannelUrlPatterns`.
   - `ota/style.css`: estilos da TV.
   - `ota/nav.js`: navegacao D-Pad, limpeza de DOM, deteccao de player e canais ao vivo.
   - `ota/manifest.json`: manifesto assinado com versoes (`webVersion`, `dexVersion`, `minShellVersion`), hashes SHA-256 e assinaturas RSA (`dexSig`, `manifestSig`).

## Regras Criticas de Compatibilidade

- **Android 14+ (API 34+) Safer Dynamic Code Loading**: qualquer `.jar` carregado por `DexClassLoader` precisa estar em diretorio privado (`code_cache/ota_dex/`) e marcado como somente leitura (`setReadOnly()`) antes do carregamento. Sempre use nomes versionados (`core_v<N>.jar`).
- **Fire OS 5/6 (API 21-25) DexClassLoader**: sempre empacote `classes.dex` dentro de um ZIP/JAR (`core.jar`), nunca `.dex` cru.
- **WebView antigo do Fire TV Stick**:
  - Nunca misture seletores `:has(...)` na mesma regra CSS que seletores comuns em `ota/style.css` (separe em blocos proprios e mantenha fallback em JS em `ota/nav.js`).
  - Nao use `inset: 0`; use `top: 0; right: 0; bottom: 0; left: 0;`.
- **Controle remoto do Fire TV Stick**: controles do Fire Stick geralmente nao possuem botoes `CH+`/`CH-`. Na TV ao vivo, `KEYCODE_MEDIA_FAST_FORWARD` / `KEYCODE_MEDIA_NEXT` e `KEYCODE_MEDIA_REWIND` / `KEYCODE_MEDIA_PREVIOUS` trocam de canal; em filmes e series (VOD), mantem o avanco/retrocesso de 10s.
- **README.md**: manter texto simples, humano e direto em portugues, sem travessoes e sem emojis.

## Como Compilar e Publicar

- Compilar APK completo + pacote OTA:
  ```bash
  ./build.sh
  ```
- Publicar apenas atualizacao OTA (atualiza todas as TVs automaticamente sem novo APK):
  ```bash
  ./publish_ota.sh "descricao curta da mudanca"
  ```
- Publicar novo APK no GitHub Releases (apenas quando alterar `src_shell/` ou `AndroidManifest.xml`):
  ```bash
  ./publish_release.sh
  ```

## Chaves, Seguranca e CI Automatico (Nuvem)

- Nunca versione `ota_signing_private.pem`, `redecanais.keystore`, `*.apk` ou tokens do GitHub.
- O workflow `.github/workflows/ota.yml` ja esta ativo e configurado com o secret `OTA_SIGNING_PRIVATE_PEM` no GitHub Actions.
- **Em sessoes remotas (sem acesso ao PC local)**: basta editar arquivos em `src_core/` ou `ota/{config.json,style.css,nav.js}` e fazer `git push` na branch `main`. O GitHub Actions compila `ota/core.jar`, assina `ota/manifest.json` e envia o pacote OTA automaticamente para a `main` em menos de 1 minuto.
- Se precisar disparar manualmente o build OTA, use `workflow_dispatch` na aba Actions do GitHub.
