package dev.thepsychdr.panelpilot

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.thepsychdr.panelpilot.net.AvocStatus
import dev.thepsychdr.panelpilot.net.HealthState
import dev.thepsychdr.panelpilot.net.HubRootState
import dev.thepsychdr.panelpilot.net.LanRules
import dev.thepsychdr.panelpilot.net.LgExternalInput
import dev.thepsychdr.panelpilot.net.LgWebOsProtocol
import dev.thepsychdr.panelpilot.net.PanelPilotClient
import dev.thepsychdr.panelpilot.net.QuickSetupPreset
import dev.thepsychdr.panelpilot.net.RoomHeatState
import dev.thepsychdr.panelpilot.net.SmartHubState
import dev.thepsychdr.panelpilot.net.SoundbarState
import dev.thepsychdr.panelpilot.net.StreamBoxState
import dev.thepsychdr.panelpilot.net.TelemetryState
import dev.thepsychdr.panelpilot.net.TvBrand
import dev.thepsychdr.panelpilot.net.TvDeviceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

enum class ConnMode { DEMO, LIVE, STANDBY }

enum class PanelLayout(
  val key: String,
  val label: String,
  val shortLabel: String,
  val subtitle: String,
) {
  AV_IPHONE("av_iphone", "1 · AV Remote iPhone", "AV iOS", "Exact AV Remote iOS palette: Liquid Glass, sky blue TV, lavender Bar, amber Box"),
  AV_OG("av_og", "2 · AV Remote OG", "AV OG", "Clean dark graphite PWA: crisp #38BDF8 blue & structured 14dp cards"),
  PP_OG("pp_og", "3 · PanelPilot OG", "PP OG", "Machined OLED hardware deck: true black, monospace & subtle instrument amber"),
  PP_IPHONE("pp_iphone", "4 · PanelPilot iPhone", "PP iOS", "Apple dark-mode titanium: #0A84FF iOS blue, hero hours & round D-Pad"),
  PP_WEB("pp_web", "5 · Samsung Web Deck", "Web", "Classic <12 KB TV web deck: ice cyan & big hero Panel Hours HUD"),
  ONE_UI("one_ui", "6 · Samsung One UI", "One UI", "Galaxy-native 24dp squircle cards, Samsung cobalt & airy touch keys"),
  MONO("mono", "7 · Graphite Mono", "Mono", "Pure monochrome OLED: silver-white highlights, zero color noise + thumb bar"),
  MIDNIGHT("midnight", "8 · Midnight Silver", "Midnight", "Dark-room zero-glare: dim tungsten silver & warm sand + thumb bar");

  fun next(): PanelLayout = entries[(ordinal + 1) % entries.size]
  fun prev(): PanelLayout = entries[(ordinal - 1 + entries.size) % entries.size]

  companion object {
    fun fromKey(raw: String?): PanelLayout = when (raw?.trim()?.lowercase()) {
      "av_iphone", "glass" -> AV_IPHONE
      "av_og" -> AV_OG
      "pp_og", "deck" -> PP_OG
      "pp_iphone" -> PP_IPHONE
      "pp_web" -> PP_WEB
      "one_ui" -> ONE_UI
      "mono", "studio" -> MONO
      "midnight", "cinema" -> MIDNIGHT
      else -> AV_IPHONE
    }
  }
}

data class PaletteOverrides(
  val tvHex: String = "",
  val barHex: String = "",
  val boxHex: String = "",
  val goldHex: String = "",
  val surfaceAlpha: Float = 0f,
) {
  val hasOverrides: Boolean
    get() = tvHex.isNotEmpty() || barHex.isNotEmpty() || boxHex.isNotEmpty() || goldHex.isNotEmpty() || surfaceAlpha > 0f
}

data class ColorPalettePreset(
  val id: String,
  val name: String,
  val tvHex: String,
  val barHex: String,
  val boxHex: String,
  val goldHex: String,
  val surfaceAlpha: Float,
)

val COLOR_PALETTE_PRESETS = listOf(
  ColorPalettePreset("av_ios", "AV Remote", "#5C9EFF", "#B37AFF", "#FF9E1A", "#FFD14D", 0.06f),
  ColorPalettePreset("apple_dark", "Apple Dark", "#0A84FF", "#BF5AF2", "#FF9F0A", "#FFD60A", 0.08f),
  ColorPalettePreset("ice_oled", "Ice OLED", "#38BDF8", "#818CF8", "#34D399", "#FBBF24", 0.06f),
  ColorPalettePreset("mono", "Mono Silver", "#F2F2F7", "#C7C7CC", "#AEAEB2", "#E5E5EA", 0.07f),
  ColorPalettePreset("tungsten", "Dark Room", "#93B4D8", "#A495C7", "#C8A46B", "#D1B57A", 0.045f),
  ColorPalettePreset("emerald", "Mint Pro", "#34D399", "#60A5FA", "#F59E0B", "#FDE047", 0.06f),
)

data class PanelPilotUiState(
  val mode: ConnMode = ConnMode.DEMO,
  val layout: PanelLayout = PanelLayout.AV_IPHONE,
  val paletteOverrides: PaletteOverrides = PaletteOverrides(),
  val tvBrand: TvBrand = TvBrand.SAMSUNG_TIZEN,
  val tvIp: String = "",
  val tvMac: String = "",
  val tvModel: String = "",
  val tvPowerState: String = "",
  val token: String = "",
  val wsToken: String = "",
  val lgClientKey: String = "",
  val lgInputs: List<LgExternalInput> = emptyList(),
  val wsPairing: Boolean = false,
  val demoPowerOn: Boolean = true,
  val source: String = "hdmi4",
  val health: HealthState = HealthState(ok = true, paired = true, pairingOpen = false),
  val telemetry: TelemetryState = DEMO_TELEMETRY,
  val status: AvocStatus = DEMO_STATUS,
  val lastLatencyMs: Int? = null,
  val smartHubBackupJson: String? = null,
  val smartHubTiles: Int = 18,
  val probeJson: String = "",
  val toast: String? = null,
  val busy: Boolean = false,
  val enableSoundbar: Boolean = true,
  val enableStreamBox: Boolean = true,
  val enableRoomHeat: Boolean = false,
  val hubUrl: String = "",
  val hubToken: String = "",
  val soundbar: SoundbarState = DEMO_SOUNDBAR,
  val streamBox: StreamBoxState = DEMO_STREAMBOX,
  val roomHeat: RoomHeatState = DEMO_ROOMHEAT,
  val hubRoot: HubRootState = DEMO_HUB_ROOT,
) {
  val canWrite: Boolean
    get() = mode == ConnMode.DEMO || (mode == ConnMode.LIVE && LanRules.canWriteLive(token, health))

  val activePreset: QuickSetupPreset
    get() = when {
      !enableSoundbar && !enableStreamBox -> QuickSetupPreset.TV_ONLY
      enableSoundbar && !enableStreamBox -> QuickSetupPreset.TV_SOUNDBAR
      else -> QuickSetupPreset.FULL_ROOM
    }

  val canControlHub: Boolean
    get() = mode == ConnMode.DEMO || LanRules.isPrivateHubUrl(hubUrl)

  val hubLinked: Boolean
    get() = LanRules.isPrivateHubUrl(hubUrl)
}

