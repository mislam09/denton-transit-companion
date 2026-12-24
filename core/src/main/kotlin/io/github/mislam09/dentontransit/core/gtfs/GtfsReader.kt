package io.github.mislam09.dentontransit.core.gtfs

import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** The archive is not a schedule this app can use. The message is safe to show to a user. */
class InvalidFeedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * [skippedRows] counts the records left out, by table. A feed that would lose more than one trip in a hundred, a whole
 * route or service, or any part of its calendar, is rejected instead.
 */
data class GtfsReadResult(val feed: GtfsFeed, val skippedRows: Map<String, Int>)

object GtfsReader {
    /** Many times the size of DCTA's largest table, and still small enough to read on a phone. */
    private const val MAX_TABLE_BYTES = 32L * 1024 * 1024
    private const val MAX_UNUSABLE_TRIP_SHARE = 0.01
    private val FLAGS = setOf("0", "1")

    fun read(file: File): GtfsReadResult = try {
        ZipFile(file).use { zip ->
            val entries = zip.entries().asSequence()
                .filterNot(ZipEntry::isDirectory)
                .associateBy { it.name.substringAfterLast('/') }
            FeedParser { table ->
                entries["$table.txt"]?.let { LimitedStream(zip.getInputStream(it), MAX_TABLE_BYTES) }
            }.parse()
        }
    } catch (e: IOException) {
        throw InvalidFeedException("The schedule file is damaged or incomplete.", e)
    }

    /** Guards against an archive that expands without bound. */
    private class LimitedStream(source: InputStream, private var remaining: Long) : FilterInputStream(source) {
        override fun read(): Int = super.read().also { if (it != -1) consume(1) }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            super.read(buffer, offset, length).also { if (it > 0) consume(it) }

        private fun consume(count: Int) {
            remaining -= count
            if (remaining < 0) throw IOException("Table exceeds $MAX_TABLE_BYTES bytes")
        }
    }

    private class FeedParser(private val open: (table: String) -> InputStream?) {
        private val skipped = sortedMapOf<String, Int>()

        /** Trips that any table mentions but that cannot be shown. A row without a trip id stands for one trip. */
        private val unusableTrips = HashSet<String>()

        /** What the rows of trips.txt refer to, whether or not the other tables define it. */
        private val routesInUse = LinkedHashSet<String>()
        private val servicesInUse = LinkedHashSet<String>()

        fun parse(): GtfsReadResult {
            val agency = readAgency()
            val stops = readStops()
            val routes = readRoutes()
            val services = readServices()
            val headers = readTripHeaders(routes, services)
            val frequencies = readFrequencies(headers)
            val trips = readTrips(headers, stops, frequencies)
            val range = readFeedRange(services.values)
            val transfers = readTransfers(stops)
            return GtfsReadResult(
                GtfsFeed(
                    info = FeedInfo(
                        agencyName = agency.name,
                        agencyUrl = agency.url,
                        agencyPhone = agency.phone,
                        zone = agency.zone,
                        version = range.version,
                        firstDate = range.first,
                        lastDate = range.last,
                    ),
                    stops = stops.values.toList(),
                    routes = routes.values.toList(),
                    services = services.values.toList(),
                    trips = trips,
                    transfers = transfers,
                ),
                skipped,
            )
        }

        private class Agency(val name: String, val url: String?, val phone: String?, val zone: ZoneId)

        private fun readAgency(): Agency {
            var agency: Agency? = null
            table("agency", required = listOf("agency_name", "agency_timezone")) { row ->
                if (agency != null) return@table
                val zone = try {
                    ZoneId.of(row["agency_timezone"].orEmpty())
                } catch (e: DateTimeException) {
                    throw InvalidFeedException("The schedule has no usable time zone.", e)
                }
                agency = Agency(row["agency_name"] ?: "Unknown agency", row["agency_url"], row["agency_phone"], zone)
            }
            return agency ?: throw InvalidFeedException("The schedule names no transit agency.")
        }

