package com.clibeats.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NetworkMonitor internal constructor(
    context: Context,
    private val capabilityCheck: (NetworkCapabilities) -> Boolean,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        context = context,
        capabilityCheck = { caps ->
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        },
    )

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val state = ValidatedConnection(initialNetwork())
    val isOnline = state.online
    val connections = state.generation

    init {
        // Follow the default network: "online" means the system has verified that the internet
        // actually works (VALIDATED), so captive portals and Wi-Fi without internet count as offline.
        connectivityManager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities,
                ) {
                    state.changed(network, capabilityCheck(capabilities))
                }

                override fun onLost(network: Network) {
                    state.lost(network)
                }
            },
        )
    }

    private fun initialNetwork(): Network? {
        val activeNetwork = connectivityManager.activeNetwork
        val capabilities = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
        return activeNetwork.takeIf { capabilities?.let(capabilityCheck) == true }
    }
}

/** One generation per validated default network, including an online-to-online handoff. */
internal class ValidatedConnection<T : Any>(initial: T?) {
    private var validated = initial
    private val available = MutableStateFlow(initial != null)
    private val count = MutableStateFlow(0L)
    val online: StateFlow<Boolean> = available.asStateFlow()
    val generation: StateFlow<Long> = count.asStateFlow()

    fun changed(
        network: T,
        usable: Boolean,
    ) {
        if (!usable) {
            validated = null
            available.value = false
        } else if (network != validated) {
            validated = network
            available.value = true
            count.value += 1
        }
    }

    fun lost(network: T) {
        if (network == validated) changed(network, false)
    }
}
