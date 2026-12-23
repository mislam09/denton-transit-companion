package io.github.mislam09.dentontransit.core.gtfs

import io.github.mislam09.dentontransit.core.DctaSnapshot
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Damages one table of the published schedule at a time. A feed that lost service must not replace a good one. */
class DamagedFeedTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun read(table: String, damage: (List<String>) -> List<String>): GtfsReadResult {
        val file = folder.newFile()
        ZipFile(DctaSnapshot.file).use { source ->
            ZipOutputStream(file.outputStream()).use { target ->
                for (entry in source.entries()) {
                    val bytes = source.getInputStream(entry).readBytes()
                    target.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "$table.txt") {
                        val lines = bytes.decodeToString().lines().filter(String::isNotEmpty)
                        val damaged = damage(lines)
                        check(damaged != lines) { "$table.txt was not changed" }
                        target.write(damaged.joinToString("\n").encodeToByteArray())
                    } else {
                        target.write(bytes)
                    }
                }
            }
        }
        return GtfsReader.read(file)
    }

    private fun rejection(table: String, damage: (List<String>) -> List<String>): String =
        assertFailsWith<InvalidFeedException> { read(table, damage) }.message.orEmpty()

    private fun edit(row: String, old: String, new: String) = { lines: List<String> ->
        lines.map { if (it.startsWith(row)) it.replace(old, new) else it }
    }

    @Test
    fun `an unreadable calendar row is not taken for a service that never runs`() {
        assertContains(rejection("calendar", edit("Spring-Weekday", "20270111", "2027-01-11")), "calendar.txt")
        // calendar_dates.txt also names this service, so its trips would still seem to have one.
        assertContains(rejection("calendar", edit("A-Train-Fr", "20261214", "14 Dec")), "calendar.txt")
        assertContains(rejection("calendar", edit("Spring-Sa", ",0,0,0,0,0,1,0", ",0,0,0,0,0,yes,0")), "calendar.txt")
        assertContains(rejection("calendar", edit("service_id", "monday", "mon")), "monday")
    }

    @Test
    fun `an unreadable holiday is not taken for a normal day`() {
        assertContains(rejection("calendar_dates", edit("A-Train-Fr", "20261225", "12/25/26")), "calendar_dates.txt")
        assertContains(rejection("calendar_dates", edit("A-Train-Fr", "20261225,2", "20261225,")), "calendar_dates.txt")
    }

    private fun without(prefix: String) = { rows: List<String> -> rows.filterNot { it.startsWith(prefix) } }

    @Test
    fun `losing a service, routes or the trip table rejects the feed`() {
        assertContains(rejection("calendar", without("Spring-Weekday")), "of 1845 trips")
        // Only calendar_dates.txt still names this one, to cancel it on two holidays.
        assertContains(rejection("calendar", without("A-Train-Fr")), "of 1845 trips")
        assertContains(rejection("routes") { it.take(4) }, "of 1845 trips")
        assertContains(rejection("trips") { it.take(3) }, "1843 of 1845 trips")
        assertContains(rejection("trips") { rows -> rows.take(1000) + List(845) { rows[1000] } }, "of 1845 trips")
        assertContains(rejection("stop_times") { it.take(it.size / 2) }, "of 1845 trips")
    }

    @Test
    fun `up to one trip in a hundred can be left out`() {
        fun withoutRoute(count: Int) = { rows: List<String> ->
            rows.mapIndexed { index, row -> if (index in 1..count) row.replaceFirst(Regex(",\\d+,"), ",none,") else row }
        }
        val result = read("trips", withoutRoute(18))
        assertEquals(1845 - 18, result.feed.trips.size)
        assertEquals(18, result.skippedRows["trips"])
        assertContains(rejection("trips", withoutRoute(19)), "19 of 1845 trips")
    }
}
