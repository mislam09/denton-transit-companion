package io.github.mislam09.dentontransit.core.schedule

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val HALF_DAY_SECONDS = 12 * 3600L
private const val DAY_SECONDS = 24 * 3600

/** The part of one service day, in seconds from its start, that falls in a requested span of real time. */
data class ServiceWindow(val serviceDate: LocalDate, val fromSecond: Int, val untilSecond: Int)

/**
 * Converts between GTFS times and instants.
 *
 * GTFS measures times from noon minus 12 hours, not from midnight. The two differ on the days when daylight
 * saving time starts or ends, and measuring from midnight would shift that whole day's schedule by an hour.
 */
class ServiceTime(val zone: ZoneId) {
    fun startOf(serviceDate: LocalDate): Instant =
        serviceDate.atTime(12, 0).atZone(zone).toInstant().minusSeconds(HALF_DAY_SECONDS)

    fun instant(serviceDate: LocalDate, second: Int): Instant = startOf(serviceDate).plusSeconds(second.toLong())

    fun dateOf(instant: Instant): LocalDate = instant.atZone(zone).toLocalDate()

    fun startOfCalendarDay(date: LocalDate): Instant = date.atStartOfDay(zone).toInstant()

    /**
     * The service days whose trips can be running in [from]..<[until]. Trips past 24:00:00 belong to an earlier
     * service day, so the search reaches back as far as [latestStopTime], the largest time in the feed, requires.
     */
    fun windows(from: Instant, until: Instant, latestStopTime: Int): List<ServiceWindow> {
        if (until <= from) return emptyList()
        val firstDate = dateOf(from).minusDays(latestStopTime / DAY_SECONDS + 1L)
        // A service day can start up to an hour before midnight, hence the extra day at the end.
        val lastDate = dateOf(until).plusDays(1)
        return generateSequence(firstDate) { it.plusDays(1) }
            .takeWhile { it <= lastDate }
            .mapNotNull { date ->
                val start = startOf(date)
                val fromSecond = Duration.between(start, from).seconds.coerceAtLeast(0)
                val untilSecond = Duration.between(start, until).seconds.coerceAtMost(latestStopTime + 1L)
                if (fromSecond < untilSecond) {
                    ServiceWindow(date, fromSecond.toInt(), untilSecond.toInt())
                } else {
                    null
                }
            }
            .toList()
    }
}
