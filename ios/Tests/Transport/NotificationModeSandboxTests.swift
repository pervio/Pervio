import XCTest
@testable import Pervio

/// The notification setting, end to end across the two halves that have to
/// agree: the commands the PHONE really sends (`PushTokenStore`, over a real
/// SSH connection, run by a real shell) and what the COMPUTER's real
/// `pervio-push` then decides to send.
///
/// Each half has its own tests — the command text is pinned in
/// PushTokenUploadTests, the script's behaviour in server/tests/test_push.py —
/// and each of those would stay green if the two disagreed about a directory
/// name, or if a quoting slip made the shell write somewhere else. This is the
/// test that would not: it files a token the way the app does and then asks
/// the script what it would send to that phone.
///
/// Uses the repo's throwaway sshd (see `SandboxEndpoint`): its `~` is the
/// sandbox's own, so nothing here touches a real `~/.pervio/push`; the script
/// is asked for a dry run, so nothing is sent anywhere.
@MainActor
final class NotificationModeSandboxTests: XCTestCase {

    private let secretTitle = "acme-merger · task finished"
    private let secretBody = "draft the layoff memo"
    private let thread = "pervio-run-0123456789ab"

    func testEachModeLeavesTheComputerSendingWhatTheSettingSays() async throws {
        let endpoint = try SandboxEndpoint.discover()
        let profile = endpoint.profile
        let device = "ios-notify-\(UUID().uuidString.prefix(8))"
        let suite = "pervio.notifysandbox.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)
        func store() -> PushTokenStore {
            PushTokenStore(ssh: SSHService(), defaults: defaults, deviceId: device)
        }

        // A second connection to look with — the store opens and closes its own.
        let look = SSHService()
        try await look.connect(profile: profile, secret: endpoint.privateKey)
        // The sandbox is shared: leave its language file as it was found.
        let langBefore = try await look.runCommand(
            "[ -e ~/.pervio/push/lang ] && cat ~/.pervio/push/lang || printf MISSING")
        func cleanUp() async {
            _ = try? await look.runCommand(
                "rm -f ~/.pervio/push/tokens/\(device) ~/.pervio/push/tokens-nocontent/\(device); "
                + (langBefore == "MISSING" ? "rm -f ~/.pervio/push/lang"
                   : "printf '%s' \(SSHService.shellQuote(langBefore)) > ~/.pervio/push/lang"))
            await look.disconnect()
        }

        let token = Data((0..<32).map { _ in UInt8.random(in: 0...255) })
        let hex = PushTokenStore.hex(token)

        /// Where the computer holds this phone's token: "full", "bare", "both" or "none".
        func held() async throws -> String {
            try await look.runCommand(
                "f=~/.pervio/push/tokens/\(device); b=~/.pervio/push/tokens-nocontent/\(device); "
                + "if [ -e $f ] && [ -e $b ]; then printf both; elif [ -e $f ]; then printf full; "
                + "elif [ -e $b ]; then printf bare; else printf none; fi")
        }
        /// What the computer's own pervio-push would send this phone, words and all.
        func wouldSend() async throws -> String {
            try await look.runCommand(
                "PERVIO_PUSH_GATEWAY=off \(profile.pushLauncher) dry-run"
                + " --title \(SSHService.shellQuote(secretTitle)) --body \(SSHService.shellQuote(secretBody))"
                + " --thread \(thread) --device \(device) 2>&1")
        }
        func alert(_ dump: String) -> [String: String]? {
            guard let line = dump.split(separator: "\n").last(where: { $0.hasPrefix("{") }),
                  let obj = try? JSONSerialization.jsonObject(with: Data(line.utf8)) as? [String: Any],
                  let aps = obj["aps"] as? [String: Any] else { return nil }
            return aps["alert"] as? [String: String]
        }

        do {
            // ── full: the words are sent, as they always were.
            let filed = await store().uploadIfNeeded(deviceToken: token, profile: profile,
                                                     secret: endpoint.privateKey, lang: "en", mode: .full)
            XCTAssertTrue(filed, "the computer must confirm the write (the SYNCED marker)")
            let heldFull = try await held()
            XCTAssertEqual(heldFull, "full")
            let onDisk = try await look.runCommand("cat ~/.pervio/push/tokens/\(device)")
            XCTAssertEqual(onDisk, hex, "byte for byte, no newline")
            let full = try await wouldSend()
            XCTAssertEqual(alert(full), ["title": secretTitle, "body": secretBody], full)

            // ── no content: moved, and the script sends the fixed sentence alone.
            let moved = await store().catchUp(profile: profile, secret: endpoint.privateKey,
                                              lang: "en", mode: .noContent)
            XCTAssertTrue(moved)
            let heldBare = try await held()
            XCTAssertEqual(heldBare, "bare", "in the no-content directory and gone from the other")
            let bare = try await wouldSend()
            XCTAssertEqual(alert(bare), ["body": "A task has an update. Open Pervio to see its status."], bare)
            for word in ["acme", "merger", "layoff", "memo"] {
                XCTAssertFalse(bare.contains(word), "none of the caller's words: \(bare)")
            }
            XCTAssertTrue(bare.contains("\"thread-id\":\"\(thread)\""),
                          "the thread stays, so a tap still opens the conversation: \(bare)")

            // ── the phone's language decides the sentence (the same file, the same rule).
            let relang = await store().resyncLanguageIfNeeded(profile: profile, secret: endpoint.privateKey,
                                                              lang: "zh", mode: .noContent)
            XCTAssertTrue(relang)
            let zh = try await wouldSend()
            XCTAssertEqual(alert(zh), ["body": "任务状态有更新，打开 Pervio 查看。"], zh)

            // ── only when opened: nothing of this phone's is left, and nothing is sent.
            let gone = await store().catchUp(profile: profile, secret: endpoint.privateKey,
                                             lang: "zh", mode: .onOpen)
            XCTAssertTrue(gone)
            let heldNone = try await held()
            XCTAssertEqual(heldNone, "none")
            let nothing = try await wouldSend()
            XCTAssertFalse(nothing.contains("POST "), "no request at all: \(nothing)")
            XCTAssertTrue(nothing.contains("no token on file for device \(device)"), nothing)

            // ── and back: the token returns, full.
            let back = await store().uploadIfNeeded(deviceToken: token, profile: profile,
                                                    secret: endpoint.privateKey, lang: "en", mode: .full)
            XCTAssertTrue(back)
            let heldAgain = try await held()
            XCTAssertEqual(heldAgain, "full")
        } catch {
            await cleanUp()
            throw error
        }
        await cleanUp()
    }
}
