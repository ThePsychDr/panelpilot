package dev.thepsychdr.panelpilot

import dev.thepsychdr.panelpilot.net.LanRules
import dev.thepsychdr.panelpilot.net.LgWebOsClient
import dev.thepsychdr.panelpilot.net.LgWebOsProtocol
import dev.thepsychdr.panelpilot.net.TvBrand
import kotlinx.serialization.json.Json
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

class LgWebOsClientTest {
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private val activeServers = mutableListOf<MockWebOsServer>()
  private var tempDir: File? = null

  @After
  fun tearDown() {
    activeServers.forEach { runCatching { it.close() } }
    activeServers.clear()
    tempDir?.deleteRecursively()
  }

  @Test
  fun protocolRegisterManifestIsWebOs26CleanAndMapsKeys() {
    val fresh = LgWebOsProtocol.buildRegisterPayload("reg_1", null)
    val payload = fresh["payload"]!!.jsonObject
    assertEquals("PROMPT", payload["pairingType"]!!.jsonPrimitive.content)
    assertNull("client-key must be omitted on fresh pair", payload["client-key"])
    val manifest = payload["manifest"]!!.jsonObject
    assertNull("legacy signatures block must not be sent on webOS 26", manifest["signatures"])
    assertNull("legacy signed block must not be sent on webOS 26", manifest["signed"])
    val perms = manifest["permissions"]!!.jsonArray.map { it.jsonPrimitive.content }
    assertEquals(LgWebOsProtocol.PERMISSIONS, perms)
    assertTrue(perms.contains("CONTROL_POWER"))
    assertTrue(perms.contains("CONTROL_INPUT_JOYSTICK"))
    assertFalse(perms.contains("READ_INSTALLED_APPS"))

    val reconnect = LgWebOsProtocol.buildRegisterPayload("reg_2", "saved-key-abc")
    assertEquals("saved-key-abc", reconnect["payload"]!!.jsonObject["client-key"]!!.jsonPrimitive.content)

    assertEquals("HDMI_1", LgWebOsProtocol.normalizeInputId("hdmi1"))
    assertEquals("HDMI_4", LgWebOsProtocol.normalizeInputId("HDMI_4"))
    assertEquals("UP", LgWebOsProtocol.mapPointerKey("KEY_UP"))
    assertEquals("BACK", LgWebOsProtocol.mapPointerKey("KEY_RETURN"))
    assertEquals("0", LgWebOsProtocol.mapPointerKey("KEY_0"))
    assertEquals("type:button\nname:ENTER\n\n", LgWebOsProtocol.buildPointerButtonFrame("enter"))
    assertEquals(TvBrand.LG_WEBOS, TvBrand.fromKey("lg_webos"))
    assertEquals(TvBrand.SAMSUNG_TIZEN, TvBrand.fromKey(null))
  }

  @Test
  fun lgPowerOnRequiresMacAndHubDoesNotHijackLgControls() {
    assertFalse(LanRules.canPowerOnWithoutMac(TvBrand.LG_WEBOS))
    assertTrue(LanRules.canPowerOnWithoutMac(TvBrand.SAMSUNG_TIZEN))
    assertTrue(LanRules.LG_WOL_MAC_REQUIRED_MSG.contains("MAC"))

    // LG never has a Samsung wsToken — linking an AV Hub for Soundbar/Box must NOT hijack LG TV keys
    assertFalse(LanRules.shouldUseHubForTvControl(TvBrand.LG_WEBOS, wsToken = "", canControlHub = true))
    assertFalse(LanRules.shouldUseHubForTvControl(TvBrand.LG_WEBOS, wsToken = "", canControlHub = false))
    assertTrue(LanRules.shouldUseHubForTvControl(TvBrand.SAMSUNG_TIZEN, wsToken = "", canControlHub = true))
    assertFalse(LanRules.shouldUseHubForTvControl(TvBrand.SAMSUNG_TIZEN, wsToken = "12345678", canControlHub = true))
  }

  @Test
  fun rejectsPublicIps() {
    val client = LgWebOsClient()
    assertFalse(client.pair("8.8.8.8").ok)
    assertFalse(client.turnOff("example.com").ok)
    assertFalse(client.sendPointerButtons("1.1.1.1", listOf("UP")).ok)
  }

