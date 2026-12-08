import XCTest
@testable import Pervio

/// The checkup's probe, run for real on the sandbox's sshd — by the account's
/// own shell, with the bare PATH an SSH session has and a home of its own.
///
/// `ConnectDoctorTests` judge what the probe prints; they cannot prove that
/// the probe FINDS an agent that is there. It did not: Claude Code's
/// installer puts it in ~/.local/bin, the probe looked in three other
/// folders, and a Mac the app was working on read "No claude command found".
/// And it looked for Claude alone, so a Mac with Codex alone read red.
///
/// Every home made here lives under the sandbox's own home and is removed
/// before the test returns (awaited, not left to a `defer`'d task that the
/// end of the test can outrun).
@MainActor
final class DoctorProbeTransportTests: XCTestCase {

    private let q = SSHService.shellQuote

    private func probe(in home: String, on ssh: SSHService) async throws -> [ConnectDoctor.Check] {
        // The account's shell runs the command an SSH exec hands it; here that
        // shell is given the home under test and nothing on PATH but the system's.
        let out = try await ssh.runCommand(
            "env -i HOME=\(q(home)) PATH=/usr/bin:/bin:/usr/sbin:/sbin SHELL=/bin/sh \"${SHELL:-/bin/zsh}\" -c \(q(ConnectDoctor.probeCommand))")
        return ConnectDoctor.judge(probeOutput: out)
    }

    /// A home holding `names`, each an empty executable at `place`.
    private func home(_ base: String, _ label: String, place: String, names: [String], on ssh: SSHService) async throws -> String {
        let home = base + "/" + label
        let dir = home + "/" + place
        var cmd = "mkdir -p \(q(dir))"
        for n in names { cmd += " && printf '#!/bin/sh\\n' > \(q(dir + "/" + n)) && chmod +x \(q(dir + "/" + n))" }
        _ = try await ssh.runCommand(cmd)
        return home
    }

    /// Run `body` with a fresh folder under the sandbox's home, and remove it afterwards whatever happened.
    private func withScratch(_ body: (SSHService, String) async throws -> Void) async throws {
        let endpoint = try SandboxEndpoint.discover()
        let ssh = SSHService()
        try await ssh.connect(profile: endpoint.profile, secret: endpoint.privateKey)
        let base = try await ssh.runCommand("printf %s \"$HOME\"").trimmingCharacters(in: .whitespacesAndNewlines)
            + "/doctor-probe-\(UUID().uuidString.prefix(8))"
        var failure: Error?
        do { try await body(ssh, base) } catch { failure = error }
        _ = try? await ssh.runCommand("rm -rf \(q(base))")
        let left = (try? await ssh.runCommand("[ -e \(q(base)) ] && echo left || echo gone")) ?? ""
        await ssh.disconnect()
        XCTAssertEqual(left.trimmingCharacters(in: .whitespacesAndNewlines), "gone", "the test's homes were removed")
        if let failure { throw failure }
    }

    /// Is an agent installed for the whole machine — in one of the places the
    /// probe looks whatever the home folder is? A scratch home cannot hide
    /// that, and this computer has one (`/opt/homebrew/bin/agy`, since
    /// 2026-12-07): the tests below say what they expect either way.
    private func machineWide(_ name: String, on ssh: SSHService) async throws -> Bool {
        let out = try await ssh.runCommand(
            "for d in /opt/homebrew/bin /usr/local/bin /snap/bin /opt/local/bin; do [ -x \"$d/\(name)\" ] && echo yes; done; true")
        return out.contains("yes")
    }

