import SwiftUI
import XCTest
@testable import Pervio

/// The fourth engine, Google's Antigravity CLI (`agy`), as the phone meets it.
///
/// The live lines here are not written by hand: events/antigravity-*.jsonl is
/// what the computer's translator (pervio-antigravity-stream) prints for turns
/// recorded from a real agy 1.5.25 (server/tests/antigravity), exported by
/// server/tests/export_fixtures.py and kept fresh by its --check. So these
/// tests hold the phone's own parser to the lines it is actually handed.
@MainActor
final class AntigravityEngineTests: XCTestCase {

    private final class BundleToken {}

    private func events(_ name: String, file: StaticString = #filePath, line: UInt = #line) throws -> [AgentEvent] {
        guard let url = Bundle(for: BundleToken.self).url(forResource: name, withExtension: "jsonl") else {
            XCTFail("\(name).jsonl is missing from the test bundle — python3 server/tests/export_fixtures.py", file: file, line: line)
            throw CocoaError(.fileNoSuchFile)
        }
        return String(decoding: try Data(contentsOf: url), as: UTF8.self)
            .split(separator: "\n", omittingEmptySubsequences: true)
            .flatMap { AgentEvent.parse(line: String($0), backend: .antigravity) }
    }
    private func text(_ evs: [AgentEvent]) -> String {
        evs.compactMap { if case .textDelta(let t) = $0 { return t } else { return nil } }.joined()
    }
    private func thinking(_ evs: [AgentEvent]) -> [String] {
        evs.compactMap { if case .thinkingDelta(let t) = $0 { return t } else { return nil } }
    }
    private func tools(_ evs: [AgentEvent]) -> [ToolCall] {
        evs.compactMap { if case .toolUse(let c) = $0 { return c } else { return nil } }
    }
    private func result(_ evs: [AgentEvent]) -> (text: String, isError: Bool, sid: String?)? {
        for e in evs { if case .result(let t, let sid, _, let err, _) = e { return (t, err, sid) } }
        return nil
    }

    // MARK: - the live channel

    func testAPlainAnswerArrivesAndTheWaitSaysWhy() throws {
        let evs = try events("antigravity-text")
        XCTAssertEqual(text(evs), "hello from agy\n")
        let r = try XCTUnwrap(result(evs))
        XCTAssertEqual(r.text, "hello from agy")
        XCTAssertFalse(r.isError)
        XCTAssertEqual(r.sid, "00000001-0000-4000-8000-000000000001", "the conversation's id is what the next turn resumes")
        // Six refusals by the model service before it answered — 100 silent
        // seconds on a real turn. Each is a line of thinking text.
        let waits = thinking(evs)
        XCTAssertEqual(waits.count, 6)
        XCTAssertTrue(waits.allSatisfy { $0.contains("No capacity available") && $0.contains("trying again") }, "\(waits.first ?? "")")
    }

    func testToolRowsCarryWhatTheChipsRead() throws {
        let evs = try events("antigravity-tools")
        let calls = tools(evs)
        XCTAssertEqual(calls.map(\.name), ["TodoWrite", "Read", "TodoWrite", "Bash", "TodoWrite", "Write", "TodoWrite", "Edit",
                                           "TodoWrite", "Bash", "TodoWrite"])
        XCTAssertEqual(calls[1].label, "Read  .../proj/notes.txt")
        XCTAssertEqual(calls[3].label, "Bash  ls -la .")
        XCTAssertEqual(calls[3].command, "ls -la .")
        XCTAssertEqual(calls[5].filePath, "/home/pervio/probe/proj/out.txt")
        // The ids are agy's step numbers — the same ones a reloaded conversation
        // has, so a tapped row asks the computer for its detail the same way.
        XCTAssertEqual(calls[5].toolUseId, "agy-10")
        XCTAssertTrue(calls[5].canShowDetail, "what was written is fetched on a tap; the live stream does not carry it")
        let r = try XCTUnwrap(result(evs))
        XCTAssertTrue(r.text.hasPrefix("The second line of [notes.txt]"), "the turn's answer is its last step, not every step's narration joined: \(r.text.prefix(80))")
        XCTAssertFalse(r.isError)
    }

    func testARefusedTurnIsAnErrorThatSaysWhatToDo() throws {
        let evs = try events("antigravity-denied")
        let r = try XCTUnwrap(result(evs))
        XCTAssertTrue(r.isError, "agy ends such a turn with an empty answer and exit 0 — an empty bubble would read as a hang")
        XCTAssertTrue(r.text.contains("Bash (command)"), r.text)
        XCTAssertTrue(r.text.contains("no way to ask"), r.text)
        XCTAssertEqual(text(evs), "", "nothing was answered")
        XCTAssertNil(ChatStore.failureHint(r.text, backend: .antigravity), "its own words are the advice; no other engine's is added")
    }

