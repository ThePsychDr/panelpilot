import Foundation

enum ConnMode: String, Sendable {
    case demo, live, standby
}

enum PanelLayout: String, CaseIterable, Identifiable, Sendable {
    case avIphone = "av_iphone"
    case avOg = "av_og"
    case ppOg = "pp_og"
    case ppIphone = "pp_iphone"
    case ppWeb = "pp_web"
    case oneUi = "one_ui"
    case mono = "mono"
    case midnight = "midnight"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .avIphone: return "1 · AV Remote iPhone"
        case .avOg: return "2 · AV Remote OG"
        case .ppOg: return "3 · PanelPilot OG"
        case .ppIphone: return "4 · PanelPilot iPhone"
        case .ppWeb: return "5 · Samsung Web Deck"
        case .oneUi: return "6 · Samsung One UI"
        case .mono: return "7 · Graphite Mono"
        case .midnight: return "8 · Midnight Silver"
        }
    }

    var shortLabel: String {
        switch self {
        case .avIphone: return "AV iOS"
        case .avOg: return "AV OG"
        case .ppOg: return "PP OG"
        case .ppIphone: return "PP iOS"
        case .ppWeb: return "Web"
        case .oneUi: return "One UI"
        case .mono: return "Mono"
        case .midnight: return "Midnight"
        }
    }

    var subtitle: String {
        switch self {
        case .avIphone: return "Exact AV Remote iOS palette: Liquid Glass, sky blue TV, lavender Bar, amber Box"
        case .avOg: return "Clean dark graphite PWA: crisp #38BDF8 blue & structured 14pt cards"
        case .ppOg: return "Machined OLED hardware deck: true black, monospace & subtle instrument amber"
        case .ppIphone: return "Apple dark-mode titanium: #0A84FF iOS blue, hero hours & round D-Pad"
        case .ppWeb: return "Classic <12 KB TV web deck: ice cyan & big hero Panel Hours HUD"
        case .oneUi: return "Galaxy-native 24pt squircle cards, Samsung cobalt & airy touch keys"
        case .mono: return "Pure monochrome OLED: silver-white highlights, zero color noise + thumb bar"
        case .midnight: return "Dark-room zero-glare: dim tungsten silver & warm sand + thumb bar"
        }
    }

    var next: PanelLayout {
        let all = Self.allCases
        let idx = all.firstIndex(of: self) ?? 0
        return all[(idx + 1) % all.count]
    }

    var prev: PanelLayout {
        let all = Self.allCases
        let idx = all.firstIndex(of: self) ?? 0
        return all[(idx - 1 + all.count) % all.count]
    }

    static func fromKey(_ raw: String?) -> PanelLayout {
        guard let k = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() else { return .avIphone }
        switch k {
        case "av_iphone", "glass": return .avIphone
        case "av_og": return .avOg
        case "pp_og", "deck": return .ppOg
        case "pp_iphone": return .ppIphone
        case "pp_web": return .ppWeb
        case "one_ui": return .oneUi
        case "mono", "studio": return .mono
        case "midnight", "cinema": return .midnight
        default: return .avIphone
        }
    }
}

struct PaletteOverrides: Equatable, Sendable {
    var tvHex: String = ""
    var barHex: String = ""
    var boxHex: String = ""
    var goldHex: String = ""
    var surfaceAlpha: Double = 0.0 // 0 = use layout default

    var hasOverrides: Bool {
        !tvHex.isEmpty || !barHex.isEmpty || !boxHex.isEmpty || !goldHex.isEmpty || surfaceAlpha > 0
    }
}

struct ColorPalettePreset: Identifiable, Sendable {
    let id: String
    let name: String
    let tvHex: String
    let barHex: String
    let boxHex: String
    let goldHex: String
    let surfaceAlpha: Double

