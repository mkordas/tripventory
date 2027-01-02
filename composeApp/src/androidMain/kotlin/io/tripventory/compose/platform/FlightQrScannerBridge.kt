package io.tripventory.compose.platform

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build

actual fun flightQrCameraSupported(): Boolean {
    val activity = AndroidFlightShareHost.currentActivity() ?: return false
    return activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
}

actual fun launchFlightQrScanner(onResult: (QrScanOutcome) -> Unit) {
    val activity = AndroidFlightShareHost.currentActivity()
    if (activity == null) {
        onResult(QrScanOutcome.Unavailable)
        return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
        activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
    ) {
        onResult(QrScanOutcome.PermissionDenied)
        return
    }
    // System camera handles HTTPS QR App Links directly; in-app CameraX/decoder integration
    // stays explicitly behind capability checks until native device QA validates it.
    onResult(QrScanOutcome.Unavailable)
}

actual fun setFlightQrBrightnessBoost(enabled: Boolean) {
    AndroidFlightShareHost.setBrightnessBoost(enabled)
}
