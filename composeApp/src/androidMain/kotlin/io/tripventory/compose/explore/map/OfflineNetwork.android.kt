package io.tripventory.compose.explore.map

import android.content.Context
import android.net.ConnectivityManager

private var connectivity: ConnectivityManager? = null

/** Set once by the Android host. Until then no automatic download starts. */
fun initAndroidOfflineMaps(context: Context) {
    connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
}

internal actual fun onUnmeteredNetwork(): Boolean =
    connectivity?.let { it.activeNetwork != null && !it.isActiveNetworkMetered } ?: false

internal actual val offlineTripsByDefault: Boolean = true
