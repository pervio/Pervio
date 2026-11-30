import Foundation

/// The open-source work this app ships whose licence asks to be named, with
/// the licence's own words (Resources/Licenses, copied from the package
/// sources the app is built from — the versions in Package.resolved).
///
/// Only what is NECESSARY is here:
///   * what is actually linked into the app or bundled with it — swift-system
///     and swift-argument-parser are resolved but never linked, so they are not;
///   * whose licence asks for it — swift-collections and swift-atomics carry
///     Apache 2.0 WITH the Runtime Library Exception, which lifts attribution
///     for code compiled into a product, so they are not;
///   * of the thirteen maths fonts SwiftMath packs, only the one the app draws
///     with (Latin Modern Math, its default). The other twelve sit unused in
///     SwiftMath's own bundle, which ships their licence files beside them.
/// `OpenSourceNoticesTests` holds the list to what is inside the built app (its
/// packages' resource bundles, its fonts); a package that brings neither is not
/// caught there, so adding one to project.yml means adding its row here.
enum OpenSourceNotices {
    struct Work: Identifiable, Equatable {
        let name: String
        let by: String
        let license: String
        let url: String
        /// Resource names (without ".txt") in the order shown: a NOTICE before the licence it goes with.
        let texts: [String]
        /// A line the licence asks to be shown in the product's documentation, in its own words.
        var credit: String? = nil
        var id: String { name }
    }

    static let works: [Work] = [
        Work(name: "Citadel", by: "Orlandos", license: "MIT",
             url: "https://github.com/orlandos-nl/Citadel", texts: ["license-mit-citadel"]),
        // Citadel compiles OpenBSD's bcrypt and Blowfish in (CCitadelBcrypt); blf.c's licence has the advertising clause.
        Work(name: "bcrypt, Blowfish (OpenBSD)", by: "Niels Provos, Ted Unangst", license: "ISC, BSD",
             url: "https://github.com/orlandos-nl/Citadel/tree/main/Sources/CCitadelBcrypt", texts: ["license-openbsd-bcrypt"],
             credit: "This product includes software developed by Niels Provos."),
        // swift-nio-ssh is the fork Citadel depends on (Wellz26/swift-nio-ssh); it ships no NOTICE of its own.
        Work(name: "SwiftNIO, swift-nio-ssh, Swift Crypto, swift-asn1, swift-log", by: "Apple Inc.", license: "Apache 2.0",
             url: "https://github.com/apple/swift-nio",
             texts: ["license-notice-swift-nio", "license-notice-swift-crypto", "license-notice-swift-asn1", "license-notice-swift-log", "license-apache-2.0"]),
        // Swift Crypto compiles BoringSSL in (CCryptoBoringSSL, Apache 2.0); its fiat-crypto field arithmetic is MIT.
        Work(name: "BoringSSL, fiat-crypto", by: "The BoringSSL Authors, the fiat-crypto authors", license: "Apache 2.0, MIT",
             url: "https://boringssl.googlesource.com/boringssl", texts: ["license-apache-2.0", "license-mit-fiat-crypto"]),
        Work(name: "BigInt", by: "Károly Lőrentey", license: "MIT",
             url: "https://github.com/attaswift/BigInt", texts: ["license-mit-bigint"]),
        Work(name: "SwiftTerm", by: "Miguel de Icaza, the xterm.js authors", license: "MIT",
             url: "https://github.com/migueldeicaza/SwiftTerm", texts: ["license-mit-swiftterm"]),
        Work(name: "SwiftMath, iosMath", by: "Computer Inspirations, MathChat", license: "MIT",
             url: "https://github.com/mgriebling/SwiftMath", texts: ["license-mit-swiftmath", "license-mit-iosmath"]),
        Work(name: "Latin Modern Math", by: "B. Jackowski, P. Strzelczyk, P. Pianowski", license: "GUST Font License",
             url: "https://www.gust.org.pl/projects/e-foundry/lm-math", texts: ["license-gust-font"]),
        Work(name: "MesloLGS NF", by: "André Berg, Nerd Fonts", license: "Apache 2.0, SIL OFL 1.1",
             url: "https://github.com/romkatv/powerlevel10k-media", texts: ["license-meslo", "license-nerd-fonts", "license-apache-2.0"]),
        Work(name: "lobe-icons", by: "LobeHub", license: "MIT",
             url: "https://github.com/lobehub/lobe-icons", texts: ["license-mit-lobe-icons"]),
    ]

    /// A licence text shipped in the app, or nil when it is missing.
    static func text(_ name: String, in bundle: Bundle = .main) -> String? {
        guard let url = bundle.url(forResource: name, withExtension: "txt") else { return nil }
        return try? String(contentsOf: url, encoding: .utf8)
    }
}
