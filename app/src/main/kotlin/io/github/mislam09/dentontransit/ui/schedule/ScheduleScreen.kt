package io.github.mislam09.dentontransit.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mislam09.dentontransit.BuildConfig
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.data.UpdateFailure
import io.github.mislam09.dentontransit.data.UpdateState
import io.github.mislam09.dentontransit.data.db.ScheduleInfoEntity
import io.github.mislam09.dentontransit.ui.common.ListDivider
import io.github.mislam09.dentontransit.ui.common.LocalFormats
import io.github.mislam09.dentontransit.ui.common.Notice
import io.github.mislam09.dentontransit.ui.common.Panel
import io.github.mislam09.dentontransit.ui.common.Screen
import io.github.mislam09.dentontransit.ui.common.ScreenTitle
import io.github.mislam09.dentontransit.ui.common.SectionHeader
import java.time.Instant
import java.time.LocalDate

private const val DCTA_URL = "https://www.dcta.net/"
private const val PROJECT_URL = "https://github.com/mislam09/denton-transit-companion"

@Composable
fun ScheduleScreen(
    info: ScheduleInfoEntity?,
    nextStartsOn: LocalDate?,
    schedule: Schedule,
    update: UpdateState,
    onUpdate: () -> Unit,
    onBack: () -> Unit,
) {
    val links = LocalUriHandler.current
    Screen(title = { ScreenTitle(stringResource(R.string.schedule_and_about)) }, onBack = onBack) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (info != null) InfoPanel(info, nextStartsOn, schedule)
            UpdateControls(update, onUpdate)
            SectionHeader(stringResource(R.string.about))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.about_unofficial))
                Text(stringResource(R.string.about_scheduled))
                Text(stringResource(R.string.about_walking))
                Text(stringResource(R.string.about_data))
                info?.agencyPhone?.let { Text(stringResource(R.string.about_phone, it)) }
            }
            TextButton({ links.openUri(DCTA_URL) }) { Text(stringResource(R.string.open_dcta)) }
            TextButton({ links.openUri(PROJECT_URL) }) { Text(stringResource(R.string.open_project)) }
            Text(
                stringResource(R.string.app_version, BuildConfig.VERSION_NAME),
                Modifier.padding(bottom = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InfoPanel(info: ScheduleInfoEntity, nextStartsOn: LocalDate?, schedule: Schedule) {
    val formats = LocalFormats.current
    fun date(epochDay: Long) = formats.fullDate(LocalDate.ofEpochDay(epochDay))
    fun moment(millis: Long) = formats.dateAndTime(Instant.ofEpochMilli(millis))
    val rows = listOfNotNull(
        R.string.info_agency to info.agencyName,
        info.version?.let { R.string.info_version to it },
        R.string.info_dates to stringResource(R.string.date_range, date(info.firstDate), date(info.lastDate)),
        nextStartsOn?.let { R.string.info_next to stringResource(R.string.info_next_value, formats.fullDate(it)) },
        R.string.info_installed to moment(info.importedAt),
        R.string.info_checked to moment(info.checkedAt),
        R.string.info_contents to stringResource(
            R.string.info_contents_value, schedule.routes.size, schedule.stops.size, info.tripCount,
        ),
    )
    Panel {
        rows.forEachIndexed { index, (label, value) ->
            if (index > 0) ListDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics(true) {}) {
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(value, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun ColumnScope.UpdateControls(update: UpdateState, onUpdate: () -> Unit) {
    val busy = update == UpdateState.Checking || update == UpdateState.Importing
    Column(
        Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (update) {
            UpdateState.Idle -> Unit
            UpdateState.Checking -> Progress(R.string.checking)
            UpdateState.Importing -> Progress(R.string.importing)
            is UpdateState.Done ->
                Text(stringResource(if (update.changed) R.string.update_installed else R.string.update_not_needed))
            is UpdateState.Failed -> Notice(
                stringResource(R.string.update_failed),
                text = stringResource(failureText(update.reason)) + " " + stringResource(R.string.old_schedule_kept),
                warning = true,
            )
        }
    }
    Button(onUpdate, Modifier.padding(top = 8.dp), enabled = !busy) { Text(stringResource(R.string.check_for_update)) }
}

@Composable
private fun Progress(label: Int) {
    Text(stringResource(label))
    LinearProgressIndicator(Modifier.fillMaxWidth())
}

private fun failureText(reason: UpdateFailure) = when (reason) {
    UpdateFailure.NO_CONNECTION -> R.string.failure_no_connection
    UpdateFailure.SERVER_ERROR -> R.string.failure_server
    UpdateFailure.INVALID_FEED -> R.string.failure_invalid
    UpdateFailure.STORAGE -> R.string.failure_storage
}

/** Shown until the first schedule has been imported. */
@Composable
fun FirstDownloadScreen(update: UpdateState, onRetry: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.first_download_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(stringResource(R.string.first_download_text))
            when (update) {
                is UpdateState.Failed -> {
                    Notice(
                        stringResource(R.string.first_download_failed),
                        text = stringResource(failureText(update.reason)),
                        warning = true,
                    )
                    Button(onRetry) { Text(stringResource(R.string.try_again)) }
                    if (update.reason == UpdateFailure.NO_CONNECTION) {
                        Text(stringResource(R.string.first_download_waits), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                UpdateState.Importing -> Progress(R.string.importing)
                else -> Progress(R.string.downloading)
            }
            Text(
                stringResource(R.string.about_unofficial),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
