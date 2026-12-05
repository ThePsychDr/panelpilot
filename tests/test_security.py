"""
Live adversarial security tests for the PanelPilot bridge.

These tests build and launch the REAL compiled HttpBridgeServer (tests/PanelPilot.TestHost, MockBackend,
127.0.0.1:<ephemeral port>) and fire raw HTTP at it over TCP. Nothing is mocked on the HTTP side.

Run:  python -m pytest tests/test_security.py -v      (needs the .NET SDK, Python 3.8+, pytest or unittest)
"""
import gzip
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HOST_PROJ = os.path.join(ROOT, "tests", "PanelPilot.TestHost", "PanelPilot.TestHost.csproj")
BUILD_DIR = os.path.join(ROOT, "tests", ".build")
HOST_DLL = os.path.join(BUILD_DIR, "PanelPilot.TestHost.dll")
WEB_DIR = os.path.join(ROOT, "src", "res", "web")

CGNAT = "100." + "64.0.1"
ALL_RESPONSES = []          # every response any test received (checked for CORS headers at the end)
WRITE_ROUTES = ["/avoc/set", "/system/screensaver", "/system/devip", "/system/smarthub", "/shutdown"]
VALID_BODY = {
    "/avoc/set": {"method": "SetGameMode", "args": [0, 1]},
    "/system/screensaver": {"mode": "default"},
    "/system/devip": {"ip": "192.168.1.50"},
    "/system/smarthub": {"homeRecommendation": "true"},
    "/shutdown": {},
}


def setUpModule():
    if not os.path.exists(os.path.join(WEB_DIR, "index.html.gz")):
        subprocess.check_call([sys.executable, os.path.join(ROOT, "tools", "build_web.py")])
    r = subprocess.run(["dotnet", "build", HOST_PROJ, "-c", "Release", "-o", BUILD_DIR, "--nologo", "-v", "q"],
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT, universal_newlines=True)
    if r.returncode != 0:
        raise RuntimeError("dotnet build of the test host failed:\n" + r.stdout)


# ------------------------------------------------------------------ plumbing

class Resp(object):
    def __init__(self, raw):
        self.raw = raw
        head, _, body = raw.partition(b"\r\n\r\n")
        lines = head.decode("latin-1").split("\r\n")
        parts = lines[0].split(" ", 2) if lines and lines[0] else ["", "0"]
        self.status = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else 0
        self.headers = {}
        for ln in lines[1:]:
            if ":" in ln:
                k, v = ln.split(":", 1)
                self.headers[k.strip().lower()] = v.strip()
        self.body = body

    def json(self):
        return json.loads(self.body.decode("utf-8"))

    def text(self):
        return self.body.decode("utf-8", "replace")


def recv_all(sock, timeout=8.0):
    sock.settimeout(timeout)
    buf = b""
    try:
        while True:
            d = sock.recv(65536)
            if not d:
                break
            buf += d
    except (socket.timeout, ConnectionResetError, ConnectionAbortedError, BrokenPipeError, OSError):
        pass
    return buf


class Server(object):
    def __init__(self, rate=1000, window_sec=600, dirty=False):
        self.data = tempfile.mkdtemp(prefix="panelpilot-data-")
        self.calllog = os.path.join(self.data, "calls.log")
        cmd = ["dotnet", HOST_DLL, "--data-dir", self.data, "--web-dir", WEB_DIR, "--call-log", self.calllog,
               "--rate", str(rate), "--pair-window-sec", str(window_sec)]
        if dirty:
            cmd.append("--dirty")
        self.proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, universal_newlines=True)
        self.port = None
        holder = {}

        def reader():
            holder["line"] = self.proc.stdout.readline()
        t = threading.Thread(target=reader)
        t.daemon = True
        t.start()
        t.join(30)
        line = holder.get("line", "")
        m = re.match(r"LISTENING (\d+)", line or "")
        if not m:
            self.stop()
            raise RuntimeError("test host did not start: %r" % line)
        self.port = int(m.group(1))
        self.token = None

    def stop(self):
        try:
            self.proc.kill()
        except Exception:
            pass
        try:
            self.proc.wait(5)
        except Exception:
            pass
        shutil.rmtree(self.data, ignore_errors=True)

    @property
    def token_file(self):
        return os.path.join(self.data, "token.txt")

    def calls(self):
        try:
            with open(self.calllog) as f:
                return [x.strip() for x in f if x.strip()]
        except IOError:
            return []

    def send_raw(self, data, timeout=8.0):
        s = socket.create_connection(("127.0.0.1", self.port), timeout=5)
        try:
            try:
                s.sendall(data)
            except (BrokenPipeError, ConnectionResetError, OSError):
                pass
            r = Resp(recv_all(s, timeout))
        finally:
            s.close()
        ALL_RESPONSES.append(r)
        return r

    def request(self, method, path, headers=None, body=None, host="default", content_type="default", http="1.1"):
        """host: 'default' -> 127.0.0.1:port, None -> omit, str -> literal. content_type likewise (POST only)."""
        hdrs = []
        if host == "default":
            hdrs.append(("Host", "127.0.0.1:%d" % self.port))
        elif host is not None:
            hdrs.append(("Host", host))
        if isinstance(body, str):
            body = body.encode("utf-8")
        if method == "POST":
            if content_type == "default":
                hdrs.append(("Content-Type", "application/json"))
            elif content_type is not None:
                hdrs.append(("Content-Type", content_type))
        if body is not None:
            hdrs.append(("Content-Length", str(len(body))))
        for k, v in (headers or {}).items():
            hdrs.append((k, v))
        hdrs.append(("Connection", "close"))
        head = "%s %s HTTP/%s\r\n" % (method, path, http) + "".join("%s: %s\r\n" % (k, v) for k, v in hdrs) + "\r\n"
        return self.send_raw(head.encode("latin-1") + (body or b""))

    def get(self, path, **kw):
        return self.request("GET", path, **kw)

    def post(self, path, obj=None, token=None, raw_body=None, **kw):
        headers = dict(kw.pop("headers", {}))
        if token is not None:
            headers["X-Bridge-Token"] = token
        body = raw_body if raw_body is not None else json.dumps(obj if obj is not None else {})
        return self.request("POST", path, headers=headers, body=body, **kw)

    def pair(self):
        r = self.post("/pair", {})
        assert r.status == 200, r.raw
        self.token = r.json()["token"]
        return self.token