val DEMO_HUB_ROOT = HubRootState(
  bridgeDirectOk = true,
  hubChecked = true,
  hubRootOk = true,
  hubTransport = "tv_http",
  hubLatencyMs = 18,
  hubTelemetryAvailable = true,
  devModeEnabled = true,
)

val DEMO_SOUNDBAR = SoundbarState(
  ok = true,
  name = "Soundbar",
  on = true,
  volume = 24,
  maxVolume = 50,
  muted = false,
  input = "tv",
  soundField = "auto",
  inputs = listOf("tv", "hdmi1", "hdmi2", "bt"),
)

val DEMO_STREAMBOX = StreamBoxState(
  ok = true,
  name = "Streaming Box",
  awake = true,
  topApp = "Plex",
  mediaState = "Playing",
  mediaTitle = "Cinema Stream",
  hdrMode = "HDR10",
  pcmfxInstalled = true,
  pcmfxEnabled = false,
)

val DEMO_ROOMHEAT = RoomHeatState(
  ok = true,
  mode = "off",
  level = "cozy",
  summary = "Standby · Ready",
)

val DEMO_TELEMETRY = TelemetryState(
  ok = true,
  panelHours = 4218.0,
  longCompHoursSince = 14.0,
  longComps = 2,
  shortComps = 612,
  shortCompPass = true,
  longCompPass = true,
  pmicErrors = 0,
  micomErrors = 0,
  screensaverCount = 184,
  socTempC = 58.0,
  screensaverMode = "default",
  screensaverWorkRemainingSec = 0,
  devIp = "127.0.0.1",
)

val DEMO_STATUS = AvocStatus(
  ok = true,
  source = "hdmi4",
  pictureModeName = "GAME_PC_HDR",
  hdmiDeviceType = 17,
  hdmiDeviceTypeName = "pc",
  pcMode = 1,
  uhdColorMode = 1,
  gameMode = 1,
  realGameMode = 1,
  lowInputLag = 1,
  hdrStatus = 1,
  hdrType = 1,
  hdr10PlusGaming = 1,
  hgigMode = 1,
  hdmiBlackLevel = 0,
  peakBrightness = 2,
  pictureMode = 65547,
  brightness = 50,
  contrast = 50,
  gamma = 0,
  sharpness = 0,
  colorSpace = 0,
  colorTone = 4,
  dynamicContrast = 0,
  dynamicBlackEq = 0,
  autoMotionPlus = 0,
  smcOnOff = 0,
  filmmakerAuto = 0,
)

class PanelPilotViewModel(app: Application) : AndroidViewModel(app) {
  private val prefs = app.getSharedPreferences("panelpilot_prefs", Context.MODE_PRIVATE)
  private val client = PanelPilotClient()

  private val _ui = MutableStateFlow(loadInitial())
  val ui: StateFlow<PanelPilotUiState> = _ui.asStateFlow()

  init {
    val initUi = _ui.value
    if (initUi.mode != ConnMode.DEMO && (initUi.tvIp.isNotBlank() || initUi.hubLinked)) {
      refresh()
    }
    // Live 1s countdown while Screensaver Work Mode is active
    viewModelScope.launch {
      while (true) {
        delay(1000)
        val cur = _ui.value
        val rem = cur.telemetry.screensaverWorkRemainingSec ?: 0
        if (cur.telemetry.screensaverMode == "work" && rem > 0) {
          val next = rem - 1
          _ui.update {
            it.copy(
              telemetry = it.telemetry.copy(
                screensaverWorkRemainingSec = next,
                screensaverMode = if (next == 0) "default" else "work",
              )
            )
          }
        }
      }
    }
    // Lightweight 8s auto-poll while LIVE so HDR badge, Picture Mode, and panel health stay fresh automatically
    viewModelScope.launch {
      while (true) {
        delay(8000)
        val cur = _ui.value
        if (cur.mode == ConnMode.LIVE && (cur.tvIp.isNotBlank() || cur.hubLinked) && !cur.busy && !cur.wsPairing) {
          refresh(silent = true)
        }
      }
    }
  }

  private fun loadInitial(): PanelPilotUiState {
    val brand = TvBrand.fromKey(prefs.getString("tv_brand", null))
    val ip = prefs.getString("tv_ip", "").orEmpty()
    val mac = prefs.getString("tv_mac", "").orEmpty()
    val tok = prefs.getString("token", "").orEmpty()
    val wsTok = prefs.getString("ws_token", "").orEmpty()
    val lgKey = prefs.getString("lg_client_key", "").orEmpty()
    val src = prefs.getString("source", "hdmi4").orEmpty()
    val demo = prefs.getBoolean("demo_mode", ip.isBlank())
    val layout = PanelLayout.fromKey(prefs.getString("layout", null))
    val enBar = if (prefs.contains("mod_soundbar")) prefs.getBoolean("mod_soundbar", true) else true
    val enBox = if (prefs.contains("mod_streambox")) prefs.getBoolean("mod_streambox", true) else true
    val enHeat = prefs.getBoolean("mod_roomheat", false)
    val hubUrl = prefs.getString("hub_url", "").orEmpty()
    val hubTok = prefs.getString("hub_token", "").orEmpty()
    val overrides = PaletteOverrides(
      tvHex = prefs.getString("pal_tv", "").orEmpty(),
      barHex = prefs.getString("pal_bar", "").orEmpty(),
      boxHex = prefs.getString("pal_box", "").orEmpty(),
      goldHex = prefs.getString("pal_gold", "").orEmpty(),
      surfaceAlpha = prefs.getFloat("pal_surface", 0f),
    )
    return PanelPilotUiState(
      mode = if (demo) ConnMode.DEMO else ConnMode.STANDBY,
      layout = layout,
      paletteOverrides = overrides,
      tvBrand = brand,
      tvIp = ip,
      tvMac = mac,
      token = tok,
      wsToken = wsTok,
      lgClientKey = lgKey,
      source = src,
      telemetry = if (demo) DEMO_TELEMETRY else TelemetryState(),
      status = if (demo) DEMO_STATUS else AvocStatus(),
      smartHubBackupJson = prefs.getString("smarthub_backup", null),
      enableSoundbar = enBar,
      enableStreamBox = enBox,
      enableRoomHeat = enHeat,
      hubUrl = hubUrl,
      hubToken = hubTok,
      soundbar = if (demo) DEMO_SOUNDBAR else SoundbarState(),
      streamBox = if (demo) DEMO_STREAMBOX else StreamBoxState(),
      roomHeat = if (demo) DEMO_ROOMHEAT else RoomHeatState(),
      hubRoot = if (demo) DEMO_HUB_ROOT else HubRootState(),
    )
  }

  fun clearToast() = _ui.update { it.copy(toast = null) }

  private fun flash(msg: String) = _ui.update { it.copy(toast = msg) }

  fun setLayout(next: PanelLayout) {
    prefs.edit().putString("layout", next.key).apply()
    _ui.update { it.copy(layout = next, toast = "Layout: ${next.label}") }
  }

  fun setTvBrand(next: TvBrand) {
    if (_ui.value.tvBrand == next) return
    prefs.edit().putString("tv_brand", next.key).apply()
    client.closeSamsungRemote()
    client.lg.close()
    _ui.update { it.copy(tvBrand = next, toast = "TV: ${next.label}") }
  }

