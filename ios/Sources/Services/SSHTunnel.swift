import Foundation
import Security
import Citadel
import NIOConcurrencyHelpers
import NIOCore
import NIOPosix
import NIOSSH

/// Something that can open a byte stream to a TCP port on the Mac's own
/// loopback: the SSH connection in the app (a direct-tcpip channel, the same
/// kind a jump host rides), a plain socket in the tests.
protocol TunnelOpener: AnyObject {
    /// A channel whose inbound and outbound data are `ByteBuffer`s.
    func openStream(toLoopbackPort port: Int) async throws -> Channel
}

/// Who may come through the web preview's listener. The listener is on the
/// phone's own loopback, and so is open to every app on the phone: without
/// this, any of them that is running could reach the page being previewed — a
/// development server on the person's computer that trusts whoever reaches
/// it — for as long as the preview is up.
///
/// The preview's own page carries a word nobody else has: made anew each time
/// the pipe is opened, given to the preview's web view as a cookie (`name`)
/// the page's scripts cannot read, and so sent with everything that page asks
/// for — its files, its requests, the socket its live reload holds. A
/// connection is carried to the computer only when the head of its first
/// request has that cookie; any other is answered 403 and closed, and no
/// stream to the computer is opened for it at all.
///
/// The rules are the Android app's `PreviewGate` case for case: both are held
/// to ios/Tests/Store/PreviewGateCases.json.
enum PreviewGate {
    static let name = "pervio_gate"
    /// A head larger than this is not waited for: no browser sends one.
    static let maxHead = 64 * 1024
    /// How long a connection may take to send its head before it is let go.
    static let headTimeout: TimeAmount = .seconds(30)

    enum Verdict: String { case admit, refuse, more }

    /// A word for one opening of the pipe: 128 bits from the system's source, as 32 hex digits.
    static func newToken() -> String {
        var bytes = [UInt8](repeating: 0, count: 16)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    /// The cookie the preview's web view is given for the pipe's address:
    /// this session only, and not readable by the page's scripts.
    static func cookie(token: String, host: String) -> HTTPCookie? {
        HTTPCookie(properties: [.name: name, .value: token, .domain: host, .path: "/", HTTPCookiePropertyKey("HttpOnly"): "TRUE"])
    }

    /// What to make of the first bytes a connection has sent. A browser's
    /// request begins with its method in capitals and its head ends at the
    /// first empty line; until that line has arrived there is nothing to
    /// decide — unless what has arrived cannot be a request at all, or is
    /// already too much.
    static func verdict(_ bytes: [UInt8], token: String) -> Verdict {
        guard let first = bytes.first else { return .more }
        guard first >= UInt8(ascii: "A"), first <= UInt8(ascii: "Z") else { return .refuse }
        guard let end = headEnd(bytes) else { return bytes.count >= maxHead ? .refuse : .more }
        guard token.count >= 32 else { return .refuse }   // never admit on a word too short to be one of ours
        let head = String(decoding: bytes[..<end], as: Unicode.ASCII.self)
        for line in head.components(separatedBy: "\r\n").dropFirst() {
            guard let colon = line.firstIndex(of: ":"), colon != line.startIndex,
                  line[..<colon].trimmingCharacters(in: .whitespaces).lowercased() == "cookie" else { continue }
            for pair in line[line.index(after: colon)...].split(separator: ";", omittingEmptySubsequences: false) {
                guard let eq = pair.firstIndex(of: "="), eq != pair.startIndex else { continue }
                if pair[..<eq].trimmingCharacters(in: .whitespaces) == name,
                   pair[pair.index(after: eq)...].trimmingCharacters(in: .whitespaces) == token { return .admit }
            }
        }
        return .refuse
    }

    /// Where the head ends — the index just before its closing empty line — or nil while that line has not arrived.
    private static func headEnd(_ bytes: [UInt8]) -> Int? {
        guard bytes.count >= 4 else { return nil }
        for i in 0...(bytes.count - 4) where bytes[i] == 13 && bytes[i + 1] == 10 && bytes[i + 2] == 13 && bytes[i + 3] == 10 { return i }
        return nil
    }

    /// What a connection that is not the preview's own is told, before it is closed.
    static let refusal: [UInt8] = Array(("HTTP/1.1 403 Forbidden\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: 53\r\nConnection: close\r\n\r\n"
        + "Pervio web preview: this connection is not its page.\n").utf8)
}

/// The gate at the listener's door: holds what a connection sends until
/// `PreviewGate` has a verdict. Admitted — it calls `onAdmit` (which opens
/// the stream to the Mac), hands on what it held, and steps out of the way.
/// Refused — it answers 403 (to something that spoke like a browser), closes,
/// and `onAdmit` is never called.
final class PreviewGateHandler: ChannelInboundHandler, RemovableChannelHandler {
    typealias InboundIn = ByteBuffer
    typealias OutboundOut = ByteBuffer
    private let token: String
    private let onAdmit: () -> Void
    private var held: [UInt8] = []
    private var decided = false
    private var timeout: Scheduled<Void>?

