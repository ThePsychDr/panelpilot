package dev.thepsychdr.panelpilot.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.thepsychdr.panelpilot.COLOR_PALETTE_PRESETS
import dev.thepsychdr.panelpilot.ColorPalettePreset
import dev.thepsychdr.panelpilot.ConnMode
import dev.thepsychdr.panelpilot.PaletteOverrides
import dev.thepsychdr.panelpilot.PanelLayout
import dev.thepsychdr.panelpilot.PanelPilotUiState
import dev.thepsychdr.panelpilot.PanelPilotViewModel
import dev.thepsychdr.panelpilot.net.DEV_MODE_IP_PRESETS
import dev.thepsychdr.panelpilot.net.ENABLE_PERSONAL_ROOT
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

// Palette tokens per selectable layout: DECK (hardware monospace), GLASS (AV Remote soft glass), STUDIO (OLED ember thumb-first).
private val OledBlack = Color(0xFF000000)
private val DeckSurface = Color(0xFF0B0D10)
private val KeyIdle = Color(0xFF13171D)
private val BorderHairline = Color(0xFF1F252E)
private val SignalAmber = Color(0xFFF5A623)
private val SignalGreen = Color(0xFF2BD97C)
private val SignalRed = Color(0xFFE05252)
private val InkPrimary = Color(0xFFECEFF4)
private val InkMuted = Color(0xFF7D8796)
private val InkOnAccent = Color(0xFF090B0E)

private val AvTvBlue = Color(0xFF5C9EFF)
private val AvBarLavender = Color(0xFFB37AFF)
private val AvBoxAmber = Color(0xFFFF9E1A)
private val AvGold = Color(0xFFFFD14D)
private val AvOkMint = Color(0xFF4DD980)
private val AvWarnCoral = Color(0xFFFF615C)

private data class LayoutTheme(
  val layout: PanelLayout,
  val bg: Color,
  val surface: Color,
  val keyIdle: Color,
  val border: Color,
  val accent: Color,
  val accentSecondary: Color,
  val barAccent: Color,
  val boxAccent: Color,
  val green: Color,
  val red: Color,
  val ink: Color,
  val inkMuted: Color,
  val inkOnAccent: Color,
  val font: FontFamily,
  val numericFont: FontFamily,
  val panelShape: RoundedCornerShape,
  val keyShape: RoundedCornerShape,
  val dockShape: RoundedCornerShape,
  val uppercaseLabels: Boolean,
  val roundDpad: Boolean,
  val compactHud: Boolean,
  val heroHoursHud: Boolean,
  val quickThumbBar: Boolean,
  val airyCards: Boolean,
)

private fun parseHexColor(hex: String): Color? {
  val clean = hex.trim().removePrefix("#")
  if (clean.length != 6) return null
  val v = clean.toLongOrNull(16) ?: return null
  return Color((0xFF000000L or v).toInt())
}

private fun Color.toHexString(): String {
  val r = (red * 255f).roundToInt().coerceIn(0, 255)
  val g = (green * 255f).roundToInt().coerceIn(0, 255)
  val b = (blue * 255f).roundToInt().coerceIn(0, 255)
  return String.format(Locale.US, "#%02X%02X%02X", r, g, b)
}

private fun themeFor(layout: PanelLayout, overrides: PaletteOverrides = PaletteOverrides()): LayoutTheme {
  val base = baseThemeFor(layout)
  if (!overrides.hasOverrides) return base
  return base.copy(
    surface = if (overrides.surfaceAlpha > 0f) Color.White.copy(alpha = overrides.surfaceAlpha) else base.surface,
    keyIdle = if (overrides.surfaceAlpha > 0f) Color.White.copy(alpha = (overrides.surfaceAlpha + 0.03f).coerceAtMost(0.22f)) else base.keyIdle,
    accent = parseHexColor(overrides.tvHex) ?: base.accent,
    accentSecondary = parseHexColor(overrides.goldHex) ?: base.accentSecondary,
    barAccent = parseHexColor(overrides.barHex) ?: base.barAccent,
    boxAccent = parseHexColor(overrides.boxHex) ?: base.boxAccent,
  )
}

private fun baseThemeFor(layout: PanelLayout): LayoutTheme = when (layout) {
  PanelLayout.AV_IPHONE -> LayoutTheme(
    layout = PanelLayout.AV_IPHONE,
    bg = OledBlack,
    surface = Color(0xFF0B0B0D),
    keyIdle = Color(0xFF141418),
    border = Color(0xFF1A1A20),
    accent = AvTvBlue,
    accentSecondary = AvGold,
    barAccent = AvBarLavender,
    boxAccent = AvBoxAmber,
    green = AvOkMint,
    red = AvWarnCoral,
    ink = Color.White,
    inkMuted = Color(0xFF8E9099),
    inkOnAccent = Color.Black,
    font = FontFamily.SansSerif,
    numericFont = FontFamily.SansSerif,
    panelShape = RoundedCornerShape(18.dp),
    keyShape = RoundedCornerShape(99.dp),
    dockShape = RoundedCornerShape(99.dp),
    uppercaseLabels = false,
    roundDpad = true,
    compactHud = false,
    heroHoursHud = false,
    quickThumbBar = false,
    airyCards = true,
  )
  PanelLayout.AV_OG -> LayoutTheme(
    layout = PanelLayout.AV_OG,
    bg = OledBlack,
    surface = Color(0xFF0A0C10),
    keyIdle = Color(0xFF13161D),
    border = Color(0xFF1B1F29),
    accent = Color(0xFF38BDF8),
    accentSecondary = AvGold,
    barAccent = Color(0xFFA78BFA),
    boxAccent = Color(0xFFFBB03B),
    green = AvOkMint,
    red = AvWarnCoral,
    ink = Color(0xFFF2F5F9),
    inkMuted = Color(0xFF8B95A6),
    inkOnAccent = Color(0xFF060B11),
    font = FontFamily.SansSerif,
    numericFont = FontFamily.SansSerif,
    panelShape = RoundedCornerShape(14.dp),
    keyShape = RoundedCornerShape(10.dp),
    dockShape = RoundedCornerShape(16.dp),
    uppercaseLabels = true,
    roundDpad = false,
    compactHud = false,
    heroHoursHud = false,
    quickThumbBar = false,
    airyCards = false,
  )
  PanelLayout.PP_OG -> LayoutTheme(
    layout = PanelLayout.PP_OG,
    bg = OledBlack,
    surface = Color(0xFF0C0E11),
    keyIdle = Color(0xFF15181D),
    border = Color(0xFF232830),
    accent = Color(0xFFE5A435),
    accentSecondary = AvGold,
    barAccent = Color(0xFFAD9EE0),
    boxAccent = Color(0xFFE5A435),
    green = AvOkMint,
    red = AvWarnCoral,
    ink = InkPrimary,
    inkMuted = InkMuted,
    inkOnAccent = InkOnAccent,
    font = FontFamily.Monospace,
    numericFont = FontFamily.Monospace,
    panelShape = RoundedCornerShape(10.dp),
    keyShape = RoundedCornerShape(8.dp),
    dockShape = RoundedCornerShape(10.dp),
    uppercaseLabels = true,
    roundDpad = false,
    compactHud = false,
    heroHoursHud = false,
    quickThumbBar = false,
    airyCards = false,
  )
  PanelLayout.PP_IPHONE -> LayoutTheme(
    layout = PanelLayout.PP_IPHONE,
    bg = OledBlack,
    surface = Color(0xFF0B0B0D),
    keyIdle = Color(0xFF141418),
    border = Color(0xFF1C1C22),
    accent = Color(0xFF0A84FF),
    accentSecondary = AvGold,
    barAccent = Color(0xFFBF5AF2),
    boxAccent = Color(0xFFFF9F0A),
    green = Color(0xFF30D158),
    red = Color(0xFFFF453A),
    ink = Color.White,
    inkMuted = Color(0xFF8A8A94),
    inkOnAccent = Color.White,
    font = FontFamily.SansSerif,
    numericFont = FontFamily.SansSerif,
    panelShape = RoundedCornerShape(20.dp),
    keyShape = RoundedCornerShape(99.dp),
    dockShape = RoundedCornerShape(99.dp),
    uppercaseLabels = false,
    roundDpad = true,
    compactHud = false,
    heroHoursHud = true,
    quickThumbBar = false,
    airyCards = true,
  )
  PanelLayout.PP_WEB -> LayoutTheme(
    layout = PanelLayout.PP_WEB,
    bg = OledBlack,
    surface = Color(0xFF0A0C0F),
    keyIdle = Color(0xFF13161B),
    border = Color(0xFF1D2129),
    accent = Color(0xFF35C8E8),
    accentSecondary = AvGold,
    barAccent = AvBarLavender,
    boxAccent = AvBoxAmber,
    green = AvOkMint,
    red = AvWarnCoral,
    ink = Color(0xFFEDEFF2),
    inkMuted = Color(0xFF8E96A2),
    inkOnAccent = Color(0xFF001116),
    font = FontFamily.SansSerif,
    numericFont = FontFamily.SansSerif,
    panelShape = RoundedCornerShape(14.dp),
    keyShape = RoundedCornerShape(10.dp),
    dockShape = RoundedCornerShape(14.dp),
    uppercaseLabels = true,
    roundDpad = false,
    compactHud = false,
    heroHoursHud = true,
    quickThumbBar = false,
    airyCards = false,
  )
  PanelLayout.ONE_UI -> LayoutTheme(
    layout = PanelLayout.ONE_UI,
    bg = OledBlack,
    surface = Color(0xFF0D0D10),
    keyIdle = Color(0xFF16161B),
    border = Color(0xFF202028),
    accent = Color(0xFF3E8BFF),
    accentSecondary = AvGold,
    barAccent = AvBarLavender,
    boxAccent = AvBoxAmber,
    green = Color(0xFF3CD070),
    red = AvWarnCoral,
    ink = Color.White,
    inkMuted = Color(0xFF90909A),
    inkOnAccent = Color.White,
    font = FontFamily.SansSerif,
    numericFont = FontFamily.SansSerif,
    panelShape = RoundedCornerShape(24.dp),
    keyShape = RoundedCornerShape(16.dp),
    dockShape = RoundedCornerShape(28.dp),
    uppercaseLabels = false,
    roundDpad = true,
    compactHud = false,
    heroHoursHud = false,
    quickThumbBar = false,
    airyCards = true,
  )
  PanelLayout.MONO -> LayoutTheme(
    layout = PanelLayout.MONO,
    bg = OledBlack,
    surface = Color(0xFF0A0A0C),
    keyIdle = Color(0xFF141417),
    border = Color(0xFF1E1E24),
    accent = Color(0xFFF2F2F7),
    accentSecondary = Color(0xFFC7C7D1),
    barAccent = Color(0xFFD6D6E0),
    boxAccent = Color(0xFFD6D6E0),
    green = Color(0xFF59D185),
    red = Color(0xFFEB5C5C),
    ink = Color.White,
    inkMuted = Color(0xFF84848E),
    inkOnAccent = Color.Black,
    font = FontFamily.SansSerif,
    numericFont = FontFamily.Monospace,
    panelShape = RoundedCornerShape(16.dp),
    keyShape = RoundedCornerShape(12.dp),
    dockShape = RoundedCornerShape(22.dp),
    uppercaseLabels = false,
    roundDpad = true,
    compactHud = true,
    heroHoursHud = false,
    quickThumbBar = true,
    airyCards = false,
  )
  PanelLayout.MIDNIGHT -> LayoutTheme(
    layout = PanelLayout.MIDNIGHT,
    bg = OledBlack,
    surface = Color(0xFF08090B),
    keyIdle = Color(0xFF111317),
    border = Color(0xFF1A1D24),
    accent = Color(0xFFB8C0CC),
    accentSecondary = Color(0xFFC7B08A),
    barAccent = Color(0xFFA3A8C2),
    boxAccent = Color(0xFFC7B08A),
    green = Color(0xFF61AD7D),
    red = Color(0xFFC76161),
    ink = Color(0xFFDBDDE6),
    inkMuted = Color(0xFF808794),
    inkOnAccent = Color.Black,
    font = FontFamily.SansSerif,
    numericFont = FontFamily.Monospace,
    panelShape = RoundedCornerShape(16.dp),
    keyShape = RoundedCornerShape(99.dp),
    dockShape = RoundedCornerShape(20.dp),
    uppercaseLabels = false,
    roundDpad = true,
    compactHud = true,
    heroHoursHud = false,
    quickThumbBar = true,
    airyCards = false,
  )
}

