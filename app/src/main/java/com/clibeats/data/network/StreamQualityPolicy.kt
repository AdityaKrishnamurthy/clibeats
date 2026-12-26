@file:Suppress("ForbiddenImport")

package com.clibeats.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.model.StreamTier
import com.clibeats.domain.model.streamTierFor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Picks the stream tier for the song about to play, from the network in use and Settings → Streaming quality. */
@Singleton
class StreamQualityPolicy
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val appPreferences: AppPreferences,
    ) {
        suspend fun tierNow(): StreamTier {
            if (appPreferences.batterySaver.first()) return StreamTier.LOW
            val manager = context.getSystemService(ConnectivityManager::class.java)
            val caps = runCatching { manager?.getNetworkCapabilities(manager.activeNetwork) }.getOrNull()
            val unmetered =
                caps != null &&
                    (
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    )
            val dataSaver =
                runCatching {
                    manager?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
                }.getOrDefault(false)
            return streamTierFor(
                unmetered = unmetered,
                wifi = appPreferences.wifiStreamQuality.first(),
                mobile = appPreferences.mobileStreamQuality.first(),
                dataSaver = dataSaver,
                downstreamKbps = caps?.linkDownstreamBandwidthKbps,
            )
        }
    }
