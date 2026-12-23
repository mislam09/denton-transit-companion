package io.github.mislam09.dentontransit.core.places

import io.github.mislam09.dentontransit.core.gtfs.Stop

/** Where UNT's two campuses board, as stop ids of the current feed. */
data class CampusPlaces(val mainCampusStopId: String, val discoveryParkStopId: String) {
    companion object {
        private const val MAIN_CAMPUS_NAME = "UNT Transfer"
        private const val DISCOVERY_PARK_NAME = "Discovery Park"

        /** Stop ids can change between feed versions, so the places are found by name. Null when either is missing. */
        fun find(stops: List<Stop>): CampusPlaces? {
            fun named(name: String) = stops.filter { it.name.equals(name, ignoreCase = true) }
                .maxByOrNull(Stop::isStation)
            val main = named(MAIN_CAMPUS_NAME) ?: return null
            val discoveryPark = named(DISCOVERY_PARK_NAME) ?: return null
            return CampusPlaces(main.id, discoveryPark.id)
        }

        /** Other names riders use for a stop. They only widen search and never replace the name in the feed. */
        fun aliases(stop: Stop): List<String> = when (stop.name) {
            MAIN_CAMPUS_NAME -> listOf("Union", "Main Campus", "University of North Texas")
            DISCOVERY_PARK_NAME -> listOf("UNT Engineering", "DP")
            "DDTC" -> listOf("Downtown Denton Transit Center")
            else -> emptyList()
        }
    }
}
