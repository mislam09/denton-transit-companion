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
    data class Found(val journeys: List<Journey>) : PlanResult

    /** [nextDate] is the next date on which the same request at the same time of day works. */
    data class NotFound(val reason: NoJourneyReason, val nextDate: LocalDate?) : PlanResult
}

sealed interface NoJourneyReason {
    data object SamePlace : NoJourneyReason

    data class OutsideSchedule(val firstDate: LocalDate, val lastDate: LocalDate) : NoJourneyReason

    data object NoServiceThatDay : NoJourneyReason

    /** Service runs, but gets there only at [earliestArrival], after the deadline. */
    data class DeadlineTooEarly(val earliestArrival: Instant) : NoJourneyReason

    data object NoConnection : NoJourneyReason
}

/** Answers planning requests and, when nothing fits, says why and which date to try next. */
class TripPlanner(private val timetable: Timetable) {
    private val planner = ArriveByPlanner(timetable)

    /** [now] keeps journeys that have already left out of the result. */
    fun plan(request: PlanRequest, now: Instant): PlanResult {
        if (request.origin overlaps request.destination) {
            return PlanResult.NotFound(NoJourneyReason.SamePlace, nextDate = null)
        }
        val journeys = journeysOn(request, request.date, now)
        if (journeys.isNotEmpty()) return PlanResult.Found(journeys)
        val nextDate = timetable.calendar.datesFrom(request.date.plusDays(1))
            .firstOrNull { journeysOn(request, it, now).isNotEmpty() }
        return PlanResult.NotFound(reasonFor(request, now), nextDate)
    }

    /** The options just before [current]: the same trip for an earlier arrival. */
    fun earlier(request: PlanRequest, current: List<Journey>, now: Instant): List<Journey> {
        val deadline = current.minOf(Journey::arrival).minusSeconds(1)
        return arriveBy(request, deadline, maxOf(deadline.minus(SEARCH_SPAN), now))
    }

    /** The options just after [current], for a request to leave after a time. */
    fun later(request: PlanRequest, current: List<Journey>, now: Instant): List<Journey> =
        departAfter(request, maxOf(current.maxOf(Journey::departure).plusSeconds(1), now))

    private fun journeysOn(request: PlanRequest, date: LocalDate, now: Instant): List<Journey> {
        if (!timetable.calendar.covers(date)) return emptyList()
        val time = date.atTime(request.time).atZone(timetable.time.zone).toInstant()
        return when (request.constraint) {
            TimeConstraint.ARRIVE_BY -> arriveBy(request, time, maxOf(time.minus(SEARCH_SPAN), now))
            TimeConstraint.DEPART_AFTER -> departAfter(request, maxOf(time, now))
        }
    }

    private fun departAfter(request: PlanRequest, from: Instant): List<Journey> {
        val arrival = earliestArrival(request, from, from.plus(SEARCH_SPAN)) ?: return emptyList()
        return arriveBy(request, arrival, from)
    }

    private fun arriveBy(request: PlanRequest, deadline: Instant, earliestDeparture: Instant): List<Journey> =
        dropMinorAlternatives(planner.plan(request.origin, request.destination, deadline, earliestDeparture))

    /**
     * Whether a journey exists by some deadline can only change from no to yes as the deadline moves later, so
     * bisecting on the deadline gives the earliest arrival without a second, forward search.
     */
    private fun earliestArrival(request: PlanRequest, from: Instant, until: Instant): Instant? {
        fun arrivalBy(deadline: Instant): Instant? =
            planner.plan(request.origin, request.destination, deadline, from).minOfOrNull(Journey::arrival)

        var best = arrivalBy(until) ?: return null
        var impossible = from
        while (Duration.between(impossible, best).seconds > 1) {
            val middle = impossible.plusSeconds(Duration.between(impossible, best).seconds / 2)
            val arrival = arrivalBy(middle)
            if (arrival != null) best = arrival else impossible = middle
        }
        return best
    }

    private fun reasonFor(request: PlanRequest, now: Instant): NoJourneyReason {
        val calendar = timetable.calendar
        if (!calendar.covers(request.date)) {
            return NoJourneyReason.OutsideSchedule(calendar.firstDate, calendar.lastDate)
        }
        if (calendar.activeOn(request.date).isEmpty()) return NoJourneyReason.NoServiceThatDay
        if (request.constraint == TimeConstraint.DEPART_AFTER) return NoJourneyReason.NoConnection
        val deadline = request.date.atTime(request.time).atZone(timetable.time.zone).toInstant()
        val from = maxOf(deadline.minus(SEARCH_SPAN), now)
        val endOfDay = timetable.time.startOfCalendarDay(request.date.plusDays(1))
        if (from >= endOfDay) return NoJourneyReason.NoConnection
        return earliestArrival(request, from, endOfDay)
            ?.let { NoJourneyReason.DeadlineTooEarly(it) }
            ?: NoJourneyReason.NoConnection
    }

    companion object {
        /** A journey that starts longer before the deadline than this is no help for getting to class. */
        val SEARCH_SPAN: Duration = Duration.ofHours(4)

        private val WORTHWHILE_WALK_SAVING = Duration.ofMinutes(3)

        /**
         * The exact Pareto set holds options that save a few steps by leaving much earlier. Keep an option only if,
         * against every later departure already kept, it saves a transfer or at least three minutes of walking.
         */
        internal fun dropMinorAlternatives(journeys: List<Journey>): List<Journey> {
            val kept = ArrayList<Journey>()
            for (journey in journeys.sortedWith(compareByDescending(Journey::departure).thenBy { it.rides.size })) {
                val worthwhile = kept.all { later ->
                    journey.rides.size < later.rides.size ||
                        later.walkSeconds - journey.walkSeconds >= WORTHWHILE_WALK_SAVING.seconds
                }
                if (worthwhile) kept += journey
            }
            return kept
        }
    }
}
