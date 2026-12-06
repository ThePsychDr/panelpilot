import SwiftUI

struct PPTheme {
    let layout: PanelLayout
    let bg: Color
    let surface: Color
    let keyIdle: Color
    let border: Color
    let accent: Color          // Primary / TV accent
    let accentSecondary: Color // Movie / HDR warm gold
    let barAccent: Color       // Soundbar accent
    let boxAccent: Color       // Streaming Box accent
    let green: Color
    let red: Color
    let ink: Color
    let inkMuted: Color
    let inkOnAccent: Color
    let cardRadius: CGFloat
    let keyRadius: CGFloat
    let isCapsuleKey: Bool
    let isMono: Bool
    let uppercaseLabels: Bool
    let roundDpad: Bool
    let compactHud: Bool
    let heroHoursHud: Bool
    let quickThumbBar: Bool
    let airyCards: Bool

    static func forLayout(_ layout: PanelLayout, overrides: PaletteOverrides = PaletteOverrides()) -> PPTheme {
        let base = baseTheme(for: layout)
        guard overrides.hasOverrides else { return base }
        return PPTheme(
            layout: base.layout,
            bg: base.bg,
            surface: overrides.surfaceAlpha > 0 ? Color.white.opacity(overrides.surfaceAlpha) : base.surface,
            keyIdle: overrides.surfaceAlpha > 0 ? Color.white.opacity(min(0.22, overrides.surfaceAlpha + 0.03)) : base.keyIdle,
            border: base.border,
            accent: Color(hex: overrides.tvHex) ?? base.accent,
            accentSecondary: Color(hex: overrides.goldHex) ?? base.accentSecondary,
            barAccent: Color(hex: overrides.barHex) ?? base.barAccent,
            boxAccent: Color(hex: overrides.boxHex) ?? base.boxAccent,
            green: base.green,
            red: base.red,
            ink: base.ink,
            inkMuted: base.inkMuted,
            inkOnAccent: base.inkOnAccent,
            cardRadius: base.cardRadius,
            keyRadius: base.keyRadius,
            isCapsuleKey: base.isCapsuleKey,
            isMono: base.isMono,
            uppercaseLabels: base.uppercaseLabels,
            roundDpad: base.roundDpad,
            compactHud: base.compactHud,
            heroHoursHud: base.heroHoursHud,
            quickThumbBar: base.quickThumbBar,
            airyCards: base.airyCards
        )
    }

