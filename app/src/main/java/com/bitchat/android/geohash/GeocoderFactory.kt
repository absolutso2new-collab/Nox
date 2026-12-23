package com.bitchat.android.geohash

import android.content.Context
import android.location.Geocoder

import com.bitchat.android.net.TorMode
import com.bitchat.android.net.TorPreferenceManager

/**
 * Factory to provide the best available geocoder.
 * When Tor is enabled, always use OpenStreetMap over OkHttpProvider so coordinates/IP never bypass Tor via Google Play Services.
 */
object GeocoderFactory {
    fun get(context: Context): GeocoderProvider {
        val torEnabled = runCatching { TorPreferenceManager.get(context) != TorMode.OFF }.getOrDefault(false)
        if (torEnabled) {
            return OpenStreetMapGeocoderProvider()
        }
        return if (Geocoder.isPresent()) {
            AndroidGeocoderProvider(context)
        } else {
            OpenStreetMapGeocoderProvider()
        }
    }
}
