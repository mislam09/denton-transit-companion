package io.github.mislam09.dentontransit.core.planner

import io.github.mislam09.dentontransit.core.central
import io.github.mislam09.dentontransit.core.feedOf
import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.StopTime
import io.github.mislam09.dentontransit.core.gtfs.TransferKind
import io.github.mislam09.dentontransit.core.gtfs.TransferRule
import io.github.mislam09.dentontransit.core.gtfs.Trip
import io.github.mislam09.dentontransit.core.service
import io.github.mislam09.dentontransit.core.stop
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Compares the planner with [JourneyOracle] on small random networks full of awkward cases. */
class PlannerPropertyTest {
    @Test
    fun `finds exactly the best journeys on random networks`() {
        var answered = 0
        var withTransfer = 0
        repeat(1000) { seed ->
            val random = Random(seed)
            val feed = randomFeed(random)
            val walking = WalkingModel(maximumWalkSeconds = 420)
            val timetable = Timetable(feed, walking)
            val planner = ArriveByPlanner(timetable, maximumRides = 3)
            val oracle = JourneyOracle(feed, walking, maximumRides = 3)
            repeat(3) {
                val (from, to) = feed.stops.map { it.id }.shuffled(random).take(2)
                val origin = timetable.place(from)!!
                val destination = timetable.place(to)!!
                val deadline = MIDNIGHT.plusSeconds(random.nextLong(-1200, 6000))
                val earliest = deadline.minusSeconds(random.nextLong(3600, 9000))
                if (origin overlaps destination || origin.stopIds.isEmpty() || destination.stopIds.isEmpty()) {
                    return@repeat
                }

                val journeys = planner.plan(origin, destination, deadline, earliest)

                val expected = oracle.bestScores(origin.stopIds, destination.stopIds, deadline, earliest)
                assertEquals(expected, journeys.map(Journey::score).toSet(), "seed $seed, $from to $to by $deadline")
                assertEquals(expected.size, journeys.size, "seed $seed has duplicate options")
                journeys.forEach { assertPossible(it, origin, destination, deadline, earliest, timetable) }
                if (journeys.isNotEmpty()) answered++
                if (journeys.any { it.transfers > 0 }) withTransfer++
            }
        }
        // Guards against a generator that only produces trivial networks.
        assertTrue(answered > 1000, "only $answered searches had an answer")
        assertTrue(withTransfer > 200, "only $withTransfer searches needed a transfer")
    }

    @Test
    fun `leaving after a time offers the earliest arrival and every easier journey soon after it`() {
        var withEasier = 0
        repeat(2500) { seed ->
            val random = Random(seed)
            val feed = randomFeed(random)
            val walking = WalkingModel(maximumWalkSeconds = 420)
            val timetable = Timetable(feed, walking)
            val oracle = JourneyOracle(feed, walking, maximumRides = 3)
            val (origin, destination) = feed.stops.map { timetable.place(it.id)!! }.shuffled(random).take(2)
            if (origin overlaps destination || origin.stopIds.isEmpty() || destination.stopIds.isEmpty()) return@repeat
            val from = MIDNIGHT.plusSeconds(random.nextLong(-3600, 3600))
            val until = from.plusSeconds(5400)
            fun easier(deadline: Instant, shown: List<Journey>) =
                oracle.bestScores(origin.stopIds, destination.stopIds, deadline, from).filter { score ->
                    shown.all { score.rides < it.rides.size || score.walkSeconds <= it.walkSeconds - 180 }
                }

            val journeys = LeaveAfterPlanner(ArriveByPlanner(timetable, maximumRides = 3))
                .plan(origin, destination, from, until)

            val case = "seed $seed, ${origin.id} to ${destination.id} from $from"
            assertEquals(journeys.sortedBy(Journey::arrival), journeys, case)
            for ((arrival, _) in journeys.groupBy(Journey::arrival)) {
                val before = journeys.filter { it.arrival < arrival }
                assertEquals(emptyList(), easier(arrival.minusSeconds(1), before), "$case: missed before $arrival")
                assertTrue(easier(arrival, before).isNotEmpty(), "$case: nothing arrives at $arrival")
            }
            val limit = journeys.firstOrNull()?.let { minOf(until, it.arrival.plusSeconds(900)) } ?: until
            assertEquals(emptyList(), easier(limit, journeys), "$case: missed by $limit")
            assertTrue(journeys.all { it.arrival <= limit }, "$case: arrives after $limit")
            journeys.forEach { assertPossible(it, origin, destination, until, from, timetable) }
            if (journeys.map(Journey::arrival).distinct().size > 1) withEasier++
        }
        assertTrue(withEasier > 60, "only $withEasier searches had an easier journey")
    }

