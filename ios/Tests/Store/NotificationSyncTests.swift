import XCTest
@testable import Pervio

/// The notification setting is chosen on the phone and enforced on each
/// computer, so a choice is only true of a computer once that computer has
/// been told. `NotificationSync` does the telling; these pin what it must
/// never get wrong:
///
///  * a computer that could not be reached is reported as BEHIND, by name, and
///    is tried again — it is never quietly counted as done;
///  * "only when opened" stops Apple delivering to the app before any computer
///    is asked anything, so the phone's side holds even with every computer
///    switched off;
///  * a computer this install never gave a token to is never dialled;
///  * people who never touch the setting get exactly what they got before —
///    one upload to the computer in use, nothing to the others.
@MainActor
final class NotificationSyncTests: XCTestCase {

    private var defaults: UserDefaults!
    private var fakes: [UUID: FakeSSH] = [:]
    private var remoteCalls: [Bool] = []
    private var cardsEnded = 0
    private var savedMode: Any?
    private var savedPush: CompletionNotifier.ServerPushState = .unknown

    private static let synced = PushTokenStore.syncedMarker + "\n"

    override func setUp() {
        super.setUp()
        let suite = "pervio.notifysync.\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)
        fakes = [:]
        remoteCalls = []
        cardsEnded = 0
        savedMode = UserDefaults.standard.object(forKey: NotificationMode.defaultsKey)
        savedPush = CompletionNotifier.serverPush
        NotificationSync.makeStore = { [unowned self] profile in
            PushTokenStore(ssh: self.fake(profile), defaults: self.defaults, deviceId: "PHONE")
        }
        NotificationSync.setRemote = { [unowned self] on in self.remoteCalls.append(on) }
        NotificationSync.endLiveActivities = { [unowned self] in self.cardsEnded += 1 }
        NotificationSync.tokenWait = 0
    }

    override func tearDown() {
        // The PRODUCTION closures back, not stand-ins: they are process-wide.
        NotificationSync.makeStore = { _ in PushTokenStore() }
        NotificationSync.setRemote = { on in
            if on { UIApplication.shared.registerForRemoteNotifications() }
            else { UIApplication.shared.unregisterForRemoteNotifications() }
        }
        NotificationSync.endLiveActivities = {
            RunLiveActivityController.reconcile(runningRunIds: [], grace: 0)
        }
        NotificationSync.tokenWait = 8
        if let savedMode { UserDefaults.standard.set(savedMode, forKey: NotificationMode.defaultsKey) }
        else { UserDefaults.standard.removeObject(forKey: NotificationMode.defaultsKey) }
        CompletionNotifier.serverPush = savedPush
        super.tearDown()
    }

    /// One fake connection per computer, answering as a computer that does
    /// what it is asked — until a test says otherwise.
    private func fake(_ profile: ServerProfile) -> FakeSSH {
        if let f = fakes[profile.id] { return f }
        let f = FakeSSH()
        f.script("push/tokens", Self.synced)
        f.script("pervio-push", "PERVIO-PUSH-READY\n")
        fakes[profile.id] = f
        return f
    }

    private func computer(_ name: String) -> ServerProfile {
        var p = TestFactory.profile()
        p.name = name
        p.host = name + ".invalid"
        return p
    }

    private func setMode(_ mode: NotificationMode) {
        UserDefaults.standard.set(mode.rawValue, forKey: NotificationMode.defaultsKey)
    }

    private let token = Data(Array(1...16) as [UInt8])
    private var hex: String { PushTokenStore.hex(token) }

    /// Give each of `profiles` this phone's full-content token, as a launch
    /// with each in use would have.
    private func seed(_ profiles: [ServerProfile], mode: NotificationMode = .full) async {
        for p in profiles {
            let did = await NotificationSync.makeStore(p)
                .uploadIfNeeded(deviceToken: token, profile: p, secret: "pw", lang: "zh", mode: mode)
            XCTAssertTrue(did, "seeding \(p.name)")
        }
        for f in fakes.values { f.resetCalls() }
    }

    private func writes(_ p: ServerProfile) -> [String] { fake(p).commandCalls(containing: "push/tokens") }

