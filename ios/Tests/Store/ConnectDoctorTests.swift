import XCTest
import SwiftUI
import UIKit
@testable import Pervio

/// 首连体检(roadmap 3.3)的裁定逻辑。这些钉子保证:体检永远说人话、永远
/// 诚实 —— 探针没跑到的项标"跳过"而不是猜,登录态只说"似乎",分类不了的
/// SSH 错误原样端出而不是硬套一个病名。
@MainActor
final class ConnectDoctorTests: XCTestCase {

    // The zh copy pins in this suite predate the English default flip
    // (2026-09-01): an ABSENT language key used to mean Chinese and now means
    // English. Pin zh explicitly; put the user's real setting back afterwards.
    private var savedLang: Any?
    override func setUp() {
        super.setUp()
        savedLang = UserDefaults.standard.object(forKey: PromptLanguage.defaultsKey)
        UserDefaults.standard.set("zh", forKey: PromptLanguage.defaultsKey)
    }
    override func tearDown() {
        if let savedLang { UserDefaults.standard.set(savedLang, forKey: PromptLanguage.defaultsKey) }
        else { UserDefaults.standard.removeObject(forKey: PromptLanguage.defaultsKey) }
        super.tearDown()
    }

    private func kv(_ claude: String, creds: String, python: String,
                    scripts: String = "yes", codex: String = "", cursor: String = "", antigravity: String = "") -> String {
        """
        CLAUDE=\(claude)
        CREDS=\(creds)
        CODEX=\(codex)
        CURSOR=\(cursor)
        ANTIGRAVITY=\(antigravity)
        PYTHON=\(python)
        SCRIPTS=\(scripts)
        """
    }

    func testHealthyMachinePassesEverything() {
        let checks = ConnectDoctor.judge(probeOutput:
            kv("/opt/homebrew/bin/claude", creds: "yes", python: "/usr/bin/python3",
               codex: "/opt/homebrew/bin/codex", cursor: "/Users/me/.local/bin/agent", antigravity: "/opt/homebrew/bin/agy"))
        XCTAssertEqual(checks.map(\.id), ["claude", "creds", "codex", "cursor", "antigravity", "python"])
        XCTAssertTrue(checks.allSatisfy { $0.verdict == .pass })
        // The pass detail for an agent is the PATH — evidence, not applause.
        XCTAssertEqual(checks[0].detail, "/opt/homebrew/bin/claude")
        XCTAssertEqual(checks[2].detail, "/opt/homebrew/bin/codex")
        XCTAssertEqual(checks[3].detail, "/Users/me/.local/bin/agent")
        XCTAssertEqual(checks[4].detail, "/opt/homebrew/bin/agy")
    }

    /// The fourth agent (2026-12-07): a computer with Antigravity alone is not
    /// a faulty one, and with none at all its row says how to install it too.
    func testAntigravityAloneIsNotAFault() {
        let checks = ConnectDoctor.judge(probeOutput:
            kv("", creds: "no", python: "/usr/bin/python3", antigravity: "/opt/homebrew/bin/agy"))
        XCTAssertEqual(checks.map(\.id), ["claude", "codex", "cursor", "antigravity", "python"])
        XCTAssertFalse(checks.contains { $0.verdict == .fail }, "\(checks.map { "\($0.id) \($0.verdict)" })")
        XCTAssertEqual(checks[3].verdict, .pass)
        XCTAssertEqual(checks[3].detail, "/opt/homebrew/bin/agy")
        let none = ConnectDoctor.judge(probeOutput: kv("", creds: "no", python: "/usr/bin/python3"))
        let row = none.first { $0.id == "antigravity" }
        XCTAssertEqual(row?.verdict, .fail)
        XCTAssertTrue((row?.detail ?? "").components(separatedBy: "\n").contains("brew install --cask antigravity-cli"), row?.detail ?? "")
        XCTAssertTrue(ConnectDoctor.probeCommand.contains("echo \"ANTIGRAVITY=$(find_cli agy)\""))
    }