    @Test
    fun `asking for more shows every option there is at any time of the day`() {
        val dayStart = MIDNIGHT.minus(Duration.ofDays(1))
        var pages = 0
        repeat(200) { seed ->
            val random = Random(seed)
            val timetable = Timetable(randomFeed(random), WalkingModel(maximumWalkSeconds = 420))
            val (origin, destination) = timetable.platforms.shuffled(random).take(2).map { timetable.place(it.id)!! }
            for (constraint in TimeConstraint.entries) {
                val byDeadline = constraint == TimeConstraint.ARRIVE_BY
                // Trips run between 23:00 and about 03:00, on both sides of either request.
                val date = LocalDate.of(2027, 1, if (byDeadline) 14 else 13)
                val request = PlanRequest(origin, destination, date, LocalTime.of(if (byDeadline) 2 else 22, 30), constraint)
                val planner = TripPlanner(timetable)
                var found = planner.plan(request, Instant.EPOCH) as? PlanResult.Found ?: continue
                while (found.continueAt != null) {
                    val more = planner.more(request, found, Instant.EPOCH)
                    assertTrue(more.journeys.size > found.journeys.size, "seed $seed: nothing new after $found")
                    found = more
                    pages++
                }

                val shown = found.journeys.map(Journey::effort)
                assertEquals(shown.distinct(), shown, "seed $seed: repeats an option")
                val inOrder = found.journeys.zipWithNext().all { (first, second) ->
                    if (byDeadline) first.departure >= second.departure else first.arrival <= second.arrival
                }
                assertTrue(inOrder, "seed $seed, $constraint: out of order")
                val walk = found.journeys.firstOrNull { it.rides.isEmpty() }
                val asked = date.atTime(request.time).atZone(timetable.time.zone).toInstant()
                for (minutes in 0L..240) {
                    val options = if (byDeadline) {
                        val at = asked.minusSeconds(minutes * 60)
                        val from = maxOf(at.minus(TripPlanner.SEARCH_SPAN), dayStart)
                        dropMinorAlternatives(ArriveByPlanner(timetable).plan(origin, destination, at, from))
                    } else {
                        val at = asked.plusSeconds(minutes * 60)
                        LeaveAfterPlanner(ArriveByPlanner(timetable)).plan(origin, destination, at, at.plusSeconds(14_400))
                    }
                    val missed = options.filter { it.rides.isNotEmpty() && it.effort !in shown }
                        .filter { walk == null || it.isEasierThan(walk) }
                        .filter { option -> found.journeys.none(option::isVariantOf) }
                    assertEquals(emptyList(), missed.map { it.score() }, "seed $seed, $constraint, $minutes minutes on")
                }
            }
        }
        assertTrue(pages > 100, "only $pages further pages")
    }

