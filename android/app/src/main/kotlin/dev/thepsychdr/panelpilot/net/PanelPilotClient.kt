package dev.thepsychdr.panelpilot.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class HubRootState(
  val bridgeDirectOk: Boolean = false,
  val hubChecked: Boolean = false,
  val hubRootOk: Boolean? = null,
  val hubTransport: String? = null,
  val hubAcquiredAt: String? = null,
  val hubLatencyMs: Int? = null,
  val hubError: String? = null,
  val hubTelemetryAvailable: Boolean = false,
  val devModeEnabled: Boolean? = null,
) {
  val bridgeLive: Boolean
    get() = bridgeDirectOk || hubTransport == "tv_http" || hubTelemetryAvailable

  fun summaryBadge(hubLinked: Boolean, isDemo: Boolean): String = when {
    isDemo -> "BRIDGE + ROOT (DEMO)"
    bridgeDirectOk && hubRootOk == true -> "DIRECT :47812 · ROOT LIVE"
    bridgeDirectOk -> "DIRECT :47812 LIVE"
    hubRootOk == true && hubTransport == "tv_http" -> "HUB :47812 · ROOT LIVE"
    hubRootOk == true -> "HUB ROOT (${hubTransport ?: "SSH"})"
    hubRootOk == false -> "ROOT DOWN"
    hubLinked -> "HUB LINKED"
    else -> "BRIDGE OFFLINE"
  }
}

@Serializable
data class HealthState(
  val ok: Boolean = false,
  val paired: Boolean = false,
  val pairingOpen: Boolean = false,
  val writesAllowed: Boolean? = null,
  val tokenRequired: Boolean? = null,
  val app: String? = null,
  val version: String? = null,
)

@Serializable
data class TelemetryState(
  val ok: Boolean = false,
  val panelHours: Double? = null,
  val longCompHoursSince: Double? = null,
  val shortCompMinSince: Int? = null,
  val longComps: Int? = null,
  val shortComps: Int? = null,
  val shortCompPass: Boolean? = null,
  val longCompPass: Boolean? = null,
  val pmicErrors: Int? = null,
  val micomErrors: Int? = null,
  val screensaverCount: Int? = null,
  val socTempC: Double? = null,
  val cpuPct: Double? = null,
  val ramUsedMiB: Int? = null,
  val ramTotalMiB: Int? = null,
  val screensaverMode: String? = null,
  val screensaverWorkRemainingSec: Int? = null,
  val devIp: String? = null,
)

@Serializable
data class AvocStatus(
  val ok: Boolean = false,
  val source: String? = null,
  val pictureModeName: String? = null,
  val hdmiDeviceType: Int? = null,
  val hdmiDeviceTypeName: String? = null,
  val pcMode: Int? = null,
  val uhdColorMode: Int? = null,
  val extUhdColorMode: Int? = null,
  val gameMode: Int? = null,
  val realGameMode: Int? = null,
  val lowInputLag: Int? = null,
  val hdrStatus: Int? = null,
  val hdrType: Int? = null,
  val hdr10PlusMode: Int? = null,
  val hdr10PlusGaming: Int? = null,
  val hgigMode: Int? = null,
  val hdmiBlackLevel: Int? = null,
  val peakBrightness: Int? = null,
  val pictureMode: Int? = null,
  val brightness: Int? = null,
  val contrast: Int? = null,
  val gamma: Int? = null,
  val sharpness: Int? = null,
  val colorSpace: Int? = null,
  val colorTone: Int? = null,
  val dynamicContrast: Int? = null,
  val dynamicBlackEq: Int? = null,
  val autoMotionPlus: Int? = null,
  val smcOnOff: Int? = null,
  val filmmakerAuto: Int? = null,
) {
  fun hdrLabel(): String = when {
    hdrStatus == 0 && (hdrType == null || hdrType == 0) -> "SDR"
    hdrType == 0 -> "SDR"
    hdrType == 1 || hdrType == 2 -> "HDR10 PQ"
    hdrType == 3 -> "HDR10+"
    hdrType == 5 -> "HLG"
    hdrStatus == 1 -> "HDR"
    else -> "SDR"
  }

  fun isHdrActive(): Boolean = hdrLabel() != "SDR"

  fun colorSpaceLabel(): String = when (colorSpace) {
    0 -> "Auto"
    1 -> "Native"
    4 -> "Custom"
    5 -> "Normal"
    null -> "--"
    else -> colorSpace.toString()
  }

  fun colorToneLabel(): String = when (colorTone) {
    0 -> "Cool 2"
    1 -> "Cool"
    2 -> "Std"
    3 -> "Warm 1"
    4 -> "Warm 2"
    null -> "--"
    else -> colorTone.toString()
  }

  fun shortModeLabel(): String = (pictureModeName ?: when (pictureMode) {
    65547 -> "GAME"
    65538 -> "MOVIE"
    65537 -> "STD"
    65542 -> "NAT"
    655360 -> "FMM"
    655361 -> "FMM HDR"
    else -> "--"
  }).replace("_", " ").replace("FILM MAKER", "FMM").replace("FREESYNC PREMIUM PRO", "FREESYNC")
}

