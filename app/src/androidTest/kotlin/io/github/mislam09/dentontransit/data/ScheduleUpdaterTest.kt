package io.github.mislam09.dentontransit.data

import io.github.mislam09.dentontransit.SnapshotSource
import io.github.mislam09.dentontransit.appContext
import io.github.mislam09.dentontransit.central
import io.github.mislam09.dentontransit.closeAfter
import io.github.mislam09.dentontransit.inMemoryDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ScheduleUpdaterTest {
    private class MovableClock(var now: Instant) : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
    }

    private val database = inMemoryDatabase()
    private val dao = database.scheduleDao()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val clock = MovableClock(central("2026-12-23T12:00"))
    private val folder = File(appContext.cacheDir, "updater-test").apply { mkdirs() }
    private val requests = mutableListOf<FeedValidators?>()
    private var source: FeedSource = SnapshotSource()
    private val updater = ScheduleUpdater(
        { known, destination ->
            requests += known
            source.fetch(known, destination)
        },
        dao, folder, clock, scope,
    )

    @After
    fun close() {
        database.closeAfter(scope)
        folder.deleteRecursively()
    }

    private suspend fun update(): UpdateState {
        updater.update()
        return withTimeout(30_000) { updater.state.first { it is UpdateState.Done || it is UpdateState.Failed } }
    }

    @Test
    fun theFirstUpdateImportsAndTheNextOneAsksForChanges() = runBlocking {
        assertEquals(UpdateState.Done(changed = true), update())
        clock.now += Duration.ofHours(13)
        source = FeedSource { _, _ -> FetchResult.NotModified }
        assertEquals(UpdateState.Done(changed = false), update())

        assertEquals(listOf(null, FeedValidators("\"snapshot\"", null)), requests)
        val info = dao.info()!!
        assertEquals(central("2026-12-23T12:00").toEpochMilli(), info.importedAt)
        assertEquals(clock.millis(), info.checkedAt)
    }

    @Test
    fun aRequestMadeTheMomentAnUpdateFailsIsNotLost() = runBlocking {
        source = FeedSource { _, _ -> throw IOException("no route to host") }
        // Unconfined, so that this runs inside the updater's own report of the failure, as a reconnect might.
        val retry = launch(Dispatchers.Unconfined) {
            updater.state.first { it is UpdateState.Failed }
            source = SnapshotSource()
            updater.update()
        }
        updater.update()
        withTimeout(30_000) { updater.state.first { it == UpdateState.Done(changed = true) } }
        retry.join()
    }

    @Test
    fun everyKindOfFailureKeepsTheScheduleAndNamesTheCause() = runBlocking {
        update()
        val before = dao.info()
        val failures = mapOf<FeedSource, UpdateFailure>(
            FeedSource { _, _ -> throw IOException("offline") } to UpdateFailure.NO_CONNECTION,
            FeedSource { _, _ -> throw FeedServerException(503) } to UpdateFailure.SERVER_ERROR,
            FeedSource { _, file ->
                file.writeText("<html>Sign in to Wi-Fi</html>")
                FetchResult.Downloaded(FeedValidators("\"portal\"", null))
            } to UpdateFailure.INVALID_FEED,
        )
        for ((failing, reason) in failures) {
            source = failing
            assertEquals(UpdateState.Failed(reason), update())
            assertEquals(before, dao.info())
            assertEquals(1845, dao.trips().size)
        }
        assertFalse(folder.list().orEmpty().any(), "partial downloads must not pile up")
    }

    @Test
    fun aCheckIsDueOnlyAfterHalfADayOrWhenNothingIsStored() = runBlocking {
        assertNull(dao.info())
        updater.updateIfDue()
        withTimeout(30_000) { updater.state.first { it is UpdateState.Done } }
        clock.now += Duration.ofHours(11)
        updater.updateIfDue()
        assertEquals(1, requests.size)
        clock.now += Duration.ofHours(1)
        updater.updateIfDue()
        withTimeout(30_000) { updater.state.first { it is UpdateState.Done } }
        assertEquals(2, requests.size)
    }
}