    private fun randomFeed(random: Random): GtfsFeed {
        val stops = buildList {
            add(stop("station", isStation = true))
            // Up to 975 s apart on foot, which is past the walking limit but still within one station.
            repeat(2) { add(stop("bay$it", it * random.nextDouble(60.0, 900.0), parent = "station")) }
            add(stop("depot", isStation = true))
            repeat(5) {
                val parent = "depot".takeIf { _ -> it == 0 }
                add(stop("s$it", random.nextDouble(-1500.0, 1500.0), random.nextDouble(-1500.0, 1500.0), parent))
            }
        }
        val platforms = stops.filterNot { it.isStation }.map { it.id }
        val services = listOf(
            service("daily"),
            service("odd", removed = setOf("2027-01-13")),
            service("eve", "2027-01-13", "2027-01-13"),
        )
        val trips = List(random.nextInt(6, 12)) { randomTrip(it, platforms, services.random(random).id, random) }
        // Repeats of a trip share its stops, and the slow ones are overtaken by those that start after them.
        val repeats = trips.take(3).flatMapIndexed { index, trip ->
            List(4) { shifted(trip, "repeat$index-$it", random.nextInt(1, 30) * 60, random.nextInt(0, 3) * 480) }
        }
        // Few enough places that rules for a station and for its bays often meet.
        val ends = listOf("station", "bay0", "bay1", "depot", "s0", "s1")
        val transfers = List(random.nextInt(0, 8)) {
            TransferRule(
                ends.random(random), ends.random(random), TransferKind.entries.random(random),
                random.nextInt(0, 6).takeIf { it > 0 }?.times(60),
            )
        }.distinctBy { it.fromStopId to it.toStopId }
        return feedOf(stops, trips + repeats, services, transfers)
    }

    private fun randomTrip(number: Int, platforms: List<String>, service: String, random: Random): Trip {
        // From 23:00 to 01:00, written as either service day.
        var clock = if (random.nextInt(3) > 0) random.nextInt(82_800, 90_000) else random.nextInt(0, 3_600)
        clock -= clock % 60
        val calls = List(random.nextInt(3, 7)) {
            val arrival = clock
            val departure = arrival + if (random.nextInt(4) == 0) 120 else 0
            // Stops close together often have the same scheduled minute.
            clock = departure + random.nextInt(0, 9) * 60
            StopTime(
                platforms.random(random), arrival, departure, approximate = false,
                pickup = if (random.nextInt(8) == 0) BoardingRule.NONE else BoardingRule.REGULAR,
                dropOff = if (random.nextInt(8) == 0) BoardingRule.NONE else BoardingRule.REGULAR,
            )
        }
        return Trip("t$number", "r", service, 0, null, calls)
    }

    private fun shifted(trip: Trip, id: String, later: Int, slower: Int) = trip.copy(
        id = id,
        stopTimes = trip.stopTimes.mapIndexed { index, call ->
            val shift = later + if (index == 0) 0 else slower
            call.copy(arrival = call.arrival + shift, departure = call.departure + shift)
        },
    )

    private companion object {
        val MIDNIGHT: Instant = central("2027-01-14T00:00")
    }
}

/** Checks a journey leg by leg against the timetable's own rules. */
fun assertPossible(
    journey: Journey,
    origin: Place,
    destination: Place,
    deadline: Instant,
    earliest: Instant,
    timetable: Timetable,
) {
    assertTrue(journey.departure >= earliest && journey.arrival <= deadline, "outside the requested times: $journey")
    assertTrue(journey.legs.zipWithNext().all { (a, b) -> a.arrival <= b.departure }, "legs overlap: $journey")
    for (ride in journey.rides) {
        assertTrue(ride.board.pickup != BoardingRule.NONE && ride.alight.dropOff != BoardingRule.NONE)
        assertTrue(timetable.calendar.activeOn(ride.serviceDate).contains(ride.trip.serviceId))
        assertEquals(timetable.time.instant(ride.serviceDate, ride.board.departure), ride.departure)
        assertEquals(timetable.time.instant(ride.serviceDate, ride.alight.arrival), ride.arrival)
    }
    for ((first, second) in journey.rides.zipWithNext()) {
        val change = timetable.changesInto(timetable.indexOf(second.board.stopId))
            .single { it.from == timetable.indexOf(first.alight.stopId) }
        val available = Duration.between(first.arrival, second.departure).seconds
        assertTrue(available >= change.totalSeconds, "transfer too short: $journey")
    }
    if (journey.legs.first() is RideLeg) assertTrue(journey.rides.first().board.stopId in origin.stopIds)
    if (journey.legs.last() is RideLeg) assertTrue(journey.rides.last().alight.stopId in destination.stopIds)
}