private val LocalTheme = compositionLocalOf { themeFor(PanelLayout.AV_IPHONE) }

@Composable
fun PanelPilotApp(vm: PanelPilotViewModel) {
  val ui by vm.ui.collectAsState()
  var tab by remember { mutableIntStateOf(0) }
  var showConnect by remember { mutableStateOf(false) }
  var showLayouts by remember { mutableStateOf(false) }
  val theme = remember(ui.layout, ui.paletteOverrides) { themeFor(ui.layout, ui.paletteOverrides) }

  LaunchedEffect(ui.toast, ui.wsPairing) {
    if (ui.toast != null && !ui.wsPairing) {
      delay(2800)
      vm.clearToast()
    }
  }

  CompositionLocalProvider(LocalTheme provides theme) {
    Surface(
      modifier = Modifier
        .fillMaxSize()
        .background(theme.bg)
        .windowInsetsPadding(WindowInsets.systemBars),
      color = theme.bg,
    ) {
      Box(Modifier.fillMaxSize()) {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
          TopDeckBar(
            ui = ui,
            onOpenConnect = { showConnect = true },
            onOpenLayouts = { showLayouts = true },
            onRefresh = { vm.refresh() },
          )
          Spacer(Modifier.height(8.dp))

          Box(
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth(),
          ) {
            when (tab) {
              0 -> RoomDeck(ui = ui, vm = vm, onOpenConnect = { showConnect = true })
              1 -> ControlDeck(ui = ui, vm = vm)
              2 -> RemoteDeck(ui = ui, vm = vm, onOpenConnect = { showConnect = true })
              else -> HealthAndHubScreen(ui = ui, vm = vm, onOpenConnect = { showConnect = true })
            }
          }

          Spacer(Modifier.height(8.dp))
          BottomDock(tab = tab, onSelect = { tab = it })
        }

        // Top floating toast pill (never overlaps any control buttons)
        ui.toast?.let { msg ->
          Box(
            modifier = Modifier
              .align(Alignment.TopCenter)
              .padding(top = 52.dp)
              .clip(RoundedCornerShape(99.dp))
              .background(Color(0xF5070709))
              .border(1.dp, theme.accent.copy(alpha = 0.7f), RoundedCornerShape(99.dp))
              .padding(horizontal = 14.dp, vertical = 6.dp),
          ) {
            Text(
              text = msg,
              color = theme.ink,
              fontSize = 12.sp,
              fontFamily = theme.font,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }

    if (showLayouts) {
      LayoutGalleryDialog(
        ui = ui,
        vm = vm,
        onDismiss = { showLayouts = false },
      )
    }

    if (showConnect) {
      ConnectDialog(
        ui = ui,
        onDismiss = { showConnect = false },
        onConnect = { ip, mac, tok, hubUrl, hubTok ->
          vm.connectTv(ip, tok, mac)
          if (hubUrl.isNotBlank() && (ui.enableSoundbar || ui.enableStreamBox || ui.enableRoomHeat)) {
            vm.saveHubConfig(hubUrl, hubTok)
          }
          showConnect = false
        },
        onDemoToggle = { vm.setDemoMode(it) },
        onOpenLayouts = {
          showConnect = false
          showLayouts = true
        },
        onPreset = { vm.applyQuickPreset(it) },
        onToggleSoundbar = { vm.setSoundbarEnabled(it) },
        onToggleStreamBox = { vm.setStreamBoxEnabled(it) },
        onToggleRoomHeat = { vm.setRoomHeatEnabled(it) },
        onSaveHub = { u, t -> vm.saveHubConfig(u, t) },
        onPair = { vm.pairTv() },
        onPairRemote = { vm.pairSamsungRemote(it) },
        onOpenDevMode = { vm.openTvDevMode(it) },
        onWakeBridge = { vm.wakeBridge() },
        onReacquireRoot = { vm.reacquireRoot() },
      )
    }
  }
}

@Composable
private fun TopDeckBar(
  ui: PanelPilotUiState,
  onOpenConnect: () -> Unit,
  onOpenLayouts: () -> Unit,
  onRefresh: () -> Unit,
) {
  val th = LocalTheme.current
  val haptic = LocalHapticFeedback.current
  val ledColor = when (ui.mode) {
    ConnMode.LIVE -> th.green
    ConnMode.DEMO -> th.accentSecondary
    ConnMode.STANDBY -> th.red
  }
  val pillText = when (ui.mode) {
    ConnMode.LIVE -> ui.tvIp.ifBlank { "LIVE" }
    ConnMode.DEMO -> if (th.uppercaseLabels) "DEMO · IP" else "Demo · IP"
    ConnMode.STANDBY -> if (ui.tvIp.isNotBlank()) "${ui.tvIp} · OFF" else "Set IP"
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(40.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = if (th.uppercaseLabels) "PANELPILOT" else "PanelPilot",
      color = th.ink,
      fontSize = if (th.uppercaseLabels) 14.sp else 18.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = th.font,
      letterSpacing = if (th.uppercaseLabels) 1.3.sp else 0.sp,
    )
    if (ui.lastLatencyMs != null) {
      Spacer(Modifier.width(6.dp))
      Text(
        text = "${ui.lastLatencyMs}ms",
        color = th.inkMuted,
        fontSize = 11.sp,
        fontFamily = th.numericFont,
      )
    }
    Spacer(Modifier.weight(1f))
    // Layout Gallery picker pill (8 layouts)
    Box(
      modifier = Modifier
        .clip(th.keyShape)
        .background(th.accent.copy(alpha = 0.14f))
        .border(1.dp, th.accent.copy(alpha = 0.55f), th.keyShape)
        .clickable {
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onOpenLayouts()
        }
        .padding(horizontal = 9.dp, vertical = 6.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = if (th.uppercaseLabels) "${ui.layout.shortLabel.uppercase()} ▾" else "${ui.layout.shortLabel} ▾",
        color = th.accent,
        fontSize = 11.sp,
        fontFamily = th.font,
        fontWeight = FontWeight.Bold,
      )
    }
    Spacer(Modifier.width(5.dp))
    Row(
      modifier = Modifier
        .clip(th.keyShape)
        .background(th.surface)
        .border(1.dp, th.border, th.keyShape)
        .clickable { onOpenConnect() }
        .padding(horizontal = 9.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        Modifier
          .size(7.dp)
          .clip(CircleShape)
          .background(ledColor),
      )
      Spacer(Modifier.width(5.dp))
      Text(
        text = pillText,
        color = th.ink,
        fontSize = 11.sp,
        fontFamily = th.numericFont,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )
    }
    Spacer(Modifier.width(5.dp))
    Box(
      modifier = Modifier
        .clip(th.keyShape)
        .background(th.surface)
        .border(1.dp, th.border, th.keyShape)
        .clickable { onRefresh() }
        .padding(horizontal = 8.dp, vertical = 6.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = "↻",
        color = th.inkMuted,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
      )
    }
  }
}

private val SWATCH_COLORS = listOf(
  "#5C9EFF", "#0A84FF", "#38BDF8", "#35C8E8", "#4DD980",
  "#B37AFF", "#BF5AF2", "#FF9E1A", "#FFD14D", "#F2F2F7",
)

@Composable
private fun LayoutGalleryDialog(
  ui: PanelPilotUiState,
  vm: PanelPilotViewModel,
  onDismiss: () -> Unit,
) {
  val th = LocalTheme.current
  val ctx = LocalContext.current
  val current = ui.layout
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = OledBlack,
    tonalElevation = 0.dp,
    titleContentColor = th.ink,
    textContentColor = th.ink,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Layouts & Colors", fontFamily = th.font, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Box(
            modifier = Modifier
              .clip(th.keyShape)
              .background(th.keyIdle)
              .border(1.dp, th.border, th.keyShape)
              .clickable { vm.setLayout(current.prev()) }
              .padding(horizontal = 10.dp, vertical = 4.dp),
          ) { Text("◀", color = th.ink, fontSize = 12.sp) }
          Box(
            modifier = Modifier
              .clip(th.keyShape)
              .background(th.keyIdle)
              .border(1.dp, th.border, th.keyShape)
              .clickable { vm.setLayout(current.next()) }
              .padding(horizontal = 10.dp, vertical = 4.dp),
          ) { Text("▶", color = th.ink, fontSize = 12.sp) }
        }
      }
    },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(9.dp),
      ) {
        // 1. One-tap Color Palette Presets
        ControlBlock(label = "COLOR PALETTES") {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            COLOR_PALETTE_PRESETS.chunked(3).forEach { row ->
              Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEach { preset ->
                  Column(
                    modifier = Modifier
                      .weight(1f)
                      .clip(RoundedCornerShape(10.dp))
                      .background(th.keyIdle)
                      .border(1.dp, th.border, RoundedCornerShape(10.dp))
                      .clickable { vm.applyPalettePreset(preset) }
                      .padding(vertical = 7.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                  ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                      listOf(preset.tvHex, preset.barHex, preset.boxHex, preset.goldHex).forEach { hex ->
                        Box(
                          Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(parseHexColor(hex) ?: th.accent),
                        )
                      }
                    }
                    Text(preset.name, color = th.ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                  }
                }
              }
            }
          }
        }

        // 2. Live Per-Device Color Tuner + Card Tint Slider
        ControlBlock(label = "TUNE COLORS LIVE") {
          Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            ColorSwatchRow("TV", th.accent) { hex -> vm.updatePalette { it.copy(tvHex = hex) } }
            ColorSwatchRow("BAR", th.barAccent) { hex -> vm.updatePalette { it.copy(barHex = hex) } }
            ColorSwatchRow("BOX", th.boxAccent) { hex -> vm.updatePalette { it.copy(boxHex = hex) } }
            ColorSwatchRow("GOLD", th.accentSecondary) { hex -> vm.updatePalette { it.copy(goldHex = hex) } }

            val curAlpha = if (ui.paletteOverrides.surfaceAlpha > 0f) ui.paletteOverrides.surfaceAlpha else 0.06f
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Text("Card", color = th.inkMuted, fontSize = 10.sp, modifier = Modifier.width(34.dp))
              Slider(
                value = curAlpha,
                onValueChange = { a -> vm.updatePalette { it.copy(surfaceAlpha = a) } },
                valueRange = 0.03f..0.15f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = th.accent, activeTrackColor = th.accent, inactiveTrackColor = Color(0xFF1A1A20)),
              )
              Text("${(curAlpha * 100).roundToInt()}%", color = th.ink, fontSize = 10.sp, fontFamily = th.numericFont)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              DeckKey(
                text = "COPY HEX",
                active = false,
                enabled = true,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = {
                  val summary = "TV=${th.accent.toHexString()} BAR=${th.barAccent.toHexString()} BOX=${th.boxAccent.toHexString()} GOLD=${th.accentSecondary.toHexString()} CARD=${(curAlpha * 100).roundToInt()}%"
                  val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                  cm.setPrimaryClip(ClipData.newPlainText("PanelPilot Palette", summary))
                },
              )
              DeckKey(
                text = "RESET",
                active = false,
                enabled = ui.paletteOverrides.hasOverrides,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = { vm.resetPalette() },
              )
            }
          }
        }

        // 3. 8 Layout Structure Presets
        PanelLayout.entries.forEach { opt ->
          val preview = themeFor(opt)
          val selected = opt == current
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(preview.panelShape)
              .background(if (selected) preview.accent.copy(alpha = 0.16f) else preview.surface)
              .border(1.dp, if (selected) preview.accent else preview.border, preview.panelShape)
              .clickable { vm.setLayout(opt) }
              .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
          ) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
              Box(Modifier.size(9.dp).clip(CircleShape).background(preview.accent))
              Box(Modifier.size(9.dp).clip(CircleShape).background(preview.barAccent))
              Box(Modifier.size(9.dp).clip(CircleShape).background(preview.boxAccent))
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = opt.label,
                color = if (selected) preview.accent else th.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = preview.font,
              )
              Text(
                text = opt.subtitle,
                color = th.inkMuted,
                fontSize = 10.sp,
                lineHeight = 12.sp,
              )
            }
            if (selected) {
              Text("✓", color = preview.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text("DONE", color = th.accent, fontFamily = th.font, fontWeight = FontWeight.Bold)
      }
    },
  )
}

