package io.github.mislam09.dentontransit.ui.plan

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.planner.Journey
import io.github.mislam09.dentontransit.core.planner.NoJourneyReason
import io.github.mislam09.dentontransit.core.planner.PlanRequest
import io.github.mislam09.dentontransit.core.planner.PlanResult
import io.github.mislam09.dentontransit.core.planner.TimeConstraint
import io.github.mislam09.dentontransit.core.planner.TripPlanner
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.data.db.RecentTripEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

data class PlanState(
    val schedule: Schedule,
    val today: LocalDate,
    val from: Stop?,
    val to: Stop?,
    val date: LocalDate,
    val time: LocalTime,
    val constraint: TimeConstraint,
    val outcome: PlanOutcome,
) {
    val deadline: Instant get() = date.atTime(time).atZone(schedule.time.zone).toInstant()
}

sealed interface PlanOutcome {
    /** At least one end of the trip has not been chosen. */
    data object Incomplete : PlanOutcome

    data object Searching : PlanOutcome

    data class Found(val journeys: List<Journey>, val mayHaveMore: Boolean) : PlanOutcome

    data class NotFound(val reason: NoJourneyReason, val nextDate: LocalDate?) : PlanOutcome
}

/** The choices live in [saved], so they survive the process being killed in the background. */
class PlanViewModel(private val container: AppContainer, private val saved: SavedStateHandle) : ViewModel() {
    private val mutableState = MutableStateFlow<PlanState?>(null)
    val state: StateFlow<PlanState?> = mutableState.asStateFlow()

    private var search: Job? = null

    init {
        viewModelScope.launch {
            container.repository.schedule.filterIsInstance<ScheduleState.Ready>().collect { refresh(it.schedule) }
        }
    }

    fun setFrom(stopId: String) = change(FROM to stopId)

    fun setTo(stopId: String) = change(TO to stopId)

    fun setDate(date: LocalDate) = change(DATE to date.toString())

    fun setTime(time: LocalTime) = change(TIME to time.toString())

    fun setConstraint(constraint: TimeConstraint) = change(CONSTRAINT to constraint.name)

    fun swap() = change(FROM to saved[TO], TO to saved[FROM])

    /** Plans again if a trip on screen has left since, as when the user comes back to the app later. */
    fun dropDeparted() {
        val current = mutableState.value ?: return
        val found = current.outcome as? PlanOutcome.Found ?: return
        val now = container.clock.instant()
        if (found.journeys.any { it.departure < now }) refresh(current.schedule)
    }

    /** Adds the options before the ones shown, or after them when leaving after a time. */
    fun showMore() {
        val current = mutableState.value ?: return
        val found = current.outcome as? PlanOutcome.Found ?: return
        val job = search
        search = viewModelScope.launch {
            job?.join()
            val more = withContext(Dispatchers.Default) {
                val request = requestFor(current) ?: return@withContext emptyList()
                val planner = TripPlanner(current.schedule.timetable())
                val now = container.clock.instant()
                when (request.constraint) {
                    TimeConstraint.ARRIVE_BY -> planner.earlier(request, found.journeys, now)
                    TimeConstraint.DEPART_AFTER -> planner.later(request, found.journeys, now)
                }
            }
            mutableState.update {
                it?.copy(outcome = PlanOutcome.Found(found.journeys + more, mayHaveMore = more.isNotEmpty()))
            }
        }
    }

    private fun change(vararg values: Pair<String, String?>) {
        values.forEach { (key, value) -> saved[key] = value }
        mutableState.value?.let { refresh(it.schedule) }
    }

    private fun localNow(schedule: Schedule): LocalDateTime =
        LocalDateTime.ofInstant(container.clock.instant(), schedule.time.zone).truncatedTo(ChronoUnit.MINUTES)

    /** The next half hour that is at least an hour away, or tomorrow morning when that would be after midnight. */
    private fun defaultArrival(now: LocalDateTime): LocalTime {
        val inAnHour = now.plusHours(1)
        val rounded = inAnHour.plusMinutes((HALF_HOUR - inAnHour.minute % HALF_HOUR) % HALF_HOUR)
        return if (rounded.toLocalDate() == now.toLocalDate()) rounded.toLocalTime() else MORNING_ARRIVAL
    }

    private fun refresh(schedule: Schedule) {
        search?.cancel()
        val now = localNow(schedule)
        val today = now.toLocalDate()
        val constraint = saved.get<String>(CONSTRAINT)?.let(TimeConstraint::valueOf) ?: TimeConstraint.ARRIVE_BY
        // Until the user picks a time, "leave after" means now, also when now has moved on since the last search.
        val time = saved.get<String>(TIME)?.let(LocalTime::parse) ?: when (constraint) {
            TimeConstraint.ARRIVE_BY -> defaultArrival(now)
            TimeConstraint.DEPART_AFTER -> now.toLocalTime()
        }
        val next = PlanState(
            schedule = schedule,
            today = today,
            from = saved.get<String>(FROM)?.let(schedule.stops::get),
            to = saved.get<String>(TO)?.let(schedule.stops::get),
            date = saved.get<String>(DATE)?.let(LocalDate::parse)
                ?: if (time >= now.toLocalTime()) today else today.plusDays(1),
            time = time,
            constraint = constraint,
            outcome = PlanOutcome.Incomplete,
        )
        if (next.from == null || next.to == null) {
            mutableState.value = next
            return
        }
        mutableState.value = next.copy(outcome = PlanOutcome.Searching)
        search = viewModelScope.launch {
            val outcome = withContext(Dispatchers.Default) { plan(next) }
            mutableState.update { it?.copy(outcome = outcome) }
            if (outcome is PlanOutcome.Found) remember(next.from, next.to, next)
        }
    }

    private suspend fun plan(state: PlanState): PlanOutcome {
        val request = requestFor(state) ?: return PlanOutcome.Incomplete
        val planner = TripPlanner(state.schedule.timetable())
        return when (val result = planner.plan(request, container.clock.instant())) {
            is PlanResult.Found -> PlanOutcome.Found(result.journeys, mayHaveMore = true)
            is PlanResult.NotFound -> PlanOutcome.NotFound(result.reason, result.nextDate)
        }
    }

    private suspend fun requestFor(state: PlanState): PlanRequest? {
        val timetable = state.schedule.timetable()
        return PlanRequest(
            origin = timetable.place(state.from?.id ?: return null) ?: return null,
            destination = timetable.place(state.to?.id ?: return null) ?: return null,
            date = state.date,
            time = state.time,
            constraint = state.constraint,
        )
    }

    private suspend fun remember(from: Stop, to: Stop, state: PlanState) {
        val minute = (state.time.toSecondOfDay() / 60).takeIf { state.constraint == TimeConstraint.ARRIVE_BY }
        container.saved.recordTrip(
            RecentTripEntity(from.id, to.id, from.name, to.name, minute, container.clock.millis()),
        )
    }

    companion object {
        const val FROM = "from"
        const val TO = "to"
        const val DATE = "date"
        const val TIME = "time"
        private const val CONSTRAINT = "constraint"
        private const val HALF_HOUR = 30L
        private val MORNING_ARRIVAL = LocalTime.of(9, 30)
    }
}