    static let all: [ColorPalettePreset] = [
        ColorPalettePreset(id: "av_ios", name: "AV Remote", tvHex: "#5C9EFF", barHex: "#B37AFF", boxHex: "#FF9E1A", goldHex: "#FFD14D", surfaceAlpha: 0.06),
        ColorPalettePreset(id: "apple_dark", name: "Apple Dark", tvHex: "#0A84FF", barHex: "#BF5AF2", boxHex: "#FF9F0A", goldHex: "#FFD60A", surfaceAlpha: 0.08),
        ColorPalettePreset(id: "ice_oled", name: "Ice OLED", tvHex: "#38BDF8", barHex: "#818CF8", boxHex: "#34D399", goldHex: "#FBBF24", surfaceAlpha: 0.06),
        ColorPalettePreset(id: "mono", name: "Mono Silver", tvHex: "#F2F2F7", barHex: "#C7C7CC", boxHex: "#AEAEB2", goldHex: "#E5E5EA", surfaceAlpha: 0.07),
        ColorPalettePreset(id: "tungsten", name: "Dark Room", tvHex: "#93B4D8", barHex: "#A495C7", boxHex: "#C8A46B", goldHex: "#D1B57A", surfaceAlpha: 0.045),
        ColorPalettePreset(id: "emerald", name: "Mint Pro", tvHex: "#34D399", barHex: "#60A5FA", boxHex: "#F59E0B", goldHex: "#FDE047", surfaceAlpha: 0.06),
    ]
}

enum IslandMetric: String, CaseIterable, Identifiable, Sendable {
    case hdrMode = "hdr_mode"
    case socTemp = "soc_temp"
    case panelHours = "panel_hours"
    case peakBright = "peak_bright"
    case barVol = "bar_vol"
    case pixelRefresh = "pixel_refresh"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .hdrMode: return "HDR · Mode"
        case .socTemp: return "SoC Temp"
        case .panelHours: return "Panel Hours"
        case .peakBright: return "Peak · B/C"
        case .barVol: return "Bar Vol"
        case .pixelRefresh: return "Pixel Refresh"
        }
    }
}

struct HealthState: Codable, Sendable {
    var ok: Bool = false
    var paired: Bool = false
    var pairingOpen: Bool = false
    var writesAllowed: Bool? = nil
    var tokenRequired: Bool? = nil
    var app: String? = nil
    var version: String? = nil

    init(
        ok: Bool = false,
        paired: Bool = false,
        pairingOpen: Bool = false,
        writesAllowed: Bool? = nil,
        tokenRequired: Bool? = nil,
        app: String? = nil,
        version: String? = nil
    ) {
        self.ok = ok
        self.paired = paired
        self.pairingOpen = pairingOpen
        self.writesAllowed = writesAllowed
        self.tokenRequired = tokenRequired
        self.app = app
        self.version = version
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ok = (try? c.decode(Bool.self, forKey: .ok)) ?? false
        paired = (try? c.decode(Bool.self, forKey: .paired)) ?? false
        pairingOpen = (try? c.decode(Bool.self, forKey: .pairingOpen)) ?? false
        writesAllowed = try? c.decode(Bool.self, forKey: .writesAllowed)
        tokenRequired = try? c.decode(Bool.self, forKey: .tokenRequired)
        app = try? c.decode(String.self, forKey: .app)
        version = try? c.decode(String.self, forKey: .version)
    }
}

struct TelemetryState: Codable, Sendable {
    var ok: Bool = false
    var panelHours: Double? = nil
    var longCompHoursSince: Double? = nil
    var shortCompMinSince: Int? = nil
    var longComps: Int? = nil
    var shortComps: Int? = nil
    var shortCompPass: Bool? = nil
    var longCompPass: Bool? = nil
    var pmicErrors: Int? = nil
    var micomErrors: Int? = nil
    var screensaverCount: Int? = nil
    var socTempC: Double? = nil
    var cpuPct: Double? = nil
    var ramUsedMiB: Int? = nil
    var ramTotalMiB: Int? = nil
    var screensaverMode: String? = nil
    var screensaverWorkRemainingSec: Int? = nil
    var devIp: String? = nil

