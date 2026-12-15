package br.redlogger

import kotlinx.serialization.json.*

internal data class DdtDisplay(val name: String, val request: String)
internal data class DdtAction(val label: String, val steps: List<WorkshopStep>) {
    val requests: List<String> get() = steps.map(WorkshopStep::name)
}
internal data class DdtScreen(
    val name: String,
    val labels: List<String>,
    val displays: List<DdtDisplay>,
    val inputs: List<DdtDisplay>,
    val actions: List<DdtAction>,
    val startup: List<String>
)
internal data class DdtCategory(val name: String, val screens: List<String>)
internal data class DdtLayout(val categories: List<DdtCategory>, val screens: Map<String, DdtScreen>)
internal data class DdtWorkspace(val layout: DdtLayout, val reader: DdtReader?, val module: RenaultModule? = null) {
    private val reads = reader?.reads.orEmpty().groupBy { it.name }

    fun read(name: String): DdtRead? = reads[name]?.singleOrNull()
    fun eligible(action: DdtAction): Boolean =
        action.requests.isNotEmpty() && action.requests.all { read(it) != null }
}

internal fun parseDdtLayout(root: JsonObject): DdtLayout {
    val rawScreens = root["screens"] as? JsonObject ?: error("Layout DDT sem telas")
    val screens = rawScreens.mapNotNull { (name, body) ->
        val screen = body as? JsonObject ?: return@mapNotNull null
        name to DdtScreen(
            name,
            screen.children("labels").inLayoutOrder("bbox").mapNotNull {
                it.text("text")?.trim()?.takeIf(String::isNotBlank)
            }.distinct(),
            screen.children("displays").inLayoutOrder("rect").mapNotNull(::display),
            screen.children("inputs").inLayoutOrder("rect").mapNotNull(::display),
            screen.children("buttons").inLayoutOrder("rect").mapNotNull { button ->
                val title = button.text("text")?.trim()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val steps = (button["send"] as? JsonArray).orEmpty().map { raw ->
                    val step = raw as? JsonObject
                    WorkshopStep(step?.text("RequestName").orEmpty(),
                        if (step == null) null else if ("Delay" in step) step.text("Delay")?.toLongOrNull() else 0L)
                }
                DdtAction(title, steps)
            },
            screen.childRequests("presend")
        )
    }.toMap()
    val categories = (root["categories"] as? JsonObject).orEmpty().mapNotNull { (name, entries) ->
        val links = (entries as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .filter(screens::containsKey).distinct()
        links.takeIf(List<String>::isNotEmpty)?.let { DdtCategory(name, it) }
    }
    val assigned = categories.flatMap { it.screens }.toSet()
    val remaining = screens.keys.filterNot(assigned::contains)
    return DdtLayout(categories + listOfNotNull(
        remaining.takeIf(List<String>::isNotEmpty)?.let { DdtCategory("Outras telas", it) }
    ), screens)
}

internal fun matchingDefinition(layoutName: String, entries: List<DdtEntry>): DdtEntry? {
    val file = layoutName.removeSuffix(".layout")
    return entries.singleOrNull {
        it.ecu != null && it.storageKey != null && it.name.equals(file, ignoreCase = true)
    }
}

private fun display(value: JsonObject): DdtDisplay? {
    val name = value.text("text")?.takeIf(String::isNotBlank) ?: return null
    return DdtDisplay(name, value.text("request").orEmpty())
}

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.children(name: String) = (this[name] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun JsonObject.childRequests(name: String): List<String> =
    children(name).mapNotNull { it.text("RequestName")?.takeIf(String::isNotBlank) }

private fun List<JsonObject>.inLayoutOrder(key: String): List<JsonObject> = sortedWith(
    compareBy({ (it[key] as? JsonObject)?.text("top")?.toIntOrNull() ?: Int.MAX_VALUE },
        { (it[key] as? JsonObject)?.text("left")?.toIntOrNull() ?: Int.MAX_VALUE })
)

