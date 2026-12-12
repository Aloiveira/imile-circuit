# iMile → Circuit

App Android que captura a tela do app de entregas iMile, lê os endereços no próprio celular (ML Kit, sem internet) e gera uma planilha Excel pronta para importar no Circuit (Spoke).

## Como gerar o APK
Ao enviar este projeto para um repositório no GitHub, a ação **Gerar APK** compila sozinha.
O arquivo `imile-circuit.apk` aparece em **Releases** do repositório.

## Como usar
1. Instale o APK (permita "instalar apps desconhecidos").
2. Abra o app → **Iniciar captura** → permita "Sobrepor a outros apps" e depois gravar a **tela inteira**.
3. No iMile, abra a lista de entregas. No botão flutuante:
   - **Capturar**: lê a tela atual.
   - **Auto**: lê a cada 1,5 s enquanto você rola a lista devagar.
   - **Concluir**: volta para o app.
4. **Gerar Excel**: salva em Downloads e abre o compartilhamento.
5. No Circuit (Android): abra a rota → menu ⋮ → **Importar planilha** → escolha o arquivo.
