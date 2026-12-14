package br.redlogger

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

internal data class ClipVehicle(val name: String, val tcom: String, val type: String,
    val topology: String, val modules: List<ClipModule>)

internal data class ClipModule(val reference: String, val name: String, val family: String,
    val bus: String, val protocol: String, val model: String, val optimizer: String, val standard: String,
    val address: String, val tx: String, val rx: String, val pins: String,
    val baudRates: Set<String> = emptySet(), val identification: List<ClipIdFrame> = emptyList())

internal data class ClipParameter(val code: String, val name: String, val unit: String, val minimum: String,
    val maximum: String, val reference: String = "", val states: Map<String, String> = emptyMap())

internal data class ClipIndex(val vehicles: List<ClipVehicle>, val skippedFiles: Int, val missingModules: Int)

internal class ClipCatalog(private val file: File) {
    suspend fun index(): ClipIndex {
        val coroutine = currentCoroutineContext()
        return ZipFile(file).use { zip ->
            val entries = zip.clipEntries()
            val indexPath = entries.keys.singleOrNull { it.endsWith("/ecurenault/uces.xml") || it == "ecurenault/uces.xml" }
                ?: error("O ZIP precisa conter um único EcuRenault/Uces.xml")
            val prefix = indexPath.removeSuffix("ecurenault/uces.xml")
            val uces = zip.readXml(entries.unique(indexPath), 32 * 1024 * 1024)
            val definitions = uces.elements("EcuData").groupBy { it.attr("name") }
                .mapNotNull { (ref, nodes) -> nodes.singleOrNull()?.let { ref to it } }.toMap()
            require(definitions.keys.any { it.isNotBlank() }) { "Uces.xml sem módulos identificáveis" }
            val vehiclePath = Regex(Regex.escape(prefix) + "vehicles/tcom_[^/]+\\.xml")
            val vehicleEntries = entries.filterKeys(vehiclePath::matches)
            require(vehicleEntries.size in 1..2000) { "O ZIP precisa conter de 1 a 2000 arquivos Vehicles/TCOM_*.xml" }
            var skipped = 0
            var budget = 96L * 1024 * 1024
            val vehicles = vehicleEntries.mapNotNull { (path, _) ->
                coroutine.ensureActive()
                val entry = entries.unique(path)
                val size = entry.size
                if (size > 1024 * 1024 || size <= 0) {
                    skipped++
                    return@mapNotNull null
                }
                budget -= size
                require(budget >= 0) { "Catálogo de veículos acima do limite de processamento" }
                try {
                    parseVehicle(zip.readXml(entry, 1024 * 1024), definitions)
                } catch (_: SAXException) {
                    skipped++
                    null
                } catch (_: IllegalArgumentException) {
                    skipped++
                    null
                }
            }.sortedWith(compareBy<ClipVehicle> { it.name.lowercase(Locale.ROOT) }.thenBy { it.tcom }.thenBy { it.topology })
            require(vehicles.isNotEmpty()) { "Nenhum veículo CLIP válido no ZIP" }
            ClipIndex(vehicles, skipped, vehicles.sumOf { vehicle ->
                vehicle.modules.count { it.reference !in definitions }
            })
        }
    }

    fun parameters(model: String): List<ClipParameter> = ZipFile(file).use { zip ->
        val definition = model.lowercase(Locale.ROOT).removeSuffix(".xml")
        require(definition.matches(Regex("[a-z0-9_-]{1,80}"))) { "Identificador de definição CLIP inválido" }
        val entries = zip.clipEntries()
        val root = entries.keys.singleOrNull { it.endsWith("/ecurenault/uces.xml") || it == "ecurenault/uces.xml" }
            ?: error("Uces.xml ausente ou ambíguo")
        val path = root.removeSuffix("uces.xml") + "sessions/$definition.xml"
        val xml = zip.readXml(entries.unique(path), 16 * 1024 * 1024)
        val types = listOf("Parameter", "State", "Identification", "Default", "Command")
        val codes = Regex("(PR|ET|ID|DF|AC|RZ|CF|SC)[A-Z0-9_-]+", RegexOption.IGNORE_CASE)
        types.flatMap(xml::elements).mapNotNull { element ->
            val code = element.attr("codeMR").uppercase(Locale.ROOT)
            if (!codes.matches(code)) return@mapNotNull null
            val label = element.first("Label")?.attr("defaultText").orEmpty().ifBlank { element.attr("name") }
            val limits = element.first("Limits")
            val states = if (code.startsWith("ET")) element.elements("Interpretation")
                .flatMap { it.elements("Correspondance") }.mapNotNull {
                    val value = it.attr("value")
                    val text = it.attr("defaultText")
                    if (value.isNotEmpty() && text.isNotEmpty()) value to text else null
                }.groupBy({ it.first }, { it.second }).mapNotNull { (value, labels) ->
                    labels.distinct().singleOrNull()?.let { value to it }
                }.toMap() else emptyMap()
            ClipParameter(code, label, element.first("Unit")?.attr("defaultText").orEmpty(),
                limits?.attr("min").orEmpty(), limits?.attr("max").orEmpty(), element.attr("name"), states)
        }.distinct().sortedBy { it.code }
    }

