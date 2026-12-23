package io.github.mislam09.dentontransit.ui.route

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.data.RouteDirection
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.data.db.RouteEntity
import io.github.mislam09.dentontransit.ui.common.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate

sealed interface RouteState {
    data object NotInSchedule : RouteState

    data class Ready(
        val route: RouteEntity,
        val isPinned: Boolean,
        val now: Instant,
        val today: LocalDate,
        val date: LocalDate,
        val available: ClosedRange<LocalDate>,
        val directions: List<RouteDirection>,
        /** Set only when the route does not run on [date]. */
        val nextServiceDate: LocalDate?,
    ) : RouteState
}

class RouteViewModel(private val container: AppContainer, private val routeId: String) : ViewModel() {
    private val repository = container.repository
    private val schedule = repository.schedule.filterIsInstance<ScheduleState.Ready>().map { it.schedule }
    private val chosenDate = MutableStateFlow<LocalDate?>(null)

    val state: StateFlow<RouteState?> = combine(
        schedule,
        container.saved.observeRoutes().map { uses -> uses.any { it.routeId == routeId && it.pinned } },
        chosenDate,
        container.clock.minutes(),
        ::build,
    )
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            val route = schedule.first().routes[routeId] ?: return@launch
            container.saved.countRouteOpen(routeId, route.code, container.clock.millis())
        }
    }

    fun setDate(date: LocalDate) {
        chosenDate.value = date
    }

    fun togglePinned() {
        val current = state.value as? RouteState.Ready ?: return
        viewModelScope.launch { container.saved.setRoutePinned(routeId, !current.isPinned) }
    }

    private suspend fun build(schedule: Schedule, isPinned: Boolean, chosen: LocalDate?, now: Instant): RouteState {
        val route = schedule.routes[routeId] ?: return RouteState.NotInSchedule
        val today = schedule.time.dateOf(now)
        val date = chosen ?: today
        val directions = repository.directions(schedule, routeId, date)
        return RouteState.Ready(
            route = route,
            isPinned = isPinned,
            now = now,
            today = today,
            date = date,
            available = schedule.calendar.firstDate..schedule.calendar.lastDate,
            directions = directions,
            nextServiceDate = if (directions.isEmpty()) {
                repository.nextServiceDateOfRoute(schedule, routeId, date.plusDays(1))
            } else {
                null
            },
        )
    }
}
