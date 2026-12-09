package br.redlogger

import java.text.Normalizer
import java.util.Locale

internal enum class DdtItemRole(val purpose: String) {
    Parameter("Mostra o valor ou estado informado pela ECU para este parâmetro."),
    Capture("Decodifica a resposta da ECU e atualiza os parâmetros ligados a esta leitura."),
    Action("Representa uma ação descrita na tela original da ECU."),
    Input("Permite conferir o valor de configuração em uma prévia offline.")
}

internal data class DdtExplanation(val translation: String?, val purpose: String)

internal fun explainDdtItem(name: String, role: DdtItemRole): DdtExplanation {
    val normalized = Normalizer.normalize(name.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replaceFirst(Regex("^(dataread|datawrite)[._ ]+"), "")
        .replace(Regex("[^a-z0-9]+"), " ").trim()
    return when (normalized) {
        "throttle valve offset first learnings successfully done" -> DdtExplanation(
            "Aprendizado inicial da posição da borboleta concluído",
            "Indica se a ECU concluiu a primeira calibração da posição de referência da borboleta de aceleração."
        )
        "lecture", "read", "lire" -> DdtExplanation("Leitura", "Consulta os dados disponíveis nesta tela da ECU.")
        "ecriture", "write", "ecrire" -> DdtExplanation("Gravação", "A definição prevê gravar os valores de configuração desta tela na ECU.")
        "reinitialisation", "reset", "reinicializacao" -> DdtExplanation("Reinicialização", "A definição prevê reinicializar os valores ou estados associados a este procedimento.")
        "apprentissage", "learning" -> DdtExplanation("Aprendizado", "Procedimento pelo qual a ECU reaprende valores de referência.")
        "adaptation", "adaptacao" -> DdtExplanation("Adaptação", "Procedimento de ajuste dos valores de referência usados pela ECU.")
        "battery voltage", "tension batterie", "tension de la batterie" ->
            DdtExplanation("Tensão da bateria", "Mostra a tensão de alimentação medida pela ECU.")
        "engine speed", "regime moteur" ->
            DdtExplanation("Rotação do motor", "Mostra a velocidade de rotação do motor, normalmente em RPM.")
        "vehicle speed", "vitesse vehicule" ->
            DdtExplanation("Velocidade do veículo", "Mostra a velocidade calculada ou recebida pela ECU.")
        "coolant temperature", "engine coolant temperature", "temperature eau moteur" ->
            DdtExplanation("Temperatura do líquido de arrefecimento", "Mostra a temperatura usada pela ECU para acompanhar o aquecimento do motor.")
        "vin", "vehicle identification number", "numero de vin" ->
            DdtExplanation("Número de identificação do veículo (VIN)", "Mostra o identificador do veículo armazenado no módulo.")
        else -> DdtExplanation(null, role.purpose)
    }
}