  private fun runLgAction(
    pendingToast: String? = null,
    successMode: ConnMode? = ConnMode.LIVE,
    onSuccessToast: (String?) -> String? = { null },
    fallbackError: String = "LG webOS TV unreachable",
    block: ((String) -> Unit) -> dev.thepsychdr.panelpilot.net.LgResult<*>,
  ) {
    viewModelScope.launch {
      if (pendingToast != null) _ui.update { it.copy(wsPairing = true, toast = pendingToast) }
      val res = withContext(Dispatchers.IO) {
        block { msg -> _ui.update { it.copy(wsPairing = true, toast = msg) } }
      }
      if (!res.clientKey.isNullOrBlank()) {
        prefs.edit().putString("lg_client_key", res.clientKey).apply()
        _ui.update { it.copy(lgClientKey = res.clientKey) }
      }
      _ui.update {
        it.copy(
          wsPairing = false,
          mode = if (res.ok && successMode != null) successMode else it.mode,
          toast = if (res.ok) (onSuccessToast(res.clientKey) ?: it.toast) else (res.error ?: fallbackError),
        )
      }
    }
  }

  fun cycleLayout() = setLayout(_ui.value.layout.next())

  fun applyPalettePreset(preset: ColorPalettePreset) {
    val next = PaletteOverrides(preset.tvHex, preset.barHex, preset.boxHex, preset.goldHex, preset.surfaceAlpha)
    persistPalette(next)
    _ui.update { it.copy(paletteOverrides = next, toast = "Palette: ${preset.name}") }
  }

  fun updatePalette(transform: (PaletteOverrides) -> PaletteOverrides) {
    val next = transform(_ui.value.paletteOverrides)
    persistPalette(next)
    _ui.update { it.copy(paletteOverrides = next) }
  }

  fun resetPalette() {
    val empty = PaletteOverrides()
    persistPalette(empty)
    _ui.update { it.copy(paletteOverrides = empty, toast = "Colors reset to layout default") }
  }

  private fun persistPalette(p: PaletteOverrides) {
    prefs.edit()
      .putString("pal_tv", p.tvHex)
      .putString("pal_bar", p.barHex)
      .putString("pal_box", p.boxHex)
      .putString("pal_gold", p.goldHex)
      .putFloat("pal_surface", p.surfaceAlpha)
      .apply()
  }

  fun applyQuickPreset(preset: QuickSetupPreset) {
    val (enBar, enBox) = when (preset) {
      QuickSetupPreset.TV_ONLY -> false to false
      QuickSetupPreset.TV_SOUNDBAR -> true to false
      QuickSetupPreset.FULL_ROOM -> true to true
    }
    val enHeat = if (preset == QuickSetupPreset.TV_ONLY) false else _ui.value.enableRoomHeat
    prefs.edit()
      .putBoolean("mod_soundbar", enBar)
      .putBoolean("mod_streambox", enBox)
      .putBoolean("mod_roomheat", enHeat)
      .apply()
    _ui.update { it.copy(enableSoundbar = enBar, enableStreamBox = enBox, enableRoomHeat = enHeat, toast = "Quick Setup: ${preset.label}") }
    val cur = _ui.value
    if ((enBar || enBox || enHeat) && cur.mode != ConnMode.DEMO && LanRules.isPrivateHubUrl(cur.hubUrl)) {
      refreshHub(silent = true)
    }
  }

  fun setRoomHeatEnabled(on: Boolean) {
    prefs.edit().putBoolean("mod_roomheat", on).apply()
    _ui.update { it.copy(enableRoomHeat = on, toast = if (on) "Room Heat module enabled" else "Room Heat module hidden") }
    if (on && _ui.value.mode != ConnMode.DEMO && LanRules.isPrivateHubUrl(_ui.value.hubUrl)) {
      refreshHub(silent = true)
    }
  }

  fun heatSet(action: String, level: String? = null, label: String) {
    val valJson: JsonElement = if (level != null) JsonPrimitive(level) else JsonNull
    sendHubAct("heat", action, valJson, label) {
      if (action == "on") {
        val lv = level ?: "cozy"
        it.copy(roomHeat = it.roomHeat.copy(mode = "on", level = lv, summary = if (lv == "freezing") "Max heat active" else "Cozy heat active"))
      } else {
        it.copy(roomHeat = it.roomHeat.copy(mode = "off", summary = if (action == "stop") "Stopped" else "Cooling down"))
      }
    }
  }

  fun setSoundbarEnabled(on: Boolean) {
    prefs.edit().putBoolean("mod_soundbar", on).apply()
    _ui.update { it.copy(enableSoundbar = on, toast = if (on) "Soundbar module enabled" else "Soundbar module hidden") }
    if (on && _ui.value.mode != ConnMode.DEMO && LanRules.isPrivateHubUrl(_ui.value.hubUrl)) {
      refreshHub(silent = true)
    }
  }

  fun setStreamBoxEnabled(on: Boolean) {
    prefs.edit().putBoolean("mod_streambox", on).apply()
    _ui.update { it.copy(enableStreamBox = on, toast = if (on) "Streaming Box module enabled" else "Streaming Box module hidden") }
    if (on && _ui.value.mode != ConnMode.DEMO && LanRules.isPrivateHubUrl(_ui.value.hubUrl)) {
      refreshHub(silent = true)
    }
  }

  fun saveHubConfig(urlRaw: String, tokenRaw: String) {
    val cleanUrl = urlRaw.trim()
    val cleanTok = tokenRaw.trim()
    if (cleanUrl.isNotEmpty() && !LanRules.isPrivateHubUrl(cleanUrl)) {
      flash("Hub URL must be private LAN / Tailscale (http/https)")
      return
    }
    prefs.edit().putString("hub_url", cleanUrl).putString("hub_token", cleanTok).apply()
    _ui.update { it.copy(hubUrl = cleanUrl, hubToken = cleanTok) }
    if (cleanUrl.isNotEmpty()) refreshHub(silent = false) else flash("AV Hub cleared")
  }

