package com.tomyang.mocklocation

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Public-edition extra search source: Tianditu POI search with the
 * user's OWN tk filled in settings (server-end tk preferred,
 * browser-end tk as fallback; either one alone works). No key is
 * built into the public APK; with both fields empty this returns
 * nothing and search stays on the key-less Nominatim/Photon sources.
 */
object ExtraGeocoder {

    private const val USER_AGENT =
        "MockLocationApp/1.8 (public edition, development testing; " +
            "github.com/tomyang786777477-alt/android-mock-location)"

    fun search(
        query: String,
        biasLatitude: Double,
        biasLongitude: Double,
        tiandituBrowserTk: String,
        tiandituServerTk: String,
        tiandituEffectiveTk: String
    ): List<Geocoder.Place> {
        // Search API prefers the server-end tk; the effective tile tk
        // (browser-end, or server-end when only that is filled) is the
        // fallback so a single filled key still enables search.
        val primaryTk = tiandituServerTk.ifBlank { tiandituEffectiveTk }
        if (primaryTk.isBlank()) return emptyList()
        val primary = runCatching { searchTianditu(query, primaryTk) }
            .getOrDefault(emptyList())
        if (primary.isNotEmpty()) return primary
        val fallbackTk = listOf(tiandituBrowserTk, tiandituEffectiveTk)
            .firstOrNull { it.isNotBlank() && it != primaryTk }
            ?: return emptyList()
        return runCatching { searchTianditu(query, fallbackTk) }
            .getOrDefault(emptyList())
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