    private static func baseTheme(for layout: PanelLayout) -> PPTheme {
        // Exact AVRemote-iOS semantic tokens used as clean baseline
        let avTv = Color(red: 0.36, green: 0.62, blue: 1.0)       // #5C9EFF sky blue
        let avBar = Color(red: 0.70, green: 0.48, blue: 1.0)      // #B37AFF lavender
        let avBox = Color(red: 1.0, green: 0.62, blue: 0.10)      // #FF9E1A amber
        let avGold = Color(red: 1.0, green: 0.82, blue: 0.30)     // #FFD14D gold
        let avOk = Color(red: 0.30, green: 0.85, blue: 0.50)      // #4DD980 mint
        let avWarn = Color(red: 1.0, green: 0.38, blue: 0.36)     // #FF615C coral

        switch layout {
        case .avIphone:
            return PPTheme(
                layout: .avIphone,
                bg: .black,
                surface: Color.white.opacity(0.06),
                keyIdle: Color.white.opacity(0.09),
                border: Color.white.opacity(0.07),
                accent: avTv,
                accentSecondary: avGold,
                barAccent: avBar,
                boxAccent: avBox,
                green: avOk,
                red: avWarn,
                ink: .white,
                inkMuted: Color.white.opacity(0.58),
                inkOnAccent: .black,
                cardRadius: 18,
                keyRadius: 12,
                isCapsuleKey: true,
                isMono: false,
                uppercaseLabels: false,
                roundDpad: true,
                compactHud: false,
                heroHoursHud: false,
                quickThumbBar: false,
                airyCards: true
            )
        case .avOg:
            return PPTheme(
                layout: .avOg,
                bg: Color(red: 0.035, green: 0.043, blue: 0.055),
                surface: Color(red: 0.071, green: 0.082, blue: 0.106),
                keyIdle: Color(red: 0.106, green: 0.122, blue: 0.153),
                border: Color.white.opacity(0.08),
                accent: Color(red: 0.220, green: 0.741, blue: 0.973), // #38BDF8
                accentSecondary: avGold,
                barAccent: Color(red: 0.655, green: 0.545, blue: 0.980),
                boxAccent: Color(red: 0.984, green: 0.675, blue: 0.235),
                green: avOk,
                red: avWarn,
                ink: Color(red: 0.949, green: 0.961, blue: 0.976),
                inkMuted: Color(red: 0.569, green: 0.612, blue: 0.678),
                inkOnAccent: Color(red: 0.024, green: 0.043, blue: 0.067),
                cardRadius: 14,
                keyRadius: 10,
                isCapsuleKey: false,
                isMono: false,
                uppercaseLabels: true,
                roundDpad: false,
                compactHud: false,
                heroHoursHud: false,
                quickThumbBar: false,
                airyCards: false
            )
        case .ppOg:
            return PPTheme(
                layout: .ppOg,
                bg: .black,
                surface: Color(red: 0.047, green: 0.055, blue: 0.067),
                keyIdle: Color(red: 0.082, green: 0.094, blue: 0.114),
                border: Color(red: 0.137, green: 0.157, blue: 0.188),
                accent: Color(red: 0.898, green: 0.643, blue: 0.208), // refined instrument amber #E5A435
                accentSecondary: avGold,
                barAccent: Color(red: 0.678, green: 0.620, blue: 0.878),
                boxAccent: Color(red: 0.898, green: 0.643, blue: 0.208),
                green: avOk,
                red: avWarn,
                ink: Color(red: 0.925, green: 0.937, blue: 0.957),
                inkMuted: Color(red: 0.510, green: 0.549, blue: 0.608),
                inkOnAccent: Color(red: 0.035, green: 0.043, blue: 0.055),
                cardRadius: 10,
                keyRadius: 8,
                isCapsuleKey: false,
                isMono: true,
                uppercaseLabels: true,
                roundDpad: false,
                compactHud: false,
                heroHoursHud: false,
                quickThumbBar: false,
                airyCards: false
            )
        case .ppIphone:
            return PPTheme(
                layout: .ppIphone,
                bg: .black,
                surface: Color(red: 0.078, green: 0.078, blue: 0.086), // Apple #141416
                keyIdle: Color(red: 0.125, green: 0.125, blue: 0.141),
                border: Color.white.opacity(0.08),
                accent: Color(red: 0.039, green: 0.518, blue: 1.0), // Apple #0A84FF
                accentSecondary: avGold,
                barAccent: Color(red: 0.749, green: 0.353, blue: 0.949), // Apple system purple
                boxAccent: Color(red: 1.0, green: 0.624, blue: 0.039), // Apple system orange
                green: Color(red: 0.188, green: 0.820, blue: 0.345),
                red: Color(red: 1.0, green: 0.271, blue: 0.227),
                ink: .white,
                inkMuted: Color.white.opacity(0.56),
                inkOnAccent: .white,
                cardRadius: 20,
                keyRadius: 99,
                isCapsuleKey: true,
                isMono: false,
                uppercaseLabels: false,
                roundDpad: true,
                compactHud: false,
                heroHoursHud: true,
                quickThumbBar: false,
                airyCards: true
            )
        case .ppWeb:
            return PPTheme(
                layout: .ppWeb,
                bg: .black,
                surface: Color(red: 0.067, green: 0.075, blue: 0.090),
                keyIdle: Color(red: 0.106, green: 0.118, blue: 0.141),
                border: Color(red: 0.149, green: 0.165, blue: 0.196),
                accent: Color(red: 0.208, green: 0.784, blue: 0.910),
                accentSecondary: avGold,
                barAccent: avBar,
                boxAccent: avBox,
                green: avOk,
                red: avWarn,
                ink: Color(red: 0.929, green: 0.937, blue: 0.949),
                inkMuted: Color(red: 0.557, green: 0.588, blue: 0.635),
                inkOnAccent: Color(red: 0.0, green: 0.067, blue: 0.086),
                cardRadius: 14,
                keyRadius: 10,
                isCapsuleKey: false,
                isMono: false,
                uppercaseLabels: true,
                roundDpad: false,
                compactHud: false,
                heroHoursHud: true,
                quickThumbBar: false,
                airyCards: false
            )
        case .oneUi:
            return PPTheme(
                layout: .oneUi,
                bg: .black,
                surface: Color(red: 0.090, green: 0.090, blue: 0.102),
                keyIdle: Color(red: 0.145, green: 0.145, blue: 0.165),
                border: Color.white.opacity(0.08),
                accent: Color(red: 0.243, green: 0.545, blue: 1.0), // Samsung Cobalt #3E8BFF
                accentSecondary: avGold,
                barAccent: avBar,
                boxAccent: avBox,
                green: Color(red: 0.235, green: 0.816, blue: 0.439),
                red: avWarn,
                ink: .white,
                inkMuted: Color.white.opacity(0.58),
                inkOnAccent: .white,
                cardRadius: 24,
                keyRadius: 16,
                isCapsuleKey: false,
                isMono: false,
                uppercaseLabels: false,
                roundDpad: true,
                compactHud: false,
                heroHoursHud: false,
                quickThumbBar: false,
                airyCards: true
            )
        case .mono:
            return PPTheme(
                layout: .mono,
                bg: .black,
                surface: Color(red: 0.067, green: 0.067, blue: 0.075), // #111113
                keyIdle: Color(red: 0.114, green: 0.114, blue: 0.125),
                border: Color.white.opacity(0.09),
                accent: Color(red: 0.949, green: 0.949, blue: 0.969), // crisp silver-white
                accentSecondary: Color(red: 0.78, green: 0.78, blue: 0.82),
                barAccent: Color(red: 0.84, green: 0.84, blue: 0.88),
                boxAccent: Color(red: 0.84, green: 0.84, blue: 0.88),
                green: Color(red: 0.35, green: 0.82, blue: 0.52),
                red: Color(red: 0.92, green: 0.36, blue: 0.36),
                ink: .white,
                inkMuted: Color.white.opacity(0.52),
                inkOnAccent: .black,
                cardRadius: 16,
                keyRadius: 12,
                isCapsuleKey: false,
                isMono: false,
                uppercaseLabels: false,
                roundDpad: true,
                compactHud: true,
                heroHoursHud: false,
                quickThumbBar: true,
                airyCards: false
            )
        case .midnight:
            return PPTheme(
                layout: .midnight,
                bg: .black,
                surface: Color(red: 0.047, green: 0.051, blue: 0.063), // #0C0D10
                keyIdle: Color(red: 0.086, green: 0.094, blue: 0.110),
                border: Color.white.opacity(0.07),
                accent: Color(red: 0.722, green: 0.753, blue: 0.800), // dim tungsten silver #B8C0CC
                accentSecondary: Color(red: 0.780, green: 0.690, blue: 0.541), // muted warm sand
                barAccent: Color(red: 0.64, green: 0.66, blue: 0.76),
                boxAccent: Color(red: 0.78, green: 0.69, blue: 0.54),
                green: Color(red: 0.38, green: 0.68, blue: 0.49),
                red: Color(red: 0.78, green: 0.38, blue: 0.38),
                ink: Color(red: 0.86, green: 0.87, blue: 0.90),
                inkMuted: Color(red: 0.50, green: 0.53, blue: 0.58),
                inkOnAccent: .black,
                cardRadius: 16,
                keyRadius: 14,
                isCapsuleKey: true,
                isMono: false,
                uppercaseLabels: false,
                roundDpad: true,
                compactHud: true,
                heroHoursHud: false,
                quickThumbBar: true,
                airyCards: false
            )
        }
    }