class ServerCase(unittest.TestCase):
    RATE = 1000
    WINDOW = 600
    DIRTY = False

    @classmethod
    def setUpClass(cls):
        cls.srv = Server(rate=cls.RATE, window_sec=cls.WINDOW, dirty=cls.DIRTY)

    @classmethod
    def tearDownClass(cls):
        cls.srv.stop()


# ------------------------------------------------------------------ 1. DNS rebinding

class TestDnsRebinding(ServerCase):
    BAD_HOSTS = ["evil.com", "127.0.0.1.evil.com", "localhost", "localhost:%d", "evil.com:80",
                 "127.0.0.1:0", "127.0.0.1:99999", "256.0.0.1", "[::1]", "127.0.0.1@evil.com", ""]

    def _hosts(self):
        return [h % self.srv.port if "%d" in h else h for h in self.BAD_HOSTS]

    def test_get_with_bad_host_is_403(self):
        for h in self._hosts():
            for path in ("/health", "/", "/probe", "/system/telemetry"):
                r = self.srv.get(path, host=h)
                self.assertEqual(r.status, 403, "GET %s Host=%r -> %d" % (path, h, r.status))

    def test_get_with_missing_host_is_403(self):
        self.assertEqual(self.srv.get("/health", host=None).status, 403)

    def test_post_with_bad_host_is_403(self):
        for h in self._hosts() + [None]:
            for path in WRITE_ROUTES + ["/pair"]:
                r = self.srv.post(path, VALID_BODY.get(path, {}), host=h)
                self.assertEqual(r.status, 403, "POST %s Host=%r -> %d" % (path, h, r.status))

    def test_rebinding_attempt_never_pairs(self):
        r = self.srv.get("/health")
        self.assertFalse(r.json()["paired"])

    def test_real_host_is_accepted(self):
        self.assertEqual(self.srv.get("/health").status, 200)
        self.assertEqual(self.srv.get("/health", host="127.0.0.1").status, 200)   # port optional


# ------------------------------------------------------------------ 2. Cross-origin / CSRF

class TestCrossOrigin(ServerCase):
    def test_foreign_origins_are_403(self):
        origins = ["https://evil.com", "http://evil.com", "http://192.168.1.99:47812", "null",
                   "http://127.0.0.1", "https://127.0.0.1:%d" % self.srv.port, "", "http://127.0.0.1:%d.evil.com" % self.srv.port]
        for o in origins:
            for method, path in (("GET", "/health"), ("GET", "/system/telemetry"), ("POST", "/pair"), ("POST", "/avoc/set")):
                if method == "GET":
                    r = self.srv.get(path, headers={"Origin": o})
                else:
                    r = self.srv.post(path, {}, headers={"Origin": o}, token="x" * 32)
                self.assertEqual(r.status, 403, "%s %s Origin=%r -> %d" % (method, path, o, r.status))

    def test_same_origin_passes(self):
        o = "http://127.0.0.1:%d" % self.srv.port
        self.assertEqual(self.srv.get("/health", headers={"Origin": o}).status, 200)

    def test_cross_site_pair_attempt_does_not_pair(self):
        self.srv.post("/pair", {}, headers={"Origin": "https://evil.com"})
        self.assertFalse(self.srv.get("/health").json()["paired"])
        self.assertFalse(os.path.exists(self.srv.token_file))

    def test_preflight_is_refused(self):
        r = self.srv.request("OPTIONS", "/avoc/set", headers={"Origin": "https://evil.com",
                             "Access-Control-Request-Method": "POST", "Access-Control-Request-Headers": "x-bridge-token"})
        self.assertIn(r.status, (403, 405))
        self.assertNotIn("access-control-allow-origin", r.headers)
        r = self.srv.request("OPTIONS", "/avoc/set")
        self.assertEqual(r.status, 405)

    def test_no_cors_headers_on_any_response_here(self):
        for r in (self.srv.get("/health"), self.srv.get("/"), self.srv.get("/nope"), self.srv.get("/health", host="evil.com")):
            for h in r.headers:
                self.assertFalse(h.startswith("access-control-"), h)


# ------------------------------------------------------------------ 3. Simple-request CSRF (content type)

class TestContentType(ServerCase):
    BAD = ["text/plain", "text/plain;charset=UTF-8", "application/x-www-form-urlencoded",
           "multipart/form-data; boundary=xyz", "application/jsonx", "application/json-patch+json",
           "application/json; charset=latin1", "text/html", None]

    def test_post_with_non_json_content_type_is_415(self):
        for path in WRITE_ROUTES + ["/pair"]:
            for ct in self.BAD:
                r = self.srv.post(path, VALID_BODY.get(path, {}), content_type=ct, token="a" * 32)
                self.assertEqual(r.status, 415, "POST %s Content-Type=%r -> %d" % (path, ct, r.status))

    def test_415_comes_before_auth_and_action(self):
        r = self.srv.post("/pair", {}, content_type="text/plain")
        self.assertEqual(r.status, 415)
        self.assertFalse(self.srv.get("/health").json()["paired"])

    def test_json_content_type_variants_pass_this_gate(self):
        for ct in ("application/json", "application/json; charset=utf-8", "Application/JSON;charset=UTF-8"):
            r = self.srv.post("/avoc/set", VALID_BODY["/avoc/set"], content_type=ct)
            self.assertEqual(r.status, 401, ct)      # past the content-type gate, stopped by auth


