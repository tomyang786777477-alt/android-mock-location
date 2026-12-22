package com.tomyang.mocklocation

import android.content.SharedPreferences

/**
 * Public edition: no built-in keys, no JL1 / Tianditu / Gaode layers.
 * Base maps and labels come only from key-less sources whose terms
 * allow this use with attribution: OpenStreetMap standard tiles and
 * CARTO basemaps (both WGS-84). Address search uses Nominatim/Photon
 * only (see Geocoder). This source set must never contain any key.
 */
object Edition {
    const val PUBLIC = true

    // No keys in the public edition; shared code passes these through
    // to the map page / search, where they stay unused.
    const val mapKey1 = ""
    const val mapKey2 = ""
    const val mapKey3 = ""
    const val mapKey4 = ""
    const val mapKey5 = ""

    val baseLayers = listOf(
        "osm" to "OpenStreetMap",
        "carto_voyager" to "CARTO 彩色",
        "carto_light" to "CARTO 浅色"
    )
    val labelLayers = listOf(
        "carto" to "CARTO 标注"
    )
    val gcjBaseLayers = emptySet<String>()
    const val fallbackBaseLayer = "osm"
    const val fallbackLabel = "切换到 OpenStreetMap 底图"

    val layerNames = mapOf(
        "osm" to "OpenStreetMap",
        "carto_voyager" to "CARTO 彩色",
        "carto_light" to "CARTO 浅色",
        "label:carto" to "CARTO 标注"
    )

    const val layerNote =
        "公开版底图为 OpenStreetMap 与 CARTO（均为 WGS-84），" +
            "地图数据 © OpenStreetMap contributors，底图 © CARTO。" +
            "CARTO 浅色底图不带标注，可叠加 CARTO 标注；" +
            "切换时选点不漂移。点面板外、按返回键或「关闭」可关掉本面板。"

    const val settingsNote =
        "公开版不含任何地图密钥：底图为 OpenStreetMap / CARTO" +
            "（© OpenStreetMap contributors © CARTO），地址搜索使用" +
            " Nominatim / Photon 公共服务，可能不稳定。"

    fun baseLayerEnabled(id: String): Boolean = true

    fun labelLayerEnabled(id: String): Boolean = true

    // Public-edition preference keys are separate so installing this
    // edition over the personal one never resurrects personal layers.
    fun initialBaseLayer(prefs: SharedPreferences): String {
        val saved = prefs.getString("base_layer_public", null)
        if (saved != null && baseLayers.any { it.first == saved }) return saved
        return "osm"
    }

    fun initialLabelEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean("label_enabled_public", false)

    fun initialLabelSource(prefs: SharedPreferences): String {
        val saved = prefs.getString("label_source_public", null)
        if (saved != null && labelLayers.any { it.first == saved }) return saved
        return "carto"
    }

    fun saveLayerPrefs(
        prefs: SharedPreferences,
        baseLayer: String,
        labelEnabled: Boolean,
        labelSource: String
    ) {
        prefs.edit()
            .putString("base_layer_public", baseLayer)
            .putBoolean("label_enabled_public", labelEnabled)
            .putString("label_source_public", labelSource)
            .apply()
    }

    /**
     * The public edition has no key settings; overrides stay empty.
     * Also delete any key overrides a personal-edition install may
     * have left in SharedPreferences, so no key remains on device.
     */
    fun readKeyOverrides(prefs: SharedPreferences): Pair<String, String> {
        if (prefs.contains("tianditu_tk") || prefs.contains("gaode_key")) {
            prefs.edit().remove("tianditu_tk").remove("gaode_key").apply()
        }
        return "" to ""
    }

    fun saveKeyOverrides(prefs: SharedPreferences, first: String, second: String) {
        // No-op: nothing to save in the public edition.
    }
}
