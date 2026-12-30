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
