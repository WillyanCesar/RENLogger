package br.redlogger

import java.util.Locale

internal fun parseDdtDump(text: String): Map<String, String> {
    val result = mutableMapOf<String, String>()
    val ambiguous = mutableSetOf<String>()
    for (line in text.lineSequence()) {
        val command = line.substringBefore(':').filterNot(Char::isWhitespace).uppercase(Locale.ROOT)
        if (!command.matches(Regex("21[0-9A-F]{2}|22[0-9A-F]{4}"))) continue
        val response = line.substringAfter(':', "").filterNot(Char::isWhitespace).uppercase(Locale.ROOT)
        val expected = if (command.startsWith("21")) "61" else "62"
        if (response.length !in 4..8192 || response.length % 2 != 0 ||
            !response.startsWith(expected + command.drop(2)) ||
            response.any { it !in "0123456789ABCDEF" }
        ) continue
        val previous = result.put(command, response)
        if (previous != null && previous != response) ambiguous.add(command)
    }
    return result - ambiguous
}

internal fun encodeDdtDump(captures: Map<DdtRead, String>): String {
    val text = captures.entries.joinToString("\n") { (request, raw) -> "${request.requestHex}:$raw" }
    return parseDdtDump(text).toSortedMap().entries.joinToString("\n", postfix = "\n") { (cmd, raw) -> "$cmd:$raw" }
}
