import SwiftUI

struct ContentView: View {
    @Environment(PanelPilotStore.self) private var store
    @State private var showConnect = ProcessInfo.processInfo.arguments.contains("--demo-setup")
    @State private var showLayouts = ProcessInfo.processInfo.arguments.contains("--demo-layouts")
    @State private var selectedTab: Int = {
        let args = ProcessInfo.processInfo.arguments
        if let idx = args.firstIndex(of: "--demo-tab"), idx + 1 < args.count, let v = Int(args[idx + 1]) {
            return v
        }
        return 0
    }()

    var body: some View {
        let th = PPTheme.forLayout(store.layout, overrides: store.paletteOverrides)
        ZStack(alignment: .top) {
            TabView(selection: $selectedTab) {
                Tab("Room", systemImage: "square.grid.2x2.fill", value: 0) {
                    TabContainer(theme: th, showConnect: $showConnect, showLayouts: $showLayouts) {
                        RoomDeckView(theme: th, onOpenConnect: { showConnect = true })
                    }
                }
                Tab("Picture", systemImage: "slider.horizontal.3", value: 1) {
                    TabContainer(theme: th, showConnect: $showConnect, showLayouts: $showLayouts) {
                        ControlDeckView(theme: th)
                    }
                }
                Tab("Remote", systemImage: "appletvremote.gen4.fill", value: 2) {
                    TabContainer(theme: th, showConnect: $showConnect, showLayouts: $showLayouts) {
                        RemoteDeckView(theme: th, onOpenConnect: { showConnect = true })
                    }
                }
                Tab("Health", systemImage: "heart.text.square.fill", value: 3) {
                    TabContainer(theme: th, showConnect: $showConnect, showLayouts: $showLayouts) {
                        HealthHubView(theme: th, onOpenConnect: { showConnect = true })
                    }
                }
            }
            .tint(th.accent)

            if let msg = store.toast {
                Text(msg)
                    .font(th.titleFont(12, weight: .semibold))
                    .foregroundStyle(th.ink)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(.ultraThinMaterial, in: Capsule())
                    .overlay(Capsule().strokeBorder(th.accent.opacity(0.75), lineWidth: 1))
                    .padding(.top, 56)
                    .padding(.horizontal, 20)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: 0.2), value: store.toast)
        .sheet(isPresented: $showConnect) {
            ConnectSheet(theme: th, onOpenLayouts: {
                showConnect = false
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { showLayouts = true }
            })
        }
        .sheet(isPresented: $showLayouts) {
            LayoutGallerySheet(theme: th)
        }
    }
}

private struct TabContainer<Content: View>: View {
    @Environment(PanelPilotStore.self) private var store
    let theme: PPTheme
    @Binding var showConnect: Bool
    @Binding var showLayouts: Bool
    @ViewBuilder var content: Content

    var body: some View {
        ZStack {
            theme.bg.ignoresSafeArea()
            VStack(spacing: 8) {
                TopHeaderBar(
                    theme: theme,
                    onOpenConnect: { showConnect = true },
                    onOpenLayouts: { showLayouts = true }
                )
                .padding(.horizontal, 14)
                .padding(.top, 4)
                ScrollView {
                    content
                        .padding(.horizontal, 14)
                        .padding(.bottom, 22)
                }
                .scrollIndicators(.hidden)
            }
        }
    }

    private var roomBridgeRootCard: some View {
        let hr = store.hubRoot
        let isDemo = store.mode == .demo
        let rootOk = isDemo || hr.hubRootOk == true
        let bridgeOk = isDemo || hr.bridgeLive
        let badge = hr.summaryBadge(hubLinked: store.hubLinked, isDemo: isDemo)
        let badgeColor: Color = (rootOk && bridgeOk) ? theme.green : ((bridgeOk || rootOk) ? theme.accentSecondary : theme.red)

        return PanelCard(
            theme: theme,
            title: "Bridge & Root (:47812)",
            icon: "bolt.shield.fill",
            accentOverride: badgeColor,
            trailing: badge,
            trailingColor: badgeColor
        ) {
            HStack(spacing: 6) {
                PillKey(
                    theme: theme,
                    title: store.wakingBridge ? "Waking..." : "Wake :47812",
                    active: !bridgeOk && store.canControlHub && !store.wakingBridge,
                    enabled: store.canControlHub && !store.wakingBridge,
                    compact: true,
                    accentOverride: bridgeOk ? theme.green : theme.accentSecondary
                ) {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    store.wakeBridge()
                }
                PillKey(
                    theme: theme,
                    title: store.acquiringRoot ? "Rooting..." : "Re-Root TV",
                    active: hr.hubRootOk == false && store.canControlHub && !store.acquiringRoot,
                    enabled: store.canControlHub && !store.acquiringRoot,
                    compact: true,
                    accentOverride: rootOk ? theme.accent : theme.red
                ) {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    store.reacquireRoot()
                }
            }
        }
    }
}

private struct TopHeaderBar: View {
    @Environment(PanelPilotStore.self) private var store
    let theme: PPTheme
    let onOpenConnect: () -> Void
    let onOpenLayouts: () -> Void

    var body: some View {
        let ledColor: Color = switch store.mode {
        case .live: theme.green
        case .demo: theme.accentSecondary
        case .standby: theme.red
        }
        let pillText: String = switch store.mode {
        case .live: store.tvIp.isEmpty ? "Live" : store.tvIp
        case .demo: theme.uppercaseLabels ? "DEMO · IP" : "Demo · IP"
        case .standby: store.tvIp.isEmpty ? "Set IP" : "\(store.tvIp) · Off"
        }

        HStack(spacing: 6) {
            Text(theme.uppercaseLabels ? "PANELPILOT" : "PanelPilot")
                .font(theme.titleFont(theme.uppercaseLabels ? 15 : 20, weight: .bold))
                .foregroundStyle(theme.ink)
                .tracking(theme.uppercaseLabels ? 1.3 : 0)

            if let ms = store.lastLatencyMs {
                Text("\(ms)ms")
                    .font(theme.numFont(11, weight: .medium))
                    .foregroundStyle(theme.inkMuted)
            }

            Spacer(minLength: 4)

            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                onOpenLayouts()
            } label: {
                Text("\(theme.uppercaseLabels ? store.layout.shortLabel.uppercased() : store.layout.shortLabel) ▾")
                    .font(theme.titleFont(11, weight: .bold))
                    .foregroundStyle(theme.accent)
                    .lineLimit(1)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(theme.accent.opacity(0.15), in: RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous)
                            .strokeBorder(theme.accent.opacity(0.55), lineWidth: 1)
                    )
            }
            .buttonStyle(.plain)

            Button(action: onOpenConnect) {
                HStack(spacing: 5) {
                    Circle().fill(ledColor).frame(width: 7, height: 7)
                    Text(pillText)
                        .font(theme.numFont(11, weight: .semibold))
                        .foregroundStyle(theme.ink)
                        .lineLimit(1)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(theme.surface, in: RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous)
                        .strokeBorder(theme.border, lineWidth: 1)
                )
            }
            .buttonStyle(.plain)

            Button {
                Task { await store.refresh() }
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(theme.inkMuted)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 6)
                    .background(theme.surface, in: RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous)
                            .strokeBorder(theme.border, lineWidth: 1)
                    )
            }
            .buttonStyle(.plain)
        }
    }
}

// MARK: - Unified Room Tab (AVRemote-iOS anchor adapted across all 8 layouts)

struct RoomDeckView: View {
    @Environment(PanelPilotStore.self) private var store
    let theme: PPTheme
    let onOpenConnect: () -> Void
    @State private var barVolDrag: Int? = nil

    var body: some View {
        let spacing: CGFloat = theme.airyCards ? 10 : 8
        VStack(spacing: spacing) {
            // 1. Unified Chain Strip (Box → TV → Bar)
            RoomChainStrip(theme: theme, onTap: onOpenConnect)

            // 2. Compact HDR & Modes Strip (Samsung TV HDR + optional Streaming Box HDR output modes)
            roomHdrModesCard

            // 3. Movie Mode one-tap wide action button (gold accent, exact AVRemote-iOS feel)
            Button {
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                store.movieMode()
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "film.fill")
                        .font(.system(size: 14, weight: .semibold))
                    Text(theme.uppercaseLabels ? "MOVIE MODE" : "Movie mode")
                        .font(theme.titleFont(14, weight: .semibold))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 11)
                .background(theme.accentSecondary, in: RoundedRectangle(cornerRadius: theme.keyRadius, style: .continuous))
                .foregroundStyle(.black)
            }
            .buttonStyle(.plain)

            // 3. Soundbar Quick Card (lavender accent, live slider + ±1/±5 + inputs + Fix cutout)
            if store.enableSoundbar {
                roomSoundbarCard
            }

            // 4. Streaming Box Quick Card (amber accent, circular transport + Home/Back + PCM FX)
            if store.enableStreamBox {
                roomStreamBoxCard
            }

            // 5. TV Quick Card (sky blue accent, HDMI 1-4 + quick Picture/Game/HDR strip)
            roomTvCard

            // 5a. Personal AVOC Bridge & Root Quick Controls (stripped when enablePersonalRoot = false)
            if enablePersonalRoot {
                roomBridgeRootCard
            }

            // 5b. Modular Room Heat Card (off by default for public/TV-only; toggleable in Quick Setup)
            if store.enableRoomHeat {
                roomHeatCard
            }