    /// A computer with Codex alone read a red
    /// "Claude Code not installed", though every conversation on it worked —
    /// and when the checkup opens because a page could not read the computer,
    /// that red row points at the wrong cause. One agent is enough.
    func testCodexAloneIsNotAFault() {
        let checks = ConnectDoctor.judge(probeOutput:
            kv("", creds: "yes", python: "/usr/bin/python3", codex: "/Users/me/.local/bin/codex"))
        XCTAssertEqual(checks.map(\.id), ["claude", "codex", "cursor", "antigravity", "python"], "no login row for a Claude that is not there")
        XCTAssertFalse(checks.contains { $0.verdict == .fail }, "\(checks.map { "\($0.id) \($0.verdict)" })")
        XCTAssertEqual(checks[0].verdict, .note)
        XCTAssertEqual(checks[0].detail, L.doctorAgentAbsent())
        XCTAssertEqual(checks[1].detail, "/Users/me/.local/bin/codex")
        XCTAssertEqual(checks[2].verdict, .note)
    }

    /// No agent at all: every agent row is red and says how to install it, the
    /// first one that any one of the three will do.
    func testNoAgentAtAllIsRedWithHowToInstallEach() {
        let checks = ConnectDoctor.judge(probeOutput: kv("", creds: "no", python: "/usr/bin/python3"))
        XCTAssertEqual(checks.map(\.id), ["claude", "codex", "cursor", "antigravity", "python"])
        XCTAssertEqual(checks.prefix(4).map(\.verdict), [.fail, .fail, .fail, .fail])
        XCTAssertTrue(checks[0].detail.contains("至少要装一个"), checks[0].detail)
        // Each install command is a line of its own: nothing before or after it to be copied along with it.
        func lines(_ c: ConnectDoctor.Check) -> [String] { c.detail.components(separatedBy: "\n") }
        XCTAssertTrue(lines(checks[0]).contains("npm install -g @anthropic-ai/claude-code"), checks[0].detail)
        XCTAssertTrue(lines(checks[1]).contains("npm install -g @openai/codex"), checks[1].detail)
        XCTAssertTrue(lines(checks[1]).contains("brew install --cask codex"), checks[1].detail)
        XCTAssertEqual(lines(checks[2]).last, "curl https://cursor.com/install -fsS | bash", checks[2].detail)
    }

    func testSignedOutClaudeGetsTheSignInInstruction() {
        // Claude the one agent there: not signed in is the reason nothing works.
        let alone = ConnectDoctor.judge(probeOutput:
            kv("/usr/local/bin/claude", creds: "no", python: "/usr/bin/python3"))
        XCTAssertEqual(alone[1].id, "creds")
        XCTAssertEqual(alone[1].verdict, .fail)
        XCTAssertTrue(alone[1].detail.contains("claude"))
        // Another agent there: worth knowing, not a fault.
        for (codex, cursor) in [("/opt/homebrew/bin/codex", ""), ("", "/Users/me/.local/bin/agent")] {
            let checks = ConnectDoctor.judge(probeOutput:
                kv("/usr/local/bin/claude", creds: "no", python: "/usr/bin/python3", codex: codex, cursor: cursor))
            XCTAssertEqual(checks[1].verdict, .note)
            XCTAssertEqual(checks[1].detail, L.doctorCredsOptional())
            XCTAssertFalse(checks.contains { $0.verdict == .fail })
        }
    }

    func testMissingPythonNamesTheFix() {
        let checks = ConnectDoctor.judge(probeOutput:
            kv("/usr/local/bin/claude", creds: "yes", python: ""))
        let python = try? XCTUnwrap(checks.first { $0.id == "python" })
        XCTAssertEqual(python?.verdict, .fail)
        XCTAssertTrue((python?.detail ?? "").contains("xcode-select"))
    }