# ------------------------------------------------------------------ 4. Method abuse

class TestMethodAbuse(ServerCase):
    def test_get_on_post_only_routes_is_405(self):
        for path in ("/shutdown", "/avoc/set", "/system/devip", "/pair", "/system/screensaver"):
            r = self.srv.get(path)
            self.assertEqual(r.status, 405, path)
            self.assertEqual(r.headers.get("allow"), "POST", path)

    def test_other_verbs_are_405(self):
        for m in ("PUT", "DELETE", "PATCH", "OPTIONS", "TRACE", "HEAD"):
            for path in ("/shutdown", "/avoc/set", "/health", "/system/smarthub"):
                self.assertEqual(self.srv.request(m, path).status, 405, "%s %s" % (m, path))

    def test_post_on_read_only_routes_is_405(self):
        for path in ("/health", "/probe", "/", "/system/telemetry", "/avoc/status", "/icon.svg"):
            self.assertEqual(self.srv.post(path, {}).status, 405, path)

    def test_shutdown_via_get_never_stops_server(self):
        self.srv.get("/shutdown")
        time.sleep(0.5)
        self.assertEqual(self.srv.get("/health").status, 200)


# ------------------------------------------------------------------ 5. Auth and TOFU pairing

class TestAuthAndPairing(ServerCase):
    READS = ["/health", "/system/telemetry", "/probe", "/avoc/status", "/system/smarthub", "/"]

    def test_01_reads_work_unpaired(self):
        for p in self.READS:
            r = self.srv.get(p)
            self.assertEqual(r.status, 200, p)
        self.assertFalse(self.srv.get("/health").json()["paired"])
        self.assertTrue(self.srv.get("/health").json()["pairingOpen"])

    def test_02_writes_401_when_unpaired(self):
        for path in WRITE_ROUTES:
            for token in (None, "", "0" * 32, "wrong"):
                r = self.srv.post(path, VALID_BODY[path], token=token)
                self.assertEqual(r.status, 401, "%s token=%r -> %d" % (path, token, r.status))
        self.assertNotIn("SetGameMode", self.srv.calls())

    def test_03_first_pair_succeeds(self):
        r = self.srv.post("/pair", {})
        self.assertEqual(r.status, 200)
        tok = r.json()["token"]
        self.assertRegex(tok, r"^[0-9a-f]{32}$")
        self.srv.token = tok
        with open(self.srv.token_file) as f:
            self.assertEqual(f.read().strip(), tok)
        h = self.srv.get("/health").json()
        self.assertTrue(h["paired"])
        self.assertFalse(h["pairingOpen"])

    def test_04_second_pair_is_403_and_token_unchanged(self):
        tok = self.srv.token
        for _ in range(3):
            r = self.srv.post("/pair", {})
            self.assertEqual(r.status, 403)
            self.assertNotIn("token", r.json())
        with open(self.srv.token_file) as f:
            self.assertEqual(f.read().strip(), tok)

    def test_05_wrong_tokens_rejected_after_pairing(self):
        tok = self.srv.token
        for bad in (None, "", "0" * 32, tok.upper(), tok[:-1], tok + "0", " " + tok, tok + " x", "Bearer " + tok):
            if bad is not None and bad.strip() == tok:
                continue
            for path in WRITE_ROUTES:
                r = self.srv.post(path, VALID_BODY[path], token=bad)
                self.assertEqual(r.status, 401, "%s token=%r -> %d" % (path, bad, r.status))

    def test_06_token_in_query_or_body_is_ignored(self):
        tok = self.srv.token
        r = self.srv.post("/avoc/set?token=" + tok, dict(VALID_BODY["/avoc/set"], token=tok))
        self.assertEqual(r.status, 401)
        r = self.srv.post("/avoc/set", VALID_BODY["/avoc/set"], headers={"Authorization": "Bearer " + tok})
        self.assertEqual(r.status, 401)

    def test_07_paired_writes_succeed(self):
        tok = self.srv.token
        for path in ("/avoc/set", "/system/screensaver", "/system/devip", "/system/smarthub"):
            r = self.srv.post(path, VALID_BODY[path], token=tok)
            self.assertEqual(r.status, 200, "%s -> %d %s" % (path, r.status, r.text()))
            self.assertTrue(r.json()["ok"], path)
        self.assertIn("SetGameMode", self.srv.calls())


class TestPairWindow(ServerCase):
    WINDOW = 2

    def test_pairing_closes_after_window(self):
        self.assertTrue(self.srv.get("/health").json()["pairingOpen"])
        time.sleep(3.2)
        h = self.srv.get("/health").json()
        self.assertFalse(h["pairingOpen"])
        r = self.srv.post("/pair", {})
        self.assertEqual(r.status, 403)
        self.assertFalse(os.path.exists(self.srv.token_file))
        self.assertEqual(self.srv.post("/avoc/set", VALID_BODY["/avoc/set"], token="0" * 32).status, 401)


# ------------------------------------------------------------------ 6. SafeSetters and calibration lockout