  @Test
  fun webOs26WssPromptToRegisteredAndSilentReconnect() {
    val server = startServer(useTls = true, validClientKey = "webos26-key-999")
    val client = LgWebOsClient(wssPort = server.port, wsPort = unusedPort())
    try {
      val prompts = CopyOnWriteArrayList<String>()
      val pairRes = client.pair("127.0.0.1", clientKey = null, timeoutSec = 5L) { prompts.add(it) }
      assertTrue("pair failed: ${pairRes.error}", pairRes.ok)
      assertEquals("webos26-key-999", pairRes.clientKey)
      assertEquals(listOf(LgWebOsProtocol.PROMPT_MESSAGE), prompts)
      assertEquals(1, server.promptCount.get())

      // Reconnect fresh socket with saved client-key -> must pair silently with ZERO prompt!
      client.close()
      prompts.clear()
      val volRes = client.getVolume("127.0.0.1", clientKey = "webos26-key-999") { prompts.add(it) }
      assertTrue("silent reconnect failed: ${volRes.error}", volRes.ok)
      assertEquals(18, volRes.value?.volume)
      assertEquals(false, volRes.value?.muted)
      assertTrue("silent reconnect must not prompt", prompts.isEmpty())
      assertEquals(1, server.promptCount.get())
    } finally {
      client.close()
    }
  }

  @Test
  fun fallsBackFromClosedWssPortToPlaintextWs() {
    val wsServer = startServer(useTls = false, validClientKey = "legacy-ws-key")
    val closedWssPort = unusedPort()
    val client = LgWebOsClient(wssPort = closedWssPort, wsPort = wsServer.port)
    try {
      val res = client.pair("127.0.0.1", clientKey = null, timeoutSec = 5L)
      assertTrue("WS fallback failed: ${res.error}", res.ok)
      assertEquals("legacy-ws-key", res.clientKey)
      assertTrue(client.volumeUp("127.0.0.1", res.clientKey).ok)
      assertTrue(wsServer.receivedUris.contains("ssap://audio/volumeUp"))
    } finally {
      client.close()
    }
  }

  @Test
  fun pairingRejectionReturnsErrorImmediately() {
    val server = startServer(useTls = true, rejectPairing = true)
    val client = LgWebOsClient(wssPort = server.port, wsPort = unusedPort())
    try {
      val t0 = System.currentTimeMillis()
      val res = client.pair("127.0.0.1", clientKey = null, timeoutSec = 10L)
      val elapsed = System.currentTimeMillis() - t0
      assertFalse(res.ok)
      assertTrue(res.error.orEmpty().contains("403"))
      assertTrue("should fail fast, took ${elapsed}ms", elapsed < 4000L)
    } finally {
      client.close()
    }
  }

  @Test
  fun coreSsapCommandsAndPointerInputSocketWorkEndToEnd() {
    val server = startServer(useTls = true, validClientKey = "k-e2e")
    val client = LgWebOsClient(wssPort = server.port, wsPort = unusedPort())
    try {
      val key = "k-e2e"
      assertTrue(client.volumeUp("127.0.0.1", key).ok)
      assertTrue(client.volumeDown("127.0.0.1", key).ok)
      assertTrue(client.setVolume("127.0.0.1", 42, key).ok)
      assertTrue(client.setMute("127.0.0.1", true, key).ok)

      val vol = client.getVolume("127.0.0.1", key)
      assertTrue(vol.ok)
      assertEquals(42, vol.value?.volume)
      assertEquals(true, vol.value?.muted)

      val inputs = client.getExternalInputList("127.0.0.1", key)
      assertTrue(inputs.ok)
      assertEquals(2, inputs.value?.size)
      assertEquals("HDMI_1", inputs.value?.get(0)?.id)
      assertEquals("HDMI_2", inputs.value?.get(1)?.id)

      assertTrue(client.switchInput("127.0.0.1", "hdmi2", key).ok)
      assertEquals("HDMI_2", server.lastSwitchedInput)

      assertTrue(client.sendPanelPilotKey("127.0.0.1", "KEY_PLAY", key).ok)
      assertTrue(client.sendPanelPilotKey("127.0.0.1", "KEY_PAUSE", key).ok)
      assertTrue(client.launchInStart("127.0.0.1", key).ok)
      assertTrue(server.receivedUris.contains("ssap://system.launcher/launch"))

      // Pointer input socket keys (nav + digits)
      assertTrue(client.sendPanelPilotKey("127.0.0.1", "KEY_UP", key).ok)
      assertTrue(client.sendPanelPilotKey("127.0.0.1", "KEY_ENTER", key).ok)
      assertTrue(client.sendPanelPilotKey("127.0.0.1", "KEY_RETURN", key).ok)
      assertTrue(client.sendPointerButtons("127.0.0.1", listOf("0", "4", "1", "3"), key, delayMs = 0L).ok)

      // Give pointer socket server a brief moment to receive the async frames
      Thread.sleep(150)
      assertTrue(server.pointerFrames.contains("type:button\nname:UP\n\n"))
      assertTrue(server.pointerFrames.contains("type:button\nname:ENTER\n\n"))
      assertTrue(server.pointerFrames.contains("type:button\nname:BACK\n\n"))
      assertTrue(server.pointerFrames.contains("type:button\nname:0\n\n"))
      assertTrue(server.pointerFrames.contains("type:button\nname:3\n\n"))

      assertTrue(client.turnOff("127.0.0.1", key).ok)
      assertTrue(server.receivedUris.contains("ssap://system/turnOff"))
    } finally {
      client.close()
    }
  }

