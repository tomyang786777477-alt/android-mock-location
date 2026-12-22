package com.tomyang.mocklocation

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Coordinate conversion between WGS-84 (GPS / Android mock location /
 * OpenStreetMap) and GCJ-02 (the shifted coordinate system used by
 * Gaode/AutoNavi, Tencent and most Chinese map tiles).
 *
 * The forward transform (WGS-84 -> GCJ-02) uses the widely published
 * approximation formula. The inverse (GCJ-02 -> WGS-84) has no closed
 * form, so it is solved by fixed-point iteration, which converges to
 * well under a metre within a few rounds.
 *
 * Coordinates outside China are returned unchanged.
 */
object CoordinateTransform {

    data class LatLng(val latitude: Double, val longitude: Double)

    private const val PI = 3.1415926535897932384626
    private const val A = 6378245.0 // Krasovsky ellipsoid semi-major axis
    private const val EE = 0.00669342162296594323 // eccentricity squared

    fun isInChina(latitude: Double, longitude: Double): Boolean =
        longitude in 72.004..137.8347 && latitude in 0.8293..55.8271

    /** WGS-84 -> GCJ-02 (for displaying a GPS point on a Gaode map). */
    fun wgs84ToGcj02(latitude: Double, longitude: Double): LatLng {
        if (!isInChina(latitude, longitude)) return LatLng(latitude, longitude)
        var dLat = transformLat(longitude - 105.0, latitude - 35.0)
        var dLng = transformLng(longitude - 105.0, latitude - 35.0)
        val radLat = latitude / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = dLat * 180.0 / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLng = dLng * 180.0 / (A / sqrtMagic * cos(radLat) * PI)
        return LatLng(latitude + dLat, longitude + dLng)
    }

    /** GCJ-02 -> WGS-84 (for injecting a point picked on a Gaode map). */
    fun gcj02ToWgs84(latitude: Double, longitude: Double): LatLng {
        if (!isInChina(latitude, longitude)) return LatLng(latitude, longitude)
        var guess = LatLng(latitude, longitude)
        // Fixed-point iteration: guess WGS-84, convert forward, correct
        // by the residual. Converges quickly because the shift is small.
        repeat(10) {
            val converted = wgs84ToGcj02(guess.latitude, guess.longitude)
            val dLat = latitude - converted.latitude
            val dLng = longitude - converted.longitude
            if (abs(dLat) < 1e-9 && abs(dLng) < 1e-9) return guess
            guess = LatLng(guess.latitude + dLat, guess.longitude + dLng)
        }
        return guess
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y +
            0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y +
            0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
