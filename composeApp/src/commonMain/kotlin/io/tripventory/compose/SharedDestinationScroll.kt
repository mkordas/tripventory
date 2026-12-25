package io.tripventory.compose

import io.tripventory.shared.domain.AppRoute

/** Same-destination screens can reuse a list; never apply its old offset to a different content surface. */
internal fun shouldResetSharedDestinationScroll(from: AppRoute, to: AppRoute): Boolean =
    from != to && from.destination() == to.destination() &&
        (from is AppRoute.EntityCard || to is AppRoute.EntityCard ||
            ((from is AppRoute.Explore || from is AppRoute.StampAlbum) &&
                (to is AppRoute.Explore || to is AppRoute.StampAlbum)))
