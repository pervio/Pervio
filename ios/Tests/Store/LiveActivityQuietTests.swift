import XCTest
@testable import Pervio

/// The Lock Screen card (and the Dynamic Island) says what the work is only to
/// someone who chose notifications with content. With "no content" it is
/// "Pervio", its status, the timer and the trail — not the first words of the
/// task, the project's name, or the command being run (2026-11-29: the card
/// showed the task's first 60 characters whatever the setting).
final class LiveActivityQuietTests: XCTestCase {
    private func shown(_ mode: NotificationMode) -> RunLiveActivityController.Shown {
        RunLiveActivityController.shown(project: "acme-billing", preview: "把 X 客户合同里的违约金改成 5%",
                                        detail: "Edit contract.md", toolLine: "Bash · npm test",
                                        toolIcon: "terminal", mode: mode)
    }

    func testFullNotificationsShowTheWork() {
        XCTAssertEqual(shown(.full), .init(project: "acme-billing", preview: "把 X 客户合同里的违约金改成 5%",
                                           detail: "Edit contract.md", toolLine: "Bash · npm test", toolIcon: "terminal"))
    }

    func testNoContentShowsNoneOfIt() {
        XCTAssertEqual(shown(.noContent), .init(project: "Pervio", preview: "", detail: "", toolLine: "", toolIcon: ""))
        // "Only when opened" starts no card at all; were one shown, it would be just as quiet.
        XCTAssertEqual(shown(.onOpen), .init(project: "Pervio", preview: "", detail: "", toolLine: "", toolIcon: ""))
    }

    /// Every way into the card goes through the one rule: the controller's own
    /// `start` and `update` (read from its source), not each caller remembering it.
    func testTheControllerAsksTheRuleOnEveryWayIn() throws {
        let source = URL(fileURLWithPath: "\(#filePath)")
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("Sources/Services/RunLiveActivityController.swift")
        let text = try String(contentsOf: source, encoding: .utf8)
        XCTAssertEqual(text.components(separatedBy: "Self.shown(").count - 1, 2, "start and update each ask")
        XCTAssertTrue(text.contains("RunActivityAttributes(project: shown.project, preview: shown.preview,"))
        XCTAssertEqual(text.components(separatedBy: "detail: shown.detail,").count - 1, 2)
    }
}
