package br.redlogger

/** Reads the indexed UTF-16 words used by CLIP SG files. */
internal fun parseClipOptimizer(data: ByteArray, extraKeys: Set<String> = emptySet()): Map<String, String> {
    require(data.size in 32..(16 * 1024 * 1024)) { "Tamanho do otimizador CLIP inválido" }
    val marker = data[0].toInt() and 0xFF
    val encoded = marker == 0x55 || marker == 0xBD
    fun word(position: Int): Int {
        require(position in 0..data.size - 2) { "Otimizador CLIP truncado" }
        val value = (data[position].toInt() and 255) or ((data[position + 1].toInt() and 255) shl 8)
        return if (encoded) value xor (position and 0xFFFF) xor 0x5555 else value
    }
    fun dword(position: Int): Int {
        val low = word(position)
        val high = word(position + 2)
        require(high < 32768) { "Deslocamento CLIP inválido" }
        return low or (high shl 16)
    }
    fun string(position: Int, length: Int, limit: Int): String {
        require(position in 0..limit && length in 1..(limit - position) / 2) { "Texto CLIP fora do arquivo" }
        return buildString(length) {
            repeat(length) { append(word(position + it * 2).toChar()) }
        }
    }
    val signature = dword(0x14)
    require(signature <= (data.size - 28) / 2) { "Cabeçalho CLIP inválido" }
    var current = dword(0x18 + signature * 2)
    require(current in 8..data.size) { "Índice CLIP fora do arquivo" }
    val end = dword(current - 8)
    require(end in current..data.size) { "Tamanho do índice CLIP inválido" }
    val result = linkedMapOf<String, String>()
    val retained = setOf("Parameter", "State", "Identification", "Mnemonic", "Service")
    var budget = 8 * 1024 * 1024
    while (current < end) {
        require(end - current >= 12 && result.size < 70_000) { "Índice CLIP inválido" }
        val address = dword(current)
        val valueLength = dword(current + 4)
        val keyLength = dword(current + 8)
        require(keyLength in 1..512 && valueLength in 0..budget) { "Entrada CLIP fora dos limites" }
        val key = string(current + 12, keyLength, end)
        if (key in extraKeys || key.substringBefore('\\') in retained) {
            val xml = if (valueLength == 0) "" else string(address, valueLength, data.size)
            require(key !in result) { "Chave duplicada no otimizador CLIP ($key)" }
            result[key] = xml.trim().replace('«', '"').replace('»', '"')
            budget -= valueLength
        }
        current += 12 + keyLength * 2
    }
    return result
}
