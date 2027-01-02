@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.tripventory.compose.explore.map

import platform.Network.nw_path_get_status
import platform.Network.nw_path_uses_interface_type
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_path_is_constrained
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.darwin.dispatch_get_main_queue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState

private var unmetered = false

/** Watches the network from the first question on, so that first answer is still "no". */
private val monitor by lazy {
    nw_path_monitor_create().also { monitor ->
        nw_path_monitor_set_update_handler(monitor) { path ->
            // "Expensive" is mobile data or a hotspot; "constrained" is Low Data Mode.
            unmetered = allowsAutomaticOfflineMaps(
                connected = nw_path_get_status(path) == nw_path_status_satisfied,
                wifi = nw_path_uses_interface_type(path, nw_interface_type_wifi),
                wired = nw_path_uses_interface_type(path, nw_interface_type_wired),
                cellular = nw_path_uses_interface_type(path, nw_interface_type_cellular),
                unmetered = !nw_path_is_expensive(path),
                constrained = nw_path_is_constrained(path),
            )
        }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
    }
}

internal actual fun onUnmeteredNetwork(): Boolean {
    monitor
    return unmetered
}

internal actual fun offlineMapInForeground(): Boolean =
    UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive

internal actual val offlineTripsByDefault: Boolean = true

internal actual fun offlineMapRelayOriginAllowed(): Boolean = true
