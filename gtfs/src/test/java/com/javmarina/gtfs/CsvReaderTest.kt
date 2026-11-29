package com.javmarina.gtfs

import com.javmarina.gtfs.internal.CsvReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class CsvReaderTest {

    @Test
    fun parsesBomUnquotedAndTrailingEmptyFields() {
        val csv = "\uFEFFstop_id,stop_name,parent_station\r\n" +
            "PC1,Plaça Catalunya,PC\r\n" +
            "PC,Plaça Catalunya,\r\n"

        CsvReader(ByteArrayInputStream(csv.toByteArray(StandardCharsets.UTF_8))).use { reader ->
            assertEquals(0, reader.columnIndex("stop_id"))
            assertEquals(1, reader.columnIndex("stop_name"))
            assertEquals(2, reader.columnIndex("parent_station"))
            assertEquals(-1, reader.columnIndex("nonexistent"))

            val r1 = reader.nextRow()!!
            assertEquals(listOf("PC1", "Plaça Catalunya", "PC"), r1.toList())

            val r2 = reader.nextRow()!!
            assertEquals(listOf("PC", "Plaça Catalunya", ""), r2.toList())
            assertEquals("", CsvReader.field(r2, -1))
            assertEquals("", CsvReader.field(r2, 99))

            assertNull(reader.nextRow())
        }
    }

    @Test
    fun parsesQuotedCommasEscapedQuotesAndMultilineFields() {
        val csv = "id,name,desc\n" +
            "1,\"Bon, Viatge\",\"Line \"\"T1\"\"\"\n" +
            "2,\"Multi\nLine\",\"Simple\"\n"

        CsvReader(ByteArrayInputStream(csv.toByteArray(StandardCharsets.UTF_8))).use { reader ->
            val r1 = reader.nextRow()!!
            assertEquals(listOf("1", "Bon, Viatge", "Line \"T1\""), r1.toList())

            val r2 = reader.nextRow()!!
            assertEquals(listOf("2", "Multi\nLine", "Simple"), r2.toList())

            assertNull(reader.nextRow())
        }
    }
}
