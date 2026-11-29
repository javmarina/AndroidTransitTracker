package com.javmarina.gtfs.internal

import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Low-allocation streaming RFC-4180 CSV reader tailored for GTFS files.
 *
 * - Strips UTF-8 BOM if present on the first header column.
 * - Uses a fast zero-StateMachine path for unquoted lines (which covers nearly all stop_times rows).
 * - Reuses an internal row buffer across [nextRow] calls to avoid per-row list allocations.
 */
internal class CsvReader(
    private val reader: BufferedReader
) : Closeable {

    constructor(inputStream: InputStream) : this(
        BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8), 64 * 1024)
    )

    private val headersByName: Map<String, Int>
    private val rowBuffer = ArrayList<String>(16)

    init {
        val headerRow = readNextLogicalRow()
        if (headerRow == null) {
            headersByName = emptyMap()
        } else {
            val map = HashMap<String, Int>(headerRow.size * 2)
            for (i in headerRow.indices) {
                var name = headerRow[i]
                if (i == 0 && name.isNotEmpty() && name[0] == '\uFEFF') {
                    name = name.substring(1)
                }
                map[name.trim()] = i
            }
            headersByName = map
        }
    }

    /** Returns the 0-based column index for [columnName], or -1 if absent. */
    fun columnIndex(columnName: String): Int = headersByName[columnName] ?: -1

    /**
     * Reads the next non-empty CSV row into the shared buffer and returns it, or null at EOF.
     * Callers must consume values before calling [nextRow] again.
     */
    fun nextRow(): List<String>? = readNextLogicalRow()

    private fun readNextLogicalRow(): List<String>? {
        while (true) {
            val firstLine = reader.readLine() ?: return null
            if (firstLine.isEmpty()) continue

            rowBuffer.clear()
            // Fast path: no quotes on this line
            if (firstLine.indexOf('"') < 0) {
                parseUnquotedLine(firstLine, rowBuffer)
                if (rowBuffer.size == 1 && rowBuffer[0].isBlank()) continue
                return rowBuffer
            }

            // Full RFC-4180 path (supports quotes, escaped "", and multi-line quoted fields)
            parseQuotedRecord(firstLine, rowBuffer)
            if (rowBuffer.size == 1 && rowBuffer[0].isBlank()) continue
            return rowBuffer
        }
    }

    private fun parseUnquotedLine(line: String, out: MutableList<String>) {
        var start = 0
        val len = line.length
        var i = 0
        while (i < len) {
            if (line[i] == ',') {
                out.add(line.substring(start, i))
                start = i + 1
            }
            i++
        }
        out.add(line.substring(start, len))
    }

    private fun parseQuotedRecord(firstLine: String, out: MutableList<String>) {
        var line = firstLine
        val sb = StringBuilder(64)
        var inQuotes = false
        var fieldStarted = false

        while (true) {
            var i = 0
            val len = line.length
            while (i < len) {
                val c = line[i]
                if (inQuotes) {
                    if (c == '"') {
                        if (i + 1 < len && line[i + 1] == '"') {
                            sb.append('"')
                            i += 2
                            continue
                        } else {
                            inQuotes = false
                        }
                    } else {
                        sb.append(c)
                    }
                } else {
                    when (c) {
                        ',' -> {
                            out.add(sb.toString())
                            sb.setLength(0)
                            fieldStarted = false
                        }
                        '"' -> {
                            if (!fieldStarted && sb.isEmpty()) {
                                inQuotes = true
                                fieldStarted = true
                            } else {
                                sb.append(c)
                                fieldStarted = true
                            }
                        }
                        else -> {
                            sb.append(c)
                            fieldStarted = true
                        }
                    }
                }
                i++
            }

            if (!inQuotes) {
                out.add(sb.toString())
                return
            }

            // Quoted field spans across a newline
            val nextLine = reader.readLine()
            if (nextLine == null) {
                out.add(sb.toString())
                return
            }
            sb.append('\n')
            line = nextLine
        }
    }

    override fun close() {
        reader.close()
    }

    companion object {
        /** Safe column getter returning "" when column index is absent or out of bounds. */
        fun field(row: List<String>, index: Int): String {
            return if (index >= 0 && index < row.size) row[index] else ""
        }
    }
}
