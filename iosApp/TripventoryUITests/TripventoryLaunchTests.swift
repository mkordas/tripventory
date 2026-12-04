import XCTest

/// Native launch smoke test only. Product UI, validation and networking remain in Kotlin.
final class TripventoryLaunchTests: XCTestCase {
    func testSharedComposeAddFlightScreenLaunches() {
        let app = XCUIApplication()
        app.launch()

        XCTAssertTrue(
            app.staticTexts["Collect the world."].waitForExistence(timeout: 30),
            "The shared Compose screen should appear after the Xcode host launches"
        )
        XCTAssertTrue(app.staticTexts["Add a flight"].exists)
    }
}