    init(token: String, onAdmit: @escaping () -> Void) {
        self.token = token
        self.onAdmit = onAdmit
    }

    func handlerAdded(context: ChannelHandlerContext) {
        // A connection that says nothing is not kept: it is let go after a while.
        timeout = context.eventLoop.scheduleTask(in: PreviewGate.headTimeout) { [weak self] in
            guard let self, !self.decided else { return }
            self.decided = true
            context.close(promise: nil)
        }
    }

    func channelRead(context: ChannelHandlerContext, data: NIOAny) {
        if decided { context.fireChannelRead(data); return }   // admitted, and not yet out of the pipeline
        var buf = unwrapInboundIn(data)
        held.append(contentsOf: buf.readBytes(length: buf.readableBytes) ?? [])
        switch PreviewGate.verdict(held, token: token) {
        case .more:
            return
        case .admit:
            decided = true
            timeout?.cancel()
            onAdmit()
            var out = context.channel.allocator.buffer(capacity: held.count)
            out.writeBytes(held)
            held = []
            context.fireChannelRead(NIOAny(out))                 // what was held is the start of what is carried
            context.pipeline.removeHandler(self, promise: nil)
        case .refuse:
            decided = true
            timeout?.cancel()
            let spokeLikeABrowser = held.first.map { $0 >= UInt8(ascii: "A") && $0 <= UInt8(ascii: "Z") } ?? false
            held = []
            guard spokeLikeABrowser else { context.close(promise: nil); return }
            var out = context.channel.allocator.buffer(capacity: PreviewGate.refusal.count)
            out.writeBytes(PreviewGate.refusal)
            context.writeAndFlush(NIOAny(out)).whenComplete { _ in context.close(promise: nil) }
        }
    }

    func channelInactive(context: ChannelHandlerContext) {
        timeout?.cancel()
        context.fireChannelInactive()
    }
}

/// The web preview's pipe (2026-11-06, the person's ask: see the Mac's dev
/// server on the phone): a listener on the PHONE's loopback whose every
/// connection is carried through `opener` to ONE port on the Mac's loopback.
/// Only 127.0.0.1 on the Mac is ever the target — the phone picks a port, not
/// a host. Of the apps on this phone, only the preview's own page is carried:
/// a connection must show `token` (`PreviewGate`) before a stream to the Mac
/// is opened for it. Lives while the preview is on screen; `stop()` closes the
/// listener and every stream through it, so nothing stays open behind the
/// person's back.
final class SSHTunnel {
    let opener: TunnelOpener
    let targetPort: Int
    /// The word the preview's own page shows at the door.
    let token: String
    private let group: EventLoopGroup
    private var server: Channel?
    private let streams = NIOLockedValueBox<[ObjectIdentifier: Channel]>([:])
    private(set) var localPort: Int = 0

    /// One loop for every tunnel the app opens: the relay does no work of its own.
    static let sharedGroup = MultiThreadedEventLoopGroup(numberOfThreads: 1)

    init(opener: TunnelOpener, targetPort: Int, token: String = PreviewGate.newToken(), group: EventLoopGroup = SSHTunnel.sharedGroup) {
        self.opener = opener
        self.targetPort = targetPort
        self.token = token
        self.group = group
    }

