package com.obdpro.core.protocol.obd2

/** Defini��o de um PID do modo 01/02 (SAE J1979). */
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
        PidDefinition(0x05, "Temperatura do l�quido de arrefecimento", "�C", 1, -40.0, 215.0) { a(it) - 40 },
        PidDefinition(0x06, "Corre��o combust�vel curto prazo B1", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x07, "Corre��o combust�vel longo prazo B1", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x08, "Corre��o combust�vel curto prazo B2", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x09, "Corre��o combust�vel longo prazo B2", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x0A, "Press�o de combust�vel", "kPa", 1, 0.0, 765.0) { a(it) * 3 },
        PidDefinition(0x0B, "Press�o absoluta do coletor (MAP)", "kPa", 1, 0.0, 255.0) { a(it) },
        PidDefinition(0x0C, "Rota��o do motor", "rpm", 2, 0.0, 8000.0) { ab(it) / 4 },
        PidDefinition(0x0D, "Velocidade do ve�culo", "km/h", 1, 0.0, 255.0) { a(it) },
        PidDefinition(0x0E, "Avan�o de igni��o", "�", 1, -64.0, 63.5, 1) { a(it) / 2 - 64 },
        PidDefinition(0x0F, "Temperatura do ar de admiss�o", "�C", 1, -40.0, 215.0) { a(it) - 40 },
        PidDefinition(0x10, "Fluxo de massa de ar (MAF)", "g/s", 2, 0.0, 655.35, 2) { ab(it) / 100 },
        PidDefinition(0x11, "Posi��o da borboleta", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x14, "Sonda O2 B1S1 (tens�o)", "V", 2, 0.0, 1.275, 3) { it[0] / 200.0 },
        PidDefinition(0x15, "Sonda O2 B1S2 (tens�o)", "V", 2, 0.0, 1.275, 3) { it[0] / 200.0 },
        PidDefinition(0x1F, "Tempo desde a partida", "s", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x21, "Dist�ncia com MIL acesa", "km", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x22, "Press�o do rail (relativa)", "kPa", 2, 0.0, 5177.0, 1) { ab(it) * 0.079 },
        PidDefinition(0x23, "Press�o do rail (inje��o direta)", "kPa", 2, 0.0, 655350.0) { ab(it) * 10 },
        PidDefinition(0x2C, "EGR comandada", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x2D, "Erro de EGR", "%", 1, -100.0, 99.2, 1, ::trim),
        PidDefinition(0x2E, "Purga evaporativa comandada", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x2F, "N�vel de combust�vel", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x30, "Aquecimentos desde limpeza de DTC", "", 1, 0.0, 255.0) { a(it) },
        PidDefinition(0x31, "Dist�ncia desde limpeza de DTC", "km", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x33, "Press�o barom�trica", "kPa", 1, 0.0, 255.0) { a(it) },
        PidDefinition(0x3C, "Temperatura do catalisador B1S1", "�C", 2, -40.0, 1000.0, 1) { ab(it) / 10 - 40 },
        PidDefinition(0x42, "Tens�o do m�dulo de controle", "V", 2, 0.0, 20.0, 2) { ab(it) / 1000 },
        PidDefinition(0x43, "Carga absoluta", "%", 2, 0.0, 400.0, 1) { ab(it) * 100 / 255 },
        PidDefinition(0x44, "Lambda comandado", "?", 2, 0.0, 2.0, 3) { ab(it) / 32768 },
        PidDefinition(0x45, "Posi��o relativa da borboleta", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x46, "Temperatura ambiente", "�C", 1, -40.0, 215.0) { a(it) - 40 },
        PidDefinition(0x47, "Posi��o absoluta da borboleta B", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x49, "Posi��o do pedal do acelerador D", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x4A, "Posi��o do pedal do acelerador E", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x4C, "Atuador da borboleta comandado", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x4D, "Tempo com MIL acesa", "min", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x4E, "Tempo desde limpeza de DTC", "min", 2, 0.0, 65535.0) { ab(it) },
        PidDefinition(0x52, "Percentual de etanol", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x5A, "Posi��o relativa do pedal", "%", 1, 0.0, 100.0, 1, ::pct),
        PidDefinition(0x5C, "Temperatura do �leo do motor", "�C", 1, -40.0, 210.0) { a(it) - 40 },
        PidDefinition(0x5E, "Consumo de combust�vel", "L/h", 2, 0.0, 100.0, 2) { ab(it) / 20 },
        PidDefinition(0x61, "Torque solicitado pelo motorista", "%", 1, -125.0, 130.0) { a(it) - 125 },
        PidDefinition(0x62, "Torque real do motor", "%", 1, -125.0, 130.0) { a(it) - 125 },
        PidDefinition(0x63, "Torque de refer�ncia", "Nm", 2, 0.0, 65535.0) { ab(it) },
    )

    private val byPid = all.associateBy { it.pid }
    operator fun get(pid: Int): PidDefinition? = byPid[pid]

    /** Tipos de combust�vel (PID 0x51). */
    fun fuelType(code: Int): String = when (code) {
        1 -> "Gasolina"; 2 -> "Metanol"; 3 -> "Etanol"; 4 -> "Diesel"; 5 -> "GLP"; 6 -> "GNV"
        8 -> "El�trico"; 9 -> "Bicombust�vel (gasolina)"; 11 -> "Bicombust�vel (etanol)"
        17 -> "H�brido gasolina"; 18 -> "H�brido etanol"; 19 -> "H�brido diesel"; 20 -> "H�brido el�trico"
        else -> "C�digo $code"
    }
}
