import Darwin
import Foundation
import Network

@MainActor
final class LanSmsSync {
    struct Endpoint: Decodable {
        let host: String
        let port: UInt16
    }

    private final class Peer {
        let connection: NWConnection
        var link: SecureLink

        init(_ connection: NWConnection, link: SecureLink) {
            self.connection = connection
            self.link = link
        }
    }

    private let monitors = [NWPathMonitor(), NWPathMonitor(requiredInterfaceType: .wifi),
                            NWPathMonitor(requiredInterfaceType: .other)]
    private var pendingPaths = 0
    private var tried = Set<String>()
    private var peers: [Peer] = []
    private var active: Peer?
    private var closed = false
    private let onFrame: (Data) -> Void
    private let onFailure: () -> Void

    init(endpoints: [Endpoint], link: SecureLink, onFrame: @escaping (Data) -> Void, onFailure: @escaping () -> Void) {
        self.onFrame = onFrame
        self.onFailure = onFailure
        pendingPaths = monitors.count
        for monitor in monitors {
            monitor.pathUpdateHandler = { [weak self, weak monitor] path in
                DispatchQueue.main.async {
                    guard let self, let monitor, monitor.pathUpdateHandler != nil, !self.closed else { return }
                    monitor.pathUpdateHandler = nil
                    monitor.cancel()
                    self.pendingPaths -= 1
                    self.open(endpoints, on: path, using: link)
                }
            }
            monitor.start(queue: .main)
        }
    }

    func close() {
        closed = true
        monitors.forEach { $0.cancel() }
        peers.forEach { $0.connection.cancel() }
        peers.removeAll()
        active = nil
    }

    private func open(_ endpoints: [Endpoint], on path: NWPath, using link: SecureLink) {
        guard active == nil else { return }
        for endpoint in endpoints {
            guard LanAudio.isLocalAddress(endpoint.host), let address = IPv4Address(endpoint.host),
                  endpoint.port >= 1024, let port = NWEndpoint.Port(rawValue: endpoint.port) else { continue }
            // A Personal Hotspot host can expose its LAN as a bridge. Bind to the actual
            // on-link interface so a cellular or VPN route to the same private IP cannot win.
            for interface in path.availableInterfaces where interface.type == .wifi || interface.name.hasPrefix("bridge") {
                guard Self.isOnLink(address, interface: interface.name),
                      tried.insert("\(endpoint.host):\(endpoint.port)%\(interface.name)").inserted else { continue }
                let parameters = NWParameters.tcp
                parameters.requiredInterface = interface
                let connection = NWConnection(host: .ipv4(address), port: port, using: parameters)
                let peer = Peer(connection, link: link)
                peers.append(peer)
                connection.stateUpdateHandler = { [weak self, weak peer] state in
                    DispatchQueue.main.async {
                        guard let self, let peer, self.peers.contains(where: { $0 === peer }) else { return }
                        switch state {
                        case .ready: self.authenticate(peer)
                        case .waiting, .failed, .cancelled: self.fail(peer)
                        default: break
                        }
                    }
                }
                connection.start(queue: .main)
            }
        }
        if peers.isEmpty && pendingPaths == 0 { onFailure() }
    }

    private static func isOnLink(_ address: IPv4Address, interface: String) -> Bool {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let list else { return false }
        defer { freeifaddrs(list) }
        let remote = address.rawValue.withUnsafeBytes { $0.loadUnaligned(as: UInt32.self) }
        var entry: UnsafeMutablePointer<ifaddrs>? = list
        while let current = entry {
            let item = current.pointee
            entry = item.ifa_next
            guard String(cString: item.ifa_name) == interface,
                  let local = item.ifa_addr, local.pointee.sa_family == UInt8(AF_INET),
                  let netmask = item.ifa_netmask else { continue }
            let localIP = UnsafeRawPointer(local).load(as: sockaddr_in.self).sin_addr.s_addr
            let mask = UnsafeRawPointer(netmask).load(as: sockaddr_in.self).sin_addr.s_addr
            if mask != 0, localIP != remote, localIP & mask == remote & mask { return true }
        }
        return false
    }

    private func authenticate(_ peer: Peer) {
        // All candidate sockets carry the same sealed empty proof. The sender serves one.
        guard let proof = try? RelayWire.frame(peer.link.seal(Data())) else { return fail(peer) }
        peer.connection.send(content: proof, completion: .contentProcessed { [weak self, weak peer] error in
            DispatchQueue.main.async {
                guard let self, let peer, self.peers.contains(where: { $0 === peer }) else { return }
                if error == nil { self.receiveLength(peer) } else { self.fail(peer) }
            }
        })
    }

    private func receiveLength(_ peer: Peer) {
        receive(4, from: peer) { [weak self, weak peer] data in
            guard let self, let peer else { return }
            let size = data.reduce(0) { ($0 << 8) | Int($1) }
            guard (25...RelayWire.limit).contains(size) else { return self.fail(peer) }
            self.receive(size, from: peer) { [weak self, weak peer] packet in
                guard let self, let peer else { return }
                guard let payload = try? peer.link.open(packet) else { return self.fail(peer) }
                if self.active == nil {
                    self.active = peer
                    for other in self.peers where other !== peer { other.connection.cancel() }
                    self.peers = [peer]
                }
                self.onFrame(payload)
                if !self.closed { self.receiveLength(peer) }
            }
        }
    }

    private func receive(_ size: Int, from peer: Peer, deliver: @escaping @MainActor (Data) -> Void) {
        peer.connection.receive(minimumIncompleteLength: size, maximumLength: size) {
            [weak self, weak peer] data, _, _, error in
            DispatchQueue.main.async {
                guard let self, let peer, self.peers.contains(where: { $0 === peer }) else { return }
                if error == nil, let data, data.count == size { deliver(data) } else { self.fail(peer) }
            }
        }
    }

    private func fail(_ peer: Peer) {
        peers.removeAll { $0 === peer }
        peer.connection.cancel()
        if active === peer || peers.isEmpty && pendingPaths == 0 { onFailure() }
    }
}
