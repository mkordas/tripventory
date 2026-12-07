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
}
