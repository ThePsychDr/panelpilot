package dev.thepsychdr.panelpilot

import dev.thepsychdr.panelpilot.net.HealthState
import dev.thepsychdr.panelpilot.net.LanRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelPilotLogicTest {
  @Test
  fun privateLanIpValidation() {
    assertTrue(LanRules.isPrivateLanIp("192.168.1.50"))
    assertTrue(LanRules.isPrivateLanIp("10.0.0.12"))
    assertTrue(LanRules.isPrivateLanIp("172.16.4.9"))
    assertTrue(LanRules.isPrivateLanIp("127.0.0.1"))
    assertTrue(LanRules.isPrivateTvLanIp("192.168.1.50"))
    assertFalse(LanRules.isPrivateTvLanIp("127.0.0.1"))
    assertFalse(LanRules.isPrivateLanIp("8.8.8.8"))
    assertFalse(LanRules.isPrivateLanIp("172.32.0.1"))
    assertFalse(LanRules.isPrivateLanIp("192.168.1.999"))
    assertFalse(LanRules.isPrivateLanIp("example.com"))
  }

  @Test
  fun smartHubPrunerKeepsHdmiAndDropsStubs() {
    val raw = """
      {"app_layer":{"count":4,"list":[
        {"id":"HDMI1","t":"src","component_id":"s/hdmi@1"},
        {"id":"TVP","t":"app","component_id":"s/livetv@TVPLUS"},
        {"id":"WEB1","t":"app","component_id":"d/webapp@promo"},
        {"id":"HDMI4","t":"src","component_id":"s/hdmi@4"}
      ]}}
    """.trimIndent()
    val res = LanRules.pruneLauncher(raw)
    assertNotNull(res)
    assertEquals(4, res!!.before)
    assertEquals(2, res.after)
    assertEquals(2, res.removed)
    assertTrue(res.json.contains("HDMI1"))
    assertTrue(res.json.contains("HDMI4"))
    assertFalse(res.json.contains("TVPLUS"))
  }

  @Test
  fun smartHubPrunerRefusesIfNoHdmiLeft() {
    val raw = """{"app_layer":{"count":1,"list":[{"id":"TVP","component_id":"s/livetv@TVPLUS"}]}}"""
    assertNull(LanRules.pruneLauncher(raw))
  }

  @Test
  fun wolMagicPacketValidAndInvalid() {
    val pkt = LanRules.buildWolPacket("aa:bb:cc:dd:ee:ff")
    assertNotNull(pkt)
    assertEquals(102, pkt!!.size)
    for (i in 0 until 6) assertEquals(0xFF.toByte(), pkt[i])
    assertEquals(0xAA.toByte(), pkt[6])
    assertEquals(0xFF.toByte(), pkt[101])
    assertNull(LanRules.buildWolPacket("not-a-mac"))
    assertNull(LanRules.buildWolPacket("AA:BB:CC"))
  }

  @Test
  fun samsungWsUrlUsesFixedClientNameAndOptionalToken() {
    val unpaired = LanRules.buildSamsungWsUrl("192.168.1.50")
    assertEquals(
      "wss://192.168.1.50:8002/api/v2/channels/samsung.remote.control?name=UGFuZWxQaWxvdA==",
      unpaired,
    )
    val paired = LanRules.buildSamsungWsUrl(" 192.168.1.50 ", "87654321")
    assertEquals(
      "wss://192.168.1.50:8002/api/v2/channels/samsung.remote.control?name=UGFuZWxQaWxvdA==&token=87654321",
      paired,
    )
    assertEquals(listOf("KEY_1", "KEY_2", "KEY_3", "KEY_4", "KEY_5"), LanRules.DEV_MODE_KEYS)
  }

  @Test
  fun extractSamsungWsTokenReadsDirectAndClientsFallback() {
    val direct = Json.parseToJsonElement("""{"token":"12345678","clients":[]}""").jsonObject
    assertEquals("12345678", LanRules.extractSamsungWsToken(direct))

    val clientsFallback = Json.parseToJsonElement(
      """{"clients":[{"attributes":{"name":"T3RoZXI=","token":"99999999"}},{"attributes":{"name":"UGFuZWxQaWxvdA==","token":"87654321"}}]}"""
    ).jsonObject
    assertEquals("87654321", LanRules.extractSamsungWsToken(clientsFallback))

    val firstClientFallback = Json.parseToJsonElement(
      """{"clients":[{"attributes":{"name":"U29tZU5hbWU=","token":"55555555"}}]}"""
    ).jsonObject
    assertEquals("55555555", LanRules.extractSamsungWsToken(firstClientFallback))

    val empty = Json.parseToJsonElement("""{"clients":[]}""").jsonObject
    assertNull(LanRules.extractSamsungWsToken(empty))
    assertNull(LanRules.extractSamsungWsToken(null))
  }

  @Test
  fun canWriteLiveRespectsTokenRequiredAndTokenlessBridges() {
    assertFalse(LanRules.canWriteLive("", HealthState(ok = true, paired = true)))
    assertTrue(LanRules.canWriteLive("abc123", HealthState(ok = true, paired = true)))
    assertTrue(LanRules.canWriteLive("", HealthState(ok = true, tokenRequired = false, writesAllowed = true)))
    assertFalse(LanRules.canWriteLive("", HealthState(ok = true, tokenRequired = false, writesAllowed = false)))
    assertFalse(LanRules.canWriteLive("", HealthState(ok = true, tokenRequired = true, writesAllowed = true)))
  }

  @Test
  fun hdmiSourceKeyMapsInputs() {
    assertEquals("KEY_HDMI1", LanRules.hdmiSourceKey("hdmi1"))
    assertEquals("KEY_HDMI4", LanRules.hdmiSourceKey(" HDMI4 "))
    assertNull(LanRules.hdmiSourceKey("tv"))
  }

  @Test
  fun panelLayoutCyclesAndParsesCleanly() {
    assertEquals(8, PanelLayout.entries.size)
    assertEquals(PanelLayout.AV_IPHONE, PanelLayout.fromKey(null))
    assertEquals(PanelLayout.AV_IPHONE, PanelLayout.fromKey("glass"))
    assertEquals(PanelLayout.AV_OG, PanelLayout.fromKey("av_og"))
    assertEquals(PanelLayout.MONO, PanelLayout.fromKey("STUDIO"))
    assertEquals(PanelLayout.MIDNIGHT, PanelLayout.fromKey("cinema"))
    assertEquals(PanelLayout.AV_OG, PanelLayout.AV_IPHONE.next())
    assertEquals(PanelLayout.AV_IPHONE, PanelLayout.MIDNIGHT.next())
    assertEquals(PanelLayout.MIDNIGHT, PanelLayout.AV_IPHONE.prev())
  }

  @Test
  fun privateHubUrlAndStateParsing() {
    assertTrue(LanRules.isPrivateHubUrl("http://192.168.1.50:8448"))
    assertTrue(LanRules.isPrivateHubUrl("https://hub.example.ts.net:8448"))
    assertTrue(LanRules.isPrivateHubUrl("http://100.88.12.34:8448"))
    assertTrue(LanRules.isPrivateHubUrl("http://avhub.local:8448"))
    assertFalse(LanRules.isPrivateHubUrl("https://evil.example.com/act"))
    assertFalse(LanRules.isPrivateHubUrl("ftp://192.168.1.50/state"))
    val raw = """{"bar":{"ok":true,"name":"Bar","power":"active","volume":22,"mute":false,"input":"tv"},"cube":{"ok":true,"awake":true,"top":{"label":"Plex"}},"heat":{"ok":true,"mode":"on","level":"cozy","warming":"Warming"}}"""
    val (bar, box, heat) = LanRules.parseHubState(kotlinx.serialization.json.Json.parseToJsonElement(raw) as kotlinx.serialization.json.JsonObject)
    assertTrue(bar != null && bar.on && bar.volume == 22 && bar.inputLabel() == "eARC")
    assertTrue(box != null && box.awake && box.topApp == "Plex")
    assertTrue(heat != null && heat.isOn && heat.level == "cozy")
  }

  @Test
  fun hubKeyNameMapsAppsAndDigits() {
    assertEquals("contents", LanRules.hubKeyName("KEY_CONTENTS"))
    assertEquals("menu", LanRules.hubKeyName("KEY_MENU"))
    assertEquals("tools", LanRules.hubKeyName("KEY_TOOLS"))
    assertEquals("guide", LanRules.hubKeyName("KEY_GUIDE"))
    assertEquals("caption", LanRules.hubKeyName("KEY_CAPTION"))
    assertEquals("1", LanRules.hubKeyName("KEY_1"))
    assertEquals("5", LanRules.hubKeyName("KEY_5"))
  }

  @Test
  fun parseHubRootStatusAndAvocFallback() {
    val liveJson = Json.parseToJsonElement(
      """{"root":true,"transport":"tv_http","acquiredAt":"2026-12-11T09:06:16+00:00","latencyMs":89.01}"""
    ).jsonObject
    val live = LanRules.parseHubRootStatus(liveJson)
    assertTrue(live.hubChecked)
    assertEquals(true, live.hubRootOk)
    assertEquals("tv_http", live.hubTransport)
    assertEquals(89, live.hubLatencyMs)
    assertTrue(live.bridgeLive)
    assertNull(live.hubError)

    val downJson = Json.parseToJsonElement(
      """{"root":false,"error":"TV rebooted; tap Reacquire Root"}"""
    ).jsonObject
    val down = LanRules.parseHubRootStatus(downJson)
    assertEquals(false, down.hubRootOk)
    assertFalse(down.bridgeLive)
    assertEquals("TV rebooted; tap Reacquire Root", down.hubError)

    val peak = LanRules.hubAvocFallback("SetPeakBrightness", listOf(2, 0), "hdmi4")
    assertNotNull(peak)
    assertEquals("hdr_tune", peak!!.first)
    assertTrue(peak.second.toString().contains("\"high\""))

    val gm = LanRules.hubAvocFallback("SetGameMode", listOf(0, 1), "hdmi4")
    assertNotNull(gm)
    assertEquals("gameMode", gm!!.first)

    val pm = LanRules.hubAvocFallback("SetPictureMode", listOf(655360, 0), "hdmi4")
    assertNotNull(pm)
    assertEquals("pictureMode", pm!!.first)
    assertTrue(pm.second.toString().contains("FilmmakerMode"))
  }

  @Test
  fun hubRootSummaryBadgeCoversReadOnlyStates() {
    val live = dev.thepsychdr.panelpilot.net.HubRootState(bridgeDirectOk = true, hubRootOk = true)
    assertEquals("DIRECT :47812 · ROOT LIVE", live.summaryBadge(hubLinked = true, isDemo = false))
    val directOnly = dev.thepsychdr.panelpilot.net.HubRootState(bridgeDirectOk = true)
    assertEquals("DIRECT :47812 LIVE", directOnly.summaryBadge(hubLinked = false, isDemo = false))
    val hubOnly = dev.thepsychdr.panelpilot.net.HubRootState()
    assertEquals("HUB LINKED", hubOnly.summaryBadge(hubLinked = true, isDemo = false))
  }
}