        private fun readStops(): Map<String, Stop> {
            val stops = LinkedHashMap<String, Stop>()
            table("stops", required = listOf("stop_id")) { row ->
                val locationType = row["location_type"]?.toIntOrNull() ?: 0
                if (locationType > 1) return@table // entrances, pathway nodes and boarding areas have no departures
                val id = row["stop_id"]
                val latitude = row["stop_lat"]?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
                val longitude = row["stop_lon"]?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
                if (id == null || latitude == null || longitude == null) return@table skip("stops")
                stops[id] = Stop(
                    id = id,
                    name = row["stop_name"] ?: "Stop $id",
                    code = row["stop_code"],
                    description = row["stop_desc"],
                    latitude = latitude,
                    longitude = longitude,
                    isStation = locationType == 1,
                    parentId = row["parent_station"],
                    wheelchair = when (row["wheelchair_boarding"]) {
                        "1" -> WheelchairAccess.ACCESSIBLE
                        "2" -> WheelchairAccess.NOT_ACCESSIBLE
                        else -> WheelchairAccess.UNKNOWN
                    },
                )
            }
            if (stops.isEmpty()) throw InvalidFeedException("The schedule lists no stops.")
            return stops.mapValues { (_, stop) ->
                val station = stops[stop.parentId]?.takeIf(Stop::isStation)
                stop.copy(
                    parentId = station?.id,
                    // GTFS: a bay that says nothing about wheelchairs is like its station.
                    wheelchair = if (stop.wheelchair == WheelchairAccess.UNKNOWN && station != null) {
                        station.wheelchair
                    } else {
                        stop.wheelchair
                    },
                )
            }
        }

        private fun readRoutes(): Map<String, Route> {
            val routes = LinkedHashMap<String, Route>()
            table("routes", required = listOf("route_id")) { row ->
                val id = row["route_id"]
                val shortName = row["route_short_name"]
                val longName = row["route_long_name"]
                if (id == null || (shortName == null && longName == null)) return@table skip("routes")
                routes[id] = Route(
                    id = id,
                    shortName = shortName,
                    longName = longName,
                    color = row["route_color"]?.toRgb(),
                )
            }
            if (routes.isEmpty()) throw InvalidFeedException("The schedule lists no routes.")
            return routes
        }

        private fun readServices(): Map<String, Service> {
            val services = LinkedHashMap<String, Service>()
            // One row here decides the service of hundreds of trips, so none may be skipped.
            val dayColumns = DayOfWeek.entries.associateWith { it.name.lowercase() }
            val columns = listOf("service_id", "start_date", "end_date") + dayColumns.values
            table("calendar", required = columns, optional = true) { row ->
                val id = row["service_id"]
                val first = row["start_date"]?.toGtfsDate()
                val last = row["end_date"]?.toGtfsDate()
                val runs = dayColumns.mapValues { row[it.value] }
                if (id == null || id in services || first == null || last == null || runs.values.any { it !in FLAGS }) {
                    throw unreadable("calendar", row)
                }
                if (last < first) throw InvalidFeedException("Line ${row.line} of calendar.txt ends before it starts.")
                services[id] = Service(id, runs.filterValues { it == "1" }.keys, first, last, emptySet(), emptySet())
            }
            val added = HashMap<String, MutableSet<LocalDate>>()
            val removed = HashMap<String, MutableSet<LocalDate>>()
            table("calendar_dates", required = listOf("service_id", "date", "exception_type"), optional = true) { row ->
                val id = row["service_id"]
                val date = row["date"]?.toGtfsDate()
                val target = when (row["exception_type"]) {
                    "1" -> added
                    "2" -> removed
                    else -> null
                }
                if (id == null || date == null || target == null) throw unreadable("calendar_dates", row)
                target.getOrPut(id, ::mutableSetOf) += date
            }
            for (id in services.keys + added.keys) {
                val base = services[id] ?: Service(id, emptySet(), null, null, emptySet(), emptySet())
                services[id] = base.copy(addedDates = added[id].orEmpty(), removedDates = removed[id].orEmpty())
            }
            // Trips of a service that never runs have more likely lost their dates than been published that way.
            // Without the service they count as unusable.
            services.values.removeIf { !it.everRuns() }
            if (services.isEmpty()) throw InvalidFeedException("The schedule has no service calendar.")
            return services
        }

