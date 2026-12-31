import XCTest

/// Native launch smoke test only. Product UI, validation and networking remain in Kotlin.
final class TripventoryLaunchTests: XCTestCase {
    func testSharedComposeOverviewLaunches() {
        let app = XCUIApplication()
        app.launch()

        XCTAssertTrue(
            app.staticTexts["Your travel in numbers"].waitForExistence(timeout: 30),
            "The shared Compose screen should appear after the Xcode host launches"
        )
    }
    func testSharedExploreKeepsPackagedMapWithoutACartoKey() {
        let app = XCUIApplication()
        app.launch()

        let exploreByID = app.descendants(matching: .any)["navigation-explore"].firstMatch
        let exploreByLabel = app.descendants(matching: .any)["Explore"].firstMatch
        let explore = exploreByID.waitForExistence(timeout: 5) ? exploreByID : exploreByLabel
        XCTAssertTrue(explore.waitForExistence(timeout: 20), "Explore navigation must be available")
        explore.tap()

        let map = app.descendants(matching: .any)["Explore map"].firstMatch
        let zoomIn = app.descendants(matching: .any)["Zoom in"].firstMatch
        let zoomOut = app.descendants(matching: .any)["Zoom out"].firstMatch
        XCTAssertTrue(map.waitForExistence(timeout: 20), "The shared map must work without Web key injection")
        XCTAssertTrue(zoomIn.waitForExistence(timeout: 10), "Explore must expose the map controls")
        for _ in 0..<4 { zoomIn.tap() }
        XCTAssertTrue(zoomOut.isEnabled)
        map.swipeLeft()
        XCTAssertTrue(map.exists)
        let rasterAttribution = app.descendants(matching: .any).matching(
            NSPredicate(format: "identifier == %@ OR label CONTAINS[c] %@", "explore-map-attribution", "CARTO")
        )
        XCTAssertFalse(rasterAttribution.firstMatch.exists)
    }

    func testSyntheticGridTracksMarkerThenRevealsAtlas() {
        let app = XCUIApplication()
        app.launchArguments = ["--ui-test-tile-grid"]
        app.launch()
        let elements = app.descendants(matching: .any)
        for stage in ["Grid", "Pan", "Zoom", "Offline", "Denied"] {
            if stage != "Grid" { elements["grid-next"].firstMatch.tap() }
            guard elements["grid-\(stage)-OK"].firstMatch.waitForExistence(timeout: 25) else {
                XCTFail("Missing rendered map evidence for \(stage)")
                return
            }
            let credit = elements["explore-map-attribution"].firstMatch
            if stage == "Denied" {
                XCTAssertFalse(credit.exists)
            } else {
                XCTAssertTrue(credit.isHittable)
                XCTAssertTrue(credit.label.contains("OpenStreetMap contributors"))
                XCTAssertTrue(credit.label.contains("CARTO"))
            }
            let capture = XCTAttachment(screenshot: app.screenshot())
            capture.name = "Synthetic map \(stage)"
            capture.lifetime = .keepAlways
            add(capture)
        }
    }

