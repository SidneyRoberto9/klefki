package dev.sid.klefki.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Emits when the device gets a network after having had none. The first callback after registering is the network that
 * is already there, so it only counts when the device started offline.
 */
fun networkAvailable(context: Context): Flow<Unit> = callbackFlow {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    var offline = manager.activeNetwork == null
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (offline) trySend(Unit)
            offline = false
        }

        override fun onLost(network: Network) {
            offline = true
        }
    }
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}
