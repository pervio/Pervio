import XCTest
import SwiftUI
import UIKit
@testable import Pervio

/// The open-source licences page (Settings → Open Source Licenses): every text
/// it names is in the app and is the licence it says, the lines two licences
/// ask to be shown are there word for word, and what the built app carries —
/// its packages' resource bundles, its fonts — is accounted for.
@MainActor
final class OpenSourceNoticesTests: XCTestCase {
    func testEveryTextIsInTheAppAndIsTheLicenceItSays() throws {
        for work in OpenSourceNotices.works {
            XCTAssertFalse(work.texts.isEmpty, work.name)
            for name in work.texts {
                let text = try XCTUnwrap(OpenSourceNotices.text(name), "\(name).txt is not in the app")
                let flat = text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
                let says: String
                switch name {
                case "license-apache-2.0": says = "Apache License Version 2.0"
                case _ where name.hasPrefix("license-notice-"): says = "Apache License"
                case _ where name.hasPrefix("license-mit-"): says = "Permission is hereby granted, free of charge"
                case "license-openbsd-bcrypt": says = "Permission to use, copy, modify, and distribute this software"
                case "license-gust-font": says = "GUST Font License"
                case "license-meslo": says = "Apache License"
                case "license-nerd-fonts": says = "SIL OPEN FONT LICENSE"
                default: XCTFail("a text the test does not know: \(name)"); continue
                }
                XCTAssertTrue(flat.localizedCaseInsensitiveContains(says), "\(name) says \"\(says)\"")
            }
        }
    }

    func testEachMITTextCarriesItsOwnCopyrightLine() throws {
        let holders = ["license-mit-citadel": "Orlandos", "license-mit-bigint": "Károly Lőrentey", "license-mit-swiftterm": "Miguel de Icaza",
                       "license-mit-swiftmath": "Computer Inspirations", "license-mit-iosmath": "MathChat", "license-mit-fiat-crypto": "fiat-crypto",
                       "license-mit-lobe-icons": "LobeHub"]
        for (name, holder) in holders {
            let text = try XCTUnwrap(OpenSourceNotices.text(name))
            XCTAssertTrue(text.split(separator: "\n").contains { $0.localizedCaseInsensitiveContains("copyright") && $0.contains(holder) }, "\(name) names \(holder)")
        }
        // Blowfish's licence asks for this line wherever the product is advertised with it; the page shows it, and it is the licence's own.
        let credit = try XCTUnwrap(OpenSourceNotices.works.first { $0.name.hasPrefix("bcrypt") }?.credit)
        XCTAssertEqual(credit, "This product includes software developed by Niels Provos.")
        XCTAssertTrue(try XCTUnwrap(OpenSourceNotices.text("license-openbsd-bcrypt")).contains(credit))
    }

    /// What the built app carries, by the row it comes under. A resource bundle
    /// or a font not here is one the page has not been told about.
    func testWhatTheAppCarriesIsOnThePage() throws {
        let rows = Set(OpenSourceNotices.works.map(\.name))
        let bundleRows = ["SwiftMath_SwiftMath": "SwiftMath, iosMath", "swift-crypto_": "SwiftNIO, swift-nio-ssh, Swift Crypto, swift-asn1, swift-log",
                          "swift-nio_": "SwiftNIO, swift-nio-ssh, Swift Crypto, swift-asn1, swift-log"]
        let fontRows = ["MesloLGS-NF-Regular": "MesloLGS NF"]
        let root = try XCTUnwrap(Bundle.main.resourceURL)
        let items = try FileManager.default.contentsOfDirectory(atPath: root.path)
        let bundles = items.filter { $0.hasSuffix(".bundle") }.map { ($0 as NSString).deletingPathExtension }
        XCTAssertFalse(bundles.isEmpty)
        for b in bundles {
            let row = try XCTUnwrap(bundleRows.first { b.hasPrefix($0.key) }?.value, "\(b).bundle is in the app and on no row of the licences page")
            XCTAssertTrue(rows.contains(row), row)
        }
        // Swift Crypto's bundles are the sign that BoringSSL is compiled in.
        if bundles.contains(where: { $0.contains("CCryptoBoringSSL") }) { XCTAssertTrue(rows.contains("BoringSSL, fiat-crypto")) }
        for f in items where f.hasSuffix(".ttf") || f.hasSuffix(".otf") {
            let row = try XCTUnwrap(fontRows[(f as NSString).deletingPathExtension], "\(f) is in the app and on no row")
            XCTAssertTrue(rows.contains(row), row)
        }
        // The maths font the app draws with is SwiftMath's default, and that is the one on the page.
        XCTAssertTrue(rows.contains("Latin Modern Math"))
    }

    /// Pictures of the list and of one licence (the one with a line to show), for looking at.
    func testThePagesDraw() throws {
        try picture(NavigationStack { LicensesView() }, "licenses")
        let bcrypt = try XCTUnwrap(OpenSourceNotices.works.first { $0.credit != nil })
        try picture(NavigationStack { LicenseTextView(work: bcrypt) }, "license-bcrypt")
    }

    private func picture<V: View>(_ view: V, _ name: String) throws {
        let host = UIHostingController(rootView: view.environment(\.colorScheme, .dark))
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        let w = scene.map { UIWindow(windowScene: $0) } ?? UIWindow(frame: .zero)
        w.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        w.rootViewController = host
        w.makeKeyAndVisible()
        host.view.frame = w.bounds
        RunLoop.main.run(until: Date().addingTimeInterval(0.8))
        // A picture to look at, outside ~/Documents (the simulator writing there wedges on a permission prompt).
        // Kept only when asked for: `mkdir /private/tmp/pervio-ios-pictures` before the run. An ordinary run
        // draws the page and leaves nothing behind.
        let out = URL(fileURLWithPath: "/private/tmp/pervio-ios-pictures")
        let keep = FileManager.default.fileExists(atPath: out.path)
        let picture = UIGraphicsImageRenderer(bounds: w.bounds).image { _ in w.drawHierarchy(in: w.bounds, afterScreenUpdates: true) }
        XCTAssertNotNil(picture.pngData(), name)
        if keep { try picture.pngData()?.write(to: out.appendingPathComponent("\(name).png")) }
        w.isHidden = true
    }
}
