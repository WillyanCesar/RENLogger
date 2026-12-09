# RED Logger 0.4.0

Aplicativo Android para investiga��o OBD2 e organiza��o de bases DDT. A interface segue a identidade do RED Logger com Material 3, tema escuro padr�o e op��es de tema claro e Android. A navega��o usa barra inferior em telas compactas e rail quando h� pelo menos 720 dp dispon�veis.

## Experimentar

1. Instale o APK debug em um dispositivo com Android 10 ou superior.
2. Em **In�cio**, escolha **Iniciar simula��o** ou selecione um scanner Bluetooth Classic j� pareado no Android.
3. Em **Diagn�stico**, consulte as sondas, o STFT, o LTFT e os DTCs. **Ler freeze frame** consulta o quadro OBD2 00 e mostra o DTC associado, quando dispon�vel.
4. Em **Logs**, inicie uma grava��o, marque uma fase e encerre. Abra **Analisar sess�o** para ver a contagem, os marcadores e as sondas no trecho final. Em **Ver estat�sticas da sess�o**, confira a contagem de amostras v�lidas e indispon�veis e o m�nimo, a m�dia e o m�ximo da sess�o inteira. Marque **Usar como refer�ncia** e abra outra sess�o para comparar as m�dias. Exporte o registro como CSV ou ZIP.
5. Em **Mais**, importe os JSON e layouts DDT originais. As defini��es ficam dispon�veis ap�s reabrir o app. Arquivos com conte�do id�ntico s�o deduplicados. Abra **Examinar leituras DDT**, selecione uma leitura e cole os bytes hexadecimais da resposta j� remontada, com o SID positivo e o identificador. O explorador trabalha offline com leituras fixas 21 e 22 e informa quando um campo n�o pode ser interpretado.

O CSV cont�m UTC, tempo monot�nico, origem, PID, valor, unidade, qualidade, fase, marcador e resposta textual ELM. Cada linha corresponde a uma consulta. Campos vazios representam leituras indispon�veis. O ZIP cont�m o CSV sem transforma��o. A atualiza��o tamb�m preserva o �ltimo CSV da vers�o 0.1.0.

## Telas DDT importadas

Importe juntos o arquivo de defini��o .json e seu .json.layout com o mesmo nome-base. Em **Mais**, abra **Abrir telas DDT** no layout. Use a busca para localizar categorias ou telas e abra uma tela para ver os par�metros e bot�es declarados. Selecione uma requisi��o compat�vel, cole a resposta capturada e aplique para atualizar os valores vinculados.

O app adapta a disposi��o ao Material 3 e usa as posi��es originais para ordenar os itens. Os bot�es de leitura compat�veis abrem o fluxo de capturas. Com um scanner Bluetooth ativo, sem grava��o e com TX/RX CAN de 11 bits declarados, **Consultar scanner** executa uma leitura fixa 21 ou 22, valida o identificador da resposta e restaura o endere�amento OBD2. A compatibilidade entre a ECU instalada e o JSON deve ser confirmada para o ensaio f�sico. Entradas de configura��o e a��es incompat�veis s�o exibidas como indispon�veis.

## O que est� dispon�vel

| �rea | Estado |
|---|---|
| Conex�o | Bluetooth Classic SPP, CAN 11 bits / 500 kbit/s e adaptador virtual separado |
| Diagn�stico | Coleta sequencial de PIDs anunciados, gr�fico das sondas, DTCs confirmados e quadro congelado OBD2 00 |
| Grava��o | Hist�rico local, marcadores, gr�fico do trecho final, estat�sticas da sess�o inteira, compara��o de m�dias e exporta��o CSV/ZIP |
| Segundo plano | Servi�o Android de primeiro plano para grava��es com scanner Bluetooth. A confirma��o com tela bloqueada depende de teste f�sico |
| DDT | Invent�rio persistente, endere�amento declarado, nomes das telas importadas, pesquisa de leituras e decodifica��o offline de respostas capturadas |
| Interface | In�cio, ECUs, Diagn�stico, Logs e Mais. Layout adaptativo e marca gr�fica pr�pria |

## Valida��o restante

- **Sandero 2019 e Vgate iCar Pro 2S** - confirmar transporte da unidade f�sica, inicializa��o, leitura do quadro congelado, identifica��o da origem das sondas, taxa efetiva por sinal e grava��o com a tela bloqueada.
- **ECUs Renault** - a tela ECUs apresenta m�dulos candidatos. Varredura, identifica��o da EMS312X, aquisi��o multim�dulos, aquisi��o propriet�ria cont�nua, confirma��o autom�tica de compatibilidade e suporte a opera��es autenticadas de oficina ainda est�o pendentes.
- **Outros itens do escopo** - BLE, motor CLIP, procedimentos de manuten��o, reprodu��o temporal completa, gerenciamento de perfis e adapta��o integral dos prot�tipos de design ainda est�o pendentes.
- A navega��o foi implementada em Compose com estado salvo. A ado��o de Jetpack Navigation continua pendente.

## Compila��o

Use o JDK do Android Studio, o SDK Android 35 e o Gradle Wrapper.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Em macOS ou Linux use `./gradlew`. O APK fica em `app/build/outputs/apk/debug/app-debug.apk`.

O projeto reaproveita os decodificadores gen�ricos de PIDs e DTCs do OBDPro local. As refer�ncias para os m�dulos propriet�rios s�o [DDT4All](https://github.com/cedricp/ddt4all) e [PyRen](https://github.com/emtee40/pyren-OBD2).


Refer�ncia para ordem de bytes, posi��o dos campos e escala DDT: [DDT4All EcuData](https://github.com/cedricp/ddt4all/blob/master/src/ddt4all/core/ecu/ecu_data.py).
