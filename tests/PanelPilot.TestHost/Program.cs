using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Threading;
using PanelPilot.Core;

namespace PanelPilot.TestHost
{
    /// <summary>
    /// Starts the real HttpBridgeServer with MockBackend on 127.0.0.1:&lt;ephemeral&gt; and prints "LISTENING &lt;port&gt;".
    /// Test-only knobs live here, never in the product: --rate, --pair-window-sec, --dirty, --call-log.
    /// --selftest runs pure-function checks (client IP ranges etc.) that cannot be driven over loopback.
    /// </summary>
    static class Program
    {
        static int Main(string[] args)
        {
            if (Array.IndexOf(args, "--selftest") >= 0) return SelfTest.Run();

            string dataDir = null, webDir = null, callLog = null;
            int rate = Config.WriteRatePerMin;
            int windowSec = Config.PairWindowMinutes * 60;
            bool dirty = false;
            for (int i = 0; i < args.Length; i++)
            {
                switch (args[i])
                {
                    case "--data-dir": dataDir = args[++i]; break;
                    case "--web-dir": webDir = args[++i]; break;
                    case "--call-log": callLog = args[++i]; break;
                    case "--rate": rate = int.Parse(args[++i]); break;
                    case "--pair-window-sec": windowSec = int.Parse(args[++i]); break;
                    case "--dirty": dirty = true; break;
                }
            }
            if (dataDir == null || webDir == null) { Console.Error.WriteLine("need --data-dir and --web-dir"); return 2; }

            var logLock = new object();
            Action<string> onCall = callLog == null ? (Action<string>)null : m =>
            {
                lock (logLock) File.AppendAllText(callLog, m + "\n");
            };
            var done = new ManualResetEventSlim(false);
            var backend = new MockBackend(dirty, onCall);
            var server = new HttpBridgeServer(new BridgeConfig
            {
                Port = 0,
                Bind = IPAddress.Loopback,
                DataDir = dataDir,
                WebDir = webDir,
                WriteRatePerMin = rate,
                PairWindow = TimeSpan.FromSeconds(windowSec),
                OnShutdown = () => done.Set(),
            }, backend);
            server.Start();
            Console.WriteLine("LISTENING " + server.Port);
            Console.Out.Flush();
            done.Wait();
            return 0;
        }
    }

    static class SelfTest
    {
        static int _fail;

        static void Check(string name, bool ok)
        {
            Console.WriteLine((ok ? "PASS " : "FAIL ") + name);
            if (!ok) _fail++;
        }

        static void Ip(string ip, bool expect)
        {
            Check("clientIp " + ip + " -> " + expect, Security.IsAllowedClientIp(IPAddress.Parse(ip)) == expect);
        }

