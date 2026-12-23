package io.github.mislam09.dentontransit.ui.plan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.core.planner.Journey
import io.github.mislam09.dentontransit.core.planner.RideLeg
import io.github.mislam09.dentontransit.core.planner.WalkLeg
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.ui.common.LocalFormats
import io.github.mislam09.dentontransit.ui.common.Panel
import io.github.mislam09.dentontransit.ui.common.RouteBadge
import io.github.mislam09.dentontransit.ui.common.TimeStyle
import io.github.mislam09.dentontransit.ui.common.durationText
import io.github.mislam09.dentontransit.ui.common.roundUpToMinute
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

@Composable
fun JourneyCard(
    journey: Journey,
    schedule: Schedule,
    deadline: Instant?,
    initiallyOpen: Boolean,
    onOpenRide: (RideLeg) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    val openState = stringResource(if (open) R.string.expanded else R.string.collapsed)
    Panel {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = openState }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Summary(journey, schedule, deadline, Modifier.weight(1f))
            Icon(painterResource(if (open) R.drawable.ic_collapse else R.drawable.ic_expand), contentDescription = null)
        }
        if (open) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Steps(journey, schedule, onOpenRide)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Summary(journey: Journey, schedule: Schedule, deadline: Instant?, modifier: Modifier) {
    val formats = LocalFormats.current
    // The duration and the time to spare are taken from the times on the card, so that they add up.
    val departure = journey.departure.truncatedTo(ChronoUnit.MINUTES)
    val arrival = journey.arrival.roundUpToMinute()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(R.string.leave_arrive, formats.time(departure), formats.time(arrival)),
            style = TimeStyle,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (ride in journey.rides) RouteBadge(schedule.routes.getValue(ride.trip.routeId))
        }
        val facts = listOfNotNull(
            durationText(Duration.between(departure, arrival)),
            when {
                journey.rides.isEmpty() -> stringResource(R.string.walk_only)
                journey.transfers == 0 -> stringResource(R.string.direct)
                else -> pluralStringResource(R.plurals.transfers, journey.transfers, journey.transfers)
            },
            journey.walkSeconds.takeIf { it > 0 && journey.rides.isNotEmpty() }
                ?.let { stringResource(R.string.walk_total, durationText(Duration.ofSeconds(it.toLong()))) },
            deadline?.let { Duration.between(arrival, it).toMinutes() }?.takeIf { it > 0 }
                ?.let { stringResource(R.string.time_to_spare, durationText(Duration.ofMinutes(it))) },
        )
        Text(
            facts.joinToString(" \u00b7 "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Steps(journey: Journey, schedule: Schedule, onOpenRide: (RideLeg) -> Unit) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        journey.legs.forEachIndexed { index, leg ->
            val previousRide = journey.legs.take(index).filterIsInstance<RideLeg>().lastOrNull()
            if (leg is RideLeg && previousRide != null) {
                ChangeNote(
                    available = Duration.between(previousRide.arrival, leg.departure),
                    spare = Duration.between(journey.legs[index - 1].arrival, leg.departure),
                )
            }
            when (leg) {
                is WalkLeg -> Step(leg.departure, approximate = true) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(painterResource(R.drawable.ic_walk), contentDescription = null)
                        Text(
                            stringResource(
                                R.string.walk_step, durationText(Duration.between(leg.departure, leg.arrival)), leg.to,
                            ),
                        )
                    }
                }
                is RideLeg -> RideSteps(leg, schedule, onOpenRide)
            }
        }
    }
}

/** [available] is the time between two rides and [spare] the part of it that is not spent walking. */
@Composable
private fun ChangeNote(available: Duration, spare: Duration) {
    val tight = spare < TIGHT_CHANGE
    val text = stringResource(if (tight) R.string.tight_change else R.string.change_time, durationText(available))
    if (tight) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ) { Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium) }
    } else {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RideSteps(ride: RideLeg, schedule: Schedule, onOpenRide: (RideLeg) -> Unit) {
    fun nameOf(stopId: String) = schedule.stops.getValue(stopId).name
    val destination = schedule.publicName(schedule.stops.getValue(ride.trip.stopTimes.last().stopId))
    Step(ride.departure, ride.board.approximate) {
        Text(stringResource(R.string.board_step, nameOf(ride.board.stopId)))
        Row(
            Modifier.padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RouteBadge(schedule.routes.getValue(ride.trip.routeId))
            Text(stringResource(R.string.towards, destination), style = MaterialTheme.typography.bodyMedium)
        }
        TextButton({ onOpenRide(ride) }, contentPadding = PaddingValues(vertical = 8.dp)) {
            Text(pluralStringResource(R.plurals.stops_ridden, ride.stopsRidden, ride.stopsRidden))
        }
    }
    Step(ride.arrival, ride.alight.approximate) {
        Text(stringResource(R.string.alight_step, nameOf(ride.alight.stopId)))
    }
}

@Composable
private fun Step(time: Instant, approximate: Boolean, content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.widthIn(min = 72.dp)) {
            Text(LocalFormats.current.time(time), style = MaterialTheme.typography.titleSmall)
            if (approximate) {
                Text(
                    stringResource(R.string.approximate),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.weight(1f)) { content() }
    }
}

private val TIGHT_CHANGE = Duration.ofMinutes(5)
