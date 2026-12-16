# REN LOGGER

### Scanner, capturas e relatórios

- Em **Scanner**, escolha Bluetooth Classic ou informe o endereço e a porta de um adaptador Wi-Fi/TCP. A seleção de protocolo inclui detecção automática OBD-II, CAN de 11 e 29 bits a 500 ou 250 kbit/s, ISO 9141 e KWP2000. A varredura Renault DDT requer uma opção CAN explícita e uma definição compatível no catálogo. A seleção automática das sondas da injeção usa CAN de 11 bits a 500 kbit/s.
- Nas **Telas DDT**, use **Capturar leituras da tela** para consultar as requisições compatíveis, **Exportar capturas** para gravá-las em TXT e **Importar dump PyRen** para preencher os campos offline. O arquivo usa uma linha por comando no formato `comando:resposta`. O vínculo com a definição é escolhido na tela antes da importação.
- Em **Parâmetros e falhas**, consulte o histórico de falhas do módulo no perfil de veículo selecionado ou exporte o relatório em TXT. Em **Diagnóstico**, use **Ler VIN** para consultar o VIN em uma sessão OBD-II ativa.

Aplicativo Android para investigação OBD2 e organização de bases DDT. A interface segue a identidade do REN LOGGER com Material 3, tema escuro padrão e opções de tema claro e Android. A navegação usa barra inferior em telas compactas e barra lateral quando há pelo menos 720 dp disponíveis.

## Experimentar

1. Instale o APK debug em um dispositivo com Android 10 ou superior.
2. Em **Início → Scanner OBD-II**, selecione um scanner Bluetooth Classic pareado ou toque em **Iniciar simulação**. O cartão **Veículo selecionado** abre o cadastro e a seleção de perfis locais. O perfil altera o veículo mostrado no painel. Os registros continuam no histórico geral.
3. Em **Diagnóstico**, consulte as sondas, o STFT, o LTFT e os DTCs. **Ler freeze frame** consulta o quadro OBD2 00 e mostra o DTC associado, quando disponível.
4. Em **Logs**, inicie uma gravação, marque uma fase e encerre. Abra **Analisar sessão** para ver a contagem, os marcadores e as sondas no trecho final. Em **Ver estatísticas da sessão**, confira a contagem de amostras válidas e indisponíveis e o mínimo, a média e o máximo da sessão inteira. Marque **Usar como referência** e abra outra sessão para comparar as médias. Exporte o registro como CSV ou ZIP.
5. Em **Mais**, importe os JSON e layouts DDT originais. As definições ficam disponíveis após reabrir o app. Arquivos com conteúdo idêntico são deduplicados. Abra **Examinar leituras DDT**, selecione uma leitura e cole os bytes hexadecimais da resposta já remontada, com o SID positivo e o identificador. O explorador trabalha offline com leituras fixas 21 e 22 e informa quando um campo não pode ser interpretado.

O CSV contém UTC, tempo monotônico, origem, PID, valor, unidade, qualidade, fase, marcador e resposta textual ELM. Cada linha corresponde a um parâmetro amostrado. Campos vazios representam leituras indisponíveis. O ZIP contém o CSV sem transformação. A atualização também preserva o último CSV da versão 0.1.0.

## Telas DDT importadas

Importe juntos o arquivo de definição .json e seu .json.layout com o mesmo nome-base. Em **Mais**, abra **Abrir telas DDT** no layout. Use a busca para localizar categorias ou telas e abra uma tela para ver os parâmetros declarados. Em **Ferramentas técnicas**, selecione uma requisição compatível, cole a resposta capturada e aplique para atualizar os valores vinculados.

O app adapta a disposição ao Material 3 e usa as posições originais para ordenar os itens. Os botões de leitura compatíveis abrem o fluxo de capturas. Com um scanner Bluetooth ativo, sem gravação e com TX/RX CAN de 11 bits declarados, **Consultar scanner** executa uma leitura fixa 21 ou 22, valida o identificador da resposta e restaura o endereçamento OBD2. A compatibilidade entre a ECU instalada e o JSON deve ser confirmada para o ensaio físico. Campos numéricos com escala definida permitem digitar em decimal e visualizar o valor bruto em hexadecimal. O app verifica se o valor cabe no campo e se respeita a resolução da definição. A prévia funciona offline. As listas do DDT exibem os estados com rótulos e permitem prévia da seleção. Em **Decimal bruto**, campos sem legenda podem ser apresentados como número. As telas mantêm o nome técnico e mostram a tradução quando ela consta no glossário local. Para os demais itens, o app explica o tipo da operação e exibe a nota original da definição quando disponível.

