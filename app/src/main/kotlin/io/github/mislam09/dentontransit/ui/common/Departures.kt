package io.github.mislam09.dentontransit.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.data.Departure
import java.time.Instant

@Composable
fun ScheduledTime(time: Instant, approximate: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.widthIn(min = 84.dp)) {
        Text(LocalFormats.current.time(time), style = TimeStyle)
        if (approximate) {
            Text(
                stringResource(R.string.approximate),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun DepartureRow(departure: Departure, showBay: Boolean, onClick: () -> Unit) {
    val details = listOfNotNull(
        departure.stop.name.takeIf { showBay },
        departure.headsign?.takeIf { it != departure.destination }?.let { stringResource(R.string.sign, it) },
        stringResource(R.string.pickup_by_arrangement).takeIf { departure.byArrangement },
    )
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ScheduledTime(departure.time, departure.approximate)
        RouteBadge(departure.route)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.towards, departure.destination), style = MaterialTheme.typography.bodyLarge)
            if (details.isNotEmpty()) {
                Text(
                    details.joinToString(" \u00b7 "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ListDivider() = HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
