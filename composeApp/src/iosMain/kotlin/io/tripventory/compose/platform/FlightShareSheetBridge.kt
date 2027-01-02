package io.tripventory.compose.platform

import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIScreen

private var iosPreviousBrightness: Double? = null

actual fun shareFlightTextAndUrl(title: String, text: String, url: String?): Boolean {
    val items = buildList<Any> {
        add(if (url.isNullOrBlank()) text else "$text\n$url")
    }
    val root = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return false
    var presenter = root
    while (presenter.presentedViewController != null) {
        presenter = presenter.presentedViewController!!
    }
    val controller = UIActivityViewController(activityItems = items, applicationActivities = null)
    presenter.presentViewController(controller, animated = true, completion = null)
    return true
}

internal fun iosSetBrightnessBoost(enabled: Boolean) {
    if (enabled) {
        if (iosPreviousBrightness == null) iosPreviousBrightness = UIScreen.mainScreen.brightness
        UIScreen.mainScreen.brightness = 0.92
    } else {
        iosPreviousBrightness?.let { UIScreen.mainScreen.brightness = it }
        iosPreviousBrightness = null
    }
}