    func testAPlanOpensThePlanSheet() throws {
        let evs = try events("antigravity-plan")
        let plan = try XCTUnwrap(tools(evs).first { $0.name == "ExitPlanMode" }, "agy's plan file must reach the phone as the plan it is")
        XCTAssertEqual(plan.label, "Plan ready · tap to review")
        XCTAssertTrue((plan.content ?? "").hasPrefix("# Implementation Plan"), "the plan's text rides on the call: \((plan.content ?? "").prefix(40))")
        XCTAssertEqual(tools(evs).count, 1, "and not also as a Write of a file the phone cannot open")
    }

    func testASubAgentIsCountedWhileItWorksAndListedWithItsReport() throws {
        let evs = try events("antigravity-subagent")
        XCTAssertEqual(tools(evs).map(\.name), ["WebSearch", "Task"])
        var started: Pervio.BackgroundTask?        // SwiftUI has a type of the same name
        var done: (id: String, status: String, summary: String?)?
        for e in evs {
            if case .backgroundTaskStarted(let t) = e { started = t }
            if case .backgroundTaskDone(let id, let status, let summary, _) = e { done = (id, status, summary) }
        }
        let task = try XCTUnwrap(started)
        XCTAssertEqual(task.id, "agy-6-0")
        XCTAssertEqual(task.description, "File Reader")
        XCTAssertEqual(task.agentType, "research")
        XCTAssertTrue(task.foreground, "the turn waits for it")
        XCTAssertEqual(done?.id, "agy-6-0")
        XCTAssertEqual(done?.status, "completed")
        XCTAssertTrue((done?.summary ?? "").hasSuffix("notes.txt is: alpha"), done?.summary ?? "")
    }

    // MARK: - a reloaded conversation

    func testAReloadedConversationHasTheSameRowsAsTheLiveOne() throws {
        let turns = try Fixture.decode([TranscriptTurn].self, "transcript-antigravity")
        XCTAssertEqual(turns.map(\.role), ["user", "assistant"])
        XCTAssertTrue(turns[0].text.hasPrefix("Do these steps in order."), "the person's words, without agy's wrapping")
        let rows = (turns[1].blocks ?? []).filter { $0.t == "tool" }
        let live = tools(try events("antigravity-tools"))
        XCTAssertEqual(rows.map(\.id), live.map(\.toolUseId), "a row's id reloaded is its id live")
        XCTAssertEqual(rows.map(\.name), live.map(\.name))
        XCTAssertEqual(rows.map(\.v), live.map(\.label), "and it reads the same")
    }

    // MARK: - the engine on the phone

    func testTheEngineHasNoProviderNoEffortAndCannotAskThePhone() {
        let a = AgentBackend.antigravity
        XCTAssertEqual(a.rawValue, "antigravity", "the word the computer's scripts take as --backend")
        XCTAssertFalse(a.supportsProviders)
        XCTAssertFalse(a.hasEffort)
        XCTAssertFalse(a.asksThePhone)
        XCTAssertFalse(a.canFork)
        XCTAssertNotNil(UIImage(named: a.iconAsset), "its mark is in the app")
        XCTAssertEqual(AgentBackend.allCases.count, 4)
        // Its three levels, any other saved mode landing on the middle one.
        XCTAssertEqual(CursorRunMode.tiers(for: .antigravity).map(\.id), ["plan", "acceptEdits", "bypassPermissions"])
        XCTAssertEqual(CursorRunMode.named("default", for: .antigravity).id, "acceptEdits")
        XCTAssertEqual(CursorRunMode.named("plan", for: .antigravity).id, "plan")
        XCTAssertEqual(CursorRunMode.tiers(for: .cursor).map(\.title), CursorRunMode.all.map(\.title), "Cursor's own three are as they were")
    }

