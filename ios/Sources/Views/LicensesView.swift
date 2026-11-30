import SwiftUI

/// Settings → Open source licenses: one row per work the app ships whose
/// licence asks to be named (OpenSourceNotices), and on a tap the licence in
/// its own words — the same page the Android app has.
struct LicensesView: View {
    var body: some View {
        List {
            Section {
                ForEach(OpenSourceNotices.works) { work in
                    NavigationLink {
                        LicenseTextView(work: work)
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(work.name).foregroundStyle(Color.primary)
                            Text("\(work.by) · \(work.license)")
                                .font(.caption).foregroundStyle(Color.secondary)
                        }
                        .padding(.vertical, 2)
                    }
                    .accessibilityIdentifier("license-row")
                    .listRowBackground(Palette.surface)
                }
            } header: {
                Text(L.licensesNote()).font(.footnote).textCase(nil)
            }
        }
        .pervioBackground()
        .pervioBar(L.settingsLicenses())
    }
}

/// One work's licence: who made it and where it lives, the line its licence
/// asks to be shown, then each text as written — lines kept whole (the texts
/// are cut at about 78 characters, wider than a phone) and sliding sideways.
struct LicenseTextView: View {
    let work: OpenSourceNotices.Work

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text("\(work.by) · \(work.license)").font(.footnote).foregroundStyle(Color.secondary)
                if let url = URL(string: work.url) {
                    Link(work.url, destination: url).font(.footnote).foregroundStyle(Palette.accent)
                        .lineLimit(1).truncationMode(.middle)
                }
                if let credit = work.credit {
                    Text(credit).font(.subheadline).foregroundStyle(Color.primary)
                        .accessibilityIdentifier("license-credit")
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    VStack(alignment: .leading, spacing: 16) {
                        ForEach(work.texts, id: \.self) { name in
                            Text(OpenSourceNotices.text(name)?.trimmingCharacters(in: .newlines) ?? "")
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundStyle(Color.primary)
                                .fixedSize(horizontal: true, vertical: false)
                                .textSelection(.enabled)
                        }
                    }
                }
                .accessibilityIdentifier("license-text")
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .pervioBackground()
        .pervioBar(work.name)
    }
}