    fun formula(module: ClipModule, parameter: ClipParameter): ClipFormula = ZipFile(file).use { zip ->
        val kind = requireNotNull(ClipFormulaKind.forCode(parameter.code)) { "Tipo de código CLIP incompatível" }
        require(parameter.reference.isNotBlank()) { "Referência CLIP ausente" }
        clipFormula(readOptimizer(zip, module), parameter.reference, kind, parameter.states)
    }

    fun faultLabels(module: ClipModule): Map<String, ClipFaultLabel> {
        val parameters = parameters(module.model).filter { it.code.startsWith("DF") && it.reference.isNotBlank() }
        if (parameters.isEmpty()) return emptyMap()
        return ZipFile(file).use { zip ->
            clipFaultLabels(parameters, readOptimizer(zip, module, parameters.map { it.reference }.toSet()))
        }
    }

    fun failFlagRules(module: ClipModule): List<ClipFailRule> {
        require(module.usesFailFlag()) { "O módulo não usa FailFlag" }
        val definitions = parameters(module.model).filter { it.code.startsWith("DF") }
        if (definitions.isEmpty()) return emptyList()
        return ZipFile(file).use { zip ->
            clipFailRules(definitions, readOptimizer(zip, module, definitions.map { it.reference }.toSet()))
        }
    }

    private fun readOptimizer(zip: ZipFile, module: ClipModule, keys: Set<String> = emptySet()): Map<String, String> {
        val name = module.optimizer.lowercase(Locale.ROOT).removeSuffix(".xml")
        require(name.matches(Regex("sg[a-z0-9_-]{1,78}"))) { "Otimizador SG XML ausente ou inválido" }
        val entries = zip.clipEntries()
        val root = entries.keys.singleOrNull { it.endsWith("/ecurenault/uces.xml") || it == "ecurenault/uces.xml" }
            ?: error("Uces.xml ausente ou ambíguo")
        val path = root.removeSuffix("uces.xml") + "sessions/$name.xml"
        val data = zip.getInputStream(entries.unique(path)).use { readClipBytes(it, 16 * 1024 * 1024) }
        return parseClipOptimizer(data, keys)
    }
}