    func testATurnNamesTheEngineItsOwnModelAndNothingItDoesNotTake() {
        var p = TestFactory.profile()
        p.backend = .antigravity
        p.model = "claude-opus-5"            // Claude's pick must not travel
        p.effort = "high"                    // nor an effort: agy refuses one beside a model that names its own
        p.antigravityModel = "gemini-4-neon-low"
        p.provider = "glm"
        let cmd = SSHService().buildChatCommand(profile: p, prompt: "hi", resume: "0f6f107f-c720-4c9a-8e12-7d4b1f9a2c08",
                                               approveSid: "abc123", pervioContext: false, language: .chinese)
        XCTAssertTrue(cmd.contains("--backend antigravity"), cmd)
        XCTAssertTrue(cmd.contains("--model 'gemini-4-neon-low'") || cmd.contains("--model gemini-4-neon-low"), cmd)
        XCTAssertFalse(cmd.contains("claude-opus-5"), cmd)
        XCTAssertFalse(cmd.contains("--effort"), cmd)
        XCTAssertFalse(cmd.contains("--provider"), cmd)
        XCTAssertFalse(cmd.contains("--approve-sid"), "no approval channel to arm: \(cmd)")
        XCTAssertTrue(cmd.contains("--resume"), cmd)
        XCTAssertEqual(p.activeModel, "gemini-4-neon-low")
    }

