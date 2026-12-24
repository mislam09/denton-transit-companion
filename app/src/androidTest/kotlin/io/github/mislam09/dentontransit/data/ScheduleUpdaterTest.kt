package io.github.mislam09.dentontransit.data

import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.MovableClock
import io.github.mislam09.dentontransit.SnapshotSource
import io.github.mislam09.dentontransit.appContext
import io.github.mislam09.dentontransit.central
import io.github.mislam09.dentontransit.closeAfter
import io.github.mislam09.dentontransit.inMemoryDatabase
import io.github.mislam09.dentontransit.ready
import io.github.mislam09.dentontransit.snapshotFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import java.io.File
import java.io.IOException
import java.nio.file.FileSystemException
import java.time.Duration
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ScheduleUpdaterTest {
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
        return withTimeout(30_000) { updater.state.first { it !is UpdateState.Checking && it !is UpdateState.Importing } }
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
            FeedSource { _, file -> throw FileSystemException(file.path) } to UpdateFailure.STORAGE,
        )
        for ((failing, reason) in failures) {
            source = failing
            assertEquals(UpdateState.Failed(reason), update())
            assertEquals(before, dao.info())
            assertEquals(1845, dao.trips().size)
        }
        assertFalse(folder.list().orEmpty().any(), "partial downloads must not pile up")
    }

    /** Stores an autumn schedule, then downloads the published one on the evening before it starts. */
    private suspend fun downloadTheNextScheduleEarly() {
        val autumn = snapshotFeed.info.copy(firstDate = LocalDate.of(2026, 8, 24), lastDate = LocalDate.of(2026, 12, 13))
        dao.replaceSchedule(snapshotFeed.copy(info = autumn).toRows(autumnValidators, central("2026-08-20T12:00")))
        clock.now = central("2026-12-13T23:30")
        assertEquals(UpdateState.Done(changed = false), update())
        assertEquals(LocalDate.of(2026, 12, 13).toEpochDay(), dao.info()?.lastDate)
        assertEquals(LocalDate.of(2026, 12, 14).toEpochDay(), dao.next()?.startsOn)
        assertEquals(clock.millis(), dao.info()?.checkedAt)
    }

    private val autumnValidators = FeedValidators("\"autumn\"", null)
    private val snapshotValidators = FeedValidators("\"snapshot\"", null)

    @Test
    fun theNextScheduleTakesOverOnItsFirstDayWithoutAConnection() = runBlocking {
        downloadTheNextScheduleEarly()
        source = FeedSource { _, _ -> throw IOException("offline") }
        updater.updateIfDue()
        assertEquals(1, requests.size, "nothing is due before midnight")

        clock.now = central("2026-12-14T00:30")
        updater.updateIfDue()
        withTimeout(30_000) { updater.state.first { it == UpdateState.Done(changed = true) } }
        val info = dao.info()!!
        assertEquals(LocalDate.of(2027, 3, 7).toEpochDay(), info.lastDate)
        assertEquals("\"snapshot\"", info.etag)
        assertEquals(central("2026-12-13T23:30").toEpochMilli(), info.checkedAt, "the server was last heard from then")
        assertNull(dao.next())
        assertFalse(folder.list().orEmpty().any(), "the file is not needed any more")
    }

    @Test
    fun theNextScheduleTakesOverAtMidnightWhileTheAppIsOpen() = runBlocking {
        downloadTheNextScheduleEarly()
        val container = AppContainer(database, { _, _ -> throw IOException("offline") }, folder, clock, scope)
        clock.now = central("2026-12-13T23:59:59.900") // Read again every 100 ms until the test moves it.
        scope.launch { container.keepScheduleCurrent(connections = emptyFlow()) }
        container.repository.ready()
        delay(500)
        assertEquals(UpdateState.Idle, container.updater.state.value, "nothing is due before midnight")

        clock.now = central("2026-12-14T00:00")
        withTimeout(30_000) { container.updater.state.first { it == UpdateState.Done(changed = true) } }
        assertEquals(LocalDate.of(2027, 3, 7).toEpochDay(), dao.info()?.lastDate)
    }

    @Test
    fun aScheduleThatHasNotStartedItselfIsNotKeptInPlaceOfAnother() = runBlocking {
        val late = snapshotFeed.info.copy(firstDate = LocalDate.of(2027, 1, 11))
        dao.replaceSchedule(snapshotFeed.copy(info = late).toRows(autumnValidators, central("2026-12-01T12:00")))
        clock.now = central("2026-12-13T12:00")
        assertEquals(UpdateState.Done(changed = true), update())
        assertEquals(LocalDate.of(2026, 12, 14).toEpochDay(), dao.info()?.firstDate)
        assertNull(dao.next())
    }

    @Test
    fun theNextScheduleIsDownloadedOnce() = runBlocking {
        downloadTheNextScheduleEarly()
        source = FeedSource { _, _ -> FetchResult.NotModified }
        assertEquals(UpdateState.Done(changed = false), update())
        assertEquals(listOf<FeedValidators?>(autumnValidators, snapshotValidators), requests)
        assertEquals(LocalDate.of(2026, 12, 14).toEpochDay(), dao.next()?.startsOn)
    }

    @Test
    fun aNextScheduleThatWasDamagedOnThePhoneIsFetchedAgain() = runBlocking {
        downloadTheNextScheduleEarly()
        folder.listFiles()!!.single().writeText("damaged")
        clock.now = central("2026-12-14T00:30")
        assertEquals(UpdateState.Done(changed = true), update())
        assertEquals(listOf<FeedValidators?>(autumnValidators, autumnValidators), requests)
        assertEquals(LocalDate.of(2027, 3, 7).toEpochDay(), dao.info()?.lastDate)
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