    static let demo = TelemetryState(
        ok: true,
        panelHours: 4218.0,
        longCompHoursSince: 14.0,
        shortCompMinSince: 95,
        longComps: 2,
        shortComps: 612,
        shortCompPass: true,
        longCompPass: true,
        pmicErrors: 0,
        micomErrors: 0,
        screensaverCount: 184,
        socTempC: 58.0,
        cpuPct: 24.0,
        ramUsedMiB: 1120,
        ramTotalMiB: 1782,
        screensaverMode: "default",
        screensaverWorkRemainingSec: 0,
        devIp: "127.0.0.1"
    )
}

struct AvocStatus: Codable, Sendable {
    var ok: Bool = false
    var source: String? = nil
    var pictureModeName: String? = nil
    var hdmiDeviceType: Int? = nil
    var hdmiDeviceTypeName: String? = nil
    var pcMode: Int? = nil
    var uhdColorMode: Int? = nil
    var gameMode: Int? = nil
    var realGameMode: Int? = nil
    var lowInputLag: Int? = nil
    var hdrStatus: Int? = nil
    var hdrType: Int? = nil
    var hdr10PlusMode: Int? = nil
    var hdr10PlusGaming: Int? = nil
    var hgigMode: Int? = nil
    var hdmiBlackLevel: Int? = nil
    var peakBrightness: Int? = nil
    var pictureMode: Int? = nil
    var brightness: Int? = nil
    var contrast: Int? = nil
    var gamma: Int? = nil
    var sharpness: Int? = nil
    var colorSpace: Int? = nil
    var colorTone: Int? = nil
    var dynamicContrast: Int? = nil
    var dynamicBlackEq: Int? = nil
    var autoMotionPlus: Int? = nil
    var smcOnOff: Int? = nil
    var filmmakerAuto: Int? = nil

    var hdrLabel: String {
        if hdrStatus == 0 && (hdrType == nil || hdrType == 0) { return "SDR" }
        switch hdrType {
        case 0: return "SDR"
        case 1, 2: return "HDR10 PQ"
        case 3: return "HDR10+"
        case 5: return "HLG"
        default: return hdrStatus == 1 ? "HDR" : "SDR"
        }
    }

    var isHdrActive: Bool { hdrLabel != "SDR" }

    var colorSpaceLabel: String {
        switch colorSpace {
        case 0: return "Auto"
        case 1: return "Native"
        case 4: return "Custom"
        case 5: return "Normal"
        case nil: return "--"
        default: return "\(colorSpace!)"
        }
    }

    var colorToneLabel: String {
        switch colorTone {
        case 0: return "Cool 2"
        case 1: return "Cool"
        case 2: return "Std"
        case 3: return "Warm 1"
        case 4: return "Warm 2"
        case nil: return "--"
        default: return "\(colorTone!)"
        }
    }

    var shortModeLabel: String {
        let base: String
        if let name = pictureModeName, !name.isEmpty {
            base = name
        } else {
            switch pictureMode {
            case 65547: base = "GAME"
            case 65538: base = "MOVIE"
            case 65537: base = "STD"
            case 65542: base = "NAT"
            case 655360: base = "FMM"
            case 655361: base = "FMM HDR"
            default: base = "--"
            }
        }
        return base
            .replacingOccurrences(of: "_", with: " ")
            .replacingOccurrences(of: "FILM MAKER", with: "FMM")
            .replacingOccurrences(of: "FREESYNC PREMIUM PRO", with: "FREESYNC")
    }

