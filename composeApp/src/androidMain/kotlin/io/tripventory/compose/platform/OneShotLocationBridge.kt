package io.tripventory.compose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.util.UUID
import java.util.function.Consumer

@Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest {
    val context = LocalContext.current
    val permission = remember { PendingLocationPermission() }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        permission.inFlight = false
        val request = permission.request ?: return@rememberLauncherForActivityResult
        permission.request = null
        if (grants.values.any { it }) {
            request.start(context)
        } else {
            request.finish(OneShotLocationResult(error = DeviceLocationError.LOCATION_PERMISSION_REVOKED))
        }
    }
    return remember(context, permissionLauncher) {
        OneShotLocationRequest { onResult ->
            val request = AndroidOneShotLocation(onResult)
            val fineGranted = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val coarseGranted = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (fineGranted || coarseGranted) {
                request.start(context)
            } else {
                permission.request = request
                if (!permission.inFlight) {
                    permission.inFlight = true
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    )
                }
            }
            val cancel: () -> Unit = {
                if (permission.request === request) permission.request = null
                request.cancel()
            }
            cancel
        }
    }
}

private class PendingLocationPermission {
    var inFlight = false
    var request: AndroidOneShotLocation? = null
}

private class AndroidOneShotLocation(private val onResult: (OneShotLocationResult) -> Unit) {
    private var finished = false
    private var cancelAcquisition: () -> Unit = {}

    fun start(context: Context) {
        if (finished) return
        val stop = readOneShotAndroidLocation(context, ::finish)
        if (finished) stop() else cancelAcquisition = stop
    }

    fun finish(result: OneShotLocationResult) {
        if (finished) return
        cancel()
        onResult(result)
    }

    fun cancel() {
        if (finished) return
        finished = true
        cancelAcquisition()
    }
}

private fun readOneShotAndroidLocation(
    context: Context,
    onResult: (OneShotLocationResult) -> Unit,
): () -> Unit {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    val enabled = manager?.getProviders(/* enabledOnly = */ true).orEmpty()
    val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .firstOrNull { it in enabled }
    if (manager == null || provider == null) {
        onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
        return {}
    }
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val signal = CancellationSignal()
            manager.getCurrentLocation(provider, signal, context.mainExecutor, Consumer<Location?> { location ->
                onResult(location?.toOneShotResult() ?: OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
            })
            signal::cancel
        } else {
            val listener = LocationListener { location -> onResult(location.toOneShotResult()) }
            @Suppress("DEPRECATION")
            manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            val removeListener: () -> Unit = { runCatching { manager.removeUpdates(listener) } }
            removeListener
        }
    } catch (error: SecurityException) {
        onResult(OneShotLocationResult(error = DeviceLocationError.LOCATION_PERMISSION_REVOKED))
        ({})
    } catch (error: Exception) {
        onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
        ({})
    }
}

private fun Location.toOneShotResult(): OneShotLocationResult = OneShotLocationResult(
    sample = DeviceLocationSample(
        clientSampleId = UUID.randomUUID().toString(),
        recordedAt = Instant.ofEpochMilli(time).toString(),
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracy.toDouble(),
        altitudeMeters = altitude.takeIf { hasAltitude() && it.isFinite() },
        speedMetersPerSecond = speed.toDouble().takeIf { hasSpeed() && it >= 0.0 },
        headingDegrees = bearing.toDouble().takeIf { hasBearing() && it >= 0.0 }?.rem(360.0),
    )
)
