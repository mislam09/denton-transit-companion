package io.github.mislam09.dentontransit.core.planner

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

enum class TimeConstraint { ARRIVE_BY, DEPART_AFTER }

data class PlanRequest(
    val origin: Place,
    val destination: Place,
    val date: LocalDate,
    val time: LocalTime,
    val constraint: TimeConstraint = TimeConstraint.ARRIVE_BY,
)

sealed interface PlanResult {
    /**
     * [journeys] are in the order to show them: latest departure first for a deadline, else earliest arrival first.
     * [farFromTime] means that nothing fits within [TripPlanner.SEARCH_SPAN] of the requested time, and that these are
     * the nearest options that day. [continueAt] is where [TripPlanner.more] finds further options, or null.
     */
    data class Found(val journeys: List<Journey>, val farFromTime: Boolean, val continueAt: Instant?) : PlanResult

    /** [nextDate] is the next date on which the same request at the same time of day works. */
    data class NotFound(val reason: NoJourneyReason, val nextDate: LocalDate?) : PlanResult
}

sealed interface NoJourneyReason {
    data object SamePlace : NoJourneyReason

    data class OutsideSchedule(val firstDate: LocalDate, val lastDate: LocalDate) : NoJourneyReason

    data object NoServiceThatDay : NoJourneyReason

    /** Service runs, but gets there only at [earliestArrival], after the deadline. */
    data class DeadlineTooEarly(val earliestArrival: Instant) : NoJourneyReason

    /** Service runs, but the last trip that would do leaves at [departure], which is too early or already past. */
    data class LastTripLeft(val departure: Instant) : NoJourneyReason

    /** Nothing connects the two places on the whole day. */
    data object NoConnection : NoJourneyReason
}

/** Answers planning requests and, when nothing fits, says why and which date to try next. */
class TripPlanner(private val timetable: Timetable) {
    private val planner = ArriveByPlanner(timetable)
    private val leaveAfter = LeaveAfterPlanner(planner)

    /** [now] keeps journeys that have already left out of the result. */
    fun plan(request: PlanRequest, now: Instant): PlanResult {
        if (request.origin overlaps request.destination) {
            return PlanResult.NotFound(NoJourneyReason.SamePlace, nextDate = null)
        }
        val calendar = timetable.calendar
        if (calendar.covers(request.date)) {
            val search = Search(request, now)
            val near = search.near(search.time)
            val journeys = near.ifEmpty { search.wholeDay(search.time) }
            if (journeys.isNotEmpty()) {
                val next = search.nextNew(search.continuation(journeys), journeys)
                return PlanResult.Found(journeys, farFromTime = near.isEmpty(), continueAt = next?.at)
            }
        }
        val nextDate = calendar.datesFrom(request.date.plusDays(1)).firstOrNull { date ->
            Search(request.copy(date = date), now).run { wholeDay(time) }.isNotEmpty()
        }
        return PlanResult.NotFound(reasonFor(request, now), nextDate)
    }

    /** Adds the options just before the ones in [found] for a deadline, or just after them when leaving after a time. */
    fun more(request: PlanRequest, found: PlanResult.Found, now: Instant): PlanResult.Found {
        val search = Search(request, now)
        var journeys = found.journeys
        var next = search.nextNew(found.continueAt, journeys)
        while (next != null && journeys.size < found.journeys.size + MORE_OPTIONS) {
            journeys = journeys + next.journeys
            next = search.nextNew(search.continuation(next.options), journeys)
        }
        return found.copy(journeys = journeys.sortedWith(search.order), continueAt = next?.at)
    }

    private fun reasonFor(request: PlanRequest, now: Instant): NoJourneyReason {
        val calendar = timetable.calendar
        if (!calendar.covers(request.date)) {
            return NoJourneyReason.OutsideSchedule(calendar.firstDate, calendar.lastDate)
        }
        if (calendar.activeOn(request.date).isEmpty()) return NoJourneyReason.NoServiceThatDay
        val search = Search(request, now)
        val laterArrival = if (request.constraint == TimeConstraint.ARRIVE_BY) search.earliestArrival() else null
        return laterArrival?.let(NoJourneyReason::DeadlineTooEarly)
            ?: search.lastDeparture()?.let(NoJourneyReason::LastTripLeft)
            ?: NoJourneyReason.NoConnection
    }

