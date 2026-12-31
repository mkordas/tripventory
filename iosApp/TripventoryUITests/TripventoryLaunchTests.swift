import XCTest

/// Native launch smoke test only. Product UI, validation and networking remain in Kotlin.
final class TripventoryLaunchTests: XCTestCase {
    func testSharedComposeOverviewLaunches() {
        let app = XCUIApplication()
        app.launch()

        // The dashboard now has separate empty and populated layouts, and
        // the title includes the active period for returning travellers.
        // Confirm the real Overview screen, not only the old English exact title.
        let overview = app.descendants(matching: .any)["navigation-overview"].firstMatch
        guard overview.waitForExistence(timeout: 20) else {
            XCTFail("The shared Compose navigation must appear after the Xcode host launches")
            return
        }
        overview.tap()
        let title = app.descendants(matching: .any)["overview-period-title"].firstMatch
        let emptyCapture = app.descendants(matching: .any)["overview-empty-capture"].firstMatch
        let figures = app.descendants(matching: .any)["overview-period-headline"].firstMatch
        XCTAssertTrue(title.waitForExistence(timeout: 30), "The shared Overview atlas title must render")
        let realContent = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            emptyCapture.exists || figures.exists
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [realContent], timeout: 15), .completed,
                       "Overview must render its real empty invitation or period figures")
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
