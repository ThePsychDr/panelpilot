package dev.thepsychdr.panelpilot

import dev.thepsychdr.panelpilot.net.LanRules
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
}