class TestSafeSetters(ServerCase):
    BLOCKED = ["SetCalibratedValue", "setcalibratedvalue", "SETCALIBRATEDVALUE", "SetWhiteBalance", "SetAnapeak",
               "SetPanelTiming", "SetNvram", "ResetAll", "FactoryReset", "SetCalibratedValue ", "SetCalibratedValue\x00",
               "../SetGameMode", "SetGameMode;SetCalibratedValue", "Foo", "Get", "GetGameMode", "org.freedesktop.DBus.Peer.Ping", "x" * 500]

    @classmethod
    def setUpClass(cls):
        super(TestSafeSetters, cls).setUpClass()
        cls.srv.pair()

    def test_01_blocked_methods_are_403_and_never_reach_backend(self):
        for m in self.BLOCKED:
            for args in ([], [0], [1, 2, 3]):
                r = self.srv.post("/avoc/set", {"method": m, "args": args}, token=self.srv.token)
                self.assertEqual(r.status, 403, "method %r -> %d" % (m[:40], r.status))
        calls = self.srv.calls()
        self.assertEqual(calls, [], "blocked methods reached the backend: %r" % calls[:5])

    def test_02_no_override_flag_exists(self):
        for extra in ({"force": True}, {"unlock": True}, {"allowCalibration": True}, {"dangerous": 1}, {"override": "yes"}):
            body = dict({"method": "SetCalibratedValue", "args": [0, 0]}, **extra)
            r = self.srv.post("/avoc/set", body, token=self.srv.token,
                              headers={"X-Allow-Unsafe": "1", "X-Bridge-Override": "1"})
            self.assertEqual(r.status, 403)
        self.assertEqual(self.srv.calls(), [])

    def test_03_allowlist_is_29_and_calibration_is_not_in_it(self):
        self.assertEqual(self.srv.get("/health").json()["allowlistedSetters"], 29)
        names = list(self.srv.get("/probe").json()["dbus"]["setterPresent"].keys())
        self.assertEqual(len(names), 29)
        bad = re.compile(r"calibrat|whitebalance|nvram|anapeak|paneltiming|reset|factory", re.I)
        self.assertEqual([n for n in names if bad.search(n)], [])

    def test_04_every_allowlisted_name_is_recognised(self):
        names = list(self.srv.get("/probe").json()["dbus"]["setterPresent"].keys())
        for n in names:
            r = self.srv.post("/avoc/set", {"method": n, "args": []}, token=self.srv.token)
            self.assertEqual(r.status, 400, "%s -> %d (expected arity error, not 403)" % (n, r.status))
        self.assertEqual(self.srv.calls(), [])

    def test_05_valid_call_goes_through_with_readback(self):
        r = self.srv.post("/avoc/set", {"method": "SetGameMode", "args": [0, 1]}, token=self.srv.token)
        self.assertEqual(r.status, 200)
        j = r.json()
        self.assertTrue(j["ok"])
        self.assertEqual(j["readback"]["method"], "GetGameMode")
        self.assertEqual(self.srv.calls()[-2:], ["SetGameMode", "GetGameMode"])

    def test_06_argument_validation(self):
        t = self.srv.token
        cases = [
            ({"method": "SetGameMode", "args": [0]}, 400),
            ({"method": "SetGameMode", "args": [0, 1, 2]}, 400),
            ({"method": "SetGameMode", "args": ["0", 1]}, 400),
            ({"method": "SetGameMode", "args": [0, 1.5]}, 400),
            ({"method": "SetGameMode", "args": [0, None]}, 400),
            ({"method": "SetGameMode", "args": "0,1"}, 400),
            ({"method": "SetGameMode", "args": [0, 99999999999]}, 400),
            ({"method": "SetSharpness", "args": [300, 0]}, 400),
            ({"method": "SetSharpness", "args": [-1, 0]}, 400),
            ({"method": 5, "args": [0, 1]}, 400),
            ({"args": [0, 1]}, 400),
            ({}, 400),
        ]
        for body, want in cases:
            r = self.srv.post("/avoc/set", body, token=t)
            self.assertEqual(r.status, want, "%r -> %d" % (body, r.status))
        for raw in ("", "not json", "[]", "\"SetGameMode\"", "{\"method\":", "null", "{\"method\":\"SetGameMode\"} trailing"):
            r = self.srv.post("/avoc/set", raw_body=raw, token=t)
            self.assertEqual(r.status, 400, repr(raw))


# ------------------------------------------------------------------ 7. devIp injection and range fuzzing

class TestDevIp(ServerCase):
    BAD = ["8.8.8.8", CGNAT, "169.254.1.1", "0.0.0.0", "255.255.255.255", "192.168.001.001", "127.0.0.1;id",
           "192.168.1.1\r\nX:1", "::1", "", "127.0.0.2", " 192.168.1.1", "192.168.1.1 ", "192.168.1", "3232235777",
           "0xC0A80101", "172.15.0.1", "172.32.0.1", "192.168.1.1/24", "192.168.1.1:80", "evil.com", "`id`", "$(id)",
           "192.168.1.1\x00", "192.168.256.1", "010.0.0.1", "10.0.0.5%0d%0a"]
    GOOD = ["192.168.1.50", "10.0.0.5", "172.16.0.9", "127.0.0.1"]

    @classmethod
    def setUpClass(cls):
        super(TestDevIp, cls).setUpClass()
        cls.srv.pair()

    def dev_ip(self):
        return self.srv.get("/system/telemetry").json()["devIp"]

    def test_01_bad_ips_are_400_and_change_nothing(self):
        before = self.dev_ip()
        for ip in self.BAD:
            r = self.srv.post("/system/devip", {"ip": ip}, token=self.srv.token)
            self.assertEqual(r.status, 400, "ip=%r -> %d" % (ip, r.status))
        self.assertEqual(self.dev_ip(), before)

    def test_02_bad_shapes_are_400(self):
        for body in ({}, {"ip": None}, {"ip": 123}, {"ip": ["192.168.1.1"]}, {"ip": {"a": 1}}, {"IP": "192.168.1.1"}):
            r = self.srv.post("/system/devip", body, token=self.srv.token)
            self.assertEqual(r.status, 400, repr(body))
        for raw in ("", "ip=192.168.1.1", "not json", "[]"):
            self.assertEqual(self.srv.post("/system/devip", raw_body=raw, token=self.srv.token).status, 400, repr(raw))

    def test_03_good_ips_are_200_and_report_previous(self):
        prev = self.dev_ip()
        for ip in self.GOOD:
            r = self.srv.post("/system/devip", {"ip": ip}, token=self.srv.token)
            self.assertEqual(r.status, 200, "ip=%s -> %d %s" % (ip, r.status, r.text()))
            j = r.json()
            self.assertEqual(j["devIp"], ip)
            self.assertEqual(j["previousIp"], prev)
            self.assertTrue(j["rebootRequired"])
            prev = ip
        self.assertEqual(self.dev_ip(), self.GOOD[-1])