        private fun readTripHeaders(routes: Map<String, Route>, services: Map<String, Service>): Map<String, Trip> {
            val headers = LinkedHashMap<String, Trip>()
            table("trips", required = listOf("trip_id", "route_id", "service_id")) { row ->
                val id = row["trip_id"]
                val routeId = row["route_id"]
                val serviceId = row["service_id"]
                routeId?.let(routesInUse::add)
                serviceId?.let(servicesInUse::add)
                if (id == null || id in headers || routeId !in routes || serviceId !in services) {
                    unusableTrips += id ?: "trips.txt line ${row.line}"
                    return@table
                }
                headers[id] = Trip(
                    id = id,
                    routeId = routeId!!,
                    serviceId = serviceId!!,
                    directionId = row["direction_id"]?.toIntOrNull() ?: 0,
                    headsign = row["trip_headsign"],
                    stopTimes = emptyList(),
                )
            }
            return headers
        }

        private fun readFrequencies(trips: Map<String, Trip>): Map<String, List<Frequency>> {
            val frequencies = HashMap<String, MutableList<Frequency>>()
            table("frequencies", optional = true) { row ->
                val tripId = row["trip_id"]
                val start = row["start_time"]?.toGtfsSeconds()
                val end = row["end_time"]?.toGtfsSeconds()
                val headway = row["headway_secs"]?.toIntOrNull()
                if (tripId == null || tripId !in trips || start == null || end == null ||
                    headway == null || headway <= 0 || end <= start
                ) {
                    // Without its headway this would pass for a single departure.
                    unusableTrips += tripId ?: "frequencies.txt line ${row.line}"
                    return@table skip("frequencies")
                }
                frequencies.getOrPut(tripId, ::mutableListOf) +=
                    Frequency(start, end, headway, exact = row["exact_times"] == "1")
            }
            return frequencies
        }

        private fun readTrips(
            headers: Map<String, Trip>,
            stops: Map<String, Stop>,
            frequencies: Map<String, List<Frequency>>,
        ): List<Trip> {
            val rows = HashMap<String, MutableList<RawStopTime>>(headers.size * 2)
            table("stop_times", required = listOf("trip_id", "stop_id", "stop_sequence")) { row ->
                val tripId = row["trip_id"]
                val stop = row["stop_id"]?.let(stops::get)
                val sequence = row["stop_sequence"]?.toIntOrNull()
                val arrivalText = row["arrival_time"] ?: row["departure_time"]
                val departureText = row["departure_time"] ?: row["arrival_time"]
                val arrival = arrivalText?.toGtfsSeconds()
                val departure = departureText?.toGtfsSeconds()
                val unreadableTime = arrivalText != null && (arrival == null || departure == null)
                if (tripId == null || tripId !in headers || stop == null || stop.isStation || sequence == null ||
                    unreadableTime
                ) {
                    unusableTrips += tripId ?: "stop_times.txt line ${row.line}"
                    return@table skip("stop_times")
                }
                rows.getOrPut(tripId, ::mutableListOf) += RawStopTime(
                    sequence = sequence,
                    stop = stop,
                    arrival = arrival,
                    departure = departure,
                    timepoint = row["timepoint"] != "0",
                    pickup = boardingRule(row["pickup_type"]),
                    dropOff = boardingRule(row["drop_off_type"]),
                )
            }

            // A trip with a missing or contradictory stop would silently show a wrong ride, so drop all of it.
            val trips = ArrayList<Trip>(headers.size)
            for ((id, header) in headers) {
                val stopTimes = if (id in unusableTrips) null else rows[id]?.let(::completeStopTimes)
                if (stopTimes == null) {
                    unusableTrips += id
                    continue
                }
                val trip = header.copy(stopTimes = stopTimes)
                trips += frequencies[id]?.let { expandFrequencies(trip, it) } ?: listOf(trip)
            }
            if (trips.isEmpty()) throw InvalidFeedException("The schedule contains no usable trips.")
            val total = (headers.keys + unusableTrips).size
            if (unusableTrips.size > total * MAX_UNUSABLE_TRIP_SHARE) {
                throw InvalidFeedException("${unusableTrips.size} of $total trips in the schedule are unusable.")
            }
            // A small route fits within that share, but its riders would be told that it does not exist.
            val lost = (routesInUse - trips.mapTo(HashSet(), Trip::routeId)).map { "route $it" } +
                (servicesInUse - trips.mapTo(HashSet(), Trip::serviceId)).map { "service $it" }
            if (lost.isNotEmpty()) throw InvalidFeedException("The schedule has no usable trip for ${lost.joinToString()}.")
            if (unusableTrips.isNotEmpty()) skipped["trips"] = unusableTrips.size
            return trips
        }