## O que está disponível

| Área | Estado |
|---|---|
| Conexão | Bluetooth Classic SPP, CAN 11 bits / 500 kbit/s e adaptador virtual separado |
| Diagnóstico | Coleta sequencial de PIDs anunciados, gráfico das sondas, DTCs confirmados e quadro congelado OBD2 00 |
| Gravação | Histórico local, marcadores, gráfico do trecho final, estatísticas da sessão inteira, comparação de médias e exportação CSV/ZIP |
| Segundo plano | Serviço Android de primeiro plano para gravações com scanner Bluetooth. A confirmação com tela bloqueada depende de teste físico |
| DDT | Inventário persistente, endereçamento declarado, nomes das telas importadas, pesquisa de leituras e decodificação offline de respostas capturadas |
| Interface | Início, ECUs, Diagnóstico, Logs e Mais. Layout adaptativo e marca gráfica própria |

## Catálogo e varredura CAN

A aba **ECUs** usa as categorias funcionais do catálogo e mantém a sigla original de cada módulo. A importação aceita tanto o ECU.zip original quanto o pacote organizado em pastas. Para reproduzir a organização e gerar o relatório de integridade, execute `pwsh -File scripts/Organizar-Ecus.ps1` na raiz do projeto.

A aba **ECUs** agrupa as entradas por categoria. Toque no cabeçalho para ver as definições. Entradas sem arquivo de definição ou layout ficam como **Indisponível**. Há categorias de referência mesmo antes de importar o ECU.zip.

Com o ECU.zip importado, o scanner Bluetooth conectado e a gravação parada, toque em **Varrer todos os módulos** ou selecione um grupo e use **Varrer categoria selecionada**. O app consulta apenas os endereços físicos CAN de 11 bits compatíveis encontrados nas definições e mostra os resultados e o total de entradas que ficaram fora da varredura. A identificação usa leituras Renault R2 e UDS, sem executar operações de escrita. Definições com o mesmo endereço físico compartilham a consulta. Se houver mais de uma correspondência exata, o usuário escolhe a definição.

## Diagnóstico Renault por módulo

1. Conecte o Bluetooth SPP em **Início** e importe o ECU.zip em **ECUs**. Com a gravação parada, faça a varredura e abra **Ver resultados**. Use **Abrir módulo** ou, se houver várias correspondências exatas, **Escolher definição**. Confira o nome e o par CAN TX/RX.
2. Em **Abrir telas DDT**, escolha uma categoria e uma tela. Toque em **Ler valores da tela** para preencher os parâmetros compatíveis. Os campos de configuração compatíveis aparecem na própria tela, com interruptores **Ligado/Desligado** ou opção **Editar**. A gravação exige uma definição confirmada pela varredura e uma confirmação explícita. Use **Ferramentas técnicas** para consultar requisições, respostas hexadecimais e dumps.
3. Em **Parâmetros e falhas**, pesquise pelo campo, nome ou código da requisição e marque os parâmetros desejados. Repita em outros módulos. **Diagnóstico** mostra a seleção ao vivo. Remova um parâmetro para interromper sua coleta. Desconectar, trocar o catálogo ou iniciar uma nova varredura completa limpa a seleção.
4. Em **Logs**, inicie a gravação. A seleção fica fixa durante a gravação. Cada ciclo alterna um PID OBD-II com uma requisição DDT e percorre os grupos em sequência. Campos da mesma requisição e endereço compartilham a resposta. A taxa por sinal depende do adaptador e da quantidade de grupos.
5. Encerre a gravação e abra a sessão para ver as contagens. No CSV ou ZIP, as linhas DDT têm origem com TX/RX e módulo. A coluna pid traz arquivo, código da requisição, nome e campo separados por barras verticais. Cada campo gera uma linha com valor, unidade, qualidade, fase e resposta hexadecimal normalizada. As estatísticas numéricas existentes continuam específicas de OBD-II.
6. Com a gravação parada, use **Ler falhas do módulo** em **Parâmetros e falhas**. O app usa a máscara declarada em 19 02 ou a leitura legada 17 FF 00. Exibe código, nome quando disponível e status. Os indicadores UDS consideram a máscara suportada na resposta. Um erro de comunicação ou uma lista truncada não significa ausência de falhas.

