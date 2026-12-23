package io.github.mislam09.dentontransit.core.schedule

import io.github.mislam09.dentontransit.core.gtfs.Service
import java.time.LocalDate

/** Answers which services run on a date, within the dates the feed covers. */
class ServiceCalendar(services: Collection<Service>, val firstDate: LocalDate, val lastDate: LocalDate) {
    private val services = services.associateBy(Service::id)

    fun covers(date: LocalDate): Boolean = date in firstDate..lastDate

    fun activeOn(date: LocalDate): Set<String> =
        if (covers(date)) {
            services.values.filter { it.runsOn(date) }.mapTo(LinkedHashSet(), Service::id)
        } else {
            emptySet()
        }

    /** The first date from [from] on when any of [serviceIds] runs, or null when none does before the feed ends. */
    fun nextServiceDate(serviceIds: Collection<String>, from: LocalDate): LocalDate? {
        val candidates = serviceIds.mapNotNull(services::get)
        return datesFrom(from).firstOrNull { date -> candidates.any { it.runsOn(date) } }
    }

    fun datesFrom(from: LocalDate): Sequence<LocalDate> =
        generateSequence(maxOf(from, firstDate)) { it.plusDays(1) }.takeWhile { it <= lastDate }
}
