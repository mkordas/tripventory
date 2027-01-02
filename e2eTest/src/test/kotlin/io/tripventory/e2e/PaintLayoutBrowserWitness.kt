package io.tripventory.e2e

/** Browser-side geometry probe. Geometry is only a prerequisite for actual painted-frame admission. */
internal val paintLayoutBrowserExpression = """
    (nodes, args) => {
        const {containerId, allowSettledNotice, nationalParksLayoutWitness, seasonalOptionLayoutWitness} = args;
        // Compose can retain non-rendered pane/notice mirrors during a canvas
        // update. The actual action locator remains strict: even a hidden
        // second target is ambiguous, never a candidate for physical input.
        const rejected = reason => [reason];
        if (nodes.some(n => !n.id || !n.isConnected)) return rejected('unidentified or detached node');
        const rawTargets = nodes.filter(n => n.id !== containerId && n.id !== 'offline-copy-notice');
        if (rawTargets.length !== 1) return rejected('ambiguous target identity');
        const rendered = n => {
            const b = n.getBoundingClientRect();
            return n.getClientRects().length > 0 && b.width > 0 && b.height > 0 &&
                getComputedStyle(n).visibility === 'visible';
        };
        const visible = nodes.filter(rendered);
        const containers = visible.filter(n => n.id === containerId);
        const notices = visible.filter(n => n.id === 'offline-copy-notice');
        const targets = visible.filter(n => n.id !== containerId && n.id !== 'offline-copy-notice');
        if (containers.length !== 1 || targets.length !== 1 || notices.length > 1)
            return rejected('visible layout is missing or ambiguous');
        if (notices.length && !allowSettledNotice) return rejected('visible notice is not permitted');
        const rect = n => {
            const b = n.getBoundingClientRect();
            return [b.x, b.y, b.width, b.height];
        };
        let target = rect(targets[0]);
        if (nationalParksLayoutWitness) {
            const actual = window.__tripventoryNationalParksChoiceLayout;
            if (targets[0].id !== 'collection-select-WORLD_NATIONAL_PARKS' ||
                location.hash !== '#/explore/collections' || actual?.route !== location.hash ||
                !Array.isArray(actual.rect) || actual.rect.length !== 4 ||
                !actual.rect.every(Number.isFinite) || actual.rect[2] <= 0 || actual.rect[3] <= 0) return [];
            for (let parent = targets[0]; parent; parent = parent.parentElement || parent.getRootNode()?.host) {
                if (parent.matches(':disabled,[aria-disabled="true"],[inert],[aria-hidden="true"]')) return [];
            }
            // The native mirror identifies the enabled tile but must never supply its click or crop coordinates.
            target = actual.rect;
        }
        const targetNode = targets[0];
        if (seasonalOptionLayoutWitness) {
            const id = targetNode.id;
            if (id !== 'collection-add-a1a0a188-efdc-6a1d-2abe-b9980c45fb1c' &&
                id !== 'collection-add-e2a21283-f9b7-26e7-864c-b426d39a2a7e') return [];
            const actual = window.__tripventorySeasonalCollectionOptionLayout?.[id.slice('collection-add-'.length)];
            if (location.hash !== '#/explore/collections' || actual?.route !== location.hash ||
                !Array.isArray(actual.rect) || actual.rect.length !== 4 ||
                !actual.rect.every(Number.isFinite) || actual.rect[2] <= 0 || actual.rect[3] <= 0) return [];
            for (let parent = targetNode; parent; parent = parent.parentElement || parent.getRootNode()?.host) {
                if (parent.matches(':disabled,[aria-disabled="true"],[inert],[aria-hidden="true"]')) return [];
            }
            // Use the mirror only for semantic identity; the real Compose rectangle is authoritative.
            target = actual.rect;
        }
        const pane = rect(containers[0]);
        const notice = notices.length ? rect(notices[0]) : [];
        if (notice.length && target[0] < notice[0] + notice[2] && target[0] + target[2] > notice[0] &&
            target[1] < notice[1] + notice[3] && target[1] + target[3] > notice[1])
            return rejected('visible notice overlaps target');
        return [...target, ...pane, ...notice];
    }
""".trimIndent()

/** The whole latest target, not merely its centre, must fit the current clipped pane. */
internal fun paintedTargetFullyFramed(
    x: Double, y: Double, width: Double, height: Double, minimumHeight: Double,
    left: Double, top: Double, right: Double, bottom: Double,
): Boolean = width > 0.0 && height > 0.0 && height >= minimumHeight &&
    x >= left && y >= top && x + width <= right && y + height <= bottom