    /// The cases both apps are held to (ConnectDoctorCases.json, read by the
    /// Android app's ConnectDoctorTest too): the same answer from a computer
    /// makes the same rows, in the same order, on both.
    func testTheSharedCasesJudgeTheSame() throws {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "ConnectDoctorCases", withExtension: "json"))
        let doc = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try XCTUnwrap(doc["cases"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 16)
        func word(_ v: ConnectDoctor.Verdict) -> String {
            switch v { case .pass: return "pass"; case .fail: return "fail"; case .skipped: return "skipped"; case .note: return "note" }
        }
        for c in cases {
            let name = try XCTUnwrap(c["name"] as? String)
            let probe = try XCTUnwrap(c["probe"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [[String]])
            let got = ConnectDoctor.judge(probeOutput: probe).map { [$0.id, word($0.verdict)] }
            XCTAssertEqual(got, expect, name)
        }
    }

    /// The whole checkup through its SSH seam: a computer that cannot be
    /// reached guesses at no agent; one with Codex alone comes out with no red.
    func testTheWholeCheckupNamesEveryAgentRow() async {
        let refused = FakeSSH()
        refused.connectError = SSHService.ConnectionError(message: "Connection refused")
        let a = ConnectDoctor(ssh: refused)
        await a.run(profile: ServerProfile(), secret: "")
        XCTAssertEqual(a.checks.map(\.id), ["ssh", "claude", "codex", "cursor", "antigravity", "python"])
        XCTAssertEqual(a.checks.map(\.verdict), [.fail, .skipped, .skipped, .skipped, .skipped, .skipped])

        let codexOnly = FakeSSH()
        codexOnly.script("PERVIO_PROBE", "CLAUDE=\nCREDS=no\nCODEX=/Users/me/.local/bin/codex\nCURSOR=\nPYTHON=/usr/bin/python3\nSCRIPTS=yes\n")
        let b = ConnectDoctor(ssh: codexOnly)
        await b.run(profile: ServerProfile(), secret: "")
        XCTAssertEqual(b.checks.map(\.id), ["ssh", "claude", "codex", "cursor", "antigravity", "python"])
        XCTAssertEqual(b.checks.map(\.verdict), [.pass, .note, .pass, .note, .note, .pass])
    }

    /// Codex and Cursor are looked for by the names the launcher starts them
    /// by (pervio-chat `engines`): `codex`; `agent`, then Cursor's older name.
    func testCodexAndCursorAreLookedForByTheLaunchersNames() throws {
        let launcher = URL(fileURLWithPath: "\(#filePath)")
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("server/bin/pervio-chat")
        let script = try String(contentsOf: launcher, encoding: .utf8)
        XCTAssertTrue(script.contains("\"$(find_cli codex)\""))
        XCTAssertTrue(script.contains("cur=\"$(find_cli agent)\"; [[ -z \"$cur\" ]] && cur=\"$(find_cli cursor-agent)\""))
        let probe = ConnectDoctor.probeCommand
        XCTAssertTrue(probe.contains("echo \"CODEX=$(find_cli codex)\""))
        XCTAssertTrue(probe.contains("cur=\"$(find_cli agent)\"; [ -n \"$cur\" ] || cur=\"$(find_cli cursor-agent)\""))
        XCTAssertTrue(probe.contains("echo \"CURSOR=$cur\""))
    }

    /// Pictures of the page for looking at: a computer with Codex alone (no
    /// red; Claude and Cursor grey), and one with no agent at all. Written
    /// outside ~/Documents (the simulator writing there wedges on a prompt).
    func testThePageDraws() async throws {
        // Kept only when asked for: `mkdir /private/tmp/pervio-ios-pictures` before the run. An ordinary run
        // draws the page (so a page that cannot be drawn still fails) and leaves nothing behind.
        let out = URL(fileURLWithPath: "/private/tmp/pervio-ios-pictures")
        let keep = FileManager.default.fileExists(atPath: out.path)
        for (name, probe) in [("codex-only", "CLAUDE=\nCREDS=no\nCODEX=/Users/me/.local/bin/codex\nCURSOR=\nPYTHON=/usr/bin/python3\nSCRIPTS=yes\n"),
                              ("no-agent", "CLAUDE=\nCREDS=no\nCODEX=\nCURSOR=\nPYTHON=/usr/bin/python3\nSCRIPTS=yes\n")] {
            let ssh = FakeSSH()
            ssh.script("PERVIO_PROBE", probe)
            let host = UIHostingController(rootView: ConnectDoctorView(profile: ServerProfile(), secret: "", ssh: ssh).environment(\.colorScheme, .dark))
            let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
            let w = scene.map { UIWindow(windowScene: $0) } ?? UIWindow(frame: .zero)
            w.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            w.rootViewController = host
            w.makeKeyAndVisible()
            host.view.frame = w.bounds
            try await Task.sleep(nanoseconds: 1_200_000_000)
            let picture = UIGraphicsImageRenderer(bounds: w.bounds).image { _ in w.drawHierarchy(in: w.bounds, afterScreenUpdates: true) }
            XCTAssertNotNil(picture.pngData(), name)
            if keep { try picture.pngData()?.write(to: out.appendingPathComponent("doctor-\(name).png")) }
            w.isHidden = true
        }
    }

    func testUnpavedScriptsAreForecastNotFailure() {
        let checks = ConnectDoctor.judge(probeOutput:
            kv("/usr/local/bin/claude", creds: "yes", python: "/usr/bin/python3", scripts: "no"))
        let scripts = checks.first { $0.id == "scripts" }
        XCTAssertEqual(scripts?.verdict, .pass)
        XCTAssertTrue((scripts?.detail ?? "").contains("自动"))
    }

    func testGarbageProbeOutputFailsEverythingLoudly() {
        // A dead exec channel or hostile output must not fake a healthy verdict.
        let checks = ConnectDoctor.judge(probeOutput: "segfault nonsense")
        XCTAssertEqual(checks.first { $0.id == "claude" }?.verdict, .fail)
        XCTAssertEqual(checks.first { $0.id == "codex" }?.verdict, .fail)
        XCTAssertEqual(checks.first { $0.id == "cursor" }?.verdict, .fail)
        XCTAssertEqual(checks.first { $0.id == "python" }?.verdict, .fail)
    }

    func testSSHFailureClassification() {
        let refused = ConnectDoctor.sshFailure(
            SSHService.ConnectionError(message: "Connection refused by peer"))
        XCTAssertTrue(refused.detail.contains("远程登录"))

        let timeout = ConnectDoctor.sshFailure(
            SSHService.ConnectionError(message: "operation timed out"))
        XCTAssertTrue(timeout.detail.contains("同一个网络"))

        let auth = ConnectDoctor.sshFailure(
            SSHService.ConnectionError(message: "all authentication methods failed"))
        XCTAssertTrue(auth.detail.contains("凭据"))

        // Unknown errors surface verbatim — the raw message must survive.
        let weird = ConnectDoctor.sshFailure(
            SSHService.ConnectionError(message: "flux capacitor misaligned"))
        XCTAssertEqual(weird.verdict, .fail)
        XCTAssertTrue(weird.detail.contains("flux capacitor misaligned"))
    }

    func testProbeCommandIsPlainShellWithAllKeys() {
        // The probe must run on a VIRGIN Mac: no helper scripts, no bashisms
        // beyond command -v, and every key the judge reads must be emitted.
        let cmd = ConnectDoctor.probeCommand
        for key in ["CLAUDE=", "CREDS=", "CODEX=", "CURSOR=", "ANTIGRAVITY=", "PYTHON=", "SCRIPTS="] {
            XCTAssertTrue(cmd.contains(key), key)
        }
        XCTAssertFalse(cmd.contains(".pervio/bin/pervio-"), "must not depend on paved scripts")
    }

    /// The checkup must find `claude` wherever the launcher finds it — or it
    /// calls a Mac the app is working on "not installed". It did: its own
    /// three folders did not include ~/.local/bin, where Claude Code's
    /// installer puts it (the person's screenshot, 2026-11-22). This reads the
    /// launcher's own list (server/bin/pervio-chat, `find_cli`) and holds the
    /// probe to every place on it, and to the login-shell fallback after it.
    func testTheCheckupLooksForClaudeWhereTheLauncherLooks() throws {
        let launcher = URL(fileURLWithPath: "\(#filePath)")
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("server/bin/pervio-chat")
        let script = try String(contentsOf: launcher, encoding: .utf8)
        let start = try XCTUnwrap(script.range(of: "find_cli() {"))
        let body = String(script[start.upperBound...].prefix(4000))
        let loop = try XCTUnwrap(body.range(of: "for c in "))
        let end = try XCTUnwrap(body.range(of: "; do", range: loop.upperBound..<body.endIndex))
        let places = body[loop.upperBound..<end.lowerBound]
            .replacingOccurrences(of: "\\\n", with: " ")
            .split(whereSeparator: { $0 == " " || $0 == "\n" }).map(String.init).filter { !$0.isEmpty }
        XCTAssertGreaterThan(places.count, 8, "could not read the launcher's list: \(places)")
        let probe = ConnectDoctor.probeCommand
        for place in places {
            let asProbeSaysIt = place.replacingOccurrences(of: "$name", with: "$1")
            XCTAssertTrue(probe.contains(asProbeSaysIt), "the launcher looks in \(place); the checkup does not")
        }
        XCTAssertTrue(places.contains { $0.contains(".local/bin") }, "\(places)")
        XCTAssertTrue(body.contains("-lic \"command -v $name\"") && probe.contains("-lic \"command -v $1\""),
                      "both ask the person's login shell last")
        XCTAssertTrue(probe.hasPrefix("/bin/sh <<'"), "run by sh, whatever the account's shell: in zsh a pattern matching nothing skips the whole list")
    }
}