    func titleFont(_ size: CGFloat, weight: Font.Weight = .semibold) -> Font {
        isMono ? .system(size: size, weight: weight, design: .monospaced) : .system(size: size, weight: weight)
    }

    func numFont(_ size: CGFloat, weight: Font.Weight = .bold) -> Font {
        (layout == .avIphone || layout == .avOg || layout == .oneUi || layout == .ppWeb || layout == .ppIphone)
            ? .system(size: size, weight: weight).monospacedDigit()
            : .system(size: size, weight: weight, design: .monospaced)
    }

    func formatLabel(_ raw: String) -> String {
        if uppercaseLabels { return raw.uppercased() }
        return raw
    }
}

struct PanelCard<Content: View>: View {
    let theme: PPTheme
    let title: String
    var subtitle: String? = nil
    var icon: String? = nil
    var accentOverride: Color? = nil
    var trailing: String? = nil
    var trailingColor: Color? = nil
    var trailingView: AnyView? = nil
    @ViewBuilder var content: Content

    var body: some View {
        let iconColor = accentOverride ?? theme.accent
        VStack(alignment: .leading, spacing: theme.airyCards ? 10 : 8) {
            HStack(spacing: 7) {
                if let icon, theme.layout != .ppOg {
                    Image(systemName: icon)
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(iconColor)
                }
                VStack(alignment: .leading, spacing: 1) {
                    Text(theme.formatLabel(title))
                        .font(theme.titleFont(theme.layout == .ppOg ? 10 : 14, weight: .bold))
                        .foregroundStyle(theme.layout == .ppOg ? theme.inkMuted : theme.ink)
                        .tracking(theme.uppercaseLabels ? 1.0 : 0)
                        .lineLimit(1)
                    if let subtitle, !subtitle.isEmpty {
                        Text(subtitle)
                            .font(theme.titleFont(11, weight: .regular))
                            .foregroundStyle(theme.inkMuted)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 4)
                if let trailingView {
                    trailingView
                } else if let trailing {
                    Text(trailing)
                        .font(theme.numFont(11, weight: .bold))
                        .foregroundStyle(trailingColor ?? theme.inkMuted)
                }
            }
            content
        }
        .padding(theme.airyCards ? 13 : 11)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.surface, in: RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: theme.cardRadius, style: .continuous)
                .strokeBorder(theme.border, lineWidth: 1)
        )
    }
}