    func testTheModelPickIsKeptPerConversationAndSurvivesOlderSavedData() throws {
        var p = TestFactory.profile()
        p.antigravityModel = "gemini-4-carbon-high"
        let saved = ConvParams(p)
        var other = TestFactory.profile()
        saved.apply(to: &other)
        XCTAssertEqual(other.antigravityModel, "gemini-4-carbon-high")
        // What an older build saved has no such field: decoding it changes nothing.
        let old = try JSONDecoder().decode(ConvParams.self, from: Data(#"{"model":"m","effort":"","runMode":true,"permissionMode":"auto"}"#.utf8))
        var kept = p
        old.apply(to: &kept)
        XCTAssertEqual(kept.antigravityModel, "gemini-4-carbon-high")
        let profile = try JSONDecoder().decode(ServerProfile.self, from: try JSONEncoder().encode(p))
        XCTAssertEqual(profile.antigravityModel, "gemini-4-carbon-high")
    }

    func testTheMenuIsTheAccountsOwnListAndAnEmptyListIsAnAnswer() {
        let suite = "antigravity-menu-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let s = ModelMenuStore(defaults: defaults)
        XCTAssertEqual(s.antigravity.map(\.value), [""], "before any computer has answered: its own default, nothing invented")
        XCTAssertTrue(s.apply(Data(#"{"v":1,"chat":{"antigravity":[{"id":"gemini-4-neon-high","note":"Gemini 4 Neon (High)"},{"id":"claude-opus-5-5-low","note":"Claude Opus 5.5 (Low)"}]}}"#.utf8)))
        XCTAssertEqual(s.antigravity.map(\.value), ["", "gemini-4-neon-high", "claude-opus-5-5-low"])
        XCTAssertTrue(s.antigravity[1].label.contains("Gemini 4 Neon (High)"), s.antigravity[1].label)
        // Another computer: not signed in, or no agy at all. Its answer is an
        // empty list, and the menu must not keep the first computer's models.
        XCTAssertTrue(s.apply(Data(#"{"v":1,"chat":{"antigravity":[]}}"#.utf8)))
        XCTAssertEqual(s.antigravity.map(\.value), [""])
        // A computer whose scripts are older says nothing of it: no change.
        XCTAssertTrue(s.apply(Data(#"{"v":1,"chat":{"antigravity":[{"id":"x","note":"X"}]}}"#.utf8)))
        _ = s.apply(Data(#"{"v":1,"chat":{"recommended":"claude-opus-5"}}"#.utf8))
        XCTAssertEqual(s.antigravity.map(\.value), ["", "x"])
    }

    func testTheComputerSaysWhetherItHasAntigravity() {
        let with = EngineProbe.parse(#"{"claude": "", "codex": "", "cursor": "", "antigravity": "/opt/homebrew/bin/agy", "tmux": ""}"#)
        XCTAssertEqual(with?.has(.antigravity), true)
        XCTAssertEqual(with?.installed, [.antigravity])
        XCTAssertEqual(with?.caption, "claude ✗ · codex ✗ · cursor ✗ · antigravity ✓ · tmux ✗")
        let older = EngineProbe.parse(#"{"claude": "/x/claude", "codex": "", "cursor": "", "tmux": ""}"#)
        XCTAssertEqual(older?.has(.antigravity), false, "scripts from before the fourth engine do not name it: not there")
        XCTAssertEqual(older?.caption, "claude ✓ · codex ✗ · cursor ✗ · tmux ✗", "and the server row reads as it did: the fourth is named only where it is")
    }

    // MARK: - the settings sheet

    /// The conversation's settings with Antigravity picked: the page draws —
    /// its mark, its own model field, its three levels. Pictures are kept only
    /// when asked for (`mkdir /private/tmp/pervio-ios-pictures` before the run).
    func testTheSettingsSheetDrawsForAntigravity() async throws {
        let out = URL(fileURLWithPath: "/private/tmp/pervio-ios-pictures")
        let keep = FileManager.default.fileExists(atPath: out.path)
        var p = TestFactory.profile()
        p.backend = .antigravity
        p.antigravityModel = "gemini-4-neon-high"
        p.permissionMode = "plan"
        let before = EngineStore.shared.probe(for: p)
        EngineStore.shared.record(EngineProbe(claude: "/x/claude", codex: "", cursor: "", tmux: "/x/tmux", antigravity: "/opt/homebrew/bin/agy"), for: p)
        defer { if let before { EngineStore.shared.record(before, for: p) } }
        struct Host: View {
            @State var profile: ServerProfile
            var body: some View { ChatConfigView(profile: $profile) }
        }
        let host = UIHostingController(rootView: Host(profile: p).environmentObject(AppStore()).environment(\.colorScheme, .dark))
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        let w = scene.map { UIWindow(windowScene: $0) } ?? UIWindow(frame: .zero)
        w.frame = CGRect(x: 0, y: 0, width: 390, height: 1500)
        w.rootViewController = host
        w.makeKeyAndVisible()
        host.view.frame = w.bounds
        try await Task.sleep(nanoseconds: 1_200_000_000)
        let picture = UIGraphicsImageRenderer(bounds: w.bounds).image { _ in w.drawHierarchy(in: w.bounds, afterScreenUpdates: true) }
        XCTAssertNotNil(picture.pngData())
        if keep { try picture.pngData()?.write(to: out.appendingPathComponent("settings-antigravity.png")) }
        w.isHidden = true
    }

    // MARK: - what the words of a failure draw

    /// The advice under a failed turn was chosen by its words alone, and any
    /// engine's "Authentication required" drew Cursor's — agy says exactly
    /// that when it is not signed in.
    func testAnotherEnginesFailureDoesNotDrawCursorsAdvice() {
        let agy = "Authentication required. Please visit the URL to log in:"
        XCTAssertNil(ChatStore.failureHint(agy, backend: .antigravity))
        XCTAssertNil(ChatStore.failureHint(agy, backend: .claude))
        XCTAssertEqual(ChatStore.failureHint(agy, backend: .cursor), L.cursorKeychainHint(), "Cursor's own still does")
        XCTAssertNil(ChatStore.failureHint("thread X already has an active writer", backend: .antigravity))
    }

    // MARK: - groups

    /// A member that is not Codex was taken to be Claude: a Cursor member wore
    /// Claude's icon and opened Claude's settings (found reading the code).
    func testAGroupMemberIsTheEngineItSaysItIs() throws {
        func member(_ backend: String) throws -> ChatGroup.Member {
            try JSONDecoder().decode(ChatGroup.Member.self, from: Data(#"{"session":"","backend":"\#(backend)"}"#.utf8))
        }
        XCTAssertEqual(try member("cursor").agent, .cursor)
        XCTAssertEqual(try member("antigravity").agent, .antigravity)
        XCTAssertEqual(try member("codex").agent, .codex)
        XCTAssertEqual(try member("claude").agent, .claude)
        XCTAssertEqual(try member("something-newer").agent, .claude, "an engine this build does not know: the safe default, as before")
    }

    /// …and a group's primary sends the model of ITS engine: Claude's pick went
    /// to a Cursor primary before.
    func testAGroupsPrimaryCarriesItsOwnEnginesModel() throws {
        var p = TestFactory.profile()
        p.model = "claude-opus-5"; p.effort = "high"
        p.cursorModel = "gpt-5.3-codex"; p.antigravityModel = "gemini-4-neon-high"
        func primary(_ b: AgentBackend) throws -> [String: Any] {
            p.backend = b
            let payload = GroupCreateSheet.payload(primarySession: "s1", profile: p, autoSynth: true,
                                                   partnerBackend: .codex, partnerSession: "", mode: "duo")
            return try XCTUnwrap(payload["primary"] as? [String: Any])
        }
        XCTAssertEqual(try primary(.cursor)["model"] as? String, "gpt-5.3-codex")
        XCTAssertNil(try primary(.cursor)["effort"], "Cursor has no effort of its own")
        XCTAssertEqual(try primary(.antigravity)["model"] as? String, "gemini-4-neon-high")
        XCTAssertNil(try primary(.antigravity)["effort"])
        XCTAssertEqual(try primary(.antigravity)["backend"] as? String, "antigravity")
        XCTAssertEqual(try primary(.claude)["model"] as? String, "claude-opus-5")
        XCTAssertEqual(try primary(.claude)["effort"] as? String, "high")
    }
}