    static let demo = AvocStatus(
        ok: true,
        source: "hdmi4",
        pictureModeName: "GAME_PC_HDR",
        hdmiDeviceType: 17,
        hdmiDeviceTypeName: "pc",
        pcMode: 1,
        uhdColorMode: 1,
        gameMode: 1,
        realGameMode: 1,
        lowInputLag: 1,
        hdrStatus: 1,
        hdrType: 1,
        hdr10PlusGaming: 1,
        hgigMode: 1,
        hdmiBlackLevel: 0,
        peakBrightness: 2,
        pictureMode: 65547,
        brightness: 50,
        contrast: 50,
        gamma: 0,
        sharpness: 0,
        colorSpace: 0,
        colorTone: 4,
        dynamicContrast: 0,
        dynamicBlackEq: 0,
        autoMotionPlus: 0,
        smcOnOff: 0,
        filmmakerAuto: 0
    )
}

struct TvDeviceInfo: Sendable {
    var model: String?
    var name: String?
    var powerState: String?
    var mac: String?
    var os: String?
}

struct SmartHubState: Codable, Sendable {
    var ok: Bool = false
    var homeRecommendation: String? = nil
    var launcherList: String? = nil
}

struct PruneResult: Sendable {
    let json: String
    let before: Int
    let after: Int
    let removed: Int
}

enum QuickSetupPreset: String, CaseIterable, Identifiable, Sendable {
    case tvOnly = "tv_only"
    case tvSoundbar = "tv_soundbar"
    case fullRoom = "full_room"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .tvOnly: return "TV Only"
        case .tvSoundbar: return "TV + Bar"
        case .fullRoom: return "Full Room"
        }
    }
}

struct SoundbarState: Sendable {
    var ok: Bool = false
    var name: String = "Soundbar"
    var on: Bool = false
    var volume: Int = 20
    var maxVolume: Int = 50
    var muted: Bool = false
    var input: String = "tv"
    var soundField: String = "auto"
    var inputs: [String] = ["tv", "hdmi1", "hdmi2", "bt"]

    var inputLabel: String {
        switch input.lowercased() {
        case "tv", "earc", "extinput:tv": return "eARC"
        case "hdmi1", "extinput:hdmi?port=1": return "HDMI 1"
        case "hdmi2", "extinput:hdmi?port=2": return "HDMI 2"
        case "hdmi3", "extinput:hdmi?port=3": return "HDMI 3"
        case "bt", "bluetooth", "extinput:btAudio": return "BT"
        default: return input.uppercased()
        }
    }

    static let demo = SoundbarState(
        ok: true,
        name: "Soundbar",
        on: true,
        volume: 24,
        maxVolume: 50,
        muted: false,
        input: "tv",
        soundField: "auto",
        inputs: ["tv", "hdmi1", "hdmi2", "bt"]
    )
}

struct StreamBoxState: Sendable {
    var ok: Bool = false
    var name: String = "Streaming Box"
    var awake: Bool = false
    var topApp: String = ""
    var mediaState: String = ""
    var mediaTitle: String = ""
    var hdrMode: String = ""
    var boostMode: String = "off"
    var pcmfxInstalled: Bool = false
    var pcmfxEnabled: Bool = false

    static let demo = StreamBoxState(
        ok: true,
        name: "Streaming Box",
        awake: true,
        topApp: "Plex",
        mediaState: "Playing",
        mediaTitle: "Cinema Stream",
        hdrMode: "HDR10",
        boostMode: "off",
        pcmfxInstalled: true,
        pcmfxEnabled: false
    )
}

struct RoomHeatState: Sendable {
    var ok: Bool = false
    var mode: String = "off"       // "on" | "off"
    var level: String = "cozy"     // "cozy" | "freezing"
    var summary: String = "Off"

    var isOn: Bool { mode.lowercased() == "on" }

    static let demo = RoomHeatState(
        ok: true,
        mode: "off",
        level: "cozy",
        summary: "Standby · Ready"
    )
}

enum LanRules {
    static let samsungWsClientName = "PanelPilot"
    static let devModeKeys = ["KEY_1", "KEY_2", "KEY_3", "KEY_4", "KEY_5"]

