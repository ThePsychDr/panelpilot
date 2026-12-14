"""
Live integration tests for the iOS LG webOS (Experimental) driver (`ios/PanelPilot/LgWebOsClient.swift`).

Spins up real local TLS (`wss://127.0.0.1:<port>`) and plaintext (`ws://127.0.0.1:<port>`) RFC 6455
WebSocket servers mocking LG webOS 26 SSAP + pointer input socket, compiles the real Swift driver
files (`Models.swift`, `PanelPilotClient.swift`, `LgWebOsClient.swift`), and verifies:
  1. webOS 26 TLS handshake (clean unsigned manifest, PROMPT -> registered(client-key) -> silent reconnect)
  2. Automatic wss:// -> ws:// fallback for older LG OLEDs
  3. Pairing rejection (403) fails fast without spinning
  4. Core SSAP commands (volumeUp/Down/setVolume/setMute/getVolume, getExternalInputList, switchInput,
     media playback, launchInStart, turnOff) and pointer input socket button frames
  5. Public IP rejection

Run: python3 -m unittest tests/test_lg_webos_ios.py -v
"""
import base64
import hashlib
import json
import os
import shutil
import socket
import ssl
import struct
import subprocess
import tempfile
import threading
import time
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IOS_DIR = os.path.join(ROOT, "ios", "PanelPilot")

