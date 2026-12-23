package io.github.mislam09.dentontransit.core.planner

import java.time.Instant

/**
 * Finds the best journeys that reach a destination by a deadline.
 *
 * This is multi-criteria RAPTOR (Delling, Pajor and Werneck, 2015) run backwards from the destination. Round k
 * extends journeys to k rides. Each stop keeps the labels that no other label beats on both latest arrival and
 * walking, so the result is the exact Pareto set over latest departure, number of rides and walking time.
 */
class ArriveByPlanner(private val timetable: Timetable, private val maximumRides: Int = 4) {

    /**
     * Journeys that leave [origin] at or after [earliestDeparture] and reach [destination] by [deadline], latest
     * departure first. Each is the first to arrive of those with the same departure, rides and walking.
     */
    fun plan(origin: Place, destination: Place, deadline: Instant, earliestDeparture: Instant): List<Journey> {
        var found = search(origin, destination, deadline, earliestDeparture)
        val soonest = found.associateByTo(HashMap(), ::effortOf)
        // The search stops at any journey that meets the deadline, so move the deadline forward until none is left.
        while (found.isNotEmpty()) {
            found = search(origin, destination, found.maxOf(Journey::arrival).minusSeconds(1), earliestDeparture)
                .filter { effortOf(it) in soonest }
            for (journey in found) {
                soonest.merge(effortOf(journey), journey) { known, other -> if (other.arrival < known.arrival) other else known }
            }
        }
        return soonest.values.sortedByDescending(Journey::departure)
    }

    /** Like [plan], but a journey may arrive later than another one that is otherwise the same. */
    internal fun search(
        origin: Place,
        destination: Place,
        deadline: Instant,
        earliestDeparture: Instant,
    ): List<Journey> {
        if (earliestDeparture >= deadline || origin overlaps destination) return emptyList()
        val search = Search(origin, destination, deadline.epochSecond, earliestDeparture.epochSecond)
        return search.run().map(search::toJourney)
    }

    private fun effortOf(journey: Journey) = Triple(journey.departure, journey.rides.size, journey.walkSeconds)

    private interface Label {
        val time: Long
        val walk: Int
    }

    /** Being at a stop by [time] is enough to finish the journey through [ride], or on foot when it is null. */
    private class Alight(
        override val time: Long,
        override val walk: Int,
        val onwardWalk: Int,
        val ride: Ride?,
    ) : Label

    private class Ride(val run: Run, val trip: Int, val board: Int, val alight: Int, val next: Alight)

    /** A trip being followed backwards. Later trips in the run stand for later departures. */
    private class OnBoard(val trip: Int, override val walk: Int, val alight: Int, val next: Alight) : Label {
        override val time: Long get() = trip.toLong()
    }

    private class Start(override val time: Long, override val walk: Int, val accessWalk: Int, val ride: Ride?) : Label

    /** Labels of which none is both as late as and no more walking than another. */
    private class Bag<L : Label> : Iterable<L> {
        private val labels = ArrayList<L>(4)

        fun dominates(time: Long, walk: Int): Boolean = labels.any { it.time >= time && it.walk <= walk }

        fun add(label: L): Boolean {
            if (dominates(label.time, label.walk)) return false
            labels.removeAll { it.time <= label.time && it.walk >= label.walk }
            labels += label
            return true
        }

        override fun iterator(): Iterator<L> = labels.iterator()
    }

