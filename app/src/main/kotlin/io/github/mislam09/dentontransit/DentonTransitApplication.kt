package io.github.mislam09.dentontransit

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import io.github.mislam09.dentontransit.data.FeedSource
import io.github.mislam09.dentontransit.data.HttpFeedSource
import io.github.mislam09.dentontransit.data.ScheduleRepository
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.data.ScheduleUpdater
import io.github.mislam09.dentontransit.data.db.TransitDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

    /** Fetches the first schedule as soon as there is a connection, without the user having to retry. */
    fun downloadWhenOnline() {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        connectivity.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    container.scope.launch {
                        val stored = container.repository.schedule.first { it != ScheduleState.Loading }
                        if (stored == ScheduleState.Missing) container.updater.update()
                    }
                }
            },
        )
    }

    companion object {
        const val FEED_URL = "https://gtfs.remix.com/dcta_denton_tx_us.zip"
    }
}
