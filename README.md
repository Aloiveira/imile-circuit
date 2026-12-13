# PackRota

App Android que captura a tela do app de entregas, lê os endereços no próprio celular (ML Kit, sem internet) e gera uma planilha Excel pronta para importar no Circuit (Spoke).

## Como gerar o APK
Ao enviar este projeto para um repositório no GitHub, a ação **Gerar APK** compila sozinha.
O arquivo `packrota.apk` aparece em **Releases** do repositório.

## Como usar
1. Instale o APK (permita "instalar apps desconhecidos").
2. Abra o app → **Iniciar captura** → permita "Sobrepor a outros apps" e depois gravar a **tela inteira**.
3. No app de entregas, abra a lista de entregas. No botão flutuante:
   - **Capturar**: lê a tela atual.
   - **Auto**: lê a cada 1,5 s enquanto você rola a lista devagar.
   - **Concluir**: volta para o app.
4. **Gerar Excel**: salva em Downloads e abre o compartilhamento.
5. No Circuit (Android): abra a rota → menu ⋮ → **Importar planilha** → escolha o arquivo.

## Segurança
- O app **não tem acesso à internet** (permissão bloqueada): nomes e endereços nunca saem do celular.
- A lista de clientes é salva **criptografada** (AES-256, chave no Keystore do Android).
- A leitura por acessibilidade só processa o app de entregas escolhido.
- Nenhuma chave, senha ou dado de cliente fica neste repositório (`.gitignore` bloqueia planilhas, diagnósticos e chaves).
- O APK só é gerado a partir do branch `main`.