        public static int Run()
        {
            string cg = "100." + "64.0.1";          // carrier-grade NAT
            foreach (string ok in new[] { "10.0.0.1", "10.255.255.255", "172.16.0.1", "172.31.255.255", "192.168.0.1", "192.168.255.254", "127.0.0.1", "127.5.5.5" })
                Ip(ok, true);
            foreach (string bad in new[] { cg, "100." + "127.255.255", "169.254.1.1", "172.15.255.255", "172.32.0.1", "192.167.1.1", "192.169.0.1", "8.8.8.8", "0.0.0.0", "255.255.255.255", "11.0.0.1", "::1", "fe80::1", "fd00::1", "::ffff:192.168.1.5" })
                Ip(bad, false);
            Check("clientIp null -> False", !Security.IsAllowedClientIp(null));

            foreach (string h in new[] { "127.0.0.1", "127.0.0.1:47812", "192.168.1.50:1", "10.0.0.5:65535" })
                Check("host ok " + h, Security.ValidateHostHeader(h));
            foreach (string h in new[] { null, "", "localhost", "localhost:80", "evil.com", "127.0.0.1.evil.com", "127.0.0.1:0", "127.0.0.1:65536", "127.0.0.1:", "127.0.0.1:abc", "256.1.1.1", "01.1.1.1", "1.1.1", "[::1]", "[::1]:80", "127.0.0.1 ", " 127.0.0.1", "127.0.0.1@evil.com", "127.0.0.1:80:80" })
                Check("host bad " + (h ?? "<null>"), !Security.ValidateHostHeader(h));

            Check("origin absent ok", Security.ValidateOriginHeader(null, "192.168.1.5:47812"));
            Check("origin same ok", Security.ValidateOriginHeader("http://192.168.1.5:47812", "192.168.1.5:47812"));
            Check("origin other host bad", !Security.ValidateOriginHeader("http://192.168.1.99:47812", "192.168.1.5:47812"));
            Check("origin https bad", !Security.ValidateOriginHeader("https://192.168.1.5:47812", "192.168.1.5:47812"));
            Check("origin null bad", !Security.ValidateOriginHeader("null", "192.168.1.5:47812"));
            Check("origin empty bad", !Security.ValidateOriginHeader("", "192.168.1.5:47812"));
            Check("origin port mismatch bad", !Security.ValidateOriginHeader("http://192.168.1.5", "192.168.1.5:47812"));

            foreach (string ct in new[] { "application/json", "application/json; charset=utf-8", "Application/JSON;charset=UTF-8", "application/json ;  charset=\"utf-8\"" })
                Check("content-type ok " + ct, Security.ValidateJsonContentType(ct));
            foreach (string ct in new[] { null, "", "text/plain", "application/x-www-form-urlencoded", "multipart/form-data; boundary=x", "application/jsonx", "application/json; charset=latin1", "text/plain; application/json", "application/json, text/plain" })
                Check("content-type bad " + (ct ?? "<null>"), !Security.ValidateJsonContentType(ct));

            foreach (string ok in new[] { "192.168.1.50", "10.0.0.5", "172.16.0.9", "172.31.1.1", "127.0.0.1" })
                Check("devIp ok " + ok, Security.ValidateDevIp(ok));
            foreach (string bad in new[] { "8.8.8.8", cg, "169.254.1.1", "0.0.0.0", "255.255.255.255", "192.168.001.001", "127.0.0.2", "127.0.0.1;id", "192.168.1.1\r\nX:1", "::1", "", null, " 192.168.1.1", "192.168.1.1 ", "192.168.1", "3232235777", "0xC0A80101", "172.15.0.1", "172.32.0.1", "192.168.1.1/24" })
                Check("devIp bad " + (bad ?? "<null>"), !Security.ValidateDevIp(bad));

            string good = "{\"list\":[{\"id\":\"HDMI1\"}]}";
            Check("smarthub valid", Security.ValidateSmartHubWrite("true", good) == null);
            Check("smarthub hr only", Security.ValidateSmartHubWrite("false", null) == null);
            Check("smarthub empty", Security.ValidateSmartHubWrite(null, null) != null);
            Check("smarthub maybe", Security.ValidateSmartHubWrite("maybe", null) != null);
            Check("smarthub short {}", Security.ValidateSmartHubWrite(null, "{}") != null);
            Check("smarthub no HDMI", Security.ValidateSmartHubWrite(null, "{\"list\":[{\"id\":\"stub1234567\"}]}") != null);
            Check("smarthub array root", Security.ValidateSmartHubWrite(null, "[\"HDMI\",\"HDMI\",\"HDMI\",\"HDMI\"]") != null);
            Check("smarthub broken json", Security.ValidateSmartHubWrite(null, "{\"list\":[{\"id\":\"HDMI1\"}") != null);
            Check("smarthub trailing junk", Security.ValidateSmartHubWrite(null, good + "xx") != null);
            Check("smarthub too long", Security.ValidateSmartHubWrite(null, "{\"HDMI\":\"" + new string('a', 65540) + "\"}") != null);

            Check("fixed-time equal", Security.FixedTimeEquals("abc", "abc"));
            Check("fixed-time differ", !Security.FixedTimeEquals("abc", "abd"));
            Check("fixed-time length", !Security.FixedTimeEquals("abc", "abcd"));
            Check("fixed-time null", !Security.FixedTimeEquals(null, "abc"));

            // allowlist
            Check("setters count 29", SafeSetters.Count == 29);
            SetterSpec sp;
            foreach (string blocked in new[] { "SetCalibratedValue", "setcalibratedvalue", "SetWhiteBalance", "SetAnapeak", "SetPanelTiming", "ResetAll", "SetNvram" })
                Check("setter blocked " + blocked, !SafeSetters.TryGet(blocked, out sp));
            Check("setter allowed SetGameMode", SafeSetters.TryGet("SetGameMode", out sp));

            // rate limiter on a fake clock
            DateTime now = new DateTime(2030, 1, 1, 0, 0, 0, DateTimeKind.Utc);
            var rl = new WriteRateLimiter(20, TimeSpan.FromMinutes(1), () => now);
            int granted = 0;
            for (int i = 0; i < 25; i++) if (rl.TryAcquire()) granted++;
            Check("rate limit grants exactly 20", granted == 20);
            now = now.AddSeconds(61);
            Check("rate limit window slides", rl.TryAcquire());

            // pairing on a fake clock with a temp dir
            string dir = Path.Combine(Path.GetTempPath(), "panelpilot-selftest-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(dir);
            DateTime t0 = new DateTime(2030, 1, 1, 0, 0, 0, DateTimeKind.Utc);
            DateTime clock = t0;
            var pm = new PairingManager(dir, TimeSpan.FromMinutes(10), () => clock);
            Check("pairing open at start", pm.PairingOpen && !pm.IsPaired);
            string tok, err;
            Check("pair ok", pm.TryPair(out tok, out err) == 200 && tok != null && tok.Length == 32);
            Check("token is lowercase hex", System.Text.RegularExpressions.Regex.IsMatch(tok, "^[0-9a-f]{32}$"));
            Check("token persisted", File.ReadAllText(Path.Combine(dir, "token.txt")).Trim() == tok);
            Check("second pair locked", pm.TryPair(out string tok2, out err) == 403 && tok2 == null);
            Check("token validates", pm.ValidateToken(tok));
            Check("wrong token rejected", !pm.ValidateToken(new string('0', 32)) && !pm.ValidateToken("") && !pm.ValidateToken(null));
            var pm2 = new PairingManager(dir, TimeSpan.FromMinutes(10), () => clock);
            Check("pairing survives restart", pm2.IsPaired && pm2.ValidateToken(tok) && pm2.TryPair(out tok2, out err) == 403);
            string dir2 = Path.Combine(dir, "late");
            var pm3 = new PairingManager(dir2, TimeSpan.FromMinutes(10), () => clock);
            clock = t0.AddMinutes(11);
            Check("pairing window expires", !pm3.PairingOpen && pm3.TryPair(out tok2, out err) == 403 && !File.Exists(Path.Combine(dir2, "token.txt")));
            try { Directory.Delete(dir, true); } catch { }

            // sanitizer
            Check("sanitizer ip", !Sanitizer.Clean("host 10.20.30.40 up").Contains("10.20.30.40"));
            Check("sanitizer mac", !Sanitizer.Clean("aa:bb:cc:dd:ee:ff").Contains("aa:bb"));
            Check("sanitizer tagged serial", !Sanitizer.Clean("SN:0ABC1DEF234567G").Contains("0ABC1DEF234567G"));
            Check("sanitizer keeps model code", Sanitizer.Clean("QE65S95BATXXC", true) == "QE65S95BATXXC");

            Console.WriteLine(_fail == 0 ? "SELFTEST OK" : "SELFTEST FAILED " + _fail);
            return _fail == 0 ? 0 : 1;
        }
    }
}
