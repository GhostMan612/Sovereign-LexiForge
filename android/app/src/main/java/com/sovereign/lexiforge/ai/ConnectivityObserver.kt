package com.sovereign.lexiforge.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Connectivity observation (R6 — closes X-m2).
 *
 * Follows Pack 4 §4.3 exactly: observes `NET_CAPABILITY_VALIDATED`, not the
 * deprecated `NetworkInfo`. Two shapes:
 * - [isOnlineNow]: a synchronous pre-flight check, used before a cloud turn
 *   or a download starts so airplane mode fails at once instead of paying
 *   the full 30 s connect timeout.
 * - [isOnline]: a [StateFlow] for observers that want to react to changes.
 *
 * Only the opt-in cloud path and user-initiated downloads are gated. The
 * default offline engine and local lexicon reads are never gated.
 */
class ConnectivityObserver(
    context: Context,
    scope: CoroutineScope,
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** True when the active network is validated (real internet, not just a link). */
    fun isOnlineNow(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Live connectivity for observers; starts from the current pre-flight value. */
    val isOnline: StateFlow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(isOnlineNow())
            }

            override fun onLost(network: Network) {
                trySend(false)
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(isOnlineNow())
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivityManager.registerNetworkCallback(request, callback)
        trySend(isOnlineNow())
        awaitClose { connectivityManager.unregisterNetworkCallback(callback) }
    }.stateIn(scope, SharingStarted.Eagerly, isOnlineNow())
}
