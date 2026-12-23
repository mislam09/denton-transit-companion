package io.github.mislam09.dentontransit.ui.common

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class TimeTest {
    @Test
    fun `an arrival is rounded up unless it is on the minute`() {
        val minute = Instant.parse("2027-01-17T00:39:00Z")
        val next = Instant.parse("2027-01-17T00:40:00Z")
        assertEquals(minute, minute.roundUpToMinute())
        assertEquals(next, minute.plusSeconds(1).roundUpToMinute())
        assertEquals(next, minute.plusSeconds(59).roundUpToMinute())
    }
}