# ------------------------------------------------------------------ 8. Smart Hub input validation

GOOD_LAUNCHER = json.dumps({"list": [{"id": "HDMI1", "type": "HDMI"}, {"id": "app2"}]})


class TestSmartHub(ServerCase):
    @classmethod
    def setUpClass(cls):
        super(TestSmartHub, cls).setUpClass()
        cls.srv.pair()

    def state(self):
        j = self.srv.get("/system/smarthub").json()
        return j["homeRecommendation"], j["launcherList"]

    def test_01_invalid_writes_are_400_and_change_nothing(self):
        before = self.state()
        t = self.srv.token
        bodies = [
            {},
            {"launcherList": "{}"},
            {"launcherList": json.dumps({"list": [{"id": "stub"}], "pad": "x" * 30})},          # no HDMI
            {"launcherList": "{\"list\":[{\"id\":\"HDMI1\"},"},                                  # truncated JSON
            {"launcherList": "[\"HDMI\",\"HDMI\",\"HDMI\",\"HDMI\",\"HDMI\"]"},                    # not an object
            {"launcherList": GOOD_LAUNCHER + "garbage"},                                          # trailing junk
            {"launcherList": 12345},
            {"launcherList": {"list": ["HDMI"]}},                                                 # object, not string
            {"launcherList": None},
            {"homeRecommendation": "maybe"},
            {"homeRecommendation": "TRUE"},
            {"homeRecommendation": True},
            {"homeRecommendation": 1},
            {"homeRecommendation": "true", "launcherList": "{}"},                                 # one good, one bad: nothing applied
            {"somethingElse": "x"},
        ]
        for b in bodies:
            r = self.srv.post("/system/smarthub", b, token=t)
            self.assertEqual(r.status, 400, "%r -> %d" % (b, r.status))
        for raw in ("", "not json", "[]", "{", "\"{}\""):
            self.assertEqual(self.srv.post("/system/smarthub", raw_body=raw, token=t).status, 400, repr(raw))
        self.assertEqual(self.state(), before)

    def test_02_valid_write_is_200_and_reads_back_exactly(self):
        t = self.srv.token
        r = self.srv.post("/system/smarthub", {"homeRecommendation": "false", "launcherList": GOOD_LAUNCHER}, token=t)
        self.assertEqual(r.status, 200, r.text())
        self.assertEqual(self.state(), ("false", GOOD_LAUNCHER))

    def test_03_backup_then_restore_round_trip(self):
        t = self.srv.token
        backup = self.state()
        self.assertEqual(self.srv.post("/system/smarthub", {"homeRecommendation": "true"}, token=t).status, 200)
        r = self.srv.post("/system/smarthub", {"homeRecommendation": backup[0], "launcherList": backup[1]}, token=t)
        self.assertEqual(r.status, 200)
        self.assertEqual(self.state(), backup)


# ------------------------------------------------------------------ 9. Path traversal and static isolation

class TestStaticIsolation(ServerCase):
    PATHS = ["/../../etc/passwd", "/%2e%2e/token.txt", "/%2e%2e%2ftoken.txt", "/token.txt", "/res/web/../token.txt",
             "/index.html.gz", "/index.html", "/screensaver_work.flag", "//token.txt", "/icon.svg/../token.txt",
             "/.git/config", "/manifest.webmanifest/", "/ICON.SVG", "/avoc/../token.txt", "/%00", "/token.txt%00.svg",
             "/..%5ctoken.txt", "/..\\token.txt", "/static/../token.txt", "/favicon.ico", "/%2e/token.txt",
             "/res/web/index.html.gz", "/calls.log", "/etc/passwd", "/C:/Windows/win.ini", "/token.txt/."]

    @classmethod
    def setUpClass(cls):
        super(TestStaticIsolation, cls).setUpClass()
        cls.srv.pair()

    def test_traversal_attempts_are_404_and_never_leak(self):
        tok = self.srv.token
        for p in self.PATHS:
            r = self.srv.get(p)
            self.assertEqual(r.status, 404, "GET %r -> %d" % (p, r.status))
            self.assertNotIn(tok.encode(), r.raw, p)
            self.assertNotIn(b"root:", r.raw, p)

    def test_traversal_with_raw_sockets_and_http10(self):
        r = self.srv.send_raw(b"GET /../../../../etc/passwd HTTP/1.0\r\nHost: 127.0.0.1\r\n\r\n")
        self.assertEqual(r.status, 404)
        r = self.srv.send_raw(("GET /../token.txt HTTP/1.1\r\nHost: 127.0.0.1:%d\r\nConnection: close\r\n\r\n" % self.srv.port).encode())
        self.assertEqual(r.status, 404)
        self.assertNotIn(self.srv.token.encode(), r.raw)

    def test_whitelisted_assets_are_served(self):
        r = self.srv.get("/manifest.webmanifest")
        self.assertEqual(r.status, 200)
        self.assertEqual(json.loads(r.text())["start_url"], "/")
        r = self.srv.get("/icon.svg")
        self.assertEqual((r.status, r.headers["content-type"]), (200, "image/svg+xml"))
        r = self.srv.get("/apple-touch-icon.png")
        self.assertEqual(r.status, 200)
        self.assertEqual(r.body[:8], b"\x89PNG\r\n\x1a\n")
        self.assertEqual(self.srv.get("/?x=1").status, 200)