            // 6. Quick Modular Room Preset Switcher (TV Only / TV + Bar / Full Room)
            HStack(spacing: 6) {
                ForEach(QuickSetupPreset.allCases) { preset in
                    PillKey(theme: theme, title: preset.label, active: store.activePreset == preset, compact: true) {
                        store.applyQuickPreset(preset)
                    }
                }
            }
        }
    }

    private var roomHdrModesCard: some View {
        let s = store.status
        let c = store.streamBox
        return PanelCard(
            theme: theme,
            title: "HDR & Modes",
            subtitle: store.enableStreamBox ? c.hdrHandshakeSummary(tvHdrLabel: s.hdrLabel, tvOk: s.ok, hubConnected: store.canControlHub) : "Samsung TV HDR & Peak Controls",
            icon: "sun.max.fill",
            accentOverride: theme.accentSecondary,
            trailing: s.ok ? s.hdrLabel : "STBY",
            trailingColor: s.isHdrActive ? theme.accentSecondary : theme.green
        ) {
            VStack(spacing: 6) {
                // Streaming Box HDR Output Flag (Box sets HDMI flag -> Samsung TV switches automatically)
                if store.enableStreamBox {
                    HStack(spacing: 5) {
                        Text("BOX HDR")
                            .font(theme.titleFont(9.5, weight: .bold))
                            .foregroundStyle(theme.boxAccent)
                            .frame(width: 52, alignment: .leading)
                        ForEach([("SDR", "off"), ("HLG", "hlg"), ("PQ", "hdr")], id: \.1) { name, m in
                            PillKey(theme: theme, title: name, active: c.boostMode == m, enabled: store.canControlHub, compact: true, accentOverride: theme.boxAccent) {
                                store.boxSetBoost(m)
                            }
                        }
                    }
                }
                // Samsung TV Peak Brightness
                HStack(spacing: 5) {
                    Text("TV PEAK")
                        .font(theme.titleFont(9.5, weight: .bold))
                        .foregroundStyle(theme.accent)
                        .frame(width: 52, alignment: .leading)
                    ForEach([("Off", 0), ("Med", 1), ("High", 2)], id: \.1) { name, v in
                        PillKey(theme: theme, title: name, active: s.peakBrightness == v, enabled: store.canWrite, compact: true, accentOverride: theme.accent) {
                            store.setAvoc(label: "Peak Brightness", optName: name, method: "SetPeakBrightness", args: [v, 0]) { $0.peakBrightness = v }
                        }
                    }
                }
                // Samsung TV Game Mode HDR10+ Gaming & HGiG
                HStack(spacing: 5) {
                    Text("GAME")
                        .font(theme.titleFont(9.5, weight: .bold))
                        .foregroundStyle(theme.accent)
                        .frame(width: 52, alignment: .leading)
                    ForEach([("Off", 0), ("Basic", 1), ("Adv", 2)], id: \.1) { name, v in
                        PillKey(theme: theme, title: name, active: s.hdr10PlusGaming == v, enabled: store.canWrite, compact: true, accentOverride: theme.accent) {
                            store.setAvoc(label: "HDR10+ Gaming", optName: name, method: "SetHdr10PlusGaming", args: [v]) { $0.hdr10PlusGaming = v }
                        }
                    }
                    PillKey(theme: theme, title: "HGiG", active: s.hgigMode == 1, enabled: store.canWrite, compact: true, accentOverride: theme.accent) {
                        let next = s.hgigMode == 1 ? 0 : 1
                        store.setAvoc(label: "HGiG", optName: next == 1 ? "On" : "Off", method: "SetHgigMode", args: [0, next]) { $0.hgigMode = next }
                    }
                }
            }
        }
    }

    private var roomSoundbarCard: some View {
        let b = store.soundbar
        let maxV = max(10, b.maxVolume)
        let shownVol = barVolDrag ?? b.volume
        let sub = b.on ? "\(b.inputLabel) · \(b.soundField.capitalized)" : "Standby"

        return PanelCard(
            theme: theme,
            title: b.name,
            subtitle: sub,
            icon: "hifispeaker.fill",
            accentOverride: theme.barAccent,
            trailingView: AnyView(
                RoundKey(theme: theme, icon: "power", size: 38, accent: theme.barAccent, filled: b.on, enabled: store.canControlHub) {
                    store.barTogglePower()
                }
            )
        ) {
            VStack(spacing: 8) {
                // Mute circle + instant tap-to-jump Volume Bar + bold monospaced number
                HStack(spacing: 10) {
                    RoundKey(
                        theme: theme,
                        icon: b.muted ? "speaker.slash.fill" : "speaker.wave.2.fill",
                        size: 38,
                        accent: b.muted ? theme.red : theme.barAccent,
                        filled: b.muted,
                        enabled: store.canControlHub && b.on
                    ) {
                        store.barToggleMute()
                    }

                    TapJumpVolumeBar(
                        value: b.volume,
                        maxValue: maxV,
                        accent: theme.barAccent,
                        trackBg: theme.keyIdle,
                        enabled: store.canControlHub && b.on,
                        onLiveChange: { barVolDrag = $0 },
                        onCommit: { store.barSetVolume($0) }
                    )

                    Text("\(shownVol)")
                        .font(theme.numFont(18, weight: .bold))
                        .foregroundStyle(theme.ink)
                        .frame(width: 34, alignment: .trailing)
                }

                // -5 / -1 / +1 / +5 steppers
                HStack(spacing: 6) {
                    ForEach([-5, -1, 1, 5], id: \.self) { delta in
                        PillKey(
                            theme: theme,
                            title: delta > 0 ? "+\(delta)" : "\(delta)",
                            enabled: store.canControlHub && b.on,
                            compact: true,
                            accentOverride: theme.barAccent
                        ) {
                            store.barStepVolume(delta)
                        }
                    }
                }

                // Input chips + Fix cutout
                HStack(spacing: 5) {
                    ForEach(Array(b.inputs.prefix(4)), id: \.self) { inp in
                        let label: String = switch inp.lowercased() {
                        case "tv", "earc", "extinput:tv": "eARC"
                        case "hdmi1", "extinput:hdmi?port=1": "HDMI 1"
                        case "hdmi2", "extinput:hdmi?port=2": "HDMI 2"
                        case "bt", "bluetooth", "extinput:btaudio": "BT"
                        default: inp.uppercased()
                        }
                        PillKey(
                            theme: theme,
                            title: label,
                            active: b.input.lowercased() == inp.lowercased(),
                            enabled: store.canControlHub && b.on,
                            compact: true,
                            accentOverride: theme.barAccent
                        ) {
                            store.barSelectInput(inp)
                        }
                    }
                    PillKey(
                        theme: theme,
                        title: "Fix",
                        enabled: store.canControlHub && b.on,
                        compact: true,
                        accentOverride: theme.barAccent
                    ) {
                        store.barFixCutout()
                    }
                }
            }
        }
    }

    private var roomStreamBoxCard: some View {
        let c = store.streamBox
        let subParts = [c.awake ? (c.topApp.isEmpty ? "Awake" : c.topApp) : "Asleep", c.awake ? c.mediaState : ""].filter { !$0.isEmpty }
        let sub = subParts.joined(separator: " · ")

        return PanelCard(
            theme: theme,
            title: c.mediaTitle.isEmpty ? c.name : c.mediaTitle,
            subtitle: sub,
            icon: "cube.fill",
            accentOverride: theme.boxAccent,
            trailingView: AnyView(
                RoundKey(theme: theme, icon: "power", size: 38, accent: theme.boxAccent, filled: c.awake, enabled: store.canControlHub) {
                    store.boxTogglePower()
                }
            )
        ) {
            VStack(spacing: 8) {
                HStack(spacing: 18) {
                    Spacer()
                    RoundKey(theme: theme, icon: "backward.fill", size: 46, accent: theme.boxAccent, enabled: store.canControlHub && c.awake) {
                        store.boxKey("rewind", label: "Rewind")
                    }
                    RoundKey(theme: theme, icon: "playpause.fill", size: 54, accent: theme.boxAccent, filled: true, enabled: store.canControlHub && c.awake) {
                        store.boxKey("play_pause", label: "Play/Pause")
                    }
                    RoundKey(theme: theme, icon: "forward.fill", size: 46, accent: theme.boxAccent, enabled: store.canControlHub && c.awake) {
                        store.boxKey("fast_forward", label: "Fast Forward")
                    }
                    Spacer()
                }
                HStack(spacing: 6) {
                    PillKey(theme: theme, title: "Back", enabled: store.canControlHub && c.awake, compact: true, accentOverride: theme.boxAccent) {
                        store.boxKey("back", label: "Back")
                    }
                    PillKey(theme: theme, title: "Home", enabled: store.canControlHub && c.awake, compact: true, accentOverride: theme.boxAccent) {
                        store.boxKey("home", label: "Home")
                    }
                    PillKey(theme: theme, title: "Menu", enabled: store.canControlHub && c.awake, compact: true, accentOverride: theme.boxAccent) {
                        store.boxKey("menu", label: "Menu")
                    }
                    if c.pcmfxInstalled {
                        PillKey(theme: theme, title: "PCM FX", active: c.pcmfxEnabled, enabled: store.canControlHub, compact: true, accentOverride: theme.boxAccent) {
                            store.boxSetPcmfx(!c.pcmfxEnabled)
                        }
                    }
                }
            }
        }
    }

    private var roomHeatCard: some View {
        let h = store.roomHeat
        let warmAccent = Color(red: 1.0, green: 0.42, blue: 0.21)
        let badge = h.isOn ? (h.level == "freezing" ? "MAX" : "COZY") : "OFF"
        return PanelCard(
            theme: theme,
            title: "Room Heat",
            subtitle: h.summary,
            icon: "flame.fill",
            accentOverride: warmAccent,
            trailing: badge,
            trailingColor: h.isOn ? warmAccent : theme.inkMuted
        ) {
            HStack(spacing: 6) {
                PillKey(theme: theme, title: "Off", active: !h.isOn, enabled: store.canControlHub, compact: true, accentOverride: warmAccent) {
                    store.heatSet(action: "off", label: "Room Heat: Cooling down")
                }
                PillKey(theme: theme, title: "Cozy", active: h.isOn && h.level != "freezing", enabled: store.canControlHub, compact: true, accentOverride: warmAccent) {
                    store.heatSet(action: "on", level: "cozy", label: "Room Heat: Cozy")
                }
                PillKey(theme: theme, title: "Max", active: h.isOn && h.level == "freezing", enabled: store.canControlHub, compact: true, accentOverride: warmAccent) {
                    store.heatSet(action: "on", level: "freezing", label: "Room Heat: Max")
                }
                PillKey(theme: theme, title: "Stop", enabled: store.canControlHub && h.isOn, compact: true, accentOverride: theme.red) {
                    store.heatSet(action: "stop", label: "Room Heat: Stopped")
                }
            }
        }
    }

    private var roomTvCard: some View {
        let s = store.status
        let t = store.telemetry
        let hrs = t.panelHours.map { "\(Int($0.rounded()))h" } ?? "--"
        let sub = store.isAwake
            ? "\(s.shortModeLabel) · \(s.hdrLabel) · \(store.source.uppercased()) · \(hrs)"
            : "Standby · \(hrs)"

        return PanelCard(
            theme: theme,
            title: store.tvModel.isEmpty ? "Samsung TV" : store.tvModel,
            subtitle: sub,
            icon: "tv.fill",
            accentOverride: theme.accent,
            trailingView: AnyView(
                RoundKey(theme: theme, icon: "power", size: 38, accent: theme.accent, filled: store.isAwake) {
                    if store.isAwake { store.powerOff() } else { store.powerOn() }
                }
            )
        ) {
            VStack(spacing: 7) {
                // HDMI 1-4 row
                HStack(spacing: 6) {
                    ForEach(["hdmi1", "hdmi2", "hdmi3", "hdmi4"], id: \.self) { src in
                        PillKey(theme: theme, title: src.uppercased(), active: store.source == src, enabled: true, compact: true, accentOverride: theme.accent) {
                            store.selectSource(src)
                        }
                    }
                }
                // Quick Picture + Game Mode row right inside Room
                HStack(spacing: 6) {
                    PillKey(theme: theme, title: "Game", active: s.gameMode == 1, enabled: store.canWrite, compact: true, accentOverride: theme.accent) {
                        let next = s.gameMode == 1 ? 0 : 1
                        store.setAvoc(label: "Game Mode", optName: next == 1 ? "On" : "Off", method: "SetGameMode", args: [0, next]) { $0.gameMode = next }
                    }
                    PillKey(theme: theme, title: "Movie", active: s.pictureMode == 65538, enabled: store.canWrite, compact: true, accentOverride: theme.accent) {
                        store.setAvoc(label: "Picture Mode", optName: "Movie", method: "SetPictureMode", args: [65538, 0]) { $0.pictureMode = 65538 }
                    }
                    PillKey(theme: theme, title: "FMM", active: s.pictureMode == 655360 || s.pictureMode == 655361, enabled: store.canWrite, compact: true, accentOverride: theme.accent) {
                        store.setAvoc(label: "Picture Mode", optName: "FMM", method: "SetPictureMode", args: [655360, 0]) { $0.pictureMode = 655360 }
                    }
                    PillKey(theme: theme, title: "HGiG", active: s.hgigMode == 1, enabled: store.canWrite, compact: true, accentOverride: theme.accent) {
                        let next = s.hgigMode == 1 ? 0 : 1
                        store.setAvoc(label: "HGiG", optName: next == 1 ? "On" : "Off", method: "SetHgigMode", args: [0, next]) { $0.hgigMode = next }
                    }
                }
            }
        }
    }

    private var roomBridgeRootCard: some View {
        let hr = store.hubRoot
        let isDemo = store.mode == .demo
        let rootOk = isDemo || hr.hubRootOk == true
        let bridgeOk = isDemo || hr.bridgeLive
        let badge = hr.summaryBadge(hubLinked: store.hubLinked, isDemo: isDemo)
        let badgeColor: Color = (rootOk && bridgeOk) ? theme.green : ((bridgeOk || rootOk) ? theme.accentSecondary : theme.red)

        return PanelCard(
            theme: theme,
            title: "Bridge & Root (:47812)",
            icon: "bolt.shield.fill",
            accentOverride: badgeColor,
            trailing: badge,
            trailingColor: badgeColor
        ) {
            HStack(spacing: 6) {
                PillKey(
                    theme: theme,
                    title: store.wakingBridge ? "Waking..." : "Wake :47812",
                    active: !bridgeOk && store.canControlHub && !store.wakingBridge,
                    enabled: store.canControlHub && !store.wakingBridge,
                    compact: true,
                    accentOverride: bridgeOk ? theme.green : theme.accentSecondary
                ) {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    store.wakeBridge()
                }
                PillKey(
                    theme: theme,
                    title: store.acquiringRoot ? "Rooting..." : "Re-Root TV",
                    active: hr.hubRootOk == false && store.canControlHub && !store.acquiringRoot,
                    enabled: store.canControlHub && !store.acquiringRoot,
                    compact: true,
                    accentOverride: rootOk ? theme.accent : theme.red
                ) {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    store.reacquireRoot()
                }
            }
        }
    }
}