    /** What there is at [at]: all its [options], and those [journeys] of them that are not on screen yet. */
    private class Step(val at: Instant, val options: List<Journey>, val journeys: List<Journey>)

    /**
     * One request on its date. The functions take the time to search at, a deadline or a time to leave, because it
     * moves away from the requested [time] as the user asks for more.
     */
    private inner class Search(private val request: PlanRequest, private val now: Instant) {
        private val clock = timetable.time
        private val byDeadline = request.constraint == TimeConstraint.ARRIVE_BY
        val time: Instant = request.date.atTime(request.time).atZone(clock.zone).toInstant()

        // The day includes the evening before a deadline in the small hours, and trips that end after midnight.
        private val dayStart = clock.startOfCalendarDay(
            if (byDeadline) clock.dateOf(time.minus(SEARCH_SPAN)) else request.date,
        )
        private val dayEnd = clock.startOfCalendarDay(request.date.plusDays(1)).plus(SEARCH_SPAN)

        val order: Comparator<Journey> =
            if (byDeadline) {
                compareByDescending(Journey::departure).thenBy { it.rides.size }
            } else {
                compareBy(Journey::arrival).thenByDescending(Journey::departure).thenBy { it.rides.size }
            }

        /** The options within [SEARCH_SPAN]. Once the user has seen a [walk], only rides that are easier than it. */
        fun near(at: Instant, walk: Journey? = null): List<Journey> =
            if (byDeadline) {
                arriveBy(at, maxOf(at.minus(SEARCH_SPAN), dayStart), walk)
            } else {
                departAfter(at, minOf(maxOf(at, now).plus(SEARCH_SPAN), dayEnd), walk)
            }

        fun wholeDay(at: Instant, walk: Journey? = null): List<Journey> =
            if (byDeadline) arriveBy(at, dayStart, walk) else departAfter(at, dayEnd, walk)

        private fun arriveBy(deadline: Instant, from: Instant, walk: Journey?): List<Journey> =
            planner.plan(request.origin, request.destination, deadline, maxOf(from, now))
                .filter { walk == null || it.isEasierThan(walk) }
                .let(::dropMinorAlternatives)

        private fun departAfter(from: Instant, until: Instant, walk: Journey?): List<Journey> =
            leaveAfter.plan(request.origin, request.destination, maxOf(from, now), until, walk)

        /**
         * The next time worth searching at. The options only change once one of them is out of reach. A walk is there
         * at any time, so after one the search goes on at the same time, for rides that are easier.
         */
        fun continuation(options: List<Journey>): Instant? {
            val step = if (options.any { it.rides.isEmpty() }) 0L else 1L
            return if (byDeadline) {
                options.maxOfOrNull(Journey::arrival)?.minusSeconds(step)
            } else {
                options.minOfOrNull(Journey::departure)?.plusSeconds(step)
            }
        }

        /** Searches from [from] on until there is a journey that is not among [shown] in much the same form. */
        fun nextNew(from: Instant?, shown: List<Journey>): Step? {
            val known = shown.mapTo(HashSet(), Journey::effort)
            val walk = shown.firstOrNull { it.rides.isEmpty() }
            var at = from ?: return null
            while (true) {
                val options = near(at, walk).ifEmpty { wholeDay(at, walk) }
                val new = options.filter { it.effort !in known && shown.none(it::isVariantOf) }
                if (new.isNotEmpty()) return Step(at, options, new)
                at = continuation(options) ?: return null
            }
        }

        /** The first arrival of the day that can still be reached, whatever the requested time. */
        fun earliestArrival(): Instant? =
            leaveAfter.earliestArrival(request.origin, request.destination, maxOf(dayStart, now), dayEnd)

        /** The last departure of the day that would do, also if it is in the past. */
        fun lastDeparture(): Instant? = planner
            .search(request.origin, request.destination, if (byDeadline) time else dayEnd, dayStart)
            .maxOfOrNull(Journey::departure)
    }

    companion object {
        /** How far from the requested time to look first. A trip further away is offered only when there is no other. */
        val SEARCH_SPAN: Duration = Duration.ofHours(4)

        private const val MORE_OPTIONS = 3
    }
}
