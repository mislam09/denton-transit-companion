package io.github.mislam09.dentontransit.core.schedule

import io.github.mislam09.dentontransit.core.CENTRAL
import io.github.mislam09.dentontransit.core.central
import io.github.mislam09.dentontransit.core.seconds
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class ServiceTimeTest {
    private val time = ServiceTime(CENTRAL)

    @Test
    fun `eight in the morning is eight on the clock on every kind of day`() {
        for (date in listOf("2027-01-13", "2027-03-14", "2027-11-07")) {
            assertEquals(central("${date}T08:00"), time.instant(LocalDate.parse(date), seconds("8:00")), date)
        }
    }

    @Test
    fun `the service day does not start at midnight when clocks change`() {
        assertEquals(central("2027-03-13T23:00"), time.startOf(LocalDate.of(2027, 3, 14)))
        assertEquals(central("2027-11-07T01:00"), time.startOf(LocalDate.of(2027, 11, 7)))
    }

    @Test
    fun `a calendar day starts at midnight on the clock even when clocks change`() {
        for (date in listOf("2027-01-13", "2027-03-14", "2027-11-07")) {
            assertEquals(central("${date}T00:00"), time.startOfCalendarDay(LocalDate.parse(date)), date)
        }
    }

    @Test
    fun `just after midnight the previous service day is still running`() {
        val windows = time.windows(central("2027-01-14T00:15"), central("2027-01-14T01:15"), seconds("25:30"))
        assertEquals(
            listOf(
                ServiceWindow(LocalDate.of(2027, 1, 13), seconds("24:15"), seconds("25:15")),
                ServiceWindow(LocalDate.of(2027, 1, 14), seconds("0:15"), seconds("1:15")),
            ),
            windows,
        )
    }

    @Test
    fun `a feed that never passes midnight does not look back`() {
        val windows = time.windows(central("2027-01-14T00:15"), central("2027-01-14T01:15"), seconds("23:16"))
        assertEquals(listOf(LocalDate.of(2027, 1, 14)), windows.map(ServiceWindow::serviceDate))
    }

    @Test
    fun `trips longer than a day are found two service days later`() {
        val windows = time.windows(central("2027-01-14T01:00"), central("2027-01-14T02:00"), seconds("50:00"))
        assertEquals(ServiceWindow(LocalDate.of(2027, 1, 12), seconds("49:00"), seconds("50:00")), windows.first())
    }

    @Test
    fun `the hour before midnight on a spring clock change belongs to the next service day as well`() {
        val windows = time.windows(central("2027-03-13T23:30"), central("2027-03-13T23:59"), seconds("26:00"))
        assertEquals(
            listOf(LocalDate.of(2027, 3, 13) to seconds("23:30"), LocalDate.of(2027, 3, 14) to seconds("0:30")),
            windows.map { it.serviceDate to it.fromSecond },
        )
    }
}
