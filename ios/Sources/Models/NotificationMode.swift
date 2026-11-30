import Foundation

/// How much this phone is told when work on a computer ends or waits for an
/// answer, and by which road — the one notification setting (Settings →
/// Notifications).
///
/// WHY THERE IS A CHOICE. A notice that reaches a locked phone has to travel
/// through Apple, and from most computers through Pervio's relay first (the
/// one machine holding the key Apple accepts). Its words are written on the
/// computer and go in the clear: the project's folder name and the first words
/// of the task. Pervio's relay keeps none of it, but the words do pass through it and through Apple. Some people
/// would rather they did not.
///
///  * `full`      — as it always was. The computer sends the project's name and
///                  the task's opening words.
///  * `noContent` — told at once all the same, but every notice is one fixed
///                  sentence. The words never leave the computer.
///  * `onOpen`    — the computer sends this phone nothing. The app reads what
///                  happened when it is next opened and says so then.
///
/// WHERE IT IS ENFORCED. Not here — on the computer, which is the only place
/// the words exist. The phone files its push token in a different directory
/// for `noContent`, and takes it away for `onOpen` (`PushTokenStore`);
/// `pervio-push` on the computer decides what to send from where it finds the
/// token. So a choice made here is only true of a computer once that computer
/// has been told, and Settings names any that have not been.
enum NotificationMode: String, CaseIterable, Identifiable {
    case full
    case noContent = "nocontent"
    case onOpen = "onopen"

    static let defaultsKey = "pervio.notificationMode.v1"

    /// Absent (every install from before the setting existed) means `full`:
    /// an update must not change what anyone receives.
    static var current: NotificationMode { read(.standard) }

    static func read(_ defaults: UserDefaults) -> NotificationMode {
        NotificationMode(rawValue: defaults.string(forKey: defaultsKey) ?? "") ?? .full
    }

    var id: String { rawValue }

    /// Whether a computer may reach this phone through Apple at all.
    var usesRemote: Bool { self != .onOpen }

    func title(_ lang: PromptLanguage = .current) -> String {
        switch self {
        case .full: return L.notifyFullTitle(lang)
        case .noContent: return L.notifyNoContentTitle(lang)
        case .onOpen: return L.notifyOnOpenTitle(lang)
        }
    }

    func explanation(_ lang: PromptLanguage = .current) -> String {
        switch self {
        case .full: return L.notifyFullWhat(lang)
        case .noContent: return L.notifyNoContentWhat(lang)
        case .onOpen: return L.notifyOnOpenWhat(lang)
        }
    }
}
