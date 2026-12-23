package io.github.mislam09.dentontransit.core.gtfs

import java.io.BufferedReader
import java.io.Reader

/** One data row of a GTFS table, addressed by column name. Blank and absent values both read as null. */
class CsvRow internal constructor(
    val line: Int,
    private val columns: Map<String, Int>,
    private val values: List<String>,
) {
    operator fun get(column: String): String? =
        columns[column]?.let(values::getOrNull)?.trim()?.takeIf(String::isNotEmpty)
}

/**
 * Streams an RFC 4180 table with a header row. Handles a UTF-8 byte order mark, CRLF or LF line ends,
 * quoted fields with embedded commas and line breaks, and short rows.
 */
internal class CsvTable(source: Reader) {
    private val reader = source as? BufferedReader ?: BufferedReader(source)
    private var line = 1

    val columns: Map<String, Int> = readRecord()
        ?.mapIndexed { index, name -> name.removePrefix("\uFEFF").trim() to index }
        ?.toMap()
        .orEmpty()

    fun forEachRow(action: (CsvRow) -> Unit) {
        while (true) {
            val startLine = line
            val values = readRecord() ?: return
            if (values.size == 1 && values[0].isBlank()) continue
            action(CsvRow(startLine, columns, values))
        }
    }

    private fun readRecord(): List<String>? {
        val fields = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var sawAny = false
        while (true) {
            val next = reader.read()
            if (next == -1) {
                if (!sawAny) return null
                fields += field.toString()
                return fields
            }
            sawAny = true
            val char = next.toChar()
            if (char == '\n') line++
            when {
                quoted && char == '"' -> if (peek() == '"'.code) {
                    reader.read()
                    field.append('"')
                } else {
                    quoted = false
                }
                quoted -> field.append(char)
                char == '"' && field.isBlank() -> {
                    field.clear()
                    quoted = true
                }
                char == ',' -> {
                    fields += field.toString()
                    field.clear()
                }
                char == '\n' -> {
                    fields += field.toString()
                    return fields
                }
                char == '\r' && peek() == '\n'.code -> Unit
                else -> field.append(char)
            }
        }
    }

    private fun peek(): Int {
        reader.mark(1)
        return reader.read().also { reader.reset() }
    }
}