    static func isPrivateLanIp(_ ip: String) -> Bool {
        let trimmed = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        let parts = trimmed.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return false }
        let nums = parts.compactMap { Int($0) }
        guard nums.count == 4, nums.allSatisfy({ (0...255).contains($0) }) else { return false }
        if nums[0] == 10 { return true }
        if nums[0] == 192 && nums[1] == 168 { return true }
        if nums[0] == 172 && (16...31).contains(nums[1]) { return true }
        if trimmed == "127.0.0.1" { return true }
        return false
    }

    static func isPrivateTvLanIp(_ ip: String) -> Bool {
        let trimmed = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed != "127.0.0.1" && isPrivateLanIp(trimmed)
    }

    static func isPrivateHubUrl(_ raw: String) -> Bool {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed),
              let scheme = url.scheme?.lowercased(), (scheme == "http" || scheme == "https"),
              let host = url.host?.lowercased(), !host.isEmpty else { return false }
        if host.hasSuffix(".ts.net") || host.hasSuffix(".local") { return true }
        if isPrivateTvLanIp(host) { return true }
        let parts = host.split(separator: ".").compactMap { Int($0) }
        return parts.count == 4 && parts[0] == 100 && (64...127).contains(parts[1])
    }

    static func parseHubState(_ data: Data) -> (SoundbarState?, StreamBoxState?, RoomHeatState?) {
        guard let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            return (nil, nil, nil)
        }
        var parsedBar: SoundbarState? = nil
        if let b = root["bar"] as? [String: Any] {
            let power = (b["power"] as? String)?.lowercased() ?? ""
            let opts = (b["options"] as? [String: Any])?["inputs"] as? [String] ?? ["tv", "hdmi1", "hdmi2", "bt"]
            parsedBar = SoundbarState(
                ok: (b["ok"] as? Bool) ?? false,
                name: (b["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? (b["name"] as! String) : "Soundbar",
                on: power == "active" || power == "on",
                volume: (b["volume"] as? Int) ?? 0,
                maxVolume: (b["maxVolume"] as? Int) ?? 50,
                muted: (b["mute"] as? Bool) ?? false,
                input: (b["input"] as? String) ?? "tv",
                soundField: (b["soundField"] as? String) ?? "auto",
                inputs: opts.isEmpty ? ["tv", "hdmi1", "hdmi2", "bt"] : opts
            )
        }
        var parsedBox: StreamBoxState? = nil
        if let c = root["cube"] as? [String: Any] {
            let media = c["media"] as? [String: Any]
            let top = c["top"] as? [String: Any]
            let hdmi = c["hdmi"] as? [String: Any]
            let pcm = c["pcmfx"] as? [String: Any]
            let boost = c["boost"] as? [String: Any]
            let boostRunning = (boost?["running"] as? Bool) ?? false
            let boostRaw = ((boost?["mode"] as? String) ?? "off").lowercased()
            parsedBox = StreamBoxState(
                ok: (c["ok"] as? Bool) ?? false,
                name: (c["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? (c["name"] as! String) : "Streaming Box",
                awake: (c["awake"] as? Bool) ?? false,
                topApp: (media?["label"] as? String) ?? (top?["label"] as? String) ?? "",
                mediaState: (media?["state"] as? String) ?? "",
                mediaTitle: (media?["title"] as? String) ?? "",
                hdrMode: (hdmi?["hdr"] as? String) ?? "",
                boostMode: boostRunning ? boostRaw : "off",
                pcmfxInstalled: (pcm?["installed"] as? Bool) ?? false,
                pcmfxEnabled: (pcm?["enabled"] as? Bool) ?? false
            )
        }
        var parsedHeat: RoomHeatState? = nil
        if let h = root["heat"] as? [String: Any] {
            let mode = ((h["mode"] as? String) ?? "off").lowercased()
            let level = ((h["level"] as? String) ?? "cozy").lowercased()
            let warming = (h["warming"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            parsedHeat = RoomHeatState(
                ok: (h["ok"] as? Bool) ?? (h["running"] as? Bool) ?? false,
                mode: mode,
                level: level,
                summary: warming.isEmpty ? (mode == "on" ? "Heating (\(level))" : "Off") : warming
            )
        }
        return (parsedBar, parsedBox, parsedHeat)
    }

    static func baseUrl(_ ip: String, port: Int = 47812) -> String {
        "http://\(ip.trimmingCharacters(in: .whitespacesAndNewlines)):\(port)"
    }

    static func buildSamsungWsUrl(ip: String, wsToken: String? = nil, clientName: String = samsungWsClientName) -> String {
        let nameB64 = Data(clientName.utf8).base64EncodedString()
        let tok = wsToken?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let tokPart = tok.isEmpty ? "" : "&token=\(tok)"
        return "wss://\(ip.trimmingCharacters(in: .whitespacesAndNewlines)):8002/api/v2/channels/samsung.remote.control?name=\(nameB64)\(tokPart)"
    }

    static func extractSamsungWsToken(from dataObj: [String: Any]?, clientName: String = samsungWsClientName) -> String? {
        guard let dataObj else { return nil }
        if let direct = dataObj["token"] as? String {
            let clean = direct.trimmingCharacters(in: .whitespacesAndNewlines)
            if !clean.isEmpty { return clean }
        }
        guard let clients = dataObj["clients"] as? [[String: Any]] else { return nil }
        let expectedB64 = Data(clientName.utf8).base64EncodedString()
        var fallback: String? = nil
        for cl in clients {
            guard let attrs = cl["attributes"] as? [String: Any],
                  let tok = (attrs["token"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !tok.isEmpty else { continue }
            let name = (attrs["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            if name == expectedB64 || name == clientName { return tok }
            if fallback == nil { fallback = tok }
        }
        return fallback
    }

    static func hdmiSourceKey(_ source: String) -> String? {
        switch source.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "hdmi1": return "KEY_HDMI1"
        case "hdmi2": return "KEY_HDMI2"
        case "hdmi3": return "KEY_HDMI3"
        case "hdmi4": return "KEY_HDMI4"
        default: return nil
        }
    }

    static func canWriteLive(token: String, health: HealthState) -> Bool {
        !token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
            (health.tokenRequired == false && health.writesAllowed != false)
    }

    static func buildWolPacket(mac: String) -> Data? {
        let clean = mac.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "-", with: ":").uppercased()
        let parts = clean.split(separator: ":")
        guard parts.count == 6 else { return nil }
        var bytes: [UInt8] = []
        for p in parts {
            guard p.count == 2, let b = UInt8(p, radix: 16) else { return nil }
            bytes.append(b)
        }
        var packet = Data(repeating: 0xFF, count: 6)
        for _ in 0..<16 { packet.append(contentsOf: bytes) }
        return packet
    }

    static func pruneLauncher(_ raw: String?) -> PruneResult? {
        guard let raw, !raw.isEmpty,
              let data = raw.data(using: .utf8),
              var doc = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              var layer = doc["app_layer"] as? [String: Any],
              let orig = layer["list"] as? [[String: Any]] else { return nil }
        var kept: [[String: Any]] = []
        var removed = 0
        var hasHdmi = false
        for item in orig {
            let cid = item["component_id"] as? String ?? ""
            if cid == "s/livetv@TVPLUS" || cid.hasPrefix("d/webapp@") {
                removed += 1
                continue
            }
            kept.append(item)
            let t = item["t"] as? String ?? ""
            let id = item["id"] as? String ?? ""
            if t == "src" || id.contains("HDMI") { hasHdmi = true }
        }
        guard hasHdmi, !kept.isEmpty, removed > 0 else { return nil }
        layer["list"] = kept
        layer["count"] = kept.count
        doc["app_layer"] = layer
        guard let outData = try? JSONSerialization.data(withJSONObject: doc),
              let outStr = String(data: outData, encoding: .utf8) else { return nil }
        return PruneResult(json: outStr, before: orig.count, after: kept.count, removed: removed)
    }
}
