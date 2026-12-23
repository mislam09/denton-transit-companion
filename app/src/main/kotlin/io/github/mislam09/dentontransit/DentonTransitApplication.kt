package io.github.mislam09.dentontransit

import android.app.Application
import io.github.mislam09.dentontransit.data.FeedSource
import io.github.mislam09.dentontransit.data.HttpFeedSource
import io.github.mislam09.dentontransit.data.ScheduleRepository
import io.github.mislam09.dentontransit.data.ScheduleUpdater
import io.github.mislam09.dentontransit.data.db.TransitDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.time.Clock

/** The objects that live as long as the process. Tests build one with their own database, feed and clock. */
class AppContainer(
    val database: TransitDatabase,
    source: FeedSource,
    downloadDirectory: File,
    val clock: Clock,
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    val saved = database.savedDao()
    val repository = ScheduleRepository(database, scope)
    val updater = ScheduleUpdater(source, database.scheduleDao(), downloadDirectory, clock, scope)
}

class DentonTransitApplication : Application() {
    val container by lazy {
        AppContainer(
            database = TransitDatabase.open(this),
            source = HttpFeedSource(FEED_URL),
            downloadDirectory = cacheDir,
            clock = Clock.systemUTC(),
        )
    }

    private companion object {
        const val FEED_URL = "https://gtfs.remix.com/dcta_denton_tx_us.zip"
    }
}
