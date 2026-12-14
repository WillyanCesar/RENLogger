package br.redlogger

import kotlinx.serialization.json.JsonObject

internal fun ClipModule.usesFailFlag() = standard.equals("FAILFLAG", true)

internal data class ClipFailRule(
    val label: ClipFaultLabel,
    val condition: ClipFormula?,
    val period: ClipFormula?,
    val unsupported: String? = null
)

internal enum class ClipFailStatus(val label: String) {
    Present("Presente"), Stored("Memorizada"), Absent("Sem indicação de falha"), Unknown("Indeterminada")
}

internal data class ClipFailResult(val label: ClipFaultLabel, val status: ClipFailStatus, val detail: String = "")

internal fun clipFailRules(parameters: List<ClipParameter>, entries: Map<String, String>): List<ClipFailRule> =
    parameters.filter { it.code.startsWith("DF") }.map { parameter ->
        val label = ClipFaultLabel(parameter.code, parameter.name)
        try {
            val root = clipFragment(entries, parameter.reference)
            val computation = requireNotNull(root.elements("Computation").singleOrNull()) {
                "Fórmula de presença ausente ou ambígua"
            }
            val period = root.elements("Interpretation").filter { it.attr("name") == "InfoPeriod" }
            require(period.size <= 1) { "Fórmula de estado ambígua" }
            ClipFailRule(label, compileClipFormula(entries, computation),
                period.singleOrNull()?.let { compileClipFormula(entries, it) })
        } catch (failure: Exception) {
            ClipFailRule(label, null, null, failure.message ?: "Definição FailFlag incompatível")
        }
    }

internal fun clipFailCommands(rules: List<ClipFailRule>): List<String> = rules.flatMap { rule ->
    rule.condition?.commands.orEmpty() + rule.period?.commands.orEmpty()
}.distinct()

internal fun evaluateClipFailFlags(rules: List<ClipFailRule>, frames: Map<String, String>): List<ClipFailResult> =
    rules.map { rule ->
        fun result(status: ClipFailStatus, detail: String = "") = ClipFailResult(rule.label, status, detail)
        val condition = rule.condition
        if (condition == null) result(ClipFailStatus.Unknown, rule.unsupported.orEmpty())
        else try {
            val active = condition.evaluate(frames).toBigDecimal()
            when {
                active.signum() == 0 -> result(ClipFailStatus.Absent)
                rule.period == null -> result(ClipFailStatus.Unknown, "Indicação detectada sem fórmula de estado")
                else -> {
                    val raw = rule.period.evaluate(frames)
                    when (raw) {
                        "0" -> result(ClipFailStatus.Absent)
                        "1" -> result(ClipFailStatus.Present)
                        "2" -> result(ClipFailStatus.Stored)
                        else -> result(ClipFailStatus.Unknown, "Estado CLIP sem interpretação ($raw)")
                    }
                }
            }
        } catch (failure: Exception) {
            result(ClipFailStatus.Unknown, failure.message ?: "Falha ao avaliar indicador")
        }
    }

internal suspend fun readClipFailFlags(route: ClipLiveRoute, rules: List<ClipFailRule>,
    read: suspend (DdtCanTarget, DdtRead) -> String): Map<String, String> {
    require(route.selected.usesFailFlag()) { "O módulo não usa FailFlag" }
    val commands = clipFailCommands(rules)
    require(commands.size in 1..64) { "A leitura FailFlag exige de 1 a 64 requisições distintas" }
    val requests = commands.associateWith { command ->
        val prefix = requireNotNull(clipReadPrefix(command)) { "Comando FailFlag não suportado ($command)" }
        DdtRead("Indicador de falha CLIP", command, prefix, prefix.size, JsonObject(emptyMap()))
    }
    val identification = confirmClipEcu(route, read)
    val frames = linkedMapOf<String, String>()
    for ((command, request) in requests) {
        val reply = identification[command] ?: try { read(route.target, request) }
        catch (_: DdtNoResponse) { continue }
        catch (_: DdtResponseMismatch) { continue }
        frames[command] = reply
    }
    return frames
}