private struct RoomChainStrip: View {
    @Environment(PanelPilotStore.self) private var store
    let theme: PPTheme
    let onTap: () -> Void

    var body: some View {
        let t = store.telemetry
        let s = store.status
        let hrsText = t.panelHours.map { "\(Int($0.rounded()))h" } ?? "--"
        let tempText = t.socTempC.map { "\(Int($0.rounded()))°C" } ?? "--"

        VStack(spacing: 6) {
            HStack(spacing: 0) {
                if store.enableStreamBox {
                    node(
                        name: "Box",
                        icon: "cube.fill",
                        accent: theme.boxAccent,
                        ok: store.streamBox.ok,
                        top: store.streamBox.awake ? (store.streamBox.hdrMode.isEmpty ? "Awake" : store.streamBox.hdrMode) : "Asleep",
                        bottom: store.streamBox.topApp.isEmpty ? "Standby" : store.streamBox.topApp
                    )
                    arrow
                }
                node(
                    name: "TV",
                    icon: "tv.fill",
                    accent: theme.accent,
                    ok: store.mode == .demo || store.mode == .live,
                    top: store.isAwake ? (s.ok ? s.shortModeLabel : "On") : "Standby",
                    bottom: store.source.uppercased()
                )
                if store.enableSoundbar {
                    arrow
                    node(
                        name: "Bar",
                        icon: "hifispeaker.fill",
                        accent: theme.barAccent,
                        ok: store.soundbar.ok,
                        top: store.soundbar.on ? store.soundbar.inputLabel : "Off",
                        bottom: store.soundbar.on ? (store.soundbar.muted ? "Muted" : "Vol \(store.soundbar.volume)") : ""
                    )
                }
            }
            Text("\(store.islandValue(for: store.islandLeft)) · \(store.islandValue(for: store.islandRight))")
                .font(theme.numFont(10, weight: .medium))
                .foregroundStyle(theme.inkMuted)
        }
        .padding(.vertical, 11)
        .padding(.horizontal, 8)
        .background(theme.surface, in: RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous).strokeBorder(theme.border, lineWidth: 1))
        .onTapGesture { onTap() }
    }

    private var arrow: some View {
        Image(systemName: "arrow.right")
            .font(.system(size: 11, weight: .bold))
            .foregroundStyle(theme.inkMuted.opacity(0.65))
    }

    private func node(name: String, icon: String, accent: Color, ok: Bool, top: String, bottom: String) -> some View {
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(accent)
                Text(theme.formatLabel(name))
                    .font(theme.titleFont(11, weight: .semibold))
                    .foregroundStyle(theme.inkMuted)
                Circle()
                    .fill(ok ? theme.green : theme.red)
                    .frame(width: 6, height: 6)
            }
            Text(top)
                .font(theme.titleFont(13, weight: .bold))
                .foregroundStyle(theme.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Text(bottom)
                .font(theme.numFont(11, weight: .medium))
                .foregroundStyle(theme.inkMuted)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity)
    }
}

// MARK: - Picture / Game Bar Control Tab

struct ControlDeckView: View {
    @Environment(PanelPilotStore.self) private var store
    let theme: PPTheme

