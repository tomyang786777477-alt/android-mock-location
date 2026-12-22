package com.tomyang.mocklocation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Key-less address search.
 *
 * Primary: OpenStreetMap Nominatim (returns WGS-84 coordinates).
 * Fallback: Photon by komoot (also WGS-84).
 *
 * Both are free community services with usage policies: requests are
 * user-triggered only, carry an identifying User-Agent, and results are
 * capped. Availability inside China is not guaranteed; failures are
 * reported to the UI and never block map picking or manual input.
 */
object Geocoder {

    data class Place(
        val name: String,
        val detail: String,
        val latitude: Double, // WGS-84
        val longitude: Double // WGS-84
    )

    private const val USER_AGENT =
        "MockLocationApp/1.1 (personal development testing; github.com/tomyang786777477-alt/android-mock-location)"

    suspend fun search(query: String): Result<List<Place>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(emptyList())
        runCatching { searchNominatim(trimmed) }
            .mapCatching { places ->
                // Empty Nominatim result also falls back to Photon.
                if (places.isNotEmpty()) places else searchPhoton(trimmed)
            }
            .recoverCatching { searchPhoton(trimmed) }
            .map { places ->
                places.filter {
                    it.latitude.isFinite() && it.longitude.isFinite() &&
                        it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
                }
            }
    }

    private fun searchNominatim(query: String): List<Place> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search" +
            "?q=$encoded&format=jsonv2&limit=8&accept-language=zh-CN"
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

    private fun searchPhoton(query: String): List<Place> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://photon.komoot.io/api/?q=$encoded&limit=8"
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