    /// Binds the phone's 127.0.0.1 — on `preferred` when that port is free
    /// (a page's own absolute localhost:3000 links then keep working), else on
    /// any free port. Returns the local port the page is served on.
    func start(preferring preferred: Int? = nil) async throws -> Int {
        let opener = self.opener, target = targetPort, streams = self.streams, token = self.token
        let bootstrap = ServerBootstrap(group: group)
            .serverChannelOption(ChannelOptions.socketOption(.so_reuseaddr), value: 1)
            .childChannelInitializer { local in
                // The gate first, then the relay — both on at once. The gate
                // holds what the connection sends until it knows whose it is;
                // only for the preview's own page is the stream to the Mac
                // opened (`onAdmit`). The relay QUEUES what the gate hands on
                // until that far end exists (a browser talks first), and then
                // the queue drains into it. Nothing here depends on when NIO
                // starts reading.
                let relay = TunnelRelay()
                streams.withLockedValue { $0[ObjectIdentifier(local)] = local }   // closed with the listener, even while still at the gate
                local.closeFuture.whenComplete { _ in
                    streams.withLockedValue { _ = $0.removeValue(forKey: ObjectIdentifier(local)) }
                }
                let gate = PreviewGateHandler(token: token) {
                    Task {
                        do {
                            let remote = try await opener.openStream(toLoopbackPort: target)
                            try await remote.pipeline.addHandler(TunnelRelay(to: local)).get()
                            local.eventLoop.execute { relay.attach(remote) }
                        } catch {
                            local.close(promise: nil)             // no far end: the page's connection ends
                        }
                    }
                }
                return local.pipeline.addHandler(gate).flatMap { local.pipeline.addHandler(relay) }
            }
        var bound: Channel? = nil
        if let preferred, preferred > 0 {
            bound = try? await bootstrap.bind(host: "127.0.0.1", port: preferred).get()
        }
        let channel: Channel
        if let bound { channel = bound } else { channel = try await bootstrap.bind(host: "127.0.0.1", port: 0).get() }
        server = channel
        localPort = channel.localAddress?.port ?? 0
        return localPort
    }

    /// Closes the listener and every connection through it.
    func stop() async {
        let open = streams.withLockedValue { s -> [Channel] in let v = Array(s.values); s.removeAll(); return v }
        for ch in open { ch.close(promise: nil) }
        if let server { try? await server.close().get() }
        server = nil
        localPort = 0
    }
}

/// Copies what one side reads onto the other, and ends the partner when its
/// own side ends — one per direction, the whole relay. Made without a partner
/// it queues what it reads until `attach` names one (the page's first bytes
/// arrive before the stream to the Mac is open). Every call lands on the
/// channel's own event loop.
final class TunnelRelay: ChannelInboundHandler {
    typealias InboundIn = ByteBuffer
    private var partner: Channel?
    private var queued: [ByteBuffer] = []
    private var ended = false
    init(to partner: Channel? = nil) { self.partner = partner }

    func attach(_ channel: Channel) {
        partner = channel
        if ended { channel.close(promise: nil); return }
        for buf in queued { channel.writeAndFlush(buf, promise: nil) }
        queued.removeAll()
    }
    func channelRead(context: ChannelHandlerContext, data: NIOAny) {
        let buf = unwrapInboundIn(data)
        if let partner { partner.writeAndFlush(buf, promise: nil) } else { queued.append(buf) }
    }
    func channelInactive(context: ChannelHandlerContext) {
        ended = true
        partner?.close(promise: nil)
        context.fireChannelInactive()
    }
    func errorCaught(context: ChannelHandlerContext, error: Error) {
        ended = true
        context.close(promise: nil)
        partner?.close(promise: nil)
    }
}

extension SSHService: TunnelOpener {
    /// A direct-tcpip channel to the Mac's own loopback — the target host is
    /// fixed here, so a preview can only ever reach the Mac itself. sshd with
    /// `AllowTcpForwarding no` refuses the channel; the preview says so.
    func openStream(toLoopbackPort port: Int) async throws -> Channel {
        guard let client = self.client else { throw ConnectionError(message: "Not connected") }
        let origin = try SocketAddress(ipAddress: "127.0.0.1", port: 0)
        return try await client.createDirectTCPIPChannel(
            using: SSHChannelType.DirectTCPIP(targetHost: "127.0.0.1", targetPort: port, originatorAddress: origin)
        ) { channel in channel.eventLoop.makeSucceededVoidFuture() }
    }
}
