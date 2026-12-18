# RENLogger 0.8.0 • Drive centralizado

O APK funciona sem configuração e mantém todas as gravações locais. A central exige um convite. O proprietário administra o destino e os usuários não precisam compartilhar uma conta Google.

## Ativação pelo proprietário

1. No Google Drive, use uma pasta exclusiva com acesso geral **Restrito**. Confira também pessoas e grupos com acesso direto e herdado. Copie somente o ID após /folders/ do endereço.
2. Em [Apps Script](https://script.google.com/home), crie um projeto privado e cole [DriveReceiver.gs](DriveReceiver.gs) no editor. Salve. Em Serviços, adicione **Drive API v3**. Se usar um projeto Cloud personalizado, habilite a API Drive nele também.
3. Em Configurações do projeto → Propriedades do script, adicione **FOLDER** com o ID da pasta. O repositório não contém o ID ou credenciais.
4. Em Implantar → Nova implantação → App da Web, escolha executar como proprietário e acesso para qualquer pessoa. Essa opção diz respeito à URL do receptor. Mantenha a pasta restrita. O script precisa de acesso ao Drive e requisições externas. Revise as permissões antes de autorizar. Se a política da conta proibir esse modo, não ative o receptor.
5. Depois de implantar, execute **preparar** pelo editor. Abra o arquivo mais recente **Convite privado RENLogger** na raiz do Meu Drive. Ele contém a URL /exec e o código em uma única linha. Compartilhe apenas com os usuários autorizados por canal privado. Nunca coloque o convite no GitHub, em relatórios ou em capturas de tela.
6. No aplicativo, abra **Mais → Google Drive · Central → Conectar à central**. Cole a linha inteira, escolha os dados e confirme. O app testa a conexão antes de aceitar. Para validar, envie primeiro uma gravação de simulação sem dados reais e confira o ZIP no Drive. Interrompa a rede durante outro envio, reconecte e confira se há somente uma cópia do mesmo pacote.
7. Para revogar os convites, remova TOKEN nas propriedades. Executar preparar de novo gera outro código para todos. Desconecte e reconecte os aparelhos. Para desativar o serviço, arquive a implantação. Para atualizar o código, atualize a versão da implantação existente.

## Uso e privacidade

Em **Logs** selecione uma sessão para envio individual, ou envie as sessões ainda não enviadas da lista filtrada. O automático vale para as próximas gravações de todos os veículos. A sincronização inicial exige confirmação e usa somente Wi-Fi por padrão. O sistema Android agenda a fila persistente. Economia de bateria pode adiar o envio. Desconectar apaga a fila local e os comprovantes, preservando os CSV e arquivos já enviados. Um bloco em trânsito pode terminar.

A central organiza veículo e parte do ID, ano, mês e Gravações. Cada ZIP traz dados.csv, veiculo.json, sessao.json, estatisticas.json, parametros.json e resumo.html. O pacote inclui nomes, marcadores, origem e valores dos sensores. Diagnósticos opcionais refletem o estado disponível ao encerrar a gravação. Não há nova varredura. Histórico e backups opcionais incluem o conteúdo disponível do veículo inteiro no momento da montagem, possivelmente com VIN. Respostas brutas opcionais abrangem as leituras do CSV. Gravações anteriores podem não conter metadados. O app mantém a cópia original.

O convite é um segredo compartilhado de envio que permite consumir a cota do proprietário. Use com um grupo de confiança. A URL aceita POST e verifica o código e o compartilhamento geral antes de gravar. Não oferece listagem nem download. Links copiados continuam sujeitos às permissões do Drive. O limite por ZIP é 512 MiB. O serviço envia blocos de até 1 MiB, compara SHA-256 com os metadados do Drive e respeita as cotas da conta Apps Script. Um pacote regenerado com dados diferentes cria outra versão. Não execute arquivos recebidos de origem desconhecida.

## Testes

Execute `node scripts/DriveReceiver.test.cjs` para os testes simulados do receptor e `./gradlew testDebugUnitTest` para o aplicativo. Os testes não ativam o serviço nem enviam dados ao Drive.

[Web apps do Google](https://developers.google.com/apps-script/guides/web) · [Uploads retomáveis](https://developers.google.com/workspace/drive/api/guides/manage-uploads)
