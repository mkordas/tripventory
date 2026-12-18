package io.tripventory.compose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.util.UUID
import java.util.function.Consumer

@Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest {
    val context = LocalContext.current
    var pendingResult by remember { mutableStateOf<((OneShotLocationResult) -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val result = pendingResult
        if (result == null) return@rememberLauncherForActivityResult
        if (grants.values.any { it }) {
            readOneShotAndroidLocation(context, result)
        } else {
            pendingResult = null
            result(OneShotLocationResult(error = DeviceLocationError.LOCATION_PERMISSION_REVOKED))
        }
    }
    return remember(context, permissionLauncher) {
        OneShotLocationRequest { onResult ->
            pendingResult = onResult
            val fineGranted = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val coarseGranted = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (fineGranted || coarseGranted) {
                readOneShotAndroidLocation(context, onResult)
            } else {
                permissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }
        }
    }
}

private fun readOneShotAndroidLocation(
    context: Context,
    onResult: (OneShotLocationResult) -> Unit,
) {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    val provider = manager
        ?.getProviders(/* enabledOnly = */ true)
        ?.firstOrNull { it == LocationManager.FUSED_PROVIDER || it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
    if (manager == null || provider == null) {
        onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
        return
    }
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.getCurrentLocation(provider, null, context.mainExecutor, Consumer<Location?> { location ->
                onResult(location?.toOneShotResult() ?: OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
            })
        } else {
            @Suppress("DEPRECATION")
            manager.requestSingleUpdate(provider, LocationListener { location ->
                onResult(location.toOneShotResult())
            }, Looper.getMainLooper())
        }
    } catch (error: SecurityException) {
        onResult(OneShotLocationResult(error = DeviceLocationError.LOCATION_PERMISSION_REVOKED))
    } catch (error: Exception) {
        onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
    }
}

private fun Location.toOneShotResult(): OneShotLocationResult = OneShotLocationResult(
    sample = DeviceLocationSample(
        clientSampleId = UUID.randomUUID().toString(),
        recordedAt = Instant.ofEpochMilli(time).toString(),
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracy.toDouble(),
        altitudeMeters = altitude.takeIf { it != 0.0 },
        headingDegrees = bearing.takeIf { it >= 0.0 }?.rem(360.0),
    )
)
