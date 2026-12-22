package com.tomyang.mocklocation

/**
 * Public edition: no extra search sources. Address search uses only
 * the key-less Nominatim/Photon services in Geocoder, so no key-based
 * search endpoint ships in the public APK.
 */
object ExtraGeocoder {

    fun search(
        query: String,
        biasLatitude: Double,
        biasLongitude: Double,
        keyOverride1: String,
        keyOverride2: String,
        keyOverride3: String
    ): List<Geocoder.Place> = emptyList()
}