    /// TV-541: verify live v1 (30 fps) and v2 (60 fps) vector playback, reduced motion, transcript,
    /// foreground/background auto-pause, account switching, and absence of MP4 export controls on iOS Simulator.
    func testMobileVectorPlaybackV1AndV2Lifecycle() {
        let app = XCUIApplication()
        app.launchArguments = ["--ui-test-mobile-motion"]
        app.launch()

        // The test-only route is compiled exclusively into the app's Debug configuration.
        // Fail here, rather than misdiagnosing a normal app launch as a missing canvas.
        let v1Tab = app.descendants(matching: .any)["mobile-motion-mode-v1"].firstMatch
        guard v1Tab.waitForExistence(timeout: 25) else {
            XCTFail("Debug mobile motion host must launch for --ui-test-mobile-motion")
            return
        }
        let preview = app.descendants(matching: .any)["motion-preview"].firstMatch
        guard preview.waitForExistence(timeout: 25) else {
            XCTFail("v1 vector preview canvas must render")
            return
        }
        XCTAssertFalse(preview.label.isEmpty, "v1 vector preview must expose a semantic transcript")

        let play = app.descendants(matching: .any)["motion-play"].firstMatch
        let pause = app.descendants(matching: .any)["motion-pause"].firstMatch
        XCTAssertTrue(play.waitForExistence(timeout: 10), "Play button must be visible")
        guard reveal(play, in: app, scrollingUp: true) else { return }
        play.tap()
        XCTAssertTrue(pause.waitForExistence(timeout: 10), "Tapping Play must start live playback")

        // Real iOS background/foreground lifecycle must pause playback cleanly.
        XCUIDevice.shared.press(.home)
        app.activate()
        XCTAssertTrue(play.waitForExistence(timeout: 15), "Returning from background must leave playback paused")

        // Verify no mobile MP4 export or video download button exists.
        let exportButton = app.buttons.matching(
            NSPredicate(format: "label CONTAINS[c] %@ OR label CONTAINS[c] %@", "Export MP4", "Download video")
        )
        XCTAssertFalse(exportButton.firstMatch.exists, "Mobile playback must not expose an MP4 export button")

        // Switch to representative v2 (60 fps) composition.
        let v2Tab = app.descendants(matching: .any)["mobile-motion-mode-v2"].firstMatch
        XCTAssertTrue(v2Tab.waitForExistence(timeout: 10), "v2 mode toggle must be available")
        guard reveal(v2Tab, in: app, scrollingUp: false) else { return }
        v2Tab.tap()

        XCTAssertTrue(preview.waitForExistence(timeout: 15), "v2 vector preview canvas must render")
        XCTAssertFalse(preview.label.isEmpty, "v2 vector preview must expose a semantic transcript")

        let v2Play = app.descendants(matching: .any)["motion-play"].firstMatch
        let v2Pause = app.descendants(matching: .any)["motion-pause"].firstMatch
        XCTAssertTrue(v2Play.waitForExistence(timeout: 10))
        guard reveal(v2Play, in: app, scrollingUp: true) else { return }
        v2Play.tap()
        XCTAssertTrue(v2Pause.waitForExistence(timeout: 10), "v2 live playback must start")

        let replay = app.descendants(matching: .any)["motion-replay"].firstMatch
        XCTAssertTrue(replay.waitForExistence(timeout: 10))
        guard reveal(replay, in: app, scrollingUp: true) else { return }
        replay.tap()
        XCTAssertTrue(v2Pause.waitForExistence(timeout: 10), "Replay must keep playing from frame 0")

        let reduced = app.descendants(matching: .any)["motion-reduced"].firstMatch
        XCTAssertTrue(reduced.waitForExistence(timeout: 10))
        guard reveal(reduced, in: app, scrollingUp: true) else { return }
        reduced.tap()

        // Account switching must reset playback state to paused at 0:00.
        let switchAccount = app.descendants(matching: .any)["mobile-motion-switch-account"].firstMatch
        XCTAssertTrue(switchAccount.waitForExistence(timeout: 10))
        guard reveal(switchAccount, in: app, scrollingUp: false) else { return }
        // The scroll reveal can report hittable while deceleration is moving the button.
        // Wait for a stable, real hit target before tapping; then prove the account actually
        // changed, rather than accepting the old player's naturally completed playback.
        var previousFrame: CGRect?
        let settled = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            guard switchAccount.exists, switchAccount.isHittable else {
                previousFrame = nil
                return false
            }
            let frame = switchAccount.frame
            let stable = previousFrame == frame && !frame.isEmpty
            previousFrame = frame
            return stable
        }, object: nil)
        guard XCTWaiter.wait(for: [settled], timeout: 10) == .completed else {
            XCTFail("Account switch did not settle into a hittable position")
            return
        }
        XCTAssertTrue(switchAccount.label.contains("account-a"), "Expected the original account before switching")
        switchAccount.tap()
        let switched = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "label CONTAINS %@", "account-b"), object: switchAccount
        )
        guard XCTWaiter.wait(for: [switched], timeout: 10) == .completed else {
            XCTFail("Account switch did not select account-b; current label: \(switchAccount.label)")
            return
        }
        XCTAssertTrue(v2Play.waitForExistence(timeout: 10), "Account switch must stop active playback")
        let counter = app.descendants(matching: .any)["motion-counter"].firstMatch
        XCTAssertTrue(counter.waitForExistence(timeout: 10))
        let reset = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "label BEGINSWITH %@", "0:00"), object: counter
        )
        XCTAssertEqual(XCTWaiter.wait(for: [reset], timeout: 10), .completed,
                       "Account switch must reset timeline counter to 0:00, got: \(counter.label)")
    }

    /// Actual normal-host phone chrome. Retain the full simulator PNGs in the
    /// existing xcresult, like the synthetic map captures above. Never capture
    /// a signed-in or populated personal simulator, or a physical device.
    func testLocalNativeChromeSettingsAndFlightRoutes() throws {
#if targetEnvironment(simulator)
        // The real launcher passes this only from a new GitHub-hosted CI VM,
        // never from a developer's simulator or a caller-selected simulator.
        // Skip *before* launching an app: XCTest may take its own failure captures.
        guard ProcessInfo.processInfo.environment["TRIPVENTORY_NATIVE_CHROME_EVIDENCE"] == "github-hosted-ephemeral-v1" else {
            throw XCTSkip("Native chrome screenshots require the isolated hosted CI simulator")
        }
        let app = XCUIApplication()
        app.launch()
        guard app.staticTexts["Your travel in numbers"].waitForExistence(timeout: 30) else {
            XCTFail("Normal local Overview must launch before native chrome evidence")
            return
        }
        let worldmark = app.descendants(matching: .any)["overview-worldmark"].firstMatch
        try XCTSkipIf(worldmark.exists, "Native screenshot evidence requires an empty local simulator")

        // Check the actual account row before attaching anything. This also
        // rejects an authenticated, non-local simulator even if it has no trips.
        let settings = chromeElement(app, id: "navigation-options", label: "Settings")
        guard chromeFramed(settings, in: app) else { return }
        settings.tap()
        let settingsBack = chromeElement(app, id: "settings-back", label: "Back")
        let settingsHeading = chromeElement(app, id: "settings-heading", label: "Settings")
        guard settingsHeading.waitForExistence(timeout: 15) else {
            XCTFail("Settings must be a real destination, not a navigation overlay")
            return
        }
        try requireChromeLocalSession(app)
        guard chromeFramed(settingsBack, in: app) else { return }
        settingsBack.tap()
        guard app.staticTexts["Your travel in numbers"].waitForExistence(timeout: 20) else {
            XCTFail("The local account check must return to Overview")
            return
        }

        // Verify there is no visible personal flight history before attaching
        // any frame, including Settings or Explore.
        let flights = chromeElement(app, id: "navigation-flights", label: "Flights")
        guard chromeFramed(flights, in: app) else { return }
        flights.tap()
        let addFlight = chromeElement(app, id: "open-flight-editor", label: "Add a flight")
        guard chromeFramed(addFlight, in: app) else { return }
        try requireChromeUnpopulatedFlights(app)

        let explore = chromeElement(app, id: "navigation-explore", label: "Explore")
        guard chromeFramed(explore, in: app) else { return }
        explore.tap()
        let exploreMap = chromeElement(app, id: "explore-sight-map", label: "Explore map")
        let exploreSettings = chromeElement(app, id: "navigation-options", label: "Settings")
        guard exploreMap.waitForExistence(timeout: 20),
              chromeFramed(exploreSettings, in: app), chromeFramed(explore, in: app) else {
            XCTFail("Explore map and the real compact header must be visible")
            return
        }
        attachChrome("Native chrome Explore status bar and bottom navigation")

        // The Settings destination must restore the actual Explore route.
        exploreSettings.tap()
        guard settingsHeading.waitForExistence(timeout: 15), chromeFramed(settingsBack, in: app),
              chromeFramed(settingsHeading, in: app, actionable: false) else { return }
        try requireChromeLocalSession(app)
        attachChrome("Native chrome Settings local session")
        settingsBack.tap()
        guard exploreMap.waitForExistence(timeout: 20), chromeFramed(exploreSettings, in: app) else { return }
        attachChrome("Native chrome Explore restored by Settings Back")

        guard chromeFramed(flights, in: app) else { return }
        flights.tap()
        guard chromeFramed(addFlight, in: app) else { return }
        try requireChromeUnpopulatedFlights(app)
        addFlight.tap()
        let origin = chromeElement(app, id: "origin-airport-field", label: "Origin airport or flight number")
        guard chromeFramed(origin, in: app) else { return }
        let flightFields = app.textFields
        for index in 0..<flightFields.count {
            let field = flightFields.element(boundBy: index)
            if let value = field.value as? String, !value.isEmpty {
                try XCTSkipUnless(value == field.placeholderValue,
                                  "Native editor evidence cannot retain a personal entered field")
            }
        }
        attachChrome("Native chrome blank Add flight editor")
        let closeEditor = chromeElement(app, id: "close-flight-editor", label: "Close")
        guard chromeFramed(closeEditor, in: app) else { return }
        closeEditor.tap()
        XCTAssertTrue(addFlight.waitForExistence(timeout: 15), "Closing the editor must restore Flights")

        let importFlights = chromeElement(app, id: "open-flight-import", label: "Import flights")
        guard chromeFramed(importFlights, in: app) else { return }
        importFlights.tap()
        let importBack = chromeElement(app, id: "flight-import-back", label: "Back to flights")
        guard chromeFramed(importBack, in: app) else { return }
        XCTAssertFalse(flights.exists, "Focused import must remove the global navigation")
        attachChrome("Native chrome focused Import status bar")
        importBack.tap()
        guard chromeFramed(addFlight, in: app), chromeFramed(flights, in: app) else { return }
        XCTAssertFalse(importBack.exists)
        attachChrome("Native chrome Flights restored after Import Back")
#else
        throw XCTSkip("Native chrome attachments are simulator-only")
#endif
    }

    private func requireChromeLocalSession(_ app: XCUIApplication) throws {
        let local = chromeElement(app, id: "settings-account-display-name", label: "Local session")
        let signOut = app.descendants(matching: .any).matching(
            NSPredicate(format: "identifier == %@ OR label == %@", "settings-sign-out", "Sign out")
        ).firstMatch
        try XCTSkipUnless(local.waitForExistence(timeout: 5) && local.label == "Local session" && !signOut.exists,
                          "Native screenshot evidence requires an unsigned local account")
        try XCTSkipUnless(local.isHittable || app.frame.contains(local.frame),
                          "The local-session marker must be on the actual Settings screen")
    }

    private func requireChromeUnpopulatedFlights(_ app: XCUIApplication) throws {
        let flightRows = app.descendants(matching: .any).matching(
            NSPredicate(format: "identifier BEGINSWITH %@", "flight-item-")
        )
        try XCTSkipIf(flightRows.firstMatch.exists, "Native screenshot evidence cannot include personal flights")
        let total = app.descendants(matching: .any)["flight-history-total"].firstMatch
        if total.exists {
            // Unknown offline history is not asserted to be empty; it is an
            // honest empty-visible state, and we never open a saved record.
            try XCTSkipUnless(["0 flights", "—"].contains(total.label),
                              "Native screenshot evidence requires unpopulated visible flight history")
        }
    }

    /// Prefer the shared Compose accessibility identifier; use the existing
    /// English accessible label when a native accessibility bridge omits it.
    private func chromeElement(_ app: XCUIApplication, id: String, label: String) -> XCUIElement {
        let identified = app.descendants(matching: .any)[id].firstMatch
        return identified.waitForExistence(timeout: 5) ? identified : app.descendants(matching: .any)[label].firstMatch
    }

    /// Capture the native window and status bar together from one accessibility
    /// snapshot, rather than asking the simulator to rebuild its AX tree for each
    /// property on every poll. If the bar is not embedded in that snapshot, the
    /// direct status-bar query preserves the existing native geometry check.
    private func chromeWindowGeometry(_ app: XCUIApplication) -> (window: CGRect, status: CGRect?) {
        func statusFrame(_ node: any XCUIElementSnapshot) -> CGRect? {
            if node.elementType == .statusBar && !node.frame.isEmpty { return node.frame }
            for child in node.children {
                if let frame = statusFrame(child) { return frame }
            }
            return nil
        }
        let snapshot = try? app.snapshot()
        if let snapshot, let frame = statusFrame(snapshot) { return (snapshot.frame, frame) }
        let status = app.statusBars.firstMatch
        return (snapshot?.frame ?? app.frame, status.exists ? status.frame : nil)
    }

    /// Require two real, identical native frames at least 350ms apart and,
    /// for controls, actual hit testing on each. Expensive window/status-bar
    /// queries do not belong inside every settlement poll: one poll alone can
    /// otherwise consume the 15-second budget on a loaded hosted simulator.
    /// Re-read native window geometry at the end so a changing OS inset cannot
    /// be hidden by the initial snapshot.
    private func chromeFramed(_ element: XCUIElement, in app: XCUIApplication, actionable: Bool = true) -> Bool {
        guard element.waitForExistence(timeout: 15) else {
            XCTFail("Missing native chrome element: \(element.debugDescription)")
            return false
        }
        let initial = chromeWindowGeometry(app)
        func safe(_ frame: CGRect, in geometry: (window: CGRect, status: CGRect?)) -> Bool {
            guard !frame.isEmpty, geometry.window.insetBy(dx: -1, dy: -1).contains(frame) else { return false }
            if let status = geometry.status, !status.isEmpty, frame.minY < status.maxY - 1 { return false }
            return true
        }
        var previous: CGRect?
        var stableSince: Date?
        var observation = "no element snapshot"
        let settled = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            guard let snapshot = try? element.snapshot() else {
                previous = nil
                stableSince = nil
                observation = "element disappeared"
                return false
            }
            let frame = snapshot.frame
            let hit = !actionable || element.isHittable
            observation = "frame=\(frame), hittable=\(hit), window=\(initial.window), status=\(String(describing: initial.status))"
            guard hit, safe(frame, in: initial) else {
                previous = nil
                stableSince = nil
                return false
            }
            if previous != frame {
                previous = frame
                stableSince = Date()
                return false
            }
            return stableSince.map { Date().timeIntervalSince($0) >= 0.35 } ?? false
        }, object: nil)
        guard XCTWaiter.wait(for: [settled], timeout: 15) == .completed, let stableFrame = previous else {
            XCTFail("Native chrome did not settle into a visible safe frame: \(element.debugDescription); \(observation)")
            return false
        }
        let final = chromeWindowGeometry(app)
        guard let snapshot = try? element.snapshot(), snapshot.frame == stableFrame,
              safe(snapshot.frame, in: final), !actionable || element.isHittable else {
            XCTFail("Native chrome changed or became unsafe immediately after settlement: \(element.debugDescription); stable=\(stableFrame), window=\(final.window), status=\(String(describing: final.status))")
            return false
        }
        return true
    }

    private func attachChrome(_ name: String) {
        let capture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        capture.name = name
        capture.lifetime = .keepAlways
        add(capture)
    }

    /// Compose exposes a scrollable host; use bounded screen gestures without tapping obscured elements.
    private func reveal(_ element: XCUIElement, in app: XCUIApplication, scrollingUp: Bool) -> Bool {
        for _ in 0..<5 {
            if element.isHittable { return true }
            if scrollingUp { app.swipeUp() } else { app.swipeDown() }
        }
        if element.isHittable { return true }
        XCTFail("Motion control is not hittable: \(element.debugDescription)")
        return false
    }
}