        private class FeedRange(val first: LocalDate, val last: LocalDate, val version: String?)

        private fun readFeedRange(services: Collection<Service>): FeedRange {
            val dates = services.flatMap { listOfNotNull(it.firstDate, it.lastDate) + it.addedDates }
            var first = dates.minOrNull() ?: throw InvalidFeedException("The service calendar has no dates.")
            var last = dates.max()
            var version: String? = null
            table("feed_info", optional = true) { row ->
                row["feed_start_date"]?.toGtfsDate()?.let { first = it }
                row["feed_end_date"]?.toGtfsDate()?.let { last = it }
                version = row["feed_version"]
            }
            if (last < first) throw InvalidFeedException("The schedule ends before it starts.")
            return FeedRange(first, last, version)
        }

        private fun readTransfers(stops: Map<String, Stop>): List<TransferRule> {
            val transfers = ArrayList<TransferRule>()
            table("transfers", optional = true) { row ->
                val from = row["from_stop_id"]
                val to = row["to_stop_id"]
                val kind = when (row["transfer_type"] ?: "0") {
                    "0" -> TransferKind.RECOMMENDED
                    "1" -> TransferKind.TIMED
                    "2" -> TransferKind.MINIMUM_TIME
                    "3" -> TransferKind.NOT_POSSIBLE
                    else -> null
                }
                val appliesToOneRouteOrTrip =
                    listOf("from_route_id", "to_route_id", "from_trip_id", "to_trip_id").any { row[it] != null }
                if (from !in stops || to !in stops || kind == null || appliesToOneRouteOrTrip) {
                    return@table skip("transfers")
                }
                transfers += TransferRule(from!!, to!!, kind, row["min_transfer_time"]?.toIntOrNull())
            }
            return transfers
        }

        private fun table(
            name: String,
            required: List<String> = emptyList(),
            optional: Boolean = false,
            action: (CsvRow) -> Unit,
        ) {
            val stream = open(name)
                ?: if (optional) return else throw InvalidFeedException("The schedule has no $name.txt.")
            stream.bufferedReader().use { reader ->
                val table = CsvTable(reader)
                val missing = required.filterNot(table.columns::containsKey)
                if (missing.isNotEmpty()) {
                    throw InvalidFeedException("$name.txt has no ${missing.joinToString()} column.")
                }
                table.forEachRow(action)
            }
        }

        private fun unreadable(table: String, row: CsvRow) =
            InvalidFeedException("Line ${row.line} of $table.txt cannot be read.")

        private fun skip(table: String) {
            skipped[table] = (skipped[table] ?: 0) + 1
        }
    }


    private fun boardingRule(value: String?) = when (value) {
        "1" -> BoardingRule.NONE
        "2", "3" -> BoardingRule.BY_ARRANGEMENT
        else -> BoardingRule.REGULAR
    }
}

internal fun String.toGtfsDate(): LocalDate? {
    if (length != 8 || any { it !in '0'..'9' }) return null
    return try {
        LocalDate.of(substring(0, 4).toInt(), substring(4, 6).toInt(), substring(6, 8).toInt())
    } catch (_: DateTimeException) {
        null
    }
}

/** Reads H:MM:SS or HH:MM:SS. Hours may pass 24. */
internal fun String.toGtfsSeconds(): Int? {
    val parts = trim().split(':')
    if (parts.size != 3) return null
    val (hours, minutes, seconds) = parts.map { it.toIntOrNull() ?: return null }
    if (hours !in 0..99 || minutes !in 0..59 || seconds !in 0..59) return null
    return hours * 3600 + minutes * 60 + seconds
}

private fun String.toRgb(): Int? = removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)