SWIFT_HARNESS = r"""
import Foundation

func fail(_ msg: String) -> Never {
    fputs("FAIL: \(msg)\n", stderr)
    exit(1)
}

func expect(_ cond: Bool, _ msg: String) {
    if !cond { fail(msg) }
}

@main
struct LgWebOsTestRunner {
    static func main() async {
        let args = CommandLine.arguments
        guard args.count >= 5,
              let wssPort = Int(args[1]),
              let wsPort = Int(args[2]),
              let rejectPort = Int(args[3]),
              let closedPort = Int(args[4]) else {
            fail("usage: runner <wssPort> <wsPort> <rejectPort> <closedPort>")
        }

        // 1. Protocol pure checks
        let fresh = LgWebOsProtocol.buildRegisterPayload(id: "reg_1", clientKey: nil)
        let payload = fresh["payload"] as? [String: Any]
        expect((payload?["pairingType"] as? String) == "PROMPT", "pairingType must be PROMPT")
        expect(payload?["client-key"] == nil, "client-key must be omitted on fresh pair")
        let manifest = payload?["manifest"] as? [String: Any]
        expect(manifest?["signatures"] == nil && manifest?["signed"] == nil, "no legacy signatures/signed block on webOS 26")
        expect(LgWebOsProtocol.normalizeInputId("hdmi2") == "HDMI_2", "normalizeInputId hdmi2")
        expect(LgWebOsProtocol.mapPointerKey("KEY_RETURN") == "BACK", "mapPointerKey KEY_RETURN")
        expect(LgWebOsProtocol.buildPointerButtonFrame("up") == "type:button\nname:UP\n\n", "pointer frame format")
        expect(!LanRules.canPowerOnWithoutMac(.lgWebOs), "LG powerOn requires MAC")
        expect(LanRules.canPowerOnWithoutMac(.samsungTizen), "Samsung can fallback without MAC")
        expect(!LanRules.shouldUseHubForTvControl(brand: .lgWebOs, wsToken: "", canControlHub: true), "AV Hub must not hijack LG TV controls")
        expect(LanRules.shouldUseHubForTvControl(brand: .samsungTizen, wsToken: "", canControlHub: true), "Unpaired Samsung uses AV Hub")
        expect(!LanRules.shouldUseHubForTvControl(brand: .samsungTizen, wsToken: "tok", canControlHub: true), "Paired Samsung uses direct WS")

        // 2. Public IP rejection
        let guardClient = LgWebOsClient(wssPort: wssPort, wsPort: closedPort)
        let pubRes = await guardClient.pair(ip: "8.8.8.8")
        expect(!pubRes.ok, "public IP must be rejected")

        // 3. webOS 26 WSS PROMPT -> registered(client-key) -> silent reconnect
        final class PromptBox: @unchecked Sendable {
            private let lock = NSLock()
            var items: [String] = []
            func append(_ s: String) { lock.lock(); items.append(s); lock.unlock() }
            func snapshot() -> [String] { lock.lock(); defer { lock.unlock() }; return items }
            func clear() { lock.lock(); items.removeAll(); lock.unlock() }
        }
        let prompts = PromptBox()
        let wssClient = LgWebOsClient(wssPort: wssPort, wsPort: closedPort)
        let pairRes = await wssClient.pair(ip: "127.0.0.1", clientKey: nil, timeoutSec: 6) { msg in
            prompts.append(msg)
        }
        expect(pairRes.ok, "WSS pair failed: \(pairRes.error ?? "")")
        expect(pairRes.clientKey == "ios-webos26-key", "unexpected clientKey: \(pairRes.clientKey ?? "nil")")
        expect(prompts.snapshot() == [LgWebOsProtocol.promptMessage], "PROMPT callback missing")

        // Silent reconnect on fresh socket with saved client-key
        await wssClient.close()
        prompts.clear()
        let v0 = await wssClient.getVolume(ip: "127.0.0.1", clientKey: "ios-webos26-key") { msg in
            prompts.append(msg)
        }
        expect(v0.ok && v0.value?.volume == 18 && v0.value?.muted == false, "silent reconnect getVolume failed")
        expect(prompts.snapshot().isEmpty, "silent reconnect should not fire PROMPT")

        // 4. Core SSAP + pointer socket end-to-end
        let key = "ios-webos26-key"
        expect((await wssClient.volumeUp(ip: "127.0.0.1", clientKey: key)).ok, "volumeUp")
        expect((await wssClient.volumeDown(ip: "127.0.0.1", clientKey: key)).ok, "volumeDown")
        expect((await wssClient.setVolume(ip: "127.0.0.1", volume: 37, clientKey: key)).ok, "setVolume")
        expect((await wssClient.setMute(ip: "127.0.0.1", muted: true, clientKey: key)).ok, "setMute")
        let v1 = await wssClient.getVolume(ip: "127.0.0.1", clientKey: key)
        expect(v1.ok && v1.value?.volume == 37 && v1.value?.muted == true, "getVolume readback")

        let inputs = await wssClient.getExternalInputList(ip: "127.0.0.1", clientKey: key)
        expect(inputs.ok && inputs.value?.count == 2 && inputs.value?[1].id == "HDMI_2", "getExternalInputList")
        expect((await wssClient.switchInput(ip: "127.0.0.1", sourceOrInputId: "hdmi2", clientKey: key)).ok, "switchInput")
        expect((await wssClient.sendPanelPilotKey(ip: "127.0.0.1", keyCode: "KEY_PLAY", clientKey: key)).ok, "KEY_PLAY")
        expect((await wssClient.launchInStart(ip: "127.0.0.1", clientKey: key)).ok, "launchInStart")
        expect((await wssClient.sendPanelPilotKey(ip: "127.0.0.1", keyCode: "KEY_UP", clientKey: key)).ok, "pointer KEY_UP")
        expect((await wssClient.sendPanelPilotKey(ip: "127.0.0.1", keyCode: "KEY_ENTER", clientKey: key)).ok, "pointer KEY_ENTER")
        expect((await wssClient.sendPointerButtons(ip: "127.0.0.1", buttons: ["0", "4", "1", "3"], clientKey: key, delayMs: 0)).ok, "pointer digits")
        expect((await wssClient.turnOff(ip: "127.0.0.1", clientKey: key)).ok, "turnOff")
        await wssClient.close()

        // 5. Fallback from closed WSS port to plaintext WS
        let wsClient = LgWebOsClient(wssPort: closedPort, wsPort: wsPort)
        let fbRes = await wsClient.pair(ip: "127.0.0.1", clientKey: nil, timeoutSec: 6)
        expect(fbRes.ok && fbRes.clientKey == "ios-ws-fallback-key", "WS fallback failed: \(fbRes.error ?? "")")
        expect((await wsClient.volumeUp(ip: "127.0.0.1", clientKey: fbRes.clientKey)).ok, "WS fallback volumeUp")
        await wsClient.close()

        // 6. Pairing rejection fails fast
        let rejClient = LgWebOsClient(wssPort: rejectPort, wsPort: closedPort)
        let t0 = Date()
        let rejRes = await rejClient.pair(ip: "127.0.0.1", clientKey: nil, timeoutSec: 10)
        expect(!rejRes.ok && (rejRes.error ?? "").contains("403"), "rejection should return 403")
        expect(Date().timeIntervalSince(t0) < 4.0, "rejection should fail fast")
        await rejClient.close()

        print("SWIFT_LG_TESTS_OK")
    }
}
"""


def _recv_exact(conn, n):
    buf = bytearray()
    while len(buf) < n:
        chunk = conn.recv(n - len(buf))
        if not chunk:
            return None
        buf.extend(chunk)
    return bytes(buf)