    // MARK: - Changing the setting

    func testChangingToNoContent_tellsEveryComputerThatHoldsTheToken() async {
        let mini = computer("mini"), book = computer("book"), never = computer("never")
        await seed([mini, book])
        setMode(.noContent)

        let still = await NotificationSync.modeChanged(
            from: .full, to: .noContent, profiles: [mini, book, never], secret: { _ in "pw" })

        XCTAssertTrue(still.isEmpty, "both answered: \(still.map(\.name))")
        for p in [mini, book] {
            XCTAssertEqual(writes(p).count, 1, "\(p.name): \(fake(p).calls)")
            XCTAssertTrue(writes(p)[0].contains("> ~/.pervio/push/tokens-nocontent/'PHONE'"), writes(p)[0])
            XCTAssertTrue(writes(p)[0].contains(hex), "the remembered token is the one moved")
        }
        XCTAssertTrue(fake(never).calls.isEmpty,
                      "a computer that never held this phone's token is not dialled: \(fake(never).calls)")
        XCTAssertTrue(remoteCalls.isEmpty, "Apple's delivery is untouched between these two modes")
        XCTAssertEqual(cardsEnded, 0)
    }

    func testAComputerOutOfReach_isReportedBehindByName_andToldLater() async {
        let mini = computer("mini"), book = computer("book")
        await seed([mini, book])
        setMode(.noContent)
        fake(book).connectError = FakeSSH.Boom(message: "server unreachable")

        let still = await NotificationSync.modeChanged(
            from: .full, to: .noContent, profiles: [mini, book], secret: { _ in "pw" })

        XCTAssertEqual(still.map(\.name), ["book"],
                       "the one that could not be told is named, not counted as done")
        XCTAssertEqual(NotificationSync.behind(profiles: [mini, book], mode: .noContent).map(\.name), ["book"],
                       "and Settings, opened again later, still says so")

        // It comes back into reach and into use: told then, without being asked.
        fake(book).connectError = nil
        fake(book).resetCalls()
        await NotificationSync.homeChanged(to: book, secret: { _ in "pw" })
        XCTAssertEqual(writes(book).count, 1, "\(fake(book).calls)")
        XCTAssertTrue(NotificationSync.behind(profiles: [mini, book], mode: .noContent).isEmpty)
    }

    func testOnlyWhenOpened_stopsAppleFirst_thenTakesTheTokenBack() async {
        let mini = computer("mini"), book = computer("book")
        await seed([mini, book])
        setMode(.onOpen)
        // Every computer is off. The phone's own half must hold regardless.
        fake(mini).connectError = FakeSSH.Boom(message: "server unreachable")
        fake(book).connectError = FakeSSH.Boom(message: "server unreachable")

        let still = await NotificationSync.modeChanged(
            from: .full, to: .onOpen, profiles: [mini, book], secret: { _ in "pw" })

        XCTAssertEqual(remoteCalls, [false], "Apple is told to stop delivering to this app")
        XCTAssertEqual(cardsEnded, 1, "and the cards showing now are ended — nothing can end them later")
        XCTAssertEqual(Set(still.map(\.name)), ["mini", "book"], "both still hold the token, and are named")

        // The app is launched again with one of them back: the removal owed is made.
        fake(mini).connectError = nil
        fake(mini).resetCalls()
        await NotificationSync.launched(profiles: [mini, book], secret: { _ in "pw" })
        XCTAssertEqual(writes(mini).count, 1, "\(fake(mini).calls)")
        XCTAssertTrue(writes(mini)[0].hasPrefix("run: rm -f ~/.pervio/push/tokens/'PHONE' ~/.pervio/push/tokens-nocontent/'PHONE'"),
                      writes(mini)[0])
        XCTAssertEqual(NotificationSync.behind(profiles: [mini, book], mode: .onOpen).map(\.name), ["book"])
    }

