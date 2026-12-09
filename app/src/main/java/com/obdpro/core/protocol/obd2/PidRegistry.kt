package com.obdpro.core.protocol.obd2

/** Definição de um PID do modo 01/02 (SAE J1979). */
class PidDefinition(
    val pid: Int,
    val name: String,
    val unit: String,
    val bytes: Int,
    val min: Double,
    val max: Double,
    val decimals: Int = 0,
    val formula: (IntArray) -> Double,
) {
    val key: String get() = "%02X".format(pid)
    fun decode(data: ByteArray): Double = formula(IntArray(data.size) { data[it].toInt() and 0xFF })
    fun format(value: Double): String = "%.${decimals}f".format(value)
}

object PidRegistry {
    private fun a(v: IntArray) = v[0].toDouble()
    private fun ab(v: IntArray) = (v[0] * 256 + v[1]).toDouble()
    private fun pct(v: IntArray) = v[0] * 100.0 / 255
    private fun trim(v: IntArray) = v[0] / 1.28 - 100

    val all: List<PidDefinition> = listOf(
        PidDefinition(0x04, "Carga calculada do motor", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x05, "Temperatura do líquido de arrefecimento", "°C", 1, -40.0, 215.0) { a(it) - 40 },
        PidDefinition(0x06, "Correção combustível curto prazo B1", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x07, "Correção combustível longo prazo B1", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x08, "Correção combustível curto prazo B2", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x09, "Correção combustível longo prazo B2", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x0A, "Pressão de combustível", "kPa", 1, 0.0, 765.0) { a(it) * 3 },
        PidDefinition(0x0B, "Pressão absoluta do coletor (MAP)", "kPa", 1, 0.0, 255.0) { a(it) },
        PidDefinition(0x0C, "Rotação do motor", "rpm", 2, 0.0, 8000.0) { ab(it) / 4 },
        PidDefinition(0x0D, "Velocidade do veículo", "km/h", 1, 0.0, 255.0) { a(it) },
        PidDefinition(0x0E, "Avanço de ignição", "°", 1, -64.0, 63.5, 1) { a(it) / 2 - 64 },
        PidDefinition(0x0F, "Temperatura do ar de admissão", "°C", 1, -40.0, 215.0) { a(it) - 40 },
        PidDefinition(0x10, "Fluxo de massa de ar (MAF)", "g/s", 2, 0.0, 655.35, 2) { ab(it) / 100 },
        PidDefinition(0x11, "Posição da borboleta", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x14, "Sonda O2 B1S1 (tensão)", "V", 2, 0.0, 1.275, 3) { it[0] / 200.0 },
        PidDefinition(0x15, "Sonda O2 B1S2 (tensão)", "V", 2, 0.0, 1.275, 3) { it[0] / 200.0 },
        PidDefinition(0x1F, "Tempo desde a partida", "s", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x21, "Distância com MIL acesa", "km", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x22, "Pressão do rail (relativa)", "kPa", 2, 0.0, 5177.0, 1) { ab(it) * 0.079 },
        PidDefinition(0x23, "Pressão do rail (injeção direta)", "kPa", 2, 0.0, 655350.0) { ab(it) * 10 },
        PidDefinition(0x2C, "EGR comandada", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x2D, "Erro de EGR", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x2E, "Purga evaporativa comandada", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x2F, "Nível de combustível", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x30, "Aquecimentos desde limpeza de DTC", "", 1, 0.0, 255.0) { a(it) },
        PidDefinition(0x31, "Distância desde limpeza de DTC", "km", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x33, "Pressão barométrica", "kPa", 1, 0.0, 255.0) { a(it) },
        PidDefinition(0x3C, "Temperatura do catalisador B1S1", "°C", 2, -40.0, 1000.0, 1) { ab(it) / 10 - 40 },
        PidDefinition(0x42, "Tensão do módulo de controle", "V", 2, 0.0, 20.0, 2) { ab(it) / 1000 },
        PidDefinition(0x43, "Carga absoluta", "%", 2, 0.0, 400.0, 1) { ab(it) * 100 / 255 },
        PidDefinition(0x44, "Lambda comandado", "λ", 2, 0.0, 2.0, 3) { ab(it) / 32768 },
        PidDefinition(0x45, "Posição relativa da borboleta", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x46, "Temperatura ambiente", "°C", 1, -40.0, 215.0) { a(it) - 40 },
        PidDefinition(0x47, "Posição absoluta da borboleta B", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x49, "Posição do pedal do acelerador D", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x4A, "Posição do pedal do acelerador E", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x4C, "Atuador da borboleta comandado", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x4D, "Tempo com MIL acesa", "min", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x4E, "Tempo desde limpeza de DTC", "min", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x52, "Percentual de etanol", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x5A, "Posição relativa do pedal", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x5C, "Temperatura do óleo do motor", "°C", 1, -40.0, 210.0) { a(it) - 40 },
        PidDefinition(0x5E, "Consumo de combustível", "L/h", 2, 0.0, 100.0, 2) { ab(it) / 20 },
        PidDefinition(0x61, "Torque solicitado pelo motorista", "%", 1, -125.0, 130.0) { a(it) - 125 },
        PidDefinition(0x62, "Torque real do motor", "%", 1, -125.0, 130.0) { a(it) - 125 },
        PidDefinition(0x63, "Torque de referência", "Nm", 2, 0.0, 65535.0) { ab(it) },
    )

    private val byPid = all.associateBy { it.pid }
    operator fun get(pid: Int): PidDefinition? = byPid[pid]

    /** Tipos de combustível (PID 0x51). */
    fun fuelType(code: Int): String = when (code) {
        1 -> "Gasolina"; 2 -> "Metanol"; 3 -> "Etanol"; 4 -> "Diesel"; 5 -> "GLP"; 6 -> "GNV"
        8 -> "Elétrico"; 9 -> "Bicombustível (gasolina)"; 11 -> "Bicombustível (etanol)"
        17 -> "Híbrido gasolina"; 18 -> "Híbrido etanol"; 19 -> "Híbrido diesel"; 20 -> "Híbrido elétrico"
        else -> "Código $code"
    }
}
