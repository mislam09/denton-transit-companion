package io.github.mislam09.dentontransit.ui.stop

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.data.Departure
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.data.db.RouteEntity
import io.github.mislam09.dentontransit.data.db.SavedStopEntity
import io.github.mislam09.dentontransit.ui.common.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

sealed interface StopState {
    data object NotInSchedule : StopState

    data class Ready(
        val stop: Stop,
        val station: Stop?,
        val routes: List<RouteEntity>,
        val isSaved: Boolean,
        val today: LocalDate,
        val date: LocalDate,
        val available: ClosedRange<LocalDate>,
        val departures: List<Departure>,
        /** Set only when there are no departures on [date]. */
        val nextServiceDate: LocalDate?,
    ) : StopState
}

class StopViewModel(private val container: AppContainer, private val stopId: String) : ViewModel() {
    private val repository = container.repository

    /** Null follows the current day. */
    private val chosenDate = MutableStateFlow<LocalDate?>(null)

    val state: StateFlow<StopState?> = combine(
        repository.schedule.filterIsInstance<ScheduleState.Ready>(),
        container.saved.observeStops(),
        chosenDate,
        container.clock.minutes(),
    ) { ready, saved, date, now -> build(ready.schedule, saved.any { it.stopId == stopId }, date, now) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setDate(date: LocalDate) {
        chosenDate.value = date
    }

    fun toggleSaved() {
        val current = state.value as? StopState.Ready ?: return
        viewModelScope.launch {
            if (current.isSaved) {
                container.saved.removeStop(stopId)
            } else {
                container.saved.saveStop(SavedStopEntity(stopId, current.stop.name, container.clock.millis()))
            }
        }
    }

    private suspend fun build(schedule: Schedule, isSaved: Boolean, chosen: LocalDate?, now: Instant): StopState {
        val stop = schedule.stops[stopId] ?: return StopState.NotInSchedule
        val today = schedule.time.dateOf(now)
        val date = chosen ?: today
        val platforms = schedule.platformIds(stopId)
        val from = maxOf(schedule.time.startOfCalendarDay(date), if (date == today) now else Instant.MIN)
        var until = schedule.time.startOfCalendarDay(date.plusDays(1))
        // Late in the evening the next bus may leave after midnight, which is still tonight to a rider.
        if (date == today) until = until.plus(AFTER_MIDNIGHT)
        val departures = repository.departures(schedule, platforms, from, until)
        return StopState.Ready(
            stop = stop,
            station = schedule.station(stop),
            routes = schedule.routesByStop[stopId].orEmpty(),
            isSaved = isSaved,
            today = today,
            date = date,
            available = schedule.calendar.firstDate..schedule.calendar.lastDate,
            departures = departures,
            nextServiceDate = if (departures.isEmpty()) {
                repository.nextServiceDate(schedule, platforms, date.plusDays(1))
            } else {
                null
            },
        )
    }

    private companion object {
        val AFTER_MIDNIGHT: Duration = Duration.ofHours(3)
    }
}
