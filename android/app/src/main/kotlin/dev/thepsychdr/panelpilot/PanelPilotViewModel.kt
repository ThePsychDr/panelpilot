package dev.thepsychdr.panelpilot

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.thepsychdr.panelpilot.net.AvocStatus
import dev.thepsychdr.panelpilot.net.HealthState
import dev.thepsychdr.panelpilot.net.LanRules
import dev.thepsychdr.panelpilot.net.PanelPilotClient
import dev.thepsychdr.panelpilot.net.SmartHubState
import dev.thepsychdr.panelpilot.net.TelemetryState
import dev.thepsychdr.panelpilot.net.TvDeviceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull

enum class ConnMode { DEMO, LIVE, STANDBY }

data class PanelPilotUiState(
  val mode: ConnMode = ConnMode.DEMO,
  val tvIp: String = "",
  val tvMac: String = "",
  val tvModel: String = "",
  val tvPowerState: String = "",
  val token: String = "",
  val wsToken: String = "",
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
) {
  val canWrite: Boolean get() = mode == ConnMode.DEMO || (mode == ConnMode.LIVE && token.isNotBlank())
}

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
    if (_ui.value.tvIp.isNotBlank() && _ui.value.mode != ConnMode.DEMO) {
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
  }

  private fun loadInitial(): PanelPilotUiState {
    val ip = prefs.getString("tv_ip", "").orEmpty()
    val mac = prefs.getString("tv_mac", "").orEmpty()
    val tok = prefs.getString("token", "").orEmpty()
    val wsTok = prefs.getString("ws_token", "").orEmpty()
    val src = prefs.getString("source", "hdmi4").orEmpty()
    val demo = prefs.getBoolean("demo_mode", ip.isBlank())
    return PanelPilotUiState(
      mode = if (demo) ConnMode.DEMO else ConnMode.STANDBY,
      tvIp = ip,
      tvMac = mac,
      token = tok,
      wsToken = wsTok,
      source = src,
      telemetry = if (demo) DEMO_TELEMETRY else TelemetryState(),
      status = if (demo) DEMO_STATUS else AvocStatus(),
    )
  }

  fun clearToast() = _ui.update { it.copy(toast = null) }

  private fun flash(msg: String) = _ui.update { it.copy(toast = msg) }

  fun setDemoMode(enabled: Boolean) {
    prefs.edit().putBoolean("demo_mode", enabled).apply()
    if (enabled) {
      _ui.update {
        it.copy(
          mode = ConnMode.DEMO,
          health = HealthState(ok = true, paired = true, pairingOpen = false),
          telemetry = DEMO_TELEMETRY,
          status = DEMO_STATUS,
          toast = "Demo mode active",
        )
      }
    } else {
      _ui.update { it.copy(mode = ConnMode.STANDBY) }
      if (_ui.value.tvIp.isNotBlank()) refresh()
    }
  }

  fun connectTv(ipRaw: String, tokenOverride: String? = null, macRaw: String? = null) {
    val ip = ipRaw.trim()
    if (!LanRules.isPrivateLanIp(ip)) {
      flash("Enter a private LAN IP (192.168.x.x / 10.x)")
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
    if (cur.tvIp.isNotBlank()) {
      viewModelScope.launch {
        val (ok, newTok, err) = withContext(Dispatchers.IO) { client.sendSamsungKey(cur.tvIp, "KEY_POWER", cur.wsToken) }
        if (!newTok.isNullOrBlank()) {
          prefs.edit().putString("ws_token", newTok).apply()
          _ui.update { it.copy(wsToken = newTok) }
        }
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
    if (cur.tvIp.isBlank()) {
      flash("Set TV IP first")
      return
    }
    viewModelScope.launch {
      val (ok, newTok, err) = withContext(Dispatchers.IO) { client.sendSamsungKey(cur.tvIp, "KEY_POWER", cur.wsToken) }
      if (!newTok.isNullOrBlank()) {
        prefs.edit().putString("ws_token", newTok).apply()
        _ui.update { it.copy(wsToken = newTok) }
      }
      if (ok) {
        _ui.update { it.copy(mode = ConnMode.STANDBY, toast = "Standby sent") }
      } else {
        flash(err ?: "Could not reach TV remote (:8002)")
      }
    }
  }

  fun selectSource(src: String) {
    prefs.edit().putString("source", src).apply()
    _ui.update { it.copy(source = src) }
    if (_ui.value.mode == ConnMode.DEMO) {
      flash("Input: ${src.uppercase()}")
    } else {
      refresh()
    }
  }

  fun refresh(autoPair: Boolean = false) {
    val cur = _ui.value
    if (cur.mode == ConnMode.DEMO) {
      flash("Demo telemetry refreshed")
      return
    }
    if (cur.tvIp.isBlank()) {
      flash("Tap TV pill to set your TV IP")
      return
    }
    viewModelScope.launch {
      _ui.update { it.copy(busy = true) }
      val ip = cur.tvIp
      val src = cur.source
      val res = withContext(Dispatchers.IO) {
        val devInfo = client.getSamsungDeviceInfo(ip)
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
      if (health == null) {
        val pwr = devInfo?.powerState ?: "standby"
        _ui.update {
          it.copy(
            mode = ConnMode.STANDBY,
            tvModel = devInfo?.model ?: it.tvModel,
            tvPowerState = pwr,
            tvMac = discoveredMac ?: it.tvMac,
            busy = false,
            toast = if (devInfo != null) "${devInfo.model ?: ip}: $pwr" else "TV offline / standby ($ip)",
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
          telemetry = telem ?: it.telemetry,
          status = status ?: it.status,
          busy = false,
        )
      }
      if (autoPair && !health.paired && health.pairingOpen) {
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
      val r = withContext(Dispatchers.IO) { client.setAvoc(cur.tvIp, cur.token, method, args) }
      if (r.ok) {
        val ms = r.body["elapsedMs"]?.jsonPrimitive?.intOrNull
        _ui.update { it.copy(lastLatencyMs = ms, toast = if (ms != null) "$label: $optName (${ms}ms)" else "$label: $optName") }
        refresh()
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
        client.setScreensaver(cur.tvIp, cur.token, if (work) "work" else "default", if (work) minutes else null)
      }
      if (r.ok) {
        flash(if (work) "Screensaver held ${minutes}m" else "Normal screensaver")
        refresh()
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
    if (!cur.canWrite) {
      flash("Pair TV first")
      return
    }
    viewModelScope.launch {
      val r = withContext(Dispatchers.IO) { client.setDevIp(cur.tvIp, cur.token, ip) }
      if (r.ok) {
        flash("Dev IP saved ($ip) · restart TV")
        refresh()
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
      } else {
        flash(r.error ?: "Probe failed")
      }
    }
  }
}