struct RoundKey: View {
    let theme: PPTheme
    var icon: String? = nil
    var label: String? = nil
    var size: CGFloat = 42
    var accent: Color? = nil
    var filled: Bool = false
    var enabled: Bool = true
    var action: () -> Void

    var body: some View {
        let tint = accent ?? theme.accent
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            ZStack {
                Circle()
                    .fill(filled ? tint.opacity(0.92) : theme.keyIdle)
                    .overlay(Circle().strokeBorder(filled ? tint : theme.border, lineWidth: 1))
                if let icon {
                    Image(systemName: icon)
                        .font(.system(size: size * 0.38, weight: .semibold))
                } else if let label {
                    Text(label)
                        .font(theme.titleFont(size * 0.25, weight: .bold))
                        .minimumScaleFactor(0.6)
                }
            }
            .frame(width: size, height: size)
            .foregroundStyle(filled ? theme.inkOnAccent : tint)
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.35)
    }
}

struct PillKey: View {
    let theme: PPTheme
    let title: String
    var active: Bool = false
    var enabled: Bool = true
    var compact: Bool = false
    var accentOverride: Color? = nil
    var action: () -> Void

    var body: some View {
        let tint = accentOverride ?? theme.accent
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            Text(theme.uppercaseLabels ? title.uppercased() : title)
                .font(theme.titleFont(compact ? 11 : 12, weight: active ? .bold : .semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .frame(maxWidth: .infinity)
                .frame(height: compact ? 33 : 38)
                .padding(.horizontal, 6)
                .background(
                    active ? tint : theme.keyIdle,
                    in: RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous)
                        .strokeBorder(active ? tint : theme.border, lineWidth: 1)
                )
                .foregroundStyle(active ? theme.inkOnAccent : (enabled ? theme.ink : theme.inkMuted.opacity(0.45)))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }
}

struct PowerRocker: View {
    let theme: PPTheme
    let isAwake: Bool
    let onPowerOn: () -> Void
    let onPowerOff: () -> Void

    var body: some View {
        HStack(spacing: 8) {
            powerBtn(title: theme.uppercaseLabels ? "POWER ON" : "Power On", color: theme.green, active: isAwake, action: onPowerOn)
            powerBtn(title: theme.uppercaseLabels ? "STANDBY" : "Standby", color: theme.red, active: !isAwake, action: onPowerOff)
        }
    }

