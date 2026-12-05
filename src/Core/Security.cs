using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace PanelPilot.Core
{
    /// <summary>Pure, stateless request validators. No I/O, no Tizen dependencies.</summary>
    public static class Security
    {
        // ---- Client address -------------------------------------------------------------
        // RFC1918 + 127.0.0.0/8 only. No IPv6, no link-local, no carrier-grade NAT.
        public static bool IsAllowedClientIp(IPAddress ip)
        {
            if (ip == null) return false;
            if (ip.AddressFamily != AddressFamily.InterNetwork) return false;
            byte[] b = ip.GetAddressBytes();
            if (b.Length != 4) return false;
            return b[0] == 127 || IsRfc1918(b);
        }

        static bool IsRfc1918(byte[] b)
        {
            if (b[0] == 10) return true;
            if (b[0] == 172 && b[1] >= 16 && b[1] <= 31) return true;
            if (b[0] == 192 && b[1] == 168) return true;
            return false;
        }

        // ---- Host / Origin (DNS rebinding + CSRF) -----------------------------------------
        static readonly Regex HostRx = new Regex(
            @"^(?<a>\d{1,3})\.(?<b>\d{1,3})\.(?<c>\d{1,3})\.(?<d>\d{1,3})(:(?<p>\d{1,5}))?$",
            RegexOptions.CultureInvariant);

        /// <summary>Host must be a canonical IPv4 literal with an optional :port. Hostnames are rejected.</summary>
        public static bool ValidateHostHeader(string host)
        {
            if (string.IsNullOrEmpty(host) || host.Length > 21) return false;
            Match m = HostRx.Match(host);
            if (!m.Success) return false;
            foreach (string g in new[] { "a", "b", "c", "d" })
            {
                string o = m.Groups[g].Value;
                if (o.Length > 1 && o[0] == '0') return false;   // no leading zeros
                if (int.Parse(o) > 255) return false;
            }
            if (m.Groups["p"].Success)
            {
                string p = m.Groups["p"].Value;
                if (p.Length > 1 && p[0] == '0') return false;
                int port = int.Parse(p);
                if (port < 1 || port > 65535) return false;
            }
            return true;
        }

        /// <summary>No Origin header is fine. If present it must be exactly http://&lt;Host&gt;.</summary>
        public static bool ValidateOriginHeader(string origin, string host)
        {
            if (origin == null) return true;
            if (!ValidateHostHeader(host)) return false;
            return string.Equals(origin, "http://" + host, StringComparison.Ordinal);
        }

        static readonly Regex JsonCtRx = new Regex(
            @"^application/json\s*(;\s*charset\s*=\s*""?utf-8""?\s*)?$",
            RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

        public static bool ValidateJsonContentType(string contentType)
        {
            if (string.IsNullOrEmpty(contentType) || contentType.Length > 100) return false;
            return JsonCtRx.IsMatch(contentType.Trim());
        }

        // ---- Developer-mode IP ----------------------------------------------------------
        public static bool ValidateDevIp(string raw)
        {
            if (string.IsNullOrEmpty(raw) || raw.Length > 15) return false;
            IPAddress ip;
            if (!IPAddress.TryParse(raw, out ip)) return false;
            if (ip.AddressFamily != AddressFamily.InterNetwork) return false;
            if (!string.Equals(ip.ToString(), raw, StringComparison.Ordinal)) return false;   // canonical round-trip
            byte[] b = ip.GetAddressBytes();
            if (b[0] == 127) return b[1] == 0 && b[2] == 0 && b[3] == 1;                       // 127.0.0.1 only
            return IsRfc1918(b);
        }

        // ---- Smart Hub writes -----------------------------------------------------------
        /// <summary>Returns null when the write is acceptable, otherwise a short error message.</summary>
        public static string ValidateSmartHubWrite(string homeRec, string launcherList)
        {
            if (homeRec == null && launcherList == null)
                return "need homeRecommendation and/or launcherList";
            if (homeRec != null && homeRec != "true" && homeRec != "false")
                return "homeRecommendation must be the string true or false";
            if (launcherList != null)
            {
                const string bad = "launcherList rejected by safety guard (JSON object, 20-65536 chars, must contain HDMI)";
                if (launcherList.Length < 20 || launcherList.Length > 65536) return bad;
                if (launcherList.IndexOf("HDMI", StringComparison.Ordinal) < 0) return bad;
                try
                {
                    using (JsonDocument d = JsonDocument.Parse(launcherList))
                    {
                        if (d.RootElement.ValueKind != JsonValueKind.Object) return bad;
                    }
                }
                catch (JsonException) { return bad; }
            }
            return null;
        }

        // ---- Constant-time compare ---------------------------------------------------------
        public static bool FixedTimeEquals(string a, string b)
        {
            if (a == null || b == null) return false;
            byte[] x = Encoding.UTF8.GetBytes(a);
            byte[] y = Encoding.UTF8.GetBytes(b);
#if NET8_0_OR_GREATER
            return CryptographicOperations.FixedTimeEquals(x, y);
#else
            if (x.Length != y.Length) return false;
            int diff = 0;
            for (int i = 0; i < x.Length; i++) diff |= x[i] ^ y[i];
            return diff == 0;
#endif
        }
    }

    /// <summary>Strips addresses and identifiers from anything the probe reports.</summary>
    public static class Sanitizer
    {
        static readonly Regex Ipv4 = new Regex(@"(?<![0-9])(?:[0-9]{1,3}\.){3}[0-9]{1,3}(?![0-9])", RegexOptions.CultureInvariant);
        static readonly Regex Mac = new Regex(@"(?<![0-9A-Fa-f])[0-9A-Fa-f]{2}(?:[:\-][0-9A-Fa-f]{2}){5}(?![0-9A-Fa-f])", RegexOptions.CultureInvariant);
        static readonly Regex Tagged = new Regex(@"(?i)\b(serial(?:\s*(?:no|number|num))?|s/n|sn|duid|uuid|imei|wifi[_ ]?mac|mac)\b\s*[:=]?\s*[A-Za-z0-9\-_.]{4,}", RegexOptions.CultureInvariant);
        static readonly Regex SerialLike = new Regex(@"(?<![A-Za-z0-9])(?=[A-Z0-9]*[0-9])(?=[A-Z0-9]*[A-Z])[A-Z0-9]{11,20}(?![A-Za-z0-9])", RegexOptions.CultureInvariant);

        /// <summary>
        /// Always strips IPv4, MAC and tagged serial/DUID values. Bare serial-looking tokens are stripped
        /// everywhere except model/firmware fields (keepModelCodes), whose public codes look the same.
        /// </summary>
        public static string Clean(string s, bool keepModelCodes = false)
        {
            if (string.IsNullOrEmpty(s)) return s;
            if (s.Length > 200) s = s.Substring(0, 200);
            s = Mac.Replace(s, "[mac]");
            s = Tagged.Replace(s, "[id]");
            s = Ipv4.Replace(s, "[ip]");
            if (!keepModelCodes) s = SerialLike.Replace(s, "[id]");
            return s;
        }
    }

    /// <summary>
    /// Trust-on-first-use pairing. Headless service: the first browser to POST /pair within the window
    /// receives a random 128-bit token (token.txt). After that /pair is locked forever (until the app is reinstalled).
    /// </summary>
    public sealed class PairingManager
    {
        readonly object _lock = new object();
        readonly string _path;
        readonly TimeSpan _window;
        readonly Func<DateTime> _now;
        readonly DateTime _start;
        string _token;

        public PairingManager(string dataDir, TimeSpan window, Func<DateTime> utcNow = null)
        {
            _now = utcNow ?? (() => DateTime.UtcNow);
            _start = _now();
            _window = window;
            _path = Path.Combine(dataDir, "token.txt");
            try
            {
                if (File.Exists(_path))
                {
                    string t = File.ReadAllText(_path).Trim();
                    if (t.Length > 0 && t.Length <= 128) _token = t;
                }
            }
            catch { }
        }

        public bool IsPaired { get { lock (_lock) return _token != null; } }

        public bool PairingOpen
        {
            get { lock (_lock) return _token == null && (_now() - _start) < _window; }
        }

        /// <summary>200 ok (token set), 403 locked/closed, 500 could not persist.</summary>
        public int TryPair(out string token, out string error)
        {
            token = null; error = null;
            lock (_lock)
            {
                if (_token != null) { error = "already paired"; return 403; }
                if ((_now() - _start) >= _window) { error = "pairing window closed"; return 403; }
                byte[] raw = new byte[16];
                using (RandomNumberGenerator rng = RandomNumberGenerator.Create()) rng.GetBytes(raw);
                var sb = new StringBuilder(32);
                foreach (byte b in raw) sb.Append(b.ToString("x2"));
                string t = sb.ToString();
                try
                {
                    string dir = Path.GetDirectoryName(_path);
                    if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                    File.WriteAllText(_path, t);
                }
                catch { error = "could not save token"; return 500; }
                _token = t;
                token = t;
                return 200;
            }
        }

        public bool ValidateToken(string supplied)
        {
            string t;
            lock (_lock) t = _token;
            if (t == null || string.IsNullOrEmpty(supplied)) return false;
            return Security.FixedTimeEquals(t, supplied);
        }
    }

    /// <summary>Sliding-window global write limiter.</summary>
    public sealed class WriteRateLimiter
    {
        readonly object _lock = new object();
        readonly Queue<DateTime> _hits = new Queue<DateTime>();
        readonly int _max;
        readonly TimeSpan _window;
        readonly Func<DateTime> _now;

        public WriteRateLimiter(int maxPerWindow, TimeSpan window, Func<DateTime> utcNow = null)
        {
            _max = maxPerWindow; _window = window; _now = utcNow ?? (() => DateTime.UtcNow);
        }

        public int Max { get { return _max; } }

        public bool TryAcquire()
        {
            lock (_lock)
            {
                DateTime now = _now();
                while (_hits.Count > 0 && now - _hits.Peek() >= _window) _hits.Dequeue();
                if (_hits.Count >= _max) return false;
                _hits.Enqueue(now);
                return true;
            }
        }
    }
}
