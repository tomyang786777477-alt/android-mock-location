package com.tomyang.mocklocation

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Personal-edition extra search sources (the owner's own keys):
 * Tianditu POI search (server-end tk, browser-end tk as fallback) and
 * Gaode place search (optional Web-service key from settings).
 * The public edition's ExtraGeocoder returns nothing, so these
 * endpoints and keys never ship in the public APK.
 */
object ExtraGeocoder {

    private const val USER_AGENT =
        "MockLocationApp/1.7 (personal development testing; " +
            "github.com/tomyang786777477-alt/android-mock-location)"

    fun search(
        query: String,
        biasLatitude: Double,
        biasLongitude: Double,
        tiandituOverride: String,
        gaodeKey: String,
        tiandituTk: String
    ): List<Geocoder.Place> {
        val results = mutableListOf<Geocoder.Place>()
        // Search API prefers the server-end tk; browser-end tk is fallback.
        val serverTk = tiandituOverride.ifBlank { Edition.mapKey5 }
        val primary = if (serverTk.isNotBlank()) {
            runCatching { searchTianditu(query, serverTk) }
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }
        results += primary.ifEmpty {
            if (tiandituTk.isNotBlank() && tiandituTk != serverTk) {
                runCatching { searchTianditu(query, tiandituTk) }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
        if (gaodeKey.isNotBlank()) {
            results += runCatching {
                searchGaode(query, gaodeKey, biasLatitude, biasLongitude)
            }.getOrDefault(emptyList())
        }
        return results
    }

    /** Tianditu POI search; requires the user's own tk. CGCS2000 ≈ WGS-84. */
    private fun searchTianditu(query: String, tk: String): List<Geocoder.Place> {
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
            Geocoder.Place(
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
    ): List<Geocoder.Place> {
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
            Geocoder.Place(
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