data class TvDeviceInfo(
  val model: String? = null,
  val name: String? = null,
  val powerState: String? = null,
  val mac: String? = null,
  val os: String? = null,
)

@Serializable
data class SmartHubState(
  val ok: Boolean = false,
  val homeRecommendation: String? = null,
  val launcherList: String? = null,
)

data class PruneResult(
  val json: String,
  val before: Int,
  val after: Int,
  val removed: Int,
)

enum class TvBrand(val key: String, val label: String, val shortLabel: String) {
  SAMSUNG_TIZEN("samsung_tizen", "Samsung Tizen", "Samsung"),
  LG_WEBOS("lg_webos", "LG webOS (Experimental)", "LG (Exp)");

  companion object {
    fun fromKey(raw: String?): TvBrand = when (raw?.trim()?.lowercase()) {
      "lg", "lg_webos", "webos" -> LG_WEBOS
      else -> SAMSUNG_TIZEN
    }
  }
}

enum class QuickSetupPreset(val key: String, val label: String) {
  TV_ONLY("tv_only", "TV Only"),
  TV_SOUNDBAR("tv_soundbar", "TV + Bar"),
  FULL_ROOM("full_room", "Full Room"),
}

data class SoundbarState(
  val ok: Boolean = false,
  val name: String = "Soundbar",
  val on: Boolean = false,
  val volume: Int = 20,
  val maxVolume: Int = 50,
  val muted: Boolean = false,
  val input: String = "tv",
  val soundField: String = "auto",
  val inputs: List<String> = listOf("tv", "hdmi1", "hdmi2", "bt"),
) {
  fun inputLabel(): String = when (input.lowercase()) {
    "tv", "earc", "extinput:tv" -> "eARC"
    "hdmi1", "extinput:hdmi?port=1" -> "HDMI 1"
    "hdmi2", "extinput:hdmi?port=2" -> "HDMI 2"
    "hdmi3", "extinput:hdmi?port=3" -> "HDMI 3"
    "bt", "bluetooth", "extinput:btaudio" -> "BT"
    else -> input.uppercase()
  }
}

data class StreamBoxState(
  val ok: Boolean = false,
  val name: String = "Streaming Box",
  val awake: Boolean = false,
  val topApp: String = "",
  val mediaState: String = "",
  val mediaTitle: String = "",
  val hdrMode: String = "",
  val boostMode: String = "off",
  val boostState: String = "",
  val dynamicRange: String = "",
  val pcmfxInstalled: Boolean = false,
  val pcmfxEnabled: Boolean = false,
) {
  fun hdrHandshakeSummary(tvHdrLabel: String, tvOk: Boolean, hubConnected: Boolean): String {
    if (!hubConnected) return "Link Hub in Connect to switch Box HDR"
    val tvSide = if (tvOk) tvHdrLabel else "Standby"
    if (!ok) return "Box offline · TV sees $tvSide"
    val bState = boostState.lowercase()
    val bMode = boostMode.lowercase()
    if (bState == "real-hdr") return "Box: Real HDR (auto) → TV: $tvSide"
    if (dynamicRange.isNotEmpty() && !dynamicRange.equals("adaptive", ignoreCase = true) && bMode == "off") {
      return "Box Range is ${dynamicRange.replaceFirstChar { it.uppercase() }} (needs Adaptive) · TV: $tvSide"
    }
    val boxSide = when (bMode) {
      "hdr" -> "PQ flag"
      "hlg" -> "HLG flag"
      else -> if (hdrMode.uppercase().contains("HDR")) "Auto HDR" else "SDR (auto)"
    }
    return "Box: $boxSide → TV: $tvSide"
  }
}

data class RoomHeatState(
  val ok: Boolean = false,
  val mode: String = "off",
  val level: String = "cozy",
  val summary: String = "Off",
) {
  val isOn: Boolean get() = mode.equals("on", ignoreCase = true)
}

data class ApiReply(
  val code: Int,
  val body: JsonObject = JsonObject(emptyMap()),
  val rawText: String = "",
  val error: String? = null,
) {
  val ok: Boolean get() = code in 200..299 && error == null
}

object LanRules {
  const val SAMSUNG_WS_CLIENT_NAME = "PanelPilot"
  const val LG_WOL_MAC_REQUIRED_MSG = "Enter your LG TV MAC in Setup for Wake-on-LAN Power On"
  val DEV_MODE_KEYS = listOf("KEY_1", "KEY_2", "KEY_3", "KEY_4", "KEY_5")

