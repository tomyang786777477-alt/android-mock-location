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
 * Optional stronger sources, enabled when the user fills in their own
 * key in settings (never hard-coded, never anyone else's key):
 *  - Tianditu search (needs tk; CGCS2000 ≈ WGS-84)
 *  - Gaode place search (needs Web-service key; GCJ-02, converted here)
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
        "MockLocationApp/1.4 (personal development testing; github.com/tomyang786777477-alt/android-mock-location)"

    suspend fun search(
        query: String,
        biasLatitude: Double,
        biasLongitude: Double,
        tiandituTk: String = "",
        gaodeKey: String = "",
        tiandituTkBackup: String = ""
    ): Result<List<Place>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(emptyList())
        runCatching {
            coroutineScope {
                val jobs = mutableListOf(
                    async { runCatching { searchNominatim(trimmed, biasLatitude, biasLongitude) }.getOrDefault(emptyList()) },
                    async { runCatching { searchPhoton(trimmed, biasLatitude, biasLongitude) }.getOrDefault(emptyList()) }
                )
                if (tiandituTk.isNotBlank() || tiandituTkBackup.isNotBlank()) {
                    jobs += async {
                        // Primary tk first; fall back to the backup tk
                        // (the two may be browser/server key types).
                        val primary = if (tiandituTk.isNotBlank()) {
                            runCatching { searchTianditu(trimmed, tiandituTk) }
                                .getOrDefault(emptyList())
                        } else emptyList()
                        primary.ifEmpty {
                            if (tiandituTkBackup.isNotBlank()) {
                                runCatching {
                                    searchTianditu(trimmed, tiandituTkBackup)
                                }.getOrDefault(emptyList())
                            } else emptyList()
                        }
                    }
                }
                if (gaodeKey.isNotBlank()) {
                    jobs += async {
                        runCatching {
                            searchGaode(trimmed, gaodeKey, biasLatitude, biasLongitude)
                        }.getOrDefault(emptyList())
                    }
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

    /** Tianditu POI search; requires the user's own tk. */
    private fun searchTianditu(query: String, tk: String): List<Place> {
        val postStr = JSONObject()
            .put("keyWord", query)
            .put("level", 12)
            .put("mapBound", "-180,-90,180,90")
            .put("queryType", 1)
            .put("count", 8)
            .put("start", 0)
            .toString()
        val url = "https://api.tianditu.gov.cn/search?postStr=" +
            URLEncoder.encode(postStr, "UTF-8") +
            "&type=query&tk=" + URLEncoder.encode(tk, "UTF-8")
        val pois = JSONObject(httpGet(url)).optJSONArray("pois")
            ?: return emptyList()
        return List(pois.length()) { i ->
            val poi = pois.getJSONObject(i)
            val lonLat = poi.optString("lonlat").split(",")
            Place(
                name = poi.optString("name").ifBlank { query },
                detail = poi.optString("address"),
                latitude = lonLat.getOrNull(1)?.toDoubleOrNull() ?: Double.NaN,
                longitude = lonLat.getOrNull(0)?.toDoubleOrNull() ?: Double.NaN
            )
        }
    }

    /** Gaode place text search; requires the user's own Web-service key. */
    private fun searchGaode(
        query: String,
        key: String,
        biasLatitude: Double,
        biasLongitude: Double
    ): List<Place> {
        val gcjBias = CoordinateTransform.wgs84ToGcj02(biasLatitude, biasLongitude)
        val url = "https://restapi.amap.com/v3/place/text?keywords=" +
            URLEncoder.encode(query, "UTF-8") +
            "&key=" + URLEncoder.encode(key, "UTF-8") +
            "&location=${gcjBias.longitude},${gcjBias.latitude}" +
            "&offset=8&page=1&extensions=base"
        val pois = JSONObject(httpGet(url)).optJSONArray("pois")
            ?: return emptyList()
        return List(pois.length()) { i ->
            val poi = pois.getJSONObject(i)
            val loc = poi.optString("location").split(",")
            val gcjLng = loc.getOrNull(0)?.toDoubleOrNull() ?: Double.NaN
            val gcjLat = loc.getOrNull(1)?.toDoubleOrNull() ?: Double.NaN
            val wgs = if (gcjLat.isFinite() && gcjLng.isFinite()) {
                CoordinateTransform.gcj02ToWgs84(gcjLat, gcjLng)
            } else {
                CoordinateTransform.LatLng(Double.NaN, Double.NaN)
            }
            Place(
                name = poi.optString("name").ifBlank { query },
                detail = listOf(
                    poi.optString("address"),
                    poi.optString("adname"),
                    poi.optString("cityname")
                ).filter { it.isNotBlank() }.joinToString(", "),
                latitude = wgs.latitude,
                longitude = wgs.longitude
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