    func testTurningRemoteBackOn_registersAgain_andTheNewTokenGoesToEveryComputerThatHadOne() async {
        let mini = computer("mini"), book = computer("book"), never = computer("never")
        await seed([mini, book])
        setMode(.onOpen)
        _ = await NotificationSync.modeChanged(from: .full, to: .onOpen,
                                               profiles: [mini, book, never], secret: { _ in "pw" })
        for f in fakes.values { f.resetCalls() }
        remoteCalls = []

        setMode(.full)
        let still = await NotificationSync.modeChanged(
            from: .onOpen, to: .full, profiles: [mini, book, never], secret: { _ in "pw" })
        XCTAssertEqual(remoteCalls, [true], "iOS is asked for a token again")
        XCTAssertTrue(fakes.values.allSatisfy { $0.calls.isEmpty },
                      "the remembered token is NOT re-filed: Apple may have retired it")
        XCTAssertEqual(Set(still.map(\.name)), ["mini", "book"], "owed, until the token arrives")

        // iOS answers — with a new token.
        let fresh = Data(Array(repeating: UInt8(0xAB), count: 32))
        await NotificationSync.tokenArrived(fresh, home: mini, profiles: [mini, book, never],
                                            secret: { _ in "pw" })
        for p in [mini, book] {
            XCTAssertEqual(writes(p).count, 1, "\(p.name): \(fake(p).calls)")
            XCTAssertTrue(writes(p)[0].contains(PushTokenStore.hex(fresh)), "the NEW token: \(writes(p)[0])")
            XCTAssertTrue(writes(p)[0].contains("> ~/.pervio/push/tokens/'PHONE'"), writes(p)[0])
        }
        XCTAssertTrue(fake(never).calls.isEmpty, "\(fake(never).calls)")
        XCTAssertTrue(NotificationSync.behind(profiles: [mini, book, never], mode: .full).isEmpty)
    }

    // MARK: - A token arrives

    /// The default, untouched: one upload to the computer in use, the readiness
    /// question, and not a byte to any other computer — exactly as before the
    /// setting existed.
    func testTokenArrives_underTheDefault_onlyTheComputerInUseIsTouched() async {
        let mini = computer("mini"), book = computer("book")
        await seed([book])                       // it holds a token from an earlier launch
        UserDefaults.standard.removeObject(forKey: NotificationMode.defaultsKey)

        await NotificationSync.tokenArrived(token, home: mini, profiles: [mini, book], secret: { _ in "pw" })

        XCTAssertEqual(writes(mini).count, 1, "\(fake(mini).calls)")
        XCTAssertTrue(writes(mini)[0].contains("> ~/.pervio/push/tokens/'PHONE'"), writes(mini)[0])
        XCTAssertEqual(fake(mini).commandCalls(containing: "pervio-push check").count, 1,
                       "then it is asked whether it can push")
        XCTAssertTrue(fake(book).calls.isEmpty, "the other computer is not dialled: \(fake(book).calls)")
        XCTAssertTrue(remoteCalls.isEmpty)
    }

    /// A token that turns up after the person chose "only when opened" (the
    /// callback raced the switch) is handed to nobody.
    func testTokenArrives_underOnlyWhenOpened_isHandedToNobody() async {
        let mini = computer("mini")
        setMode(.onOpen)

        await NotificationSync.tokenArrived(token, home: mini, profiles: [mini], secret: { _ in "pw" })

        XCTAssertTrue(fake(mini).calls.isEmpty, "\(fake(mini).calls)")
        XCTAssertEqual(remoteCalls, [false], "and iOS is told again to stop")
    }

    /// Under "no content" the computer in use gets the token in the no-content
    /// directory on the very first upload — there is never a full-content one.
    func testTokenArrives_underNoContent_isFiledWithoutContentFromTheStart() async {
        let mini = computer("mini")
        setMode(.noContent)
        await NotificationSync.tokenArrived(token, home: mini, profiles: [mini], secret: { _ in "pw" })
        XCTAssertEqual(writes(mini).count, 1)
        XCTAssertTrue(writes(mini)[0].contains("> ~/.pervio/push/tokens-nocontent/'PHONE'"), writes(mini)[0])
        XCTAssertFalse(writes(mini)[0].contains("> ~/.pervio/push/tokens/'PHONE'"), writes(mini)[0])
    }
}
