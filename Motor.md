# Diagnóstico do motor • RENLogger 0.9.0

Selecione Sandero 1.0 SCe e CAN 11 bits a 500 kbit/s antes de conectar. Em **Diagnóstico → Ao vivo → Motor**, escolha o perfil antes de iniciar a gravação em Logs. Completo é o padrão inicial. O app guarda a seleção neste aparelho. Os dispositivos físicos usam requisições de leitura individuais, endereço 7E0 e resposta 7E8. O perfil funciona sem identificação automática, por isso a compatibilidade com EMS312X deve ser conferida no veículo. A simulação OBD e outros veículos não habilitam o perfil.

A aba Combustão exibe as falhas de cada cilindro e o total independente da ECU. Uma leitura válida estabelece a referência. A partir da segunda, o app soma apenas aumentos. Uma queda inicia uma nova referência, preservando os aumentos anteriores. Uma queda pode ocultar falhas entre as leituras. Um traço indica ausência de dados suficientes. Eventos são observações da ECU, sem inferência de causa. Um problema de transporte que derrube a conexão encerra a gravação para evitar juntar sessões distintas.

## Escolha do perfil

- Completo inclui todos os DIDs abaixo e os PIDs OBD suportados pelo módulo.
- Sondas rápidas prioriza as tensões e a rotação. Não registra os contadores.
- Combustão inclui sondas, detonação, contadores, lambda e dados de carga.
- Mistura e combustível acompanha a regulação e o aprendizado.
- Partida a frio acompanha o aquecimento e as falhas.
- Personalizado permite escolher comandos. Marque os sinais nas abas para vê-los em Gráficos.

A frequência efetiva depende do adaptador e das respostas da ECU. O agendamento intercala leituras e adia temporariamente comandos sem resposta válida. Um comando de leitura que retorna cinco campos ocupa apenas uma consulta.

## Relatório e análise

Em **Logs → sessão → Exportar relatório completo**, salve o ZIP e abra resumo.html depois de extrair. O ZIP local inclui as respostas brutas e os diagnósticos disponíveis, que podem conter identificadores. No Drive, use as opções de privacidade antes de colocar a sessão na fila.

- **resumo.html** apresenta contadores iniciais e finais, aumentos e quedas, gráficos das sondas em mV, marcações por cilindro, tabela das primeiras 300 mudanças, estatísticas, taxas e comparações Renault/OBD.
- **sondas_e_falhas.csv** contém uma linha por leitura das sondas ou dos contadores. As colunas de idade em ms indicam a defasagem. O app usa somente leituras anteriores ou simultâneas. Omite tensões com mais de um segundo e os demais valores com mais de três períodos nominais ou três segundos, o que for maior.
- **eventos.json** contém todas as mudanças e seus intervalos em ms desde a primeira leitura registrada. O instante exato da falha pode estar em qualquer ponto do intervalo.
- **dados.csv** preserva as unidades originais, inclusive volts para os canais 14/15. O relatório e os CSV temáticos convertem as tensões para mV. O campo latency_ms é opcional em sessões anteriores e canais manuais.
- **combustao.csv**, **detonacao.csv**, **sondas.csv**, **motor.csv**, **mistura.csv**, **combustivel.csv** e **comparativo_pids.csv** permitem analisar cada grupo. **desempenho_elm.json** reúne estatísticas por canal.
- Sem os DIDs de contagem, os logs antigos não permitem reconstruir retrospectivamente as falhas.

## Comandos EMS312X RDC V1.0 e V1.1

| Comandos | Interpretação |
|---|---|
| 222449, 22244A | Tensões pré e pós |
| 22244B, 22244C | Comando PWM dos aquecedores em % |
| 222506, 222507 | Progresso e indicador da estratégia de aquecimento |
| 2228C5 | Lambda |
| 22284E, 222850, 222851, 222852 | Estado, correção, fator e offset de riqueza |
| 222872, 222873, 22287C | Correção, ALFACL e fases de aprendizado de álcool |
| 22288D, 22288E | Desvios mínimos e máximos .00 a .04 |
| 2228C6 | Solicitação de injeção em µs |
| 222001, 22240B, 222807 | Arrefecimento, MAP e avanço |
| 222841, 222842, 222843, 222874 | Falhas C1, C2, C3 e total da ECU |
| 222847, 222848, 222849, 22284D | Detonação C1, C2, C3 e ruído médio |
| 22287B | Percentual aprendido de etanol |

O painel usa 0152 quando não há valor válido de 22287B. A comparação inclui 010E para avanço, 0105 para arrefecimento e 010B para MAP. A média de MAP OBD é convertida de kPa para mbar na tabela comparativa. As médias usam amostras independentes, possivelmente em instantes diferentes.
