package io.tripventory.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The three Material icons outside `material-icons-core` that Tripventory uses.
 * Keeping them here avoids pulling `material-icons-extended` (~23 MB Wasm klib, ~2,500 icons).
 */
internal object TripventoryIcons {
    val AlbumGrid: ImageVector by lazy {
        fromPath("AlbumGrid", "M3 3h8v8H3z M13 3h8v8h-8z M3 13h8v8H3z M13 13h8v8h-8z")
    }
    val AlbumList: ImageVector by lazy {
        fromPath("AlbumList", "M3 4h4v4H3z M9 5h12v2H9z M3 10h4v4H3z M9 11h12v2H9z M3 16h4v4H3z M9 17h12v2H9z")
    }
    val Album: ImageVector by lazy {
        fromPath("Album", "M3 3h18v18H3z M5 5v14h2V5z M9 5v14h10V5z M10 16l3-4 2 2 1-1 2 3z M14 8h3v3h-3z")
    }
    val Dashboard: ImageVector by lazy {
        ImageVector.Builder(
            name = "Tripventory.Dashboard",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 13f)
                horizontalLineToRelative(8f)
                verticalLineTo(3f)
                horizontalLineTo(3f)
                verticalLineToRelative(10f)
                close()
                moveTo(3f, 21f)
                horizontalLineToRelative(8f)
                verticalLineToRelative(-6f)
                horizontalLineTo(3f)
                verticalLineToRelative(6f)
                close()
                moveTo(13f, 21f)
                horizontalLineToRelative(8f)
                verticalLineTo(11f)
                horizontalLineToRelative(-8f)
                verticalLineToRelative(10f)
                close()
                moveTo(13f, 3f)
                verticalLineToRelative(6f)
                horizontalLineToRelative(8f)
                verticalLineTo(3f)
                horizontalLineToRelative(-8f)
                close()
            }
        }.build()
    }

    val Flight: ImageVector by lazy {
        ImageVector.Builder(
            name = "Tripventory.Flight",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(21f, 16f)
                verticalLineToRelative(-2f)
                lineToRelative(-8f, -5f)
                verticalLineTo(3.5f)
                curveToRelative(0f, -0.83f, -0.67f, -1.5f, -1.5f, -1.5f)
                reflectiveCurveTo(10f, 2.67f, 10f, 3.5f)
                verticalLineTo(9f)
                lineToRelative(-8f, 5f)
                verticalLineToRelative(2f)
                lineToRelative(8f, -2.5f)
                verticalLineTo(19f)
                lineToRelative(-2f, 1.5f)
                verticalLineTo(22f)
                lineToRelative(3.5f, -1f)
                lineToRelative(3.5f, 1f)
                verticalLineToRelative(-1.5f)
                lineTo(13f, 19f)
                verticalLineToRelative(-5.5f)
                lineToRelative(8f, 2.5f)
                close()
            }
        }.build()
    }

    val Route: ImageVector by lazy {
        ImageVector.Builder(
            name = "Tripventory.Route",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(19f, 15.18f)
                verticalLineTo(7f)
                curveToRelative(0f, -2.21f, -1.79f, -4f, -4f, -4f)
                reflectiveCurveToRelative(-4f, 1.79f, -4f, 4f)
                verticalLineToRelative(10f)
                curveToRelative(0f, 1.1f, -0.9f, 2f, -2f, 2f)
                reflectiveCurveToRelative(-2f, -0.9f, -2f, -2f)
                verticalLineTo(8.82f)
                curveTo(8.16f, 8.4f, 9f, 7.3f, 9f, 6f)
                curveToRelative(0f, -1.66f, -1.34f, -3f, -3f, -3f)
                reflectiveCurveTo(3f, 4.34f, 3f, 6f)
                curveToRelative(0f, 1.3f, 0.84f, 2.4f, 2f, 2.82f)
                verticalLineTo(17f)
                curveToRelative(0f, 2.21f, 1.79f, 4f, 4f, 4f)
                reflectiveCurveToRelative(4f, -1.79f, 4f, -4f)
                verticalLineTo(7f)
                curveToRelative(0f, -1.1f, 0.9f, -2f, 2f, -2f)
                reflectiveCurveToRelative(2f, 0.9f, 2f, 2f)
                verticalLineToRelative(8.18f)
                curveToRelative(-1.16f, 0.41f, -2f, 1.51f, -2f, 2.82f)
                curveToRelative(0f, 1.66f, 1.34f, 3f, 3f, 3f)
                reflectiveCurveToRelative(3f, -1.34f, 3f, -3f)
                curveTo(21f, 16.7f, 20.16f, 15.6f, 19f, 15.18f)
                close()
            }
        }.build()
    }

    private fun fromPath(name: String, data: String): ImageVector = ImageVector.Builder(
        name = "Tripventory.$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f
    ).addPath(PathParser().parsePathString(data).toNodes(), fill = SolidColor(Color.Black)).build()

    val Remove: ImageVector by lazy { fromPath("Remove", "M19 13H5v-2h14v2z") }

    val Delete: ImageVector by lazy {
        fromPath("Delete", "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM8 9h8v10H8V9zm7.5-5l-1-1h-5l-1 1H5v2h14V4z")
    }

    val CenterFocusStrong: ImageVector by lazy {
        fromPath("CenterFocusStrong", "M12 8c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4zm-7 7H3v4c0 1.1.9 2 2 2h4v-2H5v-4zM5 5h4V3H5c-1.1 0-2 .9-2 2v4h2V5zm14-2h-4v2h4v4h2V5c0-1.1-.9-2-2-2zm0 16h-4v2h4c1.1 0 2-.9 2-2v-4h-2v4z")
    }

    val DirectionsWalk: ImageVector by lazy {
        fromPath("DirectionsWalk", "M13.5 5.5c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zM9.8 8.9L7 23h2.1l1.8-8 2.1 2v6h2v-7.5l-2.1-2 .6-3C14.8 12 16.8 13 19 13v-2c-1.9 0-3.5-1-4.3-2.4l-1-1.6c-.4-.6-1-1-1.7-1-.3 0-.5.1-.8.1L6 8.3V13h2V9.6l1.8-.7")
    }

    /** Walking figure with a trekking pole. */
    val Hiking: ImageVector by lazy {
        fromPath("Hiking", "M13.5 5.5c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zM9.8 8.9L7 23h2.1l1.8-8 2.1 2v6h2v-7.5l-2.1-2 .6-3C14.8 12 16.8 13 19 13v-2c-1.9 0-3.5-1-4.3-2.4l-1-1.6c-.4-.6-1-1-1.7-1-.3 0-.5.1-.8.1L6 8.3V13h2V9.6l1.8-.7zM4 21.5l1.9.5L9.6 6.8 7.7 6.3 4 21.5z")
    }

    /** Three dots, for "other". */
    val Other: ImageVector by lazy {
        fromPath("Other", "M6 10c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm12 0c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm-6 0c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z")
    }

    /** Question mark: the transport mode was not recorded, rather than a known other mode. */
    val UnknownTransport: ImageVector by lazy {
        fromPath("UnknownTransport", "M11 18h2v2h-2zM12 4c-3.31 0-5.5 2.1-5.5 5h2.2c0-1.7 1.3-2.8 3.3-2.8 1.8 0 3 1 3 2.5 0 1.2-.7 1.9-2 2.8-1.5 1-2 2.3-2 4.5h2c0-1.6.4-2.3 1.7-3.2 1.7-1.2 2.5-2.4 2.5-4.1C17.2 6 15.1 4 12 4z")
    }

    val DirectionsCar: ImageVector by lazy { fromPath("DirectionsCar", "M18.92 6.01C18.72 5.42 18.16 5 17.5 5h-11c-.66 0-1.21.42-1.42 1.01L3 12v8c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-1h12v1c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-8l-2.08-5.99zM6.5 16c-.83 0-1.5-.67-1.5-1.5S5.67 13 6.5 13s1.5.67 1.5 1.5S7.33 16 6.5 16zm11 0c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5zM5 11l1.5-4.5h11L19 11H5z") }

    val DirectionsBus: ImageVector by lazy { fromPath("DirectionsBus", "M4 16c0 .88.39 1.67 1 2.22V20c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-1h8v1c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-1.78c.61-.55 1-1.34 1-2.22V6c0-3.5-3.58-4-8-4s-8 .5-8 4v10zm3.5 1c-.83 0-1.5-.67-1.5-1.5S6.67 14 7.5 14s1.5.67 1.5 1.5S8.33 17 7.5 17zm9 0c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5zm1.5-6H6V6h12v5z") }

    val Train: ImageVector by lazy { fromPath("Train", "M12 2c-4 0-8 .5-8 4v9.5C4 17.43 5.57 19 7.5 19L6 20.5v.5h2.23l2-2H14l2 2h2v-.5L16.5 19c1.93 0 3.5-1.57 3.5-3.5V6c0-3.5-3.58-4-8-4zM7.5 17c-.83 0-1.5-.67-1.5-1.5S6.67 14 7.5 14s1.5.67 1.5 1.5S8.33 17 7.5 17zm3.5-7H6V6h5v4zm2 0V6h5v4h-5zm3.5 7c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5z") }

    val DirectionsBoat: ImageVector by lazy { fromPath("DirectionsBoat", "M20 21c-1.39 0-2.78-.47-4-1.32-2.44 1.71-5.56 1.71-8 0C6.78 20.53 5.39 21 4 21H2v2h2c1.38 0 2.74-.35 4-.99 2.52 1.29 5.48 1.29 8 0 1.26.65 2.62.99 4 .99h2v-2h-2zM3.95 19H4c1.6 0 3.02-.88 4-2 .98 1.12 2.4 2 4 2s3.02-.88 4-2c.98 1.12 2.4 2 4 2h.05l1.89-6.68c.08-.26.06-.54-.06-.78s-.34-.42-.6-.5L20 10.62V6c0-1.1-.9-2-2-2h-3V1H9v3H6c-1.1 0-2 .9-2 2v4.62l-1.29.42c-.26.08-.48.26-.6.5s-.15.52-.06.78L3.95 19zM6 6h12v3.97L12 8 6 9.97V6z") }

    val PedalBike: ImageVector by lazy { fromPath("PedalBike", "M15.5 5.5c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zM5 12c-2.8 0-5 2.2-5 5s2.2 5 5 5 5-2.2 5-5-2.2-5-5-5zm0 8.5c-1.9 0-3.5-1.6-3.5-3.5s1.6-3.5 3.5-3.5 3.5 1.6 3.5 3.5-1.6 3.5-3.5 3.5zM19 12c-2.8 0-5 2.2-5 5s2.2 5 5 5 5-2.2 5-5-2.2-5-5-5zm0 8.5c-1.9 0-3.5-1.6-3.5-3.5s1.6-3.5 3.5-3.5 3.5 1.6 3.5 3.5-1.6 3.5-3.5 3.5zM10.8 9.9l1.9 1.8V17h-2v-4.2L9 11.2c-.5-.5-.5-1.3 0-1.8l2.6-2.6c.5-.5 1.2-.5 1.7-.1l1.1 1.1c.7.7 1.6 1.1 2.6 1.1v2c-1.4 0-2.7-.5-3.7-1.4l-.7-.7-1.8 1.9z") }

    val TwoWheeler: ImageVector by lazy { fromPath("TwoWheeler", "M19.44 9.03L15.41 5H11v2h3.59l2 2H5c-2.8 0-5 2.2-5 5s2.2 5 5 5c2.46 0 4.45-1.69 4.9-4h1.65l2.77-2.77c-.21.54-.32 1.14-.32 1.77 0 2.8 2.2 5 5 5s5-2.2 5-5c0-2.65-1.97-4.77-4.56-4.97zM7.82 15C7.4 16.15 6.28 17 5 17c-1.63 0-3-1.37-3-3s1.37-3 3-3c1.28 0 2.4.85 2.82 2H5v2h2.82zM19 17c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3z") }

    val AirportShuttle: ImageVector by lazy { fromPath("AirportShuttle", "M17 5H3c-1.1 0-2 .89-2 2v9h2c0 1.65 1.34 3 3 3s3-1.35 3-3h5.5c0 1.65 1.34 3 3 3s3-1.35 3-3H23v-5l-6-6zM3 11V7h4v4H3zm3 6.5c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5zM9 11V7h4v4H9zm9 6.5c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5zM15 11V7h1l4 4h-5z") }

    val FiberManualRecord: ImageVector by lazy { fromPath("FiberManualRecord", "M12 6c-3.31 0-6 2.69-6 6s2.69 6 6 6 6-2.69 6-6-2.69-6-6-6z") }

    val Shuffle: ImageVector by lazy {
        fromPath("Shuffle", "M4 5l5 5-1.4 1.4L2.6 6.4 4 5zm12 0h5v5h-2V8.4L5 22l-1.4-1.4L17.6 7H16V5zm-4 9 5.6 5H16v2h5v-5h-2v1.6l-5.6-5L12 14z")
    }
    val MyLocation: ImageVector by lazy { fromPath("MyLocation", "M12 8c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4zm8.94 3c-.46-4.17-3.77-7.48-7.94-7.94V1h-2v2.06C6.83 3.52 3.52 6.83 3.06 11H1v2h2.06c.46 4.17 3.77 7.48 7.94 7.94V23h2v-2.06c4.17-.46 7.48-3.77 7.94-7.94H23v-2h-2.06zM12 19c-3.87 0-7-3.13-7-7s3.13-7 7-7 7 3.13 7 7-3.13 7-7 7z") }

    val Schedule: ImageVector by lazy { fromPath("Schedule", "M11.99 2C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12S17.52 2 11.99 2zM12 20c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8zm.5-13H11v6l5.25 3.15.75-1.23-4.5-2.67z") }

    val Trophy: ImageVector by lazy {
        fromPath("Trophy", "M19 5h-2V3H7v2H5c-1.1 0-2 .9-2 2v1c0 2.55 1.92 4.63 4.39 4.94.63 1.5 1.98 2.63 3.61 2.96V19H7v2h10v-2h-4v-3.1c1.63-.33 2.98-1.46 3.61-2.96C19.08 12.63 21 10.55 21 8V7c0-1.1-.9-2-2-2zM5 8V7h2v3.82C5.84 10.4 5 9.3 5 8zm14 0c0 1.3-.84 2.4-2 2.82V7h2v1z")
    }

    val Public: ImageVector by lazy {
        fromPath("Public", "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-1 17.93c-3.95-.49-7-3.85-7-7.93 0-.62.08-1.21.21-1.79L9 15v1c0 1.1.9 2 2 2v1.93zm6.9-2.54c-.26-.81-1-1.39-1.9-1.39h-1v-3c0-.55-.45-1-1-1H8v-2h2c.55 0 1-.45 1-1V7h2c1.1 0 2-.9 2-2v-.41c2.93 1.19 5 4.06 5 7.41 0 2.08-.8 3.97-2.1 5.39z")
    }

    val Tune: ImageVector by lazy {
        fromPath("Tune", "M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z")
    }

    val Speed: ImageVector by lazy {
        fromPath("Speed", "M12 4C6.48 4 2 8.48 2 14v2h2v-2c0-4.42 3.58-8 8-8s8 3.58 8 8v2h2v-2c0-5.52-4.48-10-10-10zm3.5 5.5L11 13.5l1.4 1.4 4.5-4z")
    }

    val Altitude: ImageVector by lazy {
        fromPath("Altitude", "M4 18h16v2H4zM12 4L7 10h3.5v6h3v-6H17z")
    }

    val DayNight: ImageVector by lazy {
        fromPath("DayNight", "M12 3C7.03 3 3 7.03 3 12s4.03 9 9 9 9-4.03 9-9-4.03-9-9-9zm0 16c-3.87 0-7-3.13-7-7s3.13-7 7-7v14z")
    }

    val Download: ImageVector by lazy {
        fromPath("Download", "M11 3h2v9l4-4 1.5 1.5L12 16 5.5 9.5 7 8l4 4zM4 19h16v2H4z")
    }

    val Downloaded: ImageVector by lazy {
        fromPath("Downloaded", "M9 14l-4-4-1.4 1.4L9 17 20.4 5.6 19 4.2zM4 19h16v2H4z")
    }

    val Replay: ImageVector by lazy {
        fromPath("Replay", "M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 3.58 8 8 8s8-3.58 8-8-3.58-8-8-8z")
    }

    val Expand: ImageVector by lazy {
        fromPath("Expand", "M7 14H5v5h5v-2H7zM5 10h2V7h3V5H5zM17 17h-3v2h5v-5h-2zM14 5v2h3v3h2V5z")
    }

    val Collapse: ImageVector by lazy {
        fromPath("Collapse", "M5 16h3v3h2v-5H5zM8 8H5v2h5V5H8zM14 19h2v-3h3v-2h-5zM16 8V5h-2v5h5V8z")
    }

    /** Three rings around a first country, for the Travel Fingerprint. */
    val Fingerprint: ImageVector by lazy {
        fromPath("Fingerprint", "M12 10.5a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z" +
            "M12 6.5a5.5 5.5 0 1 0 0 11a5.5 5.5 0 1 0 0-11zM12 8a4 4 0 1 1 0 8a4 4 0 1 1 0-8z" +
            "M12 2.5a9.5 9.5 0 1 0 0 19a9.5 9.5 0 1 0 0-19zM12 4a8 8 0 1 1 0 16a8 8 0 1 1 0-16z")
    }
    val Pause: ImageVector by lazy {
        fromPath("Pause", "M6 5h4v14H6zM14 5h4v14h-4z")
    }
}