@Composable
private fun ColorSwatchRow(
  label: String,
  current: Color,
  onPick: (String) -> Unit,
) {
  val th = LocalTheme.current
  val curHex = current.toHexString()
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(label, color = current, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(34.dp))
    SWATCH_COLORS.forEach { hex ->
      val c = parseHexColor(hex) ?: th.accent
      val picked = curHex.equals(hex, ignoreCase = true)
      Box(
        modifier = Modifier
          .size(if (picked) 20.dp else 17.dp)
          .clip(CircleShape)
          .background(c)
          .border(if (picked) 2.dp else 0.5.dp, if (picked) Color.White else Color.White.copy(alpha = 0.25f), CircleShape)
          .clickable { onPick(hex) },
      )
    }
  }
}

@Composable
private fun RoomDeck(ui: PanelPilotUiState, vm: PanelPilotViewModel, onOpenConnect: () -> Unit) {
  val th = LocalTheme.current
  val haptic = LocalHapticFeedback.current
  val isAwake = (ui.mode == ConnMode.LIVE) || (ui.mode == ConnMode.DEMO && ui.demoPowerOn)
  val s = ui.status
  val t = ui.telemetry
  val b = ui.soundbar
  val c = ui.streamBox
  val hrsText = t.panelHours?.let { String.format(Locale.US, "%,d", it.roundToInt()) + "h" } ?: "--"
  val tempText = t.socTempC?.let { "${it.roundToInt()}°C" } ?: "--"
  var barLiveVol by remember(b.volume) { mutableIntStateOf(b.volume) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(if (th.airyCards) 9.dp else 7.dp),
  ) {
    // 1. Unified Signal Chain Strip (Box -> TV -> Bar)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(th.panelShape)
        .background(th.surface)
        .border(1.dp, th.border, th.panelShape)
        .clickable { onOpenConnect() }
        .padding(horizontal = 8.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        if (ui.enableStreamBox) {
          RoomChainNode(
            title = "Box",
            accent = th.boxAccent,
            ok = c.ok,
            top = if (c.awake) c.hdrMode.ifBlank { "Awake" } else "Asleep",
            bottom = c.topApp.ifBlank { "Standby" },
            modifier = Modifier.weight(1f),
          )
          Text("→", color = th.inkMuted.copy(alpha = 0.65f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        RoomChainNode(
          title = "TV",
          accent = th.accent,
          ok = ui.mode == ConnMode.DEMO || ui.mode == ConnMode.LIVE,
          top = if (isAwake) (if (s.ok) s.shortModeLabel() else "On") else "Standby",
          bottom = ui.source.uppercase(),
          modifier = Modifier.weight(1f),
        )
        if (ui.enableSoundbar) {
          Text("→", color = th.inkMuted.copy(alpha = 0.65f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
          RoomChainNode(
            title = "Bar",
            accent = th.barAccent,
            ok = b.ok,
            top = if (b.on) b.inputLabel() else "Off",
            bottom = if (b.on) (if (b.muted) "Muted" else "Vol ${b.volume}") else "",
            modifier = Modifier.weight(1f),
          )
        }
      }
      Text(
        text = "Panel $hrsText · SoC $tempText · ${if (isAwake && s.ok) s.hdrLabel() else "Standby"}",
        color = th.inkMuted,
        fontSize = 10.sp,
        fontFamily = th.numericFont,
      )
    }

    // 2. HDR & Modes Card (Streaming Box HDR flag -> Samsung TV switches automatically + TV HDR/Peak)
    ControlBlock(
      label = "HDR & MODES",
      rightLabel = if (s.ok) s.hdrLabel() else "STBY",
      rightColor = if (s.isHdrActive()) th.accentSecondary else th.green,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (ui.enableStreamBox) {
          Text(
            text = c.hdrHandshakeSummary(s.hdrLabel(), s.ok, ui.canControlHub),
            color = if (ui.canControlHub) th.inkMuted else th.boxAccent,
            fontSize = 10.sp,
            fontFamily = th.numericFont,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("BOX HDR", color = th.boxAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(50.dp))
            listOf("SDR" to "off", "HLG" to "hlg", "PQ" to "hdr").forEach { (name, m) ->
              DeckKey(name, active = c.boostMode == m, enabled = ui.canControlHub, compact = true, accentOverride = th.boxAccent, modifier = Modifier.weight(1f)) {
                vm.boxSetBoost(m)
              }
            }
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
          Text("TV PEAK", color = th.accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(50.dp))
          listOf("Off" to 0, "Med" to 1, "High" to 2).forEach { (name, v) ->
            DeckKey(name, active = s.peakBrightness == v, enabled = ui.canWrite, compact = true, accentOverride = th.accent, modifier = Modifier.weight(1f)) {
              vm.setAvoc("Peak Brightness", name, "SetPeakBrightness", listOf(v, 0)) { it.copy(peakBrightness = v) }
            }
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
          Text("GAME", color = th.accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(50.dp))
          listOf("Off" to 0, "Basic" to 1, "Adv" to 2).forEach { (name, v) ->
            DeckKey(name, active = s.hdr10PlusGaming == v, enabled = ui.canWrite, compact = true, accentOverride = th.accent, modifier = Modifier.weight(1f)) {
              vm.setAvoc("HDR10+ Gaming", name, "SetHdr10PlusGaming", listOf(v)) { it.copy(hdr10PlusGaming = v) }
            }
          }
          DeckKey("HGiG", active = s.hgigMode == 1, enabled = ui.canWrite, compact = true, accentOverride = th.accent, modifier = Modifier.weight(1f)) {
            val next = if (s.hgigMode == 1) 0 else 1
            vm.setAvoc("HGiG", if (next == 1) "On" else "Off", "SetHgigMode", listOf(0, next)) { it.copy(hgigMode = next) }
          }
        }
      }
    }

    // 6a. Personal AVOC Bridge & Root Quick Controls (stripped when ENABLE_PERSONAL_ROOT = false)
    if (ENABLE_PERSONAL_ROOT) {
      val hr = ui.hubRoot
      val rootOk = ui.mode == ConnMode.DEMO || hr.hubRootOk == true
      val bridgeOk = ui.mode == ConnMode.DEMO || hr.bridgeLive
      val badge = hr.summaryBadge(hubLinked = ui.hubLinked, isDemo = ui.mode == ConnMode.DEMO)
      val badgeColor = when {
        rootOk && bridgeOk -> th.green
        bridgeOk || rootOk -> th.accentSecondary
        else -> th.red
      }
      ControlBlock(
        label = "BRIDGE & ROOT (:47812)",
        rightLabel = badge,
        rightColor = badgeColor,
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DeckKey(
            text = if (ui.wakingBridge) "WAKING..." else "WAKE :47812",
            active = !bridgeOk && ui.canControlHub && !ui.wakingBridge,
            enabled = ui.canControlHub && !ui.wakingBridge,
            compact = true,
            accentOverride = if (bridgeOk) th.green else th.accentSecondary,
            modifier = Modifier.weight(1f),
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              vm.wakeBridge()
            },
          )
          DeckKey(
            text = if (ui.acquiringRoot) "ROOTING..." else "RE-ROOT TV",
            active = hr.hubRootOk == false && ui.canControlHub && !ui.acquiringRoot,
            enabled = ui.canControlHub && !ui.acquiringRoot,
            compact = true,
            accentOverride = if (rootOk) th.accent else th.red,
            modifier = Modifier.weight(1f),
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              vm.reacquireRoot()
            },
          )
        }
      }
    }

    // 3. Movie Mode Prominent Gold CTA
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(42.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(th.accentSecondary)
        .clickable {
          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
          vm.movieMode()
        },
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = if (th.uppercaseLabels) "MOVIE MODE" else "Movie mode",
        color = Color.Black,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = th.font,
      )
    }

    // 4. Soundbar Quick Card (lavender accent, live slider + ±1/±5 + inputs + Fix)
    if (ui.enableSoundbar) {
      ControlBlock(
        label = b.name.uppercase(),
        rightLabel = if (b.on) (if (b.muted) "MUTED" else "${b.inputLabel()} · VOL ${b.volume}") else "STANDBY",
        rightColor = if (b.on) (if (b.muted) th.red else th.barAccent) else th.inkMuted,
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoundActionKey(
              text = "⏻",
              size = 36.dp,
              accent = th.barAccent,
              filled = b.on,
              enabled = ui.canControlHub,
              onClick = { vm.barTogglePower() },
            )
            RoundActionKey(
              text = if (b.muted) "🔇" else "🔊",
              size = 36.dp,
              accent = if (b.muted) th.red else th.barAccent,
              filled = b.muted,
              enabled = ui.canControlHub && b.on,
              onClick = { vm.barToggleMute() },
            )
              TapJumpVolumeBar(
              value = barLiveVol,
              maxValue = b.maxVolume.coerceAtLeast(10),
              accent = th.barAccent,
              trackBg = Color(0xFF1A1A20),
              enabled = ui.canControlHub && b.on,
              modifier = Modifier.weight(1f),
              onLiveChange = { barLiveVol = it },
              onCommit = { target ->
                barLiveVol = target
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                vm.barSetVolume(target)
              },
            )
            Text(
              text = "$barLiveVol",
              color = th.ink,
              fontSize = 17.sp,
              fontWeight = FontWeight.Bold,
              fontFamily = th.numericFont,
              modifier = Modifier.width(30.dp),
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(-5, -1, 1, 5).forEach { d ->
              DeckKey(
                text = if (d > 0) "+$d" else "$d",
                active = false,
                enabled = ui.canControlHub && b.on,
                compact = true,
                accentOverride = th.barAccent,
                modifier = Modifier.weight(1f),
              ) { vm.barStepVolume(d) }
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            b.inputs.take(4).forEach { inp ->
              val lbl = when (inp.lowercase()) {
                "tv", "earc", "extinput:tv" -> "eARC"
                "hdmi1", "extinput:hdmi?port=1" -> "HDMI1"
                "hdmi2", "extinput:hdmi?port=2" -> "HDMI2"
                "bt", "bluetooth", "extinput:btaudio" -> "BT"
                else -> inp.uppercase()
              }
              DeckKey(
                text = lbl,
                active = b.input.equals(inp, ignoreCase = true),
                enabled = ui.canControlHub && b.on,
                compact = true,
                accentOverride = th.barAccent,
                modifier = Modifier.weight(1f),
              ) { vm.barSelectInput(inp) }
            }
            DeckKey("Fix", active = false, enabled = ui.canControlHub && b.on, compact = true, accentOverride = th.barAccent, modifier = Modifier.weight(0.9f)) {
              vm.barFixCutout()
            }
          }
        }
      }
    }

    // 5. Streaming Box Quick Card (amber accent, circular transport + Home/Back + PCM FX)
    if (ui.enableStreamBox) {
      ControlBlock(
        label = c.mediaTitle.ifBlank { c.name }.uppercase(),
        rightLabel = if (c.awake) c.topApp.ifBlank { "AWAKE" }.uppercase() else "ASLEEP",
        rightColor = if (c.awake) th.boxAccent else th.inkMuted,
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RoundActionKey("⏻", size = 38.dp, accent = th.boxAccent, filled = c.awake, enabled = ui.canControlHub) { vm.boxTogglePower() }
            RoundActionKey("◄◄", size = 44.dp, accent = th.boxAccent, enabled = ui.canControlHub && c.awake) { vm.boxKey("rewind", "Rewind") }
            RoundActionKey("▶❚❚", size = 52.dp, accent = th.boxAccent, filled = true, enabled = ui.canControlHub && c.awake) { vm.boxKey("play_pause", "Play/Pause") }
            RoundActionKey("►►", size = 44.dp, accent = th.boxAccent, enabled = ui.canControlHub && c.awake) { vm.boxKey("fast_forward", "Fast Forward") }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            DeckKey("Back", active = false, enabled = ui.canControlHub && c.awake, compact = true, accentOverride = th.boxAccent, modifier = Modifier.weight(1f)) { vm.boxKey("back", "Back") }
            DeckKey("Home", active = false, enabled = ui.canControlHub && c.awake, compact = true, accentOverride = th.boxAccent, modifier = Modifier.weight(1f)) { vm.boxKey("home", "Home") }
            DeckKey("Menu", active = false, enabled = ui.canControlHub && c.awake, compact = true, accentOverride = th.boxAccent, modifier = Modifier.weight(1f)) { vm.boxKey("menu", "Menu") }
            if (c.pcmfxInstalled) {
              DeckKey("PCM FX", active = c.pcmfxEnabled, enabled = ui.canControlHub, compact = true, accentOverride = th.boxAccent, modifier = Modifier.weight(1.1f)) { vm.boxSetPcmfx(!c.pcmfxEnabled) }
            }
          }
        }
      }
    }

    // 6. Samsung TV Quick Card (sky blue accent, Power + HDMI 1-4 + Game/Movie/FMM/HGiG)
    ControlBlock(
      label = ui.tvModel.ifBlank { "SAMSUNG TV" }.uppercase(),
      rightLabel = if (isAwake) "${s.shortModeLabel()} · ${ui.source.uppercase()}" else "STANDBY",
      rightColor = if (isAwake) th.accent else th.inkMuted,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
          RoundActionKey("⏻", size = 34.dp, accent = th.accent, filled = isAwake, enabled = true) {
            if (isAwake) vm.powerOff() else vm.powerOn()
          }
          listOf("hdmi1", "hdmi2", "hdmi3", "hdmi4").forEach { src ->
            DeckKey(src.uppercase(), active = ui.source == src, enabled = true, compact = true, accentOverride = th.accent, modifier = Modifier.weight(1f)) {
              vm.selectSource(src)
            }
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
          DeckKey("Game", active = s.gameMode == 1, enabled = ui.canWrite, compact = true, accentOverride = th.accent, modifier = Modifier.weight(1f)) {
            val next = if (s.gameMode == 1) 0 else 1
            vm.setAvoc("Game Mode", if (next == 1) "On" else "Off", "SetGameMode", listOf(0, next)) { it.copy(gameMode = next) }
          }
          DeckKey("Movie", active = s.pictureMode == 65538, enabled = ui.canWrite, compact = true, accentOverride = th.accent, modifier = Modifier.weight(1f)) {
            vm.setAvoc("Picture Mode", "Movie", "SetPictureMode", listOf(65538, 0)) { it.copy(pictureMode = 65538) }
          }
          DeckKey("FMM", active = s.pictureMode == 655360 || s.pictureMode == 655361, enabled = ui.canWrite, compact = true, accentOverride = th.accent, modifier = Modifier.weight(1f)) {
            vm.setAvoc("Picture Mode", "FMM", "SetPictureMode", listOf(655360, 0)) { it.copy(pictureMode = 655360) }
          }
          DeckKey("HGiG", active = s.hgigMode == 1, enabled = ui.canWrite, compact = true, accentOverride = th.accent, modifier = Modifier.weight(1f)) {
            val next = if (s.hgigMode == 1) 0 else 1
            vm.setAvoc("HGiG", if (next == 1) "On" else "Off", "SetHgigMode", listOf(0, next)) { it.copy(hgigMode = next) }
          }
        }
      }
    }

    // 6a. Personal AVOC Bridge & Root Quick Controls (stripped when ENABLE_PERSONAL_ROOT = false)
    if (ENABLE_PERSONAL_ROOT) {
      val hr = ui.hubRoot
      val rootOk = ui.mode == ConnMode.DEMO || hr.hubRootOk == true
      val bridgeOk = ui.mode == ConnMode.DEMO || hr.bridgeLive
      val badge = hr.summaryBadge(hubLinked = ui.hubLinked, isDemo = ui.mode == ConnMode.DEMO)
      val badgeColor = when {
        rootOk && bridgeOk -> th.green
        bridgeOk || rootOk -> th.accentSecondary
        else -> th.red
      }
      ControlBlock(
        label = "BRIDGE & ROOT (:47812)",
        rightLabel = badge,
        rightColor = badgeColor,
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DeckKey(
            text = if (ui.wakingBridge) "WAKING..." else "WAKE :47812",
            active = !bridgeOk && ui.canControlHub && !ui.wakingBridge,
            enabled = ui.canControlHub && !ui.wakingBridge,
            compact = true,
            accentOverride = if (bridgeOk) th.green else th.accentSecondary,
            modifier = Modifier.weight(1f),
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              vm.wakeBridge()
            },
          )
          DeckKey(
            text = if (ui.acquiringRoot) "ROOTING..." else "RE-ROOT TV",
            active = hr.hubRootOk == false && ui.canControlHub && !ui.acquiringRoot,
            enabled = ui.canControlHub && !ui.acquiringRoot,
            compact = true,
            accentOverride = if (rootOk) th.accent else th.red,
            modifier = Modifier.weight(1f),
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              vm.reacquireRoot()
            },
          )
        }
      }
    }

    // 6b. Modular Room Heat Card (off by default for public/TV-only; toggleable in Quick Setup)
    if (ui.enableRoomHeat) {
      val h = ui.roomHeat
      val warmAccent = Color(0xFFFF6B35)
      val badge = if (h.isOn) (if (h.level == "freezing") "MAX" else "COZY") else "OFF"
      ControlBlock(
        label = "ROOM HEAT",
        rightLabel = badge,
        rightColor = if (h.isOn) warmAccent else th.inkMuted,
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
          Text(h.summary, color = th.inkMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            DeckKey("Off", active = !h.isOn, enabled = ui.canControlHub, compact = true, accentOverride = warmAccent, modifier = Modifier.weight(1f)) {
              vm.heatSet("off", null, "Room Heat: Cooling down")
            }
            DeckKey("Cozy", active = h.isOn && h.level != "freezing", enabled = ui.canControlHub, compact = true, accentOverride = warmAccent, modifier = Modifier.weight(1f)) {
              vm.heatSet("on", "cozy", "Room Heat: Cozy")
            }
            DeckKey("Max", active = h.isOn && h.level == "freezing", enabled = ui.canControlHub, compact = true, accentOverride = warmAccent, modifier = Modifier.weight(1f)) {
              vm.heatSet("on", "freezing", "Room Heat: Max")
            }
            DeckKey("Stop", active = false, enabled = ui.canControlHub && h.isOn, compact = true, accentOverride = th.red, modifier = Modifier.weight(1f)) {
              vm.heatSet("stop", null, "Room Heat: Stopped")
            }
          }
        }
      }
    }

    // 7. Quick 1-tap Room Module Presets (TV Only / TV + Bar / Full Room)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      dev.thepsychdr.panelpilot.net.QuickSetupPreset.entries.forEach { preset ->
        DeckKey(
          text = preset.label,
          active = ui.activePreset == preset,
          enabled = true,
          compact = true,
          modifier = Modifier.weight(1f),
          onClick = { vm.applyQuickPreset(preset) },
        )
      }
    }
  }
}

