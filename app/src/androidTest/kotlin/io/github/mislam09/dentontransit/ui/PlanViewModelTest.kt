package io.github.mislam09.dentontransit.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.MovableClock
import io.github.mislam09.dentontransit.SnapshotSource
import io.github.mislam09.dentontransit.appContext
import io.github.mislam09.dentontransit.central
import io.github.mislam09.dentontransit.closeAfter
import io.github.mislam09.dentontransit.core.planner.Journey
import io.github.mislam09.dentontransit.core.planner.TimeConstraint
import io.github.mislam09.dentontransit.data.db.RecentTripEntity
import io.github.mislam09.dentontransit.inMemoryDatabase
import io.github.mislam09.dentontransit.ui.plan.PlanState
import io.github.mislam09.dentontransit.ui.plan.PlanViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlanViewModelTest {
    private val clock = MovableClock(central("2026-12-23T13:03"))
    private val container = AppContainer(inMemoryDatabase(), SnapshotSource(), appContext.cacheDir, clock)

    private val viewModel by lazy { PlanViewModel(container, SavedStateHandle()) }

    @After
    fun close() = container.database.closeAfter(viewModel.viewModelScope, container.scope)

    private suspend fun await(condition: (PlanState) -> Boolean): PlanState =
        withTimeout(30_000) { viewModel.state.filterNotNull().first(condition) }

    @Test
    fun leavingNowStaysNowWhileTheStopsAreBeingChosen() = runBlocking(Dispatchers.Main) {
        container.updater.update()
        await { true }

        viewModel.setConstraint(TimeConstraint.DEPART_AFTER)
        clock.now = central("2026-12-23T13:05")
        viewModel.setFrom("4216846")
        viewModel.setTo("839387")

        val planned = await { it.found != null }
        assertEquals(LocalDate.of(2026, 12, 23), planned.date)
        assertEquals(LocalTime.of(13, 5), planned.time)

        viewModel.setConstraint(TimeConstraint.ARRIVE_BY)
        assertEquals(LocalTime.of(14, 30), await { it.constraint == TimeConstraint.ARRIVE_BY }.time)
    }

    @Test
    fun aLateDeadlineFindsTheLastTripAndMoreAddsTheOnesBefore() = runBlocking(Dispatchers.Main) {
        clock.now = central("2027-01-16T09:00")
        container.updater.update()
        await { true }
        viewModel.setFrom(stopNamed("NB Cardinal @ McKinney"))
        viewModel.setTo(stopNamed("NCTC Campus"))
        viewModel.setTime(LocalTime.of(23, 0))

        val evening = await { it.time == LocalTime.of(23, 0) && it.found != null }.found!!
        assertTrue(evening.farFromTime)
        assertEquals(central("2027-01-16T18:19"), evening.journeys.first().departure.truncatedTo(ChronoUnit.MINUTES))

        viewModel.showMore()
        viewModel.showMore() // a second tap while the first is being answered
        val more = await { it.found!!.journeys.size > evening.journeys.size }.found!!
        assertEquals(more.journeys.sortedByDescending(Journey::departure), more.journeys)
        assertEquals(evening.journeys.first(), more.journeys.first())
    }

    @Test
    fun onlyAChosenTimeReplacesTheStoredClassTime() = runBlocking(Dispatchers.Main) {
        val (main, discoveryPark) = "4216846" to "839387"
        suspend fun trip() = container.saved.recentTrip(main, discoveryPark)
        suspend fun storedAfter(moment: Instant) =
            withTimeout(30_000) { container.saved.observeTrips(1).first { it.single().lastUsedAt == moment.toEpochMilli() } }
        container.saved.recordTrip(
            RecentTripEntity(main, discoveryPark, "UNT Transfer", "Discovery Park", arriveByMinute = 600, lastUsedAt = 1),
        )
        container.updater.update()
        await { true }
        viewModel.setFrom(main)
        viewModel.setTo(discoveryPark)
        assertEquals(LocalTime.of(14, 30), await { it.found != null }.time)
        storedAfter(clock.now)
        assertEquals(600, trip()?.arriveByMinute)

        clock.now = central("2026-12-23T13:04")
        viewModel.setTime(LocalTime.of(15, 0))
        storedAfter(clock.now)
        assertEquals(900, trip()?.arriveByMinute)
    }

    private fun stopNamed(name: String) = viewModel.state.value!!.schedule.stops.values.single { it.name == name }.id

    @Test
    fun aChosenTimeThatHasPassedMeansTomorrow() = runBlocking(Dispatchers.Main) {
        container.updater.update()
        await { true }
        viewModel.setTime(LocalTime.of(9, 30))
        assertEquals(LocalDate.of(2026, 12, 24), await { it.time == LocalTime.of(9, 30) }.date)
    }
}
