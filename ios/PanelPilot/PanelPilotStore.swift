import Foundation
import Observation

@Observable
@MainActor
final class PanelPilotStore {
    private let defaults = UserDefaults.standard
    private let client = PanelPilotClient()

    var mode: ConnMode = .demo
    var layout: PanelLayout = .avIphone
    var paletteOverrides: PaletteOverrides = PaletteOverrides()
    var islandLeft: IslandMetric = .hdrMode
    var islandRight: IslandMetric = .socTemp
    var tvBrand: TvBrand = .samsungTizen
    var tvIp: String = ""
    var tvMac: String = ""
    var tvModel: String = ""
    var tvPowerState: String = ""
    var token: String = ""
    var wsToken: String = ""
    var lgClientKey: String = ""
    var lgInputs: [LgExternalInput] = []
    var wsPairing: Bool = false
    var demoPowerOn: Bool = true
    var source: String = "hdmi4"
    var health: HealthState = HealthState(ok: true, paired: true, pairingOpen: false)
    var telemetry: TelemetryState = .demo
    var status: AvocStatus = .demo
    var lastLatencyMs: Int? = nil
    var smartHubBackupJson: String? = nil
    var smartHubTiles: Int = 18
    var probeJson: String = ""
    var toast: String? = nil
    var busy: Bool = false

    // Modular room devices (Soundbar/Box/Room Heat toggleable in Quick Setup; 1-tap TV Only hides all extras)
    var enableSoundbar: Bool = true
    var enableStreamBox: Bool = true
    var enableRoomHeat: Bool = false
    var hubUrl: String = ""
    var hubToken: String = ""
    var soundbar: SoundbarState = .demo
    var streamBox: StreamBoxState = .demo
    var roomHeat: RoomHeatState = .demo
    var hubRoot: HubRootState = .demo

    private var toastTask: Task<Void, Never>?
    private var loopsStarted = false

    var activePreset: QuickSetupPreset {
        switch (enableSoundbar, enableStreamBox) {
        case (false, false): return .tvOnly
        case (true, false): return .tvSoundbar
        default: return .fullRoom
        }
    }

    var hubLinked: Bool {
        LanRules.isPrivateHubUrl(hubUrl)
    }

    var canControlHub: Bool {
        mode == .demo || hubLinked
    }

    var canWrite: Bool {
        mode == .demo || (mode == .live && LanRules.canWriteLive(token: token, health: health))
    }

    var isAwake: Bool {
        mode == .live || (mode == .demo && demoPowerOn)
    }

    init() {
        let savedBrand = TvBrand.fromKey(defaults.string(forKey: "tv_brand"))
        let ip = defaults.string(forKey: "tv_ip") ?? ""
        let mac = defaults.string(forKey: "tv_mac") ?? ""
        let tok = defaults.string(forKey: "token") ?? ""
        let wsTok = defaults.string(forKey: "ws_token") ?? ""
        let lgKey = defaults.string(forKey: "lg_client_key") ?? ""
        let src = defaults.string(forKey: "source") ?? "hdmi4"
        let hasDemoKey = defaults.object(forKey: "demo_mode") != nil
        let demo = hasDemoKey ? defaults.bool(forKey: "demo_mode") : ip.isEmpty
        let savedLayout = PanelLayout.fromKey(defaults.string(forKey: "layout"))
        let enBar = defaults.object(forKey: "mod_soundbar") != nil ? defaults.bool(forKey: "mod_soundbar") : true
        let enBox = defaults.object(forKey: "mod_streambox") != nil ? defaults.bool(forKey: "mod_streambox") : true
        let enHeat = defaults.bool(forKey: "mod_roomheat")
        let savedHubUrl = defaults.string(forKey: "hub_url") ?? ""
        let savedHubTok = defaults.string(forKey: "hub_token") ?? ""

        self.tvBrand = savedBrand
        self.tvIp = ip
        self.tvMac = mac
        self.token = tok
        self.wsToken = wsTok
        self.lgClientKey = lgKey
        self.source = src
        self.layout = savedLayout
        self.paletteOverrides = PaletteOverrides(
            tvHex: defaults.string(forKey: "pal_tv") ?? "",
            barHex: defaults.string(forKey: "pal_bar") ?? "",
            boxHex: defaults.string(forKey: "pal_box") ?? "",
            goldHex: defaults.string(forKey: "pal_gold") ?? "",
            surfaceAlpha: defaults.double(forKey: "pal_surface")
        )
        self.islandLeft = IslandMetric(rawValue: defaults.string(forKey: "island_left") ?? "") ?? .hdrMode
        self.islandRight = IslandMetric(rawValue: defaults.string(forKey: "island_right") ?? "") ?? .socTemp
        self.enableSoundbar = enBar
        self.enableStreamBox = enBox
        self.enableRoomHeat = enHeat
        self.hubUrl = savedHubUrl
        self.hubToken = savedHubTok
        self.mode = demo ? .demo : .standby
        self.smartHubBackupJson = defaults.string(forKey: "smarthub_backup")
        if !demo {
            self.telemetry = TelemetryState()
            self.status = AvocStatus()
            self.soundbar = SoundbarState()
            self.streamBox = StreamBoxState()
            self.roomHeat = RoomHeatState()
            self.hubRoot = HubRootState()
        }
        let args = ProcessInfo.processInfo.arguments
        func argVal(_ flag: String) -> String? {
            guard let idx = args.firstIndex(of: flag), idx + 1 < args.count else { return nil }
            return args[idx + 1].trimmingCharacters(in: .whitespacesAndNewlines)
        }
        var seededLive = false
        if let seedIp = argVal("--connect-tv-ip"), LanRules.isPrivateTvLanIp(seedIp) {
            self.tvIp = seedIp
            defaults.set(seedIp, forKey: "tv_ip")
            defaults.set(false, forKey: "demo_mode")
            seededLive = true
        }
        if let seedMac = argVal("--connect-tv-mac"), !seedMac.isEmpty {
            self.tvMac = seedMac
            defaults.set(seedMac, forKey: "tv_mac")
        }
        if let seedHub = argVal("--connect-hub-url"), LanRules.isPrivateHubUrl(seedHub) {
            self.hubUrl = seedHub
            defaults.set(seedHub, forKey: "hub_url")
            self.enableSoundbar = true
            self.enableStreamBox = true
            defaults.set(true, forKey: "mod_soundbar")
            defaults.set(true, forKey: "mod_streambox")
            seededLive = true
        }
        if let seedHubTok = argVal("--connect-hub-token"), !seedHubTok.isEmpty {
            self.hubToken = seedHubTok
            defaults.set(seedHubTok, forKey: "hub_token")
        }
        if seededLive {
            self.mode = .standby
            self.telemetry = TelemetryState()
            self.status = AvocStatus()
            self.soundbar = SoundbarState()
            self.streamBox = StreamBoxState()
            self.roomHeat = RoomHeatState()
            self.hubRoot = HubRootState()
        }
        if let idx = args.firstIndex(of: "--demo-layout"), idx + 1 < args.count {
            self.layout = PanelLayout.fromKey(args[idx + 1])
            self.paletteOverrides = PaletteOverrides()
            self.mode = .demo
            self.telemetry = .demo
            self.status = .demo
            self.soundbar = .demo
            self.streamBox = .demo
            self.roomHeat = .demo
            self.hubRoot = .demo
            self.enableSoundbar = true
            self.enableStreamBox = true
            self.enableRoomHeat = false
        }
        startLoops()
        if self.mode != .demo && (!self.tvIp.isEmpty || self.hubLinked) {
            Task { await refresh() }
        }
    }

