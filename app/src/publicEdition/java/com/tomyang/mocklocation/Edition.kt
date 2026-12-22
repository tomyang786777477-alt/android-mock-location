package com.tomyang.mocklocation

import android.content.SharedPreferences

/**
 * Public edition: no built-in keys ever. Base maps and labels come
 * from key-less sources whose terms allow this use with attribution:
 * OpenStreetMap standard tiles and CARTO basemaps (both WGS-84).
 * Users may optionally fill in their OWN Tianditu tk (browser-end for
 * tiles/labels, server-end for POI search) and/or their own JL1
 * (吉林一号) mk/tk in settings; those keys live only in local
 * SharedPreferences, and the matching layers/search source appear
 * only after they are filled in. This source set must never contain
 * any key value.
 */
object Edition {
    const val PUBLIC = true

    // No built-in keys in the public edition; user-filled keys come
    // from settings via readKeyOverrides and are wired in MainActivity.
    const val mapKey1 = ""
    const val mapKey2 = ""
    const val mapKey3 = ""
    const val mapKey4 = ""
    const val mapKey5 = ""

    // Preference keys for user-filled keys (local device only).
    private const val PREF_TIANDITU_BROWSER_TK = "tianditu_browser_tk"
    private const val PREF_TIANDITU_SERVER_TK = "tianditu_server_tk"
    private const val PREF_JL1_MK = "jl1_mk"
    private const val PREF_JL1_TK = "jl1_tk"

    fun baseLayers(
        hasTiandituKey: Boolean,
        hasJl1Key: Boolean
    ): List<Pair<String, String>> {
        val layers = mutableListOf<Pair<String, String>>()
        if (hasJl1Key) layers += "jl1" to "吉林一号卫星"
        if (hasTiandituKey) {
            layers += "tianditu" to "天地图影像"
            layers += "tianditu_vec" to "天地图矢量"
        }
        layers += "osm" to "OpenStreetMap"
        layers += "carto_voyager" to "CARTO 彩色"
        layers += "carto_light" to "CARTO 浅色"
        return layers
    }

    fun labelLayers(hasTiandituKey: Boolean): List<Pair<String, String>> {
        val layers = mutableListOf<Pair<String, String>>()
        if (hasTiandituKey) layers += "tianditu" to "天地图标注"
        layers += "carto" to "CARTO 标注"
        return layers
    }

    val gcjBaseLayers = emptySet<String>()
    const val fallbackBaseLayer = "osm"
    const val fallbackLabel = "切换到 OpenStreetMap 底图"

    val layerNames = mapOf(
        "jl1" to "吉林一号卫星",
        "tianditu" to "天地图影像",
        "tianditu_vec" to "天地图矢量",
        "osm" to "OpenStreetMap",
        "carto_voyager" to "CARTO 彩色",
        "carto_light" to "CARTO 浅色",
        "label:tianditu" to "天地图标注",
        "label:carto" to "CARTO 标注"
    )

    const val layerNote =
        "底图与标注可任意组合（如吉林一号卫星影像 + 天地图标注）。" +
            "公开版默认底图为 OpenStreetMap 与 CARTO（地图数据 " +
            "© OpenStreetMap contributors，底图 © CARTO）；" +
            "在设置里填入自己的天地图 tk / 吉林一号 mk+tk 后，" +
            "对应图层会出现在这里。均为 WGS-84，切换时选点不漂移。" +
            "点面板外、按返回键或「关闭」可关掉本面板。"

    const val settingsNote =
        "公开版不含任何内置地图密钥：默认底图为 OpenStreetMap / CARTO" +
            "（© OpenStreetMap contributors © CARTO），地址搜索使用" +
            " Nominatim / Photon 公共服务（国内可能不稳定）。" +
            "在上方填入自己的天地图 tk / 吉林一号 mk+tk 后国内地图与" +
            "搜索即可用，密钥只保存在本机。"

    fun baseLayerEnabled(
        id: String,
        hasTiandituKey: Boolean,
        hasJl1Key: Boolean
    ): Boolean = when (id) {
        "jl1" -> hasJl1Key
        "tianditu", "tianditu_vec" -> hasTiandituKey
        else -> true
    }

    fun labelLayerEnabled(id: String, hasTiandituKey: Boolean): Boolean =
        id != "tianditu" || hasTiandituKey

    private fun hasTiandituKey(prefs: SharedPreferences): Boolean =
        !prefs.getString(PREF_TIANDITU_BROWSER_TK, "").isNullOrBlank() ||
            !prefs.getString(PREF_TIANDITU_SERVER_TK, "").isNullOrBlank()

    private fun hasJl1Key(prefs: SharedPreferences): Boolean =
        !prefs.getString(PREF_JL1_MK, "").isNullOrBlank() &&
            !prefs.getString(PREF_JL1_TK, "").isNullOrBlank()

    // Public-edition preference keys are separate so installing this
    // edition over the personal one never resurrects personal layers.
    // A saved Tianditu/JL1 layer is honoured only while its user key
    // is still filled in.
    fun initialBaseLayer(prefs: SharedPreferences): String {
        val saved = prefs.getString("base_layer_public", null)
        val available = baseLayers(hasTiandituKey(prefs), hasJl1Key(prefs))
        if (saved != null && available.any { it.first == saved }) return saved
        return "osm"
    }

    fun initialLabelEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean("label_enabled_public", false)

    fun initialLabelSource(prefs: SharedPreferences): String {
        val saved = prefs.getString("label_source_public", null)
        val available = labelLayers(hasTiandituKey(prefs))
        if (saved != null && available.any { it.first == saved }) return saved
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
     * User-filled keys from settings, in slot order:
     * [Tianditu browser-end tk, Tianditu server-end tk, JL1 mk, JL1 tk].
     * Also delete key overrides a personal-edition install may have
     * left under the old preference names, so no built-in-era key
     * remains on device.
     */
    fun readKeyOverrides(prefs: SharedPreferences): List<String> {
        if (prefs.contains("tianditu_tk") || prefs.contains("gaode_key")) {
            prefs.edit().remove("tianditu_tk").remove("gaode_key").apply()
        }
        return listOf(
            prefs.getString(PREF_TIANDITU_BROWSER_TK, "") ?: "",
            prefs.getString(PREF_TIANDITU_SERVER_TK, "") ?: "",
            prefs.getString(PREF_JL1_MK, "") ?: "",
            prefs.getString(PREF_JL1_TK, "") ?: ""
        )
    }

    fun saveKeyOverrides(prefs: SharedPreferences, values: List<String>) {
        prefs.edit()
            .putString(PREF_TIANDITU_BROWSER_TK, values.getOrElse(0) { "" }.trim())
            .putString(PREF_TIANDITU_SERVER_TK, values.getOrElse(1) { "" }.trim())
            .putString(PREF_JL1_MK, values.getOrElse(2) { "" }.trim())
            .putString(PREF_JL1_TK, values.getOrElse(3) { "" }.trim())
            .apply()
    }
}
