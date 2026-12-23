package io.github.mislam09.dentontransit.ui.common

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Clock
import java.time.Instant

private const val MINUTE_MS = 60_000L

/** The current time now and at the start of every minute, for lists that drop departures as they pass. */
fun Clock.minutes(): Flow<Instant> = flow {
    while (true) {
        emit(instant())
        delay(MINUTE_MS - millis() % MINUTE_MS)
    }
}
