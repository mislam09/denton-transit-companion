package io.github.mislam09.dentontransit.core.gtfs

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_METERS = 6_371_008.8

fun distanceMeters(a: Stop, b: Stop): Double {
    val latA = Math.toRadians(a.latitude)
    val latB = Math.toRadians(b.latitude)
    val halfLat = (latB - latA) / 2
    val halfLon = Math.toRadians(b.longitude - a.longitude) / 2
    val chord = sin(halfLat).pow(2) + cos(latA) * cos(latB) * sin(halfLon).pow(2)
    return 2 * EARTH_RADIUS_METERS * asin(sqrt(chord))
}
