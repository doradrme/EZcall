import XCTest

final class PairingUITests: XCTestCase {
    @MainActor
    func testCanDismissThePairingScannerOnTheSimulator() {
        let app = launch(language: "en")
        XCTAssertTrue(app.staticTexts["Link Your Android"].waitForExistence(timeout: 10))
        app.buttons["Scan QR Code"].tap()
        XCTAssertTrue(app.navigationBars["Scan QR Code"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Camera Unavailable"].exists)
        app.buttons["Cancel"].tap()
        XCTAssertTrue(app.buttons["Scan QR Code"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.navigationBars["Scan QR Code"].exists)
    }

    @MainActor
    func testPairingScreenSupportsPersianAtAnAccessibilityTextSize() {
        let app = launch(language: "fa", accessibilityText: true)
        let caption = app.staticTexts["اتصال به گوشی اندروید"]
        XCTAssertTrue(caption.waitForExistence(timeout: 10))
        let scan = app.buttons["اسکن کد QR"]
        XCTAssertTrue(scan.isHittable)
        scan.tap()
        XCTAssertTrue(app.buttons["لغو"].waitForExistence(timeout: 5))
        app.buttons["لغو"].tap()
        XCTAssertTrue(scan.waitForExistence(timeout: 5))
    }

    @MainActor
    func testFreshPairingOffersAccessorySetupAndCanBeCancelled() throws {
        guard #available(iOS 18, *) else { throw XCTSkip("AccessorySetupKit requires iOS 18") }
        let code = "xcall:v1:" + String(repeating: "A", count: 43)
        let app = launch(language: "en", pairingCode: code)
        XCTAssertTrue(app.buttons["Choose Android in Bluetooth"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["Connect Without Accessory Setup"].exists)
        app.buttons["Cancel"].tap()
        XCTAssertTrue(app.buttons["Scan QR Code"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Choose Android in Bluetooth"].exists)
    }

    @MainActor
    private func launch(language: String, accessibilityText: Bool = false, pairingCode: String? = nil) -> XCUIApplication {
        let app = XCUIApplication()
        continueAfterFailure = false
        app.launchArguments = ["--ui-testing-offline", "-ezcall.language", language, "-ezcall.minimumSupportedBuild", "0"]
        if accessibilityText {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        }
        if let pairingCode { app.launchEnvironment["EZCALL_UI_TEST_PAIR_CODE"] = pairingCode }
        app.launch()
        return app
    }
}
