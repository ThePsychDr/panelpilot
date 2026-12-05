package dev.thepsychdr.panelpilot.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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

@Serializable
data class HealthState(
  val ok: Boolean = false,
  val paired: Boolean = false,
  val pairingOpen: Boolean = false,
)

@Serializable
data class TelemetryState(
  val ok: Boolean = false,
  val panelHours: Double? = null,
  val longCompHoursSince: Double? = null,
  val longComps: Int? = null,
  val shortComps: Int? = null,
  val shortCompPass: Boolean? = null,
  val longCompPass: Boolean? = null,
  val pmicErrors: Int? = null,
  val micomErrors: Int? = null,
  val screensaverCount: Int? = null,
  val socTempC: Double? = null,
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

data class ApiReply(
  val code: Int,
  val body: JsonObject = JsonObject(emptyMap()),
  val rawText: String = "",
  val error: String? = null,
) {
  val ok: Boolean get() = code in 200..299 && error == null
}

object LanRules {
  private val privateIp = Regex(
    "^(10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}|192\\.168\\.\\d{1,3}\\.\\d{1,3}|172\\.(1[6-9]|2\\d|3[01])\\.\\d{1,3}\\.\\d{1,3}|127\\.0\\.0\\.1)$"
  )

  fun isPrivateLanIp(ip: String): Boolean {
    val trimmed = ip.trim()
    if (!privateIp.matches(trimmed)) return false
    return trimmed.split('.').all { it.toIntOrNull() in 0..255 }
  }

  fun baseUrl(ip: String, port: Int = 47812): String = "http://${ip.trim()}:$port"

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

  /**
   * Sends KEY_POWER over Samsung's LAN remote WebSocket (wss://<ip>:8002, local self-signed cert).
   * Returns (ok, newTokenOrNull, errorOrNull).
   */
  fun sendSamsungKey(ip: String, key: String, wsToken: String? = null): Triple<Boolean, String?, String?> {
    if (!LanRules.isPrivateLanIp(ip)) return Triple(false, null, "Private LAN IP required")
    val nameB64 = Base64.getEncoder().encodeToString("PanelPilot".toByteArray(Charsets.UTF_8))
    val tokPart = if (!wsToken.isNullOrBlank()) "&token=$wsToken" else ""
    val url = "wss://${ip.trim()}:8002/api/v2/channels/samsung.remote.control?name=$nameB64$tokPart"
    val trustAll = object : X509TrustManager {
      override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
      override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
      override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), SecureRandom()) }
    val wsClient = OkHttpClient.Builder()
      .sslSocketFactory(ssl.socketFactory, trustAll)
      .hostnameVerifier { host, _ -> host == ip.trim() }
      .connectTimeout(2500, TimeUnit.MILLISECONDS)
      .readTimeout(3500, TimeUnit.MILLISECONDS)
      .build()
    val latch = CountDownLatch(1)
    var ok = false
    var newTok: String? = null
    var err: String? = null
    val req = Request.Builder().url(url).build()
    val ws = wsClient.newWebSocket(req, object : WebSocketListener() {
      override fun onMessage(webSocket: WebSocket, text: String) {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val ev = obj["event"]?.jsonPrimitive?.contentOrNull
        if (ev == "ms.channel.connect") {
          newTok = obj["data"]?.jsonObject?.get("token")?.jsonPrimitive?.contentOrNull
          val cmd = """{"method":"ms.remote.control","params":{"Cmd":"Click","DataOfCmd":"$key","Option":"false","TypeOfRemote":"SendRemoteKey"}}"""
          webSocket.send(cmd)
          ok = true
          webSocket.close(1000, "done")
          latch.countDown()
        } else if (ev == "ms.channel.unauthorized") {
          err = "Accept PanelPilot prompt on TV"
          webSocket.close(1000, "unauth")
          latch.countDown()
        }
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        err = t.message ?: "TV remote unreachable"
        latch.countDown()
      }
    })
    if (!latch.await(4, TimeUnit.SECONDS)) {
      ws.cancel()
      err = err ?: "TV remote timeout"
    }
    wsClient.dispatcher.executorService.shutdown()
    return Triple(ok, newTok, err)
  }

  private fun exec(req: Request): ApiReply = try {
    http.newCall(req).execute().use { res ->
      val text = res.body.string()
      val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrDefault(JsonObject(emptyMap()))
      val err = if (res.isSuccessful) null else parsed["error"]?.jsonPrimitive?.contentOrNull ?: "HTTP ${res.code}"
      ApiReply(res.code, parsed, text, err)
    }
  } catch (e: Exception) {
    ApiReply(0, error = e.message ?: "TV unreachable")
  }
}
