import Foundation

struct LgExternalInput: Sendable, Equatable, Identifiable {
    let id: String
    let label: String
    let appId: String
    let connected: Bool
}

struct LgVolumeState: Sendable, Equatable {
    let volume: Int
    let muted: Bool
}

struct LgResult<T: Sendable>: Sendable {
    let ok: Bool
    let value: T?
    let clientKey: String?
    let error: String?

    init(_ ok: Bool, value: T? = nil, clientKey: String? = nil, error: String? = nil) {
        self.ok = ok
        self.value = value
        self.clientKey = clientKey
        self.error = error
    }
}

/// Pure protocol helpers for LG webOS SSAP (webOS 23–26 TLS :3001 primary + legacy :3000 fallback).
/// Uses an unsigned manifest with only modern permissions to avoid webOS 25/26 blacklisted-cert 403 rejections.
enum LgWebOsProtocol {
    static let defaultWssPort = 3001
    static let defaultWsPort = 3000
    static let promptMessage = "Accept the pairing prompt on your LG TV"

    static let permissions: [String] = [
        "CONTROL_POWER",
        "CONTROL_AUDIO",
        "CONTROL_INPUT_TV",
        "CONTROL_INPUT_MEDIA_PLAYBACK",
        "CONTROL_INPUT_JOYSTICK",
        "READ_INPUT_DEVICE_LIST",
        "READ_RUNNING_APPS",
        "LAUNCH",
        "APP_TO_APP",
    ]

    static func buildWssUrl(ip: String, port: Int = defaultWssPort) -> String {
        "wss://\(ip.trimmingCharacters(in: .whitespacesAndNewlines)):\(port)/"
    }

    static func buildWsUrl(ip: String, port: Int = defaultWsPort) -> String {
        "ws://\(ip.trimmingCharacters(in: .whitespacesAndNewlines)):\(port)/"
    }

    static func buildRegisterPayload(id: String, clientKey: String? = nil) -> [String: Any] {
        var payload: [String: Any] = [
            "forcePairing": false,
            "pairingType": "PROMPT",
            "manifest": [
                "manifestVersion": 1,
                "appVersion": "1.0",
                "permissions": permissions,
            ],
        ]
        if let key = clientKey?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty {
            payload["client-key"] = key
        }
        return ["id": id, "type": "register", "payload": payload]
    }

    static func buildRequestPayload(id: String, uri: String, payload: [String: Any]? = nil) -> [String: Any] {
        var req: [String: Any] = ["id": id, "type": "request", "uri": uri]
        if let payload { req["payload"] = payload }
        return req
    }

    static func buildPointerButtonFrame(_ button: String) -> String {
        "type:button\nname:\(button.trimmingCharacters(in: .whitespacesAndNewlines).uppercased())\n\n"
    }

    static func normalizeInputId(_ source: String) -> String {
        let clean = source.trimmingCharacters(in: .whitespacesAndNewlines).uppercased().replacingOccurrences(of: " ", with: "")
        if clean.hasPrefix("HDMI_") { return clean }
        if clean.hasPrefix("HDMI"), clean.count > 4 {
            return "HDMI_\(clean.dropFirst(4))"
        }
        return clean
    }

    static func mapPointerKey(_ keyCode: String) -> String? {
        switch keyCode.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() {
        case "KEY_UP", "UP": return "UP"
        case "KEY_DOWN", "DOWN": return "DOWN"
        case "KEY_LEFT", "LEFT": return "LEFT"
        case "KEY_RIGHT", "RIGHT": return "RIGHT"
        case "KEY_ENTER", "ENTER", "OK": return "ENTER"
        case "KEY_RETURN", "BACK": return "BACK"
        case "KEY_HOME", "HOME": return "HOME"
        case "KEY_EXIT", "EXIT": return "EXIT"
        case "KEY_MENU", "MENU", "KEY_TOOLS": return "MENU"
        case "KEY_INFO", "INFO": return "INFO"
        case "KEY_MUTE", "MUTE": return "MUTE"
        case "KEY_0", "0": return "0"
        case "KEY_1", "1": return "1"
        case "KEY_2", "2": return "2"
        case "KEY_3", "3": return "3"
        case "KEY_4", "4": return "4"
        case "KEY_5", "5": return "5"
        case "KEY_6", "6": return "6"
        case "KEY_7", "7": return "7"
        case "KEY_8", "8": return "8"
        case "KEY_9", "9": return "9"
        default: return nil
        }
    }

