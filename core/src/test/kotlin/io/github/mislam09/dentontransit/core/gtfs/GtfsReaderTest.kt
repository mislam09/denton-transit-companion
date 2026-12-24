package io.github.mislam09.dentontransit.core.gtfs

import io.github.mislam09.dentontransit.core.seconds
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GtfsReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val tables = mutableMapOf(
        "agency" to "agency_name,agency_url,agency_timezone\nDCTA,http://example.org,America/Chicago",
        "stops" to """
            stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station
            hub,Hub,33.2100,-97.1400,1,
            a,Bay A,33.2100,-97.1400,0,hub
            b,Second,33.2200,-97.1400,,missing
            c,Third,33.2400,-97.1400,,
        """.trimIndent(),
        "routes" to "route_id,route_short_name,route_long_name,route_type,route_color\nr,R1,,3,00FF00",
        "calendar" to """
            service_id,start_date,end_date,monday,tuesday,wednesday,thursday,friday,saturday,sunday
            wk,20270104,20270129,1,1,1,1,1,0,0
        """.trimIndent(),
        "trips" to "trip_id,route_id,service_id,direction_id,trip_headsign\nt,r,wk,1,North",
        "stop_times" to """
            trip_id,stop_id,stop_sequence,arrival_time,departure_time,timepoint
            t,c,30,8:30:00,8:30:00,1
            t,a,10,8:00:00,8:00:00,1
            t,b,20,,,0
        """.trimIndent(),
    )

    private fun read(): GtfsReadResult {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, text) in tables) {
                zip.putNextEntry(ZipEntry("$name.txt"))
                zip.write(text.toByteArray())
            }
        }
        return GtfsReader.read(file)
    }

    private fun rejection() = assertFailsWith<InvalidFeedException> { read() }.message.orEmpty()

    @Test
    fun `rows are ordered by sequence and a blank time is filled in by distance`() {
        val times = read().feed.trips.single().stopTimes
        assertEquals(listOf("a", "b", "c"), times.map(StopTime::stopId))
        // The second stop is one third of the way.
        assertEquals(seconds("8:10"), times[1].arrival)
        assertEquals(listOf(false, true, false), times.map(StopTime::approximate))
    }

    @Test
    fun `a parent that does not exist is dropped but the stop stays`() {
        val stops = read().feed.stops.associateBy(Stop::id)
        assertEquals("hub", stops.getValue("a").parentId)
        assertNull(stops.getValue("b").parentId)
    }

    @Test
    fun `a bay without wheelchair information has that of its station`() {
        tables["stops"] = """
            stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station,wheelchair_boarding
            hub,Hub,33.2100,-97.1400,1,,1
            a,Bay A,33.2100,-97.1400,0,hub,0
            b,Bay B,33.2200,-97.1400,0,hub,2
            c,Third,33.2400,-97.1400,0,,
        """.trimIndent()
        val access = read().feed.stops.associate { it.id to it.wheelchair }
        assertEquals(WheelchairAccess.ACCESSIBLE, access["a"])
        assertEquals(WheelchairAccess.NOT_ACCESSIBLE, access["b"])
        assertEquals(WheelchairAccess.UNKNOWN, access["c"])
    }

    @Test
    fun `times after midnight stay on their service day`() {
        tables["stop_times"] = """
            trip_id,stop_id,stop_sequence,arrival_time,departure_time
            t,a,1,23:50:00,23:50:00
            t,b,2,24:10:00,24:11:00
            t,c,3,25:05:00,25:05:00
        """.trimIndent()
        val times = read().feed.trips.single().stopTimes
        assertEquals(listOf(85_800, 87_000, 90_300), times.map(StopTime::arrival))
        assertEquals(87_060, times[1].departure)
    }

    @Test
    fun `a service can be defined by calendar_dates alone`() {
        tables.remove("calendar")
        tables["calendar_dates"] = "service_id,date,exception_type\nwk,20270106,1\nwk,20270108,1"
        val feed = read().feed
        assertTrue(feed.services.single().runsOn(LocalDate.of(2027, 1, 6)))
        assertFalse(feed.services.single().runsOn(LocalDate.of(2027, 1, 7)))
        assertEquals(LocalDate.of(2027, 1, 6), feed.info.firstDate)
        assertEquals(LocalDate.of(2027, 1, 8), feed.info.lastDate)
    }

    @Test
    fun `feed_info dates take priority over the calendar`() {
        tables["feed_info"] = "feed_publisher_name,feed_start_date,feed_end_date,feed_version\nx,20270110,20270120,v7"
        val info = read().feed.info
        assertEquals(LocalDate.of(2027, 1, 10), info.firstDate)
        assertEquals(LocalDate.of(2027, 1, 20), info.lastDate)
        assertEquals("v7", info.version)
    }

    @Test
    fun `headway service becomes separate trips and is approximate unless exact`() {
        tables["frequencies"] =
            "trip_id,start_time,end_time,headway_secs,exact_times\nt,09:00:00,10:00:00,1200,0\nt,18:00:00,18:30:00,900,1"
        val trips = read().feed.trips
        assertEquals(
            listOf("9:00", "9:20", "9:40", "18:00", "18:15").map(::seconds),
            trips.map { it.stopTimes.first().departure },
        )
        assertEquals(seconds("9:30"), trips.first().stopTimes.last().arrival)
        assertTrue(trips.first().stopTimes.first().approximate)
        assertFalse(trips.last().stopTimes.first().approximate)
        assertEquals(trips.size, trips.distinctBy(Trip::id).size)
    }

    @Test
    fun `pickup and drop-off rules are read`() {
        tables["stop_times"] = """
            trip_id,stop_id,stop_sequence,arrival_time,departure_time,pickup_type,drop_off_type
            t,a,1,8:00:00,8:00:00,0,1
            t,b,2,8:10:00,8:10:00,2,3
            t,c,3,8:20:00,8:20:00,1,
        """.trimIndent()
        val times = read().feed.trips.single().stopTimes
        assertEquals(
            listOf(BoardingRule.REGULAR, BoardingRule.BY_ARRANGEMENT, BoardingRule.NONE), times.map(StopTime::pickup),
        )
        assertEquals(
            listOf(BoardingRule.NONE, BoardingRule.BY_ARRANGEMENT, BoardingRule.REGULAR), times.map(StopTime::dropOff),
        )
    }

    @Test
    fun `transfer rules limited to one trip are not applied to the whole stop`() {
        tables["transfers"] = """
            from_stop_id,to_stop_id,transfer_type,min_transfer_time,from_trip_id
            a,b,2,300,
            b,a,3,,
            a,c,1,,t
        """.trimIndent()
        val result = read()
        assertEquals(
            listOf(
                TransferRule("a", "b", TransferKind.MINIMUM_TIME, 300),
                TransferRule("b", "a", TransferKind.NOT_POSSIBLE, null),
            ),
            result.feed.transfers,
        )
        assertEquals(1, result.skippedRows["transfers"])
    }

    @Test
    fun `one bad trip among many is left out whole`() {
        val ids = (1..200).map { "t$it" }
        tables["trips"] = "trip_id,route_id,service_id\n" + ids.joinToString("\n") { "$it,r,wk" }
        tables["stop_times"] = "trip_id,stop_id,stop_sequence,arrival_time,departure_time\n" + ids.joinToString("\n") {
            val middle = if (it == "t7") "gone" else "b"
            "$it,a,1,8:00:00,8:00:00\n$it,$middle,2,8:10:00,8:10:00\n$it,c,3,8:20:00,8:20:00"
        }
        val result = read()
        assertEquals(199, result.feed.trips.size)
        assertFalse(result.feed.trips.any { it.id == "t7" })
        assertEquals(1, result.skippedRows["trips"])
    }

    @Test
    fun `time running backwards makes a trip unusable`() {
        tables["stop_times"] = """
            trip_id,stop_id,stop_sequence,arrival_time,departure_time
            t,a,1,8:00:00,8:00:00
            t,b,2,7:50:00,7:50:00
        """.trimIndent()
        assertContains(rejection(), "no usable trips")
    }

    @Test
    fun `too many unusable trips reject the feed`() {
        tables["trips"] = "trip_id,route_id,service_id\nt,r,wk\nlost,r,wk"
        assertContains(rejection(), "1 of 2 trips")
    }

    @Test
    fun `a headway that cannot be read does not leave a single departure behind`() {
        tables["frequencies"] = "trip_id,start_time,end_time,headway_secs\nt,09:00:00,10:00:00,"
        assertContains(rejection(), "no usable trips")
    }

    @Test
    fun `a table that never seems to end is given up on`() {
        val row = "DCTA,http://example.org,America/Chicago\n"
        tables["agency"] = "agency_name,agency_url,agency_timezone\n" + row.repeat(33 * 1024 * 1024 / row.length)
        val cause = assertFailsWith<InvalidFeedException> { read() }.cause
        assertContains(cause?.message.orEmpty(), "exceeds")
    }

    @Test
    fun `missing tables, columns and time zones are named`() {
        val stopTimes = tables.remove("stop_times")!!
        assertContains(rejection(), "stop_times.txt")
        tables["stop_times"] = stopTimes.replace("stop_sequence", "order")
        assertContains(rejection(), "stop_sequence")
        tables["stop_times"] = stopTimes
        tables["agency"] = "agency_name,agency_timezone\nDCTA,Denton/Texas"
        assertContains(rejection(), "time zone")
    }

    @Test
    fun `a truncated download is rejected`() {
        read()
        val whole = folder.root.listFiles()!!.first().readBytes()
        val truncated = folder.newFile().apply { writeBytes(whole.copyOf(whole.size / 2)) }
        assertFailsWith<InvalidFeedException> { GtfsReader.read(truncated) }
        val page = folder.newFile().apply { writeText("<html>Sign in to Wi-Fi</html>") }
        assertFailsWith<InvalidFeedException> { GtfsReader.read(page) }
    }
}
