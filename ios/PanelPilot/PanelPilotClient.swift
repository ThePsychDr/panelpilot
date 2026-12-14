import Foundation
import Darwin

struct ApiReply: Sendable {
    let code: Int
    let data: Data
    let rawText: String
    let error: String?

    var ok: Bool { (200...299).contains(code) && error == nil }
}

final class LanTrustDelegate: NSObject, URLSessionDelegate, Sendable {
    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge
    ) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
           let trust = challenge.protectionSpace.serverTrust,
           LanRules.isPrivateLanIp(challenge.protectionSpace.host) {
            return (.useCredential, URLCredential(trust: trust))
        }
        return (.performDefaultHandling, nil)
    }
}

actor SamsungWsManager {
    private let delegate = LanTrustDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 35
        cfg.timeoutIntervalForResource = 0
        return URLSession(configuration: cfg, delegate: delegate, delegateQueue: nil)
    }()

    private var task: URLSessionWebSocketTask?
    private var activeIp: String?
    private var activeToken: String?
    private var lastUsed: Date = .distantPast
    private let idleTimeout: TimeInterval = 60

    func close() {
        task?.cancel(with: .normalClosure, reason: nil)
        task = nil
        activeIp = nil
        activeToken = nil
        lastUsed = .distantPast
    }

    private func connect(ip: String, wsToken: String?, waitSec: Double) async -> (URLSessionWebSocketTask?, String?, String?) {
        close()
        let cleanIp = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: LanRules.buildSamsungWsUrl(ip: cleanIp, wsToken: wsToken)) else {
            return (nil, nil, "Invalid TV IP")
        }
        let ws = session.webSocketTask(with: url)
        ws.resume()

        let deadline = Date().addingTimeInterval(waitSec)
        while Date() < deadline {
            let remaining = max(0.2, deadline.timeIntervalSinceNow)
            do {
                let msg = try await withTimeout(seconds: remaining) {
                    try await ws.receive()
                }
                let text: String
                switch msg {
                case .string(let s): text = s
                case .data(let d): text = String(data: d, encoding: .utf8) ?? ""
                @unknown default: continue
                }
                guard let obj = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any],
                      let ev = obj["event"] as? String else { continue }
                if ev == "ms.channel.connect" {
                    let dataObj = obj["data"] as? [String: Any]
                    let newTok = LanRules.extractSamsungWsToken(from: dataObj)
                    self.task = ws
                    self.activeIp = cleanIp
                    self.activeToken = newTok ?? wsToken
                    self.lastUsed = Date()
                    return (ws, newTok, nil)
                } else if ev == "ms.channel.unauthorized" {
                    ws.cancel(with: .normalClosure, reason: nil)
                    return (nil, nil, "TV refused remote — tap Pair :8002 & press Allow")
                } else if ev == "ms.channel.timeOut" {
                    ws.cancel(with: .normalClosure, reason: nil)
                    return (nil, nil, "Timed out waiting for Allow on TV")
                }
            } catch {
                ws.cancel(with: .goingAway, reason: nil)
                if (error as? TimeoutError) != nil {
                    return (nil, nil, wsToken == nil ? "Timed out waiting for Allow on TV" : "TV remote (:8002) timeout")
                }
                return (nil, nil, error.localizedDescription)
            }
        }
        ws.cancel(with: .goingAway, reason: nil)
        return (nil, nil, wsToken == nil ? "Timed out waiting for Allow on TV" : "TV remote (:8002) timeout")
    }

    func pair(ip: String, timeoutSec: Double = 30) async -> (Bool, String?, String?) {
        guard LanRules.isPrivateTvLanIp(ip) else {
            return (false, nil, "Enter your TV's private LAN IP")
        }
        let (ws, tok, err) = await connect(ip: ip, wsToken: nil, waitSec: timeoutSec)
        if ws == nil { return (false, nil, err ?? "TV remote pairing failed") }
        return (true, tok, nil)
    }

    func sendKeys(ip: String, keys: [String], wsToken: String?, delayMs: UInt64 = 120) async -> (Bool, String?, String?) {
        guard LanRules.isPrivateTvLanIp(ip) else { return (false, nil, "Enter your TV's private LAN IP") }
        guard !keys.isEmpty else { return (false, nil, "No keys to send") }
        let cleanIp = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanTok = wsToken?.trimmingCharacters(in: .whitespacesAndNewlines)
        let normTok = (cleanTok?.isEmpty == false) ? cleanTok : nil
        var capturedTok: String? = nil

        for attempt in 1...2 {
            let warm = task != nil &&
                activeIp == cleanIp &&
                Date().timeIntervalSince(lastUsed) < idleTimeout &&
                (normTok == nil || activeToken == normTok)

            let ws: URLSessionWebSocketTask
            if warm, let existing = task {
                ws = existing
            } else {
                let waitSec: Double = (normTok == nil) ? 30 : 6
                let (opened, newTok, err) = await connect(ip: cleanIp, wsToken: normTok, waitSec: waitSec)
                if let newTok, !newTok.isEmpty { capturedTok = newTok }
                guard let opened else {
                    return (false, capturedTok, err ?? "TV remote (:8002) unreachable")
                }
                ws = opened
            }

            var failed = false
            for (idx, key) in keys.enumerated() {
                let cmdObj: [String: Any] = [
                    "method": "ms.remote.control",
                    "params": [
                        "Cmd": "Click",
                        "DataOfCmd": key,
                        "Option": "false",
                        "TypeOfRemote": "SendRemoteKey",
                    ],
                ]
                guard let jsonData = try? JSONSerialization.data(withJSONObject: cmdObj),
                      let payload = String(data: jsonData, encoding: .utf8) else {
                    failed = true
                    break
                }
                do {
                    try await ws.send(.string(payload))
                    lastUsed = Date()
                } catch {
                    failed = true
                    break
                }
                if idx < keys.count - 1 && delayMs > 0 {
                    try? await Task.sleep(nanoseconds: delayMs * 1_000_000)
                }
            }
            if !failed { return (true, capturedTok, nil) }
            close()
            if attempt == 2 { return (false, capturedTok, "Lost TV remote channel (:8002)") }
        }
        return (false, capturedTok, "TV remote (:8002) unreachable")
    }
}