  private fun unusedPort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

  private fun startServer(
    useTls: Boolean,
    validClientKey: String = "test-client-key",
    rejectPairing: Boolean = false,
  ): MockWebOsServer {
    val sslCtx = if (useTls) buildSelfSignedSslContext() else null
    return MockWebOsServer(sslCtx, validClientKey, rejectPairing, json).also {
      activeServers.add(it)
      it.start()
    }
  }

  private fun buildSelfSignedSslContext(): SSLContext {
    val dir = tempDir ?: Files.createTempDirectory("panelpilot-lg-test-").toFile().also { tempDir = it }
    val ksFile = File(dir, "mock-tv.p12")
    val pass = "testpass"
    if (!ksFile.exists()) {
      val keytool = File(System.getProperty("java.home"), "bin/keytool").absolutePath
      val proc = ProcessBuilder(
        keytool, "-genkeypair", "-alias", "lgtv", "-keyalg", "RSA", "-keysize", "2048",
        "-storetype", "PKCS12", "-keystore", ksFile.absolutePath, "-storepass", pass,
        "-validity", "1", "-dname", "CN=127.0.0.1", "-ext", "SAN=IP:127.0.0.1"
      ).redirectErrorStream(true).start()
      val out = proc.inputStream.bufferedReader().readText()
      assertEquals("keytool failed: $out", 0, proc.waitFor())
    }
    val ks = KeyStore.getInstance("PKCS12").apply { ksFile.inputStream().use { load(it, pass.toCharArray()) } }
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pass.toCharArray()) }
    return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
  }

  /** Minimal RFC 6455 WebSocket server mocking LG webOS 26 SSAP + pointer input socket. */
  private class MockWebOsServer(
    sslContext: SSLContext?,
    private val validClientKey: String,
    private val rejectPairing: Boolean,
    private val json: Json,
  ) : AutoCloseable {
    private val scheme = if (sslContext != null) "wss" else "ws"
    private val serverSocket: ServerSocket = if (sslContext != null) {
      sslContext.serverSocketFactory.createServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    } else {
      ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    }
    val port: Int = serverSocket.localPort
    val promptCount = AtomicInteger(0)
    val receivedUris: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val pointerFrames: MutableList<String> = Collections.synchronizedList(mutableListOf())
    @Volatile var lastSwitchedInput: String? = null
    @Volatile var volume: Int = 18
    @Volatile var muted: Boolean = false
    private val running = AtomicBoolean(true)

    fun start() {
      Thread {
        while (running.get()) {
          val sock = runCatching { serverSocket.accept() }.getOrNull() ?: break
          Thread { handleClient(sock) }.apply { isDaemon = true }.start()
        }
      }.apply { isDaemon = true }.start()
    }

    private fun handleClient(sock: Socket) {
      sock.use { s ->
        val input = BufferedInputStream(s.getInputStream())
        val output = s.getOutputStream()
        val reqLine = readLine(input) ?: return
        val path = reqLine.split(" ").getOrNull(1) ?: "/"
        var wsKey = ""
        while (true) {
          val line = readLine(input) ?: return
          if (line.isEmpty()) break
          if (line.lowercase().startsWith("sec-websocket-key:")) {
            wsKey = line.substringAfter(":").trim()
          }
        }
        val accept = Base64.getEncoder().encodeToString(
          MessageDigest.getInstance("SHA-1").digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
        )
        val upgrade = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
        output.write(upgrade.toByteArray(StandardCharsets.US_ASCII))
        output.flush()

        if (path.contains("netinput.pointer.sock")) {
          while (running.get()) {
            val frame = readWsText(input) ?: break
            pointerFrames.add(frame)
          }
          return
        }

        while (running.get()) {
          val text = readWsText(input) ?: break
          val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: continue
          val id = (obj["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
          val type = (obj["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
          if (type == "register") {
            val payload = obj["payload"] as? JsonObject
            val manifest = payload?.get("manifest") as? JsonObject
            if (manifest?.containsKey("signatures") == true || rejectPairing) {
              sendWsText(output, """{"type":"error","id":"$id","error":"403 cancelled by user"}""")
              break
            }
            val suppliedKey = (payload?.get("client-key") as? JsonPrimitive)?.contentOrNull
            if (suppliedKey != validClientKey) {
              promptCount.incrementAndGet()
              sendWsText(output, """{"type":"response","id":"$id","payload":{"pairingType":"PROMPT","returnValue":true}}""")
              Thread.sleep(60)
            }
            sendWsText(output, """{"type":"registered","id":"$id","payload":{"client-key":"$validClientKey"}}""")
          } else if (type == "request") {
            val uri = (obj["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val payload = obj["payload"] as? JsonObject
            receivedUris.add(uri)
            val replyPayload: JsonObject = when (uri) {
              "ssap://audio/volumeUp" -> { volume = (volume + 1).coerceAtMost(100); buildJsonObject { put("returnValue", true) } }
              "ssap://audio/volumeDown" -> { volume = (volume - 1).coerceAtLeast(0); buildJsonObject { put("returnValue", true) } }
              "ssap://audio/setVolume" -> { volume = (payload?.get("volume") as? JsonPrimitive)?.intOrNull ?: volume; buildJsonObject { put("returnValue", true) } }
              "ssap://audio/setMute" -> { muted = (payload?.get("mute") as? JsonPrimitive)?.booleanOrNull ?: muted; buildJsonObject { put("returnValue", true) } }
              "ssap://audio/getVolume" -> buildJsonObject { put("returnValue", true); put("volume", volume); put("muted", muted) }
              "ssap://tv/getExternalInputList" -> buildJsonObject {
                put("returnValue", true)
                put("devices", buildJsonArray {
                  add(buildJsonObject { put("id", "HDMI_1"); put("label", "HDMI 1"); put("connected", true) })
                  add(buildJsonObject { put("id", "HDMI_2"); put("label", "PS5"); put("connected", true) })
                })
              }
              "ssap://tv/switchInput" -> {
                lastSwitchedInput = (payload?.get("inputId") as? JsonPrimitive)?.contentOrNull
                buildJsonObject { put("returnValue", true) }
              }
              "ssap://com.webos.service.networkinput/getPointerInputSocket" -> buildJsonObject {
                put("returnValue", true)
                put("socketPath", "$scheme://127.0.0.1:$port/resources/mock/netinput.pointer.sock")
              }
              else -> buildJsonObject { put("returnValue", true) }
            }
            val resp = buildJsonObject {
              put("type", "response")
              put("id", id)
              put("payload", replyPayload)
            }.toString()
            sendWsText(output, resp)
          }
        }
      }
    }

    private fun readLine(input: InputStream): String? {
      val buf = ByteArrayOutputStream()
      while (true) {
        val b = input.read()
        if (b == -1) return if (buf.size() == 0) null else buf.toString("UTF-8")
        if (b == '\n'.code) break
        if (b != '\r'.code) buf.write(b)
      }
      return buf.toString("UTF-8")
    }

    private fun readExact(input: InputStream, n: Int): ByteArray? {
      val out = ByteArray(n)
      var off = 0
      while (off < n) {
        val r = input.read(out, off, n - off)
        if (r < 0) return null
        off += r
      }
      return out
    }

    private fun readWsText(input: InputStream): String? {
      while (true) {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        if (b1 < 0) return null
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
          val ext = readExact(input, 2) ?: return null
          len = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
        } else if (len == 127L) {
          val ext = readExact(input, 8) ?: return null
          len = 0L
          for (i in 0..7) len = (len shl 8) or (ext[i].toLong() and 0xFFL)
        }
        val mask = if (masked) (readExact(input, 4) ?: return null) else null
        val data = readExact(input, len.toInt()) ?: return null
        if (mask != null) {
          for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        if (opcode == 0x8) return null // close
        if (opcode == 0x9 || opcode == 0xA) continue // ping/pong
        if (opcode == 0x1) return String(data, StandardCharsets.UTF_8)
      }
    }

    private fun sendWsText(output: OutputStream, text: String) {
      val bytes = text.toByteArray(StandardCharsets.UTF_8)
      val header = ByteArrayOutputStream()
      header.write(0x81)
      when {
        bytes.size < 126 -> header.write(bytes.size)
        bytes.size < 65536 -> {
          header.write(126)
          header.write((bytes.size shr 8) and 0xFF)
          header.write(bytes.size and 0xFF)
        }
        else -> {
          header.write(127)
          for (shift in 56 downTo 0 step 8) header.write((bytes.size.toLong() shr shift).toInt() and 0xFF)
        }
      }
      synchronized(output) {
        output.write(header.toByteArray())
        output.write(bytes)
        output.flush()
      }
    }

    override fun close() {
      running.set(false)
      runCatching { serverSocket.close() }
    }
  }
}