A operação depende de CAN de 11 bits a 500 kbit/s, comunicação OBD-II inicial e identificação correspondente à base. Não há envio de comandos de apagamento ou escrita. Para validar em veículo, compare TX/RX, valores e falhas com uma ferramenta de referência e confira no CSV amostras intercaladas de pelo menos duas ECUs.

## Simulação de procedimentos de oficina

Abra **ECUs**, selecione uma definição com layout e entre em **Testes** ou **Resets**. Toque em uma ação para conferir a ordem das requisições, os intervalos declarados e os campos de entrada. Escolha a resposta simulada e toque em **Iniciar simulação**. A tela mostra o progresso e permite interromper a simulação. Requisições ausentes ou ambíguas impedem o início.

A simulação roda offline, com intervalos abreviados. A execução em veículo exige validação da ECU e dos pré-requisitos de cada procedimento, além da verificação do resultado após a operação.

## Validação restante

- **Sandero 2019 e Vgate iCar Pro 2S** — confirmar transporte da unidade física, inicialização, leitura do quadro congelado, identificação da origem das sondas, taxa efetiva por sinal e gravação com a tela bloqueada.
- **ECUs Renault** — a aba ECUs importa o catálogo do ECU.zip e permite pesquisar, selecionar e favoritar módulos manualmente. As seções Testes e Resets permitem consulta offline. A tela de resets agrupa os procedimentos por categoria e permite buscar pelo nome da ação. Validação física da varredura CAN, da aquisição contínua multimódulo e dos DTCs por ECU ainda é necessária. Operações autenticadas de oficina permanecem fora do fluxo de leitura.
- **Outros itens do escopo** — BLE, motor CLIP, procedimentos de manutenção, reprodução temporal completa, gerenciamento de perfis e adaptação integral dos protótipos de design ainda estão pendentes.
- A navegação foi implementada em Compose com estado salvo. A adoção de Jetpack Navigation continua pendente.

## Atualizações

Ao abrir o app, o REN LOGGER verifica a versão estável mais recente no GitHub Releases. Se houver uma versão nova, toque em **Ver novidades** para comparar as versões, ler o changelog e baixar o APK dentro do app. O REN LOGGER verifica o pacote, a versão e a assinatura do APK antes de abrir o instalador. Na primeira vez, o Android pode pedir autorização para o REN LOGGER instalar apps. Após autorizá-lo, volte e toque em **Instalar atualização**. Você também pode verificar em **Mais → Atualizações**.

### Publicação de uma versão

Configure os segredos `REN_KEYSTORE_BASE64`, `REN_KEYSTORE_PASSWORD`, `REN_KEY_ALIAS` e `REN_KEY_PASSWORD` em **Settings → Secrets and variables → Actions**. Use a mesma chave de assinatura nas versões distribuídas para que o Android possa atualizar a instalação existente. Aumente o `versionCode` e ajuste o `versionName` em `app/build.gradle.kts`. Publique uma tag correspondente, como `v0.5.0`, para que o GitHub Actions execute os testes, gere e assine o APK e publique a versão com notas. Ajuste o changelog na página da release se desejar.

## Compilação

Use o JDK do Android Studio, o SDK Android 35 e o Gradle Wrapper.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Em macOS ou Linux use `./gradlew`. O APK fica em `app/build/outputs/apk/debug/app-debug.apk`.

O projeto reaproveita os decodificadores genéricos de PIDs e DTCs do OBDPro local. As referências para os módulos proprietários são [DDT4All](https://github.com/cedricp/ddt4all) e [PyRen](https://github.com/emtee40/pyren-OBD2).


Referência para ordem de bytes, posição dos campos e escala DDT: [DDT4All EcuData](https://github.com/cedricp/ddt4all/blob/master/src/ddt4all/core/ecu/ecu_data.py).
