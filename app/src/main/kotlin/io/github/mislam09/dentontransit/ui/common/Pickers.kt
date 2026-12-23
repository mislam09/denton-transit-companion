package io.github.mislam09.dentontransit.ui.common

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.mislam09.dentontransit.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** Shows the date and opens a calendar limited to the dates the schedule covers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateButton(
    date: LocalDate,
    today: LocalDate,
    available: ClosedRange<LocalDate>,
    onChange: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val formatted = LocalFormats.current.date(date)
    OutlinedButton({ open = true }, modifier) {
        Text(if (date == today) stringResource(R.string.today_date, formatted) else formatted)
    }
    if (!open) return
    val state = rememberDatePickerState(
        initialSelectedDateMillis = date.takeIf { it in available }?.toUtcMillis(),
        initialDisplayedMonthMillis = date.coerceIn(available).toUtcMillis(),
        yearRange = available.start.year..available.endInclusive.year,
        selectableDates = remember(available) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis.toUtcDate() in available
                override fun isSelectableYear(year: Int) = year in available.start.year..available.endInclusive.year
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = { open = false },
        confirmButton = {
            TextButton(
                onClick = {
                    open = false
                    state.selectedDateMillis?.let { onChange(it.toUtcDate()) }
                },
                enabled = state.selectedDateMillis != null,
            ) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton({ open = false }) { Text(stringResource(R.string.cancel)) } },
    ) { DatePicker(state) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeButton(time: LocalTime, onChange: (LocalTime) -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val formats = LocalFormats.current
    OutlinedButton({ open = true }, modifier) { Text(formats.time(time)) }
    if (!open) return
    var mode by remember { mutableStateOf(TimePickerDisplayMode.Picker) }
    val state = rememberTimePickerState(time.hour, time.minute, formats.is24Hour)
    TimePickerDialog(
        onDismissRequest = { open = false },
        title = { TimePickerDialogDefaults.Title(mode) },
        modeToggleButton = {
            TimePickerDialogDefaults.DisplayModeToggle(
                onDisplayModeChange = {
                    mode = if (mode == TimePickerDisplayMode.Picker) {
                        TimePickerDisplayMode.Input
                    } else {
                        TimePickerDisplayMode.Picker
                    }
                },
                displayMode = mode,
            )
        },
        confirmButton = {
            TextButton({
                open = false
                onChange(LocalTime.of(state.hour, state.minute))
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton({ open = false }) { Text(stringResource(R.string.cancel)) } },
    ) {
        if (mode == TimePickerDisplayMode.Picker) TimePicker(state) else TimeInput(state)
    }
}

// Material's date picker works in UTC days.
private fun LocalDate.toUtcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate() = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