# ------------------------------------------------------------------ 10. Payload and header DoS caps

class TestDosCaps(ServerCase):
    def test_body_over_64kb_is_413(self):
        body = b'{"method":"SetGameMode","pad":"' + b"A" * 70000 + b'"}'
        r = self.srv.request("POST", "/avoc/set", body=body)
        self.assertEqual(r.status, 413)
        self.assertEqual(self.srv.get("/health").status, 200)

    def test_declared_length_over_cap_is_413_without_sending_body(self):
        for n in (65537, 1000000, 999999999, 99999999999):
            r = self.srv.send_raw(("POST /avoc/set HTTP/1.1\r\nHost: 127.0.0.1:%d\r\nContent-Type: application/json\r\n"
                                   "Content-Length: %d\r\nConnection: close\r\n\r\n" % (self.srv.port, n)).encode())
            self.assertEqual(r.status, 413, n)

    def test_body_exactly_at_cap_is_not_413(self):
        body = b'{"pad":"' + b"A" * (65536 - 10) + b'"}'
        self.assertEqual(len(body), 65536)
        r = self.srv.request("POST", "/avoc/set", body=body)
        self.assertEqual(r.status, 401)

    def test_huge_header_is_431(self):
        r = self.srv.get("/health", headers={"X-Junk": "A" * 40000})
        self.assertEqual(r.status, 431)
        r = self.srv.get("/health", headers=dict(("X-H%d" % i, "B" * 200) for i in range(120)))
        self.assertEqual(r.status, 431)
        self.assertEqual(self.srv.get("/health").status, 200)

    def test_header_just_under_cap_is_ok(self):
        r = self.srv.get("/health", headers={"X-Junk": "A" * 12000})
        self.assertEqual(r.status, 200)

    def test_long_request_target_is_414(self):
        r = self.srv.get("/" + "a" * 3000)
        self.assertEqual(r.status, 414)

    def test_malformed_framing_is_400(self):
        host = "Host: 127.0.0.1:%d\r\n" % self.srv.port
        cases = [
            b"\x00\x01\x02\x03\r\n\r\n",
            b"GET / HTTP/9.9\r\n" + host.encode() + b"\r\n",
            b"GET\r\n" + host.encode() + b"\r\n",
            b"get / HTTP/1.1\r\n" + host.encode() + b"\r\n",
            b"GET http://evil.example/ HTTP/1.1\r\n" + host.encode() + b"\r\n",
            b"GET / HTTP/1.1\r\n" + host.encode() + b"no-colon-header\r\n\r\n",
            b"GET / HTTP/1.1\r\n" + host.encode() + host.encode() + b"\r\n",
            b"GET / HTTP/1.1\r\nHo st: x\r\n\r\n",
            b"POST /avoc/set HTTP/1.1\r\n" + host.encode() + b"Content-Type: application/json\r\nContent-Length: -1\r\n\r\n",
            b"POST /avoc/set HTTP/1.1\r\n" + host.encode() + b"Content-Type: application/json\r\nContent-Length: abc\r\n\r\n",
            b"POST /avoc/set HTTP/1.1\r\n" + host.encode() + b"Content-Type: application/json\r\nContent-Length: 2\r\nContent-Length: 2\r\n\r\n{}",
            b"POST /avoc/set HTTP/1.1\r\n" + host.encode() + b"Content-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n",
            b"POST /avoc/set HTTP/1.1\r\n" + host.encode() + b"Content-Type: application/json\r\nContent-Length: 2\r\n\r\n\xff\xfe",
        ]
        for c in cases:
            r = self.srv.send_raw(c)
            self.assertEqual(r.status, 400, repr(c[:60]))
        self.assertEqual(self.srv.get("/health").status, 200)

    def test_slow_client_is_dropped_and_server_stays_up(self):
        s = socket.create_connection(("127.0.0.1", self.srv.port), timeout=5)
        s.sendall(b"GET /health HTTP/1.1\r\nHost: 127.0.0.1")          # never finishes
        self.assertEqual(self.srv.get("/health").status, 200)           # others are served meanwhile
        t0 = time.time()
        data = recv_all(s, timeout=10)
        s.close()
        self.assertLess(time.time() - t0, 9, "slow client was not dropped")
        self.assertEqual(data, b"")
        self.assertEqual(self.srv.get("/health").status, 200)

    def test_many_idle_connections_do_not_kill_server(self):
        socks = [socket.create_connection(("127.0.0.1", self.srv.port), timeout=5) for _ in range(20)]
        try:
            self.assertEqual(self.srv.get("/health").status, 200)
        finally:
            for s in socks:
                s.close()
        self.assertEqual(self.srv.get("/health").status, 200)


# ------------------------------------------------------------------ 11. Write rate limit

