package br.redlogger

import java.text.Normalizer
import java.util.Locale

internal fun diagnosticText(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

internal enum class RenaultParameterGroup(val label: String, terms: String) {
    Oxygen("Sondas e lambda", "oxygen|oxygene|sonda|sonde|lambda|wide.?band|large bande|uego|\\bo2\\b|equivalence ratio"),
    Fuel("Injeção e combustível", "inject|injec|fuel|carburant|combustivel|ethanol|etanol|canister|richesse|riqueza|fuel trim"),
    Ignition("Ignição e combustão", "ignition|allumage|ignicao|misfire|cliquetis|detonacao|knock|combustion|combustao"),
    Air("Admissão e arrefecimento", "throttle|papillon|borboleta|manifold|collecteur|coletor|admission|admissao|coolant|liquide de refroidissement|ventoinha|fan speed"),
    Electrical("Alimentação e bateria", "battery|batterie|bateria|alternat|supply voltage|tension alimentation"),
    Chassis("Rodas, direção e freios", "wheel|roue|roda|brake|frein|freio|steering|direction|direcao|pneu|tyre|tire pressure"),
    Transmission("Câmbio e tração", "gearbox|transmission|embrayage|clutch|embreagem|rapport engage|selected gear|marcha"),
    Cabin("Carroceria e climatização", "door|porte|porta|hvac|climati|air condition|wiper|essuie|limpador|habitacle"),
    Other("Outros", "");

    private val pattern = Regex(terms)
    fun matches(text: String) = this != Other && pattern.containsMatchIn(text)
}

internal fun Watch.parameterGroup(): RenaultParameterGroup {
    val text = diagnosticText("$field ${ecu.reader.fieldComment(field).orEmpty()}")
    return RenaultParameterGroup.entries.firstOrNull { it.matches(text) } ?: RenaultParameterGroup.Other
}

internal fun Watch.oxygenMeasurement(): String? {
    val text = diagnosticText("$field ${ecu.reader.fieldComment(field).orEmpty()}")
    val unit = ecu.reader.fieldUnit(field).lowercase(Locale.ROOT).replace('μ', 'µ')
    val heater = Regex("heater|heating|chauff|aquec").containsMatchIn(text)
    val sensor = RenaultParameterGroup.Oxygen.matches(text)
    return when {
        sensor && heater -> "Aquecimento da sonda"
        sensor && unit in setOf("a", "ma", "µa", "ua") ->
            if (Regex("pump|pompe|bomba|uego|wide.?band|large bande").containsMatchIn(text)) "Corrente de bombeamento"
            else "Corrente da sonda"
        Regex("\\blambda\\b|equivalence ratio|rapport d.equivalence").containsMatchIn(text) &&
            unit in setOf("", "-", "1", "λ", "lambda", "ratio", "%") ->
            if (Regex("command|target|consigne|requested|solicitad|souhait").containsMatchIn(text)) "Lambda solicitado"
            else "Lambda"
        sensor && unit in setOf("v", "mv") -> "Tensão da sonda"
        else -> null
    }
}
