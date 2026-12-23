package io.github.mislam09.dentontransit.core.schedule

import io.github.mislam09.dentontransit.core.service
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ServiceCalendarTest {
    private val weekdays = DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY
    private val calendar = ServiceCalendar(
        listOf(
            service("weekday", "2027-01-04", "2027-01-15", weekdays, removed = setOf("2027-01-06")),
            service("weekend", "2027-01-04", "2027-01-15", DayOfWeek.entries.toSet() - weekdays, setOf("2027-01-06")),
            service("later", "2027-01-11", "2027-01-31"),
        ),
        firstDate = LocalDate.of(2027, 1, 4),
        lastDate = LocalDate.of(2027, 1, 20),
    )

    private fun date(day: Int) = LocalDate.of(2027, 1, day)

    @Test
    fun `a holiday swaps weekday service for weekend service`() {
        assertEquals(setOf("weekday"), calendar.activeOn(date(5)))
        assertEquals(setOf("weekend"), calendar.activeOn(date(6)))
        assertEquals(setOf("weekend"), calendar.activeOn(date(9)))
    }

    @Test
    fun `both ends of the date range are included`() {
        assertEquals(setOf("weekday"), calendar.activeOn(date(4)))
        assertEquals(setOf("weekday", "later"), calendar.activeOn(date(15)))
        assertEquals(setOf("later"), calendar.activeOn(date(18)))
    }

    @Test
    fun `nothing runs outside the feed's dates even if a service is longer`() {
        assertFalse(calendar.covers(date(21)))
        assertEquals(emptySet(), calendar.activeOn(date(21)))
        assertNull(calendar.nextServiceDate(listOf("later"), date(21)))
    }

    @Test
    fun `the next service date skips removed dates and starts no earlier than the feed`() {
        assertEquals(date(7), calendar.nextServiceDate(listOf("weekday"), date(6)))
        assertEquals(date(4), calendar.nextServiceDate(listOf("weekday"), LocalDate.of(2026, 12, 1)))
        assertNull(calendar.nextServiceDate(listOf("weekday"), date(16)))
        assertNull(calendar.nextServiceDate(listOf("unknown"), date(4)))
    }
}
