package io.github.mislam09.dentontransit.core.schedule

import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.Route
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.gtfs.Trip

/** [code] is what riders call the route, [termini] its two ends, busiest pattern first. */
data class RouteName(val code: String, val lineName: String?, val termini: List<String>)

/**
 * Builds readable names for routes and trips.
 *
 * DCTA's long names are a single terminus ("Morse Transfer" for route R3), and its bus headsigns name the line
 * ("Discovery Prk") and are the same in both directions. Neither tells a rider where a trip goes, so destinations
 * come from each trip's last stop.
 */
class RouteNames(private val feed: GtfsFeed) {
    private val stops = feed.stops.associateBy(Stop::id)
    private val tripsByRoute = feed.trips.groupBy(Trip::routeId)

    /** The station for a bay or platform, otherwise the stop itself. */
    fun publicStopName(stopId: String): String {
        val stop = stops.getValue(stopId)
        return stop.parentId?.let(stops::get)?.name ?: stop.name
    }

    fun destination(trip: Trip): String {
        val first = publicStopName(trip.stopTimes.first().stopId)
        val last = publicStopName(trip.stopTimes.last().stopId)
        return if (first == last) trip.headsign ?: last else last
    }

    fun nameOf(route: Route): RouteName {
        val trips = tripsByRoute[route.id].orEmpty()
        val signsByDirection = trips.groupBy(Trip::directionId, Trip::headsign).values.map { it.toSet() }
        val sharedSign = signsByDirection.takeIf { it.size > 1 }
            ?.reduce(Set<String?>::intersect)
            ?.filterNotNull()
            ?.maxByOrNull { sign -> trips.count { it.headsign == sign } }
        return RouteName(
            code = route.shortName ?: route.longName!!,
            lineName = sharedSign ?: route.longName?.takeIf { route.shortName != null && signsByDirection.size < 2 },
            termini = trips
                .groupingBy { publicStopName(it.stopTimes.first().stopId) to publicStopName(it.stopTimes.last().stopId) }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                ?.toList()
                ?.distinct()
                .orEmpty(),
        )
    }
}

/** Black or white, whichever is easier to read on [background]; feeds often pair colors with poor contrast. */
fun readableTextColor(background: Int): Int {
    val luminance = relativeLuminance(background)
    val contrastWithWhite = 1.05 / (luminance + 0.05)
    val contrastWithBlack = (luminance + 0.05) / 0.05
    return if (contrastWithWhite >= contrastWithBlack) 0xFFFFFF else 0x000000
}

private fun relativeLuminance(rgb: Int): Double {
    fun channel(shift: Int): Double {
        val value = (rgb shr shift and 0xFF) / 255.0
        return if (value <= 0.03928) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}
