package io.github.mislam09.dentontransit

import android.content.Context
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.GtfsReader
import io.github.mislam09.dentontransit.data.FeedSource
import io.github.mislam09.dentontransit.data.FeedValidators
import io.github.mislam09.dentontransit.data.FetchResult
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.data.ScheduleRepository
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.data.db.TransitDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

private const val SNAPSHOT = "dcta-gtfs-2026-12-17.zip"

val CENTRAL: ZoneId = ZoneId.of("America/Chicago")

fun central(text: String): Instant = LocalDateTime.parse(text).atZone(CENTRAL).toInstant()

fun clockAt(text: String): Clock = Clock.fixed(central(text), CENTRAL)

class MovableClock(var now: Instant) : Clock() {
    override fun instant() = now
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
}

val appContext: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

fun inMemoryDatabase(): TransitDatabase =
    Room.inMemoryDatabaseBuilder(appContext, TransitDatabase::class.java).build()

/** Stops the work in [scopes] before closing. A query that is still running on a closed database ends the process. */
fun TransitDatabase.closeAfter(vararg scopes: CoroutineScope) {
    runBlocking { scopes.forEach { it.coroutineContext.job.cancelAndJoin() } }
    close()
}

/** Serves the published DCTA schedule of 17 December 2026 without the network. */
class SnapshotSource : FeedSource {
    override suspend fun fetch(known: FeedValidators?, destination: File): FetchResult {
        InstrumentationRegistry.getInstrumentation().context.assets.open(SNAPSHOT).use { input ->
            destination.outputStream().use(input::copyTo)
        }
        return FetchResult.Downloaded(FeedValidators("\"snapshot\"", null))
    }
}

val snapshotFeed: GtfsFeed by lazy {
    val file = File.createTempFile("snapshot", ".zip", appContext.cacheDir)
    try {
        InstrumentationRegistry.getInstrumentation().context.assets.open(SNAPSHOT).use { input ->
            file.outputStream().use(input::copyTo)
        }
        GtfsReader.read(file).feed
    } finally {
        file.delete()
    }
}

suspend fun ScheduleRepository.ready(): Schedule =
    schedule.filterIsInstance<ScheduleState.Ready>().first().schedule
