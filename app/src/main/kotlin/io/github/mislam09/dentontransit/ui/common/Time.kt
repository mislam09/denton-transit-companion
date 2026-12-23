package io.github.mislam09.dentontransit.ui.common

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

private const val MINUTE_MS = 60_000L

/**
 * The first whole minute that is not before this. Estimated walks end between minutes, and times are shown without
 * seconds, so an arrival that is not rounded up would look earlier than it is.
 */
fun Instant.roundUpToMinute(): Instant = plusMillis(MINUTE_MS - 1).truncatedTo(ChronoUnit.MINUTES)

/** The current time now and at the start of every minute, for lists that drop departures as they pass. */
fun Clock.minutes(): Flow<Instant> = flow {
    while (true) {
        emit(instant())
        delay(MINUTE_MS - millis() % MINUTE_MS)
    }
}
