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

private typealias Damage = (List<String>) -> List<String>

/** Damages one or two tables of the published schedule. A feed that lost service must not replace a good one. */
class DamagedFeedTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun read(table: String, damage: Damage) = read(table to damage)

    private fun read(vararg damages: Pair<String, Damage>): GtfsReadResult {
        val damageTo = damages.toMap()
        val file = folder.newFile()
        ZipFile(DctaSnapshot.file).use { source ->
            ZipOutputStream(file.outputStream()).use { target ->
                for (entry in source.entries()) {
                    val bytes = source.getInputStream(entry).readBytes()
                    target.putNextEntry(ZipEntry(entry.name))
                    val damage = damageTo[entry.name.removeSuffix(".txt")]
                    if (damage != null) {
                        val lines = bytes.decodeToString().lines().filter(String::isNotEmpty)
                        val damaged = damage(lines)
                        check(damaged != lines) { "${entry.name} was not changed" }
                        target.write(damaged.joinToString("\n").encodeToByteArray())
                    } else {
                        target.write(bytes)
                    }
                }
            }
        }
        return GtfsReader.read(file)
    }

    private fun rejection(table: String, damage: Damage) = rejection(table to damage)

    private fun rejection(vararg damages: Pair<String, Damage>): String =
        assertFailsWith<InvalidFeedException> { read(*damages) }.message.orEmpty()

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
    fun `a calendar row that ends before it starts is not taken for a service that never runs`() {
        val wrongYear = rejection("calendar", edit("Spring-Weekday", "20270307", "20260307"))
        assertContains(wrongYear, "ends before it starts")
        val swapped = rejection("calendar", edit("Spring-Weekday", "20270111,20270307", "20270307,20270111"))
        assertContains(swapped, "ends before it starts")
    }

    @Test
    fun `a service without a single running date makes its trips unusable`() {
        assertContains(rejection("calendar", edit("Spring-Weekday", ",1,1,1,1,1,0,0", ",0,0,0,0,0,0,0")), "906 of 1845 trips")
        // One Thursday, which calendar_dates.txt cancels.
        val onlyAHoliday = edit("Spring-Weekday", "20270111,20270307", "20270114,20270114")
        val cancelled = { rows: List<String> -> rows + "Spring-Weekday,20270114,2" }
        assertContains(rejection("calendar" to onlyAHoliday, "calendar_dates" to cancelled), "906 of 1845 trips")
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
    fun `losing a whole route rejects the feed, however few trips it has`() {
        // NTX has 8 of the 1845 trips, well within the share that may be left out.
        assertContains(rejection("routes", without("19659,")), "route 19659")
        assertContains(rejection("stops") { rows -> rows.filterNot { "TM North Park" in it } }, "route 19659")
    }

    @Test
    fun `losing a whole service rejects the feed, however few trips it has`() {
        // Five trips on routes that keep all their others, in a service that the calendar has lost.
        val extraService = { rows: List<String> ->
            val moved = rows.filter { ",Spring-Weekday," in it }.take(5).toSet()
            rows.map { if (it in moved) it.replace(",Spring-Weekday,", ",Extra,") else it }
        }
        assertContains(rejection("trips", extraService), "service Extra")
    }

    @Test
    fun `up to one trip in a hundred can be left out`() {
        fun withoutRoute(count: Int) = { rows: List<String> ->
            rows.mapIndexed { index, row -> if (index in 1..count) row.replaceFirst(Regex(",\\d+,"), ",,") else row }
        }
        val result = read("trips", withoutRoute(18))
        assertEquals(1845 - 18, result.feed.trips.size)
        assertEquals(18, result.skippedRows["trips"])
        assertContains(rejection("trips", withoutRoute(19)), "19 of 1845 trips")
    }
}