  /** LG webOS TVs can only wake from standby via Wake-on-LAN (never via SSAP turnOff or Samsung :8002). */
  fun canPowerOnWithoutMac(brand: TvBrand): Boolean = brand != TvBrand.LG_WEBOS

  /** Only route unpaired Samsung TV controls to a linked AV Hub — never hijack direct LG webOS controls. */
  fun shouldUseHubForTvControl(brand: TvBrand, wsToken: String, canControlHub: Boolean): Boolean =
    brand != TvBrand.LG_WEBOS && wsToken.isBlank() && canControlHub

  fun hdmiSourceKey(source: String): String? = when (source.trim().lowercase()) {
    "hdmi1" -> "KEY_HDMI1"
    "hdmi2" -> "KEY_HDMI2"
    "hdmi3" -> "KEY_HDMI3"
    "hdmi4" -> "KEY_HDMI4"
    else -> null
  }

  fun hubKeyName(samsungKey: String): String? = when (samsungKey.trim().uppercase()) {
    "KEY_POWER" -> "power"
    "KEY_HOME" -> "home"
    "KEY_RETURN" -> "back"
    "KEY_EXIT" -> "exit"
    "KEY_UP" -> "up"
    "KEY_DOWN" -> "down"
    "KEY_LEFT" -> "left"
    "KEY_RIGHT" -> "right"
    "KEY_ENTER" -> "enter"
    "KEY_MENU" -> "menu"
    "KEY_CONTENTS" -> "contents"
    "KEY_SOURCE" -> "source"
    "KEY_HDMI1" -> "hdmi1"
    "KEY_HDMI2" -> "hdmi2"
    "KEY_HDMI3" -> "hdmi3"
    "KEY_HDMI4" -> "hdmi4"
    "KEY_VOLUP" -> "vol_up"
    "KEY_VOLDOWN" -> "vol_down"
    "KEY_MUTE" -> "mute"
    "KEY_PLAY" -> "play"
    "KEY_PAUSE" -> "pause"
    "KEY_STOP" -> "stop"
    "KEY_FF" -> "ff"
    "KEY_REWIND" -> "rewind"
    "KEY_INFO" -> "info"
    "KEY_TOOLS" -> "tools"
    "KEY_GUIDE" -> "guide"
    "KEY_CAPTION" -> "caption"
    "KEY_0" -> "0"
    "KEY_1" -> "1"
    "KEY_2" -> "2"
    "KEY_3" -> "3"
    "KEY_4" -> "4"
    "KEY_5" -> "5"
    "KEY_6" -> "6"
    "KEY_7" -> "7"
    "KEY_8" -> "8"
    "KEY_9" -> "9"
    else -> null
  }