  fun refreshHub(silent: Boolean = true) {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO || (!cur.enableSoundbar && !cur.enableStreamBox && !cur.enableRoomHeat) || !LanRules.isPrivateHubUrl(cur.hubUrl)) return
    viewModelScope.launch {
      val r = withContext(Dispatchers.IO) { client.hubGetState(cur.hubUrl, cur.hubToken) }
      if (r.ok) {
        val (bar, box, heat) = LanRules.parseHubState(r.body)
        _ui.update {
          it.copy(
            soundbar = bar ?: it.soundbar,
            streamBox = box ?: it.streamBox,
            roomHeat = heat ?: it.roomHeat,
            toast = if (silent) it.toast else "AV Hub synced",
          )
        }
      } else if (!silent) {
        flash(r.error ?: "AV Hub unreachable")
      }
    }
  }

  private fun sendHubAct(
    device: String,
    action: String,
    value: JsonElement = JsonNull,
    label: String,
    demoMutate: (PanelPilotUiState) -> PanelPilotUiState,
  ) {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update { demoMutate(it).copy(toast = "$label (Demo)") }
      return
    }
    if (!LanRules.isPrivateHubUrl(cur.hubUrl)) {
      flash("Add your AV Hub URL in Quick Setup")
      return
    }
    viewModelScope.launch {
      val r = withContext(Dispatchers.IO) { client.hubAct(cur.hubUrl, cur.hubToken, device, action, value) }
      if (r.ok) {
        val stateObj = r.body["state"] as? JsonObject
        if (stateObj != null) {
          val (bar, box, heat) = LanRules.parseHubState(stateObj)
          _ui.update { it.copy(soundbar = bar ?: it.soundbar, streamBox = box ?: it.streamBox, roomHeat = heat ?: it.roomHeat, toast = label) }
        } else {
          flash(label)
          refreshHub(silent = true)
        }
      } else {
        flash(r.error ?: "$label failed")
      }
    }
  }

  fun barTogglePower() {
    val nextOn = !_ui.value.soundbar.on
    sendHubAct("bar", "power", JsonPrimitive(if (nextOn) "on" else "off"), if (nextOn) "Soundbar On" else "Soundbar Standby") {
      it.copy(soundbar = it.soundbar.copy(on = nextOn))
    }
  }

  fun barToggleMute() {
    val nextMuted = !_ui.value.soundbar.muted
    sendHubAct("bar", "mute", JsonPrimitive(if (nextMuted) "on" else "off"), if (nextMuted) "Soundbar Muted" else "Soundbar Unmuted") {
      it.copy(soundbar = it.soundbar.copy(muted = nextMuted))
    }
  }

  fun barStepVolume(delta: Int) {
    val b = _ui.value.soundbar
    barSetVolume(b.volume + delta)
  }

  fun barSetVolume(target: Int) {
    val clamped = target.coerceIn(0, _ui.value.soundbar.maxVolume)
    sendHubAct("bar", "volume", JsonPrimitive(clamped), "Soundbar Vol $clamped") {
      it.copy(soundbar = it.soundbar.copy(volume = clamped, muted = false))
    }
  }

  fun movieMode() {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update {
        it.copy(
          demoPowerOn = true,
          soundbar = if (it.enableSoundbar) it.soundbar.copy(on = true, muted = false) else it.soundbar,
          streamBox = if (it.enableStreamBox) it.streamBox.copy(awake = true) else it.streamBox,
          status = it.status.copy(pictureMode = 65538, pictureModeName = "MOVIE"),
          toast = "Movie Mode active (Demo)",
        )
      }
      return
    }
    if (cur.mode != ConnMode.LIVE) powerOn()
    if (cur.canWrite) {
      setAvoc("Movie Mode", "Movie", "SetPictureMode", listOf(65538, 0)) {
        it.copy(pictureMode = 65538, pictureModeName = "MOVIE")
      }
    }
    if ((cur.enableSoundbar || cur.enableStreamBox) && LanRules.isPrivateHubUrl(cur.hubUrl)) {
      sendHubAct("chain", "baseline", JsonNull, "Movie Mode · Room Ready") { it }
    }
  }

  fun barSelectInput(inp: String) {
    sendHubAct("bar", "input", JsonPrimitive(inp), "Soundbar: ${inp.uppercase()}") {
      it.copy(soundbar = it.soundbar.copy(input = inp))
    }
  }

  fun barFixCutout() {
    sendHubAct("bar", "relock", JsonNull, "Soundbar audio relocked") {
      it.copy(soundbar = it.soundbar.copy(on = true))
    }
  }

  fun boxTogglePower() {
    val nextAwake = !_ui.value.streamBox.awake
    sendHubAct("cube", "key", JsonPrimitive(if (nextAwake) "wakeup" else "sleep"), if (nextAwake) "Box Wake" else "Box Sleep") {
      it.copy(streamBox = it.streamBox.copy(awake = nextAwake))
    }
  }

  fun boxKey(key: String, label: String) {
    sendHubAct("cube", "key", JsonPrimitive(key), "Box: $label") {
      val nextMedia = if (key == "play_pause") {
        if (it.streamBox.mediaState.equals("playing", ignoreCase = true)) "Paused" else "Playing"
      } else it.streamBox.mediaState
      it.copy(streamBox = it.streamBox.copy(awake = true, mediaState = nextMedia))
    }
  }

  fun boxSetPcmfx(on: Boolean) {
    sendHubAct("cube", "pcmfx", JsonPrimitive(if (on) "on" else "off"), if (on) "PCM FX On" else "PCM FX Off") {
      it.copy(streamBox = it.streamBox.copy(pcmfxEnabled = on))
    }
  }

  fun boxSetBoost(mode: String) {
    val lbl = when (mode) {
      "off" -> "Box HDR: SDR (Auto)"
      "hlg" -> "Box HDR: HLG → TV"
      else -> "Box HDR: PQ → TV"
    }
    sendHubAct("cube", "boost", JsonPrimitive(mode), lbl) {
      it.copy(streamBox = it.streamBox.copy(boostMode = mode))
    }
    // Give the Box HDMI infoframe + TV HDR pipeline ~2.5s to lock, then refresh both TV & Hub status.
    viewModelScope.launch {
      delay(2500L)
      if (_ui.value.mode != ConnMode.DEMO) refresh(silent = true)
    }
  }

  fun setDemoMode(enabled: Boolean) {
    prefs.edit().putBoolean("demo_mode", enabled).apply()
    if (enabled) {
      _ui.update {
        it.copy(
          mode = ConnMode.DEMO,
          health = HealthState(ok = true, paired = true, pairingOpen = false),
          telemetry = DEMO_TELEMETRY,
          status = DEMO_STATUS,
          soundbar = DEMO_SOUNDBAR,
          streamBox = DEMO_STREAMBOX,
          roomHeat = DEMO_ROOMHEAT,
          hubRoot = DEMO_HUB_ROOT,
          toast = "Demo mode active",
        )
      }
    } else {
      _ui.update { it.copy(mode = ConnMode.STANDBY, hubRoot = HubRootState()) }
      if (_ui.value.tvIp.isNotBlank() || _ui.value.hubLinked) refresh()
    }
  }

  fun connectTv(ipRaw: String, tokenOverride: String? = null, macRaw: String? = null) {
    val ip = ipRaw.trim()
    if (!LanRules.isPrivateTvLanIp(ip)) {
      flash(if (ip == "127.0.0.1") "Enter your TV's LAN IP (192.168.x.x), not 127.0.0.1" else "Enter a private LAN IP (192.168.x.x / 10.x)")
      return
    }
    val nextTok = tokenOverride?.trim()?.takeIf { it.isNotEmpty() } ?: _ui.value.token
    val nextMac = macRaw?.trim() ?: _ui.value.tvMac
    prefs.edit()
      .putString("tv_ip", ip)
      .putString("tv_mac", nextMac)
      .putString("token", nextTok)
      .putBoolean("demo_mode", false)
      .apply()
    _ui.update { it.copy(tvIp = ip, tvMac = nextMac, token = nextTok, mode = ConnMode.STANDBY) }
    refresh(autoPair = nextTok.isBlank())
  }

  fun powerOn() {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update { it.copy(demoPowerOn = true, toast = "Power ON (Demo)") }
      return
    }
    if (cur.tvMac.isNotBlank()) {
      viewModelScope.launch {
        val sent = withContext(Dispatchers.IO) { client.sendWakeOnLan(cur.tvMac, cur.tvIp) }
        flash(if (sent) "Wake-on-LAN sent" else "Invalid TV MAC (use AA:BB:CC:DD:EE:FF)")
        if (sent) {
          delay(2500)
          refresh()
        }
      }
      return
    }
    if (!LanRules.canPowerOnWithoutMac(cur.tvBrand)) {
      flash(LanRules.LG_WOL_MAC_REQUIRED_MSG)
      return
    }
    if (cur.tvIp.isNotBlank()) {
      viewModelScope.launch {
        if (cur.wsToken.isBlank()) {
          _ui.update { it.copy(wsPairing = true, toast = "Check TV — press Allow once (30s)...") }
        }
        val (ok, newTok, err) = withContext(Dispatchers.IO) { client.sendSamsungKey(cur.tvIp, "KEY_POWER", cur.wsToken) }
        if (!newTok.isNullOrBlank()) {
          prefs.edit().putString("ws_token", newTok).apply()
          _ui.update { it.copy(wsToken = newTok) }
        }
        _ui.update { it.copy(wsPairing = false) }
        flash(if (ok) "Power signal sent" else (err ?: "Add TV MAC in settings for standby wake"))
      }
    } else {
      flash("Set TV IP + MAC in top-right menu")
    }
  }

  fun powerOff() {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update { it.copy(demoPowerOn = false, toast = "Standby (Demo)") }
      return
    }
    if (cur.tvBrand == TvBrand.LG_WEBOS) {
      if (!LanRules.isPrivateTvLanIp(cur.tvIp)) {
        flash("Set your LG TV's LAN IP first")
        return
      }
      runLgAction(
        pendingToast = if (cur.lgClientKey.isBlank()) LgWebOsProtocol.PROMPT_MESSAGE else null,
        successMode = ConnMode.STANDBY,
        onSuccessToast = { "LG Standby sent" },
      ) { onPrompt -> client.lg.turnOff(cur.tvIp, cur.lgClientKey, onPrompt) }
      return
    }
    if (LanRules.shouldUseHubForTvControl(cur.tvBrand, cur.wsToken, cur.canControlHub)) {
      sendHubAct("tv", "key", JsonPrimitive("power"), "Standby sent (Hub)") {
        it.copy(mode = ConnMode.STANDBY)
      }
      return
    }
    if (cur.tvIp.isBlank()) {
      flash("Set TV IP first")
      return
    }
    viewModelScope.launch {
      if (cur.wsToken.isBlank()) {
        _ui.update { it.copy(wsPairing = true, toast = "Check TV — press Allow once (30s)...") }
      }
      val (ok, newTok, err) = withContext(Dispatchers.IO) { client.sendSamsungKey(cur.tvIp, "KEY_POWER", cur.wsToken) }
      if (!newTok.isNullOrBlank()) {
        prefs.edit().putString("ws_token", newTok).apply()
        _ui.update { it.copy(wsToken = newTok) }
      }
      if (ok) {
        _ui.update { it.copy(wsPairing = false, mode = ConnMode.STANDBY, toast = "Standby sent") }
      } else {
        _ui.update { it.copy(wsPairing = false) }
        flash(err ?: "Could not reach TV remote (:8002)")
      }
    }
  }

  fun pairSamsungRemote(ipOverride: String? = null, macOverride: String? = null) {
    val cur = _ui.value
    if (cur.wsPairing) return
    val ip = (ipOverride?.trim()?.takeIf { it.isNotEmpty() } ?: cur.tvIp).trim()
    if (!LanRules.isPrivateTvLanIp(ip)) {
      flash(if (ip == "127.0.0.1") "Enter your TV's LAN IP (192.168.x.x), not 127.0.0.1" else "Enter your TV's private LAN IP first")
      return
    }
    val nextMac = macOverride?.trim() ?: cur.tvMac
    if (cur.tvBrand == TvBrand.LG_WEBOS) {
      prefs.edit()
        .putString("tv_brand", cur.tvBrand.key)
        .putString("tv_ip", ip)
        .putString("tv_mac", nextMac)
        .putBoolean("demo_mode", false)
        .apply()
      _ui.update {
        it.copy(
          tvIp = ip,
          tvMac = nextMac,
          mode = if (it.mode == ConnMode.DEMO) ConnMode.STANDBY else it.mode,
        )
      }
      runLgAction(
        pendingToast = LgWebOsProtocol.PROMPT_MESSAGE,
        onSuccessToast = { k -> if (!k.isNullOrBlank()) "LG webOS paired — client key saved" else "LG webOS connected" },
        fallbackError = "LG webOS pairing failed",
      ) { onPrompt -> client.lg.pair(ip, clientKey = null, timeoutSec = 30L, onPrompt = onPrompt) }
      return
    }
    if (ip != cur.tvIp || nextMac != cur.tvMac) {
      prefs.edit().putString("tv_ip", ip).putString("tv_mac", nextMac).apply()
      _ui.update { it.copy(tvIp = ip, tvMac = nextMac) }
    }
    viewModelScope.launch {
      _ui.update { it.copy(wsPairing = true, toast = "Check TV — press Allow once (30s)...") }
      val (ok, newTok, err) = withContext(Dispatchers.IO) { client.pairSamsungRemote(ip, timeoutSec = 30L) }
      if (!newTok.isNullOrBlank()) {
        prefs.edit().putString("ws_token", newTok).apply()
        _ui.update { it.copy(wsToken = newTok) }
      }
      _ui.update {
        it.copy(
          wsPairing = false,
          toast = when {
            ok && !newTok.isNullOrBlank() -> "TV remote paired — token saved"
            ok -> "TV remote connected"
            else -> err ?: "TV remote pairing failed"
          },
        )
      }
    }
  }

  fun openTvDevMode(ipOverride: String? = null) {
    val cur = _ui.value
    if (cur.wsPairing) return
    if (cur.mode == ConnMode.DEMO) {
      flash(if (cur.tvBrand == TvBrand.LG_WEBOS) "LG InStart launched (Demo)" else "Dev Mode 1-2-3-4-5 sent (Demo)")
      return
    }
    if (cur.tvBrand == TvBrand.LG_WEBOS) {
      val ip = (ipOverride?.trim()?.takeIf { it.isNotEmpty() } ?: cur.tvIp).trim()
      if (!LanRules.isPrivateTvLanIp(ip)) {
        flash(if (ip == "127.0.0.1") "Enter your TV's LAN IP (192.168.x.x), not 127.0.0.1" else "Enter your TV's private LAN IP first")
        return
      }
      if (ip != cur.tvIp) {
        prefs.edit().putString("tv_ip", ip).apply()
        _ui.update { it.copy(tvIp = ip) }
      }
      runLgAction(
        pendingToast = if (cur.lgClientKey.isBlank()) LgWebOsProtocol.PROMPT_MESSAGE else "Launching LG InStart...",
        onSuccessToast = { "LG InStart launched (enter 0413 on TV)" },
        fallbackError = "Could not launch LG InStart",
      ) { onPrompt -> client.lg.launchInStart(ip, cur.lgClientKey, onPrompt) }
      return
    }
    if (LanRules.shouldUseHubForTvControl(cur.tvBrand, cur.wsToken, cur.canControlHub)) {
      sendHubAct("tv", "macro", JsonPrimitive("dev_mode"), "Sent 1-2-3-4-5 via Hub") { it }
      return
    }
    val ip = (ipOverride?.trim()?.takeIf { it.isNotEmpty() } ?: cur.tvIp).trim()
    if (!LanRules.isPrivateTvLanIp(ip)) {
      flash(if (ip == "127.0.0.1") "Enter your TV's LAN IP (192.168.x.x), not 127.0.0.1" else "Enter your TV's private LAN IP first")
      return
    }
    if (ip != cur.tvIp) {
      prefs.edit().putString("tv_ip", ip).apply()
      _ui.update { it.copy(tvIp = ip) }
    }
    viewModelScope.launch {
      val needsPair = cur.wsToken.isBlank()
      _ui.update {
        it.copy(
          wsPairing = true,
          toast = if (needsPair) "Check TV — press Allow once, then sending 1-2-3-4-5..." else "Sending 1-2-3-4-5 to TV Apps...",
        )
      }
      val (ok, newTok, err) = withContext(Dispatchers.IO) {
        client.sendSamsungKeys(ip, LanRules.DEV_MODE_KEYS, cur.wsToken, delayMs = 120L)
      }
      if (!newTok.isNullOrBlank()) {
        prefs.edit().putString("ws_token", newTok).apply()
        _ui.update { it.copy(wsToken = newTok) }
      }
      _ui.update {
        it.copy(
          wsPairing = false,
          toast = if (ok) "Sent 1-2-3-4-5 — enter Host PC IP & reboot TV" else (err ?: "Could not reach TV remote (:8002)"),
        )
      }
    }
  }

  override fun onCleared() {
    super.onCleared()
    client.closeSamsungRemote()
    client.lg.close()
  }

  fun sendRemoteKey(keyCode: String, label: String? = null) {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      flash("${label ?: keyCode} (Demo)")
      return
    }
    if (cur.tvBrand == TvBrand.LG_WEBOS) {
      if (!LanRules.isPrivateTvLanIp(cur.tvIp)) {
        flash("Set your LG TV's LAN IP first")
        return
      }
      val needsPair = cur.lgClientKey.isBlank()
      runLgAction(
        pendingToast = if (needsPair) LgWebOsProtocol.PROMPT_MESSAGE else null,
        onSuccessToast = { if (needsPair && !label.isNullOrBlank()) "LG paired · $label sent" else null },
      ) { onPrompt -> client.lg.sendPanelPilotKey(cur.tvIp, keyCode, cur.lgClientKey, onPrompt) }
      return
    }
    if (LanRules.shouldUseHubForTvControl(cur.tvBrand, cur.wsToken, cur.canControlHub)) {
      val hubKey = LanRules.hubKeyName(keyCode)
      if (hubKey != null) {
        sendHubAct("tv", "key", JsonPrimitive(hubKey), label ?: hubKey.uppercase()) { it }
        return
      }
    }
    if (!LanRules.isPrivateTvLanIp(cur.tvIp)) {
      flash("Set your TV's LAN IP first")
      return
    }
    viewModelScope.launch {
      val needsPair = cur.wsToken.isBlank()
      if (needsPair) {
        _ui.update { it.copy(wsPairing = true, toast = "Check TV — press Allow once (30s)...") }
      }
      val (ok, newTok, err) = withContext(Dispatchers.IO) {
        client.sendSamsungKey(cur.tvIp, keyCode, cur.wsToken)
      }
      if (!newTok.isNullOrBlank()) {
        prefs.edit().putString("ws_token", newTok).apply()
        _ui.update { it.copy(wsToken = newTok) }
      }
      _ui.update { it.copy(wsPairing = false) }
      if (!ok) {
        flash(err ?: "TV remote (:8002) unreachable")
      } else if (needsPair && !label.isNullOrBlank()) {
        flash("Paired · $label sent")
      }
    }
  }

  fun selectSource(src: String) {
    prefs.edit().putString("source", src).apply()
    _ui.update { it.copy(source = src) }
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      flash("Input: ${src.uppercase()}")
      return
    }
    val keyCode = LanRules.hdmiSourceKey(src)
    if (cur.tvBrand == TvBrand.LG_WEBOS && LanRules.isPrivateTvLanIp(cur.tvIp)) {
      runLgAction(
        pendingToast = if (cur.lgClientKey.isBlank()) LgWebOsProtocol.PROMPT_MESSAGE else null,
        onSuccessToast = { "LG switched to ${src.uppercase()}" },
        fallbackError = "LG input switch failed",
      ) { onPrompt -> client.lg.switchInput(cur.tvIp, src, cur.lgClientKey, onPrompt) }
      return
    }
    if (keyCode != null && cur.wsToken.isBlank() && cur.canControlHub) {
      val hubKey = LanRules.hubKeyName(keyCode)
      if (hubKey != null) {
        sendHubAct("tv", "key", JsonPrimitive(hubKey), "Switched to ${src.uppercase()}") { it }
        viewModelScope.launch {
          delay(400)
          refresh(silent = true)
        }
        return
      }
    }
    if (keyCode != null && cur.wsToken.isNotBlank() && LanRules.isPrivateTvLanIp(cur.tvIp)) {
      viewModelScope.launch {
        val (ok, newTok, err) = withContext(Dispatchers.IO) {
          client.sendSamsungKey(cur.tvIp, keyCode, cur.wsToken)
        }
        if (!newTok.isNullOrBlank()) {
          prefs.edit().putString("ws_token", newTok).apply()
          _ui.update { it.copy(wsToken = newTok) }
        }
        flash(if (ok) "Switched to ${src.uppercase()}" else (err ?: "Reading ${src.uppercase()}"))
        delay(250)
        refreshStatusOnly()
      }
    } else {
      refresh(silent = true)
    }
  }

  private fun refreshStatusOnly() {
    val cur = _ui.value
    if (cur.mode != ConnMode.LIVE) return
    viewModelScope.launch {
      val ip = cur.tvIp
      val src = cur.source
      val useHub = cur.health.app == "hub" || ip.isBlank()
      val status = withContext(Dispatchers.IO) {
        if (useHub && cur.hubLinked) {
          val hs = client.hubGet(cur.hubUrl, cur.hubToken, "/tv/status?refresh=1", timeoutSec = 10L)
          if (hs.ok && ((hs.body["root"] as? JsonPrimitive)?.booleanOrNull == true || (hs.body["ok"] as? JsonPrimitive)?.booleanOrNull == true)) {
            runCatching { client.json.decodeFromJsonElement<AvocStatus>(hs.body).copy(ok = true) }.getOrNull()
          } else null
        } else if (ip.isNotBlank()) {
          val s = client.get(ip, "/avoc/status?source=$src")
          if (s.ok) runCatching { client.json.decodeFromJsonElement<AvocStatus>(s.body) }.getOrNull() else null
        } else null
      }
      if (status != null) {
        _ui.update { it.copy(status = status) }
      }
    }
  }

  fun refresh(autoPair: Boolean = false, silent: Boolean = false) {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      if (!silent) flash("Demo telemetry refreshed")
      return
    }
    if ((cur.enableSoundbar || cur.enableStreamBox || cur.enableRoomHeat) && cur.hubLinked) {
      refreshHub(silent = true)
    }
    if (cur.tvIp.isBlank() && !cur.hubLinked) {
      if (!silent) flash("Tap TV pill to set your TV IP")
      return
    }
    if (cur.tvBrand == TvBrand.LG_WEBOS) {
      if (!LanRules.isPrivateTvLanIp(cur.tvIp)) {
        if (!silent) flash("Set your LG TV's LAN IP first")
        return
      }
      if (cur.lgClientKey.isBlank()) {
        if (!silent) flash("Tap Pair in Remote or Setup to link LG webOS")
        return
      }
      viewModelScope.launch {
        if (!silent) _ui.update { it.copy(busy = true) }
        val (volRes, inpRes) = withContext(Dispatchers.IO) {
          client.lg.getVolume(cur.tvIp, cur.lgClientKey) to client.lg.getExternalInputList(cur.tvIp, cur.lgClientKey)
        }
        val alive = volRes.ok || inpRes.ok
        _ui.update {
          it.copy(
            mode = if (alive) ConnMode.LIVE else ConnMode.STANDBY,
            tvModel = if (it.tvModel.isBlank()) "LG webOS (Exp)" else it.tvModel,
            tvPowerState = if (alive) "on" else "standby",
            lgInputs = inpRes.value ?: it.lgInputs,
            busy = false,
            toast = if (silent) it.toast else if (alive) "LG webOS connected" else (volRes.error ?: "LG webOS offline / standby"),
          )
        }
      }
      return
    }
    viewModelScope.launch {
      if (!silent) _ui.update { it.copy(busy = true) }
      val ip = cur.tvIp
      val src = cur.source
      val res = withContext(Dispatchers.IO) {
        if (ip.isBlank()) return@withContext listOf(null, null, null, null)
        val devInfo = if (silent && cur.tvModel.isNotBlank() && cur.tvMac.isNotBlank()) null else client.getSamsungDeviceInfo(ip)
        val h = client.get(ip, "/health")
        if (!h.ok) return@withContext listOf(devInfo, null, null, null)
        val health = runCatching { client.json.decodeFromJsonElement<HealthState>(h.body) }.getOrDefault(HealthState(ok = true))
        val t = client.get(ip, "/system/telemetry")
        val telem = if (t.ok) runCatching { client.json.decodeFromJsonElement<TelemetryState>(t.body) }.getOrNull() else null
        val s = client.get(ip, "/avoc/status?source=$src")
        val status = if (s.ok) runCatching { client.json.decodeFromJsonElement<AvocStatus>(s.body) }.getOrNull() else null
        listOf(devInfo, health, telem, status)
      }
      val devInfo = res[0] as? TvDeviceInfo
      val health = res[1] as? HealthState
      val telem = res[2] as? TelemetryState
      val status = res[3] as? AvocStatus
      val discoveredMac = devInfo?.mac?.takeIf { cur.tvMac.isBlank() }
      if (discoveredMac != null) prefs.edit().putString("tv_mac", discoveredMac).apply()

      // Query linked AV Hub /tv/status + /tv/telemetry passively when direct :47812 is unavailable.
      val needHubTv = cur.hubLinked && health == null
      var hubStatus: AvocStatus? = null
      var hubTelem: TelemetryState? = null
      var nextHubRoot = cur.hubRoot.copy(bridgeDirectOk = health != null)
      if (needHubTv) {
        val hubTriple = withContext(Dispatchers.IO) {
          val hs = client.hubGet(cur.hubUrl, cur.hubToken, "/tv/status", timeoutSec = 8L)
          val ht = if (health == null || telem == null) {
            client.hubGet(cur.hubUrl, cur.hubToken, "/tv/telemetry", timeoutSec = 6L)
          } else null
          var rootState = nextHubRoot
          var parsedS: AvocStatus? = null
          if (hs.ok) {
            rootState = LanRules.parseHubRootStatus(hs.body, rootState)
            if (rootState.hubRootOk == true || (hs.body["ok"] as? JsonPrimitive)?.booleanOrNull == true) {
              parsedS = runCatching { client.json.decodeFromJsonElement<AvocStatus>(hs.body).copy(ok = true) }.getOrNull()
            }
          } else if (hs.error != null) {
            rootState = rootState.copy(hubChecked = true, hubError = hs.error)
          }
          var parsedT: TelemetryState? = null
          if (ht != null && ht.ok) {
            val tOk = (ht.body["ok"] as? JsonPrimitive)?.booleanOrNull == true
            val tAvail = (ht.body["available"] as? JsonPrimitive)?.booleanOrNull ?: tOk
            val devModeInt = (ht.body["devMode"] as? JsonPrimitive)?.intOrNull
            rootState = rootState.copy(
              hubTelemetryAvailable = tOk && tAvail,
              devModeEnabled = devModeInt?.let { it == 1 } ?: rootState.devModeEnabled,
            )
            if (tOk) {
              parsedT = runCatching { client.json.decodeFromJsonElement<TelemetryState>(ht.body) }.getOrNull()
            }
          }
          Triple(parsedS, parsedT, rootState)
        }
        hubStatus = hubTriple.first
        hubTelem = hubTriple.second
        nextHubRoot = hubTriple.third
      }

      if (health == null) {
        if (hubStatus != null || hubTelem != null) {
          _ui.update {
            it.copy(
              mode = ConnMode.LIVE,
              tvModel = devInfo?.model ?: it.tvModel,
              tvPowerState = "on",
              tvMac = discoveredMac ?: it.tvMac,
              health = HealthState(ok = true, paired = true, pairingOpen = false, writesAllowed = true, tokenRequired = false, app = "hub"),
              telemetry = hubTelem ?: it.telemetry,
              status = hubStatus ?: it.status,
              hubRoot = nextHubRoot,
              busy = false,
            )
          }
          return@launch
        }
        val pwr = devInfo?.powerState ?: "standby"
        _ui.update {
          it.copy(
            mode = ConnMode.STANDBY,
            tvModel = devInfo?.model ?: it.tvModel,
            tvPowerState = pwr,
            tvMac = discoveredMac ?: it.tvMac,
            hubRoot = nextHubRoot,
            busy = false,
            toast = if (silent) it.toast else if (devInfo != null) "${devInfo.model ?: ip}: $pwr" else "TV offline / standby (${ip.ifBlank { "Hub" }})",
          )
        }
        return@launch
      }
      _ui.update {
        it.copy(
          mode = ConnMode.LIVE,
          tvModel = devInfo?.model ?: it.tvModel,
          tvPowerState = devInfo?.powerState ?: "on",
          tvMac = discoveredMac ?: it.tvMac,
          health = health,
          telemetry = telem ?: hubTelem ?: it.telemetry,
          status = status ?: hubStatus ?: it.status,
          hubRoot = nextHubRoot,
          busy = false,
        )
      }
      if (autoPair && health.tokenRequired != false && !health.paired && health.pairingOpen) {
        pairTv()
      }
    }
  }

  fun pairTv() {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      flash("Already paired in Demo mode")
      return
    }
    if (cur.tvIp.isBlank()) {
      flash("Set TV IP first")
      return
    }
    viewModelScope.launch {
      val r = withContext(Dispatchers.IO) { client.post(cur.tvIp, "/pair", JsonObject(emptyMap())) }
      val tok = r.body["token"]?.jsonPrimitive?.contentOrNull
      if (r.ok && !tok.isNullOrBlank()) {
        prefs.edit().putString("token", tok).apply()
        _ui.update { it.copy(token = tok, health = it.health.copy(paired = true), toast = "Paired with TV") }
      } else {
        flash(r.error ?: "Pairing window closed")
      }
    }
  }

  fun setAvoc(label: String, optName: String, method: String, args: List<Int>, optimistic: (AvocStatus) -> AvocStatus) {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update { it.copy(status = optimistic(it.status), lastLatencyMs = 19, toast = "$label: $optName") }
      return
    }
    if (!cur.canWrite) {
      flash("Pair TV first")
      return
    }
    val prev = cur.status
    _ui.update { it.copy(status = optimistic(it.status)) }
    viewModelScope.launch {
      val useHub = cur.health.app == "hub" || cur.tvIp.isBlank()
      val r = withContext(Dispatchers.IO) {
        if (useHub && cur.hubLinked) {
          val mapped = LanRules.hubAvocFallback(method, args, cur.source)
          if (mapped != null) {
            client.hubAct(cur.hubUrl, cur.hubToken, "tv", mapped.first, mapped.second, timeoutSec = 15L)
          } else {
            dev.thepsychdr.panelpilot.net.ApiReply(0, error = "Control requires direct LAN :47812")
          }
        } else {
          client.setAvoc(cur.tvIp, cur.token, method, args)
        }
      }
      if (r.ok) {
        val ms = r.body["elapsedMs"]?.jsonPrimitive?.intOrNull
          ?: (r.body["latencyMs"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()
        _ui.update { it.copy(lastLatencyMs = ms, toast = if (ms != null) "$label: $optName (${ms}ms)" else "$label: $optName") }
        delay(150)
        refreshStatusOnly()
      } else {
        _ui.update { it.copy(status = prev, toast = r.error ?: "Write failed") }
      }
    }
  }

  fun setScreensaver(work: Boolean, minutes: Int = 20) {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update {
        it.copy(
          telemetry = it.telemetry.copy(
            screensaverMode = if (work) "work" else "default",
            screensaverWorkRemainingSec = if (work) minutes * 60 else 0,
          ),
          toast = if (work) "Screensaver held ${minutes}m (auto-restores)" else "Normal screensaver restored",
        )
      }
      return
    }
    if (!cur.canWrite) {
      flash("Pair TV first")
      return
    }
    viewModelScope.launch {
      val r = withContext(Dispatchers.IO) {
        if ((cur.health.app == "hub" || cur.tvIp.isBlank()) && cur.hubLinked) {
          val payload = buildJsonObject {
            put("mode", if (work) "work" else "default")
            if (work) put("minutes", minutes)
          }
          client.hubAct(cur.hubUrl, cur.hubToken, "tv", "screensaver", payload, timeoutSec = 10L)
        } else {
          client.setScreensaver(cur.tvIp, cur.token, if (work) "work" else "default", if (work) minutes else null)
        }
      }
      if (r.ok) {
        flash(if (work) "Screensaver held ${minutes}m" else "Normal screensaver")
        refresh(silent = true)
      } else {
        flash(r.error ?: "Screensaver change failed")
      }
    }
  }

  fun tidySmartHub() {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update {
        it.copy(
          smartHubBackupJson = """{"panelpilotBackup":1,"tiles":18,"homeRecommendation":"true"}""",
          smartHubTiles = 4,
          toast = "Backup saved · Smart Hub 18 -> 4 tiles",
        )
      }
      return
    }
    if (!cur.canWrite) {
      flash("Pair TV first")
      return
    }
    viewModelScope.launch {
      _ui.update { it.copy(busy = true) }
      val msg = withContext(Dispatchers.IO) {
        val getR = client.get(cur.tvIp, "/system/smarthub", cur.token)
        if (!getR.ok) return@withContext getR.error ?: "Could not read Smart Hub"
        val hub = runCatching { client.json.decodeFromJsonElement<SmartHubState>(getR.body) }.getOrNull()
          ?: return@withContext "Invalid Smart Hub reply"
        val backup = getR.rawText
        prefs.edit().putString("smarthub_backup", backup).apply()
        val pruned = LanRules.pruneLauncher(hub.launcherList, client.json)
        val postR = client.setSmartHub(cur.tvIp, cur.token, "false", pruned?.json)
        if (!postR.ok) return@withContext postR.error ?: "Smart Hub update failed"
        if (pruned != null) "Backup saved · ${pruned.before} -> ${pruned.after} tiles"
        else "Backup saved · recommendations hidden"
      }
      _ui.update { it.copy(busy = false, smartHubBackupJson = prefs.getString("smarthub_backup", null), toast = msg) }
    }
  }

  fun restoreSmartHub() {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update { it.copy(smartHubTiles = 18, toast = "Smart Hub restored (18 tiles)") }
      return
    }
    val raw = prefs.getString("smarthub_backup", null)
    if (raw.isNullOrBlank()) {
      flash("No saved Smart Hub backup yet")
      return
    }
    viewModelScope.launch {
      val msg = withContext(Dispatchers.IO) {
        val hub = runCatching { client.json.decodeFromString<SmartHubState>(raw) }.getOrNull()
          ?: return@withContext "Corrupt backup"
        val r = client.setSmartHub(cur.tvIp, cur.token, hub.homeRecommendation, hub.launcherList)
        if (r.ok) "Smart Hub restored from backup" else r.error ?: "Restore failed"
      }
      flash(msg)
    }
  }

  fun setDevIp(ipRaw: String) {
    val ip = ipRaw.trim()
    if (!LanRules.isPrivateLanIp(ip)) {
      flash("Private LAN IP only (192.168.x.x / 10.x / 127.0.0.1)")
      return
    }
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update { it.copy(telemetry = it.telemetry.copy(devIp = ip), toast = "Dev IP -> $ip (restart TV)") }
      return
    }
    if (!cur.canWrite && !cur.hubLinked) {
      flash("Pair TV or link AV Hub first")
      return
    }
    viewModelScope.launch {
      val r = withContext(Dispatchers.IO) {
        val useHub = (cur.health.app == "hub" || cur.tvIp.isBlank() || !cur.hubRoot.bridgeDirectOk) && cur.hubLinked
        if (useHub) {
          client.hubAct(cur.hubUrl, cur.hubToken, "tv", "dev_ip", buildJsonObject { put("ip", ip) }, timeoutSec = 12L)
        } else {
          val direct = client.setDevIp(cur.tvIp, cur.token, ip)
          if (!direct.ok && cur.hubLinked) {
            client.hubAct(cur.hubUrl, cur.hubToken, "tv", "dev_ip", buildJsonObject { put("ip", ip) }, timeoutSec = 12L)
          } else direct
        }
      }
      if (r.ok) {
        _ui.update { it.copy(telemetry = it.telemetry.copy(devIp = ip)) }
        flash("Dev IP saved ($ip) · cold restart TV")
        refresh(silent = true)
      } else {
        flash(r.error ?: "Dev IP write failed")
      }
    }
  }

  fun runProbe() {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      _ui.update {
        it.copy(
          probeJson = """{
  "app": "PanelPilot",
  "mode": "demo",
  "verdict": "full",
  "avocGetters": 35,
  "allowlistedSetters": 29,
  "calibratedCallsBlocked": true
}""",
          toast = "Demo probe ready",
        )
      }
      return
    }
    if (cur.tvIp.isBlank()) {
      flash("Set TV IP first")
      return
    }
    viewModelScope.launch {
      val r = withContext(Dispatchers.IO) { client.get(cur.tvIp, "/probe") }
      if (r.ok) {
        _ui.update { it.copy(probeJson = r.rawText, toast = "Probe captured (sanitized)") }
      } else if (r.code == 404 || (r.error?.contains("unknown route", ignoreCase = true) == true)) {
        val appName = cur.health.app ?: "this TV bridge"
        flash("Not exposed by $appName — available on PanelPilot .tpk")
      } else {
        flash(r.error ?: "Probe failed")
      }
    }
  }
}
