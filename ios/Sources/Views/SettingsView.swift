import SwiftUI

/// Minimal app settings: the app language, the text size, how much a
/// notification says, the figure cache, the link to the privacy policy and the
/// open-source licences. No placeholder sections are pre-built.
///
/// "App language" governs both the prompts the app writes FOR THE MODEL (builder
/// seeds, 背景 attachment scaffolding, workflow pointers — see PromptLanguage)
/// AND the app's own interface chrome (buttons, footers, confirmations — see
/// UIStrings). One switch, no split. Server-side templates (e.g. the morning
/// report) and market catalog copy keep their author's language — that boundary
/// is deliberate and out of this setting's scope.
struct SettingsView: View {
    @Environment(\.dismiss) private var dismiss
    /// Backed by the same key PromptLanguage.current reads; absent = English.
    @AppStorage(PromptLanguage.defaultsKey) private var promptLanguageRaw
        = PromptLanguage.english.rawValue
    @AppStorage(TextSize.defaultsKey) private var textSizeRaw = TextSize.system.rawValue
    @AppStorage(NotificationMode.defaultsKey) private var notificationModeRaw
        = NotificationMode.full.rawValue
    @EnvironmentObject private var store: AppStore
    /// Names of the computers that have not been told the notification setting
    /// yet (see `NotificationSync`) — shown, because until they are told the
    /// setting is not true of them.
    @State private var notifyBehind: [String] = []
    @State private var notifyTelling = false
    /// The change being told now. A second choice waits for it: two changes on
    /// the wire at once could land on a computer in the wrong order.
    @State private var tellTask: Task<Void, Never>?
    @State private var figureCacheBytes: Int64 = 0

    private var notificationMode: NotificationMode {
        NotificationMode(rawValue: notificationModeRaw) ?? .full
    }

    /// Save the choice, then tell the computers. Saved first: the app's own
    /// behaviour (its banner, the Live Activity, registering with Apple)
    /// follows the setting at once, whether or not any computer answers.
    private func choose(_ mode: NotificationMode) {
        let old = notificationMode
        guard mode != old else { return }
        notificationModeRaw = mode.rawValue
        notifyTelling = true
        let profiles = store.profiles
        let before = tellTask
        tellTask = Task {
            await before?.value
            let still = await NotificationSync.modeChanged(
                from: old, to: mode, profiles: profiles,
                secret: { store.secret(for: $0) })
            // A later choice is still being told; its answer is the one to show.
            guard notificationMode == mode else { return }
            notifyBehind = still.map(\.name)
            notifyTelling = false
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Picker(L.settingsLanguageLabel(), selection: $promptLanguageRaw) {
                        ForEach(PromptLanguage.allCases) { lang in
                            Text(lang.displayName).tag(lang.rawValue)
                        }
                    }
                    .pickerStyle(.menu)
                } footer: {
                    Text(L.settingsLanguageFooter())
                }
                .listRowBackground(Palette.surface)

                Section {
                    Picker(L.settingsTextSize(), selection: $textSizeRaw) {
                        ForEach(TextSize.allCases) { s in
                            Text(s.displayName()).tag(s.rawValue)
                        }
                    }
                    .pickerStyle(.segmented)
                } footer: {
                    Text(L.settingsTextSizeFooter())
                }
                .listRowBackground(Palette.surface)

                // One row per choice, each saying what it costs — the third
                // turns off things a person would otherwise go looking for.
                Section {
                    ForEach(NotificationMode.allCases) { mode in
                        Button {
                            choose(mode)
                        } label: {
                            HStack(alignment: .top, spacing: 12) {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(mode.title())
                                        .foregroundStyle(Color.primary)
                                    Text(mode.explanation())
                                        .font(.footnote)
                                        .foregroundStyle(Color.secondary)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                                Spacer(minLength: 0)
                                Image(systemName: "checkmark")
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(Palette.accent)
                                    .opacity(mode == notificationMode ? 1 : 0)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("settings-notify-\(mode.rawValue)")
                        .accessibilityAddTraits(mode == notificationMode ? .isSelected : [])
                    }
                } header: {
                    Text(L.settingsNotifySection())
                } footer: {
                    if notifyTelling {
                        Text(L.settingsNotifyTelling())
                    } else if !notifyBehind.isEmpty {
                        Text(L.settingsNotifyBehind(notifyBehind))
                            .foregroundStyle(Color.orange)
                            .accessibilityIdentifier("settings-notify-behind")
                    }
                }
                .listRowBackground(Palette.surface)

                Section {
                    LabeledContent(L.settingsFigureCache()) {
                        Text(ByteCountFormatter.string(fromByteCount: figureCacheBytes,
                                                       countStyle: .file))
                            .foregroundStyle(.secondary)
                    }
                    Button(role: .destructive) {
                        Task.detached {
                            FigureStore.clearDisk()
                            let n = FigureStore.diskUsage()
                            await MainActor.run { figureCacheBytes = n }
                        }
                    } label: {
                        Text(L.settingsClearFigureCache())
                    }
                } header: {
                    Text(L.settingsStorageSection())
                } footer: {
                    Text(L.settingsStorageFooter())
                }
                .listRowBackground(Palette.surface)

                // The privacy policy, opened in the browser. It has to be
                // reachable from inside the app, not only from the store page
                // (App Review 5.1.1(i)).
                Section {
                    Link(destination: SiteLinks.privacy()) {
                        HStack {
                            Text(L.settingsPrivacyPolicy())
                                .foregroundStyle(Color.primary)
                            Spacer()
                            Image(systemName: "arrow.up.right")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(Color.secondary)
                        }
                    }
                    .accessibilityIdentifier("settings-privacy")
                    // The licences of the open-source work the app ships (LicensesView).
                    NavigationLink {
                        LicensesView()
                    } label: {
                        Text(L.settingsLicenses()).foregroundStyle(Color.primary)
                    }
                    .accessibilityIdentifier("settings-licenses")
                }
                .listRowBackground(Palette.surface)
            }
            .task {
                notifyBehind = NotificationSync.behind(profiles: store.profiles,
                                                       mode: notificationMode).map(\.name)
                let n = await Task.detached { FigureStore.diskUsage() }.value
                figureCacheBytes = n
            }
            // A computer was told while this page was open (iOS handed over a
            // token, or another computer came into use): the line follows.
            .onReceive(NotificationCenter.default.publisher(for: NotificationSync.didChange)) { _ in
                guard !notifyTelling else { return }
                notifyBehind = NotificationSync.behind(profiles: store.profiles,
                                                       mode: notificationMode).map(\.name)
            }
            .pervioBackground()
            .pervioBar(L.settingsTitle(), back: false)
            .toolbar {
                BarItem(.confirmationAction) {
                    BarWord(text: L.done(), weight: .semibold) { dismiss() }
                }
            }
        }
    }
}
