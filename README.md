# PackRota

App Android que lê a lista do app de entregas no próprio celular (texto da tela, sem internet; foto só como reserva) e gera uma planilha Excel pronta para importar no Circuit (Spoke).

## Como gerar o APK
Ao enviar este projeto para um repositório no GitHub, a ação **Gerar APK** compila sozinha.
O arquivo `packrota.apk` aparece em **Releases** do repositório.

## Como instalar o PackRota
1. Baixe só por esta página: o arquivo `packrota.apk` em **Releases** deste repositório.
2. Abra o arquivo. Se o celular pedir, permita instalar por este app.
3. Se aparecer **"Verificar app"**, toque nele e espere.
4. Se aparecer **"App bloqueado para proteger seu dispositivo"**, pare aqui. Você não fez nada errado: o Google bloqueia apps de fora da Play Store que usam Acessibilidade. **Não desligue o Play Protect.** Mande uma foto da tela para quem te passou o app.
5. Instalou? Abra o PackRota e siga a tela.

O texto dos avisos pode mudar um pouco de um celular para outro.

Mensagem pronta para mandar junto com o link desta página:

> Este é o PackRota. Baixe só por este link e abra o arquivo. Se aparecer "Verificar app", toque e espere. Se aparecer "App bloqueado para proteger seu dispositivo", pare: você não fez nada errado. Não desligue o Play Protect e me mande uma foto da tela. Se instalou, abra o PackRota e siga a tela.

## Como usar
1. Instale o app (veja acima).
2. Abra o app e siga a tela para ligar a leitura (Acessibilidade). O app abre a tela certa; quem liga a chave é você. Se o Android mostrar "Configuração restrita", toque em **OK** e volte: o app mostra o que fazer. Não deu? Toque em **PEDIR AJUDA**.
3. Toque em **Abrir app de entregas**, passe pela aba Entrega e abra **Tarefas de Hoje**.
4. Toque na bolha: ela rola a lista sozinha e confere o total de pacotes. **↻** lê de novo.
5. Na guia **Paradas**, confira os avisos e as perguntas de "Mesma parada?".
6. **Gerar Excel para o Circuit** → escolha **Spoke** (ou importe o arquivo salvo em Downloads).
7. Com a rota aberta no Circuit, toque na bolha **Preencher pacotes**: o PackRota põe a quantidade no contador de cada parada e lê de novo para conferir. **Parar** interrompe na hora.
8. Na guia **Bipagem**, bipe os pacotes. Errou? **Desfazer**. O código não lê? Toque na parada e marque à mão.

Serve para celular e tablet: no tablet deitado, o menu e o painel do mapa ficam ao lado.

Versão nova: **Resumo → Ajustes → Ver se há versão nova** abre esta página no navegador. O PackRota não usa internet.

Já tem o PackRota? Por enquanto, o Android vai recusar a versão nova por cima da antiga ("App não instalado"). Troque assim, antes de ler a lista do dia:
1. No PackRota: **Resumo → Memória da região → Salvar cópia agora**. A cópia guarda correções, junções, CEPs e ganhos. A lista e a bipagem do dia não vão junto.
2. Só depois de ver **Cópia salva em Download/PackRota ✓** e o arquivo packrota-memoria nessa pasta, desinstale o PackRota e instale o novo.
3. Abra o novo e toque em **Agora não** no guia. No Painel, toque em **Restaurar memória** e escolha o arquivo em Download/PackRota.
4. No Painel, toque em **CONTINUAR** para ligar a leitura de novo.

Pacotes são as entregas; paradas são os endereços (mesma rua e mesmo número).

## Mapa, CEP e ordem
**Mapa e rota** desenha as paradas sem internet e sugere a ordem (linha reta, sem mão de rua). No Circuit, use ⋮ → **Pular otimização** para manter a ordem.
**Montar em grupos**: circule com o dedo as paradas de cada grupo; o app faz o 1º grupo inteiro, depois o 2º, e assim por diante. **Desfazer a última ordem** volta atrás.
Aparência clara, escura ou igual ao aparelho: **Resumo → Ajustes → Aparência**.

Desenho do mapa: © colaboradores do [OpenStreetMap](https://www.openstreetmap.org/copyright), licença ODbL. Gerado por `ferramentas/RecortarOsm.java` e `ferramentas/mapa_osm.py`.
Ruas, CEPs e posições: IBGE, Cadastro Nacional de Endereços para Fins Estatísticos (CNEFE), Censo 2022 — São Paulo, Taboão da Serra, Embu das Artes e Itapecerica da Serra. Gerado por `ferramentas/ler_cnefe.py` e `ferramentas/ruas_ibge.py`.

## Testes
`gradle :app:testDebugUnitTest` roda as regras de endereço, contagem, ganhos e bipagem.

## Segurança
- O app **não tem acesso à internet** (permissão bloqueada). Nomes e endereços só saem do celular quando você envia algo, como a planilha.
- A lista de clientes é salva **criptografada** (AES-256, chave no Keystore do Android).
- A leitura por acessibilidade só processa o app de entregas escolhido e, quando você toca em **Preencher pacotes**, a rota aberta no Circuit.
- Nenhuma chave, senha ou dado de cliente fica neste repositório (`.gitignore` bloqueia planilhas, diagnósticos e chaves).
- O APK só é gerado a partir do branch `main`.
