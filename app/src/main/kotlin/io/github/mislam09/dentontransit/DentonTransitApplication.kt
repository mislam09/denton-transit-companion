package io.github.mislam09.dentontransit

import android.app.Application
import io.github.mislam09.dentontransit.data.FeedSource
import io.github.mislam09.dentontransit.data.HttpFeedSource
import io.github.mislam09.dentontransit.data.ScheduleRepository
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.data.ScheduleUpdater
import io.github.mislam09.dentontransit.data.db.TransitDatabase
import io.github.mislam09.dentontransit.ui.common.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.merge
import java.io.File
import java.time.Clock

/** The objects that live as long as the process. Tests build one with their own database, feed and clock. */
class AppContainer(
    val database: TransitDatabase,
    source: FeedSource,
    feedDirectory: File,
    val clock: Clock,
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    val saved = database.savedDao()
    val repository = ScheduleRepository(database, scope)
    val updater = ScheduleUpdater(source, database.scheduleDao(), feedDirectory, clock, scope)

    /**
     * Runs until it is cancelled, and updates when that is due: at the start, on a new connection, because a check that
     * failed offline is still due, and when the date changes, because the next schedule may start then.
     */
    suspend fun keepScheduleCurrent(connections: Flow<Unit>) {
        // The date is DCTA's, so there is none until a schedule has given the time zone.
        val today = combine(repository.schedule, clock.minutes()) { state, now ->
            (state as? ScheduleState.Ready)?.schedule?.time?.dateOf(now)
        }.distinctUntilChanged()
        merge(today, connections).collect { updater.updateIfDue() }
    }
}

class DentonTransitApplication : Application() {
    val container by lazy {
        AppContainer(
            database = TransitDatabase.open(this),
            source = HttpFeedSource(FEED_URL),
            feedDirectory = filesDir,
            clock = Clock.systemUTC(),
        )
    }

    private companion object {
        const val FEED_URL = "https://gtfs.remix.com/dcta_denton_tx_us.zip"
    }
}