@Composable
private fun RoomChainNode(
  title: String,
  accent: Color,
  ok: Boolean,
  top: String,
  bottom: String,
  modifier: Modifier = Modifier,
) {
  val th = LocalTheme.current
  Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
      Text(title, color = th.inkMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFamily = th.font)
      Box(Modifier.size(6.dp).clip(CircleShape).background(if (ok) th.green else th.red))
    }
    Text(top, color = th.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = th.font, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (bottom.isNotBlank()) {
      Text(bottom, color = th.inkMuted, fontSize = 10.sp, fontFamily = th.numericFont, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

@Composable
private fun RoundActionKey(
  text: String,
  size: Dp,
  accent: Color,
  filled: Boolean = false,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  val th = LocalTheme.current
  Box(
    modifier = Modifier
      .size(size)
      .clip(CircleShape)
      .background(if (filled) accent.copy(alpha = 0.92f) else th.keyIdle)
      .border(1.dp, if (filled) accent else th.border, CircleShape)
      .clickable(enabled = enabled) { onClick() },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      color = if (filled) Color.Black else if (enabled) accent else th.inkMuted.copy(alpha = 0.45f),
      fontSize = if (size >= 50.dp) 13.sp else 12.sp,
      fontWeight = FontWeight.Bold,
    )
  }
}

@Composable
private fun TapJumpVolumeBar(
  value: Int,
  maxValue: Int,
  accent: Color,
  trackBg: Color,
  enabled: Boolean,
  modifier: Modifier = Modifier,
  onLiveChange: (Int) -> Unit,
  onCommit: (Int) -> Unit,
) {
  val clampedMax = maxValue.coerceAtLeast(1)
  val frac = (value.coerceIn(0, clampedMax).toFloat() / clampedMax.toFloat())
  var liveTarget by remember(value) { mutableIntStateOf(value) }

  BoxWithConstraints(
    modifier = modifier
      .height(38.dp)
      .pointerInput(enabled, clampedMax) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false)
          fun xToVol(x: Float): Int {
            val pct = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            return (pct * clampedMax).roundToInt()
          }
          liveTarget = xToVol(down.position.x)
          onLiveChange(liveTarget)
          down.consume()
          while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
              liveTarget = xToVol(change.position.x)
              change.consume()
              onCommit(liveTarget)
              break
            }
            val moved = xToVol(change.position.x)
            if (moved != liveTarget) {
              liveTarget = moved
              onLiveChange(moved)
            }
            change.consume()
          }
        }
      },
    contentAlignment = Alignment.CenterStart,
  ) {
    val trackWidth = maxWidth
    val thumbSize = 20.dp
    val thumbOffset = ((trackWidth - thumbSize) * frac).coerceAtLeast(0.dp)
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(8.dp)
        .clip(CircleShape)
        .background(trackBg),
    )
    Box(
      modifier = Modifier
        .fillMaxWidth(frac.coerceAtLeast(0.04f))
        .height(8.dp)
        .clip(CircleShape)
        .background(if (enabled) accent else accent.copy(alpha = 0.35f)),
    )
    Box(
      modifier = Modifier
        .padding(start = thumbOffset)
        .size(thumbSize)
        .clip(CircleShape)
        .background(if (enabled) Color.White else Color.White.copy(alpha = 0.45f)),
    )
  }
}

