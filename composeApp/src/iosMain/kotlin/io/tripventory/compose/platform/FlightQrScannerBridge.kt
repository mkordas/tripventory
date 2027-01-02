package io.tripventory.compose.platform

import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.authorizationStatusForMediaType

actual fun flightQrCameraSupported(): Boolean =
    AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) != null

actual fun launchFlightQrScanner(onResult: (QrScanOutcome) -> Unit) {
    val status = AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)
    if (status != AVAuthorizationStatusAuthorized) {
        onResult(QrScanOutcome.PermissionDenied)
        return
    }
    // System camera handles HTTPS Universal Links directly; in-app AVFoundation scanner stays
    // behind capability checks until physical iOS device QA validates it.
    onResult(QrScanOutcome.Unavailable)
}

actual fun setFlightQrBrightnessBoost(enabled: Boolean) {
    iosSetBrightnessBoost(enabled)
}
