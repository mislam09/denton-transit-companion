package io.github.mislam09.dentontransit.data

import android.database.SQLException
import android.util.Log
import io.github.mislam09.dentontransit.core.gtfs.GtfsReader
import io.github.mislam09.dentontransit.core.gtfs.InvalidFeedException
import io.github.mislam09.dentontransit.data.db.NextScheduleEntity
import io.github.mislam09.dentontransit.data.db.ScheduleDao
import io.github.mislam09.dentontransit.data.db.ScheduleInfoEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

sealed interface UpdateState {
    data object Idle : UpdateState

    data object Checking : UpdateState

    data object Importing : UpdateState

    data class Done(val changed: Boolean) : UpdateState

    data class Failed(val reason: UpdateFailure) : UpdateState
}

enum class UpdateFailure { NO_CONNECTION, SERVER_ERROR, INVALID_FEED, STORAGE }

/**
 * Keeps the stored schedule up to date. A failure at any point leaves it as it was.
 *
 * DCTA can publish a schedule before it starts. Such a feed is kept in [directory] while the stored schedule is still in
 * force, and takes over on its first day, with or without a connection.
 */
class ScheduleUpdater(
    private val source: FeedSource,
    private val dao: ScheduleDao,
    private val directory: File,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()

    private val nextFile = File(directory, "next-schedule.zip")

    /** Starts an update unless one is already running. */
    @Synchronized
    fun update() {
        if (mutableState.value is UpdateState.Checking || mutableState.value is UpdateState.Importing) return
        mutableState.value = UpdateState.Checking
        scope.launch { mutableState.value = withContext(Dispatchers.IO) { run() } }
    }

    private suspend fun run(): UpdateState {
        val installed = try {
            installNext()
        } catch (e: SQLException) {
            return failed(UpdateFailure.STORAGE, e)
        }
        val checked = checkForChanges()
        return if (installed) UpdateState.Done(changed = true) else checked
    }

    /**
     * Updates when there is no schedule yet, when the next one is due to take over, or when the last successful check
     * was long enough ago.
     */
    suspend fun updateIfDue() {
        val stored = dao.info()
        val next = dao.next()
        if (stored == null || (next != null && !stored.isInForceUntil(next.startsOn)) ||
            Duration.between(Instant.ofEpochMilli(stored.checkedAt), clock.instant()).abs() >= CHECK_INTERVAL
        ) {
            update()
        }
    }

    private fun ScheduleInfoEntity.isInForceUntil(startOfNext: Long): Boolean {
        val today = clock.instant().atZone(ZoneId.of(zoneId)).toLocalDate().toEpochDay()
        return today in firstDate..lastDate && today < startOfNext
    }

    /** Puts the schedule that was downloaded in advance to use once it has started. */
    private suspend fun installNext(): Boolean {
        val stored = dao.info() ?: return false
        val next = dao.next() ?: return false
        if (stored.isInForceUntil(next.startsOn)) return false
        try {
            val feed = GtfsReader.read(nextFile).feed
            val checkedAt = Instant.ofEpochMilli(stored.checkedAt)
            dao.replaceSchedule(feed.toRows(FeedValidators(next.etag, next.lastModified), clock.instant(), checkedAt))
        } catch (e: InvalidFeedException) {
            Log.w(TAG, "The schedule kept for later is unusable", e)
            dao.clearNext() // so that the server is asked for it again
            return false
        }
        nextFile.delete()
        return true
    }

    private suspend fun checkForChanges(): UpdateState {
        val download = File(directory, "feed.zip.part")
        return try {
            val stored = dao.info()
            val next = dao.next()?.takeIf { nextFile.exists() }
            val known = next?.let { FeedValidators(it.etag, it.lastModified) }
                ?: stored?.let { FeedValidators(it.etag, it.lastModified) }
            when (val result = source.fetch(known, download)) {
                FetchResult.NotModified -> {
                    dao.markChecked(clock.millis())
                    UpdateState.Done(changed = false)
                }
                is FetchResult.Downloaded -> {
                    mutableState.value = UpdateState.Importing
                    UpdateState.Done(changed = import(download, result.validators, stored))
                }
            }
        } catch (e: FeedServerException) {
            failed(UpdateFailure.SERVER_ERROR, e)
        } catch (e: FileSystemException) {
            failed(UpdateFailure.STORAGE, e)
        } catch (e: IOException) {
            failed(UpdateFailure.NO_CONNECTION, e)
        } catch (e: InvalidFeedException) {
            failed(UpdateFailure.INVALID_FEED, e)
        } catch (e: SQLException) {
            failed(UpdateFailure.STORAGE, e)
        } finally {
            download.delete()
        }
    }

    /** Stores the feed in [download], or keeps it for later. Returns whether the stored schedule has changed. */
    private suspend fun import(download: File, validators: FeedValidators, stored: ScheduleInfoEntity?): Boolean {
        val read = GtfsReader.read(download)
        if (read.skippedRows.isNotEmpty()) Log.w(TAG, "Skipped rows by table: ${read.skippedRows}")
        val startsOn = read.feed.info.firstDate.toEpochDay()
        if (stored != null && stored.isInForceUntil(startsOn)) {
            Files.move(download.toPath(), nextFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            dao.setNext(NextScheduleEntity(startsOn, validators.etag, validators.lastModified))
            dao.markChecked(clock.millis())
            return false
        }
        dao.replaceSchedule(read.feed.toRows(validators, clock.instant()))
        nextFile.delete()
        return true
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