/**
 * Zero-scroll primary remote deck: panel health strip, input selector, all 6 Game Bar / Picture
 * controls, and OLED Screensaver Work Mode fit simultaneously above the fold.
 */
@Composable
private fun ControlDeck(ui: PanelPilotUiState, vm: PanelPilotViewModel) {
  val th = LocalTheme.current
  val haptic = LocalHapticFeedback.current
  val t = ui.telemetry
  val s = ui.status

  val isAwake = (ui.mode == ConnMode.LIVE) || (ui.mode == ConnMode.DEMO && ui.demoPowerOn)
  val badHealth = (t.pmicErrors ?: 0) > 0 || (t.micomErrors ?: 0) >= 5 || t.shortCompPass == false || t.longCompPass == false
  val hrsText = t.panelHours?.let { String.format(Locale.US, "%,d", it.roundToInt()) + "h" } ?: "--"
  val prText = if (t.shortComps != null || t.longComps != null) "${t.shortComps ?: "-"} / ${t.longComps ?: "-"}" else "--"
  val tempText = t.socTempC?.let { "${it.roundToInt()}°C" } ?: "--"
  val statusText = if (!isAwake || !t.ok) "STBY" else if (badHealth) "WARN" else "CLEAR"
  val statusColor = if (!isAwake || !t.ok) th.red else if (badHealth) th.red else th.green

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(if (th.airyCards) 8.dp else 6.dp),
  ) {
    // 1. Instrument Strip (compact HUD in Mono/Midnight, Hero Panel Hours in PP iOS/Web, 4-cell hardware strip otherwise)
    if (th.compactHud) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(th.panelShape)
          .background(th.surface)
          .border(1.dp, th.border, th.panelShape)
          .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          SignalChip(if (isAwake && s.ok) s.hdrLabel() else "STBY", accent = if (isAwake && s.isHdrActive()) th.accentSecondary else th.green)
          SignalChip(if (isAwake && s.ok) s.shortModeLabel() else (ui.tvModel.ifBlank { "OLED" }), accent = th.ink)
        }
        Text(
          text = "$hrsText · $tempText · $statusText",
          color = statusColor,
          fontSize = 11.sp,
          fontWeight = FontWeight.SemiBold,
          fontFamily = th.numericFont,
        )
      }
    } else if (th.heroHoursHud) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(th.panelShape)
          .background(th.surface)
          .border(1.dp, th.border, th.panelShape)
          .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom,
        ) {
          Column {
            Text(
              text = hrsText,
              color = th.accent,
              fontSize = 30.sp,
              fontWeight = FontWeight.Bold,
              fontFamily = th.numericFont,
            )
            Text(
              text = "Panel Hours · PR $prText",
              color = th.inkMuted,
              fontSize = 11.sp,
              fontFamily = th.font,
            )
          }
          Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
              SignalChip(if (isAwake && s.ok) s.hdrLabel() else "STBY", accent = if (isAwake && s.isHdrActive()) th.accentSecondary else th.green)
              SignalChip(if (isAwake && s.ok) s.shortModeLabel() else "OFF", accent = th.ink)
            }
            Text(
              text = "SoC $tempText · $statusText",
              color = statusColor,
              fontSize = 11.sp,
              fontWeight = FontWeight.SemiBold,
              fontFamily = th.numericFont,
            )
          }
        }
      }
    } else {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(th.panelShape)
          .background(th.surface)
          .border(1.dp, th.border, th.panelShape)
          .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        MetricCell(label = "PANEL HRS", value = hrsText, valueColor = th.ink, modifier = Modifier.weight(1.25f))
        VerticalDividerHairline()
        MetricCell(label = "PR S/L", value = prText, valueColor = th.ink, modifier = Modifier.weight(1.05f))
        VerticalDividerHairline()
        MetricCell(label = "SOC", value = tempText, valueColor = th.ink, modifier = Modifier.weight(0.75f))
        VerticalDividerHairline()
        MetricCell(label = "HEALTH", value = statusText, valueColor = statusColor, modifier = Modifier.weight(0.85f))
      }

      // 2. Live On-Screen Signal Bar
      SignalTelemetryBar(s = s, isAwake = isAwake, tvModel = ui.tvModel)
    }

    // 3. Power On / Standby Rocker (zero scroll, top thumb reach)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      PowerKey(
        text = "POWER ON",
        accent = SignalGreen,
        active = isAwake,
        modifier = Modifier.weight(1f),
        onClick = {
          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
          vm.powerOn()
        },
      )
      PowerKey(
        text = "STANDBY",
        accent = SignalRed,
        active = !isAwake,
        modifier = Modifier.weight(1f),
        onClick = {
          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
          vm.powerOff()
        },
      )
    }

    // 3. HDMI Input Source Selector
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      listOf("hdmi1", "hdmi2", "hdmi3", "hdmi4").forEach { src ->
        val active = ui.source == src
        DeckKey(
          text = src.uppercase(),
          active = active,
          enabled = true,
          compact = true,
          modifier = Modifier.weight(1f),
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            vm.selectSource(src)
          },
        )
      }
    }

    // 3. Tactile Game Bar & Picture Deck (all above fold, zero scroll)
    ControlRow(
      label = "GAME MODE",
      options = listOf("OFF" to 0, "ON" to 1, "AUTO" to 2),
      selected = s.gameMode,
      enabled = ui.canWrite,
      onPick = { name, v ->
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        vm.setAvoc("Game Mode", name, "SetGameMode", listOf(0, v)) { it.copy(gameMode = v) }
      },
    )

    ControlRow(
      label = "HDR10+ GAMING",
      options = listOf("OFF" to 0, "BASIC" to 1, "ADV" to 2),
      selected = s.hdr10PlusGaming,
      enabled = ui.canWrite,
      onPick = { name, v ->
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        vm.setAvoc("HDR10+ Gaming", name, "SetHdr10PlusGaming", listOf(v)) { it.copy(hdr10PlusGaming = v) }
      },
    )

    // Split row: HGiG (left) + HDMI Black Level (right)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      ControlBlock(
        label = "HGIG",
        modifier = Modifier.weight(0.85f),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
          listOf("OFF" to 0, "ON" to 1).forEach { (name, v) ->
            DeckKey(
              text = name,
              active = s.hgigMode == v,
              enabled = ui.canWrite,
              modifier = Modifier.weight(1f),
              onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                vm.setAvoc("HGiG", name, "SetHgigMode", listOf(0, v)) { it.copy(hgigMode = v) }
              },
            )
          }
        }
      }
      ControlBlock(
        label = "HDMI BLACK",
        modifier = Modifier.weight(1.35f),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
          listOf("NORM" to 0, "LOW" to 1, "AUTO" to 2).forEach { (name, v) ->
            DeckKey(
              text = name,
              active = s.hdmiBlackLevel == v,
              enabled = ui.canWrite,
              modifier = Modifier.weight(1f),
              onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                vm.setAvoc("HDMI Black", name, "SetHdmiBlackLevel", listOf(v, 1)) { it.copy(hdmiBlackLevel = v) }
              },
            )
          }
        }
      }
    }

    ControlRow(
      label = "PEAK BRIGHTNESS",
      options = listOf("OFF" to 0, "MED" to 1, "HIGH" to 2),
      selected = s.peakBrightness,
      enabled = ui.canWrite,
      onPick = { name, v ->
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        vm.setAvoc("Peak Brightness", name, "SetPeakBrightness", listOf(v, 0)) { it.copy(peakBrightness = v) }
      },
    )

    ControlBlock(
      label = "PICTURE MODE",
      rightLabel = s.shortModeLabel().takeIf { it != "--" },
      rightColor = SignalAmber,
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        listOf("GAME" to 65547, "MOVIE" to 65538, "FMM" to 655360, "STD" to 65537, "NAT" to 65542).forEach { (name, v) ->
          val active = s.pictureMode == v || (v == 655360 && s.pictureMode == 655361)
          DeckKey(
            text = name,
            active = active,
            enabled = ui.canWrite,
            compact = true,
            modifier = Modifier.weight(1f),
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              vm.setAvoc("Picture Mode", name, "SetPictureMode", listOf(v, 0)) { it.copy(pictureMode = v) }
            },
          )
        }
      }
    }

    // 4. OLED Screensaver Work Mode (always visible at bottom of control deck)
    val workOn = t.screensaverMode == "work"
    val rem = t.screensaverWorkRemainingSec ?: 0
    val workBadge = if (workOn && rem > 0) "HOLD ${rem / 60}:${"%02d".format(rem % 60)}" else if (workOn) "WORK ON" else "NORMAL"
    ControlBlock(
      label = "OLED SCREENSAVER",
      rightLabel = workBadge,
      rightColor = if (workOn) SignalAmber else InkMuted,
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DeckKey(
          text = "NORMAL",
          active = !workOn,
          enabled = ui.canWrite,
          modifier = Modifier.weight(1f),
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            vm.setScreensaver(work = false)
          },
        )
        DeckKey(
          text = "HOLD 2M",
          active = workOn && rem in 1..120,
          enabled = ui.canWrite,
          modifier = Modifier.weight(1f),
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            vm.setScreensaver(work = true, minutes = 2)
          },
        )
        DeckKey(
          text = "HOLD 20M",
          active = workOn && rem > 120,
          enabled = ui.canWrite,
          modifier = Modifier.weight(1f),
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            vm.setScreensaver(work = true, minutes = 20)
          },
        )
      }
    }

    // Studio / Cinema layout bonus: 1-tap thumb-zone quick nav/volume strip right on Control Deck
    if (th.quickThumbBar) {
      val remoteReady = ui.mode == ConnMode.DEMO || ui.tvIp.isNotBlank() || ui.canControlHub
      ControlBlock(label = "QUICK THUMB REMOTE") {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DeckKey("BACK", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { vm.sendRemoteKey("KEY_RETURN", "Back") }
          DeckKey("HOME", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { vm.sendRemoteKey("KEY_HOME", "Home") }
          DeckKey("VOL −", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { vm.sendRemoteKey("KEY_VOLDOWN", "Vol −") }
          DeckKey("MUTE", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { vm.sendRemoteKey("KEY_MUTE", "Mute") }
          DeckKey("VOL +", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { vm.sendRemoteKey("KEY_VOLUP", "Vol +") }
        }
      }
    }
  }
}

@Composable
private fun RemoteDeck(
  ui: PanelPilotUiState,
  vm: PanelPilotViewModel,
  onOpenConnect: () -> Unit,
) {
  val haptic = LocalHapticFeedback.current
  val isAwake = (ui.mode == ConnMode.LIVE) || (ui.mode == ConnMode.DEMO && ui.demoPowerOn)
  val remoteReady = ui.mode == ConnMode.DEMO || ui.tvIp.isNotBlank() || ui.canControlHub
  fun tap(keyCode: String, label: String) {
    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    vm.sendRemoteKey(keyCode, label)
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // 1. Remote Link Status + Power Rocker
    ControlBlock(
      label = "SAMSUNG REMOTE",
      rightLabel = when {
        ui.mode == ConnMode.DEMO -> "DEMO"
        ui.wsPairing -> "PRESS ALLOW ON TV..."
        ui.wsToken.isNotBlank() -> "PAIRED · 60S KEEP-ALIVE"
        ui.canControlHub -> "HUB PAIRED"
        else -> "TAP PAIR ONCE"
      },
      rightColor = when {
        ui.wsPairing -> SignalAmber
        ui.wsToken.isNotBlank() || ui.canControlHub || ui.mode == ConnMode.DEMO -> SignalGreen
        else -> SignalAmber
      },
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PowerKey(
          text = "POWER ON",
          accent = SignalGreen,
          active = isAwake,
          modifier = Modifier.weight(1f),
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            vm.powerOn()
          },
        )
        PowerKey(
          text = "STANDBY",
          accent = SignalRed,
          active = !isAwake,
          modifier = Modifier.weight(1f),
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            vm.powerOff()
          },
        )
        if (ui.mode != ConnMode.DEMO && ui.wsToken.isBlank() && !ui.canControlHub) {
          DeckKey(
            text = if (ui.wsPairing) "WAIT..." else "PAIR",
            active = true,
            enabled = !ui.wsPairing,
            modifier = Modifier.weight(0.75f),
            onClick = {
              if (ui.tvIp.isBlank()) onOpenConnect() else vm.pairSamsungRemote()
            },
          )
        }
      }
    }

    // 2. TV Menus & Quick Dev Mode
    ControlBlock(label = "MENUS & DEV MODE") {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DeckKey("SETTINGS", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { tap("KEY_MENU", "Settings") }
        DeckKey("APPS", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { tap("KEY_CONTENTS", "Apps") }
        DeckKey("TOOLS", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { tap("KEY_TOOLS", "Tools") }
        DeckKey("INFO", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { tap("KEY_INFO", "Info") }
      }
      Spacer(Modifier.height(6.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DeckKey(
          text = if (ui.wsPairing) "ALLOW ON TV..." else "DEV MODE 12345 (APP SETTINGS)",
          active = false,
          enabled = remoteReady && !ui.wsPairing,
          compact = true,
          modifier = Modifier.weight(1f),
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (ui.tvIp.isBlank() && !ui.canControlHub && ui.mode != ConnMode.DEMO) onOpenConnect()
            else vm.openTvDevMode()
          },
        )
      }
    }

    // 3. Volume & Media Transport
    ControlBlock(label = "VOLUME & PLAYBACK") {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DeckKey("VOL −", active = false, enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_VOLDOWN", "Vol −") }
        DeckKey("MUTE", active = false, enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_MUTE", "Mute") }
        DeckKey("VOL +", active = false, enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_VOLUP", "Vol +") }
      }
      Spacer(Modifier.height(6.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DeckKey("◄◄", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { tap("KEY_REWIND", "Rewind") }
        DeckKey("▶", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { tap("KEY_PLAY", "Play") }
        DeckKey("❚❚", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { tap("KEY_PAUSE", "Pause") }
        DeckKey("►►", active = false, enabled = remoteReady, compact = true, modifier = Modifier.weight(1f)) { tap("KEY_FF", "Fast Forward") }
      }
    }

    // 4. Tactile D-Pad + Back/Home/Exit/Source directly below Volume (no empty black gap)
    ControlBlock(label = "NAVIGATION") {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DeckKey("BACK", active = false, enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_RETURN", "Back") }
        DeckKey("HOME", active = false, enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_HOME", "Home") }
        DeckKey("EXIT", active = false, enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_EXIT", "Exit") }
        DeckKey("SOURCE", active = false, enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_SOURCE", "Source") }
      }
      Spacer(Modifier.height(8.dp))
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Spacer(Modifier.weight(1f))
          RemotePadKey("▲", enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_UP", "Up") }
          Spacer(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          RemotePadKey("◄", enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_LEFT", "Left") }
          RemotePadKey("OK", accent = true, enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_ENTER", "OK") }
          RemotePadKey("►", enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_RIGHT", "Right") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Spacer(Modifier.weight(1f))
          RemotePadKey("▼", enabled = remoteReady, modifier = Modifier.weight(1f)) { tap("KEY_DOWN", "Down") }
          Spacer(Modifier.weight(1f))
        }
      }
    }
    Spacer(Modifier.height(4.dp))
  }
}

@Composable
private fun RemotePadKey(
  text: String,
  enabled: Boolean,
  modifier: Modifier = Modifier,
  accent: Boolean = false,
  onClick: () -> Unit,
) {
  val th = LocalTheme.current
  val shape = if (th.roundDpad) CircleShape else th.panelShape
  Box(
    modifier = modifier
      .height(54.dp)
      .clip(shape)
      .background(if (accent) th.accent.copy(alpha = 0.2f) else th.keyIdle)
      .border(1.dp, if (accent) th.accent else th.border, shape)
      .clickable(enabled = enabled) { onClick() },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      color = if (!enabled) th.inkMuted.copy(alpha = 0.45f) else if (accent) th.accent else th.ink,
      fontSize = if (accent) 14.sp else 18.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = th.font,
    )
  }
}

@Composable
private fun HealthAndHubScreen(
  ui: PanelPilotUiState,
  vm: PanelPilotViewModel,
  onOpenConnect: () -> Unit,
) {
  val ctx = LocalContext.current
  val t = ui.telemetry
  var devIpInput by remember(t.devIp) { mutableStateOf(t.devIp.orEmpty()) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Personal AVOC Bridge & Root Control (stripped when ENABLE_PERSONAL_ROOT = false)
    if (ENABLE_PERSONAL_ROOT) {
      val th = LocalTheme.current
      val haptic = LocalHapticFeedback.current
      val hr = ui.hubRoot
      val isDemo = ui.mode == ConnMode.DEMO
      val rootOk = isDemo || hr.hubRootOk == true
      val bridgeOk = isDemo || hr.bridgeLive
      val badge = hr.summaryBadge(hubLinked = ui.hubLinked, isDemo = isDemo)
      val badgeColor = when {
        rootOk && bridgeOk -> th.green
        bridgeOk || rootOk -> th.accentSecondary
        else -> th.red
      }
      ControlBlock(
        label = "AVOC BRIDGE & ROOT CONTROL",
        rightLabel = badge,
        rightColor = badgeColor,
      ) {
        val bridgeRows = buildList {
          add("Direct Bridge (:47812)" to if (isDemo) "LIVE (DEMO)" else if (hr.bridgeDirectOk) "LIVE (${ui.health.app ?: "kdbus"})" else "STANDBY / LAN")
          add("Hub Root (/tv/status)" to when {
            isDemo -> "LIVE (DEMO)"
            !ui.hubLinked -> "HUB UNLINKED"
            hr.hubRootOk == true -> "LIVE"
            hr.hubRootOk == false -> "DOWN — TAP RE-ROOT"
            else -> "CHECKING..."
          })
          add("Hub Transport" to when {
            isDemo -> "tv_http (:47812)"
            hr.hubTransport == "tv_http" -> "tv_http (:47812)"
            hr.hubTransport != null -> hr.hubTransport
            hr.hubTelemetryAvailable -> "tv_http (:47812)"
            else -> "--"
          })
          hr.hubLatencyMs?.let { add("Hub Bridge Latency" to "${it}ms") }
          add("Dev Mode / Host IP" to "${if (hr.devModeEnabled == true) "ON" else if (hr.devModeEnabled == false) "OFF" else "--"} · ${t.devIp ?: "UNSET"}")
          hr.hubError?.let { add("Last Hub Note" to it.take(44)) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
          bridgeRows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(k, color = InkMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
              Text(v, color = InkPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DeckKey(
            text = if (ui.wakingBridge) "WAKING..." else "WAKE BRIDGE (:47812)",
            active = !bridgeOk && ui.canControlHub && !ui.wakingBridge,
            enabled = ui.canControlHub && !ui.wakingBridge,
            compact = true,
            accentOverride = th.accentSecondary,
            modifier = Modifier.weight(1f),
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              vm.wakeBridge()
            },
          )
          DeckKey(
            text = if (ui.acquiringRoot) "ROOTING..." else "REACQUIRE ROOT",
            active = hr.hubRootOk == false && ui.canControlHub && !ui.acquiringRoot,
            enabled = ui.canControlHub && !ui.acquiringRoot,
            compact = true,
            accentOverride = if (rootOk) th.accent else th.red,
            modifier = Modifier.weight(1f),
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              vm.reacquireRoot()
            },
          )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DeckKey(
            text = "REFRESH ROOT",
            active = false,
            enabled = ui.canControlHub && !ui.busy,
            compact = true,
            modifier = Modifier.weight(1f),
            onClick = { vm.refreshHubRoot(force = true) },
          )
          DeckKey(
            text = if (ui.restartingTv) "REBOOTING..." else "COLD RESTART TV",
            active = false,
            enabled = ui.canControlHub && !ui.restartingTv,
            compact = true,
            accentOverride = th.red,
            modifier = Modifier.weight(1f),
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              vm.coldRestartTv()
            },
          )
        }
      }
    }

    // Live On-Screen Picture Engine (100% No-Root AVOC + :8001 REST)
    val s = ui.status
    ControlBlock(
      label = "ON-SCREEN SIGNAL (NO-ROOT AVOC)",
      rightLabel = if (s.ok) s.hdrLabel() else "OFF",
      rightColor = if (s.isHdrActive()) SignalAmber else SignalGreen,
    ) {
      val sigRows = listOf(
        "TV Model / Power" to "${ui.tvModel.ifBlank { "Samsung Tizen" }} · ${ui.tvPowerState.ifBlank { ui.mode.name }}",
        "Signal / HDR" to "${s.hdrLabel()} (hdrStatus=${s.hdrStatus ?: "-"}, type=${s.hdrType ?: "-"})",
        "Picture Mode" to s.shortModeLabel(),
        "PC / Input Signal+" to "${if (s.pcMode == 1 || s.hdmiDeviceType == 17) "PC 4:4:4" else "Video"} · UHD+ ${if (s.uhdColorMode == 1) "ON" else "OFF"}",
        "Low Lag / Real Game" to "${if (s.lowInputLag == 1) "LOW LAG" else "STD"} · ${if (s.realGameMode == 1) "GAME ON" else "OFF"}",
        "Color Space / Tone" to "${s.colorSpaceLabel()} · ${s.colorToneLabel()}",
        "Bright / Contrast / Sharp" to "${s.brightness ?: "-"} / ${s.contrast ?: "-"} / ${s.sharpness ?: "-"}",
        "Gamma / DynCon / BlkEq" to "${s.gamma ?: "-"} / ${s.dynamicContrast ?: "-"} / ${s.dynamicBlackEq ?: "-"}",
        "Motion / Filmmaker Auto" to "AMP ${s.autoMotionPlus ?: "-"} · SMC ${s.smcOnOff ?: "-"} · FMM ${s.filmmakerAuto ?: "-"}",
      )
      Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        sigRows.forEach { (k, v) ->
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(k, color = InkMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text(v, color = InkPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }

    // Detailed OLED Telemetry Grid
    ControlBlock(label = "OLED PANEL DIAGNOSTICS") {
      val rows = buildList {
        add("Panel Hours" to (t.panelHours?.let { "${it.roundToInt()} h" } ?: "--"))
        add("Last Long PR" to (t.longCompHoursSince?.let { "${it.roundToInt()} h ago" } ?: "--"))
        t.shortCompMinSince?.let { add("Last Short PR" to "$it min ago") }
        add("Long / Short PR" to "${t.longComps ?: "-"} / ${t.shortComps ?: "-"}")
        add("Comp Result" to (t.shortCompPass?.let { if (it) "PASS" else "FAIL" } ?: "--"))
        add("PMIC / MICOM Err" to "${t.pmicErrors ?: "-"} / ${t.micomErrors ?: "-"}")
        add("Screensaver Runs" to "${t.screensaverCount ?: "-"}")
        add("SoC Temp" to (t.socTempC?.let { "${it.roundToInt()} °C" } ?: "--"))
        t.cpuPct?.let { add("CPU Load" to "${it.roundToInt()}%") }
        if (t.ramUsedMiB != null && t.ramTotalMiB != null) {
          add("RAM Used" to "${t.ramUsedMiB} / ${t.ramTotalMiB} MiB")
        }
      }
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (k, v) ->
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(k, color = InkMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            Text(v, color = InkPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }

    // Smart Hub Tidy (Backup First + 1-Tap Restore)
    ControlBlock(
      label = "SMART HUB TIDY",
      rightLabel = if (ui.mode == ConnMode.DEMO) "${ui.smartHubTiles} TILES" else if (ui.smartHubBackupJson != null) "BACKUP READY" else "SAFE",
      rightColor = SignalGreen,
    ) {
      Text(
        text = "Prunes TV Plus & uninstalled web stubs while keeping HDMI inputs. Saves JSON backup first.",
        color = InkMuted,
        fontSize = 11.sp,
      )
      Spacer(Modifier.height(8.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DeckKey(
          text = "BACKUP & TIDY",
          active = true,
          enabled = ui.canWrite && !ui.busy,
          modifier = Modifier.weight(1f),
          onClick = { vm.tidySmartHub() },
        )
        DeckKey(
          text = "RESTORE",
          active = false,
          enabled = ui.canWrite && !ui.busy,
          modifier = Modifier.weight(1f),
          onClick = { vm.restoreSmartHub() },
        )
      }
    }

    // Developer Mode IP
    ControlBlock(label = "DEVELOPER MODE IP", rightLabel = t.devIp ?: "UNSET") {
      val devIpWritable = ui.canWrite || (ENABLE_PERSONAL_ROOT && ui.hubLinked)
      if (ENABLE_PERSONAL_ROOT) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DEV_MODE_IP_PRESETS.forEach { preset ->
            val selected = t.devIp?.trim() == preset.ip
            DeckKey(
              text = preset.shortLabel,
              active = selected,
              enabled = devIpWritable,
              compact = true,
              modifier = Modifier.weight(1f),
              onClick = {
                devIpInput = preset.ip
                vm.setDevIp(preset.ip)
              },
            )
          }
        }
        Spacer(Modifier.height(8.dp))
      }
      OutlinedTextField(
        value = devIpInput,
        onValueChange = { devIpInput = it },
        singleLine = true,
        placeholder = { Text("192.168.x.x or 127.0.0.1", color = InkMuted, fontSize = 12.sp) },
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
          focusedTextColor = InkPrimary,
          unfocusedTextColor = InkPrimary,
          focusedBorderColor = SignalAmber,
          unfocusedBorderColor = BorderHairline,
        ),
      )
      Spacer(Modifier.height(8.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DeckKey(
          text = "SAVE IP",
          active = false,
          enabled = devIpWritable,
          modifier = Modifier.weight(1f),
          onClick = { vm.setDevIp(devIpInput) },
        )
        if (!ENABLE_PERSONAL_ROOT) {
          DeckKey(
            text = "127.0.0.1",
            active = false,
            enabled = ui.canWrite,
            modifier = Modifier.weight(1f),
            onClick = {
              devIpInput = "127.0.0.1"
              vm.setDevIp("127.0.0.1")
            },
          )
        }
      }
    }

    // Compatibility /probe (Read-Only, Sanitized)
    ControlBlock(label = "COMPATIBILITY PROBE (/PROBE)") {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DeckKey(
          text = "RUN PROBE",
          active = false,
          enabled = true,
          modifier = Modifier.weight(1f),
          onClick = { vm.runProbe() },
        )
        DeckKey(
          text = "COPY JSON",
          active = ui.probeJson.isNotBlank(),
          enabled = ui.probeJson.isNotBlank(),
          modifier = Modifier.weight(1f),
          onClick = {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("PanelPilot Probe", ui.probeJson))
          },
        )
      }
      if (ui.probeJson.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Text(
          text = ui.probeJson,
          color = InkMuted,
          fontSize = 10.sp,
          fontFamily = FontFamily.Monospace,
        )
      }
    }

    // TV Connection shortcut
    ControlBlock(label = "CONNECTION & SAFETY") {
      Text(
        text = "Read-only calibration lock: calibration, white balance, NVRAM and timing calls return 403.",
        color = InkMuted,
        fontSize = 11.sp,
      )
      Spacer(Modifier.height(8.dp))
      DeckKey(
        text = "TV IP · PAIR · DEMO MODE",
        active = false,
        enabled = true,
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpenConnect,
      )
    }
    Spacer(Modifier.height(8.dp))
  }
}

@Composable
private fun ConnectDialog(
  ui: PanelPilotUiState,
  onDismiss: () -> Unit,
  onConnect: (String, String, String?, String, String) -> Unit,
  onDemoToggle: (Boolean) -> Unit,
  onOpenLayouts: () -> Unit,
  onPreset: (dev.thepsychdr.panelpilot.net.QuickSetupPreset) -> Unit,
  onToggleSoundbar: (Boolean) -> Unit,
  onToggleStreamBox: (Boolean) -> Unit,
  onToggleRoomHeat: (Boolean) -> Unit,
  onSaveHub: (String, String) -> Unit,
  onPair: () -> Unit,
  onPairRemote: (String) -> Unit,
  onOpenDevMode: (String) -> Unit,
  onWakeBridge: () -> Unit,
  onReacquireRoot: () -> Unit,
) {
  val th = LocalTheme.current
  var ip by remember { mutableStateOf(ui.tvIp) }
  var mac by remember { mutableStateOf(ui.tvMac) }
  var tok by remember { mutableStateOf(ui.token) }
  var hubUrl by remember { mutableStateOf(ui.hubUrl) }
  var hubTok by remember { mutableStateOf(ui.hubToken) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = OledBlack,
    tonalElevation = 0.dp,
    titleContentColor = th.ink,
    textContentColor = th.ink,
    title = {
      Text(
        if (th.uppercaseLabels) "PANELPILOT QUICK SETUP" else "PanelPilot Quick Setup",
        fontFamily = th.font,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        ControlBlock(label = "INTERFACE LAYOUT", rightLabel = ui.layout.shortLabel) {
          DeckKey(
            text = "CHOOSE LAYOUT (${PanelLayout.entries.size} STYLES)",
            active = false,
            enabled = true,
            compact = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onOpenLayouts,
          )
        }
        ControlBlock(
          label = "ROOM MODULES (QUICK SETUP)",
          rightLabel = ui.activePreset.label.uppercase(),
          rightColor = th.accent,
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
              dev.thepsychdr.panelpilot.net.QuickSetupPreset.entries.forEach { preset ->
                DeckKey(
                  text = preset.label.uppercase(),
                  active = ui.activePreset == preset,
                  enabled = true,
                  compact = true,
                  modifier = Modifier.weight(1f),
                  onClick = { onPreset(preset) },
                )
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text("Soundbar (eARC / Vol / Relock)", fontSize = 11.sp, color = th.ink)
              Switch(
                checked = ui.enableSoundbar,
                onCheckedChange = onToggleSoundbar,
                colors = SwitchDefaults.colors(
                  checkedThumbColor = th.inkOnAccent,
                  checkedTrackColor = th.barAccent,
                  uncheckedThumbColor = Color(0xFF8A8A94),
                  uncheckedTrackColor = Color(0xFF141418),
                  uncheckedBorderColor = Color(0xFF26262E),
                ),
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text("Streaming Box (Fire TV / ADB)", fontSize = 11.sp, color = th.ink)
              Switch(
                checked = ui.enableStreamBox,
                onCheckedChange = onToggleStreamBox,
                colors = SwitchDefaults.colors(
                  checkedThumbColor = th.inkOnAccent,
                  checkedTrackColor = th.boxAccent,
                  uncheckedThumbColor = Color(0xFF8A8A94),
                  uncheckedTrackColor = Color(0xFF141418),
                  uncheckedBorderColor = Color(0xFF26262E),
                ),
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text("Room Heat (Climate / Hub)", fontSize = 11.sp, color = th.ink)
              Switch(
                checked = ui.enableRoomHeat,
                onCheckedChange = onToggleRoomHeat,
                colors = SwitchDefaults.colors(
                  checkedThumbColor = th.inkOnAccent,
                  checkedTrackColor = Color(0xFFFF6B35),
                  uncheckedThumbColor = Color(0xFF8A8A94),
                  uncheckedTrackColor = Color(0xFF141418),
                  uncheckedBorderColor = Color(0xFF26262E),
                ),
              )
            }
            if (ui.enableSoundbar || ui.enableStreamBox || ui.enableRoomHeat) {
              OutlinedTextField(
                value = hubUrl,
                onValueChange = { hubUrl = it },
                label = { Text("AV Hub URL (LAN / Tailscale)", fontSize = 10.sp) },
                placeholder = { Text("https://hub.example.ts.net:8448", fontSize = 11.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                  focusedTextColor = InkPrimary,
                  unfocusedTextColor = InkPrimary,
                  focusedBorderColor = th.accent,
                  unfocusedBorderColor = BorderHairline,
                ),
              )
              OutlinedTextField(
                value = hubTok,
                onValueChange = { hubTok = it },
                label = { Text("AV Hub Token (Bearer)", fontSize = 10.sp) },
                placeholder = { Text("Optional hub bearer token", fontSize = 11.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                  focusedTextColor = InkPrimary,
                  unfocusedTextColor = InkPrimary,
                  focusedBorderColor = th.accent,
                  unfocusedBorderColor = BorderHairline,
                ),
              )
              DeckKey(
                text = "SAVE & SYNC AV HUB",
                active = hubUrl.isNotBlank(),
                enabled = true,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onSaveHub(hubUrl, hubTok) },
              )
            }
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Demo Mode (offline preview)", fontSize = 12.sp, color = th.ink)
          Switch(
            checked = ui.mode == ConnMode.DEMO,
            onCheckedChange = onDemoToggle,
            colors = SwitchDefaults.colors(
              checkedThumbColor = th.inkOnAccent,
              checkedTrackColor = th.accent,
              uncheckedThumbColor = Color(0xFF8A8A94),
              uncheckedTrackColor = Color(0xFF141418),
              uncheckedBorderColor = Color(0xFF26262E),
            ),
          )
        }
        OutlinedTextField(
          value = ip,
          onValueChange = { ip = it },
          label = { Text("TV LAN IP", fontSize = 11.sp) },
          placeholder = { Text("192.168.x.x", fontSize = 12.sp) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = InkPrimary,
            unfocusedTextColor = InkPrimary,
            focusedBorderColor = SignalAmber,
            unfocusedBorderColor = BorderHairline,
          ),
        )
        OutlinedTextField(
          value = mac,
          onValueChange = { mac = it },
          label = { Text("TV MAC (for Power ON / WoL)", fontSize = 11.sp) },
          placeholder = { Text("AA:BB:CC:DD:EE:FF", fontSize = 12.sp) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = InkPrimary,
            unfocusedTextColor = InkPrimary,
            focusedBorderColor = SignalAmber,
            unfocusedBorderColor = BorderHairline,
          ),
        )
        OutlinedTextField(
          value = tok,
          onValueChange = { tok = it },
          label = { Text("Bridge Token (optional)", fontSize = 11.sp) },
          placeholder = { Text("Auto-filled on 1-tap Pair", fontSize = 12.sp) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = InkPrimary,
            unfocusedTextColor = InkPrimary,
            focusedBorderColor = SignalAmber,
            unfocusedBorderColor = BorderHairline,
          ),
        )
        if (ui.mode == ConnMode.LIVE && !ui.canWrite) {
          DeckKey(
            text = "PAIR THIS PHONE",
            active = true,
            enabled = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onPair,
          )
        }
        if (ENABLE_PERSONAL_ROOT) {
          val hr = ui.hubRoot
          val badge = hr.summaryBadge(hubLinked = ui.hubLinked, isDemo = ui.mode == ConnMode.DEMO)
          val badgeColor = when {
            (ui.mode == ConnMode.DEMO || (hr.bridgeLive && hr.hubRootOk == true)) -> th.green
            hr.bridgeLive || hr.hubRootOk == true -> th.accentSecondary
            else -> th.red
          }
          ControlBlock(
            label = "BRIDGE & ROOT RECOVERY",
            rightLabel = badge,
            rightColor = badgeColor,
          ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              DeckKey(
                text = if (ui.wakingBridge) "WAKING..." else "WAKE :47812",
                active = !hr.bridgeLive && ui.canControlHub && !ui.wakingBridge,
                enabled = ui.canControlHub && !ui.wakingBridge,
                compact = true,
                accentOverride = th.accentSecondary,
                modifier = Modifier.weight(1f),
                onClick = onWakeBridge,
              )
              DeckKey(
                text = if (ui.acquiringRoot) "ROOTING..." else "REACQUIRE ROOT",
                active = hr.hubRootOk == false && ui.canControlHub && !ui.acquiringRoot,
                enabled = ui.canControlHub && !ui.acquiringRoot,
                compact = true,
                accentOverride = if (hr.hubRootOk == true) th.accent else th.red,
                modifier = Modifier.weight(1f),
                onClick = onReacquireRoot,
              )
            }
          }
        }
        ControlBlock(
          label = "TV REMOTE (:8002) & DEV MODE",
          rightLabel = if (ui.wsPairing) "WAIT ALLOW..." else if (ui.wsToken.isNotBlank()) "PAIRED" else if (ui.canControlHub) "HUB PAIRED" else "UNPAIRED",
          rightColor = if (ui.wsPairing) SignalAmber else if (ui.wsToken.isNotBlank() || ui.canControlHub) SignalGreen else InkMuted,
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DeckKey(
              text = if (ui.wsPairing) "ALLOW..." else if (ui.wsToken.isNotBlank()) "RE-PAIR" else "PAIR :8002",
              active = ui.wsToken.isBlank() && !ui.wsPairing,
              enabled = !ui.wsPairing,
              compact = true,
              modifier = Modifier.weight(1f),
              onClick = { onPairRemote(ip) },
            )
            DeckKey(
              text = "DEV MODE 12345",
              active = ui.wsToken.isNotBlank() && !ui.wsPairing,
              enabled = !ui.wsPairing,
              compact = true,
              modifier = Modifier.weight(1f),
              onClick = { onOpenDevMode(ip) },
            )
          }
          Spacer(Modifier.height(6.dp))
          Text(
            text = "SolarCell remote tip: open Apps → click the Settings gear (App Settings) on TV, then tap DEV MODE 12345. First time waits 30s for Allow & saves token (keep TV Access Notification = First Time Only).",
            color = InkMuted,
            fontSize = 10.sp,
            lineHeight = 13.sp,
          )
        }
      }
    },
    confirmButton = {
      TextButton(onClick = { onConnect(ip, mac, tok, hubUrl, hubTok) }) {
        Text("CONNECT", color = th.accent, fontFamily = th.font, fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("CLOSE", color = InkMuted, fontFamily = FontFamily.Monospace)
      }
    },
  )
}

@Composable
private fun BottomDock(tab: Int, onSelect: (Int) -> Unit) {
  val th = LocalTheme.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(50.dp)
      .clip(th.dockShape)
      .background(th.surface)
      .border(1.dp, th.border, th.dockShape)
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    DockTab(if (th.uppercaseLabels) "ROOM" else "Room", selected = tab == 0, modifier = Modifier.weight(1f)) { onSelect(0) }
    DockTab(if (th.uppercaseLabels) "PICTURE" else "Picture", selected = tab == 1, modifier = Modifier.weight(1f)) { onSelect(1) }
    DockTab(if (th.uppercaseLabels) "REMOTE" else "Remote", selected = tab == 2, modifier = Modifier.weight(1f)) { onSelect(2) }
    DockTab(if (th.uppercaseLabels) "HEALTH" else "Health", selected = tab == 3, modifier = Modifier.weight(1f)) { onSelect(3) }
  }
}

@Composable
private fun DockTab(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
  val th = LocalTheme.current
  val tabBg = if (selected) {
    if (th.layout == PanelLayout.PP_OG) th.keyIdle else th.accent.copy(alpha = 0.18f)
  } else Color.Transparent
  val tabBorder = if (selected) th.accent.copy(alpha = 0.7f) else Color.Transparent
  Box(
    modifier = modifier
      .fillMaxHeight()
      .clip(th.keyShape)
      .background(tabBg)
      .border(1.dp, tabBorder, th.keyShape)
      .clickable { onClick() },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = if (selected) th.accent else th.inkMuted,
      fontSize = 12.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = th.font,
      letterSpacing = if (th.uppercaseLabels) 1.sp else 0.2.sp,
    )
  }
}

@Composable
private fun ControlRow(
  label: String,
  options: List<Pair<String, Int>>,
  selected: Int?,
  enabled: Boolean,
  onPick: (String, Int) -> Unit,
) {
  ControlBlock(label = label) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      options.forEach { (name, v) ->
        DeckKey(
          text = name,
          active = selected == v,
          enabled = enabled,
          modifier = Modifier.weight(1f),
          onClick = { onPick(name, v) },
        )
      }
    }
  }
}

@Composable
private fun ControlBlock(
  label: String,
  modifier: Modifier = Modifier,
  rightLabel: String? = null,
  rightColor: Color = InkMuted,
  content: @Composable () -> Unit,
) {
  val th = LocalTheme.current
  val displayLabel = if (th.uppercaseLabels) {
    label
  } else {
    label.lowercase().split(" ").joinToString(" ") { w ->
      when (w) {
        "hdmi", "hgig", "oled", "tv", "ip", "hdr10+", "avoc", "(:8002)", "(/probe)" -> w.uppercase()
        else -> w.replaceFirstChar { it.titlecase() }
      }
    }
  }
  val resolvedRightColor = if (rightColor == SignalAmber) th.accent else if (rightColor == InkMuted) th.inkMuted else rightColor
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(th.panelShape)
      .background(th.surface)
      .border(1.dp, th.border, th.panelShape)
      .padding(horizontal = if (th.airyCards) 13.dp else 10.dp, vertical = if (th.airyCards) 10.dp else 7.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = displayLabel,
        color = if (th.layout == PanelLayout.PP_OG) th.inkMuted else if (th.layout == PanelLayout.AV_OG) th.accent else th.ink.copy(alpha = 0.88f),
        fontSize = if (th.layout == PanelLayout.PP_OG) 10.sp else 12.sp,
        fontWeight = if (th.layout == PanelLayout.PP_OG) FontWeight.SemiBold else FontWeight.Bold,
        fontFamily = th.font,
        letterSpacing = if (th.uppercaseLabels) 1.1.sp else 0.sp,
      )
      if (rightLabel != null) {
        Text(
          text = rightLabel,
          color = resolvedRightColor,
          fontSize = 10.sp,
          fontWeight = FontWeight.Bold,
          fontFamily = th.numericFont,
        )
      }
    }
    Spacer(Modifier.height(if (th.airyCards) 7.dp else 5.dp))
    content()
  }
}

@Composable
private fun SignalTelemetryBar(
  s: dev.thepsychdr.panelpilot.net.AvocStatus,
  isAwake: Boolean,
  tvModel: String,
) {
  val th = LocalTheme.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(th.keyShape)
      .background(th.surface)
      .border(1.dp, th.border, th.keyShape)
      .padding(horizontal = 10.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (!isAwake || !s.ok) {
      Text(
        text = if (tvModel.isNotBlank()) "$tvModel · Standby" else "Signal: Standby / No Input",
        color = th.inkMuted,
        fontSize = 10.sp,
        fontFamily = th.font,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      return
    }
    SignalChip(s.hdrLabel(), accent = if (s.isHdrActive()) th.accentSecondary else th.green)
    SignalChip(s.shortModeLabel(), accent = th.ink)
    if (s.pcMode == 1 || s.hdmiDeviceType == 17) SignalChip("PC", accent = th.green)
    if (s.lowInputLag == 1) SignalChip("LOW LAG", accent = th.green)
    if (s.uhdColorMode == 1) SignalChip("UHD+", accent = th.inkMuted)
    Spacer(Modifier.weight(1f))
    val bc = listOfNotNull(
      s.brightness?.let { "B$it" },
      s.contrast?.let { "C$it" },
      s.colorTone?.let { s.colorToneLabel().replace(" ", "") },
    ).joinToString(" ")
    if (bc.isNotBlank()) {
      Text(
        text = bc,
        color = th.inkMuted,
        fontSize = 10.sp,
        fontFamily = th.numericFont,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun SignalChip(text: String, accent: Color) {
  val th = LocalTheme.current
  val chipShape = if (th.layout == PanelLayout.PP_OG) RoundedCornerShape(4.dp) else RoundedCornerShape(99.dp)
  Box(
    modifier = Modifier
      .clip(chipShape)
      .background(accent.copy(alpha = 0.14f))
      .border(1.dp, accent.copy(alpha = 0.55f), chipShape)
      .padding(horizontal = 6.dp, vertical = 2.dp),
  ) {
    Text(
      text = text,
      color = accent,
      fontSize = 9.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = th.numericFont,
      maxLines = 1,
    )
  }
}

@Composable
private fun PowerKey(
  text: String,
  accent: Color,
  active: Boolean,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  val th = LocalTheme.current
  val displayText = if (th.uppercaseLabels) text else text.lowercase().split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.titlecase() } }
  Row(
    modifier = modifier
      .height(38.dp)
      .clip(th.keyShape)
      .background(if (active) accent.copy(alpha = 0.16f) else th.keyIdle)
      .border(1.dp, if (active) accent else th.border, th.keyShape)
      .clickable { onClick() },
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier
        .size(7.dp)
        .clip(CircleShape)
        .background(if (active) accent else th.inkMuted.copy(alpha = 0.45f)),
    )
    Spacer(Modifier.width(7.dp))
    Text(
      text = displayText,
      color = if (active) accent else th.ink,
      fontSize = 12.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = th.font,
      letterSpacing = if (th.uppercaseLabels) 0.8.sp else 0.sp,
    )
  }
}

@Composable
private fun DeckKey(
  text: String,
  active: Boolean,
  enabled: Boolean,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  accentOverride: Color? = null,
  onClick: () -> Unit,
) {
  val th = LocalTheme.current
  val tint = accentOverride ?: th.accent
  val bg = if (active) tint else th.keyIdle
  val fg = when {
    active -> th.inkOnAccent
    !enabled -> th.inkMuted.copy(alpha = 0.45f)
    else -> th.ink
  }
  val border = if (active) BorderStroke(1.dp, tint) else BorderStroke(1.dp, th.border)

  Box(
    modifier = modifier
      .height(if (compact) 32.dp else 38.dp)
      .clip(th.keyShape)
      .background(bg)
      .border(border, th.keyShape)
      .clickable(enabled = enabled) { onClick() },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      color = fg,
      fontSize = if (compact) 11.sp else 12.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = th.font,
      maxLines = 1,
    )
  }
}

@Composable
private fun MetricCell(label: String, value: String, valueColor: Color, modifier: Modifier) {
  val th = LocalTheme.current
  Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      text = value,
      color = valueColor,
      fontSize = 15.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = th.numericFont,
      maxLines = 1,
    )
    Text(
      text = label,
      color = th.inkMuted,
      fontSize = 9.sp,
      fontFamily = th.font,
      letterSpacing = 0.6.sp,
    )
  }
}

@Composable
private fun VerticalDividerHairline() {
  val th = LocalTheme.current
  Box(
    Modifier
      .width(1.dp)
      .height(26.dp)
      .background(th.border),
  )
}
