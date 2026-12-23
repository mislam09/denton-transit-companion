package io.github.mislam09.dentontransit.core.gtfs

import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CsvTableTest {
    private fun rows(text: String): List<CsvRow> =
        buildList { CsvTable(StringReader(text)).forEachRow(::add) }

    @Test
    fun `quoted fields keep commas, quotes and line breaks`() {
        val row = rows("id,name\n1,\"Oak, \"\"old\"\"\nroad\"\n").single()
        assertEquals("Oak, \"old\"\nroad", row["name"])
    }

    @Test
    fun `byte order mark and CRLF are not part of the data`() {
        val rows = rows("\uFEFFid,name\r\n1,Oak\r\n2,Elm")
        assertEquals(listOf("1" to "Oak", "2" to "Elm"), rows.map { it["id"] to it["name"] })
    }

    @Test
    fun `short rows, blank lines and unknown columns read as missing`() {
        val rows = rows("id,name,desc\n1\n\n2,  ,x\n")
        assertEquals(2, rows.size)
        assertNull(rows[0]["name"])
        assertNull(rows[1]["name"])
        assertEquals("x", rows[1]["desc"])
        assertNull(rows[1]["nope"])
    }

    @Test
    fun `an empty file has no columns and no rows`() {
        assertEquals(emptyMap(), CsvTable(StringReader("")).columns)
        assertEquals(emptyList(), rows(""))
    }
}