def _read_ws_text(conn):
    while True:
        hdr = _recv_exact(conn, 2)
        if not hdr:
            return None
        opcode = hdr[0] & 0x0F
        masked = (hdr[1] & 0x80) != 0
        length = hdr[1] & 0x7F
        if length == 126:
            length = struct.unpack("!H", _recv_exact(conn, 2))[0]
        elif length == 127:
            length = struct.unpack("!Q", _recv_exact(conn, 8))[0]
        mask = _recv_exact(conn, 4) if masked else None
        data = _recv_exact(conn, length)
        if data is None:
            return None
        if mask:
            data = bytes(b ^ mask[i % 4] for i, b in enumerate(data))
        if opcode == 0x8:
            return None
        if opcode in (0x9, 0xA):
            continue
        if opcode == 0x1:
            return data.decode("utf-8", "replace")


def _send_ws_text(conn, text):
    payload = text.encode("utf-8")
    n = len(payload)
    if n < 126:
        hdr = bytes([0x81, n])
    elif n < 65536:
        hdr = struct.pack("!BBH", 0x81, 126, n)
    else:
        hdr = struct.pack("!BBQ", 0x81, 127, n)
    conn.sendall(hdr + payload)


class MockWebOsServer:
    def __init__(self, ssl_ctx, valid_key, reject=False):
        self.ssl_ctx = ssl_ctx
        self.scheme = "wss" if ssl_ctx else "ws"
        self.valid_key = valid_key
        self.reject = reject
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.sock.bind(("127.0.0.1", 0))
        self.sock.listen(16)
        self.port = self.sock.getsockname()[1]
        self.running = True
        self.prompt_count = 0
        self.uris = []
        self.pointer_frames = []
        self.last_input = None
        self.volume = 18
        self.muted = False
        self.thread = threading.Thread(target=self._accept_loop, daemon=True)
        self.thread.start()

    def _accept_loop(self):
        while self.running:
            try:
                raw, _ = self.sock.accept()
            except OSError:
                break
            threading.Thread(target=self._handle, args=(raw,), daemon=True).start()

    def _handle(self, raw):
        conn = raw
        try:
            if self.ssl_ctx:
                conn = self.ssl_ctx.wrap_socket(raw, server_side=True)
            data = b""
            while b"\r\n\r\n" not in data:
                chunk = conn.recv(4096)
                if not chunk:
                    return
                data += chunk
            lines = data.decode("latin-1").split("\r\n")
            path = lines[0].split(" ")[1] if len(lines[0].split(" ")) > 1 else "/"
            ws_key = ""
            for ln in lines[1:]:
                if ln.lower().startswith("sec-websocket-key:"):
                    ws_key = ln.split(":", 1)[1].strip()
            accept = base64.b64encode(
                hashlib.sha1((ws_key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode("ascii")).digest()
            ).decode("ascii")
            conn.sendall(
                ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                 f"Sec-WebSocket-Accept: {accept}\r\n\r\n").encode("ascii")
            )
            if "netinput.pointer.sock" in path:
                while self.running:
                    frame = _read_ws_text(conn)
                    if frame is None:
                        break
                    self.pointer_frames.append(frame)
                return

            while self.running:
                txt = _read_ws_text(conn)
                if txt is None:
                    break
                obj = json.loads(txt)
                msg_id = obj.get("id", "")
                msg_type = obj.get("type", "")
                if msg_type == "register":
                    payload = obj.get("payload", {})
                    manifest = payload.get("manifest", {})
                    if "signatures" in manifest or self.reject:
                        _send_ws_text(conn, json.dumps({"type": "error", "id": msg_id, "error": "403 cancelled by user"}))
                        break
                    if payload.get("client-key") != self.valid_key:
                        self.prompt_count += 1
                        _send_ws_text(conn, json.dumps({
                            "type": "response", "id": msg_id,
                            "payload": {"pairingType": "PROMPT", "returnValue": True},
                        }))
                        time.sleep(0.05)
                    _send_ws_text(conn, json.dumps({
                        "type": "registered", "id": msg_id,
                        "payload": {"client-key": self.valid_key},
                    }))
                elif msg_type == "request":
                    uri = obj.get("uri", "")
                    pl = obj.get("payload") or {}
                    self.uris.append(uri)
                    if uri == "ssap://audio/volumeUp":
                        self.volume = min(100, self.volume + 1)
                        resp_pl = {"returnValue": True}
                    elif uri == "ssap://audio/volumeDown":
                        self.volume = max(0, self.volume - 1)
                        resp_pl = {"returnValue": True}
                    elif uri == "ssap://audio/setVolume":
                        self.volume = int(pl.get("volume", self.volume))
                        resp_pl = {"returnValue": True}
                    elif uri == "ssap://audio/setMute":
                        self.muted = bool(pl.get("mute", self.muted))
                        resp_pl = {"returnValue": True}
                    elif uri == "ssap://audio/getVolume":
                        resp_pl = {"returnValue": True, "volume": self.volume, "muted": self.muted}
                    elif uri == "ssap://tv/getExternalInputList":
                        resp_pl = {
                            "returnValue": True,
                            "devices": [
                                {"id": "HDMI_1", "label": "HDMI 1", "connected": True},
                                {"id": "HDMI_2", "label": "PS5", "connected": True},
                            ],
                        }
                    elif uri == "ssap://tv/switchInput":
                        self.last_input = pl.get("inputId")
                        resp_pl = {"returnValue": True}
                    elif uri == "ssap://com.webos.service.networkinput/getPointerInputSocket":
                        resp_pl = {
                            "returnValue": True,
                            "socketPath": f"{self.scheme}://127.0.0.1:{self.port}/resources/mock/netinput.pointer.sock",
                        }
                    else:
                        resp_pl = {"returnValue": True}
                    _send_ws_text(conn, json.dumps({"type": "response", "id": msg_id, "payload": resp_pl}))
        except OSError:
            pass
        finally:
            try:
                conn.close()
            except OSError:
                pass

    def close(self):
        self.running = False
        try:
            self.sock.close()
        except OSError:
            pass


