import XCTest
import WebKit
import NIOConcurrencyHelpers
import NIOCore
import NIOPosix
@testable import Pervio

/// The web preview (2026-11-06): which links are "a page on the Mac", what the
/// Mac reports as listening, and the tunnel itself — a loopback listener whose
/// every connection is piped to one port, here through a plain socket instead
/// of SSH so the relay logic is tested on its own.
struct TunnelTestTimeout: Error {}

final class WebPreviewTests: XCTestCase {

    func testOnlyLoopbackLinksOpenThePreview() {
        XCTAssertTrue(WebPreview.isLocal(URL(string: "http://localhost:3000/app")!))
        XCTAssertTrue(WebPreview.isLocal(URL(string: "http://127.0.0.1:8000")!))
        XCTAssertTrue(WebPreview.isLocal(URL(string: "https://localhost")!))
        XCTAssertTrue(WebPreview.isLocal(URL(string: "http://0.0.0.0:5173/")!))
        XCTAssertFalse(WebPreview.isLocal(URL(string: "https://github.com/pervio")!), "the web is Safari's")
        XCTAssertFalse(WebPreview.isLocal(URL(string: "pervio-file:///~/a.txt")!), "a Mac file link is the file preview's")
        XCTAssertFalse(WebPreview.isLocal(URL(string: "ssh://localhost")!), "only http(s)")
        XCTAssertEqual(WebPreview.port(of: URL(string: "http://localhost:3000/x")!), 3000)
        XCTAssertEqual(WebPreview.port(of: URL(string: "http://localhost/")!), 80, "the scheme's default")
        XCTAssertEqual(WebPreview.port(of: URL(string: "https://localhost/")!), 443)
        XCTAssertEqual(WebPreview.path(of: URL(string: "http://localhost:3000")!), "/")
        XCTAssertEqual(WebPreview.path(of: URL(string: "http://localhost:3000/docs?x=1")!), "/docs?x=1")
        XCTAssertEqual(WebPreview.rewrite(URL(string: "http://localhost:3000/docs?x=1")!, toLocalPort: 54321)?.absoluteString,
                       "http://127.0.0.1:54321/docs?x=1", "the page's own absolute link, re-aimed at the phone's end")
    }

