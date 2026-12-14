package dev.thepsychdr.panelpilot.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URI
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class LgExternalInput(
  val id: String,
  val label: String,
  val appId: String = "",
  val connected: Boolean = false,
)

data class LgVolumeState(
  val volume: Int,
  val muted: Boolean,
)

data class LgResult<T>(
  val ok: Boolean,
  val value: T? = null,
  val clientKey: String? = null,
  val error: String? = null,
)

/**
 * Pure protocol helpers for LG webOS SSAP (webOS 23-26 TLS :3001 primary + legacy :3000 fallback).
 * Uses an unsigned manifest with only modern permissions to avoid webOS 25/26 blacklisted-cert 403 rejections.
 */
object LgWebOsProtocol {
  const val DEFAULT_WSS_PORT = 3001
  const val DEFAULT_WS_PORT = 3000
  const val PROMPT_MESSAGE = "Accept the pairing prompt on your LG TV"

  val PERMISSIONS = listOf(
    "CONTROL_POWER",
    "CONTROL_AUDIO",
    "CONTROL_INPUT_TV",
    "CONTROL_INPUT_MEDIA_PLAYBACK",
    "CONTROL_INPUT_JOYSTICK",
    "READ_INPUT_DEVICE_LIST",
    "READ_RUNNING_APPS",
    "LAUNCH",
    "APP_TO_APP",
  )

  fun buildWssUrl(ip: String, port: Int = DEFAULT_WSS_PORT): String = "wss://${ip.trim()}:$port/"
  fun buildWsUrl(ip: String, port: Int = DEFAULT_WS_PORT): String = "ws://${ip.trim()}:$port/"

  fun buildRegisterPayload(id: String, clientKey: String? = null): JsonObject = buildJsonObject {
    put("id", id)
    put("type", "register")
    put("payload", buildJsonObject {
      put("forcePairing", false)
      put("pairingType", "PROMPT")
      val cleanKey = clientKey?.trim().orEmpty()
      if (cleanKey.isNotEmpty()) put("client-key", cleanKey)
      put("manifest", buildJsonObject {
        put("manifestVersion", 1)
        put("appVersion", "1.0")
        put("permissions", buildJsonArray { PERMISSIONS.forEach { add(JsonPrimitive(it)) } })
      })
    })
  }

  fun buildRequestPayload(id: String, uri: String, payload: JsonObject? = null): JsonObject = buildJsonObject {
    put("id", id)
    put("type", "request")
    put("uri", uri)
    if (payload != null) put("payload", payload)
  }

  fun buildPointerButtonFrame(button: String): String = "type:button\nname:${button.trim().uppercase()}\n\n"

  fun normalizeInputId(source: String): String {
    val clean = source.trim().uppercase().replace(" ", "")
    return when {
      clean.startsWith("HDMI_") -> clean
      clean.startsWith("HDMI") && clean.length > 4 -> "HDMI_${clean.removePrefix("HDMI")}"
      else -> clean
    }
  }

  fun mapPointerKey(keyCode: String): String? = when (keyCode.trim().uppercase()) {
    "KEY_UP", "UP" -> "UP"
    "KEY_DOWN", "DOWN" -> "DOWN"
    "KEY_LEFT", "LEFT" -> "LEFT"
    "KEY_RIGHT", "RIGHT" -> "RIGHT"
    "KEY_ENTER", "ENTER", "OK" -> "ENTER"
    "KEY_RETURN", "BACK" -> "BACK"
    "KEY_HOME", "HOME" -> "HOME"
    "KEY_EXIT", "EXIT" -> "EXIT"
    "KEY_MENU", "MENU", "KEY_TOOLS" -> "MENU"
    "KEY_INFO", "INFO" -> "INFO"
    "KEY_MUTE", "MUTE" -> "MUTE"
    "KEY_0", "0" -> "0"
    "KEY_1", "1" -> "1"
    "KEY_2", "2" -> "2"
    "KEY_3", "3" -> "3"
    "KEY_4", "4" -> "4"
    "KEY_5", "5" -> "5"
    "KEY_6", "6" -> "6"
    "KEY_7", "7" -> "7"
    "KEY_8", "8" -> "8"
    "KEY_9", "9" -> "9"
    else -> null
  }