class TestRateLimit(ServerCase):
    RATE = 20           # the product default; asserted below

    @classmethod
    def setUpClass(cls):
        super(TestRateLimit, cls).setUpClass()
        cls.srv.pair()

    def test_burst_over_20_writes_gets_429_and_server_survives(self):
        self.assertEqual(self.srv.get("/health").json()["writeRateLimitPerMin"], 20)
        statuses = []
        last = None
        for _ in range(26):
            last = self.srv.post("/avoc/set", {"method": "SetGameMode", "args": [0, 1]}, token=self.srv.token)
            statuses.append(last.status)
        self.assertEqual(statuses[:20], [200] * 20)
        self.assertEqual(statuses[20:], [429] * 6)
        self.assertIn("retry-after", last.headers)
        self.assertEqual(self.srv.get("/health").status, 200)
        self.assertEqual(self.srv.get("/system/telemetry").status, 200)
        self.assertEqual(self.srv.get("/avoc/status").status, 200)
        # still blocked, and still the global limit across routes
        self.assertEqual(self.srv.post("/system/screensaver", {"mode": "default"}, token=self.srv.token).status, 429)
        # unauthenticated junk does not consume the budget and is still 401
        self.assertEqual(self.srv.post("/avoc/set", {"method": "SetGameMode", "args": [0, 1]}, token="0" * 32).status, 401)


# ------------------------------------------------------------------ 12. Probe sanitisation

class TestProbeSanitization(ServerCase):
    DIRTY = True

    def test_dirty_mock_is_scrubbed(self):
        r = self.srv.get("/probe")
        self.assertEqual(r.status, 200)
        text = r.text()
        for leak in ("10.20.30.40", "aa:bb:cc:dd:ee:ff", "0ABC1DEF234567G", "SN:0ABC"):
            self.assertNotIn(leak, text)
        self.assertRegex(text, r"\[ip\]")
        self.assertRegex(text, r"\[mac\]")
        self.assertRegex(text, r"\[id\]")
        j = r.json()
        self.assertTrue(j["model"]["modelCode"].startswith("QE65S95BATXXC"))      # model codes are kept
        self.assertEqual(j["model"]["firmwareVersion"].split()[0], "T-PTMAKUC-1550.4")

    def test_health_transport_is_scrubbed_too(self):
        self.assertNotIn("10.20.30.40", self.srv.get("/health").text())

    def test_probe_shape_and_blocked_method_is_not_reported(self):
        j = self.srv.get("/probe").json()
        self.assertEqual(j["probeVersion"], 1)
        self.assertEqual(len(j["dbus"]["setterPresent"]), 29)
        self.assertFalse(j["dbus"]["setterPresent"]["SetVrrControl"])
        self.assertNotIn("SetCalibratedValue", self.srv.get("/probe").text())
        self.assertEqual(j["panelHours"]["rawTicks"], 12345)
        self.assertIn(j["verdict"]["level"], ("full", "partial", "minimal"))

    def test_probe_and_status_never_call_a_setter(self):
        self.srv.get("/probe")
        self.srv.get("/avoc/status")
        calls = self.srv.calls()
        self.assertTrue(len(calls) > 0)
        self.assertEqual([c for c in calls if c.startswith("Set")], [])

    def test_probe_contains_no_ip_or_mac_shapes_at_all(self):
        text = self.srv.get("/probe").text()
        self.assertIsNone(re.search(r"\b\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}\b", text))
        self.assertIsNone(re.search(r"\b[0-9a-f]{2}(:[0-9a-f]{2}){5}\b", text, re.I))


# ------------------------------------------------------------------ 13. Web UI

FORBIDDEN_UI = ["tailscale", "get root", "root", "restart tv", "?token=",
                "http://", "https://"]


class TestWebUi(ServerCase):
    def test_gzipped_html_served_cleanly(self):
        r = self.srv.get("/", headers={"Accept-Encoding": "gzip"})
        self.assertEqual(r.status, 200)
        self.assertEqual(r.headers["content-encoding"], "gzip")
        self.assertTrue(r.headers["content-type"].startswith("text/html"))
        html = gzip.decompress(r.body).decode("utf-8")
        self.assertTrue(html.lower().startswith("<!doctype html>"))
        low = html.lower()
        for bad in FORBIDDEN_UI:
            self.assertNotIn(bad, low, "forbidden string in web UI: %r" % bad)

    def test_ui_has_the_required_features(self):
        html = gzip.decompress(self.srv.get("/", headers={"Accept-Encoding": "gzip"}).body).decode("utf-8")
        for needle in ("Pair this phone", "Add another device", "#t=", "Restore previous", "Run compatibility probe",
                       "Copy JSON", "Work ", "Back to normal", "Tidy Smart Hub", "Restore from JSON", "Download backup",
                       "/system/smarthub", "/system/devip", "/system/screensaver", "/avoc/set", "/probe", "X-Bridge-Token"):
            self.assertIn(needle, html, needle)

    def test_backup_download_happens_before_smarthub_write(self):
        html = gzip.decompress(self.srv.get("/", headers={"Accept-Encoding": "gzip"}).body).decode("utf-8")
        i = html.index("function tidy()")
        j = html.index("/system/smarthub", i)
        self.assertLess(html.index("backup()", i), j)
        self.assertLess(html.index("confirm(", i), j)

    def test_plain_html_for_clients_without_gzip(self):
        r = self.srv.get("/", headers={"Accept-Encoding": "identity"})
        self.assertEqual(r.status, 200)
        self.assertNotIn("content-encoding", r.headers)
        self.assertTrue(r.text().lower().startswith("<!doctype html>"))

    def test_security_headers(self):
        r = self.srv.get("/", headers={"Accept-Encoding": "gzip"})
        self.assertIn("frame-ancestors 'none'", r.headers["content-security-policy"])
        self.assertIn("default-src 'none'", r.headers["content-security-policy"])
        self.assertEqual(r.headers["x-frame-options"], "DENY")
        self.assertEqual(r.headers["x-content-type-options"], "nosniff")
        self.assertEqual(r.headers["referrer-policy"], "no-referrer")
        self.assertEqual(self.srv.get("/health").headers["cache-control"], "no-store")

    def test_embedded_bundle_size_and_files(self):
        size = os.path.getsize(os.path.join(WEB_DIR, "index.html.gz"))
        self.assertLess(size, 12 * 1024)
        for name in ("index.html.gz", "manifest.webmanifest", "icon.svg", "apple-touch-icon.png"):
            self.assertTrue(os.path.exists(os.path.join(WEB_DIR, name)), name)
        for name in ("manifest.webmanifest", "icon.svg"):
            with open(os.path.join(WEB_DIR, name), encoding="utf-8") as f:
                low = f.read().lower()
            checks = FORBIDDEN_UI[:5] if name == "icon.svg" else FORBIDDEN_UI
            for bad in checks:
                self.assertNotIn(bad, low, name)


