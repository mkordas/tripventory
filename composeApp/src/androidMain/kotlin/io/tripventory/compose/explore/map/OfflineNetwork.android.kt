package io.tripventory.compose.explore.map

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

private var connectivity: ConnectivityManager? = null
private var foreground = false

/** MainActivity reports native lifecycle on the UI thread, not delayed recomposition. */
fun setAndroidOfflineMapsForeground(active: Boolean) { foreground = active }

internal actual fun offlineMapInForeground(): Boolean = foreground
private var choicePrefs: android.content.SharedPreferences? = null

/** Set once by the Android host. Until then no automatic download starts. */
fun initAndroidOfflineMaps(context: Context) {
    connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    choicePrefs = context.applicationContext.getSharedPreferences("tripventory-map-choice-fence", Context.MODE_PRIVATE)
}

internal actual fun onUnmeteredNetwork(): Boolean = runCatching {
    val manager = connectivity ?: return@runCatching false
    val network = manager.activeNetwork ?: return@runCatching false
    val caps = manager.getNetworkCapabilities(network) ?: return@runCatching false
    allowsAutomaticOfflineMaps(
        connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        wired = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && !manager.isActiveNetworkMetered,
    ) && manager.activeNetwork == network
}.getOrDefault(false)

internal actual val offlineTripsByDefault: Boolean = true


internal actual val platformOfflineChoiceFence: OfflineChoiceFence = object : OfflineChoiceFence {
    override fun read(): String? = choicePrefs?.getString("receipt", null)
    override fun write(token: String): Boolean =
        choicePrefs?.edit()?.putString("receipt", token)?.commit() == true
}

internal actual fun offlineMapRelayOriginAllowed(): Boolean = true
