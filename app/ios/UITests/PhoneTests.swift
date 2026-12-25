import XCTest

#if targetEnvironment(simulator)
final class PhoneTests: XCTestCase {
    @MainActor private func snapshot(_ name: String, app: XCUIApplication) {
        Thread.sleep(forTimeInterval: 0.6)
        let capture = XCTAttachment(screenshot: app.screenshot())
        capture.name = name
        capture.lifetime = .keepAlways
        add(capture)
    }

    @MainActor func testTwelveKeys() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-offlineUITest", "-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN"]
        app.launch()
        XCTAssertTrue(app.buttons["device"].waitForExistence(timeout: 15))
        for key in ["*", "1", "2", "3", "#"] { app.buttons[key].tap() }
        XCTAssertTrue(app.staticTexts["*123#"].exists)
        snapshot("service", app: app)
        app.buttons["拨打"].tap()
        XCTAssertTrue(app.buttons["扫码配对"].waitForExistence(timeout: 5))
        app.buttons["关闭"].tap()
        app.buttons["退格"].tap()
        XCTAssertTrue(app.staticTexts["*123"].exists)
        app.buttons["拨打"].tap()
        XCTAssertTrue(app.alerts.firstMatch.waitForExistence(timeout: 4))
        XCTAssertFalse(app.buttons["发送服务码"].exists)
    }

    @MainActor func testOfflineCall() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-offlineCallTest", "-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN"]
        app.launch()
        XCTAssertTrue(app.buttons["接听"].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["键盘"].exists)
        snapshot("ring", app: app)
        app.buttons["接听"].tap()
        XCTAssertTrue(app.buttons["键盘"].waitForExistence(timeout: 5))
        snapshot("active", app: app)
        app.buttons["静音"].tap()
        app.buttons["键盘"].tap()
        XCTAssertTrue(app.buttons["收起"].waitForExistence(timeout: 5))
        for key in "123456789*0#" { app.buttons[String(key)].tap() }
        XCTAssertFalse(app.staticTexts["123456789*0#"].exists)
        snapshot("keypad", app: app)
        app.buttons["收起"].tap()
        XCTAssertTrue(app.buttons["静音"].isSelected)
        app.buttons["键盘"].tap()
        app.buttons["挂断"].tap()
        XCTAssertTrue(app.buttons["device"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["退格"].exists)
    }

    @MainActor func testOfflinePhone() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-offlineUITest", "-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN"]
        app.launch()
        XCTAssertTrue(app.buttons["device"].waitForExistence(timeout: 15))
        snapshot("initial", app: app)
        XCTAssertFalse(app.buttons["退格"].exists)
        for digit in ["1", "0", "0", "8", "6", "5"] { app.buttons[digit].tap() }
        app.buttons["退格"].tap()
        XCTAssertTrue(app.staticTexts["10086"].exists)
        snapshot("digits", app: app)
        app.buttons["拨打"].tap()
        XCTAssertTrue(app.buttons["扫码配对"].waitForExistence(timeout: 5))
        snapshot("pair", app: app)
        app.buttons["关闭"].tap()
        XCTAssertTrue(app.staticTexts["10086"].waitForExistence(timeout: 4))
        app.buttons["device"].tap()
        app.buttons["离线体验"].tap()
        app.tabBars.buttons["通话记录"].tap()
        snapshot("calls", app: app)
        let callback = app.buttons.matching(NSPredicate(format: "label BEGINSWITH '10086'")).firstMatch
        callback.tap()
        let alert = app.alerts["离线体验不会拨打电话。"]
        XCTAssertTrue(alert.waitForExistence(timeout: 5))
        alert.buttons["好"].tap()
        app.buttons["发短信给 10086"].tap()
        XCTAssertTrue(app.staticTexts["查询余量"].waitForExistence(timeout: 4))
        app.navigationBars.buttons.firstMatch.tap()
        app.segmentedControls.buttons["未接"].tap()
        XCTAssertFalse(callback.exists)
        app.tabBars.buttons["短信"].tap()
        snapshot("messages", app: app)
        app.buttons.matching(NSPredicate(format: "label CONTAINS '10086'")).firstMatch.tap()
        XCTAssertTrue(app.staticTexts["查询余量"].waitForExistence(timeout: 4))
        snapshot("conversation", app: app)
        app.navigationBars.buttons.firstMatch.tap()
        app.tabBars.buttons["拨号"].tap()
        app.buttons["device"].tap()
        app.buttons["退出体验"].tap()
        XCTAssertTrue(app.buttons["device"].waitForExistence(timeout: 5))
    }
}
#endif