    private func startLoops() {
        guard !loopsStarted else { return }
        loopsStarted = true

        Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard let self else { return }
                if self.telemetry.screensaverMode == "work",
                   let rem = self.telemetry.screensaverWorkRemainingSec, rem > 0 {
                    let next = rem - 1
                    self.telemetry.screensaverWorkRemainingSec = next
                    if next == 0 { self.telemetry.screensaverMode = "default" }
                }
            }
        }

        Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 8_000_000_000)
                guard let self else { return }
                if self.mode == .live && (!self.tvIp.isEmpty || self.hubLinked) && !self.busy && !self.wsPairing {
                    await self.refresh(silent: true)
                }
            }
        }
    }

    func flash(_ msg: String) {
        toast = msg
        toastTask?.cancel()
        toastTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_800_000_000)
            guard let self, !Task.isCancelled, !self.wsPairing else { return }
            self.toast = nil
        }
    }

    func setLayout(_ next: PanelLayout) {
        layout = next
        defaults.set(next.rawValue, forKey: "layout")
        flash("Layout: \(next.label)")
    }

    func setTvBrand(_ next: TvBrand) {
        guard tvBrand != next else { return }
        tvBrand = next
        defaults.set(next.rawValue, forKey: "tv_brand")
        Task {
            await client.ws.close()
            await client.lg.close()
        }
        flash("TV: \(next.label)")
    }

    private func runLgAction(
        pendingToast: String? = nil,
        successMode: ConnMode? = .live,
        onSuccessToast: @escaping (String?) -> String? = { _ in nil },
        fallbackError: String = "LG webOS TV unreachable",
        block: @escaping (@escaping @Sendable (String) -> Void) async -> LgResult<Bool>
    ) {
        Task {
            if let pendingToast {
                wsPairing = true
                toast = pendingToast
            }
            let res = await block { [weak self] msg in
                Task { @MainActor in
                    self?.wsPairing = true
                    self?.toast = msg
                }
            }
            if let newKey = res.clientKey, !newKey.isEmpty {
                lgClientKey = newKey
                defaults.set(newKey, forKey: "lg_client_key")
            }
            wsPairing = false
            if res.ok {
                if let successMode { mode = successMode }
                if let msg = onSuccessToast(res.clientKey) { flash(msg) }
            } else {
                flash(res.error ?? fallbackError)
            }
        }
    }

    func cycleLayout() {
        setLayout(layout.next)
    }

    func applyPalettePreset(_ preset: ColorPalettePreset) {
        paletteOverrides = PaletteOverrides(
            tvHex: preset.tvHex,
            barHex: preset.barHex,
            boxHex: preset.boxHex,
            goldHex: preset.goldHex,
            surfaceAlpha: preset.surfaceAlpha
        )
        persistPalette()
        flash("Palette: \(preset.name)")
    }

    func updatePalette(_ mutate: (inout PaletteOverrides) -> Void) {
        mutate(&paletteOverrides)
        persistPalette()
    }

    func resetPalette() {
        paletteOverrides = PaletteOverrides()
        persistPalette()
        flash("Colors reset to layout default")
    }

    func setIslandMetrics(left: IslandMetric, right: IslandMetric) {
        islandLeft = left
        islandRight = right
        defaults.set(left.rawValue, forKey: "island_left")
        defaults.set(right.rawValue, forKey: "island_right")
        flash("Dynamic Island: \(left.label) · \(right.label)")
    }

    func islandValue(for metric: IslandMetric) -> String {
        switch metric {
        case .hdrMode:
            return isAwake && status.ok ? "\(status.hdrLabel) · \(status.shortModeLabel)" : "Standby"
        case .socTemp:
            return telemetry.socTempC.map { "\(Int($0.rounded()))°C" } ?? "--°C"
        case .panelHours:
            return telemetry.panelHours.map { "\(Int($0.rounded()))h" } ?? "--h"
        case .peakBright:
            let pk = status.peakBrightness == 2 ? "High" : (status.peakBrightness == 1 ? "Med" : "Off")
            return "Peak \(pk) · B\(status.brightness ?? 0)"
        case .barVol:
            return soundbar.on ? (soundbar.muted ? "Muted" : "Vol \(soundbar.volume)") : "Bar Off"
        case .pixelRefresh:
            return "PR \(telemetry.shortComps.map(String.init) ?? "-")/\(telemetry.longComps.map(String.init) ?? "-")"
        }
    }

    private func persistPalette() {
        defaults.set(paletteOverrides.tvHex, forKey: "pal_tv")
        defaults.set(paletteOverrides.barHex, forKey: "pal_bar")
        defaults.set(paletteOverrides.boxHex, forKey: "pal_box")
        defaults.set(paletteOverrides.goldHex, forKey: "pal_gold")
        defaults.set(paletteOverrides.surfaceAlpha, forKey: "pal_surface")
    }

    func applyQuickPreset(_ preset: QuickSetupPreset) {
        switch preset {
        case .tvOnly:
            enableSoundbar = false
            enableStreamBox = false
            enableRoomHeat = false
        case .tvSoundbar:
            enableSoundbar = true
            enableStreamBox = false
        case .fullRoom:
            enableSoundbar = true
            enableStreamBox = true
        }
        defaults.set(enableSoundbar, forKey: "mod_soundbar")
        defaults.set(enableStreamBox, forKey: "mod_streambox")
        defaults.set(enableRoomHeat, forKey: "mod_roomheat")
        flash("Quick Setup: \(preset.label)")
        if (enableSoundbar || enableStreamBox || enableRoomHeat) && mode != .demo && LanRules.isPrivateHubUrl(hubUrl) {
            Task { await refreshHub(silent: true) }
        }
    }

    func setRoomHeatEnabled(_ on: Bool) {
        enableRoomHeat = on
        defaults.set(on, forKey: "mod_roomheat")
        flash(on ? "Room Heat module enabled" : "Room Heat module hidden")
        if on && mode != .demo && LanRules.isPrivateHubUrl(hubUrl) {
            Task { await refreshHub(silent: true) }
        }
    }

    func heatSet(action: String, level: String? = nil, label: String) {
        sendHubAct(device: "heat", action: action, value: level, label: label) {
            if action == "on" {
                let lv = level ?? "cozy"
                self.roomHeat.mode = "on"
                self.roomHeat.level = lv
                self.roomHeat.summary = lv == "freezing" ? "Max heat active" : "Cozy heat active"
            } else {
                self.roomHeat.mode = "off"
                self.roomHeat.summary = action == "stop" ? "Stopped" : "Cooling down"
            }
        }
    }

    func setSoundbarEnabled(_ on: Bool) {
        enableSoundbar = on
        defaults.set(on, forKey: "mod_soundbar")
        flash(on ? "Soundbar module enabled" : "Soundbar module hidden")
        if on && mode != .demo && LanRules.isPrivateHubUrl(hubUrl) {
            Task { await refreshHub(silent: true) }
        }
    }

    func setStreamBoxEnabled(_ on: Bool) {
        enableStreamBox = on
        defaults.set(on, forKey: "mod_streambox")
        flash(on ? "Streaming Box module enabled" : "Streaming Box module hidden")
        if on && mode != .demo && LanRules.isPrivateHubUrl(hubUrl) {
            Task { await refreshHub(silent: true) }
        }
    }

    func saveHubConfig(urlRaw: String, tokenRaw: String) {
        let cleanUrl = urlRaw.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanTok = tokenRaw.trimmingCharacters(in: .whitespacesAndNewlines)
        if !cleanUrl.isEmpty && !LanRules.isPrivateHubUrl(cleanUrl) {
            flash("Hub URL must be private LAN / Tailscale (http/https)")
            return
        }
        hubUrl = cleanUrl
        hubToken = cleanTok
        defaults.set(cleanUrl, forKey: "hub_url")
        defaults.set(cleanTok, forKey: "hub_token")
        if !cleanUrl.isEmpty {
            Task { await refreshHub(silent: false) }
        } else {
            flash("AV Hub cleared")
        }
    }

    func refreshHub(silent: Bool = true) async {
        guard mode != .demo, (enableSoundbar || enableStreamBox || enableRoomHeat), LanRules.isPrivateHubUrl(hubUrl) else { return }
        let r = await client.hubGetState(baseUrl: hubUrl, token: hubToken)
        if r.ok {
            let (b, c, h) = LanRules.parseHubState(r.data)
            if let b { soundbar = b }
            if let c { streamBox = c }
            if let h { roomHeat = h }
            if !silent { flash("AV Hub synced") }
        } else if !silent {
            flash(r.error ?? "AV Hub unreachable")
        }
    }

    private func sendHubAct(device: String, action: String, value: Any? = nil, label: String, demoMutate: () -> Void) {
        if mode == .demo {
            demoMutate()
            flash("\(label) (Demo)")
            return
        }
        guard LanRules.isPrivateHubUrl(hubUrl) else {
            flash("Add your AV Hub URL in Quick Setup")
            return
        }
        Task {
            let r = await client.hubAct(baseUrl: hubUrl, token: hubToken, device: device, action: action, value: value)
            if r.ok {
                if let root = (try? JSONSerialization.jsonObject(with: r.data)) as? [String: Any],
                   let stObj = root["state"],
                   let stData = try? JSONSerialization.data(withJSONObject: stObj) {
                    let (b, c, h) = LanRules.parseHubState(stData)
                    if let b { soundbar = b }
                    if let c { streamBox = c }
                    if let h { roomHeat = h }
                } else {
                    await refreshHub(silent: true)
                }
                flash(label)
            } else {
                flash(r.error ?? "\(label) failed")
            }
        }
    }

    func barTogglePower() {
        let nextOn = !soundbar.on
        sendHubAct(device: "bar", action: "power", value: nextOn ? "on" : "off", label: nextOn ? "Soundbar On" : "Soundbar Standby") {
            self.soundbar.on = nextOn
        }
    }

    func barToggleMute() {
        let nextMuted = !soundbar.muted
        sendHubAct(device: "bar", action: "mute", value: nextMuted ? "on" : "off", label: nextMuted ? "Soundbar Muted" : "Soundbar Unmuted") {
            self.soundbar.muted = nextMuted
        }
    }

    func barStepVolume(_ delta: Int) {
        let target = max(0, min(soundbar.maxVolume, soundbar.volume + delta))
        barSetVolume(target)
    }

    func barSetVolume(_ target: Int) {
        let clamped = max(0, min(soundbar.maxVolume, target))
        sendHubAct(device: "bar", action: "volume", value: clamped, label: "Soundbar Vol \(clamped)") {
            self.soundbar.volume = clamped
            self.soundbar.muted = false
        }
    }

    func movieMode() {
        if mode == .demo {
            demoPowerOn = true
            if enableSoundbar { soundbar.on = true; soundbar.muted = false }
            if enableStreamBox { streamBox.awake = true }
            status.pictureMode = 65538
            status.pictureModeName = "MOVIE"
            flash("Movie Mode active (Demo)")
            return
        }
        if !isAwake { powerOn() }
        if canWrite {
            setAvoc(label: "Movie Mode", optName: "Movie", method: "SetPictureMode", args: [65538, 0]) {
                $0.pictureMode = 65538
                $0.pictureModeName = "MOVIE"
            }
        }
        if (enableSoundbar || enableStreamBox) && LanRules.isPrivateHubUrl(hubUrl) {
            sendHubAct(device: "chain", action: "baseline", value: nil, label: "Movie Mode · Room Ready") {}
        }
    }

    func barSelectInput(_ inp: String) {
        sendHubAct(device: "bar", action: "input", value: inp, label: "Soundbar: \(inp.uppercased())") {
            self.soundbar.input = inp
        }
    }

    func barFixCutout() {
        sendHubAct(device: "bar", action: "relock", value: nil, label: "Soundbar audio relocked") {
            self.soundbar.on = true
        }
    }

    func boxTogglePower() {
        let nextAwake = !streamBox.awake
        sendHubAct(device: "cube", action: "key", value: nextAwake ? "wakeup" : "sleep", label: nextAwake ? "Box Wake" : "Box Sleep") {
            self.streamBox.awake = nextAwake
        }
    }

    func boxKey(_ key: String, label: String) {
        sendHubAct(device: "cube", action: "key", value: key, label: "Box: \(label)") {
            self.streamBox.awake = true
            if key == "play_pause" {
                self.streamBox.mediaState = (self.streamBox.mediaState.lowercased() == "playing") ? "Paused" : "Playing"
            }
        }
    }

    func boxSetPcmfx(_ on: Bool) {
        sendHubAct(device: "cube", action: "pcmfx", value: on ? "on" : "off", label: on ? "PCM FX On" : "PCM FX Off") {
            self.streamBox.pcmfxEnabled = on
        }
    }

    func boxSetBoost(_ mode: String) {
        let lbl = mode == "off" ? "Box HDR: SDR (Auto)" : (mode == "hlg" ? "Box HDR: HLG → TV" : "Box HDR: PQ → TV")
        sendHubAct(device: "cube", action: "boost", value: mode, label: lbl) {
            self.streamBox.boostMode = mode
        }
        // Give the Box HDMI infoframe + TV HDR pipeline ~2.5s to lock, then refresh both TV & Hub status.
        Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_500_000_000)
            guard let self, self.mode != .demo else { return }
            await self.refresh(silent: true)
        }
    }

    func setDemoMode(_ enabled: Bool) {
        defaults.set(enabled, forKey: "demo_mode")
        if enabled {
            mode = .demo
            health = HealthState(ok: true, paired: true, pairingOpen: false)
            telemetry = .demo
            status = .demo
            soundbar = .demo
            streamBox = .demo
            roomHeat = .demo
            hubRoot = .demo
            flash("Demo mode active")
        } else {
            mode = .standby
            hubRoot = HubRootState()
            if !tvIp.isEmpty || hubLinked { Task { await refresh() } }
        }
    }

    func connectTv(ipRaw: String, tokenOverride: String? = nil, macRaw: String? = nil) {
        let ip = ipRaw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard LanRules.isPrivateTvLanIp(ip) else {
            flash(ip == "127.0.0.1" ? "Enter your TV's LAN IP (192.168.x.x), not 127.0.0.1" : "Enter a private LAN IP (192.168.x.x / 10.x)")
            return
        }
        let trimmedTok = tokenOverride?.trimmingCharacters(in: .whitespacesAndNewlines)
        let nextTok = (trimmedTok?.isEmpty == false) ? trimmedTok! : token
        let nextMac = macRaw?.trimmingCharacters(in: .whitespacesAndNewlines) ?? tvMac
        defaults.set(ip, forKey: "tv_ip")
        defaults.set(nextMac, forKey: "tv_mac")
        defaults.set(nextTok, forKey: "token")
        defaults.set(false, forKey: "demo_mode")
        tvIp = ip
        tvMac = nextMac
        token = nextTok
        mode = .standby
        Task { await refresh(autoPair: nextTok.isEmpty) }
    }

    func powerOn() {
        if mode == .demo {
            demoPowerOn = true
            flash("Power ON (Demo)")
            return
        }
        if !tvMac.isEmpty {
            let mac = tvMac
            let ip = tvIp
            Task {
                let sent = await Task.detached { [client] in client.sendWakeOnLan(mac: mac, tvIp: ip) }.value
                flash(sent ? "Wake-on-LAN sent" : "Invalid TV MAC (AA:BB:CC:DD:EE:FF)")
                if sent {
                    try? await Task.sleep(nanoseconds: 2_500_000_000)
                    await refresh()
                }
            }
            return
        }
        if !LanRules.canPowerOnWithoutMac(tvBrand) {
            flash(LanRules.lgWolMacRequiredMsg)
            return
        }
        sendRemoteKey("KEY_POWER", label: "Power")
    }

    func powerOff() {
        if mode == .demo {
            demoPowerOn = false
            flash("Standby (Demo)")
            return
        }
        if tvBrand == .lgWebOs {
            guard LanRules.isPrivateTvLanIp(tvIp) else {
                flash("Set your LG TV's LAN IP first")
                return
            }
            let ip = tvIp
            let key = lgClientKey
            runLgAction(
                pendingToast: key.isEmpty ? LgWebOsProtocol.promptMessage : nil,
                successMode: .standby,
                onSuccessToast: { _ in "LG Standby sent" }
            ) { [client] onPrompt in await client.lg.turnOff(ip: ip, clientKey: key, onPrompt: onPrompt) }
            return
        }
        if LanRules.shouldUseHubForTvControl(brand: tvBrand, wsToken: wsToken, canControlHub: canControlHub) {
            sendHubAct(device: "tv", action: "key", value: "power", label: "Standby sent (Hub)") {
                self.mode = .standby
            }
            return
        }
        guard LanRules.isPrivateTvLanIp(tvIp) else {
            flash("Set your TV's LAN IP first")
            return
        }
        Task {
            if wsToken.isEmpty {
                wsPairing = true
                toast = "Check TV — press Allow once (30s)..."
            }
            let (ok, newTok, err) = await client.ws.sendKeys(ip: tvIp, keys: ["KEY_POWER"], wsToken: wsToken, delayMs: 0)
            if let newTok, !newTok.isEmpty {
                wsToken = newTok
                defaults.set(newTok, forKey: "ws_token")
            }
            wsPairing = false
            if ok {
                mode = .standby
                flash("Standby sent")
            } else {
                flash(err ?? "Could not reach TV remote (:8002)")
            }
        }
    }

    func sendRemoteKey(_ keyCode: String, label: String? = nil) {
        if mode == .demo {
            flash("\(label ?? keyCode) (Demo)")
            return
        }
        if tvBrand == .lgWebOs {
            guard LanRules.isPrivateTvLanIp(tvIp) else {
                flash("Set your LG TV's LAN IP first")
                return
            }
            let ip = tvIp
            let key = lgClientKey
            let needsPair = key.isEmpty
            runLgAction(
                pendingToast: needsPair ? LgWebOsProtocol.promptMessage : nil,
                onSuccessToast: { _ in (needsPair && label != nil) ? "LG paired · \(label!) sent" : nil }
            ) { [client] onPrompt in await client.lg.sendPanelPilotKey(ip: ip, keyCode: keyCode, clientKey: key, onPrompt: onPrompt) }
            return
        }
        if LanRules.shouldUseHubForTvControl(brand: tvBrand, wsToken: wsToken, canControlHub: canControlHub),
           let hubKey = LanRules.hubKeyName(for: keyCode) {
            sendHubAct(device: "tv", action: "key", value: hubKey, label: label ?? hubKey.uppercased()) {}
            return
        }
        guard LanRules.isPrivateTvLanIp(tvIp) else {
            flash("Set your TV's LAN IP first")
            return
        }
        Task {
            let needsPair = wsToken.isEmpty
            if needsPair {
                wsPairing = true
                toast = "Check TV — press Allow once (30s)..."
            }
            let (ok, newTok, err) = await client.ws.sendKeys(ip: tvIp, keys: [keyCode], wsToken: wsToken, delayMs: 0)
            if let newTok, !newTok.isEmpty {
                wsToken = newTok
                defaults.set(newTok, forKey: "ws_token")
            }
            wsPairing = false
            if !ok {
                flash(err ?? "TV remote (:8002) unreachable")
            } else if needsPair, let label {
                flash("Paired · \(label) sent")
            }
        }
    }

    func pairSamsungRemote(ipOverride: String? = nil, macOverride: String? = nil) {
        guard !wsPairing else { return }
        let ip = (ipOverride?.trimmingCharacters(in: .whitespacesAndNewlines).nonEmpty ?? tvIp).trimmingCharacters(in: .whitespacesAndNewlines)
        guard LanRules.isPrivateTvLanIp(ip) else {
            flash(ip == "127.0.0.1" ? "Enter your TV's LAN IP (192.168.x.x), not 127.0.0.1" : "Enter your TV's private LAN IP first")
            return
        }
        let nextMac = macOverride?.trimmingCharacters(in: .whitespacesAndNewlines) ?? tvMac
        if tvBrand == .lgWebOs {
            tvIp = ip
            tvMac = nextMac
            if mode == .demo { mode = .standby }
            defaults.set(tvBrand.rawValue, forKey: "tv_brand")
            defaults.set(ip, forKey: "tv_ip")
            defaults.set(nextMac, forKey: "tv_mac")
            defaults.set(false, forKey: "demo_mode")
            runLgAction(
                pendingToast: LgWebOsProtocol.promptMessage,
                onSuccessToast: { k in (k?.isEmpty == false) ? "LG webOS paired — client key saved" : "LG webOS connected" },
                fallbackError: "LG webOS pairing failed"
            ) { [client] onPrompt in await client.lg.pair(ip: ip, clientKey: nil, timeoutSec: 30, onPrompt: onPrompt) }
            return
        }
        if ip != tvIp {
            tvIp = ip
            defaults.set(ip, forKey: "tv_ip")
        }
        if nextMac != tvMac {
            tvMac = nextMac
            defaults.set(nextMac, forKey: "tv_mac")
        }
        Task {
            wsPairing = true
            toast = "Check TV — press Allow once (30s)..."
            let (ok, newTok, err) = await client.ws.pair(ip: ip, timeoutSec: 30)
            if let newTok, !newTok.isEmpty {
                wsToken = newTok
                defaults.set(newTok, forKey: "ws_token")
            }
            wsPairing = false
            if ok && (newTok?.isEmpty == false) {
                flash("TV remote paired — token saved")
            } else if ok {
                flash("TV remote connected")
            } else {
                flash(err ?? "TV remote pairing failed")
            }
        }
    }

    func openTvDevMode(ipOverride: String? = nil) {
        guard !wsPairing else { return }
        if mode == .demo {
            flash(tvBrand == .lgWebOs ? "LG InStart launched (Demo)" : "Dev Mode 1-2-3-4-5 sent (Demo)")
            return
        }
        if tvBrand == .lgWebOs {
            let ip = (ipOverride?.trimmingCharacters(in: .whitespacesAndNewlines).nonEmpty ?? tvIp).trimmingCharacters(in: .whitespacesAndNewlines)
            guard LanRules.isPrivateTvLanIp(ip) else {
                flash(ip == "127.0.0.1" ? "Enter your TV's LAN IP (192.168.x.x), not 127.0.0.1" : "Enter your TV's private LAN IP first")
                return
            }
            if ip != tvIp {
                tvIp = ip
                defaults.set(ip, forKey: "tv_ip")
            }
            let key = lgClientKey
            runLgAction(
                pendingToast: key.isEmpty ? LgWebOsProtocol.promptMessage : "Launching LG InStart...",
                onSuccessToast: { _ in "LG InStart launched (enter 0413 on TV)" },
                fallbackError: "Could not launch LG InStart"
            ) { [client] onPrompt in await client.lg.launchInStart(ip: ip, clientKey: key, onPrompt: onPrompt) }
            return
        }
        if LanRules.shouldUseHubForTvControl(brand: tvBrand, wsToken: wsToken, canControlHub: canControlHub) {
            sendHubAct(device: "tv", action: "macro", value: "dev_mode", label: "Sent 1-2-3-4-5 via Hub") {}
            return
        }
        let ip = (ipOverride?.trimmingCharacters(in: .whitespacesAndNewlines).nonEmpty ?? tvIp).trimmingCharacters(in: .whitespacesAndNewlines)
        guard LanRules.isPrivateTvLanIp(ip) else {
            flash(ip == "127.0.0.1" ? "Enter your TV's LAN IP (192.168.x.x), not 127.0.0.1" : "Enter your TV's private LAN IP first")
            return
        }
        if ip != tvIp {
            tvIp = ip
            defaults.set(ip, forKey: "tv_ip")
        }
        Task {
            let needsPair = wsToken.isEmpty
            wsPairing = true
            toast = needsPair ? "Check TV — press Allow once, then sending 1-2-3-4-5..." : "Sending 1-2-3-4-5 to App Settings..."
            let (ok, newTok, err) = await client.ws.sendKeys(ip: ip, keys: LanRules.devModeKeys, wsToken: wsToken, delayMs: 120)
            if let newTok, !newTok.isEmpty {
                wsToken = newTok
                defaults.set(newTok, forKey: "ws_token")
            }
            wsPairing = false
            flash(ok ? "Sent 1-2-3-4-5 — set Host PC IP & reboot TV" : (err ?? "Could not reach TV remote (:8002)"))
        }
    }

    func selectSource(_ src: String) {
        source = src
        defaults.set(src, forKey: "source")
        if mode == .demo {
            flash("Input: \(src.uppercased())")
            return
        }
        if tvBrand == .lgWebOs && LanRules.isPrivateTvLanIp(tvIp) {
            let ip = tvIp
            let key = lgClientKey
            runLgAction(
                pendingToast: key.isEmpty ? LgWebOsProtocol.promptMessage : nil,
                onSuccessToast: { _ in "LG switched to \(src.uppercased())" },
                fallbackError: "LG input switch failed"
            ) { [client] onPrompt in await client.lg.switchInput(ip: ip, sourceOrInputId: src, clientKey: key, onPrompt: onPrompt) }
            return
        }
        if let keyCode = LanRules.hdmiSourceKey(src), wsToken.isEmpty, canControlHub,
           let hubKey = LanRules.hubKeyName(for: keyCode) {
            sendHubAct(device: "tv", action: "key", value: hubKey, label: "Switched to \(src.uppercased())") {}
            Task { [weak self] in
                try? await Task.sleep(nanoseconds: 400_000_000)
                await self?.refresh(silent: true)
            }
            return
        }
        if let keyCode = LanRules.hdmiSourceKey(src), !wsToken.isEmpty, LanRules.isPrivateTvLanIp(tvIp) {
            Task {
                let (ok, newTok, err) = await client.ws.sendKeys(ip: tvIp, keys: [keyCode], wsToken: wsToken, delayMs: 0)
                if let newTok, !newTok.isEmpty {
                    wsToken = newTok
                    defaults.set(newTok, forKey: "ws_token")
                }
                flash(ok ? "Switched to \(src.uppercased())" : (err ?? "Reading \(src.uppercased())"))
                try? await Task.sleep(nanoseconds: 250_000_000)
                await refreshStatusOnly()
            }
        } else {
            Task { await refresh(silent: true) }
        }
    }

    private func refreshStatusOnly() async {
        guard mode == .live else { return }
        if (health.app == "hub" || tvIp.isEmpty) && hubLinked {
            let hs = await client.hubGet(baseUrl: hubUrl, token: hubToken, path: "/tv/status?refresh=1", timeoutSec: 10)
            if hs.ok, let obj = (try? JSONSerialization.jsonObject(with: hs.data)) as? [String: Any],
               ((obj["root"] as? Bool) == true || (obj["ok"] as? Bool) == true),
               var decoded = try? JSONDecoder().decode(AvocStatus.self, from: hs.data) {
                decoded.ok = true
                status = decoded
            }
            return
        }
        guard !tvIp.isEmpty else { return }
        let r = await client.get(ip: tvIp, path: "/avoc/status?source=\(source)")
        if r.ok, let decoded = try? JSONDecoder().decode(AvocStatus.self, from: r.data) {
            status = decoded
        }
    }

    func refresh(autoPair: Bool = false, silent: Bool = false) async {
        if mode == .demo {
            if !silent { flash("Demo telemetry refreshed") }
            return
        }
        if (enableSoundbar || enableStreamBox || enableRoomHeat) && hubLinked {
            await refreshHub(silent: true)
        }
        guard !tvIp.isEmpty || hubLinked else {
            if !silent { flash("Tap TV pill to set your TV IP") }
            return
        }
        if tvBrand == .lgWebOs {
            guard LanRules.isPrivateTvLanIp(tvIp) else {
                if !silent { flash("Set your LG TV's LAN IP first") }
                return
            }
            guard !lgClientKey.isEmpty else {
                if !silent { flash("Tap Pair in Remote or Setup to link LG webOS") }
                return
            }
            if !silent { busy = true }
            let ip = tvIp
            let key = lgClientKey
            async let volRes = client.lg.getVolume(ip: ip, clientKey: key)
            async let inpRes = client.lg.getExternalInputList(ip: ip, clientKey: key)
            let (v, i) = await (volRes, inpRes)
            let alive = v.ok || i.ok
            mode = alive ? .live : .standby
            if tvModel.isEmpty { tvModel = "LG webOS (Exp)" }
            tvPowerState = alive ? "on" : "standby"
            if let list = i.value { lgInputs = list }
            busy = false
            if !silent { flash(alive ? "LG webOS connected" : (v.error ?? "LG webOS offline / standby")) }
            return
        }
        if !silent { busy = true }
        let ip = tvIp
        let src = source
        let devInfo: TvDeviceInfo? = (ip.isEmpty || (silent && !tvModel.isEmpty && !tvMac.isEmpty)) ? nil : await client.getSamsungDeviceInfo(ip: ip)
        let hReply: ApiReply = ip.isEmpty ? ApiReply(code: 0, data: Data(), rawText: "", error: "No TV IP") : await client.get(ip: ip, path: "/health")
        if let mac = devInfo?.mac, tvMac.isEmpty {
            tvMac = mac
            defaults.set(mac, forKey: "tv_mac")
        }
        if let model = devInfo?.model { tvModel = model }

        let directOk = hReply.ok
        var nextHubRoot = hubRoot
        nextHubRoot.bridgeDirectOk = directOk

        var hubStatus: AvocStatus? = nil
        var hubTelem: TelemetryState? = nil
        if hubLinked && !directOk {
            async let hubStat = client.hubGet(baseUrl: hubUrl, token: hubToken, path: "/tv/status", timeoutSec: 8)
            async let hubTel = client.hubGet(baseUrl: hubUrl, token: hubToken, path: "/tv/telemetry", timeoutSec: 6)
            let (hs, ht) = await (hubStat, hubTel)
            if hs.ok, let obj = (try? JSONSerialization.jsonObject(with: hs.data)) as? [String: Any] {
                nextHubRoot = LanRules.parseHubRootStatus(obj, base: nextHubRoot)
                if nextHubRoot.hubRootOk == true || (obj["ok"] as? Bool) == true {
                    if var decoded = try? JSONDecoder().decode(AvocStatus.self, from: hs.data) {
                        decoded.ok = true
                        hubStatus = decoded
                    }
                }
            } else if let err = hs.error {
                nextHubRoot.hubChecked = true
                nextHubRoot.hubError = err
            }
            if ht.ok, let obj = (try? JSONSerialization.jsonObject(with: ht.data)) as? [String: Any] {
                let tOk = (obj["ok"] as? Bool) == true
                let tAvail = (obj["available"] as? Bool) ?? tOk
                nextHubRoot.hubTelemetryAvailable = tOk && tAvail
                if let dm = obj["devMode"] as? Int {
                    nextHubRoot.devModeEnabled = (dm == 1)
                }
                if tOk, let t = try? JSONDecoder().decode(TelemetryState.self, from: ht.data) {
                    hubTelem = t
                }
            }
        }
        hubRoot = nextHubRoot

        guard directOk else {
            if hubStatus != nil || hubTelem != nil {
                if let hs = hubStatus { status = hs }
                if let ht = hubTelem { telemetry = ht }
                mode = .live
                tvPowerState = "on"
                health = HealthState(ok: true, paired: true, pairingOpen: false, writesAllowed: true, tokenRequired: false, app: "hub")
                busy = false
                return
            }
            mode = .standby
            tvPowerState = devInfo?.powerState ?? "standby"
            busy = false
            if !silent {
                flash(devInfo != nil ? "\(devInfo?.model ?? ip): \(tvPowerState)" : "TV offline / standby (\(ip.isEmpty ? "Hub" : ip))")
            }
            return
        }

        let decodedHealth = (try? JSONDecoder().decode(HealthState.self, from: hReply.data)) ?? HealthState(ok: true)
        async let tReply = client.get(ip: ip, path: "/system/telemetry")
        async let sReply = client.get(ip: ip, path: "/avoc/status?source=\(src)")
        let (tRes, sRes) = await (tReply, sReply)

        mode = .live
        tvPowerState = devInfo?.powerState ?? "on"
        health = decodedHealth
        if tRes.ok, let t = try? JSONDecoder().decode(TelemetryState.self, from: tRes.data) {
            telemetry = t
        } else if let ht = hubTelem {
            telemetry = ht
        }
        if sRes.ok, let s = try? JSONDecoder().decode(AvocStatus.self, from: sRes.data) {
            status = s
        } else if let hs = hubStatus {
            status = hs
        }
        busy = false

        if autoPair && decodedHealth.tokenRequired != false && !decodedHealth.paired && decodedHealth.pairingOpen {
            await pairTv()
        }
    }

    func pairTv() async {
        if mode == .demo {
            flash("Already paired in Demo mode")
            return
        }
        guard !tvIp.isEmpty else {
            flash("Set TV IP first")
            return
        }
        let r = await client.post(ip: tvIp, path: "/pair", body: [:])
        if r.ok,
           let obj = (try? JSONSerialization.jsonObject(with: r.data)) as? [String: Any],
           let tok = obj["token"] as? String, !tok.isEmpty {
            token = tok
            defaults.set(tok, forKey: "token")
            health.paired = true
            flash("Paired with TV")
        } else {
            flash(r.error ?? "Pairing window closed")
        }
    }

    func setAvoc(label: String, optName: String, method: String, args: [Int], optimistic: (inout AvocStatus) -> Void) {
        if mode == .demo {
            optimistic(&status)
            lastLatencyMs = 19
            flash("\(label): \(optName)")
            return
        }
        guard canWrite else {
            flash("Pair TV first")
            return
        }
        let prev = status
        optimistic(&status)
        Task {
            let useHub = (health.app == "hub" || tvIp.isEmpty) && hubLinked
            let r: ApiReply
            if useHub {
                if let (act, val) = LanRules.hubAvocFallback(method: method, args: args, source: source) {
                    r = await client.hubAct(baseUrl: hubUrl, token: hubToken, device: "tv", action: act, value: val, timeoutSec: 15)
                } else {
                    r = ApiReply(code: 0, data: Data(), rawText: "", error: "Control requires direct LAN :47812")
                }
            } else {
                r = await client.setAvoc(ip: tvIp, token: token, method: method, args: args)
            }
            if r.ok {
                if let obj = (try? JSONSerialization.jsonObject(with: r.data)) as? [String: Any],
                   let ms = (obj["elapsedMs"] as? Int) ?? (obj["latencyMs"] as? Double).map({ Int($0) }) {
                    lastLatencyMs = ms
                    flash("\(label): \(optName) (\(ms)ms)")
                } else {
                    flash("\(label): \(optName)")
                }
                try? await Task.sleep(nanoseconds: 150_000_000)
                await refreshStatusOnly()
            } else {
                status = prev
                flash(r.error ?? "Write failed")
            }
        }
    }

    func setScreensaver(work: Bool, minutes: Int = 20) {
        if mode == .demo {
            telemetry.screensaverMode = work ? "work" : "default"
            telemetry.screensaverWorkRemainingSec = work ? minutes * 60 : 0
            flash(work ? "Screensaver held \(minutes)m (auto-restores)" : "Normal screensaver restored")
            return
        }
        guard canWrite else { flash("Pair TV first"); return }
        Task {
            let r: ApiReply
            if (health.app == "hub" || tvIp.isEmpty) && hubLinked {
                var body: [String: Any] = ["mode": work ? "work" : "default"]
                if work { body["minutes"] = minutes }
                r = await client.hubAct(baseUrl: hubUrl, token: hubToken, device: "tv", action: "screensaver", value: body, timeoutSec: 10)
            } else {
                r = await client.setScreensaver(ip: tvIp, token: token, mode: work ? "work" : "default", minutes: work ? minutes : nil)
            }
            if r.ok {
                flash(work ? "Screensaver held \(minutes)m" : "Normal screensaver")
                await refresh(silent: true)
            } else {
                flash(r.error ?? "Screensaver change failed")
            }
        }
    }

    func tidySmartHub() {
        if mode == .demo {
            smartHubBackupJson = "{\"panelpilotBackup\":1,\"tiles\":18}"
            smartHubTiles = 4
            flash("Backup saved · Smart Hub 18 → 4 tiles")
            return
        }
        guard canWrite else { flash("Pair TV first"); return }
        Task {
            busy = true
            let getR = await client.get(ip: tvIp, path: "/system/smarthub", token: token)
            guard getR.ok, let hub = try? JSONDecoder().decode(SmartHubState.self, from: getR.data) else {
                busy = false
                flash(getR.error ?? "Could not read Smart Hub")
                return
            }
            defaults.set(getR.rawText, forKey: "smarthub_backup")
            smartHubBackupJson = getR.rawText
            let pruned = LanRules.pruneLauncher(hub.launcherList)
            let postR = await client.setSmartHub(ip: tvIp, token: token, homeRec: "false", launcherList: pruned?.json)
            busy = false
            if postR.ok {
                flash(pruned != nil ? "Backup saved · \(pruned!.before) → \(pruned!.after) tiles" : "Backup saved · recommendations hidden")
            } else {
                flash(postR.error ?? "Smart Hub update failed")
            }
        }
    }

    func restoreSmartHub() {
        if mode == .demo {
            smartHubTiles = 18
            flash("Smart Hub restored (18 tiles)")
            return
        }
        guard let raw = defaults.string(forKey: "smarthub_backup"),
              let data = raw.data(using: .utf8),
              let hub = try? JSONDecoder().decode(SmartHubState.self, from: data) else {
            flash("No saved Smart Hub backup yet")
            return
        }
        Task {
            let r = await client.setSmartHub(ip: tvIp, token: token, homeRec: hub.homeRecommendation, launcherList: hub.launcherList)
            flash(r.ok ? "Smart Hub restored from backup" : (r.error ?? "Restore failed"))
        }
    }

    func setDevIp(_ raw: String) {
        let ip = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard LanRules.isPrivateLanIp(ip) else {
            flash("Private LAN IP only (192.168.x.x / 10.x / 127.0.0.1)")
            return
        }
        if mode == .demo {
            telemetry.devIp = ip
            flash("Dev IP → \(ip) (restart TV)")
            return
        }
        guard canWrite || hubLinked else { flash("Pair TV or link AV Hub first"); return }
        Task {
            let useHub = (health.app == "hub" || tvIp.isEmpty || !hubRoot.bridgeDirectOk) && hubLinked
            let r: ApiReply
            if useHub {
                r = await client.hubAct(baseUrl: hubUrl, token: hubToken, device: "tv", action: "dev_ip", value: ["ip": ip], timeoutSec: 12)
            } else {
                let direct = await client.setDevIp(ip: tvIp, token: token, devIp: ip)
                if !direct.ok && hubLinked {
                    r = await client.hubAct(baseUrl: hubUrl, token: hubToken, device: "tv", action: "dev_ip", value: ["ip": ip], timeoutSec: 12)
                } else {
                    r = direct
                }
            }
            if r.ok {
                telemetry.devIp = ip
                flash("Dev IP saved (\(ip)) · cold restart TV")
                await refresh(silent: true)
            } else {
                flash(r.error ?? "Dev IP write failed")
            }
        }
    }

    func runProbe() {
        if mode == .demo {
            probeJson = """
            {
              "app": "PanelPilot",
              "mode": "demo",
              "verdict": "full",
              "avocGetters": 35,
              "allowlistedSetters": 29,
              "calibratedCallsBlocked": true
            }
            """
            flash("Demo probe ready")
            return
        }
        guard !tvIp.isEmpty else { flash("Set TV IP first"); return }
        Task {
            let r = await client.get(ip: tvIp, path: "/probe")
            if r.ok {
                probeJson = r.rawText
                flash("Probe captured (sanitized)")
            } else if r.code == 404 || (r.error?.localizedCaseInsensitiveContains("unknown route") == true) {
                flash("Not exposed by \(health.app ?? "this TV bridge") — available on PanelPilot .tpk")
            } else {
                flash(r.error ?? "Probe failed")
            }
        }
    }
}

private extension String {
    var nonEmpty: String? { isEmpty ? nil : self }
}