private fun parseVehicle(root: Element, definitions: Map<String, Element>): ClipVehicle {
    val tcom = root.attr("TCOM")
    val type = root.attr("vehTypeCode")
    val name = root.attr("defaultText").ifBlank { type }
    require(name.isNotBlank() && tcom.isNotBlank()) { "Modelo sem identificação CLIP" }
    val connector = requireNotNull(root.first("Connector")) { "Modelo sem conector CLIP" }
    val modules = listOf("CANNetwork" to "CAN", "ISONetwork" to "ISO").flatMap { (tag, transport) ->
        connector.elements(tag).flatMap { network ->
            val can = network.elements("CanId").groupBy { it.attr("targetAddress").uppercase(Locale.ROOT) }
            val baudRates = if (transport == "CAN") {
                val brp = network.elements("CANNetworkParams").map { it.attr("brp") }.filter(String::isNotBlank)
                if (brp.isEmpty()) setOf("500000")
                else brp.mapNotNull { when (it) { "0" -> "500000"; "1" -> "250000"; else -> null } }.toSet()
            } else emptySet()
            val pins = if (transport == "CAN") listOf(network.attr("canH"), network.attr("canL"))
                else listOf(network.attr("pinK"), network.attr("pinL"))
            network.elements("EcuList").flatMap { list ->
                list.elements("EcuKind").flatMap { kind ->
                    kind.elements("EcuRef").mapNotNull { ref ->
                        val id = ref.attr("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
                        val ecu = definitions[id]
                        val info = ecu?.first("ECUInformations")
                        val address = info?.first("Address")?.attr("targetAddress").orEmpty().uppercase(Locale.ROOT)
                        val identifiers = can[address]?.singleOrNull()?.takeIf { address.isNotBlank() }
                        val model = ecu?.first("ModelId")?.textContent.orEmpty().trim()
                        ClipModule(id, ref.attr("doc").ifBlank { model.ifBlank { id } }, kind.attr("idFamily"),
                            transport, info?.first("Protocol")?.attr("value").orEmpty(), model,
                            ecu?.first("OptimizerId")?.textContent.orEmpty().trim(), ecu?.attr("stdType").orEmpty(),
                            address, identifiers?.attr("idTx").orEmpty().normalizeCan(),
                            identifiers?.attr("idRx").orEmpty().normalizeCan(),
                            pins.filter(String::isNotBlank).joinToString("/"), baudRates,
                            info?.let(::parseClipIdentification).orEmpty())
                    }
                }
            }
        }
    }.distinct()
    return ClipVehicle(name, tcom, type, root.attr("indexTopo"), modules)
}

private fun String.normalizeCan() = uppercase(Locale.ROOT).let { if (it.length == 4 && it.startsWith("0")) it.drop(1) else it }
internal fun Element.attr(name: String) = getAttribute(name).trim()
internal fun Element.elements(tag: String): List<Element> = getElementsByTagName(tag).let { nodes ->
    List(nodes.length) { nodes.item(it) as Element }
}
internal fun Element.first(tag: String): Element? = getElementsByTagName(tag).item(0) as? Element
private fun ZipFile.clipEntries(): Map<String, List<ZipEntry>> = entries().asSequence().take(70_001).toList().let {
    require(it.size <= 70_000) { "O ZIP excede o limite de entradas" }
    it.filterNot(ZipEntry::isDirectory).groupBy { entry -> entry.name.lowercase(Locale.ROOT) }
}
private fun Map<String, List<ZipEntry>>.unique(path: String): ZipEntry =
    get(path)?.singleOrNull() ?: error("Arquivo CLIP ausente ou duplicado ($path)")

private fun ZipFile.readXml(entry: ZipEntry, limit: Int): Element =
    getInputStream(entry).use { parseClipXml(it, limit) }

private fun readClipBytes(input: InputStream, limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size() + count <= limit) { "Arquivo CLIP acima do limite permitido" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

internal fun parseClipXml(input: InputStream, limit: Int): Element {
    val data = readClipBytes(input, limit)
    val head = String(data, 0, data.size.coerceAtMost(512), Charsets.ISO_8859_1)
    val declaration = head.removePrefix("ï»¿").takeIf { it.startsWith("<?xml") }?.substringBefore("?>").orEmpty()
    val encoding = Regex("""encoding\s*=\s*['"]([\w-]+)['"]""", RegexOption.IGNORE_CASE)
        .find(declaration)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
    val bom = data.take(2).map { it.toInt() and 0xFF }
    val charset = when {
        bom == listOf(0xFF, 0xFE) || bom == listOf(0xFE, 0xFF) -> Charsets.UTF_16
        encoding in setOf(null, "utf-8", "utf8", "us-ascii") -> Charsets.UTF_8
        encoding == "iso-8859-1" -> Charsets.ISO_8859_1
        encoding == "windows-1252" -> charset("windows-1252")
        else -> error("Codificação XML CLIP incompatível ($encoding)")
    }
    val xml = data.toString(charset).removePrefix("\uFEFF")
    require(!Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE).containsMatchIn(xml)) {
        "Declaração DTD ou entidade bloqueada no XML CLIP"
    }
    val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
    parser.setEntityResolver { _, _ -> throw SAXException("Entidade externa bloqueada") }
    parser.setErrorHandler(object : DefaultHandler() {
        override fun error(e: SAXParseException) { throw e }
        override fun fatalError(e: SAXParseException) { throw e }
    })
    return parser.parse(InputSource(StringReader(xml))).documentElement
}