    func testClaudeIsFoundWhereItsInstallerPutsIt() async throws {
        try await withScratch { ssh, base in
            for place in [".local/bin", ".nvm/versions/node/v22.1.0/bin", "Library/pnpm"] {
                let h = try await home(base, place.replacingOccurrences(of: "/", with: "_"), place: place, names: ["claude"], on: ssh)
                let checks = try await probe(in: h, on: ssh)
                let claude = try XCTUnwrap(checks.first { $0.id == "claude" })
                XCTAssertEqual(claude.verdict, .pass, "claude sits in ~/\(place) and the checkup says it is not installed: \(claude.detail)")
                XCTAssertEqual(claude.detail, h + "/" + place + "/claude")
            }
            // …and where there is none — no agent at all — it still says so.
            _ = try await ssh.runCommand("mkdir -p \(q(base + "/empty"))")
            let checks = try await probe(in: base + "/empty", on: ssh)
            XCTAssertEqual(checks.map(\.id), ["claude", "codex", "cursor", "antigravity", "python", "scripts"])
            if try await machineWide("agy", on: ssh) {
                // Not "no agent at all" on this machine: Antigravity is there for every home, so the other three are grey.
                XCTAssertEqual(checks.prefix(4).map(\.verdict), [.note, .note, .note, .pass])
            } else {
                XCTAssertEqual(checks.prefix(4).map(\.verdict), [.fail, .fail, .fail, .fail])
            }
            XCTAssertEqual(checks.first { $0.id == "python" }?.verdict, .pass, "the other lines of the probe still answer")
        }
    }

    /// One agent is enough, whichever it is, wherever its installer put it.
    func testCodexAloneOrCursorAloneIsNotAFault() async throws {
        try await withScratch { ssh, base in
            var cases: [(label: String, place: String, name: String, row: String)] = [
                ("codex", ".local/bin", "codex", "codex"),
                ("codex-nvm", ".nvm/versions/node/v22.1.0/bin", "codex", "codex"),
                ("cursor", ".local/bin", "agent", "cursor"),
                ("cursor-old-name", ".local/bin", "cursor-agent", "cursor"),
            ]
            // Antigravity alone, in a home's own folder — where the machine has none of its own
            // (the probe's later places win, so a machine-wide agy is what it would name instead).
            let agyEverywhere = try await machineWide("agy", on: ssh)
            if !agyEverywhere { cases.append(("antigravity", ".local/bin", "agy", "antigravity")) }
            for c in cases {
                let h = try await home(base, c.label, place: c.place, names: [c.name], on: ssh)
                let checks = try await probe(in: h, on: ssh)
                let summary = checks.map { "\($0.id) \($0.verdict)" }
                // A home our scripts were never laid down in ends with the forecast that they will be.
                XCTAssertEqual(checks.map(\.id), ["claude", "codex", "cursor", "antigravity", "python", "scripts"], "\(c.label): \(summary)")
                XCTAssertFalse(checks.contains { $0.verdict == .fail }, "\(c.label): \(summary)")
                let found = try XCTUnwrap(checks.first { $0.id == c.row })
                XCTAssertEqual(found.verdict, .pass, c.label)
                XCTAssertEqual(found.detail, h + "/" + c.place + "/" + c.name, c.label)
                XCTAssertEqual(checks.filter { $0.verdict == .note }.count, agyEverywhere ? 2 : 3, "\(c.label): the others are grey: \(summary)")
            }
        }
    }

    /// The whole checkup as the app runs it, against the sandbox computer: it
    /// gets in and finds the stand-in the sandbox has for each agent
    /// (server/tests/shim: claude, codex, Cursor's `agent`). The sandbox's
    /// Claude is not signed in; with two other agents there that is grey, and
    /// nothing is red.
    func testTheWholeCheckupOnTheSandbox() async throws {
        let endpoint = try SandboxEndpoint.discover()
        let doctor = ConnectDoctor(ssh: SSHService())
        await doctor.run(profile: endpoint.profile, secret: endpoint.privateKey)
        let summary = doctor.checks.map { "\($0.id) \($0.verdict) \($0.detail)" }
        XCTAssertEqual(doctor.checks.first?.verdict, .pass, "\(summary)")
        XCTAssertEqual(doctor.checks.first { $0.id == "claude" }?.verdict, .pass, "\(summary)")
        XCTAssertEqual(doctor.checks.first { $0.id == "codex" }?.verdict, .pass, "\(summary)")
        XCTAssertEqual(doctor.checks.first { $0.id == "cursor" }?.verdict, .pass, "\(summary)")
        XCTAssertEqual(doctor.checks.first { $0.id == "antigravity" }?.verdict, .pass, "the sandbox has a stand-in agy too: \(summary)")
        XCTAssertFalse(doctor.checks.contains { $0.verdict == .fail }, "\(summary)")
    }
}
