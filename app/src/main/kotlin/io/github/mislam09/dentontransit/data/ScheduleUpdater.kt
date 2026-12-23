package io.github.mislam09.dentontransit.data

import android.util.Log
import io.github.mislam09.dentontransit.core.gtfs.GtfsReader
import io.github.mislam09.dentontransit.core.gtfs.InvalidFeedException
import io.github.mislam09.dentontransit.data.db.ScheduleDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

sealed interface UpdateState {
    data object Idle : UpdateState

    data object Checking : UpdateState

    data object Importing : UpdateState

    data class Done(val changed: Boolean) : UpdateState

    /** DCTA has published its next schedule, and the stored one is still the one in force. */
    data class Upcoming(val startsOn: LocalDate) : UpdateState

    data class Failed(val reason: UpdateFailure) : UpdateState
}

enum class UpdateFailure { NO_CONNECTION, SERVER_ERROR, INVALID_FEED, STORAGE }

/** Downloads and imports the feed. A failure at any point leaves the stored schedule as it was. */
class ScheduleUpdater(
    private val source: FeedSource,
    private val dao: ScheduleDao,
    private val downloadDirectory: File,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()

    /** Starts an update unless one is already running. */
    @Synchronized
    fun update() {
        if (mutableState.value is UpdateState.Checking || mutableState.value is UpdateState.Importing) return
        mutableState.value = UpdateState.Checking
        scope.launch { mutableState.value = download() }
    }

    /** Updates when there is no schedule yet, or when the last successful check was long enough ago. */
    suspend fun updateIfDue() {
        val checkedAt = dao.info()?.checkedAt?.let(Instant::ofEpochMilli)
        if (checkedAt == null || Duration.between(checkedAt, clock.instant()).abs() >= CHECK_INTERVAL) update()
    }

    private suspend fun download(): UpdateState = withContext(Dispatchers.IO) {
        val file = File(downloadDirectory, "feed.zip.part")
        try {
            val stored = dao.info()
            val known = stored?.let { FeedValidators(it.etag, it.lastModified) }
            when (val result = source.fetch(known, file)) {
                FetchResult.NotModified -> {
                    dao.markChecked(clock.millis())
                    UpdateState.Done(changed = false)
                }
                is FetchResult.Downloaded -> {
                    mutableState.value = UpdateState.Importing
                    val read = GtfsReader.read(file)
                    if (read.skippedRows.isNotEmpty()) Log.w(TAG, "Skipped rows by table: ${read.skippedRows}")
                    val startsOn = read.feed.info.firstDate
                    val today = clock.instant().atZone(read.feed.info.zone).toLocalDate()
                    if (stored != null && today < startsOn && today <= LocalDate.ofEpochDay(stored.lastDate)) {
                        // The stored validators stay, so the server sends the new schedule again at later checks.
                        dao.markChecked(clock.millis())
                        UpdateState.Upcoming(startsOn)
                    } else {
                        dao.replaceSchedule(read.feed.toRows(result.validators, clock.instant()))
                        UpdateState.Done(changed = true)
                    }
                }
            }
        } catch (e: FeedServerException) {
            failed(UpdateFailure.SERVER_ERROR, e)
        } catch (e: IOException) {
            failed(UpdateFailure.NO_CONNECTION, e)
        } catch (e: InvalidFeedException) {
            failed(UpdateFailure.INVALID_FEED, e)
        } catch (e: android.database.SQLException) {
            failed(UpdateFailure.STORAGE, e)
        } finally {
            file.delete()
        }
    }

    private fun failed(reason: UpdateFailure, cause: Exception): UpdateState {
        Log.w(TAG, "Schedule update failed: $reason", cause)
        return UpdateState.Failed(reason)
    }

    private companion object {
        const val TAG = "ScheduleUpdater"
        val CHECK_INTERVAL: Duration = Duration.ofHours(12)
    }
}