  /** Parses GET /tv/status from a linked AV Hub into HubRootState. */
  fun parseHubRootStatus(root: JsonObject, base: HubRootState = HubRootState()): HubRootState {
    val rootPrim = root["root"] as? JsonPrimitive
    val rootOk = rootPrim?.booleanOrNull
    val transport = (root["transport"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val acquiredAt = (root["acquiredAt"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val err = (root["error"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val latMs = (root["latencyMs"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()
    return base.copy(
      hubChecked = true,
      hubRootOk = rootOk,
      hubTransport = transport,
      hubAcquiredAt = acquiredAt,
      hubLatencyMs = latMs,
      hubError = if (rootOk == true) null else err,
    )
  }

  /** Maps direct AVOC setter calls to linked AV Hub POST /act (device="tv") when direct :47812 is unavailable. */
  fun hubAvocFallback(method: String, args: List<Int>, source: String): Pair<String, JsonElement>? {
    val src = source.trim().lowercase().ifBlank { "hdmi4" }
    return when (method) {
      "SetGameMode" -> {
        val v = args.getOrNull(1) ?: return null
        "gameMode" to buildJsonObject { put("mode", v); put("source", src) }
      }
      "SetPeakBrightness" -> {
        val name = when (args.getOrNull(0)) {
          0 -> "off"
          1 -> "medium"
          2 -> "high"
          else -> return null
        }
        "hdr_tune" to buildJsonObject { put("source", src); put("peak", name) }
      }
      "SetHgigMode" -> {
        val v = args.getOrNull(1) ?: return null
        if (v !in 0..1) return null
        "hdr_tune" to buildJsonObject { put("source", src); put("hgig", v) }
      }
      "SetHdr10PlusGaming" -> {
        val name = when (args.getOrNull(0)) {
          0 -> "off"
          1 -> "basic"
          2 -> "advanced"
          else -> return null
        }
        "hdr_tune" to buildJsonObject { put("source", src); put("hdr10PlusGaming", name) }
      }
      "SetHdmiBlackLevel" -> {
        val name = when (args.getOrNull(0)) {
          0 -> "normal"
          1 -> "low"
          2 -> "auto"
          else -> return null
        }
        "hdr_tune" to buildJsonObject { put("source", src); put("hdmiBlackLevel", name) }
      }
      "SetPictureMode" -> {
        when (args.getOrNull(0)) {
          65547 -> "gameMode" to buildJsonObject { put("mode", 1); put("source", src) }
          65538 -> "pictureMode" to JsonPrimitive("Movie")
          655360, 655361 -> "pictureMode" to JsonPrimitive("FilmmakerMode")
          65537 -> "pictureMode" to JsonPrimitive("Standard")
          65542 -> "pictureMode" to JsonPrimitive("Dynamic")
          else -> null
        }
      }
      else -> null
    }
  }

  /** True when the TV bridge permits writes either via a saved token or an explicit tokenless local bridge. */
  fun canWriteLive(token: String, health: HealthState): Boolean =
    token.isNotBlank() || (health.tokenRequired == false && health.writesAllowed != false)

  private val privateIp = Regex(
    "^(10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}|192\\.168\\.\\d{1,3}\\.\\d{1,3}|172\\.(1[6-9]|2\\d|3[01])\\.\\d{1,3}\\.\\d{1,3}|127\\.0\\.0\\.1)$"
  )

  fun isPrivateLanIp(ip: String): Boolean {
    val trimmed = ip.trim()
    if (!privateIp.matches(trimmed)) return false
    return trimmed.split('.').all { it.toIntOrNull() in 0..255 }
  }

  /** Private LAN IPv4 for a TV on the network (rejects 127.0.0.1 loopback, which is only valid for Dev Mode Host IP). */
  fun isPrivateTvLanIp(ip: String): Boolean {
    val trimmed = ip.trim()
    return trimmed != "127.0.0.1" && isPrivateLanIp(trimmed)
  }

  /** Accepts private LAN, CGNAT VPN, *.ts.net, or *.local http(s) hub URLs. */
  fun isPrivateHubUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    if (scheme != "http" && scheme != "https") return false
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
    if (host.endsWith(".ts.net") || host.endsWith(".local")) return true
    if (isPrivateTvLanIp(host)) return true
    val parts = host.split('.').mapNotNull { it.toIntOrNull() }
    return parts.size == 4 && parts[0] == 100 && parts[1] in 64..127
  }

  fun parseHubState(root: JsonObject): Triple<SoundbarState?, StreamBoxState?, RoomHeatState?> {
    fun JsonObject?.str(key: String): String? = (this?.get(key) as? JsonPrimitive)?.contentOrNull
    fun JsonObject?.bool(key: String): Boolean = (this?.get(key) as? JsonPrimitive)?.booleanOrNull == true
    fun JsonObject?.int(key: String): Int? = (this?.get(key) as? JsonPrimitive)?.intOrNull

    val barObj = root["bar"] as? JsonObject
    val parsedBar = barObj?.let { b ->
      val pwr = b.str("power")?.lowercase().orEmpty()
      val optsObj = b["options"] as? JsonObject
      val inputsList = (optsObj?.get("inputs") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .orEmpty()
      SoundbarState(
        ok = b.bool("ok"),
        name = b.str("name")?.takeIf { it.isNotBlank() } ?: "Soundbar",
        on = pwr == "active" || pwr == "on",
        volume = b.int("volume") ?: 0,
        maxVolume = b.int("maxVolume") ?: 50,
        muted = b.bool("mute"),
        input = b.str("input") ?: "tv",
        soundField = b.str("soundField") ?: "auto",
        inputs = inputsList.ifEmpty { listOf("tv", "hdmi1", "hdmi2", "bt") },
      )
    }
    val cubeObj = root["cube"] as? JsonObject
    val parsedBox = cubeObj?.let { c ->
      val media = c["media"] as? JsonObject
      val top = c["top"] as? JsonObject
      val hdmi = c["hdmi"] as? JsonObject
      val pcm = c["pcmfx"] as? JsonObject
      val boost = c["boost"] as? JsonObject
      val boostRunning = boost.bool("running")
      val boostRaw = boost.str("mode")?.lowercase() ?: "off"
      val boostState = boost.str("state")?.lowercase().orEmpty()
      val dynRange = c.str("dynamicRange")?.lowercase().orEmpty()
      StreamBoxState(
        ok = c.bool("ok"),
        name = c.str("name")?.takeIf { it.isNotBlank() } ?: "Streaming Box",
        awake = c.bool("awake"),
        topApp = media.str("label") ?: top.str("label").orEmpty(),
        mediaState = media.str("state").orEmpty(),
        mediaTitle = media.str("title").orEmpty(),
        hdrMode = hdmi.str("hdr").orEmpty(),
        boostMode = if (boostRunning) boostRaw else "off",
        boostState = if (boostRunning) boostState else "",
        dynamicRange = dynRange,
        pcmfxInstalled = pcm.bool("installed"),
        pcmfxEnabled = pcm.bool("enabled"),
      )
    }
    val heatObj = root["heat"] as? JsonObject
    val parsedHeat = heatObj?.let { h ->
      val mode = h.str("mode")?.lowercase() ?: "off"
      val level = h.str("level")?.lowercase() ?: "cozy"
      val warming = when (val w = h["warming"]) {
        is JsonPrimitive -> w.contentOrNull?.trim().orEmpty()
        is JsonArray -> w.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
          .joinToString(" · ")
        else -> ""
      }
      RoomHeatState(
        ok = h.bool("ok") || h.bool("running"),
        mode = mode,
        level = level,
        summary = warming.ifEmpty { if (mode == "on") "Heating ($level)" else "Off" },
      )
    }
    return Triple(parsedBar, parsedBox, parsedHeat)
  }

  fun baseUrl(ip: String, port: Int = 47812): String = "http://${ip.trim()}:$port"

  fun buildSamsungWsUrl(
    ip: String,
    wsToken: String? = null,
    clientName: String = SAMSUNG_WS_CLIENT_NAME,
  ): String {
    val nameB64 = Base64.getEncoder().encodeToString(clientName.toByteArray(Charsets.UTF_8))
    val tok = wsToken?.trim().orEmpty()
    val tokPart = if (tok.isNotEmpty()) "&token=$tok" else ""
    return "wss://${ip.trim()}:8002/api/v2/channels/samsung.remote.control?name=$nameB64$tokPart"
  }

  /**
   * Extracts Samsung's :8002 remote pairing token from ms.channel.connect payload.
   * Checks data.token first, then falls back to data.clients[*].attributes.token (preferring matching client name).
   */
  fun extractSamsungWsToken(
    dataObj: JsonObject?,
    clientName: String = SAMSUNG_WS_CLIENT_NAME,
  ): String? {
    if (dataObj == null) return null
    val direct = dataObj["token"]?.jsonPrimitive?.contentOrNull?.trim()
    if (!direct.isNullOrEmpty()) return direct
    val clients = runCatching { dataObj["clients"]?.jsonArray }.getOrNull() ?: return null
    val expectedB64 = Base64.getEncoder().encodeToString(clientName.toByteArray(Charsets.UTF_8))
    var fallback: String? = null
    for (el in clients) {
      val attrs = (el as? JsonObject)?.get("attributes") as? JsonObject ?: continue
      val tok = attrs["token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      if (tok.isEmpty()) continue
      val name = attrs["name"]?.jsonPrimitive?.contentOrNull?.trim()
      if (name == expectedB64 || name == clientName) return tok
      if (fallback == null) fallback = tok
    }
    return fallback
  }

  /** Builds a standard 102-byte Wake-on-LAN magic packet (6x 0xFF + 16x MAC), or null if MAC is invalid. */
  fun buildWolPacket(mac: String): ByteArray? {
    val clean = mac.trim().replace("-", ":").uppercase()
    val parts = clean.split(":")
    if (parts.size != 6) return null
    val bytes = ByteArray(6)
    for (i in 0 until 6) {
      val v = parts[i].toIntOrNull(16) ?: return null
      if (parts[i].length != 2 || v !in 0..255) return null
      bytes[i] = v.toByte()
    }
    val packet = ByteArray(6 + 16 * 6)
    for (i in 0 until 6) packet[i] = 0xFF.toByte()
    for (rep in 0 until 16) System.arraycopy(bytes, 0, packet, 6 + rep * 6, 6)
    return packet
  }

  fun pruneLauncher(raw: String?, json: Json = Json): PruneResult? {
    if (raw.isNullOrBlank()) return null
    val doc = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
    val layer = doc["app_layer"]?.jsonObject ?: return null
    val orig = layer["list"]?.jsonArray ?: return null
    val kept = mutableListOf<JsonElement>()
    var removed = 0
    var hasHdmi = false
    for (el in orig) {
      val obj = el as? JsonObject
      val cid = obj?.get("component_id")?.jsonPrimitive?.contentOrNull.orEmpty()
      if (cid == "s/livetv@TVPLUS" || cid.startsWith("d/webapp@")) {
        removed++
        continue
      }
      kept += el
      val t = obj?.get("t")?.jsonPrimitive?.contentOrNull
      val id = obj?.get("id")?.jsonPrimitive?.contentOrNull.orEmpty()
      if (t == "src" || id.contains("HDMI")) hasHdmi = true
    }
    if (!hasHdmi || kept.isEmpty() || removed == 0) return null
    val newLayer = buildJsonObject {
      for ((k, v) in layer) {
        when (k) {
          "list" -> put(k, JsonArray(kept))
          "count" -> put(k, kept.size)
          else -> put(k, v)
        }
      }
    }
    val newDoc = buildJsonObject {
      for ((k, v) in doc) {
        if (k == "app_layer") put(k, newLayer) else put(k, v)
      }
    }
    return PruneResult(
      json = newDoc.toString(),
      before = orig.size,
      after = kept.size,
      removed = removed,
    )
  }
}

class PanelPilotClient {
  val lg = LgWebOsClient()
  val json = Json { ignoreUnknownKeys = true; isLenient = true; prettyPrint = true }
  private val jsonType = "application/json; charset=utf-8".toMediaType()
  private val http = OkHttpClient.Builder()
    .connectTimeout(2500, TimeUnit.MILLISECONDS)
    .readTimeout(4000, TimeUnit.MILLISECONDS)
    .writeTimeout(4000, TimeUnit.MILLISECONDS)
    .build()

  fun get(ip: String, path: String, token: String? = null): ApiReply {
    val req = Request.Builder()
      .url("${LanRules.baseUrl(ip)}$path")
      .apply { if (!token.isNullOrBlank()) header("X-Bridge-Token", token) }
      .get()
      .build()
    return exec(req)
  }

  fun post(ip: String, path: String, payload: JsonObject, token: String? = null): ApiReply {
    val origin = LanRules.baseUrl(ip)
    val req = Request.Builder()
      .url("$origin$path")
      .header("Origin", origin)
      .apply { if (!token.isNullOrBlank()) header("X-Bridge-Token", token) }
      .post(payload.toString().toRequestBody(jsonType))
      .build()
    return exec(req)
  }

  fun setAvoc(ip: String, token: String, method: String, args: List<Int>): ApiReply {
    val body = buildJsonObject {
      put("method", method)
      put("args", buildJsonArray { args.forEach { add(JsonPrimitive(it)) } })
    }
    return post(ip, "/avoc/set", body, token)
  }

  fun setScreensaver(ip: String, token: String, mode: String, minutes: Int? = null): ApiReply {
    val body = buildJsonObject {
      put("mode", mode)
      if (minutes != null) put("minutes", minutes)
    }
    return post(ip, "/system/screensaver", body, token)
  }

  fun setDevIp(ip: String, token: String, devIp: String): ApiReply =
    post(ip, "/system/devip", buildJsonObject { put("ip", devIp) }, token)

  fun setSmartHub(ip: String, token: String, homeRec: String?, launcherList: String?): ApiReply {
    val body = buildJsonObject {
      if (homeRec != null) put("homeRecommendation", homeRec)
      if (launcherList != null) put("launcherList", launcherList)
    }
    return post(ip, "/system/smarthub", body, token)
  }

  /**
   * Reads Samsung's public read-only LAN REST endpoint (http://<ip>:8001/api/v2/) — zero root, zero pairing.
   * Returns TV model, live power state (on/standby), OS version, and MAC address for Wake-on-LAN.
   */
  fun getSamsungDeviceInfo(ip: String): TvDeviceInfo? {
    if (!LanRules.isPrivateLanIp(ip)) return null
    val req = Request.Builder().url("http://${ip.trim()}:8001/api/v2/").get().build()
    val r = exec(req)
    if (!r.ok) return null
    val dev = r.body["device"]?.jsonObject ?: return null
    return TvDeviceInfo(
      model = dev["modelName"]?.jsonPrimitive?.contentOrNull,
      name = dev["name"]?.jsonPrimitive?.contentOrNull,
      powerState = dev["PowerState"]?.jsonPrimitive?.contentOrNull,
      mac = dev["wifiMac"]?.jsonPrimitive?.contentOrNull?.takeIf { it.contains(":") },
      os = dev["OS"]?.jsonPrimitive?.contentOrNull,
    )
  }

  /** Sends Wake-on-LAN magic packets to wake a standby Samsung TV on the local LAN. */
  fun sendWakeOnLan(mac: String, tvIp: String? = null): Boolean {
    val payload = LanRules.buildWolPacket(mac) ?: return false
    val targets = buildList {
      add("255.255.255.255")
      val ip = tvIp?.trim().orEmpty()
      if (LanRules.isPrivateLanIp(ip)) {
        val prefix = ip.substringBeforeLast('.')
        add("$prefix.255")
        add(ip)
      }
    }.distinct()
    return runCatching {
      DatagramSocket().use { sock ->
        sock.broadcast = true
        for (host in targets) {
          val addr = InetAddress.getByName(host)
          for (port in listOf(9, 7)) {
            sock.send(DatagramPacket(payload, payload.size, addr, port))
          }
        }
      }
      true
    }.getOrDefault(false)
  }

  private val wsLock = Any()
  private var wsHttpClient: OkHttpClient? = null
  private var wsSocket: WebSocket? = null
  private var wsIp: String? = null
  private var wsTokenActive: String? = null
  private var wsLastUsedMs: Long = 0L
  private val wsIdleTimeoutMs: Long = 60_000L

  private fun getWsClient(): OkHttpClient {
    wsHttpClient?.let { return it }
    val trustAll = object : X509TrustManager {
      override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
      override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
      override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), SecureRandom()) }
    return OkHttpClient.Builder()
      .sslSocketFactory(ssl.socketFactory, trustAll)
      .hostnameVerifier { host, _ -> LanRules.isPrivateLanIp(host) }
      .connectTimeout(4000, TimeUnit.MILLISECONDS)
      .readTimeout(0, TimeUnit.MILLISECONDS)
      .pingInterval(25, TimeUnit.SECONDS)
      .build()
      .also { wsHttpClient = it }
  }

  private fun dropWsLocked() {
    runCatching { wsSocket?.close(1000, "reset") }
    wsSocket = null
    wsIp = null
    wsTokenActive = null
    wsLastUsedMs = 0L
  }

  fun closeSamsungRemote() {
    synchronized(wsLock) {
      dropWsLocked()
    }
  }

  private fun connectWsLocked(
    ip: String,
    wsToken: String?,
    waitSec: Long,
  ): Triple<WebSocket?, String?, String?> {
    dropWsLocked()
    val cleanIp = ip.trim()
    val url = LanRules.buildSamsungWsUrl(cleanIp, wsToken)
    val latch = CountDownLatch(1)
    var connectedWs: WebSocket? = null
    var newTok: String? = null
    var err: String? = null
    val req = Request.Builder().url(url).build()
    val ws = getWsClient().newWebSocket(req, object : WebSocketListener() {
      override fun onMessage(webSocket: WebSocket, text: String) {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val ev = obj["event"]?.jsonPrimitive?.contentOrNull
        when (ev) {
          "ms.channel.connect" -> {
            newTok = LanRules.extractSamsungWsToken(obj["data"]?.jsonObject)
            connectedWs = webSocket
            latch.countDown()
          }
          "ms.channel.unauthorized" -> {
            err = "TV refused remote — tap Pair Remote & press Allow"
            webSocket.close(1000, "unauth")
            latch.countDown()
          }
          "ms.channel.timeOut" -> {
            err = "Timed out waiting for Allow on TV"
            webSocket.close(1000, "timeout")
            latch.countDown()
          }
        }
      }

      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        synchronized(wsLock) {
          if (wsSocket === webSocket) {
            wsSocket = null
            wsIp = null
            wsTokenActive = null
            wsLastUsedMs = 0L
          }
        }
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        synchronized(wsLock) {
          if (wsSocket === webSocket) {
            wsSocket = null
            wsIp = null
            wsTokenActive = null
            wsLastUsedMs = 0L
          }
        }
        if (connectedWs == null) {
          err = t.message ?: "TV remote (:8002) unreachable"
          latch.countDown()
        }
      }
    })
    if (!latch.await(waitSec, TimeUnit.SECONDS)) {
      ws.cancel()
      err = err ?: if (wsToken.isNullOrBlank()) {
        "Timed out waiting for Allow on TV"
      } else {
        "TV remote (:8002) timeout"
      }
      return Triple(null, null, err)
    }
    val active = connectedWs ?: return Triple(null, null, err ?: "TV remote refused connection")
    val resolvedTok = newTok ?: wsToken?.trim()?.takeIf { it.isNotEmpty() }
    wsSocket = active
    wsIp = cleanIp
    wsTokenActive = resolvedTok
    wsLastUsedMs = System.currentTimeMillis()
    return Triple(active, newTok, null)
  }

  /**
   * Pairs with Samsung's LAN remote WebSocket (wss://<ip>:8002), waiting up to 30s for the user to
   * press Allow on the TV, then caches the authorized channel for 60s of quiet and returns the saved token.
   */
  fun pairSamsungRemote(ip: String, timeoutSec: Long = 30L): Triple<Boolean, String?, String?> {
    if (!LanRules.isPrivateLanIp(ip)) return Triple(false, null, "Private LAN IP required")
    synchronized(wsLock) {
      val (ws, newTok, err) = connectWsLocked(ip, wsToken = null, waitSec = timeoutSec)
      if (ws == null) return Triple(false, null, err ?: "TV remote pairing failed")
      return Triple(true, newTok, null)
    }
  }

  /**
   * Sends one or more keys over Samsung's LAN remote WebSocket (wss://<ip>:8002).
   * Reuses an authorized channel for 60s of quiet; on first-time unpaired connect waits up to 30s
   * for the TV Allow prompt so the issued token is reliably captured and saved.
   * Returns (ok, newTokenOrNull, errorOrNull).
   */
  fun sendSamsungKeys(
    ip: String,
    keys: List<String>,
    wsToken: String? = null,
    delayMs: Long = 350L,
  ): Triple<Boolean, String?, String?> {
    if (!LanRules.isPrivateLanIp(ip)) return Triple(false, null, "Private LAN IP required")
    if (keys.isEmpty()) return Triple(false, null, "No keys to send")
    val cleanIp = ip.trim()
    val cleanTok = wsToken?.trim()?.takeIf { it.isNotEmpty() }
    synchronized(wsLock) {
      var capturedTok: String? = null
      for (attempt in 1..2) {
        val now = System.currentTimeMillis()
        val warm = wsSocket != null &&
          wsIp == cleanIp &&
          (now - wsLastUsedMs) < wsIdleTimeoutMs &&
          (cleanTok == null || wsTokenActive == cleanTok)
        val activeWs = if (warm) {
          wsSocket
        } else {
          val waitSec = if (cleanTok == null) 30L else 6L
          val (ws, newTok, err) = connectWsLocked(cleanIp, cleanTok, waitSec)
          if (!newTok.isNullOrBlank()) capturedTok = newTok
          if (ws == null) return Triple(false, capturedTok, err ?: "TV remote (:8002) unreachable")
          ws
        }
        var sentAll = true
        for (idx in keys.indices) {
          val cmd = buildJsonObject {
            put("method", "ms.remote.control")
            put("params", buildJsonObject {
              put("Cmd", "Click")
              put("DataOfCmd", keys[idx])
              put("Option", "false")
              put("TypeOfRemote", "SendRemoteKey")
            })
          }.toString()
          if (activeWs == null || !activeWs.send(cmd)) {
            sentAll = false
            break
          }
          wsLastUsedMs = System.currentTimeMillis()
          if (idx < keys.lastIndex && delayMs > 0L) {
            runCatching { Thread.sleep(delayMs) }
          }
        }
        if (sentAll) return Triple(true, capturedTok, null)
        dropWsLocked()
        if (attempt == 2) return Triple(false, capturedTok, "Lost TV remote channel (:8002)")
      }
      return Triple(false, capturedTok, "TV remote (:8002) unreachable")
    }
  }

  /**
   * Sends a single key over Samsung's LAN remote WebSocket (wss://<ip>:8002).
   * Returns (ok, newTokenOrNull, errorOrNull).
   */
  fun sendSamsungKey(ip: String, key: String, wsToken: String? = null): Triple<Boolean, String?, String?> =
    sendSamsungKeys(ip, listOf(key), wsToken, delayMs = 0L)

  fun hubGet(baseUrl: String, token: String, path: String, timeoutSec: Long? = null): ApiReply {
    val clean = baseUrl.trim().trimEnd('/')
    val p = if (path.startsWith("/")) path else "/$path"
    if (!LanRules.isPrivateHubUrl(clean)) return ApiReply(0, error = "Private LAN/Tailscale hub URL required")
    val b = Request.Builder().url("$clean$p").get()
    if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
    return exec(b.build(), timeoutSec)
  }

  fun hubGetState(baseUrl: String, token: String): ApiReply = hubGet(baseUrl, token, "/state")

  fun hubAct(
    baseUrl: String,
    token: String,
    device: String,
    action: String,
    value: JsonElement = JsonNull,
    timeoutSec: Long? = null,
  ): ApiReply {
    val clean = baseUrl.trim().trimEnd('/')
    if (!LanRules.isPrivateHubUrl(clean)) return ApiReply(0, error = "Private LAN/Tailscale hub URL required")
    val payload = buildJsonObject {
      put("device", device)
      put("action", action)
      put("value", value)
    }
    val b = Request.Builder()
      .url("$clean/act")
      .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
    if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
    return exec(b.build(), timeoutSec)
  }

  private fun exec(req: Request, timeoutSec: Long? = null): ApiReply = try {
    val clientToUse = if (timeoutSec != null) {
      http.newBuilder()
        .readTimeout(timeoutSec, TimeUnit.SECONDS)
        .writeTimeout(timeoutSec, TimeUnit.SECONDS)
        .callTimeout(timeoutSec + 5L, TimeUnit.SECONDS)
        .build()
    } else http
    clientToUse.newCall(req).execute().use { res ->
      val text = res.body.string()
      val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrDefault(JsonObject(emptyMap()))
      val err = if (res.isSuccessful) null else parsed["error"]?.jsonPrimitive?.contentOrNull ?: "HTTP ${res.code}"
      ApiReply(res.code, parsed, text, err)
    }
  } catch (e: Exception) {
    ApiReply(0, error = e.message ?: "TV unreachable")
  }
}