private struct TimeoutError: Error {}

private func withTimeout<T: Sendable>(seconds: Double, operation: @escaping @Sendable () async throws -> T) async throws -> T {
    try await withThrowingTaskGroup(of: T.self) { group in
        group.addTask { try await operation() }
        group.addTask {
            try await Task.sleep(nanoseconds: UInt64(max(0.05, seconds) * 1_000_000_000))
            throw TimeoutError()
        }
        guard let first = try await group.next() else { throw TimeoutError() }
        group.cancelAll()
        return first
    }
}

final class PanelPilotClient: Sendable {
    private let http: URLSession
    private let longHttp: URLSession
    let ws = SamsungWsManager()
    let lg = LgWebOsClient()

    init() {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 4
        cfg.timeoutIntervalForResource = 6
        self.http = URLSession(configuration: cfg)

        let longCfg = URLSessionConfiguration.ephemeral
        longCfg.timeoutIntervalForRequest = 100
        longCfg.timeoutIntervalForResource = 120
        self.longHttp = URLSession(configuration: longCfg)
    }

    func get(ip: String, path: String, token: String? = nil) async -> ApiReply {
        guard let url = URL(string: "\(LanRules.baseUrl(ip))\(path)") else {
            return ApiReply(code: 0, data: Data(), rawText: "", error: "Invalid URL")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        if let token, !token.isEmpty { req.setValue(token, forHTTPHeaderField: "X-Bridge-Token") }
        return await exec(req)
    }

    func post(ip: String, path: String, body: [String: Any], token: String? = nil) async -> ApiReply {
        let origin = LanRules.baseUrl(ip)
        guard let url = URL(string: "\(origin)\(path)") else {
            return ApiReply(code: 0, data: Data(), rawText: "", error: "Invalid URL")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.setValue(origin, forHTTPHeaderField: "Origin")
        if let token, !token.isEmpty { req.setValue(token, forHTTPHeaderField: "X-Bridge-Token") }
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        return await exec(req)
    }

    func setAvoc(ip: String, token: String, method: String, args: [Int]) async -> ApiReply {
        await post(ip: ip, path: "/avoc/set", body: ["method": method, "args": args], token: token)
    }

    func setScreensaver(ip: String, token: String, mode: String, minutes: Int? = nil) async -> ApiReply {
        var body: [String: Any] = ["mode": mode]
        if let minutes { body["minutes"] = minutes }
        return await post(ip: ip, path: "/system/screensaver", body: body, token: token)
    }

    func setDevIp(ip: String, token: String, devIp: String) async -> ApiReply {
        await post(ip: ip, path: "/system/devip", body: ["ip": devIp], token: token)
    }

    func setSmartHub(ip: String, token: String, homeRec: String?, launcherList: String?) async -> ApiReply {
        var body: [String: Any] = [:]
        if let homeRec { body["homeRecommendation"] = homeRec }
        if let launcherList { body["launcherList"] = launcherList }
        return await post(ip: ip, path: "/system/smarthub", body: body, token: token)
    }

    func hubGet(baseUrl: String, token: String, path: String, timeoutSec: TimeInterval? = nil) async -> ApiReply {
        let clean = baseUrl.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let p = path.hasPrefix("/") ? path : "/\(path)"
        guard LanRules.isPrivateHubUrl(clean), let url = URL(string: "\(clean)\(p)") else {
            return ApiReply(code: 0, data: Data(), rawText: "", error: "Private LAN/Tailscale hub URL required")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        if let timeoutSec { req.timeoutInterval = timeoutSec }
        if !token.isEmpty { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        return await exec(req, useLongSession: timeoutSec != nil)
    }

    func hubGetState(baseUrl: String, token: String) async -> ApiReply {
        await hubGet(baseUrl: baseUrl, token: token, path: "/state")
    }

    func hubAct(baseUrl: String, token: String, device: String, action: String, value: Any? = nil, timeoutSec: TimeInterval? = nil) async -> ApiReply {
        let clean = baseUrl.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard LanRules.isPrivateHubUrl(clean), let url = URL(string: "\(clean)/act") else {
            return ApiReply(code: 0, data: Data(), rawText: "", error: "Private LAN/Tailscale hub URL required")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        if let timeoutSec { req.timeoutInterval = timeoutSec }
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        if !token.isEmpty { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        var body: [String: Any] = ["device": device, "action": action]
        if let value { body["value"] = value } else { body["value"] = NSNull() }
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        return await exec(req, useLongSession: timeoutSec != nil)
    }

    func getSamsungDeviceInfo(ip: String) async -> TvDeviceInfo? {
        guard LanRules.isPrivateTvLanIp(ip),
              let url = URL(string: "http://\(ip.trimmingCharacters(in: .whitespacesAndNewlines)):8001/api/v2/") else {
            return nil
        }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        let r = await exec(req)
        guard r.ok,
              let obj = (try? JSONSerialization.jsonObject(with: r.data)) as? [String: Any],
              let dev = obj["device"] as? [String: Any] else { return nil }
        let mac = (dev["wifiMac"] as? String).flatMap { $0.contains(":") ? $0 : nil }
        return TvDeviceInfo(
            model: dev["modelName"] as? String,
            name: dev["name"] as? String,
            powerState: dev["PowerState"] as? String,
            mac: mac,
            os: dev["OS"] as? String
        )
    }

    func sendWakeOnLan(mac: String, tvIp: String?) -> Bool {
        guard let payload = LanRules.buildWolPacket(mac: mac) else { return false }
        let sock = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard sock >= 0 else { return false }
        defer { Darwin.close(sock) }
        var yes: Int32 = 1
        setsockopt(sock, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))

        var hosts = ["255.255.255.255"]
        if let tvIp {
            let trimmed = tvIp.trimmingCharacters(in: .whitespacesAndNewlines)
            if LanRules.isPrivateTvLanIp(trimmed) {
                let parts = trimmed.split(separator: ".")
                if parts.count == 4 {
                    hosts.append("\(parts[0]).\(parts[1]).\(parts[2]).255")
                }
                hosts.append(trimmed)
            }
        }
        var sentAny = false
        payload.withUnsafeBytes { rawBuf in
            guard let ptr = rawBuf.baseAddress else { return }
            for host in Set(hosts) {
                for port: UInt16 in [9, 7] {
                    var addr = sockaddr_in()
                    addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
                    addr.sin_family = sa_family_t(AF_INET)
                    addr.sin_port = port.bigEndian
                    if inet_pton(AF_INET, host, &addr.sin_addr) == 1 {
                        let rc = withUnsafePointer(to: &addr) {
                            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                                Darwin.sendto(sock, ptr, payload.count, 0, sa, socklen_t(MemoryLayout<sockaddr_in>.size))
                            }
                        }
                        if rc == payload.count { sentAny = true }
                    }
                }
            }
        }
        return sentAny
    }

    private func exec(_ req: URLRequest, useLongSession: Bool = false) async -> ApiReply {
        do {
            let sessionToUse = useLongSession ? longHttp : http
            let (data, resp) = try await sessionToUse.data(for: req)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            let text = String(data: data, encoding: .utf8) ?? ""
            var err: String? = nil
            if !(200...299).contains(code) {
                if let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
                   let msg = obj["error"] as? String {
                    err = msg
                } else {
                    err = "HTTP \(code)"
                }
            }
            return ApiReply(code: code, data: data, rawText: text, error: err)
        } catch {
            return ApiReply(code: 0, data: Data(), rawText: "", error: error.localizedDescription)
        }
    }
}