  fun parseExternalInputs(payload: JsonObject?): List<LgExternalInput> {
    val arr = payload?.get("devices") as? JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
      val obj = el as? JsonObject ?: return@mapNotNull null
      val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val label = (obj["label"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: id
      val appId = (obj["appId"] as? JsonPrimitive)?.contentOrNull.orEmpty()
      val connected = (obj["connected"] as? JsonPrimitive)?.booleanOrNull == true
      LgExternalInput(id = id, label = label, appId = appId, connected = connected)
    }
  }
}

/**
 * Self-contained experimental LG webOS LAN driver.
 * Prefers TLS wss://<ip>:3001 (required on webOS 23-26) with automatic ws://<ip>:3000 fallback.
 */
class LgWebOsClient(
  private val wssPort: Int = LgWebOsProtocol.DEFAULT_WSS_PORT,
  private val wsPort: Int = LgWebOsProtocol.DEFAULT_WS_PORT,
  private val idleTimeoutMs: Long = 60_000L,
) {
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private val lock = Any()
  private val reqCounter = AtomicInteger(1)
  private val pending = ConcurrentHashMap<String, Pair<CountDownLatch, AtomicReference<JsonObject?>>>()

  private var httpClient: OkHttpClient? = null
  private var ssapWs: WebSocket? = null
  private var pointerWs: WebSocket? = null
  private var activeIp: String? = null
  private var activeKey: String? = null
  private var lastUsedMs: Long = 0L

  private fun getClient(): OkHttpClient {
    httpClient?.let { return it }
    val trustAll = object : X509TrustManager {
      override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
      override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
      override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), SecureRandom()) }
    return OkHttpClient.Builder()
      .sslSocketFactory(ssl.socketFactory, trustAll)
      .hostnameVerifier { host, _ -> LanRules.isPrivateLanIp(host) }
      .connectTimeout(3500, TimeUnit.MILLISECONDS)
      .readTimeout(0, TimeUnit.MILLISECONDS)
      .pingInterval(25, TimeUnit.SECONDS)
      .build()
      .also { httpClient = it }
  }

  private fun dropLocked() {
    runCatching { pointerWs?.close(1000, "reset") }
    runCatching { ssapWs?.close(1000, "reset") }
    pointerWs = null
    ssapWs = null
    activeIp = null
    activeKey = null
    lastUsedMs = 0L
    pending.values.forEach { it.first.countDown() }
    pending.clear()
  }

  fun close() {
    synchronized(lock) { dropLocked() }
  }

  private data class AttemptResult(
    val ws: WebSocket?,
    val clientKey: String?,
    val error: String?,
    val transportFailed: Boolean,
  )

  private fun attemptRegisterLocked(
    url: String,
    clientKey: String?,
    waitSec: Long,
    onPrompt: ((String) -> Unit)?,
  ): AttemptResult {
    val regId = "reg_${reqCounter.getAndIncrement()}"
    val latch = CountDownLatch(1)
    var opened = false
    var registeredWs: WebSocket? = null
    var issuedKey: String? = null
    var errMsg: String? = null

    val req = Request.Builder().url(url).build()
    val ws = getClient().newWebSocket(req, object : WebSocketListener() {
      override fun onOpen(webSocket: WebSocket, response: Response) {
        opened = true
        val frame = LgWebOsProtocol.buildRegisterPayload(regId, clientKey).toString()
        if (!webSocket.send(frame)) {
          errMsg = "Failed to send LG webOS register handshake"
          latch.countDown()
        }
      }

      override fun onMessage(webSocket: WebSocket, text: String) {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val id = (obj["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (id == regId) {
          when (type) {
            "response" -> {
              val pType = (obj["payload"] as? JsonObject)?.get("pairingType")?.jsonPrimitive?.contentOrNull
              if (pType.equals("PROMPT", ignoreCase = true)) {
                onPrompt?.invoke(LgWebOsProtocol.PROMPT_MESSAGE)
              }
            }
            "registered" -> {
              issuedKey = (obj["payload"] as? JsonObject)?.get("client-key")?.jsonPrimitive?.contentOrNull?.trim()
              registeredWs = webSocket
              latch.countDown()
            }
            "error" -> {
              errMsg = (obj["error"] as? JsonPrimitive)?.contentOrNull ?: "LG TV rejected pairing"
              webSocket.close(1000, "error")
              latch.countDown()
            }
          }
          return
        }
        val slot = pending.remove(id)
        if (slot != null) {
          slot.second.set(obj)
          slot.first.countDown()
        }
      }

      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        synchronized(lock) {
          if (ssapWs === webSocket) {
            ssapWs = null
            runCatching { pointerWs?.close(1000, "ssap_closed") }
            pointerWs = null
            activeIp = null
            activeKey = null
            lastUsedMs = 0L
          }
        }
        pending.values.forEach { it.first.countDown() }
        pending.clear()
        if (registeredWs == null && errMsg == null) {
          errMsg = reason.ifBlank { "LG TV closed connection ($code)" }
          latch.countDown()
        }
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        synchronized(lock) {
          if (ssapWs === webSocket) {
            ssapWs = null
            runCatching { pointerWs?.close(1000, "ssap_failed") }
            pointerWs = null
            activeIp = null
            activeKey = null
            lastUsedMs = 0L
          }
        }
        pending.values.forEach { it.first.countDown() }
        pending.clear()
        if (registeredWs == null) {
          errMsg = t.message ?: "LG webOS socket unreachable"
          latch.countDown()
        }
      }
    })

    if (!latch.await(waitSec, TimeUnit.SECONDS)) {
      ws.cancel()
      return AttemptResult(
        ws = null,
        clientKey = null,
        error = if (clientKey.isNullOrBlank()) "Timed out — ${LgWebOsProtocol.PROMPT_MESSAGE}" else "LG TV connection timeout",
        transportFailed = !opened,
      )
    }
    return AttemptResult(
      ws = registeredWs,
      clientKey = issuedKey,
      error = errMsg,
      transportFailed = !opened && registeredWs == null,
    )
  }

  private fun ensureConnectedLocked(
    ip: String,
    clientKey: String?,
    waitSec: Long,
    onPrompt: ((String) -> Unit)?,
  ): Triple<WebSocket?, String?, String?> {
    val cleanIp = ip.trim()
    val cleanKey = clientKey?.trim()?.takeIf { it.isNotEmpty() }
    val now = System.currentTimeMillis()
    if (ssapWs != null && activeIp == cleanIp && (now - lastUsedMs) < idleTimeoutMs && (cleanKey == null || activeKey == cleanKey)) {
      return Triple(ssapWs, null, null)
    }
    dropLocked()

    // Primary: TLS wss://<ip>:3001 (required on webOS 23-26)
    val wssAttempt = attemptRegisterLocked(LgWebOsProtocol.buildWssUrl(cleanIp, wssPort), cleanKey, waitSec, onPrompt)
    val chosen = if (wssAttempt.ws != null || !wssAttempt.transportFailed) {
      wssAttempt
    } else {
      // Fallback: plaintext ws://<ip>:3000 for older LG OLEDs (CX/C1/C2)
      attemptRegisterLocked(LgWebOsProtocol.buildWsUrl(cleanIp, wsPort), cleanKey, waitSec, onPrompt)
    }

    val active = chosen.ws ?: return Triple(null, null, chosen.error ?: "LG webOS TV unreachable (:3001 / :3000)")
    val resolvedKey = chosen.clientKey?.takeIf { it.isNotBlank() } ?: cleanKey
    ssapWs = active
    activeIp = cleanIp
    activeKey = resolvedKey
    lastUsedMs = System.currentTimeMillis()
    return Triple(active, chosen.clientKey?.takeIf { it.isNotBlank() }, null)
  }

  fun pair(
    ip: String,
    clientKey: String? = null,
    timeoutSec: Long = 30L,
    onPrompt: ((String) -> Unit)? = null,
  ): LgResult<Unit> {
    if (!LanRules.isPrivateLanIp(ip)) return LgResult(false, error = "Private LAN IP required")
    synchronized(lock) {
      dropLocked()
      val (ws, newKey, err) = ensureConnectedLocked(ip, clientKey, timeoutSec, onPrompt)
      return if (ws != null) LgResult(true, Unit, clientKey = newKey ?: clientKey)
      else LgResult(false, error = err ?: "LG webOS pairing failed")
    }
  }

  fun request(
    ip: String,
    uri: String,
    payload: JsonObject? = null,
    clientKey: String? = null,
    timeoutSec: Long = 6L,
    onPrompt: ((String) -> Unit)? = null,
  ): LgResult<JsonObject> {
    if (!LanRules.isPrivateLanIp(ip)) return LgResult(false, error = "Private LAN IP required")
    val cleanKey = clientKey?.trim()?.takeIf { it.isNotEmpty() }
    synchronized(lock) {
      var capturedKey: String? = null
      for (attempt in 1..2) {
        val waitSec = if (cleanKey == null) 30L else timeoutSec
        val (ws, newKey, err) = ensureConnectedLocked(ip, cleanKey, waitSec, onPrompt)
        if (!newKey.isNullOrBlank()) capturedKey = newKey
        if (ws == null) return LgResult(false, clientKey = capturedKey, error = err ?: "LG webOS TV unreachable")

        val reqId = "req_${reqCounter.getAndIncrement()}"
        val latch = CountDownLatch(1)
        val holder = AtomicReference<JsonObject?>(null)
        pending[reqId] = latch to holder
        val frame = LgWebOsProtocol.buildRequestPayload(reqId, uri, payload).toString()
        if (!ws.send(frame)) {
          pending.remove(reqId)
          dropLocked()
          if (attempt == 2) return LgResult(false, clientKey = capturedKey, error = "Lost LG webOS channel")
          continue
        }
        lastUsedMs = System.currentTimeMillis()
        val arrived = latch.await(timeoutSec, TimeUnit.SECONDS)
        pending.remove(reqId)
        val resp = holder.get()
        if (!arrived || resp == null) {
          dropLocked()
          if (attempt == 2) return LgResult(false, clientKey = capturedKey, error = "LG TV command timeout ($uri)")
          continue
        }
        val type = (resp["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (type == "error") {
          val msg = (resp["error"] as? JsonPrimitive)?.contentOrNull ?: "LG TV command error"
          return LgResult(false, clientKey = capturedKey, error = msg)
        }
        val body = resp["payload"] as? JsonObject ?: JsonObject(emptyMap())
        val rv = (body["returnValue"] as? JsonPrimitive)?.booleanOrNull
        if (rv == false) {
          val msg = (body["errorText"] as? JsonPrimitive)?.contentOrNull ?: "LG TV rejected $uri"
          return LgResult(false, clientKey = capturedKey, error = msg)
        }
        return LgResult(true, value = body, clientKey = capturedKey)
      }
      return LgResult(false, clientKey = capturedKey, error = "LG webOS TV unreachable")
    }
  }

  private fun ensurePointerLocked(
    ip: String,
    clientKey: String?,
    onPrompt: ((String) -> Unit)?,
  ): Triple<WebSocket?, String?, String?> {
    if (pointerWs != null && activeIp == ip.trim() && (System.currentTimeMillis() - lastUsedMs) < idleTimeoutMs) {
      return Triple(pointerWs, null, null)
    }
    val sockRes = request(ip, "ssap://com.webos.service.networkinput/getPointerInputSocket", null, clientKey, 6L, onPrompt)
    if (!sockRes.ok) return Triple(null, sockRes.clientKey, sockRes.error ?: "Failed to open pointer input socket")
    val sockPath = (sockRes.value?.get("socketPath") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    val host = runCatching { URI(sockPath).host }.getOrNull().orEmpty()
    if (sockPath.isEmpty() || !LanRules.isPrivateLanIp(host)) {
      return Triple(null, sockRes.clientKey, "Invalid LG pointer socket path")
    }
    val latch = CountDownLatch(1)
    var openedWs: WebSocket? = null
    var err: String? = null
    val pws = getClient().newWebSocket(Request.Builder().url(sockPath).build(), object : WebSocketListener() {
      override fun onOpen(webSocket: WebSocket, response: Response) {
        openedWs = webSocket
        latch.countDown()
      }
      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        synchronized(lock) { if (pointerWs === webSocket) pointerWs = null }
      }
      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        synchronized(lock) { if (pointerWs === webSocket) pointerWs = null }
        if (openedWs == null) {
          err = t.message ?: "Pointer input socket failed"
          latch.countDown()
        }
      }
    })
    if (!latch.await(5, TimeUnit.SECONDS) || openedWs == null) {
      pws.cancel()
      return Triple(null, sockRes.clientKey, err ?: "Pointer input socket timeout")
    }
    pointerWs = openedWs
    lastUsedMs = System.currentTimeMillis()
    return Triple(openedWs, sockRes.clientKey, null)
  }

  fun sendPointerButtons(
    ip: String,
    buttons: List<String>,
    clientKey: String? = null,
    delayMs: Long = 120L,
    onPrompt: ((String) -> Unit)? = null,
  ): LgResult<Unit> {
    if (!LanRules.isPrivateLanIp(ip)) return LgResult(false, error = "Private LAN IP required")
    if (buttons.isEmpty()) return LgResult(false, error = "No buttons to send")
    synchronized(lock) {
      var capturedKey: String? = null
      for (attempt in 1..2) {
        val (pws, newKey, err) = ensurePointerLocked(ip, clientKey, onPrompt)
        if (!newKey.isNullOrBlank()) capturedKey = newKey
        if (pws == null) return LgResult(false, clientKey = capturedKey, error = err ?: "Pointer socket unavailable")
        var sentAll = true
        for (idx in buttons.indices) {
          if (!pws.send(LgWebOsProtocol.buildPointerButtonFrame(buttons[idx]))) {
            sentAll = false
            break
          }
          lastUsedMs = System.currentTimeMillis()
          if (idx < buttons.lastIndex && delayMs > 0L) runCatching { Thread.sleep(delayMs) }
        }
        if (sentAll) return LgResult(true, Unit, clientKey = capturedKey)
        runCatching { pointerWs?.close(1000, "retry") }
        pointerWs = null
        if (attempt == 2) return LgResult(false, clientKey = capturedKey, error = "Lost LG pointer socket")
      }
      return LgResult(false, clientKey = capturedKey, error = "LG pointer socket unreachable")
    }
  }

  fun turnOff(ip: String, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<Unit> =
    request(ip, "ssap://system/turnOff", null, clientKey, onPrompt = onPrompt).let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }

  fun volumeUp(ip: String, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<Unit> =
    request(ip, "ssap://audio/volumeUp", null, clientKey, onPrompt = onPrompt).let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }

  fun volumeDown(ip: String, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<Unit> =
    request(ip, "ssap://audio/volumeDown", null, clientKey, onPrompt = onPrompt).let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }

  fun setVolume(ip: String, volume: Int, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<Unit> =
    request(ip, "ssap://audio/setVolume", buildJsonObject { put("volume", volume.coerceIn(0, 100)) }, clientKey, onPrompt = onPrompt)
      .let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }

  fun setMute(ip: String, muted: Boolean, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<Unit> =
    request(ip, "ssap://audio/setMute", buildJsonObject { put("mute", muted) }, clientKey, onPrompt = onPrompt)
      .let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }

  fun getVolume(ip: String, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<LgVolumeState> {
    val r = request(ip, "ssap://audio/getVolume", null, clientKey, onPrompt = onPrompt)
    if (!r.ok) return LgResult(false, clientKey = r.clientKey, error = r.error)
    val vol = (r.value?.get("volume") as? JsonPrimitive)?.intOrNull
      ?: ((r.value?.get("volumeStatus") as? JsonObject)?.get("volume") as? JsonPrimitive)?.intOrNull ?: 0
    val muted = (r.value?.get("muted") as? JsonPrimitive)?.booleanOrNull
      ?: ((r.value?.get("volumeStatus") as? JsonObject)?.get("muteStatus") as? JsonPrimitive)?.booleanOrNull ?: false
    return LgResult(true, LgVolumeState(vol, muted), clientKey = r.clientKey)
  }

  fun getExternalInputList(ip: String, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<List<LgExternalInput>> {
    val r = request(ip, "ssap://tv/getExternalInputList", null, clientKey, onPrompt = onPrompt)
    return if (r.ok) LgResult(true, LgWebOsProtocol.parseExternalInputs(r.value), clientKey = r.clientKey)
    else LgResult(false, clientKey = r.clientKey, error = r.error)
  }

  fun switchInput(ip: String, sourceOrInputId: String, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<Unit> {
    val inputId = LgWebOsProtocol.normalizeInputId(sourceOrInputId)
    val r = request(ip, "ssap://tv/switchInput", buildJsonObject { put("inputId", inputId) }, clientKey, onPrompt = onPrompt)
    return LgResult(r.ok, if (r.ok) Unit else null, r.clientKey, r.error)
  }

  /** Launches the LG InStart service menu PIN prompt (0413) — helper for C5/G5 Magic Remotes without number keys. */
  fun launchInStart(ip: String, clientKey: String? = null, onPrompt: ((String) -> Unit)? = null): LgResult<Unit> {
    val payload = buildJsonObject {
      put("id", "com.webos.app.factorywin")
      put("params", buildJsonObject {
        put("id", "executeFactory")
        put("irKey", "inStart")
      })
    }
    val r = request(ip, "ssap://system.launcher/launch", payload, clientKey, onPrompt = onPrompt)
    return LgResult(r.ok, if (r.ok) Unit else null, r.clientKey, r.error)
  }

  /** Routes PanelPilot's standard KEY_* remote actions to LG SSAP or the pointer input socket. */
  fun sendPanelPilotKey(
    ip: String,
    keyCode: String,
    clientKey: String? = null,
    onPrompt: ((String) -> Unit)? = null,
  ): LgResult<Unit> = when (keyCode.trim().uppercase()) {
    "KEY_POWER" -> turnOff(ip, clientKey, onPrompt)
    "KEY_VOLUP" -> volumeUp(ip, clientKey, onPrompt)
    "KEY_VOLDOWN" -> volumeDown(ip, clientKey, onPrompt)
    "KEY_PLAY" -> request(ip, "ssap://media.controls/play", null, clientKey, onPrompt = onPrompt).let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }
    "KEY_PAUSE" -> request(ip, "ssap://media.controls/pause", null, clientKey, onPrompt = onPrompt).let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }
    "KEY_STOP" -> request(ip, "ssap://media.controls/stop", null, clientKey, onPrompt = onPrompt).let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }
    "KEY_REWIND" -> request(ip, "ssap://media.controls/rewind", null, clientKey, onPrompt = onPrompt).let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }
    "KEY_FF" -> request(ip, "ssap://media.controls/fastForward", null, clientKey, onPrompt = onPrompt).let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }
    "KEY_HDMI1", "KEY_HDMI2", "KEY_HDMI3", "KEY_HDMI4" -> switchInput(ip, keyCode.removePrefix("KEY_"), clientKey, onPrompt)
    "KEY_SOURCE", "KEY_CONTENTS" -> request(ip, "ssap://system.launcher/launch", buildJsonObject { put("id", "com.webos.app.homeconnect") }, clientKey, onPrompt = onPrompt)
      .let { LgResult(it.ok, if (it.ok) Unit else null, it.clientKey, it.error) }
    else -> {
      val btn = LgWebOsProtocol.mapPointerKey(keyCode)
      if (btn != null) sendPointerButtons(ip, listOf(btn), clientKey, delayMs = 0L, onPrompt = onPrompt)
      else LgResult(false, error = "Unsupported LG webOS key: $keyCode")
    }
  }
}