def _unused_port():
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]
    s.close()
    return p


class TestIosLgWebOsDriver(unittest.TestCase):
    @unittest.skipUnless(shutil.which("swiftc") and shutil.which("openssl"), "requires macOS swiftc + openssl")
    def test_ios_driver_end_to_end_against_mock_webos26_server(self):
        tmpdir = tempfile.mkdtemp(prefix="panelpilot-ios-lg-")
        servers = []
        try:
            cert = os.path.join(tmpdir, "cert.pem")
            key = os.path.join(tmpdir, "key.pem")
            subprocess.check_call(
                ["openssl", "req", "-x509", "-newkey", "rsa:2048", "-keyout", key, "-out", cert,
                 "-days", "1", "-nodes", "-subj", "/CN=127.0.0.1",
                 "-addext", "subjectAltName=IP:127.0.0.1"],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            )
            ssl_ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            ssl_ctx.load_cert_chain(certfile=cert, keyfile=key)

            wss_srv = MockWebOsServer(ssl_ctx, "ios-webos26-key", reject=False)
            ws_srv = MockWebOsServer(None, "ios-ws-fallback-key", reject=False)
            rej_srv = MockWebOsServer(ssl_ctx, "unused", reject=True)
            servers.extend([wss_srv, ws_srv, rej_srv])

            harness_src = os.path.join(tmpdir, "main.swift")
            with open(harness_src, "w", encoding="utf-8") as f:
                f.write(SWIFT_HARNESS)
            bin_path = os.path.join(tmpdir, "lg_test_runner")

            compile_res = subprocess.run(
                [
                    "swiftc", "-parse-as-library",
                    os.path.join(IOS_DIR, "Models.swift"),
                    os.path.join(IOS_DIR, "PanelPilotClient.swift"),
                    os.path.join(IOS_DIR, "LgWebOsClient.swift"),
                    harness_src,
                    "-o", bin_path,
                ],
                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
            )
            self.assertEqual(compile_res.returncode, 0, f"swiftc failed:\n{compile_res.stdout}")

            run_res = subprocess.run(
                [bin_path, str(wss_srv.port), str(ws_srv.port), str(rej_srv.port), str(_unused_port())],
                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=30,
            )
            self.assertEqual(run_res.returncode, 0, f"Swift test runner failed:\n{run_res.stdout}")
            self.assertIn("SWIFT_LG_TESTS_OK", run_res.stdout)

            # Server-side wire verification
            self.assertEqual(wss_srv.prompt_count, 1)
            self.assertEqual(wss_srv.last_input, "HDMI_2")
            self.assertIn("ssap://system/turnOff", wss_srv.uris)
            self.assertIn("ssap://system.launcher/launch", wss_srv.uris)
            self.assertIn("type:button\nname:UP\n\n", wss_srv.pointer_frames)
            self.assertIn("type:button\nname:ENTER\n\n", wss_srv.pointer_frames)
            self.assertIn("type:button\nname:0\n\n", wss_srv.pointer_frames)
            self.assertIn("type:button\nname:3\n\n", wss_srv.pointer_frames)
            self.assertIn("ssap://audio/volumeUp", ws_srv.uris)
        finally:
            for s in servers:
                s.close()
            shutil.rmtree(tmpdir, ignore_errors=True)


if __name__ == "__main__":
    unittest.main(verbosity=2)