    private inner class Search(
        private val origin: Place,
        private val destination: Place,
        private val deadline: Long,
        private val earliest: Long,
    ) {
        private val runs = timetable.runs(Instant.ofEpochSecond(earliest), Instant.ofEpochSecond(deadline + 1))
        private val accessWalks = timetable.walksTo(origin)
        private val stopCount = timetable.platforms.size
        private val best = Array(stopCount) { Bag<Alight>() }

        // One bag per number of rides, because a journey with fewer rides is worth keeping even if it leaves earlier.
        private val starts = List(maximumRides + 1) { Bag<Start>() }

        fun run(): List<Start> {
            var reached = arrayOfNulls<Bag<Alight>>(stopCount)
            val egressWalks = timetable.walksTo(destination)
            for (stop in 0 until stopCount) {
                val walk = egressWalks[stop]
                if (walk == Timetable.UNREACHABLE) continue
                val label = Alight(deadline - walk, walk, onwardWalk = walk, ride = null)
                best[stop].add(label)
                reached[stop] = Bag<Alight>().apply { add(label) }
            }
            origin.stopIds.map { egressWalks[timetable.indexOf(it)] }
                .filter { it != Timetable.UNREACHABLE && deadline - it >= earliest }
                .minOrNull()
                ?.let { starts[0].add(Start(deadline - it, it, accessWalk = it, ride = null)) }

            for (rides in 1..maximumRides) {
                val next = arrayOfNulls<Bag<Alight>>(stopCount)
                for (run in runs) scan(run, rides, reached, next)
                reached = next
            }
            return starts.flatten()
        }

        private fun scan(run: Run, rides: Int, reached: Array<Bag<Alight>?>, next: Array<Bag<Alight>?>) {
            val pattern = run.pattern
            val onBoard = Bag<OnBoard>()
            for (position in pattern.stops.indices.reversed()) {
                val stop = pattern.stops[position]
                if (pattern.canBoard[position]) {
                    for (label in onBoard) {
                        board(Ride(run, label.trip, position, label.alight, label.next), stop, label.walk, rides, next)
                    }
                }
                if (pattern.canAlight[position]) {
                    for (label in reached[stop] ?: continue) {
                        val trip = run.lastArrivingBy(position, label.time)
                        if (trip >= 0) onBoard.add(OnBoard(trip, label.walk, position, label))
                    }
                }
            }
        }

        private fun board(ride: Ride, stop: Int, walk: Int, rides: Int, next: Array<Bag<Alight>?>) {
            val departure = ride.run.departure(ride.trip, ride.board)
            val access = accessWalks[stop]
            if (access != Timetable.UNREACHABLE && departure - access >= earliest &&
                !startsDominate(departure - access, walk + access, rides)
            ) {
                starts[rides].add(Start(departure - access, walk + access, access, ride))
            }
            if (rides == maximumRides) return
            for (change in timetable.changesInto(stop)) {
                val time = departure - change.totalSeconds
                val total = walk + change.walkSeconds
                if (time < earliest || startsDominate(time, total, rides)) continue
                val label = Alight(time, total, change.walkSeconds, ride)
                if (best[change.from].add(label)) {
                    (next[change.from] ?: Bag<Alight>().also { next[change.from] = it }).add(label)
                }
            }
        }

        /** Extending a label only makes it leave earlier or walk more, so one beaten here can be dropped. */
        private fun startsDominate(time: Long, walk: Int, rides: Int): Boolean =
            (0..rides).any { starts[it].dominates(time, walk) }

        fun toJourney(start: Start): Journey {
            var ride = start.ride?.let(::atFirstPass) ?: return Journey(
                listOf(WalkLeg(origin.name, destination.name, instant(start.time), instant(start.time + start.walk))),
            )
            val legs = ArrayList<Leg>()
            if (start.accessWalk > 0) {
                legs += WalkLeg(origin.name, stopName(ride, ride.board), instant(start.time), boardTime(ride))
            }
            while (true) {
                legs += toLeg(ride)
                val arrival = alightTime(ride)
                val walk = ride.next.onwardWalk
                val following = ride.next.ride?.let { atFirstPass(earliestConnection(ride, it)) }
                if (walk > 0) {
                    val to = following?.let { stopName(it, it.board) } ?: destination.name
                    legs += WalkLeg(stopName(ride, ride.alight), to, arrival, arrival.plusSeconds(walk.toLong()))
                }
                ride = following ?: return Journey(legs)
            }
        }

        /** A loop can pass the same stop twice, and nobody should stay on for the second time. */
        private fun atFirstPass(ride: Ride): Ride {
            val pattern = ride.run.pattern
            val first = (ride.board + 1..ride.alight)
                .first { pattern.stops[it] == pattern.stops[ride.alight] && pattern.canAlight[it] }
            return if (first == ride.alight) ride else Ride(ride.run, ride.trip, ride.board, first, ride.next)
        }

        /**
         * The backward search picks the last ride that still meets the deadline. Riders are better off on the first
         * one they can catch, so swap in any trip between the same two stops that arrives sooner.
         */
        private fun earliestConnection(previous: Ride, planned: Ride): Ride {
            val from = planned.run.pattern.stops[planned.board]
            val to = planned.run.pattern.stops[planned.alight]
            val left = previous.run.pattern.stops[previous.alight]
            val change = timetable.changesInto(from).first { it.from == left }
            val ready = previous.run.arrival(previous.trip, previous.alight) + change.totalSeconds
            var bestRide = planned
            var bestArrival = planned.run.arrival(planned.trip, planned.alight)
            for (run in runs) {
                val pattern = run.pattern
                for (board in pattern.stops.indices) {
                    if (pattern.stops[board] != from || !pattern.canBoard[board]) continue
                    val trip = run.firstLeavingFrom(board, ready)
                    if (trip == run.lane.trips.size) continue
                    for (alight in board + 1..pattern.stops.lastIndex) {
                        if (pattern.stops[alight] != to || !pattern.canAlight[alight]) continue
                        val arrival = run.arrival(trip, alight)
                        if (arrival < bestArrival) {
                            bestArrival = arrival
                            bestRide = Ride(run, trip, board, alight, planned.next)
                        }
                    }
                }
            }
            return bestRide
        }

        private fun toLeg(ride: Ride) = RideLeg(
            trip = ride.run.lane.trips[ride.trip],
            serviceDate = ride.run.serviceDate,
            boardIndex = ride.board,
            alightIndex = ride.alight,
            departure = boardTime(ride),
            arrival = alightTime(ride),
        )

        private fun stopName(ride: Ride, position: Int) = timetable.platforms[ride.run.pattern.stops[position]].name

        private fun boardTime(ride: Ride) = instant(ride.run.departure(ride.trip, ride.board))

        private fun alightTime(ride: Ride) = instant(ride.run.arrival(ride.trip, ride.alight))

        private fun instant(epochSecond: Long): Instant = Instant.ofEpochSecond(epochSecond)
    }
}
