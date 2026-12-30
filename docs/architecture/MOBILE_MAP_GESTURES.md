# Mobile map gestures and capture

On Trips, retain the direct Add trip action and place the global Quick Capture action in the header. Do not reserve a separate bottom row for capture; keep the conflict action visible only when an actual sync conflict exists.

Two-finger gestures starting on an interactive map should change that map's camera, not scale the whole browser. Preserve ordinary page magnification outside maps, existing single-finger interaction, accessible map zoom buttons, and native platform gestures. Register only visible, currently mounted interactive map surfaces; do not globally disable browser zoom. Verify on narrow mobile and desktop, including map pinch/reverse pinch and an outside-map magnification gesture, route changes, and actual painted map movement.
