import XCTest
import Foundation
import Dispatch

/// Native launch checks and opt-in synthetic MP4 verification.
final class TripventoryLaunchTests: XCTestCase {
    func testMoviePreviewLaunchesOnlyWithDebugArgument() {
        let app = XCUIApplication()
        app.launchArguments = ["-mp4-preview"]
        app.launch()
        XCTAssertTrue(app.staticTexts["movie-status"].waitForExistence(timeout: 20))
        let ready = app.buttons["movie-start"]
        let unsupported = app.staticTexts["Na tym urządzeniu eksport 4K jest niedostępny."]
        XCTAssertTrue(ready.waitForExistence(timeout: 8) || unsupported.exists)
    }

    #if !targetEnvironment(simulator)
    func testWrappedMovieOnPhone() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-mp4-preview"]
        app.launch()
        let start = app.buttons["movie-start"]
        try XCTSkipUnless(start.waitForExistence(timeout: 15), "No 4K profile offered")
        let offered = ["9:16", "4:5"].filter { app.buttons[$0].exists }
        XCTAssertFalse(offered.isEmpty)
        for label in offered {
            app.buttons[label].tap()
            start.tap()
            let cancel = app.buttons["movie-cancel"]
            XCTAssertTrue(cancel.waitForExistence(timeout: 10))
            cancel.tap()
            XCTAssertTrue(start.waitForExistence(timeout: 30))
            XCTAssertEqual(app.staticTexts["movie-status"].label, "Anulowano eksport.")
            start.tap()
            XCTAssertTrue(cancel.waitForExistence(timeout: 10))
            XCUIDevice.shared.press(.home)
            app.activate()
            XCTAssertTrue(start.waitForExistence(timeout: 600))
            XCTAssertTrue(app.staticTexts["movie-status"].label.contains("600 klatek"))
            XCTAssertTrue(app.buttons["Udostępnij"].exists)
            // Cancelling another export must leave the last verified movie available.
            start.tap()
            XCTAssertTrue(cancel.waitForExistence(timeout: 10))
            cancel.tap()
            XCTAssertTrue(start.waitForExistence(timeout: 30))
            XCTAssertEqual(app.staticTexts["movie-status"].label, "Anulowano eksport.")
            XCTAssertTrue(app.buttons["Udostępnij"].exists)
        }
    }
    #endif

    #if targetEnvironment(simulator)
    /// This route renders the real Travel Film panel and calls the real iOS
    /// profile probe. A synthetic route is the only input. No codec or hardware
    /// qualification is inferred from the presence of the controls.
    func testProductTravelFilmNativeProfileAndCancellation() throws {
        let app = XCUIApplication()
        app.launchArguments = ["--ui-test-travel-film-export"]
        app.launch()
        let elements = app.descendants(matching: .any)
        XCTAssertTrue(elements["native-export-fixture"].firstMatch.waitForExistence(timeout: 20))
        let preview = elements["travel-film-preview"].firstMatch
        XCTAssertTrue(preview.waitForExistence(timeout: 30), "Actual Travel Film must render")
        let fps = elements["travel-film-30"].firstMatch
        guard revealNativeExport(fps, in: app) else { return }
        fps.tap()
        let blur = elements["travel-film-blur"].firstMatch
        guard revealNativeExport(blur, in: app) else { return }
        blur.tap()
        let unsupported = elements["travel-film-native-unsupported"].firstMatch
        let save = elements["travel-film-native-save"].firstMatch
        let share = elements["travel-film-native-share"].firstMatch
        XCTAssertTrue(unsupported.waitForExistence(timeout: 15))
        guard revealNativeExportGroup([save, share, unsupported], in: app) else { return }
        XCTAssertFalse(save.isEnabled)
        XCTAssertFalse(share.isEnabled)
        XCTAssertTrue(unsupported.label.contains("motion blur"))
        attachChrome("Native Travel Film — unsupported blur, synthetic route")

        guard revealNativeExport(blur, in: app) else { return }
        blur.tap()
        guard revealNativeExportGroup([save, share], in: app) else { return }
        // Real AVFoundation capabilities differ across simulators. Fail unless
        // the UI either exposes both actions or reports an unavailable profile.
        if unsupported.exists {
            guard revealNativeExportGroup([save, share, unsupported], in: app) else { return }
            XCTAssertFalse(save.isEnabled)
            XCTAssertFalse(share.isEnabled)
            attachChrome("Native Travel Film — device profile unavailable, synthetic route")
            return
        }
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: share)
        XCTAssertEqual(XCTWaiter.wait(for: [enabled], timeout: 20), .completed)
        XCTAssertTrue(save.isEnabled)
        attachChrome("Native Travel Film — local Save and Share controls, synthetic route")
        guard revealNativeExport(share, in: app) else { return }
        share.tap()
        // The simulator can refuse encoding despite a positive capability
        // probe. That must surface failure, never a successful fake output.
        let cancel = elements["travel-film-native-cancel"].firstMatch
        let result = elements["travel-film-export-result"].firstMatch
        if cancel.waitForExistence(timeout: 8) {
            guard revealNativeExport(cancel, in: app) else { return }
            cancel.tap()
        }
        XCTAssertTrue(result.waitForExistence(timeout: 45), "Cancellation or actual unsupported encoder failure must be visible")
        guard revealNativeExport(result, in: app, actionable: false) else { return }
        XCTAssertTrue(result.label.contains("cancelled") || result.label.contains("could not finish"))
        attachChrome("Native Travel Film — cancelled or encoder refusal, synthetic route")
    }

    /// The real Wrapped studio/controller uses a non-writing store and a
    /// synthetic authority that cannot authorize a movie. Prove cancellation
    /// and unavailable/offline states; no simulated MP4 counts as evidence.
    func testProductWrappedNativeAuthorizationAndCancellation() throws {
        let app = XCUIApplication()
        app.launchArguments = ["--ui-test-wrapped-export"]
        app.launch()
        let elements = app.descendants(matching: .any)
        let capability = elements["wrapped-native-capability"].firstMatch
        XCTAssertTrue(capability.waitForExistence(timeout: 20))
        let preview = elements["motion-preview"].firstMatch
        XCTAssertTrue(preview.waitForExistence(timeout: 30))
        if capability.label.contains("unavailable") {
            let note = elements["motion-no-export"].firstMatch
            guard revealNativeExport(note, in: app, actionable: false) else { return }
            XCTAssertFalse(elements["motion-export-render"].firstMatch.exists)
            attachChrome("Native Wrapped — vector-only unavailable export, synthetic history")
            return
        }
        let profile = elements["motion-export-profile"].firstMatch
        guard revealNativeExport(profile, in: app, actionable: false) else { return }
        let render = elements["motion-export-render"].firstMatch
        let status = elements["motion-export-status"].firstMatch
        if !render.exists {
            guard revealNativeExport(status, in: app, actionable: false) else { return }
            XCTAssertTrue(status.label.contains("not available"))
            attachChrome("Native Wrapped — selected aspect ratio unavailable, synthetic history")
            return
        }
        let legacy = elements["motion-export-accept-legacy"].firstMatch
        if legacy.exists && !render.isEnabled {
            guard revealNativeExport(legacy, in: app) else { return }
            legacy.tap()
        }
        guard revealNativeExport(render, in: app) else { return }
        XCTAssertTrue(render.isEnabled)
        attachChrome("Native Wrapped — actual local export controls, synthetic history")
        render.tap()
        let cancel = elements["motion-export-cancel"].firstMatch
        guard revealNativeExport(cancel, in: app) else { return }
        cancel.tap()
        XCTAssertTrue(status.waitForExistence(timeout: 15))
        XCTAssertTrue(status.label.contains("cancelled"))
        guard revealNativeExport(status, in: app, actionable: false) else { return }
        attachChrome("Native Wrapped — cancelled authorization, synthetic history")
        guard revealNativeExport(render, in: app) else { return }
        let reenabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: render)
        XCTAssertEqual(XCTWaiter.wait(for: [reenabled], timeout: 15), .completed)
        render.tap()
        XCTAssertTrue(cancel.waitForExistence(timeout: 15))
        let refusal = elements["synthetic-refuse-revision"].firstMatch
        XCTAssertTrue(refusal.isHittable)
        refusal.tap()
        let offline = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS[c] %@", "offline"), object: status)
        XCTAssertEqual(XCTWaiter.wait(for: [offline], timeout: 15), .completed)
        guard revealNativeExport(status, in: app, actionable: false) else { return }
        XCTAssertFalse(elements["motion-export-save"].firstMatch.exists)
        XCTAssertFalse(elements["motion-export-share"].firstMatch.exists)
        attachChrome("Native Wrapped — offline authorization refusal, synthetic history")
    }

    private func nativeExportViewport(_ app: XCUIApplication) -> CGRect {
        let window = app.frame
        let header = app.descendants(matching: .any)["native-export-fixture"].firstMatch
        let refusal = app.descendants(matching: .any)["synthetic-refuse-revision"].firstMatch
        var top = window.minY + 45
        if header.exists { top = max(top, header.frame.maxY) }
        if refusal.exists { top = max(top, refusal.frame.maxY) }
        return CGRect(x: window.minX + 2, y: top, width: window.width - 4,
                      height: max(0, window.maxY - 45 - top))
    }

    /// The frame is evidence of the combined state, not three separate
    /// accessibility queries that may leave earlier controls outside the image.
    private func revealNativeExportGroup(_ controls: [XCUIElement], in app: XCUIApplication) -> Bool {
        guard controls.allSatisfy({ $0.waitForExistence(timeout: 20) }) else {
            XCTFail("Missing part of the actual export state")
            return false
        }
        for _ in 0..<10 {
            let viewport = nativeExportViewport(app)
            let frames = controls.map { $0.frame }
            if frames.allSatisfy({ !$0.isEmpty && viewport.contains($0) }) {
                guard controls.allSatisfy({ chromeFramed($0, in: app, actionable: false) }) else { return false }
                let settled = nativeExportViewport(app)
                guard controls.allSatisfy({ settled.contains($0.frame) }) else {
                    XCTFail("Combined export state moved outside the safe viewport before capture")
                    return false
                }
                return true
            }
            if let top = frames.map({ $0.minY }).min(), top < viewport.minY { app.swipeDown() }
            else { app.swipeUp() }
        }
        XCTFail("Combined native export state was not fully visible")
        return false
    }

    private func revealNativeExport(_ element: XCUIElement, in app: XCUIApplication, actionable: Bool = true) -> Bool {
        guard element.waitForExistence(timeout: 20) else {
            XCTFail("Missing real product export control")
            return false
        }
        for _ in 0..<10 {
            let frame = element.frame
            // Exclude the fixed synthetic fixture header and system chrome.
            let safe = nativeExportViewport(app)
            if !frame.isEmpty && safe.contains(frame) && (!actionable || element.isHittable) {
                return chromeFramed(element, in: app, actionable: actionable)
            }
            if frame.minY < safe.minY { app.swipeDown() } else { app.swipeUp() }
        }
        XCTFail("Product export control did not enter the safe viewport")
        return false
    }
    #endif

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
        XCTAssertTrue(chromeOverviewReady(app, timeout: 30),
                      "Overview must render its real atlas title and empty invitation or period figures")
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
        guard chromeOverviewReady(app, timeout: 30) else {
            XCTFail("Normal local Overview must launch before native chrome evidence")
            return
        }
        // This is a genuine OS permission alert from the previous failure.
        // Do not tap or suppress it: normal startup has no location user action.
        let locationAlert = XCUIApplication(bundleIdentifier: "com.apple.springboard")
            .alerts.matching(NSPredicate(format: "label CONTAINS[c] %@", "use your location")).firstMatch
        guard !locationAlert.waitForExistence(timeout: 3) else {
            XCTFail("Passive Overview launch unexpectedly requested location authorization")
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
        let settingsHeading = chromeElement(app, id: "settings-heading", label: "Settings", kind: .other)
        guard settingsHeading.waitForExistence(timeout: 15) else {
            XCTFail("Settings must be a real destination, not a navigation overlay")
            return
        }
        try requireChromeLocalSession(app)
        guard chromeFramed(settingsBack, in: app) else { return }
        settingsBack.tap()
        guard chromeOverviewReady(app, timeout: 20) else {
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
        let exploreMap = chromeElement(app, id: "explore-sight-map", label: "Explore map", kind: .other)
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
        // The extra Flights mode selector previously triggered iOS's whole-view
        // keyboard pan. Retain the actual safe header and controls before focus,
        // then require them to remain below the same native chrome after focus.
        let flightHeader = app.otherElements.matching(identifier: "global-header").firstMatch
        let flightHeaderOptions = chromeElement(app, id: "navigation-options", label: "Settings")
        let flightHeaderCapture = chromeElement(app, id: "global-quick-capture", label: "Add to your history")
        let modeBar = app.descendants(matching: .any).matching(identifier: "flights-mode-bar").firstMatch
        guard modeBar.waitForExistence(timeout: 15),
              chromeFramed(flightHeader, in: app, actionable: false),
              chromeFramed(flightHeaderOptions, in: app),
              chromeFramed(flightHeaderCapture, in: app) else {
            XCTFail("The actual Flights header, controls and mode selector must be visible before entry")
            return
        }
        let baseline = [flightHeader.frame, flightHeaderOptions.frame, flightHeaderCapture.frame]
        attachChrome("Native chrome Flights before keyboard")
        addFlight.tap()
        let origin = chromeElement(app, id: "origin-airport-field", label: "Origin airport or flight number", kind: .textView)
        guard origin.waitForExistence(timeout: 15) else {
            XCTFail("The actual origin field must open")
            return
        }
        XCTAssertFalse(modeBar.exists, "The focused phone editor must not include the mode selector")
        // A fresh simulator may show the keyboard's documented first-use QuickPath
        // tutorial. Dismiss only that identified OS keyboard tutorial, never a
        // location permission dialog. Then demand the real displayed keyboard.
        let quickPathTutorial = app.staticTexts.matching(NSPredicate(
            format: "label BEGINSWITH %@", "Speed up your typing by sliding your finger"
        )).firstMatch
        if quickPathTutorial.exists {
            let continueButton = app.buttons.matching(NSPredicate(format: "label == %@", "Continue"))
            guard continueButton.count == 1, continueButton.firstMatch.isHittable else {
                XCTFail("The native keyboard tutorial cannot be dismissed unambiguously")
                return
            }
            continueButton.firstMatch.tap()
            XCTAssertFalse(quickPathTutorial.exists, "Only the keyboard tutorial should be dismissed")
        }
        let keyboard = app.keyboards.firstMatch
        guard keyboard.waitForExistence(timeout: 15),
              chromeFramed(origin, in: app),
              chromeFramed(flightHeader, in: app, actionable: false),
              chromeFramed(flightHeaderOptions, in: app),
              chromeFramed(flightHeaderCapture, in: app) else {
            XCTFail("The actual keyboard, origin field and safe flight chrome must be visible together")
            return
        }
        let after = [flightHeader.frame, flightHeaderOptions.frame, flightHeaderCapture.frame]
        for (before, current) in zip(baseline, after) {
            XCTAssertGreaterThanOrEqual(current.minY, before.minY - 1,
                "Focusing the actual editor must not pan the header or controls under the status bar")
        }
        guard keyboard.exists, !keyboard.frame.isEmpty, app.frame.contains(keyboard.frame) else {
            XCTFail("The real software keyboard must remain present for editor evidence")
            return
        }
        XCTAssertLessThanOrEqual(origin.frame.maxY, keyboard.frame.minY + 1,
            "The complete actual origin field must be above the keyboard")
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
        XCTAssertTrue(modeBar.waitForExistence(timeout: 15), "Closing focused entry must restore all flight modes")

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

    /// Verify the real period-aware atlas and content without navigating to it.
    /// The title now includes the selected period; an exact old label is stale.
    private func chromeOverviewReady(_ app: XCUIApplication, timeout: TimeInterval) -> Bool {
        let title = app.staticTexts.matching(identifier: "overview-period-title").firstMatch
        guard title.waitForExistence(timeout: timeout) else { return false }
        let content = app.descendants(matching: .any).matching(NSPredicate(
            format: "identifier == %@ OR identifier == %@", "overview-empty-capture", "overview-period-headline"
        )).firstMatch
        let deadline = ProcessInfo.processInfo.systemUptime + 15
        repeat {
            // One real OR query, without a nested waiter interrupting AX
            // while it resolves an absent empty-state invitation.
            if content.exists, ProcessInfo.processInfo.systemUptime <= deadline { return true }
            guard ProcessInfo.processInfo.systemUptime + 0.35 <= deadline else { break }
            Thread.sleep(forTimeInterval: 0.35)
        } while ProcessInfo.processInfo.systemUptime < deadline
        return false
    }

    private func requireChromeLocalSession(_ app: XCUIApplication) throws {
        let local = chromeElement(app, id: "settings-account-display-name", label: "Local session", kind: .staticText)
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

    /// Native controls have stable accessibility identifiers. Query the actual
    /// control type first so a slow hosted simulator does not scan every node.
    /// Keep the identifier and English label fallbacks for bridge variations.
    private func chromeElement(
        _ app: XCUIApplication, id: String, label: String, kind: XCUIElement.ElementType = .button
    ) -> XCUIElement {
        let typed = app.descendants(matching: kind).matching(identifier: id).firstMatch
        if typed.waitForExistence(timeout: 5) { return typed }
        let identified = app.descendants(matching: .any)[id].firstMatch
        return identified.waitForExistence(timeout: 5) ? identified : app.descendants(matching: .any)[label].firstMatch
    }

    /// The actual native application frame and status bar, no synthetic insets.
    /// If XCTest does not expose a status bar, full-screen attachments still
    /// preserve OS chrome for visual review.
    private func chromeWindowGeometry(_ app: XCUIApplication) -> (window: CGRect, status: CGRect?) {
        let window = app.frame
        let status = app.statusBars.firstMatch
        return (window, status.exists ? status.frame : nil)
    }

    /// Verify two independently read native frames at least 350ms apart. A
    /// timed predicate waiter can interrupt the nested XCUI query itself
    /// (XCTFuture Code=1001 "Interrupted by waiter"), even while the control
    /// remains visible. Do not fetch an element snapshot or nest such a waiter.
    /// This test runs only on isolated hosted CI. A healthy, visible control
    /// can take tens of seconds for the simulator's separate hit/frame/window
    /// AX reads under load. Allow two complete observations within a bounded
    /// acquisition budget; this is not a product responsiveness benchmark.
    /// Both samples must still satisfy the safe-frame and real-hit invariants.
    private func chromeFramed(_ element: XCUIElement, in app: XCUIApplication, actionable: Bool = true) -> Bool {
        guard element.waitForExistence(timeout: 15) else {
            XCTFail("Missing native chrome element")
            return false
        }
        var observation = "no native frame"
        func sample() -> CGRect? {
            // Accessibility existence alone is not actionable proof. Both
            // observations must have the real native hit target.
            let hit = actionable ? element.isHittable : element.exists
            guard hit else {
                observation = actionable ? "native control is not hittable" : "native element is missing"
                return nil
            }
            let frame = element.frame
            let geometry = chromeWindowGeometry(app)
            observation = "frame=\(frame), hittable=\(hit), window=\(geometry.window), status=\(String(describing: geometry.status))"
            guard !frame.isEmpty, !frame.isNull, !frame.isInfinite,
                  !geometry.window.isEmpty, geometry.window.insetBy(dx: -1, dy: -1).contains(frame) else { return nil }
            if let status = geometry.status, !status.isEmpty, frame.minY < status.maxY - 1 { return nil }
            return frame
        }
        let deadline = ProcessInfo.processInfo.systemUptime + 120
        repeat {
            if let first = sample() {
                // Sleeps only the test runner; the app, layout and system chrome
                // keep running. This is a minimum separation between real samples,
                // not extra time given to an unverified control.
                guard ProcessInfo.processInfo.systemUptime + 0.35 <= deadline else { break }
                Thread.sleep(forTimeInterval: 0.35)
                guard ProcessInfo.processInfo.systemUptime <= deadline else { break }
                if let second = sample(), second == first,
                   ProcessInfo.processInfo.systemUptime <= deadline {
                    return true
                }
            } else {
                guard ProcessInfo.processInfo.systemUptime + 0.35 <= deadline else { break }
                Thread.sleep(forTimeInterval: 0.35)
            }
        } while ProcessInfo.processInfo.systemUptime < deadline
        XCTFail("Native chrome did not settle into a visible safe frame: \(observation)")
        return false
    }

    private func attachChrome(_ name: String) {
        let capture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        capture.name = name
        capture.lifetime = .keepAlways
        add(capture)
    }

    /// Actual native Compose rendering and physical taps with the Debug-only
    /// synthetic 200% Polish font fixture. Not a VoiceOver or device FPS claim.
    func testMappaLargePolishControlsAndCountrySelectionOnSimulator() {
        let app = XCUIApplication()
        app.launchArguments = ["--ui-test-mappa"]
        app.launch()
        func node(_ tag: String) -> XCUIElement { app.descendants(matching: .any)[tag].firstMatch }
        XCTAssertTrue(node("mappa-mode-atlas").waitForExistence(timeout: 25))
        let viewport = node("mappa-native-smoke-scroll")
        guard viewport.waitForExistence(timeout: 10) else { XCTFail("Missing native Mappa scroll viewport"); return }
        func full(_ tag: String, scrollingUp: Bool, touch: Bool = true) -> XCUIElement? {
            let item = node(tag)
            // Hittable alone allows a partly clipped target. Physically reveal the
            // complete target with a bounded number of scrolling gestures.
            for step in 0...5 {
                if item.exists {
                    let frame = item.frame
                    if !frame.isEmpty && viewport.frame.contains(frame) && app.frame.contains(frame) &&
                        (!touch || (item.isHittable && frame.width >= 47.5 && frame.height >= 47.5)) {
                        return item
                    }
                }
                if step < 5 {
                    // A center swipe can be captured by Mappa's transform gestures.
                    // Drag in the fixture's real 16pt side padding, outside the map.
                    let screen = viewport.frame
                    guard !screen.isEmpty, screen.width > 16, app.frame.contains(screen) else {
                        XCTFail("Native Mappa scroll viewport is unavailable: \(screen)")
                        return nil
                    }
                    var moveDown = scrollingUp
                    if item.exists {
                        let frame = item.frame
                        if !frame.isEmpty {
                            if frame.maxY > screen.maxY { moveDown = true }
                            else if frame.minY < screen.minY { moveDown = false }
                        }
                    }
                    let side = min(0.1, 8.0 / max(screen.width, 1.0))
                    let start = viewport.coordinate(withNormalizedOffset: CGVector(dx: side, dy: moveDown ? 0.78 : 0.22))
                    let end = viewport.coordinate(withNormalizedOffset: CGVector(dx: side, dy: moveDown ? 0.22 : 0.78))
                    start.press(forDuration: 0.05, thenDragTo: end)
                }
            }
            XCTFail("200% Mappa target is clipped or unavailable: \(tag), \(item.debugDescription)")
            return nil
        }
        guard full("mappa-mode-atlas", scrollingUp: false) != nil,
              let bubbles = full("mappa-mode-bubbles", scrollingUp: true) else { return }
        bubbles.tap()
        guard let bubbleTitle = full("mappa-view", scrollingUp: true, touch: false) else { return }
        XCTAssertTrue(bubbleTitle.label.contains("Kartogram Dorlinga"))
        guard let atlas = full("mappa-mode-atlas", scrollingUp: false) else { return }
        atlas.tap()
        guard full("mappa-mode-globe", scrollingUp: true) != nil,
              let atlasTitle = full("mappa-view", scrollingUp: true, touch: false) else { return }
        XCTAssertTrue(atlasTitle.label.contains("Dryfujące kontynenty"))
        for tag in ["mappa-dots", "mappa-out", "mappa-fit", "mappa-in", "mappa-visits", "mappa-days", "mappa-discoveries"] {
            guard full(tag, scrollingUp: true) != nil else { return }
        }
        guard let days = full("mappa-days", scrollingUp: false) else { return }
        days.tap()
        guard let dayRow = full("mappa-row-ITA", scrollingUp: true) else { return }
        XCTAssertTrue(dayRow.label.contains("Italy, 13 dni, Powszechna"))
        guard let visits = full("mappa-visits", scrollingUp: false) else { return }
        visits.tap()
        guard let row = full("mappa-row-ITA", scrollingUp: true) else { return }
        XCTAssertTrue(row.label.contains("Italy, 3 wizyty, Powszechna"))
        row.tap()
        guard let measure = full("mappa-country-measure", scrollingUp: false, touch: false) else { return }
        XCTAssertTrue(measure.label.contains("3 wizyty od 2006 roku"))
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = "mappa-native-polish-200-selected-country"
        attachment.lifetime = .keepAlways
        add(attachment)
        guard let close = full("overview-country-close", scrollingUp: false) else { return }
        close.tap()
        let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"),
                                                   object: node("mappa-country-measure"))
        XCTAssertEqual(XCTWaiter.wait(for: [dismissed], timeout: 10), .completed)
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

#if DEBUG
/// The exact app publication fence is also compiled into this test target.
/// These deterministic tests do not require a codec or pretend to qualify one.
final class MotionPublicationFenceTests: XCTestCase {
    private enum Failure: Error, Equatable { case expired, cancelled, duplicate, filesystem }

    func testExpiryBeforePublicationRetainsPriorResult() throws {
        let fence = MotionPublicationFence<Failure>()
        let files = FileManager.default
        let folder = files.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try files.createDirectory(at: folder, withIntermediateDirectories: false)
        defer { try? files.removeItem(at: folder) }
        let result = folder.appendingPathComponent("Wrapped.mp4")
        let pending = folder.appendingPathComponent("pending.mp4")
        try Data("previous".utf8).write(to: result)
        try Data("replacement".utf8).write(to: pending)
        XCTAssertTrue(fence.cancel(.expired))
        XCTAssertTrue(fence.cancel(.cancelled)) // first reason is immutable
        XCTAssertThrowsError(try fence.publish(alreadyPublished: .duplicate, validate: {}) {
            _ = try files.replaceItemAt(result, withItemAt: pending)
        }) { XCTAssertEqual($0 as? Failure, .expired) }
        XCTAssertEqual(try Data(contentsOf: result), Data("previous".utf8))
        XCTAssertEqual(try Data(contentsOf: pending), Data("replacement".utf8))
    }

    func testExpiryRacingAnInProgressAtomicPublicationCannotReportFailureAfterCommit() {
        let fence = MotionPublicationFence<Failure>()
        let entered = DispatchSemaphore(value: 0)
        let release = DispatchSemaphore(value: 0)
        let cancelling = DispatchSemaphore(value: 0)
        let published = expectation(description: "publication completed")
        let expired = expectation(description: "expiration resolved")
        DispatchQueue.global().async {
            defer { published.fulfill() }
            do {
                try fence.publish(alreadyPublished: .duplicate, validate: {}) {
                    entered.signal()
                    XCTAssertEqual(release.wait(timeout: .now() + 5), .success)
                }
            } catch { XCTFail("The reserved verified publication must succeed: \(error)") }
        }
        XCTAssertEqual(entered.wait(timeout: .now() + 5), .success)
        DispatchQueue.global().async {
            cancelling.signal()
            defer { expired.fulfill() }
            XCTAssertFalse(fence.cancel(.expired))
        }
        XCTAssertEqual(cancelling.wait(timeout: .now() + 5), .success)
        release.signal()
        wait(for: [published, expired], timeout: 10)
        XCTAssertThrowsError(try fence.publish(alreadyPublished: .duplicate, validate: {}) {
            XCTFail("A second publication must never run")
        }) { XCTAssertEqual($0 as? Failure, .duplicate) }
    }

    func testFailedFileReplacementDoesNotClaimSuccessOrPreventCancellation() {
        let fence = MotionPublicationFence<Failure>()
        XCTAssertThrowsError(try fence.publish(alreadyPublished: .duplicate, validate: {}) {
            throw Failure.filesystem
        }) { XCTAssertEqual($0 as? Failure, .filesystem) }
        XCTAssertTrue(fence.cancel(.expired))
        XCTAssertThrowsError(try fence.publish(alreadyPublished: .duplicate, validate: {}) {
            XCTFail("Failed then expired export cannot publish")
        }) { XCTAssertEqual($0 as? Failure, .expired) }
    }
}
#endif