    private func powerBtn(title: String, color: Color, active: Bool, action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            action()
        } label: {
            HStack(spacing: 7) {
                Circle()
                    .fill(active ? color : theme.inkMuted.opacity(0.45))
                    .frame(width: 7, height: 7)
                Text(title)
                    .font(theme.titleFont(12, weight: .bold))
                    .foregroundStyle(active ? color : theme.ink)
            }
            .frame(maxWidth: .infinity)
            .frame(height: 38)
            .background(
                active ? color.opacity(0.16) : theme.keyIdle,
                in: RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: theme.isCapsuleKey ? 99 : theme.keyRadius, style: .continuous)
                    .strokeBorder(active ? color : theme.border, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}

struct SignalPill: View {
    let theme: PPTheme
    let text: String
    let accent: Color

    var body: some View {
        Text(text)
            .font(theme.numFont(10, weight: .bold))
            .foregroundStyle(accent)
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(accent.opacity(0.15), in: RoundedRectangle(cornerRadius: theme.layout == .ppOg ? 4 : 99, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: theme.layout == .ppOg ? 4 : 99, style: .continuous)
                    .strokeBorder(accent.opacity(0.5), lineWidth: 1)
            )
    }
}

struct RemotePadButton: View {
    let theme: PPTheme
    var icon: String? = nil
    var label: String? = nil
    var accent: Bool = false
    var enabled: Bool = true
    var action: () -> Void

    var body: some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            Group {
                if let icon {
                    Image(systemName: icon)
                        .font(.system(size: 18, weight: .bold))
                } else if let label {
                    Text(label)
                        .font(theme.titleFont(14, weight: .bold))
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: 54)
            .background(
                accent ? theme.accent.opacity(0.20) : theme.keyIdle,
                in: RoundedRectangle(cornerRadius: theme.roundDpad ? 99 : theme.cardRadius, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: theme.roundDpad ? 99 : theme.cardRadius, style: .continuous)
                    .strokeBorder(accent ? theme.accent : theme.border, lineWidth: 1)
            )
            .foregroundStyle(!enabled ? theme.inkMuted.opacity(0.45) : (accent ? theme.accent : theme.ink))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }
}

/// Instant tap-to-jump AND smooth drag volume slider (solves iOS Slider's drag-only limitation).
struct TapJumpVolumeBar: View {
    let value: Int
    let maxValue: Int
    let accent: Color
    let trackBg: Color
    let enabled: Bool
    let onLiveChange: (Int?) -> Void
    let onCommit: (Int) -> Void

    @State private var dragVal: Int? = nil

    var body: some View {
        let clampedMax = max(1, maxValue)
        let shown = dragVal ?? value
        let frac = CGFloat(min(max(shown, 0), clampedMax)) / CGFloat(clampedMax)

        GeometryReader { geo in
            let w = max(1, geo.size.width)
            let knobSize: CGFloat = 22
            let fillW = max(knobSize / 2, w * frac)
            let knobX = min(max(knobSize / 2, w * frac), w - knobSize / 2)

            ZStack(alignment: .leading) {
                Capsule()
                    .fill(trackBg)
                    .frame(height: 8)
                Capsule()
                    .fill(accent)
                    .frame(width: fillW, height: 8)
                Circle()
                    .fill(Color.white)
                    .shadow(color: .black.opacity(0.45), radius: 3, y: 1)
                    .frame(width: knobSize, height: knobSize)
                    .position(x: knobX, y: geo.size.height / 2)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Rectangle())
            .onTapGesture(coordinateSpace: .local) { loc in
                guard enabled else { return }
                let pct = min(max(0, loc.x / w), 1)
                let next = Int((pct * CGFloat(clampedMax)).rounded())
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                dragVal = nil
                onLiveChange(nil)
                onCommit(next)
            }
            .highPriorityGesture(
                DragGesture(minimumDistance: 4, coordinateSpace: .local)
                    .onChanged { g in
                        guard enabled else { return }
                        let pct = min(max(0, g.location.x / w), 1)
                        let next = Int((pct * CGFloat(clampedMax)).rounded())
                        if dragVal != next {
                            dragVal = next
                            onLiveChange(next)
                        }
                    }
                    .onEnded { g in
                        guard enabled else { return }
                        let pct = min(max(0, g.location.x / w), 1)
                        let next = Int((pct * CGFloat(clampedMax)).rounded())
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        dragVal = nil
                        onLiveChange(nil)
                        onCommit(next)
                    }
            )
        }
        .frame(height: 34)
        .opacity(enabled ? 1 : 0.4)
    }
}

extension Color {
    init?(hex: String) {
        let clean = hex.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "#", with: "")
        guard clean.count == 6, let val = UInt64(clean, radix: 16) else { return nil }
        let r = Double((val >> 16) & 0xFF) / 255.0
        let g = Double((val >> 8) & 0xFF) / 255.0
        let b = Double(val & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b)
    }

    func toHex() -> String {
        let ui = UIColor(self)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        ui.getRed(&r, green: &g, blue: &b, alpha: &a)
        return String(format: "#%02X%02X%02X", Int((r * 255).rounded()), Int((g * 255).rounded()), Int((b * 255).rounded()))
    }
}
