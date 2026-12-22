package com.tomyang.mocklocation

import android.content.SharedPreferences

/**
 * Personal edition: full layer set with the owner's own built-in keys
 * (git-ignored LocalKeys.kt in this source set). The public edition
 * (app/src/publicEdition) ships only key-less OSM/CARTO layers and no
 * keys at all; shared code talks to this object so the two editions
 * never mix.
 */
object Edition {
    const val PUBLIC = false

    val mapKey1: String get() = LocalKeys.JL1_MK
    val mapKey2: String get() = LocalKeys.JL1_TK
    val mapKey3: String get() = LocalKeys.TIANDITU_TK
    val mapKey4: String get() = LocalKeys.TIANDITU_TK_BACKUP
    val mapKey5: String get() = LocalKeys.TIANDITU_TK_SERVER

    val baseLayers = listOf(
        "jl1" to "吉林一号卫星",
        "gaode" to "高德矢量",
        "gaode_sat" to "高德卫星",
        "tianditu" to "天地图影像",
        "tianditu_vec" to "天地图矢量"
    )
    val labelLayers = listOf(
        "tianditu" to "天地图标注",
        "carto" to "CARTO（对齐）",
        "gaode" to "高德（偏移）"
    )
    val gcjBaseLayers = setOf("gaode", "gaode_sat")
    const val fallbackBaseLayer = "gaode"
    const val fallbackLabel = "切换到高德矢量兜底图"

    val layerNames = mapOf(
        "jl1" to "吉林一号卫星",
        "gaode" to "高德矢量",
        "gaode_sat" to "高德卫星",
        "tianditu" to "天地图影像",
        "tianditu_vec" to "天地图矢量",
        "label:tianditu" to "天地图标注",
        "label:carto" to "CARTO标注",
        "label:gaode" to "高德标注"
    )

    const val layerNote =
        "底图与标注可任意组合：如吉林一号卫星影像 + 天地图标注。" +
            "吉林一号/天地图为 WGS-84，高德为 GCJ-02（叠加在卫星图上会偏移）；" +
            "切换时选点不漂移。点面板外、按返回键或「关闭」可关掉本面板。"

    const val settingsNote =
        "高德兜底底图为免 key 瓦片（GCJ-02），可能随时失效；" +
            "地址搜索使用免 key 公共服务，可能不稳定。"

    fun baseLayerEnabled(id: String): Boolean = when (id) {
        "jl1" -> mapKey1.isNotBlank() && mapKey2.isNotBlank()
        "tianditu", "tianditu_vec" -> mapKey3.isNotBlank()
        else -> true
    }

    fun labelLayerEnabled(id: String): Boolean =
        id != "tianditu" || mapKey3.isNotBlank()

    // Versioned (v2) layer preferences: upgrading users get the new
    // defaults (JL1 imagery + Tianditu labels on) instead of a stale
    // v1.4 choice such as CARTO labels. Saved ids that are not in this
    // edition (e.g. after installing the public edition over this one)
    // fall back to the edition default.
    fun initialBaseLayer(prefs: SharedPreferences): String {
        val saved = prefs.getString("base_layer_v2", null)
        if (saved != null && baseLayers.any { it.first == saved }) return saved
        return if (mapKey1.isNotBlank() && mapKey2.isNotBlank()) "jl1" else "gaode"
    }

    fun initialLabelEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean("label_enabled_v2", true)

    fun initialLabelSource(prefs: SharedPreferences): String {
        val saved = prefs.getString("label_source_v2", null)
        if (saved != null && labelLayers.any { it.first == saved }) return saved
        return if (mapKey3.isNotBlank() || mapKey4.isNotBlank()) {
            "tianditu"
        } else {
            "carto"
        }
    }

    fun saveLayerPrefs(
        prefs: SharedPreferences,
        baseLayer: String,
        labelEnabled: Boolean,
        labelSource: String
    ) {
        prefs.edit()
            .putString("base_layer_v2", baseLayer)
            .putBoolean("label_enabled_v2", labelEnabled)
            .putString("label_source_v2", labelSource)
            .apply()
    }

    /** Optional key overrides from settings; empty = built-in keys. */
    fun readKeyOverrides(prefs: SharedPreferences): Pair<String, String> =
        (prefs.getString("tianditu_tk", "") ?: "") to
            (prefs.getString("gaode_key", "") ?: "")

    fun saveKeyOverrides(prefs: SharedPreferences, first: String, second: String) {
        prefs.edit()
            .putString("tianditu_tk", first.trim())
            .putString("gaode_key", second.trim())
            .apply()
    }
}