    static func parseExternalInputs(_ payload: [String: Any]?) -> [LgExternalInput] {
        guard let devices = payload?["devices"] as? [[String: Any]] else { return [] }
        return devices.compactMap { dev in
            guard let id = (dev["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !id.isEmpty else {
                return nil
            }
            let rawLabel = (dev["label"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            let label = (rawLabel?.isEmpty == false) ? rawLabel! : id
            let appId = (dev["appId"] as? String) ?? ""
            let connected = (dev["connected"] as? Bool) ?? false
            return LgExternalInput(id: id, label: label, appId: appId, connected: connected)
        }
    }
}

/// Self-contained experimental LG webOS LAN driver for iOS.
/// Prefers TLS wss://<ip>:3001 (required on webOS 23–26) with automatic ws://<ip>:3000 fallback.
actor LgWebOsClient {
    private let delegate = LanTrustDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 35
        cfg.timeoutIntervalForResource = 0
        return URLSession(configuration: cfg, delegate: delegate, delegateQueue: nil)
    }()

    private let wssPort: Int
    private let wsPort: Int
    private let idleTimeout: TimeInterval

    private var ssapTask: URLSessionWebSocketTask?
    private var pointerTask: URLSessionWebSocketTask?
    private var activeIp: String?
    private var activeKey: String?
    private var lastUsed: Date = .distantPast
    private var reqCounter: Int = 1

    init(
        wssPort: Int = LgWebOsProtocol.defaultWssPort,
        wsPort: Int = LgWebOsProtocol.defaultWsPort,
        idleTimeout: TimeInterval = 60
    ) {
        self.wssPort = wssPort
        self.wsPort = wsPort
        self.idleTimeout = idleTimeout
    }

    func close() {
        pointerTask?.cancel(with: .normalClosure, reason: nil)
        ssapTask?.cancel(with: .normalClosure, reason: nil)
        pointerTask = nil
        ssapTask = nil
        activeIp = nil
        activeKey = nil
        lastUsed = .distantPast
    }

    private func nextId(_ prefix: String) -> String {
        let id = "\(prefix)_\(reqCounter)"
        reqCounter += 1
        return id
    }

    private func encodeJson(_ obj: [String: Any]) -> String? {
        guard let data = try? JSONSerialization.data(withJSONObject: obj) else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private func receiveJson(_ ws: URLSessionWebSocketTask, timeoutSec: Double) async throws -> [String: Any]? {
        let msg = try await lgWithTimeout(seconds: timeoutSec) {
            try await ws.receive()
        }
        let text: String
        switch msg {
        case .string(let s): text = s
        case .data(let d): text = String(data: d, encoding: .utf8) ?? ""
        @unknown default: return nil
        }
        return (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any]
    }

    private func attemptRegister(
        urlStr: String,
        clientKey: String?,
        waitSec: Double,
        onPrompt: (@Sendable (String) -> Void)?
    ) async -> (ws: URLSessionWebSocketTask?, clientKey: String?, error: String?, transportFailed: Bool) {
        guard let url = URL(string: urlStr) else {
            return (nil, nil, "Invalid LG TV URL", true)
        }
        let regId = nextId("reg")
        guard let frame = encodeJson(LgWebOsProtocol.buildRegisterPayload(id: regId, clientKey: clientKey)) else {
            return (nil, nil, "Failed to encode register payload", false)
        }
        let ws = session.webSocketTask(with: url)
        ws.resume()
        do {
            try await lgWithTimeout(seconds: min(5.0, waitSec)) {
                try await ws.send(.string(frame))
            }
        } catch {
            ws.cancel(with: .goingAway, reason: nil)
            return (nil, nil, error.localizedDescription, true)
        }

        let deadline = Date().addingTimeInterval(waitSec)
        var gotAnySsapMessage = false
        while Date() < deadline {
            let remaining = max(0.2, deadline.timeIntervalSinceNow)
            do {
                guard let obj = try await receiveJson(ws, timeoutSec: remaining) else { continue }
                gotAnySsapMessage = true
                let id = (obj["id"] as? String) ?? ""
                let type = (obj["type"] as? String) ?? ""
                guard id == regId else { continue }
                if type == "response" {
                    let payload = obj["payload"] as? [String: Any]
                    if ((payload?["pairingType"] as? String) ?? "").uppercased() == "PROMPT" {
                        onPrompt?(LgWebOsProtocol.promptMessage)
                    }
                } else if type == "registered" {
                    let payload = obj["payload"] as? [String: Any]
                    let key = (payload?["client-key"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                    return (ws, (key?.isEmpty == false) ? key : nil, nil, false)
                } else if type == "error" {
                    let msg = (obj["error"] as? String) ?? "LG TV rejected pairing"
                    ws.cancel(with: .normalClosure, reason: nil)
                    return (nil, nil, msg, false)
                }
            } catch {
                ws.cancel(with: .goingAway, reason: nil)
                if error is LgTimeoutError {
                    let msg = (clientKey?.isEmpty ?? true)
                        ? "Timed out — \(LgWebOsProtocol.promptMessage)"
                        : "LG TV connection timeout"
                    return (nil, nil, msg, !gotAnySsapMessage)
                }
                return (nil, nil, error.localizedDescription, !gotAnySsapMessage)
            }
        }
        ws.cancel(with: .goingAway, reason: nil)
        return (nil, nil, "Timed out — \(LgWebOsProtocol.promptMessage)", !gotAnySsapMessage)
    }

    private func ensureConnected(
        ip: String,
        clientKey: String?,
        waitSec: Double,
        onPrompt: (@Sendable (String) -> Void)?
    ) async -> (URLSessionWebSocketTask?, String?, String?) {
        let cleanIp = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        let normKey = clientKey?.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanKey = (normKey?.isEmpty == false) ? normKey : nil

        if let existing = ssapTask,
           activeIp == cleanIp,
           Date().timeIntervalSince(lastUsed) < idleTimeout,
           (cleanKey == nil || activeKey == cleanKey) {
            return (existing, nil, nil)
        }
        close()

        let wss = await attemptRegister(
            urlStr: LgWebOsProtocol.buildWssUrl(ip: cleanIp, port: wssPort),
            clientKey: cleanKey,
            waitSec: waitSec,
            onPrompt: onPrompt
        )
        let chosen: (ws: URLSessionWebSocketTask?, clientKey: String?, error: String?, transportFailed: Bool)
        if wss.ws != nil || !wss.transportFailed {
            chosen = wss
        } else {
            chosen = await attemptRegister(
                urlStr: LgWebOsProtocol.buildWsUrl(ip: cleanIp, port: wsPort),
                clientKey: cleanKey,
                waitSec: waitSec,
                onPrompt: onPrompt
            )
        }

        guard let ws = chosen.ws else {
            return (nil, nil, chosen.error ?? "LG webOS TV unreachable (:3001 / :3000)")
        }
        self.ssapTask = ws
        self.activeIp = cleanIp
        self.activeKey = chosen.clientKey ?? cleanKey
        self.lastUsed = Date()
        return (ws, chosen.clientKey, nil)
    }

    func pair(
        ip: String,
        clientKey: String? = nil,
        timeoutSec: Double = 30,
        onPrompt: (@Sendable (String) -> Void)? = nil
    ) async -> LgResult<Bool> {
        guard LanRules.isPrivateLanIp(ip) else {
            return LgResult(false, error: "Private LAN IP required")
        }
        close()
        let (ws, newKey, err) = await ensureConnected(ip: ip, clientKey: clientKey, waitSec: timeoutSec, onPrompt: onPrompt)
        if ws != nil {
            return LgResult(true, value: true, clientKey: newKey ?? clientKey)
        }
        return LgResult(false, error: err ?? "LG webOS pairing failed")
    }

    private func sendRequestRaw(
        ip: String,
        uri: String,
        payload: [String: Any]? = nil,
        clientKey: String? = nil,
        timeoutSec: Double = 6,
        onPrompt: (@Sendable (String) -> Void)? = nil
    ) async -> (ok: Bool, payload: [String: Any]?, clientKey: String?, error: String?) {
        guard LanRules.isPrivateLanIp(ip) else {
            return (false, nil, nil, "Private LAN IP required")
        }
        let normKey = clientKey?.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanKey = (normKey?.isEmpty == false) ? normKey : nil
        var capturedKey: String? = nil

        for attempt in 1...2 {
            let waitSec: Double = (cleanKey == nil) ? 30 : timeoutSec
            let (ws, newKey, err) = await ensureConnected(ip: ip, clientKey: cleanKey, waitSec: waitSec, onPrompt: onPrompt)
            if let newKey, !newKey.isEmpty { capturedKey = newKey }
            guard let ws else {
                return (false, nil, capturedKey, err ?? "LG webOS TV unreachable")
            }

            let reqId = nextId("req")
            guard let frame = encodeJson(LgWebOsProtocol.buildRequestPayload(id: reqId, uri: uri, payload: payload)) else {
                return (false, nil, capturedKey, "Failed to encode SSAP request")
            }
            do {
                try await ws.send(.string(frame))
                lastUsed = Date()
                let deadline = Date().addingTimeInterval(timeoutSec)
                while Date() < deadline {
                    let rem = max(0.2, deadline.timeIntervalSinceNow)
                    guard let obj = try await receiveJson(ws, timeoutSec: rem) else { continue }
                    guard (obj["id"] as? String) == reqId else { continue }
                    let type = (obj["type"] as? String) ?? ""
                    if type == "error" {
                        return (false, nil, capturedKey, (obj["error"] as? String) ?? "LG TV command error")
                    }
                    let body = (obj["payload"] as? [String: Any]) ?? [:]
                    if (body["returnValue"] as? Bool) == false {
                        return (false, nil, capturedKey, (body["errorText"] as? String) ?? "LG TV rejected \(uri)")
                    }
                    return (true, body, capturedKey, nil)
                }
            } catch {
                close()
                if attempt == 2 {
                    return (false, nil, capturedKey, error is LgTimeoutError ? "LG TV command timeout (\(uri))" : error.localizedDescription)
                }
                continue
            }
            close()
            if attempt == 2 { return (false, nil, capturedKey, "LG TV command timeout (\(uri))") }
        }
        return (false, nil, capturedKey, "LG webOS TV unreachable")
    }

    private func ensurePointer(
        ip: String,
        clientKey: String?,
        onPrompt: (@Sendable (String) -> Void)?
    ) async -> (URLSessionWebSocketTask?, String?, String?) {
        let cleanIp = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        if let pws = pointerTask, activeIp == cleanIp, Date().timeIntervalSince(lastUsed) < idleTimeout {
            return (pws, nil, nil)
        }
        let sockRes = await sendRequestRaw(
            ip: cleanIp,
            uri: "ssap://com.webos.service.networkinput/getPointerInputSocket",
            clientKey: clientKey,
            onPrompt: onPrompt
        )
        guard sockRes.ok else {
            return (nil, sockRes.clientKey, sockRes.error ?? "Failed to open pointer input socket")
        }
        let sockPath = (sockRes.payload?["socketPath"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard let url = URL(string: sockPath),
              let host = url.host,
              LanRules.isPrivateLanIp(host) else {
            return (nil, sockRes.clientKey, "Invalid LG pointer socket path")
        }
        let pws = session.webSocketTask(with: url)
        pws.resume()
        pointerTask = pws
        lastUsed = Date()
        return (pws, sockRes.clientKey, nil)
    }

    func sendPointerButtons(
        ip: String,
        buttons: [String],
        clientKey: String? = nil,
        delayMs: UInt64 = 120,
        onPrompt: (@Sendable (String) -> Void)? = nil
    ) async -> LgResult<Bool> {
        guard LanRules.isPrivateLanIp(ip) else { return LgResult(false, error: "Private LAN IP required") }
        guard !buttons.isEmpty else { return LgResult(false, error: "No buttons to send") }
        var capturedKey: String? = nil
        for attempt in 1...2 {
            let (pws, newKey, err) = await ensurePointer(ip: ip, clientKey: clientKey, onPrompt: onPrompt)
            if let newKey, !newKey.isEmpty { capturedKey = newKey }
            guard let pws else {
                return LgResult(false, clientKey: capturedKey, error: err ?? "Pointer socket unavailable")
            }
            var failed = false
            for (idx, btn) in buttons.enumerated() {
                do {
                    try await pws.send(.string(LgWebOsProtocol.buildPointerButtonFrame(btn)))
                    lastUsed = Date()
                } catch {
                    failed = true
                    break
                }
                if idx < buttons.count - 1 && delayMs > 0 {
                    try? await Task.sleep(nanoseconds: delayMs * 1_000_000)
                }
            }
            if !failed { return LgResult(true, value: true, clientKey: capturedKey) }
            pointerTask?.cancel(with: .normalClosure, reason: nil)
            pointerTask = nil
            if attempt == 2 { return LgResult(false, clientKey: capturedKey, error: "Lost LG pointer socket") }
        }
        return LgResult(false, clientKey: capturedKey, error: "LG pointer socket unreachable")
    }

    func turnOff(ip: String, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<Bool> {
        let r = await sendRequestRaw(ip: ip, uri: "ssap://system/turnOff", clientKey: clientKey, onPrompt: onPrompt)
        return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
    }

    func volumeUp(ip: String, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<Bool> {
        let r = await sendRequestRaw(ip: ip, uri: "ssap://audio/volumeUp", clientKey: clientKey, onPrompt: onPrompt)
        return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
    }

    func volumeDown(ip: String, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<Bool> {
        let r = await sendRequestRaw(ip: ip, uri: "ssap://audio/volumeDown", clientKey: clientKey, onPrompt: onPrompt)
        return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
    }

    func setVolume(ip: String, volume: Int, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<Bool> {
        let r = await sendRequestRaw(ip: ip, uri: "ssap://audio/setVolume", payload: ["volume": max(0, min(100, volume))], clientKey: clientKey, onPrompt: onPrompt)
        return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
    }

    func setMute(ip: String, muted: Bool, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<Bool> {
        let r = await sendRequestRaw(ip: ip, uri: "ssap://audio/setMute", payload: ["mute": muted], clientKey: clientKey, onPrompt: onPrompt)
        return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
    }

    func getVolume(ip: String, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<LgVolumeState> {
        let r = await sendRequestRaw(ip: ip, uri: "ssap://audio/getVolume", clientKey: clientKey, onPrompt: onPrompt)
        guard r.ok else { return LgResult(false, clientKey: r.clientKey, error: r.error) }
        let vs = r.payload?["volumeStatus"] as? [String: Any]
        let vol = (r.payload?["volume"] as? Int) ?? (vs?["volume"] as? Int) ?? 0
        let muted = (r.payload?["muted"] as? Bool) ?? (vs?["muteStatus"] as? Bool) ?? false
        return LgResult(true, value: LgVolumeState(volume: vol, muted: muted), clientKey: r.clientKey)
    }

    func getExternalInputList(ip: String, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<[LgExternalInput]> {
        let r = await sendRequestRaw(ip: ip, uri: "ssap://tv/getExternalInputList", clientKey: clientKey, onPrompt: onPrompt)
        guard r.ok else { return LgResult(false, clientKey: r.clientKey, error: r.error) }
        return LgResult(true, value: LgWebOsProtocol.parseExternalInputs(r.payload), clientKey: r.clientKey)
    }

    func switchInput(ip: String, sourceOrInputId: String, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<Bool> {
        let inputId = LgWebOsProtocol.normalizeInputId(sourceOrInputId)
        let r = await sendRequestRaw(ip: ip, uri: "ssap://tv/switchInput", payload: ["inputId": inputId], clientKey: clientKey, onPrompt: onPrompt)
        return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
    }

    /// Launches LG InStart service menu PIN prompt (0413) — helper for C5/G5 Magic Remotes without number keys.
    func launchInStart(ip: String, clientKey: String? = nil, onPrompt: (@Sendable (String) -> Void)? = nil) async -> LgResult<Bool> {
        let payload: [String: Any] = [
            "id": "com.webos.app.factorywin",
            "params": ["id": "executeFactory", "irKey": "inStart"],
        ]
        let r = await sendRequestRaw(ip: ip, uri: "ssap://system.launcher/launch", payload: payload, clientKey: clientKey, onPrompt: onPrompt)
        return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
    }

    /// Routes PanelPilot's standard KEY_* actions to LG SSAP or the pointer input socket.
    func sendPanelPilotKey(
        ip: String,
        keyCode: String,
        clientKey: String? = nil,
        onPrompt: (@Sendable (String) -> Void)? = nil
    ) async -> LgResult<Bool> {
        switch keyCode.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() {
        case "KEY_POWER": return await turnOff(ip: ip, clientKey: clientKey, onPrompt: onPrompt)
        case "KEY_VOLUP": return await volumeUp(ip: ip, clientKey: clientKey, onPrompt: onPrompt)
        case "KEY_VOLDOWN": return await volumeDown(ip: ip, clientKey: clientKey, onPrompt: onPrompt)
        case "KEY_PLAY":
            let r = await sendRequestRaw(ip: ip, uri: "ssap://media.controls/play", clientKey: clientKey, onPrompt: onPrompt)
            return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
        case "KEY_PAUSE":
            let r = await sendRequestRaw(ip: ip, uri: "ssap://media.controls/pause", clientKey: clientKey, onPrompt: onPrompt)
            return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
        case "KEY_STOP":
            let r = await sendRequestRaw(ip: ip, uri: "ssap://media.controls/stop", clientKey: clientKey, onPrompt: onPrompt)
            return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
        case "KEY_REWIND":
            let r = await sendRequestRaw(ip: ip, uri: "ssap://media.controls/rewind", clientKey: clientKey, onPrompt: onPrompt)
            return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
        case "KEY_FF":
            let r = await sendRequestRaw(ip: ip, uri: "ssap://media.controls/fastForward", clientKey: clientKey, onPrompt: onPrompt)
            return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
        case "KEY_HDMI1", "KEY_HDMI2", "KEY_HDMI3", "KEY_HDMI4":
            return await switchInput(ip: ip, sourceOrInputId: String(keyCode.dropFirst(4)), clientKey: clientKey, onPrompt: onPrompt)
        case "KEY_SOURCE", "KEY_CONTENTS":
            let r = await sendRequestRaw(ip: ip, uri: "ssap://system.launcher/launch", payload: ["id": "com.webos.app.homeconnect"], clientKey: clientKey, onPrompt: onPrompt)
            return LgResult(r.ok, value: r.ok ? true : nil, clientKey: r.clientKey, error: r.error)
        default:
            if let btn = LgWebOsProtocol.mapPointerKey(keyCode) {
                return await sendPointerButtons(ip: ip, buttons: [btn], clientKey: clientKey, delayMs: 0, onPrompt: onPrompt)
            }
            return LgResult(false, error: "Unsupported LG webOS key: \(keyCode)")
        }
    }
}

private struct LgTimeoutError: Error {}

private func lgWithTimeout<T: Sendable>(seconds: Double, operation: @escaping @Sendable () async throws -> T) async throws -> T {
    try await withThrowingTaskGroup(of: T.self) { group in
        group.addTask { try await operation() }
        group.addTask {
            try await Task.sleep(nanoseconds: UInt64(max(0.05, seconds) * 1_000_000_000))
            throw LgTimeoutError()
        }
        guard let first = try await group.next() else { throw LgTimeoutError() }
        group.cancelAll()
        return first
    }
}