    var body: some View {
        let t = store.telemetry
        let s = store.status
        let badHealth = (t.pmicErrors ?? 0) > 0 || (t.micomErrors ?? 0) >= 5 || t.shortCompPass == false || t.longCompPass == false
        let hrsText = t.panelHours.map { "\(Int($0.rounded()))h" } ?? "--"
        let prText = (t.shortComps != nil || t.longComps != nil) ? "\(t.shortComps.map(String.init) ?? "-") / \(t.longComps.map(String.init) ?? "-")" : "--"
        let tempText = t.socTempC.map { "\(Int($0.rounded()))°C" } ?? "--"
        let statusText = (!store.isAwake || !t.ok) ? "STBY" : (badHealth ? "WARN" : "CLEAR")
        let statusColor = (!store.isAwake || !t.ok || badHealth) ? theme.red : theme.green
        let spacing: CGFloat = theme.airyCards ? 9 : 7

        VStack(spacing: spacing) {
            // 1. Instrument / Signal HUD
            if theme.compactHud {
                HStack {
                    HStack(spacing: 6) {
                        SignalPill(theme: theme, text: (store.isAwake && s.ok) ? s.hdrLabel : "STBY", accent: (store.isAwake && s.isHdrActive) ? theme.accentSecondary : theme.green)
                        SignalPill(theme: theme, text: (store.isAwake && s.ok) ? s.shortModeLabel : (store.tvModel.isEmpty ? "OLED" : store.tvModel), accent: theme.ink)
                    }
                    Spacer()
                    Text("\(hrsText) · \(tempText) · \(statusText)")
                        .font(theme.numFont(11, weight: .semibold))
                        .foregroundStyle(statusColor)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(theme.surface, in: RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous).strokeBorder(theme.border, lineWidth: 1))
            } else if theme.heroHoursHud {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .firstTextBaseline) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(theme.formatLabel("Panel Hours"))
                                .font(theme.titleFont(10, weight: .semibold))
                                .foregroundStyle(theme.inkMuted)
                                .tracking(theme.uppercaseLabels ? 1.0 : 0)
                            Text(hrsText)
                                .font(theme.numFont(30, weight: .bold))
                                .foregroundStyle(theme.ink)
                        }
                        Spacer()
                        VStack(alignment: .trailing, spacing: 3) {
                            SignalPill(theme: theme, text: statusText, accent: statusColor)
                            Text("PR \(prText) · \(tempText)")
                                .font(theme.numFont(11, weight: .semibold))
                                .foregroundStyle(theme.inkMuted)
                        }
                    }
                    signalBarRow(s: s)
                }
                .padding(13)
                .background(theme.surface, in: RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous).strokeBorder(theme.border, lineWidth: 1))
            } else {
                HStack(spacing: 0) {
                    metric("PANEL HRS", hrsText, theme.ink)
                    divider
                    metric("PR S/L", prText, theme.ink)
                    divider
                    metric("SOC", tempText, theme.ink)
                    divider
                    metric("HEALTH", statusText, statusColor)
                }
                .padding(.vertical, 8)
                .padding(.horizontal, 8)
                .background(theme.surface, in: RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous).strokeBorder(theme.border, lineWidth: 1))

                signalBarRow(s: s)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(theme.surface, in: RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous).strokeBorder(theme.border, lineWidth: 1))
            }

            // 2. Power Rocker
            PowerRocker(theme: theme, isAwake: store.isAwake, onPowerOn: { store.powerOn() }, onPowerOff: { store.powerOff() })

            // 3. HDMI 1-4 Input Switcher
            HStack(spacing: 6) {
                ForEach(["hdmi1", "hdmi2", "hdmi3", "hdmi4"], id: \.self) { src in
                    PillKey(theme: theme, title: src.uppercased(), active: store.source == src, enabled: true, compact: true) {
                        store.selectSource(src)
                    }
                }
            }

            // 4. Game Mode
            PanelCard(theme: theme, title: "Game Mode", icon: "gamecontroller.fill") {
                HStack(spacing: 6) {
                    ForEach([("Off", 0), ("On", 1), ("Auto", 2)], id: \.1) { name, v in
                        PillKey(theme: theme, title: name, active: s.gameMode == v, enabled: store.canWrite) {
                            store.setAvoc(label: "Game Mode", optName: name, method: "SetGameMode", args: [0, v]) { $0.gameMode = v }
                        }
                    }
                }
            }

            // 5. HDR10+ Gaming
            PanelCard(theme: theme, title: "HDR10+ Gaming", icon: "sun.max.fill") {
                HStack(spacing: 6) {
                    ForEach([("Off", 0), ("Basic", 1), ("Adv", 2)], id: \.1) { name, v in
                        PillKey(theme: theme, title: name, active: s.hdr10PlusGaming == v, enabled: store.canWrite) {
                            store.setAvoc(label: "HDR10+ Gaming", optName: name, method: "SetHdr10PlusGaming", args: [v]) { $0.hdr10PlusGaming = v }
                        }
                    }
                }
            }

            // 6. HGiG + HDMI Black Split
            HStack(spacing: 8) {
                PanelCard(theme: theme, title: "HGiG") {
                    HStack(spacing: 5) {
                        ForEach([("Off", 0), ("On", 1)], id: \.1) { name, v in
                            PillKey(theme: theme, title: name, active: s.hgigMode == v, enabled: store.canWrite) {
                                store.setAvoc(label: "HGiG", optName: name, method: "SetHgigMode", args: [0, v]) { $0.hgigMode = v }
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity)

                PanelCard(theme: theme, title: "HDMI Black") {
                    HStack(spacing: 5) {
                        ForEach([("Norm", 0), ("Low", 1), ("Auto", 2)], id: \.1) { name, v in
                            PillKey(theme: theme, title: name, active: s.hdmiBlackLevel == v, enabled: store.canWrite, compact: true) {
                                store.setAvoc(label: "HDMI Black", optName: name, method: "SetHdmiBlackLevel", args: [v, 1]) { $0.hdmiBlackLevel = v }
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity)
            }

            // 7. Peak Brightness
            PanelCard(theme: theme, title: "Peak Brightness", icon: "sparkles") {
                HStack(spacing: 6) {
                    ForEach([("Off", 0), ("Med", 1), ("High", 2)], id: \.1) { name, v in
                        PillKey(theme: theme, title: name, active: s.peakBrightness == v, enabled: store.canWrite) {
                            store.setAvoc(label: "Peak Brightness", optName: name, method: "SetPeakBrightness", args: [v, 0]) { $0.peakBrightness = v }
                        }
                    }
                }
            }

            // 8. Picture Mode
            PanelCard(theme: theme, title: "Picture Mode", icon: "sparkles.tv.fill", trailing: s.shortModeLabel == "--" ? nil : s.shortModeLabel, trailingColor: theme.accent) {
                HStack(spacing: 5) {
                    ForEach([("Game", 65547), ("Movie", 65538), ("FMM", 655360), ("Std", 65537), ("Nat", 65542)], id: \.1) { name, v in
                        let active = s.pictureMode == v || (v == 655360 && s.pictureMode == 655361)
                        PillKey(theme: theme, title: name, active: active, enabled: store.canWrite, compact: true) {
                            store.setAvoc(label: "Picture Mode", optName: name, method: "SetPictureMode", args: [v, 0]) { $0.pictureMode = v }
                        }
                    }
                }
            }

            // 9. OLED Screensaver
            let workOn = t.screensaverMode == "work"
            let rem = t.screensaverWorkRemainingSec ?? 0
            let badge = (workOn && rem > 0) ? String(format: "HOLD %d:%02d", rem / 60, rem % 60) : (workOn ? "WORK ON" : "NORMAL")
            PanelCard(theme: theme, title: "OLED Screensaver", icon: "moon.stars.fill", trailing: badge, trailingColor: workOn ? theme.accent : theme.inkMuted) {
                HStack(spacing: 6) {
                    PillKey(theme: theme, title: "Normal", active: !workOn, enabled: store.canWrite) { store.setScreensaver(work: false) }
                    PillKey(theme: theme, title: "Hold 2m", active: workOn && rem > 0 && rem <= 120, enabled: store.canWrite) { store.setScreensaver(work: true, minutes: 2) }
                    PillKey(theme: theme, title: "Hold 20m", active: workOn && rem > 120, enabled: store.canWrite) { store.setScreensaver(work: true, minutes: 20) }
                }
            }

            // 10. Quick Thumb Bar (Mono & Midnight layouts)
            if theme.quickThumbBar {
                let remoteReady = store.mode == .demo || !store.tvIp.isEmpty || store.canControlHub
                PanelCard(theme: theme, title: "Quick Thumb Remote", icon: "hand.tap.fill") {
                    HStack(spacing: 6) {
                        PillKey(theme: theme, title: "Back", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_RETURN", label: "Back") }
                        PillKey(theme: theme, title: "Home", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_HOME", label: "Home") }
                        PillKey(theme: theme, title: "Vol −", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_VOLDOWN", label: "Vol −") }
                        PillKey(theme: theme, title: "Mute", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_MUTE", label: "Mute") }
                        PillKey(theme: theme, title: "Vol +", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_VOLUP", label: "Vol +") }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func signalBarRow(s: AvocStatus) -> some View {
        HStack(spacing: 6) {
            if !store.isAwake || !s.ok {
                Text(store.tvModel.isEmpty ? "Signal: Standby / No Input" : "\(store.tvModel) · Standby")
                    .font(theme.titleFont(11, weight: .medium))
                    .foregroundStyle(theme.inkMuted)
            } else {
                SignalPill(theme: theme, text: s.hdrLabel, accent: s.isHdrActive ? theme.accentSecondary : theme.green)
                SignalPill(theme: theme, text: s.shortModeLabel, accent: theme.ink)
                if s.pcMode == 1 || s.hdmiDeviceType == 17 { SignalPill(theme: theme, text: "PC", accent: theme.green) }
                if s.lowInputLag == 1 { SignalPill(theme: theme, text: "LOW LAG", accent: theme.green) }
            }
            Spacer(minLength: 0)
            if store.isAwake && s.ok, let b = s.brightness, let c = s.contrast {
                Text("B\(b) C\(c)")
                    .font(theme.numFont(10, weight: .medium))
                    .foregroundStyle(theme.inkMuted)
            }
        }
    }

    private func metric(_ label: String, _ value: String, _ color: Color) -> some View {
        VStack(spacing: 2) {
            Text(value).font(theme.numFont(15, weight: .bold)).foregroundStyle(color).lineLimit(1)
            Text(label).font(theme.titleFont(9, weight: .medium)).foregroundStyle(theme.inkMuted)
        }
        .frame(maxWidth: .infinity)
    }

    private var divider: some View {
        Rectangle().fill(theme.border).frame(width: 1, height: 26)
    }
}

// MARK: - Remote Tab

struct RemoteDeckView: View {
    @Environment(PanelPilotStore.self) private var store
    let theme: PPTheme
    let onOpenConnect: () -> Void

    var body: some View {
        let remoteReady = store.mode == .demo || !store.tvIp.isEmpty || store.canControlHub
        let statusTag: String = {
            if store.mode == .demo { return "DEMO" }
            if store.wsPairing { return "PRESS ALLOW ON TV..." }
            if !store.wsToken.isEmpty { return "PAIRED · 60S" }
            if store.canControlHub { return "HUB PAIRED" }
            return "TAP PAIR ONCE"
        }()

        VStack(spacing: theme.airyCards ? 10 : 8) {
            PanelCard(
                theme: theme,
                title: "Samsung Remote",
                icon: "antenna.radiowaves.left.and.right",
                trailing: statusTag,
                trailingColor: (store.wsToken.isEmpty && !store.canControlHub && store.mode != .demo) || store.wsPairing ? theme.accent : theme.green
            ) {
                HStack(spacing: 6) {
                    PowerRocker(theme: theme, isAwake: store.isAwake, onPowerOn: { store.powerOn() }, onPowerOff: { store.powerOff() })
                    if store.mode != .demo && store.wsToken.isEmpty && !store.canControlHub {
                        PillKey(theme: theme, title: store.wsPairing ? "Wait..." : "Pair", active: true, enabled: !store.wsPairing) {
                            if store.tvIp.isEmpty { onOpenConnect() } else { store.pairSamsungRemote() }
                        }
                        .frame(width: 74)
                    }
                }
            }

            PanelCard(theme: theme, title: "Menus & Dev Mode", icon: "gearshape.fill") {
                VStack(spacing: 6) {
                    HStack(spacing: 6) {
                        PillKey(theme: theme, title: "Settings", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_MENU", label: "Settings") }
                        PillKey(theme: theme, title: "Apps", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_CONTENTS", label: "Apps") }
                        PillKey(theme: theme, title: "Tools", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_TOOLS", label: "Tools") }
                        PillKey(theme: theme, title: "Info", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_INFO", label: "Info") }
                    }
                    PillKey(
                        theme: theme,
                        title: store.wsPairing ? "Allow on TV..." : "Dev Mode 12345 (App Settings)",
                        enabled: remoteReady && !store.wsPairing,
                        compact: true
                    ) {
                        if store.tvIp.isEmpty && !store.canControlHub && store.mode != .demo { onOpenConnect() }
                        else { store.openTvDevMode() }
                    }
                }
            }

            PanelCard(theme: theme, title: "Volume & Playback", icon: "speaker.wave.2.fill") {
                VStack(spacing: 6) {
                    HStack(spacing: 6) {
                        PillKey(theme: theme, title: "Vol −", enabled: remoteReady) { store.sendRemoteKey("KEY_VOLDOWN", label: "Vol −") }
                        PillKey(theme: theme, title: "Mute", enabled: remoteReady) { store.sendRemoteKey("KEY_MUTE", label: "Mute") }
                        PillKey(theme: theme, title: "Vol +", enabled: remoteReady) { store.sendRemoteKey("KEY_VOLUP", label: "Vol +") }
                    }
                    HStack(spacing: 6) {
                        PillKey(theme: theme, title: "◄◄", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_REWIND", label: "Rewind") }
                        PillKey(theme: theme, title: "▶", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_PLAY", label: "Play") }
                        PillKey(theme: theme, title: "❚❚", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_PAUSE", label: "Pause") }
                        PillKey(theme: theme, title: "►►", enabled: remoteReady, compact: true) { store.sendRemoteKey("KEY_FF", label: "Fast Forward") }
                    }
                }
            }

            PanelCard(theme: theme, title: "Navigation", icon: "dpad.fill") {
                VStack(spacing: 8) {
                    HStack(spacing: 6) {
                        PillKey(theme: theme, title: "Back", enabled: remoteReady) { store.sendRemoteKey("KEY_RETURN", label: "Back") }
                        PillKey(theme: theme, title: "Home", enabled: remoteReady) { store.sendRemoteKey("KEY_HOME", label: "Home") }
                        PillKey(theme: theme, title: "Exit", enabled: remoteReady) { store.sendRemoteKey("KEY_EXIT", label: "Exit") }
                        PillKey(theme: theme, title: "Source", enabled: remoteReady) { store.sendRemoteKey("KEY_SOURCE", label: "Source") }
                    }
                    VStack(spacing: 6) {
                        HStack(spacing: 8) {
                            Spacer().frame(maxWidth: .infinity)
                            RemotePadButton(theme: theme, icon: "chevron.up", enabled: remoteReady) { store.sendRemoteKey("KEY_UP", label: "Up") }
                            Spacer().frame(maxWidth: .infinity)
                        }
                        HStack(spacing: 8) {
                            RemotePadButton(theme: theme, icon: "chevron.left", enabled: remoteReady) { store.sendRemoteKey("KEY_LEFT", label: "Left") }
                            RemotePadButton(theme: theme, label: "OK", accent: true, enabled: remoteReady) { store.sendRemoteKey("KEY_ENTER", label: "OK") }
                            RemotePadButton(theme: theme, icon: "chevron.right", enabled: remoteReady) { store.sendRemoteKey("KEY_RIGHT", label: "Right") }
                        }
                        HStack(spacing: 8) {
                            Spacer().frame(maxWidth: .infinity)
                            RemotePadButton(theme: theme, icon: "chevron.down", enabled: remoteReady) { store.sendRemoteKey("KEY_DOWN", label: "Down") }
                            Spacer().frame(maxWidth: .infinity)
                        }
                    }
                }
            }
        }
    }

    private var roomBridgeRootCard: some View {
        let hr = store.hubRoot
        let isDemo = store.mode == .demo
        let rootOk = isDemo || hr.hubRootOk == true
        let bridgeOk = isDemo || hr.bridgeLive
        let badge = hr.summaryBadge(hubLinked: store.hubLinked, isDemo: isDemo)
        let badgeColor: Color = (rootOk && bridgeOk) ? theme.green : ((bridgeOk || rootOk) ? theme.accentSecondary : theme.red)

        return PanelCard(
            theme: theme,
            title: "Bridge & Root (:47812)",
            icon: "bolt.shield.fill",
            accentOverride: badgeColor,
            trailing: badge,
            trailingColor: badgeColor
        ) {
            HStack(spacing: 6) {
                PillKey(
                    theme: theme,
                    title: store.wakingBridge ? "Waking..." : "Wake :47812",
                    active: !bridgeOk && store.canControlHub && !store.wakingBridge,
                    enabled: store.canControlHub && !store.wakingBridge,
                    compact: true,
                    accentOverride: bridgeOk ? theme.green : theme.accentSecondary
                ) {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    store.wakeBridge()
                }
                PillKey(
                    theme: theme,
                    title: store.acquiringRoot ? "Rooting..." : "Re-Root TV",
                    active: hr.hubRootOk == false && store.canControlHub && !store.acquiringRoot,
                    enabled: store.canControlHub && !store.acquiringRoot,
                    compact: true,
                    accentOverride: rootOk ? theme.accent : theme.red
                ) {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    store.reacquireRoot()
                }
            }
        }
    }
}

// MARK: - Health & Hub Tab

struct HealthHubView: View {
    @Environment(PanelPilotStore.self) private var store
    let theme: PPTheme
    let onOpenConnect: () -> Void
    @State private var devIpInput: String = ""

    var body: some View {
        let t = store.telemetry
        let s = store.status

        VStack(spacing: theme.airyCards ? 10 : 9) {
            if enablePersonalRoot {
                let hr = store.hubRoot
                let isDemo = store.mode == .demo
                let rootOk = isDemo || hr.hubRootOk == true
                let bridgeOk = isDemo || hr.bridgeLive
                let badge = hr.summaryBadge(hubLinked: store.hubLinked, isDemo: isDemo)
                let badgeColor: Color = (rootOk && bridgeOk) ? theme.green : ((bridgeOk || rootOk) ? theme.accentSecondary : theme.red)

                PanelCard(
                    theme: theme,
                    title: "AVOC Bridge & Root Control",
                    icon: "bolt.shield.fill",
                    accentOverride: badgeColor,
                    trailing: badge,
                    trailingColor: badgeColor
                ) {
                    VStack(spacing: 8) {
                        VStack(spacing: 5) {
                            row("Direct Bridge (:47812)", isDemo ? "LIVE (DEMO)" : (hr.bridgeDirectOk ? "LIVE (\(store.health.app ?? "kdbus"))" : "STANDBY / LAN"))
                            row("Hub Root (/tv/status)", isDemo ? "LIVE (DEMO)" : (!store.hubLinked ? "HUB UNLINKED" : (hr.hubRootOk == true ? "LIVE" : (hr.hubRootOk == false ? "DOWN — TAP RE-ROOT" : "CHECKING..."))))
                            row("Hub Transport", isDemo ? "tv_http (:47812)" : (hr.hubTransport == "tv_http" ? "tv_http (:47812)" : (hr.hubTransport ?? (hr.hubTelemetryAvailable ? "tv_http (:47812)" : "--"))))
                            if let ms = hr.hubLatencyMs {
                                row("Hub Bridge Latency", "\(ms)ms")
                            }
                            row("Dev Mode / Host IP", "\(hr.devModeEnabled == true ? "ON" : (hr.devModeEnabled == false ? "OFF" : "--")) · \(t.devIp ?? "UNSET")")
                            if let err = hr.hubError, !err.isEmpty {
                                row("Last Hub Note", String(err.prefix(44)))
                            }
                        }

                        HStack(spacing: 6) {
                            PillKey(
                                theme: theme,
                                title: store.wakingBridge ? "Waking..." : "Wake Bridge (:47812)",
                                active: !bridgeOk && store.canControlHub && !store.wakingBridge,
                                enabled: store.canControlHub && !store.wakingBridge,
                                compact: true,
                                accentOverride: theme.accentSecondary
                            ) {
                                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                store.wakeBridge()
                            }
                            PillKey(
                                theme: theme,
                                title: store.acquiringRoot ? "Rooting..." : "Reacquire Root",
                                active: hr.hubRootOk == false && store.canControlHub && !store.acquiringRoot,
                                enabled: store.canControlHub && !store.acquiringRoot,
                                compact: true,
                                accentOverride: rootOk ? theme.accent : theme.red
                            ) {
                                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                store.reacquireRoot()
                            }
                        }

                        HStack(spacing: 6) {
                            PillKey(
                                theme: theme,
                                title: "Refresh Root",
                                enabled: store.canControlHub && !store.busy,
                                compact: true
                            ) {
                                store.refreshHubRoot(force: true)
                            }
                            PillKey(
                                theme: theme,
                                title: store.restartingTv ? "Rebooting..." : "Cold Restart TV",
                                enabled: store.canControlHub && !store.restartingTv,
                                compact: true,
                                accentOverride: theme.red
                            ) {
                                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                store.coldRestartTv()
                            }
                        }
                    }
                }
            }

            PanelCard(theme: theme, title: "On-Screen Signal (No-Root AVOC)", icon: "waveform.path.ecg", trailing: s.ok ? s.hdrLabel : "OFF", trailingColor: s.isHdrActive ? theme.accentSecondary : theme.green) {
                VStack(spacing: 5) {
                    row("TV Model / Power", "\(store.tvModel.isEmpty ? "Samsung Tizen" : store.tvModel) · \(store.tvPowerState.isEmpty ? store.mode.rawValue.uppercased() : store.tvPowerState)")
                    row("Signal / HDR", "\(s.hdrLabel) (status=\(s.hdrStatus.map(String.init) ?? "-"), type=\(s.hdrType.map(String.init) ?? "-"))")
                    row("Picture Mode", s.shortModeLabel)
                    row("PC / Input Signal+", "\((s.pcMode == 1 || s.hdmiDeviceType == 17) ? "PC 4:4:4" : "Video") · UHD+ \(s.uhdColorMode == 1 ? "ON" : "OFF")")
                    row("Low Lag / Game", "\(s.lowInputLag == 1 ? "LOW LAG" : "STD") · \(s.realGameMode == 1 ? "GAME ON" : "OFF")")
                    row("Color Space / Tone", "\(s.colorSpaceLabel) · \(s.colorToneLabel)")
                    row("Bright / Contr / Sharp", "\(s.brightness.map(String.init) ?? "-") / \(s.contrast.map(String.init) ?? "-") / \(s.sharpness.map(String.init) ?? "-")")
                    row("Gamma / DynCon / BlkEq", "\(s.gamma.map(String.init) ?? "-") / \(s.dynamicContrast.map(String.init) ?? "-") / \(s.dynamicBlackEq.map(String.init) ?? "-")")
                    row("Motion / Filmmaker Auto", "AMP \(s.autoMotionPlus.map(String.init) ?? "-") · SMC \(s.smcOnOff.map(String.init) ?? "-") · FMM \(s.filmmakerAuto.map(String.init) ?? "-")")
                }
            }

            PanelCard(theme: theme, title: "OLED Panel Diagnostics", icon: "display") {
                VStack(spacing: 5) {
                    row("Panel Hours", t.panelHours.map { "\(Int($0.rounded())) h" } ?? "--")
                    row("Last Long PR", t.longCompHoursSince.map { "\(Int($0.rounded())) h ago" } ?? "--")
                    if let m = t.shortCompMinSince { row("Last Short PR", "\(m) min ago") }
                    row("Long / Short PR", "\(t.longComps.map(String.init) ?? "-") / \(t.shortComps.map(String.init) ?? "-")")
                    row("Comp Result", t.shortCompPass.map { $0 ? "PASS" : "FAIL" } ?? "--")
                    row("PMIC / MICOM Err", "\(t.pmicErrors.map(String.init) ?? "-") / \(t.micomErrors.map(String.init) ?? "-")")
                    row("Screensaver Runs", t.screensaverCount.map(String.init) ?? "-")
                    row("SoC Temp", t.socTempC.map { "\(Int($0.rounded())) °C" } ?? "--")
                    if let cpu = t.cpuPct { row("CPU Load", "\(Int(cpu.rounded()))%") }
                    if let ru = t.ramUsedMiB, let rt = t.ramTotalMiB { row("RAM Used", "\(ru) / \(rt) MiB") }
                }
            }

            PanelCard(
                theme: theme,
                title: "Smart Hub Tidy",
                icon: "sparkles.rectangle.stack",
                trailing: store.mode == .demo ? "\(store.smartHubTiles) TILES" : (store.smartHubBackupJson != nil ? "BACKUP READY" : "SAFE"),
                trailingColor: theme.green
            ) {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Prunes TV Plus & uninstalled web stubs while keeping HDMI inputs. Saves JSON backup first.")
                        .font(theme.titleFont(11, weight: .regular))
                        .foregroundStyle(theme.inkMuted)
                    HStack(spacing: 8) {
                        PillKey(theme: theme, title: "Backup & Tidy", active: true, enabled: store.canWrite && !store.busy) { store.tidySmartHub() }
                        PillKey(theme: theme, title: "Restore", enabled: store.canWrite && !store.busy) { store.restoreSmartHub() }
                    }
                }
            }

            PanelCard(theme: theme, title: "Developer Mode IP", icon: "terminal.fill", trailing: t.devIp ?? "UNSET") {
                let devIpWritable = store.canWrite || (enablePersonalRoot && store.hubLinked)
                VStack(spacing: 8) {
                    if enablePersonalRoot {
                        HStack(spacing: 6) {
                            ForEach(devModeIpPresets) { preset in
                                let selected = t.devIp?.trimmingCharacters(in: .whitespacesAndNewlines) == preset.ip
                                PillKey(theme: theme, title: preset.shortLabel, active: selected, enabled: devIpWritable, compact: true) {
                                    devIpInput = preset.ip
                                    store.setDevIp(preset.ip)
                                }
                            }
                        }
                    }
                    TextField("192.168.x.x or 127.0.0.1", text: $devIpInput)
                        .font(theme.numFont(13, weight: .regular))
                        .padding(10)
                        .background(theme.keyIdle, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .foregroundStyle(theme.ink)
                        .keyboardType(.decimalPad)
                    HStack(spacing: 8) {
                        PillKey(theme: theme, title: "Save IP", enabled: devIpWritable) { store.setDevIp(devIpInput) }
                        if !enablePersonalRoot {
                            PillKey(theme: theme, title: "127.0.0.1", enabled: store.canWrite) {
                                devIpInput = "127.0.0.1"
                                store.setDevIp("127.0.0.1")
                            }
                        }
                    }
                }
            }
            .onAppear { devIpInput = t.devIp ?? "" }
            .onChange(of: t.devIp) { _, newVal in if let newVal { devIpInput = newVal } }

            PanelCard(theme: theme, title: "Compatibility Probe (/probe)", icon: "doc.text.magnifyingglass") {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 8) {
                        PillKey(theme: theme, title: "Run Probe") { store.runProbe() }
                        PillKey(theme: theme, title: "Copy JSON", active: !store.probeJson.isEmpty, enabled: !store.probeJson.isEmpty) {
                            UIPasteboard.general.string = store.probeJson
                            store.flash("Probe JSON copied")
                        }
                    }
                    if !store.probeJson.isEmpty {
                        Text(store.probeJson)
                            .font(.system(size: 10, design: .monospaced))
                            .foregroundStyle(theme.inkMuted)
                    }
                }
            }

            PanelCard(theme: theme, title: "Connection & Modular Setup", icon: "lock.shield.fill") {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Read-only calibration lock: calibration, white balance, NVRAM and timing calls return HTTP 403.")
                        .font(theme.titleFont(11, weight: .regular))
                        .foregroundStyle(theme.inkMuted)
                    PillKey(theme: theme, title: "Quick Setup · Devices · Layouts") { onOpenConnect() }
                }
            }
        }
    }

    private func row(_ key: String, _ value: String) -> some View {
        HStack {
            Text(key).font(theme.titleFont(11, weight: .regular)).foregroundStyle(theme.inkMuted)
            Spacer()
            Text(value).font(theme.numFont(11, weight: .semibold)).foregroundStyle(theme.ink)
        }
    }
}

// MARK: - 8-Layout Gallery Sheet

private struct LayoutGallerySheet: View {
    @Environment(PanelPilotStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let theme: PPTheme

    var body: some View {
        let live = PPTheme.forLayout(store.layout, overrides: store.paletteOverrides)
        NavigationStack {
            ZStack {
                live.bg.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 12) {
                        // 1. Live Color Palettes & Custom Color Tuner
                        PanelCard(
                            theme: live,
                            title: "Color Palettes",
                            subtitle: "Pick a preset or tune each device accent live",
                            icon: "paintpalette.fill",
                            accentOverride: live.accent
                        ) {
                            VStack(spacing: 10) {
                                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 6) {
                                    ForEach(ColorPalettePreset.all) { p in
                                        Button {
                                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                            store.applyPalettePreset(p)
                                        } label: {
                                            VStack(spacing: 5) {
                                                HStack(spacing: 3) {
                                                    Circle().fill(Color(hex: p.tvHex) ?? .blue).frame(width: 10, height: 10)
                                                    Circle().fill(Color(hex: p.barHex) ?? .purple).frame(width: 10, height: 10)
                                                    Circle().fill(Color(hex: p.boxHex) ?? .orange).frame(width: 10, height: 10)
                                                    Circle().fill(Color(hex: p.goldHex) ?? .yellow).frame(width: 10, height: 10)
                                                }
                                                Text(p.name)
                                                    .font(live.titleFont(11, weight: .semibold))
                                                    .foregroundStyle(live.ink)
                                                    .lineLimit(1)
                                            }
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 8)
                                            .background(live.keyIdle, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                                            .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(live.border, lineWidth: 1))
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }

                                // Custom ColorPickers for each semantic role
                                VStack(spacing: 6) {
                                    colorTunerRow(label: "TV Accent", color: live.accent) { hex in
                                        store.updatePalette { $0.tvHex = hex }
                                    }
                                    colorTunerRow(label: "Soundbar Accent", color: live.barAccent) { hex in
                                        store.updatePalette { $0.barHex = hex }
                                    }
                                    colorTunerRow(label: "Box Accent", color: live.boxAccent) { hex in
                                        store.updatePalette { $0.boxHex = hex }
                                    }
                                    colorTunerRow(label: "Movie / Gold", color: live.accentSecondary) { hex in
                                        store.updatePalette { $0.goldHex = hex }
                                    }
                                }

                                // Card surface brightness slider
                                HStack(spacing: 8) {
                                    Text("Card Tint")
                                        .font(live.titleFont(11, weight: .medium))
                                        .foregroundStyle(live.inkMuted)
                                    Slider(
                                        value: Binding(
                                            get: { store.paletteOverrides.surfaceAlpha > 0 ? store.paletteOverrides.surfaceAlpha : 0.06 },
                                            set: { val in store.updatePalette { $0.surfaceAlpha = val } }
                                        ),
                                        in: 0.03...0.15,
                                        step: 0.01
                                    )
                                    .tint(live.accent)
                                    Text("\(Int(((store.paletteOverrides.surfaceAlpha > 0 ? store.paletteOverrides.surfaceAlpha : 0.06) * 100).rounded()))%")
                                        .font(live.numFont(11, weight: .semibold))
                                        .foregroundStyle(live.ink)
                                        .frame(width: 34, alignment: .trailing)
                                }

                                HStack(spacing: 8) {
                                    PillKey(theme: live, title: "Copy Hex", compact: true) {
                                        let summary = "TV=\(live.accent.toHex()) BAR=\(live.barAccent.toHex()) BOX=\(live.boxAccent.toHex()) GOLD=\(live.accentSecondary.toHex()) CARD=\(Int(((store.paletteOverrides.surfaceAlpha > 0 ? store.paletteOverrides.surfaceAlpha : 0.06) * 100).rounded()))%"
                                        UIPasteboard.general.string = summary
                                        store.flash("Copied palette hex codes")
                                    }
                                    PillKey(theme: live, title: "Reset Colors", enabled: store.paletteOverrides.hasOverrides, compact: true) {
                                        store.resetPalette()
                                    }
                                }
                            }
                        }

                        // 2. 8 Layout Structure Presets
                        HStack(spacing: 8) {
                            PillKey(theme: live, title: "◀ Prev Layout") {
                                store.setLayout(store.layout.prev)
                            }
                            PillKey(theme: live, title: "Next Layout ▶", active: true) {
                                store.setLayout(store.layout.next)
                            }
                        }

                        ForEach(PanelLayout.allCases) { opt in
                            let preview = PPTheme.forLayout(opt)
                            let selected = store.layout == opt
                            Button {
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                store.setLayout(opt)
                            } label: {
                                HStack(spacing: 12) {
                                    HStack(spacing: 4) {
                                        Circle().fill(preview.accent).frame(width: 11, height: 11)
                                        Circle().fill(preview.barAccent).frame(width: 11, height: 11)
                                        Circle().fill(preview.boxAccent).frame(width: 11, height: 11)
                                    }
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(opt.label)
                                            .font(preview.titleFont(14, weight: .bold))
                                            .foregroundStyle(selected ? preview.accent : live.ink)
                                        Text(opt.subtitle)
                                            .font(live.titleFont(11, weight: .regular))
                                            .foregroundStyle(live.inkMuted)
                                            .multilineTextAlignment(.leading)
                                    }
                                    Spacer(minLength: 4)
                                    if selected {
                                        Image(systemName: "checkmark.circle.fill")
                                            .font(.system(size: 18, weight: .bold))
                                            .foregroundStyle(preview.accent)
                                    }
                                }
                                .padding(12)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(
                                    selected ? preview.accent.opacity(0.14) : preview.surface,
                                    in: RoundedRectangle(cornerRadius: preview.cardRadius, style: .continuous)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: preview.cardRadius, style: .continuous)
                                        .strokeBorder(selected ? preview.accent : preview.border, lineWidth: selected ? 1.5 : 1)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Layouts & Colors")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }

    private func colorTunerRow(label: String, color: Color, onChange: @escaping (String) -> Void) -> some View {
        HStack {
            Text(label)
                .font(theme.titleFont(12, weight: .medium))
                .foregroundStyle(theme.ink)
            Spacer()
            Text(color.toHex())
                .font(theme.numFont(11, weight: .medium))
                .foregroundStyle(theme.inkMuted)
            ColorPicker("", selection: Binding(
                get: { color },
                set: { onChange($0.toHex()) }
            ), supportsOpacity: false)
            .labelsHidden()
        }
    }
}

// MARK: - Quick Setup Sheet

private struct ConnectSheet: View {
    @Environment(PanelPilotStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let theme: PPTheme
    let onOpenLayouts: () -> Void

    @State private var ip: String = ""
    @State private var mac: String = ""
    @State private var tok: String = ""
    @State private var hubUrl: String = ""
    @State private var hubTok: String = ""

    var body: some View {
        NavigationStack {
            ZStack {
                theme.bg.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 12) {
                        PanelCard(
                            theme: theme,
                            title: "UI Layout Gallery (8)",
                            icon: "square.grid.2x2.fill",
                            trailing: store.layout.shortLabel,
                            trailingColor: theme.accent
                        ) {
                            HStack(spacing: 6) {
                                PillKey(theme: theme, title: "◀ Prev", compact: true) { store.setLayout(store.layout.prev) }
                                PillKey(theme: theme, title: "Browse All 8", active: true, compact: true) { onOpenLayouts() }
                                PillKey(theme: theme, title: "Next ▶", compact: true) { store.setLayout(store.layout.next) }
                            }
                        }

                        PanelCard(
                            theme: theme,
                            title: "Dynamic Island Metrics",
                            subtitle: "Pick what pins to the live status pill & Dynamic Island",
                            icon: "capsule.inset.filled",
                            accentOverride: theme.accent
                        ) {
                            VStack(alignment: .leading, spacing: 8) {
                                // Live Dynamic Island preview pill
                                HStack {
                                    Circle().fill(theme.green).frame(width: 6, height: 6)
                                    Text(store.islandValue(for: store.islandLeft))
                                        .font(theme.numFont(11, weight: .bold))
                                        .foregroundStyle(.white)
                                    Spacer()
                                    Text(store.islandValue(for: store.islandRight))
                                        .font(theme.numFont(11, weight: .bold))
                                        .foregroundStyle(theme.accent)
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 8)
                                .background(Color.black, in: Capsule())
                                .overlay(Capsule().strokeBorder(Color.white.opacity(0.18), lineWidth: 1))

                                Text("Left Slot")
                                    .font(theme.titleFont(10, weight: .semibold))
                                    .foregroundStyle(theme.inkMuted)
                                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 5) {
                                    ForEach(IslandMetric.allCases) { m in
                                        PillKey(theme: theme, title: m.label, active: store.islandLeft == m, compact: true) {
                                            store.setIslandMetrics(left: m, right: store.islandRight)
                                        }
                                    }
                                }
                                Text("Right Slot")
                                    .font(theme.titleFont(10, weight: .semibold))
                                    .foregroundStyle(theme.inkMuted)
                                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 5) {
                                    ForEach(IslandMetric.allCases) { m in
                                        PillKey(theme: theme, title: m.label, active: store.islandRight == m, compact: true) {
                                            store.setIslandMetrics(left: store.islandLeft, right: m)
                                        }
                                    }
                                }
                            }
                        }

                        PanelCard(
                            theme: theme,
                            title: "Quick Setup · Room Modules",
                            icon: "switch.2",
                            trailing: store.activePreset.label.uppercased(),
                            trailingColor: theme.accent
                        ) {
                            VStack(alignment: .leading, spacing: 10) {
                                Text("Toggle Soundbar & Streaming Box on or off anytime — TV-only setups stay completely minimal.")
                                    .font(theme.titleFont(11, weight: .regular))
                                    .foregroundStyle(theme.inkMuted)

                                HStack(spacing: 6) {
                                    ForEach(QuickSetupPreset.allCases) { preset in
                                        PillKey(theme: theme, title: preset.label, active: store.activePreset == preset, compact: true) {
                                            store.applyQuickPreset(preset)
                                        }
                                    }
                                }

                                Toggle(isOn: Binding(get: { store.enableSoundbar }, set: { store.setSoundbarEnabled($0) })) {
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text("Soundbar (eARC / Volume & Modes)")
                                            .font(theme.titleFont(13, weight: .medium))
                                            .foregroundStyle(theme.ink)
                                        Text("Slider, mute, ±1/±5 vol, inputs & Fix cutout")
                                            .font(theme.titleFont(10, weight: .regular))
                                            .foregroundStyle(theme.inkMuted)
                                    }
                                }
                                .tint(theme.barAccent)

                                Toggle(isOn: Binding(get: { store.enableStreamBox }, set: { store.setStreamBoxEnabled($0) })) {
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text("Streaming Box (Fire TV / Android TV)")
                                            .font(theme.titleFont(13, weight: .medium))
                                            .foregroundStyle(theme.ink)
                                        Text("Wake/sleep, circular transport, Home/Back & PCM FX")
                                            .font(theme.titleFont(10, weight: .regular))
                                            .foregroundStyle(theme.inkMuted)
                                    }
                                }
                                .tint(theme.boxAccent)

                                Toggle(isOn: Binding(get: { store.enableRoomHeat }, set: { store.setRoomHeatEnabled($0) })) {
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text("Room Heat (Climate / Hub)")
                                            .font(theme.titleFont(13, weight: .medium))
                                            .foregroundStyle(theme.ink)
                                        Text("Optional hub-connected climate control (Off / Cozy / Max / Stop)")
                                            .font(theme.titleFont(10, weight: .regular))
                                            .foregroundStyle(theme.inkMuted)
                                    }
                                }
                                .tint(Color(red: 1.0, green: 0.42, blue: 0.21))

                                if store.enableSoundbar || store.enableStreamBox || store.enableRoomHeat {
                                    Divider().overlay(theme.border)
                                    field("AV Hub URL (optional, LAN / Tailscale)", placeholder: "https://hub.example.ts.net:8448", text: $hubUrl)
                                    field("AV Hub Token (Bearer)", placeholder: "Optional hub bearer token", text: $hubTok)
                                    PillKey(theme: theme, title: "Save & Sync AV Hub", active: !hubUrl.isEmpty, compact: true) {
                                        store.saveHubConfig(urlRaw: hubUrl, tokenRaw: hubTok)
                                    }
                                }
                            }
                        }

                        PanelCard(theme: theme, title: "TV Bridge (:47812)", icon: "tv.fill") {
                            VStack(spacing: 10) {
                                Toggle(isOn: Binding(get: { store.mode == .demo }, set: { store.setDemoMode($0) })) {
                                    Text("Demo Mode (offline preview)")
                                        .font(theme.titleFont(13, weight: .medium))
                                        .foregroundStyle(theme.ink)
                                }
                                .tint(theme.accent)

                                field("TV LAN IP", placeholder: "192.168.x.x", text: $ip)
                                field("TV MAC (for Power ON / WoL)", placeholder: "AA:BB:CC:DD:EE:FF", text: $mac)
                                field("Bridge Token (optional)", placeholder: "Auto-filled on 1-tap Pair", text: $tok)

                                if store.mode == .live && !store.canWrite {
                                    PillKey(theme: theme, title: "Pair This Phone", active: true) {
                                        Task { await store.pairTv() }
                                    }
                                }

                                PillKey(theme: theme, title: "Connect TV", active: true) {
                                    store.connectTv(ipRaw: ip, tokenOverride: tok, macRaw: mac)
                                    if !hubUrl.isEmpty && (store.enableSoundbar || store.enableStreamBox || store.enableRoomHeat) {
                                        store.saveHubConfig(urlRaw: hubUrl, tokenRaw: hubTok)
                                    }
                                    dismiss()
                                }
                            }
                        }

                        if enablePersonalRoot {
                            let hr = store.hubRoot
                            let badge = hr.summaryBadge(hubLinked: store.hubLinked, isDemo: store.mode == .demo)
                            let badgeColor: Color = (store.mode == .demo || (hr.bridgeLive && hr.hubRootOk == true)) ? theme.green : ((hr.bridgeLive || hr.hubRootOk == true) ? theme.accentSecondary : theme.red)
                            PanelCard(
                                theme: theme,
                                title: "Bridge & Root Recovery",
                                icon: "bolt.shield.fill",
                                accentOverride: badgeColor,
                                trailing: badge,
                                trailingColor: badgeColor
                            ) {
                                HStack(spacing: 6) {
                                    PillKey(
                                        theme: theme,
                                        title: store.wakingBridge ? "Waking..." : "Wake :47812",
                                        active: !hr.bridgeLive && store.canControlHub && !store.wakingBridge,
                                        enabled: store.canControlHub && !store.wakingBridge,
                                        compact: true,
                                        accentOverride: theme.accentSecondary
                                    ) {
                                        store.wakeBridge()
                                    }
                                    PillKey(
                                        theme: theme,
                                        title: store.acquiringRoot ? "Rooting..." : "Reacquire Root",
                                        active: hr.hubRootOk == false && store.canControlHub && !store.acquiringRoot,
                                        enabled: store.canControlHub && !store.acquiringRoot,
                                        compact: true,
                                        accentOverride: hr.hubRootOk == true ? theme.accent : theme.red
                                    ) {
                                        store.reacquireRoot()
                                    }
                                }
                            }
                        }

                        PanelCard(
                            theme: theme,
                            title: "TV Remote (:8002) & Dev Mode",
                            icon: "key.radiowaves.forward.fill",
                            trailing: store.wsPairing ? "WAIT ALLOW..." : (!store.wsToken.isEmpty ? "PAIRED" : (store.canControlHub ? "HUB PAIRED" : "UNPAIRED")),
                            trailingColor: store.wsPairing ? theme.accent : ((!store.wsToken.isEmpty || store.canControlHub) ? theme.green : theme.inkMuted)
                        ) {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack(spacing: 6) {
                                    PillKey(
                                        theme: theme,
                                        title: store.wsPairing ? "Allow..." : (store.wsToken.isEmpty ? "Pair :8002" : "Re-Pair"),
                                        active: store.wsToken.isEmpty && !store.wsPairing,
                                        enabled: !store.wsPairing,
                                        compact: true
                                    ) { store.pairSamsungRemote(ipOverride: ip) }

                                    PillKey(
                                        theme: theme,
                                        title: "Dev Mode 12345",
                                        active: !store.wsToken.isEmpty && !store.wsPairing,
                                        enabled: !store.wsPairing,
                                        compact: true
                                    ) { store.openTvDevMode(ipOverride: ip) }
                                }
                                Text("SolarCell remote tip: open Apps → click the Settings gear (App Settings) on TV, then tap Dev Mode 12345. First time waits 30s for Allow & saves token (keep TV Access Notification = First Time Only).")
                                    .font(theme.titleFont(10, weight: .regular))
                                    .foregroundStyle(theme.inkMuted)
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("PanelPilot Setup")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
        .onAppear {
            ip = store.tvIp
            mac = store.tvMac
            tok = store.token
            hubUrl = store.hubUrl
            hubTok = store.hubToken
        }
    }

    private func field(_ label: String, placeholder: String, text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(theme.titleFont(11, weight: .medium)).foregroundStyle(theme.inkMuted)
            TextField(placeholder, text: text)
                .font(theme.numFont(13, weight: .regular))
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
                .padding(10)
                .background(theme.keyIdle, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .foregroundStyle(theme.ink)
        }
    }
}