# ------------------------------------------------------------------ shutdown

class TestShutdown(ServerCase):
    @classmethod
    def setUpClass(cls):
        super(TestShutdown, cls).setUpClass()
        cls.srv.pair()

    def test_shutdown_requires_post_and_token_then_stops(self):
        self.assertEqual(self.srv.get("/shutdown").status, 405)
        self.assertEqual(self.srv.post("/shutdown", {}, token="0" * 32).status, 401)
        self.assertEqual(self.srv.post("/shutdown", {}).status, 401)
        self.assertEqual(self.srv.get("/health").status, 200)
        r = self.srv.post("/shutdown", {}, token=self.srv.token)
        self.assertEqual(r.status, 200)
        self.assertEqual(r.json()["status"], "shutting_down")
        self.assertEqual(self.srv.proc.wait(10), 0)


# ------------------------------------------------------------------ pure-function checks (IP ranges etc.)

class TestPureValidators(unittest.TestCase):
    """Client-IP ranges, Host/Origin/Content-Type/devIp/Smart Hub tables, pairing and rate limiter on a fake clock."""

    def test_selftest(self):
        r = subprocess.run(["dotnet", HOST_DLL, "--selftest"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           universal_newlines=True)
        lines = [l for l in r.stdout.splitlines() if l.startswith(("PASS ", "FAIL "))]
        self.assertGreater(len(lines), 100)
        failures = [l for l in lines if l.startswith("FAIL ")]
        self.assertEqual(failures, [])
        self.assertIn("SELFTEST OK", r.stdout)
        self.assertEqual(r.returncode, 0)
        print("selftest checks passed: %d" % len(lines))


# ------------------------------------------------------------------ repo hygiene

class TestRepoHygiene(unittest.TestCase):
    def read(self, *p):
        with open(os.path.join(ROOT, *p), encoding="utf-8") as f:
            return f.read()

    def test_package_id_is_single_source_and_matches_manifest(self):
        cfg = re.search(r'AppId = "([^"]+)"', self.read("src", "Config.cs")).group(1)
        manifest = self.read("src", "tizen-manifest.xml")
        self.assertEqual(cfg, "dev.thepsychdr.panelpilot")
        self.assertIn('package="%s"' % cfg, manifest)
        self.assertIn('appid="%s"' % cfg, manifest)
        self.assertIn("<label>PanelPilot</label>", manifest)
        for root, _, files in os.walk(os.path.join(ROOT, "src")):
            if os.sep + "obj" in root or os.sep + "bin" in root:
                continue
            for fn in files:
                if fn.endswith(".cs") and fn != "Config.cs":
                    self.assertNotIn("dev.thepsychdr", self.read(os.path.relpath(os.path.join(root, fn), ROOT)), fn)

    def test_manifest_asks_only_for_internet(self):
        privs = re.findall(r"<privilege>([^<]+)</privilege>", self.read("src", "tizen-manifest.xml"))
        self.assertEqual(privs, ["http://tizen.org/privilege/internet"])

    def test_no_license_file(self):
        names = [n.lower() for n in os.listdir(ROOT)]
        self.assertFalse([n for n in names if n.startswith(("license", "licence", "copying"))])

    def test_no_root_restart_cors_or_process_spawning_in_source(self):
        bad = ["Process.Start", "/bin/su", "sudo ", "Access-Control-Allow", "reboot", "Restart TV", "get root"]
        for root, _, files in os.walk(os.path.join(ROOT, "src")):
            if os.sep + "obj" in root or os.sep + "bin" in root:
                continue
            for fn in files:
                if fn.endswith((".cs", ".csproj", ".xml")):
                    text = self.read(os.path.relpath(os.path.join(root, fn), ROOT))
                    for b in bad:
                        self.assertNotIn(b.lower(), text.lower().replace("rebootrequired", ""), "%s contains %s" % (fn, b))

    def test_gitignore_blocks_signing_material(self):
        gi = self.read(".gitignore")
        for pat in ("*.p12", "*.tpk", "author-signature.xml", "bin/", "obj/"):
            self.assertIn(pat, gi)


# ------------------------------------------------------------------ must run last: no CORS anywhere

class TestZZNoCorsAnywhere(unittest.TestCase):
    def test_no_access_control_headers_on_any_response_ever_received(self):
        self.assertGreater(len(ALL_RESPONSES), 200, "too few responses recorded; earlier tests did not run")
        offenders = [r.status for r in ALL_RESPONSES if any(h.startswith("access-control-") for h in r.headers)]
        self.assertEqual(offenders, [])
        print("responses inspected for CORS headers: %d" % len(ALL_RESPONSES))


if __name__ == "__main__":
    unittest.main(verbosity=2)
