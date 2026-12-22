package com.tomyang.mocklocation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Address / POI search, multi-source with local ranking.
 *
 * Key-less sources (always on, queried in parallel and merged):
 *  - OpenStreetMap Nominatim (WGS-84), biased to China + current map area
 *  - Photon by komoot (WGS-84), biased to the current selection
 * Results are de-duplicated and sorted by distance to the current
 * selection, which fixes same-name places in other cities ranking first
 * (verified with Chengdu samples: 太平园 / 恒大绿洲 / 春熙路).
 *
 * The personal edition adds key-based sources via ExtraGeocoder
 * (owner's own keys, personal source set only); the public edition's
 * ExtraGeocoder returns nothing, so only the key-less sources above
 * ever run there.
 *
 * Free community services have usage policies: requests are
 * user-triggered only, carry an identifying User-Agent, and results are
 * capped. Failures never block map picking or manual input.
 */
object Geocoder {

    data class Place(
        val name: String,
        val detail: String,
        val latitude: Double, // WGS-84
        val longitude: Double // WGS-84
    )

    private const val USER_AGENT =
        "MockLocationApp/1.7 (development testing; github.com/tomyang786777477-alt/android-mock-location)"

    suspend fun search(
        query: String,
        biasLatitude: Double,
        biasLongitude: Double,
        keyOverride1: String = "",
        keyOverride2: String = "",
        keyOverride3: String = ""
    ): Result<List<Place>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(emptyList())
        runCatching {
            coroutineScope {
                val jobs = mutableListOf(
                    async { runCatching { searchNominatim(trimmed, biasLatitude, biasLongitude) }.getOrDefault(emptyList()) },
                    async { runCatching { searchPhoton(trimmed, biasLatitude, biasLongitude) }.getOrDefault(emptyList()) }
                )
                jobs += async {
                    runCatching {
                        ExtraGeocoder.search(
                            trimmed, biasLatitude, biasLongitude,
                            keyOverride1, keyOverride2, keyOverride3
                        )
                    }.getOrDefault(emptyList())
                }
                val merged = jobs.flatMap { it.await() }
                    .filter {
                        it.latitude.isFinite() && it.longitude.isFinite() &&
                            it.latitude in -90.0..90.0 &&
                            it.longitude in -180.0..180.0
                    }
                if (merged.isEmpty()) {
                    // Retry once with a region hint derived from the bias
                    // point is not available key-less; a plain retry of
                    // Nominatim covers transient failures.
                    searchNominatim(trimmed, biasLatitude, biasLongitude)
                } else {
                    merged
                }
            }
        }.map { places ->
            places
                .distinctBy {
                    it.name + "|" +
                        String.format("%.3f", it.latitude) + "|" +
                        String.format("%.3f", it.longitude)
                }
                .sortedBy {
                    distanceMeters(
                        biasLatitude, biasLongitude, it.latitude, it.longitude
                    )
                }
                .take(10)
        }
    }

    private fun searchNominatim(
        query: String,
        biasLatitude: Double,
        biasLongitude: Double
    ): List<Place> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        // ~1 degree viewbox around the current selection as a soft bias.
        val viewbox = "${biasLongitude - 1},${biasLatitude + 1}," +
            "${biasLongitude + 1},${biasLatitude - 1}"
        val url = "https://nominatim.openstreetmap.org/search" +
            "?q=$encoded&format=jsonv2&limit=8&accept-language=zh-CN" +
            "&countrycodes=cn&viewbox=$viewbox&bounded=0"
        val array = JSONArray(httpGet(url))
        return List(array.length()) { i ->
            val item = array.getJSONObject(i)
            Place(
                name = item.optString("name").ifBlank {
                    item.optString("display_name").substringBefore(",")
                },
                detail = item.optString("display_name"),
                latitude = item.getString("lat").toDouble(),
                longitude = item.getString("lon").toDouble()
            )
        }
    }

    private fun searchPhoton(
        query: String,
        biasLatitude: Double,
        biasLongitude: Double
    ): List<Place> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://photon.komoot.io/api/?q=$encoded&limit=8" +
            "&lat=$biasLatitude&lon=$biasLongitude"
        val features = JSONObject(httpGet(url)).optJSONArray("features")
            ?: return emptyList()
        return List(features.length()) { i ->
            val feature = features.getJSONObject(i)
            val coords = feature.getJSONObject("geometry").getJSONArray("coordinates")
            val props = feature.optJSONObject("properties") ?: JSONObject()
            val name = props.optString("name").ifBlank { query }
            val detail = listOf(
                props.optString("street"),
                props.optString("district"),
                props.optString("city"),
                props.optString("state"),
                props.optString("country")
            ).filter { it.isNotBlank() }.joinToString(", ")
            Place(
                name = name,
                detail = detail,
                latitude = coords.getDouble(1),
                longitude = coords.getDouble(0)
            )
        }
    }

    private fun distanceMeters(
        lat1: Double, lng1: Double, lat2: Double, lng2: Double
    ): Double {
        val earthRadius = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        return earthRadius * 2 * atan2(sqrt(a), sqrt(1 - a))
    }

    private fun httpGet(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("搜索服务返回 HTTP $code")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