    func testListeningPortsDecodeFromTheMacsRows() throws {
        let rows = try JSONDecoder().decode([ListeningPort].self, from: Data(
            #"[{"port":3000,"bind":"loopback","process":"node","pid":42,"since":1792500000},{"port":8080,"bind":"all","process":"nginx","pid":7,"since":0},{"process":"broken"}]"#.utf8))
        XCTAssertEqual(rows.map(\.port), [3000, 8080, 0], "a broken row decodes to port 0 (the service drops it) instead of failing the list")
        XCTAssertTrue(rows[0].isLoopback); XCTAssertFalse(rows[1].isLoopback)
        XCTAssertNotNil(rows[0].sinceDate); XCTAssertNil(rows[1].sinceDate, "0 = the Mac could not say")
    }

    /// A test "Mac": an echo server on the phone's loopback; the opener dials it
    /// with a plain socket, the way the app dials with a direct-tcpip channel.
    private final class SocketOpener: TunnelOpener {
        let group: EventLoopGroup; let port: Int
        var opened = 0
        init(group: EventLoopGroup, port: Int) { self.group = group; self.port = port }
        func openStream(toLoopbackPort port: Int) async throws -> Channel {
            XCTAssertEqual(port, self.port, "the tunnel asks for the port it was made for")
            opened += 1
            return try await ClientBootstrap(group: group).connect(host: "127.0.0.1", port: self.port).get()
        }
    }

    private final class Echo: ChannelInboundHandler {
        typealias InboundIn = ByteBuffer
        func channelRead(context: ChannelHandlerContext, data: NIOAny) { context.writeAndFlush(data, promise: nil) }
    }

    /// Reads everything until the far end closes, then hands it over.
    private final class Collector: ChannelInboundHandler {
        typealias InboundIn = ByteBuffer
        let promise: EventLoopPromise<String>
        let until: String
        private var text = ""
        private var done = false
        init(promise: EventLoopPromise<String>, until: String = "\n") { self.promise = promise; self.until = until }
        private func finish() { if !done { done = true; promise.succeed(text) } }
        func channelRead(context: ChannelHandlerContext, data: NIOAny) {
            var b = unwrapInboundIn(data); text += b.readString(length: b.readableBytes) ?? ""
            if text.hasSuffix(until) { finish(); context.close(promise: nil) }
        }
        func channelInactive(context: ChannelHandlerContext) { finish(); context.fireChannelInactive() }
        func errorCaught(context: ChannelHandlerContext, error: Error) { finish(); context.close(promise: nil) }
    }

    func testBytesGoThroughTheTunnelAndBackAndStopClosesEverything() async throws {
        let group = MultiThreadedEventLoopGroup(numberOfThreads: 1)
        defer { try? group.syncShutdownGracefully() }
        let echo = try await ServerBootstrap(group: group)
            .childChannelInitializer { $0.pipeline.addHandler(Echo()) }
            .bind(host: "127.0.0.1", port: 0).get()
        let macPort = echo.localAddress!.port!
        let opener = SocketOpener(group: group, port: macPort)
        let tunnel = SSHTunnel(opener: opener, targetPort: macPort, group: group)
        let local = try await tunnel.start()
        XCTAssertGreaterThan(local, 0, "a free port on the phone's loopback")
        XCTAssertNotEqual(local, macPort, "the Mac's port was taken here (by the test's own echo), so another was picked")

        // Two conversations through the one tunnel, each its own stream to the Mac.
        // Each begins as the preview's page begins: a request's head with the
        // pipe's word in its cookie. The Mac (an echo here) gets every byte of it.
        for said in ["hello tunnel\n", "second line\n"] {
            let word = "POST /echo HTTP/1.1\r\nHost: 127.0.0.1\r\nCookie: theme=dark; \(PreviewGate.name)=\(tunnel.token)\r\n\r\n" + said
            let promise = group.next().makePromise(of: String.self)
            let client = try await ClientBootstrap(group: group)
                .channelInitializer { $0.pipeline.addHandler(Collector(promise: promise, until: said)) }
                .connect(host: "127.0.0.1", port: local).get()
            var buf = client.allocator.buffer(capacity: 256); buf.writeString(word)
            try await client.writeAndFlush(buf).get()
            let timeout = group.next().scheduleTask(in: .seconds(15)) { promise.fail(TunnelTestTimeout()) }
            let back = try await promise.futureResult.get()
            timeout.cancel()
            XCTAssertEqual(back, word, "what went in came back through the Mac's echo")
        }
        XCTAssertEqual(opener.opened, 2, "one stream to the Mac per connection on the phone")

        await tunnel.stop()
        do {
            _ = try await ClientBootstrap(group: group).connect(host: "127.0.0.1", port: local).get()
            XCTFail("the listener must be gone after stop")
        } catch { /* refused: nothing listens behind the person's back */ }
        try await echo.close().get()
    }

    // MARK: - Who may come through

    /// The cases both apps are held to (PreviewGateCases.json, read by the
    /// Android app's WebPreviewTest too): what is let through, what is
    /// refused, and what is still waited for.
    func testTheGateLetsInWhatTheAndroidAppsGateLetsIn() throws {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "PreviewGateCases", withExtension: "json"))
        let doc = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let token = try XCTUnwrap(doc["token"] as? String)
        let cases = try XCTUnwrap(doc["cases"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 21)
        for c in cases {
            let name = try XCTUnwrap(c["name"] as? String)
            let bytes = Array(try XCTUnwrap(c["bytes"] as? String).utf8)
            XCTAssertEqual(PreviewGate.verdict(bytes, token: token).rawValue, try XCTUnwrap(c["expect"] as? String), name)
        }
    }

    func testAWordIsMadeAnewEachTimeAndTheCookieIsNotForScripts() throws {
        let a = PreviewGate.newToken(), b = PreviewGate.newToken()
        XCTAssertEqual(a.count, 32); XCTAssertEqual(b.count, 32)
        XCTAssertTrue(a.allSatisfy { $0.isHexDigit })
        XCTAssertNotEqual(a, b)
        let cookie = try XCTUnwrap(PreviewGate.cookie(token: a, host: "127.0.0.1"))
        XCTAssertEqual([cookie.name, cookie.value, cookie.domain, cookie.path], [PreviewGate.name, a, "127.0.0.1", "/"])
        XCTAssertTrue(cookie.isHTTPOnly, "the page's scripts cannot read it")
        XCTAssertTrue(cookie.isSessionOnly, "it does not outlive the preview")
        // A pipe opened with a short word lets nobody in — not everybody.
        for short in ["", "abc"] {
            XCTAssertEqual(PreviewGate.verdict(Array("GET / HTTP/1.1\r\nCookie: \(PreviewGate.name)=\(short)\r\n\r\n".utf8), token: short), .refuse)
        }
        // A head that never ends is not waited for beyond the limit.
        XCTAssertEqual(PreviewGate.verdict(Array(("GET / HTTP/1.1\r\nX: " + String(repeating: "a", count: PreviewGate.maxHead)).utf8), token: a), .refuse)
        // What a stranger is told says how long it is.
        let refusal = String(decoding: PreviewGate.refusal, as: UTF8.self)
        let body = try XCTUnwrap(refusal.components(separatedBy: "\r\n\r\n").last)
        XCTAssertTrue(refusal.contains("Content-Length: \(body.utf8.count)\r\n"), refusal)
    }

    /// Another app on the phone reaches the listener and nothing behind it:
    /// it is told no, and NO stream to the Mac is opened for it — not "opened
    /// and then closed": the far end's openings are counted.
    func testAStrangerIsRefusedAndNoStreamToTheMacIsOpenedForIt() async throws {
        let group = MultiThreadedEventLoopGroup(numberOfThreads: 1)
        defer { try? group.syncShutdownGracefully() }
        let echo = try await ServerBootstrap(group: group)
            .childChannelInitializer { $0.pipeline.addHandler(Echo()) }
            .bind(host: "127.0.0.1", port: 0).get()
        let macPort = echo.localAddress!.port!
        let opener = SocketOpener(group: group, port: macPort)
        let tunnel = SSHTunnel(opener: opener, targetPort: macPort, group: group)
        let local = try await tunnel.start()

        func say(_ bytes: [UInt8]) async throws -> String {
            let promise = group.next().makePromise(of: String.self)
            let client = try await ClientBootstrap(group: group)
                .channelInitializer { $0.pipeline.addHandler(Collector(promise: promise, until: "\u{0}never\u{0}")) }
                .connect(host: "127.0.0.1", port: local).get()
            var buf = client.allocator.buffer(capacity: bytes.count); buf.writeBytes(bytes)
            try await client.writeAndFlush(buf).get()
            let timeout = group.next().scheduleTask(in: .seconds(15)) { promise.fail(TunnelTestTimeout()) }
            defer { timeout.cancel() }
            return try await promise.futureResult.get()   // until the listener closes the connection
        }
        let wrong = String(repeating: "0", count: 32)
        for head in ["GET / HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n",
                     "GET / HTTP/1.1\r\nCookie: \(PreviewGate.name)=\(wrong)\r\n\r\n",
                     "GET /?\(PreviewGate.name)=\(tunnel.token) HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n"] {
            let answer = try await say(Array(head.utf8))
            XCTAssertTrue(answer.hasPrefix("HTTP/1.1 403 "), "told no: \(answer.prefix(40))")
            XCTAssertFalse(answer.contains("Host: 127.0.0.1"), "nothing came back from the Mac")
        }
        // Not a request at all: closed without a word.
        let silent = try await say([0x16, 0x03, 0x01, 0x02, 0x00])
        XCTAssertEqual(silent, "")
        XCTAssertEqual(opener.opened, 0, "nobody was carried to the Mac")

        await tunnel.stop()
        try await echo.close().get()
    }

    /// A test "Mac" that serves a page: the page, and one thing more that the
    /// page's own script asks for once it is shown. Every path asked for is
    /// written down.
    private final class TinySite: ChannelInboundHandler {
        typealias InboundIn = ByteBuffer
        let asked: NIOLockedValueBox<[String]>
        private var text = ""
        init(asked: NIOLockedValueBox<[String]>) { self.asked = asked }
        func channelRead(context: ChannelHandlerContext, data: NIOAny) {
            var b = unwrapInboundIn(data); text += b.readString(length: b.readableBytes) ?? ""
            guard text.contains("\r\n\r\n") else { return }
            let path = text.components(separatedBy: "\r\n").first?.split(separator: " ").dropFirst().first.map(String.init) ?? "/"
            text = ""
            asked.withLockedValue { $0.append(path) }
            let (status, type, body): (String, String, String)
            switch path {
            case "/": (status, type, body) = ("200 OK", "text/html; charset=utf-8",
                "<!doctype html><html><body><h1>GATE_PAGE</h1><p id=\"fetched\"></p><script>fetch('/fetched.txt').then(function (r) { return r.text() }).then(function (t) { document.getElementById('fetched').textContent = t })</script></body></html>")
            case "/fetched.txt": (status, type, body) = ("200 OK", "text/plain", "GATE_FETCHED")
            default: (status, type, body) = ("404 Not Found", "text/plain", "no")
            }
            var out = context.channel.allocator.buffer(capacity: 512)
            out.writeString("HTTP/1.1 \(status)\r\nContent-Type: \(type)\r\nContent-Length: \(body.utf8.count)\r\nConnection: close\r\n\r\n\(body)")
            context.writeAndFlush(NIOAny(out)).whenComplete { _ in context.close(promise: nil) }
        }
    }

    /// The real thing on this side: a web view given the pipe's word the way
    /// the preview gives it comes through — the page, and what the page's own
    /// script asks for afterwards — and cannot read the word from a script.
    /// A web view that was not given it gets the refusal, and the Mac's page
    /// is not asked for it.
    @MainActor
    func testAWebViewWithTheWordComesThroughScriptsAndAll_andOneWithoutDoesNot() async throws {
        let group = MultiThreadedEventLoopGroup(numberOfThreads: 1)
        defer { try? group.syncShutdownGracefully() }
        let asked = NIOLockedValueBox<[String]>([])
        let site = try await ServerBootstrap(group: group)
            .childChannelInitializer { $0.pipeline.addHandler(TinySite(asked: asked)) }
            .bind(host: "127.0.0.1", port: 0).get()
        let macPort = site.localAddress!.port!
        let tunnel = SSHTunnel(opener: SocketOpener(group: group, port: macPort), targetPort: macPort, group: group)
        let local = try await tunnel.start()
        let address = try XCTUnwrap(URL(string: "http://127.0.0.1:\(local)/"))

        func webView() -> WKWebView {
            let cfg = WKWebViewConfiguration()
            cfg.websiteDataStore = .nonPersistent()
            return WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 600), configuration: cfg)
        }
        /// What `script` says in `web`, asked until it says `wanted` (a page takes a moment to load and to run).
        func wait(_ web: WKWebView, _ script: String, toContain wanted: String) async -> String {
            var last = ""
            for _ in 0..<75 {
                last = ((try? await web.evaluateJavaScript(script)) as? String) ?? ""
                if last.contains(wanted) { return last }
                try? await Task.sleep(nanoseconds: 200_000_000)
            }
            return last
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        defer { window.isHidden = true }

        let own = webView()
        window.addSubview(own); window.makeKeyAndVisible()
        await WebPreviewModel.giveWord(tunnel.token, to: own.configuration.websiteDataStore.httpCookieStore)
        own.load(URLRequest(url: address))
        let fetched = await wait(own, "document.getElementById('fetched') ? document.getElementById('fetched').textContent : ''", toContain: "GATE_FETCHED")
        XCTAssertEqual(fetched, "GATE_FETCHED", "the page came through, and so did what its script asked for")
        XCTAssertEqual(asked.withLockedValue { $0 }, ["/", "/fetched.txt"])
        let readable = ((try? await own.evaluateJavaScript("String(document.cookie)")) as? String) ?? "?"
        XCTAssertFalse(readable.contains(PreviewGate.name), "the page's scripts cannot read the word: \(readable)")

        let other = webView()
        window.addSubview(other)
        other.load(URLRequest(url: address))
        let told = await wait(other, "document.body ? document.body.innerText : ''", toContain: "not its page")
        XCTAssertTrue(told.contains("Pervio web preview: this connection is not its page."), "a web view without the word is refused: \(told)")
        XCTAssertEqual(asked.withLockedValue { $0 }, ["/", "/fetched.txt"], "and the Mac's page was not asked for it")

        await tunnel.stop()
        try await site.close().get()
    }

    func testTheTunnelPrefersTheMacsPortNumberWhenFree() async throws {
        let group = MultiThreadedEventLoopGroup(numberOfThreads: 1)
        defer { try? group.syncShutdownGracefully() }
        let echo = try await ServerBootstrap(group: group)
            .childChannelInitializer { $0.pipeline.addHandler(Echo()) }
            .bind(host: "127.0.0.1", port: 0).get()
        let macPort = echo.localAddress!.port!
        // Pretend the Mac's service is on a port that IS free here.
        let probe = try await ServerBootstrap(group: group).bind(host: "127.0.0.1", port: 0).get()
        let free = probe.localAddress!.port!
        try await probe.close().get()
        let tunnel = SSHTunnel(opener: SocketOpener(group: group, port: macPort), targetPort: macPort, group: group)
        let local = try await tunnel.start(preferring: free)
        XCTAssertEqual(local, free, "a page's absolute localhost:<port> links keep working when the phone has that port free")
        await tunnel.stop()
        try await echo.close().get()
    }
}
