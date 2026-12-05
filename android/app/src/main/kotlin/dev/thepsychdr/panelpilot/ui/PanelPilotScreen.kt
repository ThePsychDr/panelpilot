package dev.thepsychdr.panelpilot.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.thepsychdr.panelpilot.ConnMode
import dev.thepsychdr.panelpilot.PanelPilotUiState
import dev.thepsychdr.panelpilot.PanelPilotViewModel
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

// Hardware-monitor palette: pure OLED black, machined charcoal panels, hairline borders, signal amber & green LEDs.
private val OledBlack = Color(0xFF000000)
private val DeckSurface = Color(0xFF0B0D10)
private val KeyIdle = Color(0xFF13171D)
private val BorderHairline = Color(0xFF1F252E)
private val BorderActive = Color(0xFFF5A623)
private val SignalAmber = Color(0xFFF5A623)
private val SignalGreen = Color(0xFF2BD97C)
private val SignalRed = Color(0xFFE05252)
private val InkPrimary = Color(0xFFECEFF4)
private val InkMuted = Color(0xFF7D8796)
private val InkOnAccent = Color(0xFF090B0E)

private val KeyShape = RoundedCornerShape(8.dp)
private val PanelShape = RoundedCornerShape(10.dp)

@Composable
fun PanelPilotApp(vm: PanelPilotViewModel) {
  val ui by vm.ui.collectAsState()
  var tab by remember { mutableIntStateOf(0) }
  var showConnect by remember { mutableStateOf(false) }

  LaunchedEffect(ui.toast) {
    if (ui.toast != null) {
      delay(2200)
      vm.clearToast()
    }
  }

  Surface(
    modifier = Modifier
      .fillMaxSize()
      .background(OledBlack)
      .windowInsetsPadding(WindowInsets.systemBars),
    color = OledBlack,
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
          onRefresh = { vm.refresh() },
        )
        Spacer(Modifier.height(8.dp))

        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
        ) {
          if (tab == 0) {
            ControlDeck(ui = ui, vm = vm)
          } else {
            HealthAndHubScreen(ui = ui, vm = vm, onOpenConnect = { showConnect = true })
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
            .background(Color(0xF0151920))
            .border(1.dp, SignalAmber.copy(alpha = 0.65f), RoundedCornerShape(99.dp))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
          Text(
            text = msg,
            color = InkPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }

  if (showConnect) {
    ConnectDialog(
      ui = ui,
      onDismiss = { showConnect = false },
      onConnect = { ip, mac, tok ->
        vm.connectTv(ip, tok, mac)
        showConnect = false
      },
      onDemoToggle = { vm.setDemoMode(it) },
      onPair = { vm.pairTv() },
    )
  }
}

@Composable
private fun TopDeckBar(
  ui: PanelPilotUiState,
  onOpenConnect: () -> Unit,
  onRefresh: () -> Unit,
) {
  val ledColor = when (ui.mode) {
    ConnMode.LIVE -> SignalGreen
    ConnMode.DEMO -> SignalAmber
    ConnMode.STANDBY -> SignalRed
  }
  val pillText = when (ui.mode) {
    ConnMode.LIVE -> ui.tvIp.ifBlank { "LIVE" }
    ConnMode.DEMO -> "DEMO · SET IP"
    ConnMode.STANDBY -> if (ui.tvIp.isNotBlank()) "${ui.tvIp} · OFF" else "SET TV IP"
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(40.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = "PANELPILOT",
      color = InkPrimary,
      fontSize = 15.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
      letterSpacing = 1.4.sp,
    )
    if (ui.lastLatencyMs != null) {
      Spacer(Modifier.width(8.dp))
      Text(
        text = "${ui.lastLatencyMs}ms",
        color = InkMuted,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
      )
    }
    Spacer(Modifier.weight(1f))
    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(6.dp))
        .background(DeckSurface)
        .border(1.dp, BorderHairline, RoundedCornerShape(6.dp))
        .clickable { onOpenConnect() }
        .padding(horizontal = 10.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        Modifier
          .size(7.dp)
          .clip(CircleShape)
          .background(ledColor),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = pillText,
        color = InkPrimary,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
      )
    }
    Spacer(Modifier.width(6.dp))
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(6.dp))
        .background(DeckSurface)
        .border(1.dp, BorderHairline, RoundedCornerShape(6.dp))
        .clickable { onRefresh() }
        .padding(horizontal = 10.dp, vertical = 6.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = "SYNC",
        color = InkMuted,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

/**
 * Zero-scroll primary remote deck: panel health strip, input selector, all 6 Game Bar / Picture
 * controls, and OLED Screensaver Work Mode fit simultaneously above the fold.
 */
@Composable
private fun ControlDeck(ui: PanelPilotUiState, vm: PanelPilotViewModel) {
  val haptic = LocalHapticFeedback.current
  val t = ui.telemetry
  val s = ui.status

  val isAwake = (ui.mode == ConnMode.LIVE) || (ui.mode == ConnMode.DEMO && ui.demoPowerOn)
  val badHealth = (t.pmicErrors ?: 0) > 0 || (t.micomErrors ?: 0) >= 5 || t.shortCompPass == false || t.longCompPass == false
  val hrsText = t.panelHours?.let { String.format(Locale.US, "%,d", it.roundToInt()) + "h" } ?: "--"
  val prText = if (t.shortComps != null || t.longComps != null) "${t.shortComps ?: "-"} / ${t.longComps ?: "-"}" else "--"
  val tempText = t.socTempC?.let { "${it.roundToInt()}°C" } ?: "--"
  val statusText = if (!isAwake || !t.ok) "STBY" else if (badHealth) "WARN" else "CLEAR"
  val statusColor = if (!isAwake || !t.ok) SignalRed else if (badHealth) SignalRed else SignalGreen

  Column(
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    // 1. Compact Instrument Strip (panel hours + PR counts + SoC temp + health LED)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(PanelShape)
        .background(DeckSurface)
        .border(1.dp, BorderHairline, PanelShape)
        .padding(horizontal = 10.dp, vertical = 7.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      MetricCell(label = "PANEL HRS", value = hrsText, valueColor = InkPrimary, modifier = Modifier.weight(1.25f))
      VerticalDividerHairline()
      MetricCell(label = "PR S/L", value = prText, valueColor = InkPrimary, modifier = Modifier.weight(1.05f))
      VerticalDividerHairline()
      MetricCell(label = "SOC", value = tempText, valueColor = InkPrimary, modifier = Modifier.weight(0.75f))
      VerticalDividerHairline()
      MetricCell(label = "HEALTH", value = statusText, valueColor = statusColor, modifier = Modifier.weight(0.85f))
    }

    // 2. Live On-Screen Signal Bar (100% no-root AVOC telemetry: HDR type, mode, PC 4:4:4, Low Lag, UHD+, B/C/G)
    SignalTelemetryBar(s = s, isAwake = isAwake, tvModel = ui.tvModel)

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

    ControlRow(
      label = "PICTURE MODE",
      options = listOf("GAME" to 65547, "MOVIE" to 65538, "STD" to 65537, "NAT" to 65542),
      selected = s.pictureMode,
      enabled = ui.canWrite,
      onPick = { name, v ->
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        vm.setAvoc("Picture Mode", name, "SetPictureMode", listOf(v, 0)) { it.copy(pictureMode = v) }
      },
    )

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
      val rows = listOf(
        "Panel Hours" to (t.panelHours?.let { "${it.roundToInt()} h" } ?: "--"),
        "Last Long PR" to (t.longCompHoursSince?.let { "${it.roundToInt()} h ago" } ?: "--"),
        "Long / Short PR" to "${t.longComps ?: "-"} / ${t.shortComps ?: "-"}",
        "Comp Result" to (t.shortCompPass?.let { if (it) "PASS" else "FAIL" } ?: "--"),
        "PMIC / MICOM Err" to "${t.pmicErrors ?: "-"} / ${t.micomErrors ?: "-"}",
        "Screensaver Runs" to "${t.screensaverCount ?: "-"}",
        "SoC Temp" to (t.socTempC?.let { "${it.roundToInt()} °C" } ?: "--"),
      )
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
          enabled = ui.canWrite,
          modifier = Modifier.weight(1f),
          onClick = { vm.setDevIp(devIpInput) },
        )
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
  onConnect: (String, String, String?) -> Unit,
  onDemoToggle: (Boolean) -> Unit,
  onPair: () -> Unit,
) {
  var ip by remember { mutableStateOf(ui.tvIp) }
  var mac by remember { mutableStateOf(ui.tvMac) }
  var tok by remember { mutableStateOf(ui.token) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = DeckSurface,
    titleContentColor = InkPrimary,
    textContentColor = InkPrimary,
    title = {
      Text("TV BRIDGE (:47812)", fontFamily = FontFamily.Monospace, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Demo Mode (offline preview)", fontSize = 12.sp, color = InkPrimary)
          Switch(
            checked = ui.mode == ConnMode.DEMO,
            onCheckedChange = onDemoToggle,
            colors = SwitchDefaults.colors(checkedThumbColor = InkOnAccent, checkedTrackColor = SignalAmber),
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
        if (ui.mode == ConnMode.LIVE && ui.token.isBlank()) {
          DeckKey(
            text = "PAIR THIS PHONE",
            active = true,
            enabled = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onPair,
          )
        }
      }
    },
    confirmButton = {
      TextButton(onClick = { onConnect(ip, mac, tok) }) {
        Text("CONNECT", color = SignalAmber, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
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
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(48.dp)
      .clip(PanelShape)
      .background(DeckSurface)
      .border(1.dp, BorderHairline, PanelShape)
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    DockTab("CONTROL", selected = tab == 0, modifier = Modifier.weight(1f)) { onSelect(0) }
    DockTab("HEALTH & HUB", selected = tab == 1, modifier = Modifier.weight(1f)) { onSelect(1) }
  }
}

@Composable
private fun DockTab(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
  Box(
    modifier = modifier
      .fillMaxHeight()
      .clip(KeyShape)
      .background(if (selected) KeyIdle else Color.Transparent)
      .border(1.dp, if (selected) BorderActive.copy(alpha = 0.7f) else Color.Transparent, KeyShape)
      .clickable { onClick() },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = if (selected) SignalAmber else InkMuted,
      fontSize = 12.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
      letterSpacing = 1.sp,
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
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(PanelShape)
      .background(DeckSurface)
      .border(1.dp, BorderHairline, PanelShape)
      .padding(horizontal = 10.dp, vertical = 6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = label,
        color = InkMuted,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = FontFamily.Monospace,
        letterSpacing = 1.1.sp,
      )
      if (rightLabel != null) {
        Text(
          text = rightLabel,
          color = rightColor,
          fontSize = 10.sp,
          fontWeight = FontWeight.Bold,
          fontFamily = FontFamily.Monospace,
        )
      }
    }
    Spacer(Modifier.height(5.dp))
    content()
  }
}

@Composable
private fun SignalTelemetryBar(
  s: dev.thepsychdr.panelpilot.net.AvocStatus,
  isAwake: Boolean,
  tvModel: String,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(KeyShape)
      .background(DeckSurface)
      .border(1.dp, BorderHairline, KeyShape)
      .padding(horizontal = 8.dp, vertical = 5.dp),
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (!isAwake || !s.ok) {
      Text(
        text = if (tvModel.isNotBlank()) "$tvModel · STANDBY (NO SIGNAL)" else "SIGNAL: STANDBY / NO INPUT",
        color = InkMuted,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      return
    }
    SignalChip(s.hdrLabel(), accent = if (s.isHdrActive()) SignalAmber else SignalGreen)
    SignalChip(s.shortModeLabel(), accent = InkPrimary)
    if (s.pcMode == 1 || s.hdmiDeviceType == 17) SignalChip("PC", accent = SignalGreen)
    if (s.lowInputLag == 1) SignalChip("LOW LAG", accent = SignalGreen)
    if (s.uhdColorMode == 1) SignalChip("UHD+", accent = InkMuted)
    Spacer(Modifier.weight(1f))
    val bc = listOfNotNull(
      s.brightness?.let { "B$it" },
      s.contrast?.let { "C$it" },
      s.colorTone?.let { s.colorToneLabel().replace(" ", "") },
    ).joinToString(" ")
    if (bc.isNotBlank()) {
      Text(
        text = bc,
        color = InkMuted,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun SignalChip(text: String, accent: Color) {
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(4.dp))
      .background(accent.copy(alpha = 0.14f))
      .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
      .padding(horizontal = 5.dp, vertical = 2.dp),
  ) {
    Text(
      text = text,
      color = accent,
      fontSize = 9.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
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
  Row(
    modifier = modifier
      .height(34.dp)
      .clip(KeyShape)
      .background(if (active) accent.copy(alpha = 0.16f) else KeyIdle)
      .border(1.dp, if (active) accent else BorderHairline, KeyShape)
      .clickable { onClick() },
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier
        .size(7.dp)
        .clip(CircleShape)
        .background(if (active) accent else InkMuted.copy(alpha = 0.45f)),
    )
    Spacer(Modifier.width(7.dp))
    Text(
      text = text,
      color = if (active) accent else InkPrimary,
      fontSize = 11.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
      letterSpacing = 0.8.sp,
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
  onClick: () -> Unit,
) {
  val bg = when {
    active -> SignalAmber
    else -> KeyIdle
  }
  val fg = when {
    active -> InkOnAccent
    !enabled -> InkMuted.copy(alpha = 0.45f)
    else -> InkPrimary
  }
  val border = if (active) BorderStroke(1.dp, SignalAmber) else BorderStroke(1.dp, BorderHairline)

  Box(
    modifier = modifier
      .height(if (compact) 28.dp else 34.dp)
      .clip(KeyShape)
      .background(bg)
      .border(border, KeyShape)
      .clickable(enabled = enabled) { onClick() },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      color = fg,
      fontSize = if (compact) 11.sp else 12.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
      maxLines = 1,
    )
  }
}

@Composable
private fun MetricCell(label: String, value: String, valueColor: Color, modifier: Modifier) {
  Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      text = value,
      color = valueColor,
      fontSize = 15.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
      maxLines = 1,
    )
    Text(
      text = label,
      color = InkMuted,
      fontSize = 9.sp,
      fontFamily = FontFamily.Monospace,
      letterSpacing = 0.8.sp,
    )
  }
}

@Composable
private fun VerticalDividerHairline() {
  Box(
    Modifier
      .width(1.dp)
      .height(26.dp)
      .background(BorderHairline),
  )
}
