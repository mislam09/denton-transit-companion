package io.github.mislam09.dentontransit.core

import io.github.mislam09.dentontransit.core.gtfs.GtfsReader
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.planner.PlanRequest
import io.github.mislam09.dentontransit.core.planner.PlanResult
import io.github.mislam09.dentontransit.core.planner.TimeConstraint
import io.github.mislam09.dentontransit.core.planner.Timetable
import io.github.mislam09.dentontransit.core.planner.TripPlanner
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.random.Random
import kotlin.system.measureNanoTime

private const val WARM_UP = 5
private const val REPEATS = 20
private const val REQUESTS = 2_000

/** Random pairs of places on a spring weekday, arrival between 7:00 and 21:59. Run with `:core:benchmark`. */
fun main() {
    report("Read and validate the feed", timesOf(REPEATS) { GtfsReader.read(DctaSnapshot.file) })
    val feed = DctaSnapshot.feed
    report("Build the timetable", timesOf(REPEATS) { Timetable(feed) })

    val timetable = Timetable(feed)
    val planner = TripPlanner(timetable)
    val places = feed.stops.filter { it.parentId == null }.map(Stop::id)
    for (constraint in TimeConstraint.entries) {
        val random = Random(141)
        val requests = List(REQUESTS) {
            val (from, to) = places.shuffled(random)
            PlanRequest(
                timetable.place(from)!!, timetable.place(to)!!, LocalDate.of(2027, 1, 13),
                LocalTime.of(random.nextInt(7, 22), random.nextInt(60)), constraint,
            )
        }
        requests.forEach { planner.plan(it, Instant.EPOCH) }
        var found = 0
        val times = requests.map { request ->
            measureNanoTime { if (planner.plan(request, Instant.EPOCH) is PlanResult.Found) found++ }
        }
        report("Plan $constraint, $found of $REQUESTS found", times)
    }
}

private fun timesOf(repeats: Int, action: () -> Unit): List<Long> {
    repeat(WARM_UP) { action() }
    return List(repeats) { measureNanoTime(action) }
}

private fun report(name: String, nanoseconds: List<Long>) {
    val sorted = nanoseconds.sorted().map { it / 1e6 }
    fun percentile(share: Double) = sorted[((sorted.size - 1) * share).toInt()]
    println(
        String.format(
            Locale.ROOT, "%-46s median %7.2f ms   p95 %7.2f ms   max %7.2f ms",
            name, percentile(0.5), percentile(0.95), sorted.last(),
        ),
    )
}
