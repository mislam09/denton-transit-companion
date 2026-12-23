package io.github.mislam09.dentontransit.data

import io.github.mislam09.dentontransit.data.db.RecentTripEntity
import io.github.mislam09.dentontransit.inMemoryDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import kotlin.test.Test
import kotlin.test.assertEquals

class SavedDaoTest {
    private val database = inMemoryDatabase()
    private val dao = database.savedDao()

    @After
    fun close() = database.close()

    @Test
    fun starredRoutesComeFirstThenTheMostOpened() = runBlocking {
        listOf("R3", "R6", "R6", "DP141", "R6", "R3").forEachIndexed { at, id -> dao.countRouteOpen(id, id, at.toLong()) }
        dao.setRoutePinned("DP141", true)
        assertEquals(listOf("DP141" to 1, "R6" to 3, "R3" to 2), dao.observeRoutes().first().map { it.routeId to it.opens })
        dao.countRouteOpen("DP141", "DP141", 9)
        assertEquals(true, dao.observeRoutes().first().first().pinned, "opening a starred route keeps its star")
    }

    @Test
    fun aRepeatedTripMovesUpAndKeepsItsClassTime() = runBlocking {
        fun trip(to: String, arriveBy: Int?, at: Long) = RecentTripEntity("main", to, "Main", to, arriveBy, at)
        dao.recordTrip(trip("dp", arriveBy = 570, at = 1))
        dao.recordTrip(trip("ddtc", arriveBy = null, at = 2))
        dao.recordTrip(trip("dp", arriveBy = null, at = 3))
        assertEquals(
            listOf("dp" to 570, "ddtc" to null), dao.observeTrips(5).first().map { it.toStopId to it.arriveByMinute },
        )
    }
}
