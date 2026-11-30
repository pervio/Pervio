import Foundation
#if canImport(UIKit)
import UIKit
#endif

/// Keeps the computers in step with the notification setting (`NotificationMode`).
///
/// The setting is chosen on the phone and enforced on each computer — that is
/// where a notification's words are written — so choosing is only half of it:
/// every computer holding this phone's push token has to be told, and one that
/// is switched off or out of reach when the choice is made has to be told
/// later. Until it is, it goes on notifying the old way. This is the one place
/// that does the telling, at the four moments there is something to tell:
///
///  * the setting changed (`modeChanged`) — every computer that is behind, now;
///  * iOS handed over a push token (`tokenArrived`) — at launch, and again
///    after remote notifications are turned back on;
///  * the app launched with nothing to register for (`launched`) — `onOpen`
///    gets no token callback, so a removal that could not be delivered earlier
///    is retried here;
///  * another computer became the one in use (`homeChanged`) — it is reachable
///    now if it ever is.
///
/// What was last CONFIRMED by each computer is `PushTokenStore.told`, and
/// `behind` is what Settings shows by name. Nothing here is assumed done.
@MainActor
enum NotificationSync {

    /// One store per computer — each owns a connection. A seam: tests hand back
    /// stores wired to fakes, one of which can be out of reach.
    static var makeStore: (ServerProfile) -> PushTokenStore = { _ in PushTokenStore() }

    /// Turn Apple's delivery to this app on or off. `unregister` is the phone's
    /// own guarantee for `onOpen`: whatever a computer that has not been told
    /// yet still sends, Apple no longer shows here.
    static var setRemote: (Bool) -> Void = { on in
        #if canImport(UIKit)
        if on { UIApplication.shared.registerForRemoteNotifications() }
        else { UIApplication.shared.unregisterForRemoteNotifications() }
        #endif
    }

    /// End the Live Activities showing now — `onOpen` only. Without a push
    /// nothing can end a card once iOS suspends the app, and one left up would
    /// go on saying "running" about work that finished.
    static var endLiveActivities: () -> Void = {
        RunLiveActivityController.reconcile(runningRunIds: [], grace: 0)
    }

    /// Posted whenever a round of telling has finished, so a page showing who
    /// is behind (Settings) can look again.
    static let didChange = Notification.Name("pervio.notificationSync.didChange")

    /// Counts the tokens iOS has handed over and `tokenArrived` has finished
    /// filing — what `modeChanged` waits on after turning remote notifications
    /// back on, so it can answer with what is true AFTER the token was filed.
    private(set) static var tokensFiled = 0
    /// How long that wait may last. iOS answers within a second or two when it
    /// can; with no network it does not answer at all.
    static var tokenWait: TimeInterval = 8

    /// The computers still holding what an earlier setting gave them.
    static func behind(profiles: [ServerProfile],
                       mode: NotificationMode = .current) -> [ServerProfile] {
        profiles.filter { makeStore($0).isBehind($0, mode: mode) }
    }

    /// Tell every computer that is behind; the ones that could not be told are
    /// returned (and stay behind, to be tried at the next of the four moments).
    /// One after another, not at once: there are a handful at most, and an
    /// unreachable one should not hold a pile of sockets open beside it.
    @discardableResult
    static func catchUp(profiles: [ServerProfile],
                        secret: (ServerProfile) -> String?,
                        mode: NotificationMode = .current,
                        lang: String = PromptLanguage.current.rawValue) async -> [ServerProfile] {
        var still: [ServerProfile] = []
        for profile in profiles {
            let store = makeStore(profile)
            guard store.isBehind(profile, mode: mode) else { continue }
            let done = await store.catchUp(profile: profile, secret: secret(profile),
                                           lang: lang, mode: mode)
            if !done { still.append(profile) }
        }
        NotificationCenter.default.post(name: didChange, object: nil)
        return still
    }

    /// The setting was changed in Settings (already saved). Returns the
    /// computers that could not be told.
    @discardableResult
    static func modeChanged(from old: NotificationMode, to mode: NotificationMode,
                            profiles: [ServerProfile],
                            secret: (ServerProfile) -> String?) async -> [ServerProfile] {
        guard old != mode else { return behind(profiles: profiles, mode: mode) }
        if !mode.usesRemote {
            // First the part that needs no network and cannot fail.
            setRemote(false)
            endLiveActivities()
            return await catchUp(profiles: profiles, secret: secret, mode: mode)
        }
        if !old.usesRemote {
            // Back on: iOS hands over a token (possibly a new one), and
            // `tokenArrived` files it with every computer that had one before.
            // Filing the remembered one now could hand out a token Apple has
            // since retired.
            let before = tokensFiled
            setRemote(true)
            let deadline = Date().addingTimeInterval(tokenWait)
            while tokensFiled == before, Date() < deadline {
                try? await Task.sleep(nanoseconds: 100_000_000)
            }
            return behind(profiles: profiles, mode: mode)
        }
        // full ↔ noContent: same token, another directory.
        return await catchUp(profiles: profiles, secret: secret, mode: mode)
    }

    /// iOS handed over this install's push token.
    static func tokenArrived(_ token: Data, home: ServerProfile?,
                             profiles: [ServerProfile],
                             secret: (ServerProfile) -> String?) async {
        let mode = NotificationMode.current
        defer { tokensFiled += 1 }
        if let home { makeStore(home).remember(deviceToken: token) }
        guard mode.usesRemote else {
            // A token that turns up after the person said "nothing through
            // Apple" (the callback raced the switch) is not handed to anyone.
            setRemote(false)
            await catchUp(profiles: profiles, secret: secret, mode: mode)
            return
        }
        if let home {
            let push = makeStore(home)
            // Upload first, THEN ask: `pervio-push check` only reports READY
            // once a token is on disk, so on a first-ever launch the order is
            // what makes the answer true.
            await push.uploadIfNeeded(deviceToken: token, profile: home,
                                      secret: secret(home), mode: mode)
            // Decides whether this app posts its own "task finished" banner or
            // leaves that to the computer's push.
            await push.probePushReadiness(profile: home, secret: secret(home))
        }
        // The others are touched only when they are behind in MODE — a full
        // token that should be content-free, or one taken away that is wanted
        // back. Not for a language or a rotated token: those wait, as they
        // always did, for the computer to be the one in use at a launch.
        await catchUp(profiles: profiles.filter { $0.id != home?.id }, secret: secret, mode: mode)
    }

    /// The app launched. Only `onOpen` has work here: no token will arrive to
    /// trigger `tokenArrived`, so a removal still owed is tried now.
    static func launched(profiles: [ServerProfile], secret: (ServerProfile) -> String?) async {
        let mode = NotificationMode.current
        guard !mode.usesRemote else { return }
        await catchUp(profiles: profiles, secret: secret, mode: mode)
    }

    /// Another computer became the one in use.
    static func homeChanged(to home: ServerProfile?, secret: (ServerProfile) -> String?) async {
        guard let home else { return }
        await catchUp(profiles: [home], secret: secret, mode: .current)
    }
}
