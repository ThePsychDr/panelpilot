using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace PanelPilot.Core
{
    public sealed class BridgeConfig
    {
        public int Port = Config.DefaultPort;               // 0 = ephemeral (tests)
        public IPAddress Bind = IPAddress.Any;
        public string DataDir;                              // token.txt, screensaver flag
        public string WebDir;                               // index.html.gz, manifest, icons
        public int WriteRatePerMin = Config.WriteRatePerMin;
        public TimeSpan PairWindow = TimeSpan.FromMinutes(Config.PairWindowMinutes);
        public Action OnShutdown;
    }

    /// <summary>
    /// Small hand-rolled HTTP/1.1 server (one request per connection). Check order for every request:
    /// client IP -> framing/size caps -> Host -> Origin -> route (404/405) -> POST JSON content type (415)
    /// -> pairing token (401) -> write rate limit (429) -> handler.
    /// </summary>
    public sealed class HttpBridgeServer
    {
        const int MaxConcurrent = 32;

        sealed class Request
        {
            public string Method, Target, Path, Query, Body = "";
            public Dictionary<string, string> Headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            public string Header(string n) { string v; return Headers.TryGetValue(n, out v) ? v : null; }
        }

        sealed class Response
        {
            public int Status = 200;
            public string ContentType = "application/json; charset=utf-8";
            public byte[] Body = new byte[0];
            public Dictionary<string, string> Headers = new Dictionary<string, string>();
            public Action After;
        }

        sealed class Route
        {
            public string[] Methods;
            public bool IsWrite;      // requires token on POST
            public Func<Request, Response> Handler;
        }

        sealed class StaticFile
        {
            public string File, ContentType;
            public bool Gzipped;
            public int MaxAge;
        }

        readonly BridgeConfig _cfg;
        readonly IBridgeBackend _backend;
        readonly AvocService _avoc;
        readonly SystemService _system;
        readonly PairingManager _pairing;
        readonly WriteRateLimiter _limiter;
        readonly SemaphoreSlim _slots = new SemaphoreSlim(MaxConcurrent);
        readonly Dictionary<string, Route> _routes = new Dictionary<string, Route>(StringComparer.Ordinal);
        // Whitelist: URL path -> fixed file name. No part of the request path ever reaches the filesystem.
        readonly Dictionary<string, StaticFile> _static = new Dictionary<string, StaticFile>(StringComparer.Ordinal)
        {
            { "/", new StaticFile { File = "index.html.gz", ContentType = "text/html; charset=utf-8", Gzipped = true, MaxAge = 0 } },
            { "/manifest.webmanifest", new StaticFile { File = "manifest.webmanifest", ContentType = "application/manifest+json", MaxAge = 3600 } },
            { "/icon.svg", new StaticFile { File = "icon.svg", ContentType = "image/svg+xml", MaxAge = 3600 } },
            { "/apple-touch-icon.png", new StaticFile { File = "apple-touch-icon.png", ContentType = "image/png", MaxAge = 3600 } },
        };
        readonly DateTime _startedUtc = DateTime.UtcNow;
        TcpListener _listener;
        volatile bool _running;

        public int Port { get; private set; }
        public PairingManager Pairing { get { return _pairing; } }

        public HttpBridgeServer(BridgeConfig cfg, IBridgeBackend backend)
        {
            _cfg = cfg;
            _backend = backend;
            _avoc = new AvocService(backend);
            _system = new SystemService(backend, cfg.DataDir);
            _pairing = new PairingManager(cfg.DataDir, cfg.PairWindow);
            _limiter = new WriteRateLimiter(cfg.WriteRatePerMin, TimeSpan.FromMinutes(1));

            foreach (string p in _static.Keys) AddRoute(p, new[] { "GET" }, false, ServeStatic);
            AddRoute("/health", new[] { "GET" }, false, r => Json(200, BuildHealth()));
            AddRoute("/avoc/status", new[] { "GET" }, false, r => Json(200, _avoc.BuildStatusJson(Query(r.Query, "source"))));
            AddRoute("/system/telemetry", new[] { "GET" }, false, r => Json(200, _system.BuildTelemetryJson()));
            AddRoute("/probe", new[] { "GET" }, false, r => Json(200, Probe.Build(_backend, _startedUtc, _pairing.IsPaired)));
            AddRoute("/system/smarthub", new[] { "GET", "POST" }, true, r =>
                r.Method == "GET" ? Api(_system.GetSmartHub()) : WithJson(r, _system.HandleSmartHub));
            AddRoute("/pair", new[] { "POST" }, false, HandlePair);
            AddRoute("/avoc/set", new[] { "POST" }, true, r => WithJson(r, _avoc.HandleSet));
            AddRoute("/system/screensaver", new[] { "POST" }, true, r => WithJson(r, _system.HandleScreensaver));
            AddRoute("/system/devip", new[] { "POST" }, true, r => WithJson(r, _system.HandleDevIp));
            AddRoute("/shutdown", new[] { "POST" }, true, HandleShutdown);
        }

        void AddRoute(string path, string[] methods, bool write, Func<Request, Response> h)
        {
            _routes[path] = new Route { Methods = methods, IsWrite = write, Handler = h };
        }

        // ---- lifecycle ----

        public void Start()
        {
            if (!string.IsNullOrEmpty(_cfg.DataDir)) Directory.CreateDirectory(_cfg.DataDir);
            _system.Start();
            _listener = new TcpListener(_cfg.Bind, _cfg.Port);
            _listener.Start();
            Port = ((IPEndPoint)_listener.LocalEndpoint).Port;
            _running = true;
            var t = new Thread(AcceptLoop) { IsBackground = true, Name = "panelpilot-accept" };
            t.Start();
        }

        public void Stop()
        {
            _running = false;
            try { _system.Stop(); } catch { }
            try { if (_listener != null) _listener.Stop(); } catch { }
        }

        void AcceptLoop()
        {
            while (_running)
            {
                TcpClient c;
                try { c = _listener.AcceptTcpClient(); }
                catch { if (!_running) break; continue; }
                if (!_slots.Wait(0)) { try { c.Close(); } catch { } continue; }
                Task.Run(() =>
                {
                    try { Handle(c); } catch { }
                    finally { _slots.Release(); try { c.Close(); } catch { } }
                });
            }
        }

        // ---- connection handling ----

        void Handle(TcpClient client)
        {
            client.ReceiveTimeout = 5000;
            client.SendTimeout = 5000;
            client.NoDelay = true;
            IPAddress remote = (client.Client.RemoteEndPoint as IPEndPoint)?.Address;
            NetworkStream stream = client.GetStream();

            if (!Security.IsAllowedClientIp(remote))
            {
                Write(stream, JsonErr(403, "non-private client IP"));
                Finish(client, stream);
                return;
            }

            Request req;
            string err;
            int bad = ReadRequest(stream, out req, out err);
            if (bad == -1) return;                       // silent drop (timeout / empty connection)
            if (bad != 0)
            {
                Write(stream, JsonErr(bad, err));
                Finish(client, stream);
                return;
            }

            Response resp;
            try { resp = Dispatch(req); }
            catch { resp = JsonErr(500, "internal error"); }
            Write(stream, resp);
            Finish(client, stream);
            if (resp.After != null) resp.After();
        }

        // Half-close and briefly drain so an early error reply is not lost to a TCP reset.
        static void Finish(TcpClient client, NetworkStream stream)
        {
            try
            {
                client.Client.Shutdown(SocketShutdown.Send);
                client.ReceiveTimeout = 300;
                var buf = new byte[4096];
                long total = 0;
                var sw = System.Diagnostics.Stopwatch.StartNew();
                while (total < 1024 * 1024 && sw.ElapsedMilliseconds < 1000)
                {
                    int n = stream.Read(buf, 0, buf.Length);
                    if (n <= 0) break;
                    total += n;
                }
            }
            catch { }
        }

        // Returns 0 ok, -1 drop silently, otherwise the HTTP status to send.
        static int ReadRequest(NetworkStream s, out Request req, out string err)
        {
            req = null; err = null;
            var ms = new MemoryStream();
            var chunk = new byte[4096];
            int headerEnd = -1, scanFrom = 0;
            while (headerEnd < 0)
            {
                int n;
                try { n = s.Read(chunk, 0, chunk.Length); } catch { return -1; }
                if (n <= 0) { if (ms.Length == 0) return -1; err = "incomplete request"; return 400; }
                ms.Write(chunk, 0, n);
                byte[] a = ms.GetBuffer();
                int len = (int)ms.Length;
                for (int i = Math.Max(0, scanFrom - 3); i + 3 < len; i++)
                {
                    if (a[i] == 13 && a[i + 1] == 10 && a[i + 2] == 13 && a[i + 3] == 10) { headerEnd = i + 4; break; }
                }
                scanFrom = len;
                if (headerEnd < 0 && len > Config.MaxHeaderBytes) { err = "request headers too large"; return 431; }
            }
            if (headerEnd > Config.MaxHeaderBytes) { err = "request headers too large"; return 431; }

            byte[] all = ms.ToArray();
            string head = Encoding.GetEncoding("ISO-8859-1").GetString(all, 0, headerEnd - 4);
            if (head.IndexOf('\0') >= 0) { err = "malformed request"; return 400; }
            string[] lines = head.Split(new[] { "\r\n" }, StringSplitOptions.None);
            foreach (string ln in lines)
                if (ln.IndexOf('\r') >= 0 || ln.IndexOf('\n') >= 0) { err = "malformed request"; return 400; }

            string[] rl = lines[0].Split(' ');
            if (rl.Length != 3) { err = "malformed request line"; return 400; }
            if (rl[2] != "HTTP/1.1" && rl[2] != "HTTP/1.0") { err = "unsupported HTTP version"; return 400; }
            foreach (char ch in rl[0]) if (ch < 'A' || ch > 'Z') { err = "malformed method"; return 400; }
            if (rl[0].Length == 0 || rl[0].Length > 16) { err = "malformed method"; return 400; }
            if (rl[1].Length == 0 || rl[1][0] != '/') { err = "bad request target"; return 400; }
            if (rl[1].Length > 2048) { err = "request target too long"; return 414; }

            var r = new Request { Method = rl[0], Target = rl[1] };
            int q = r.Target.IndexOf('?');
            r.Path = q >= 0 ? r.Target.Substring(0, q) : r.Target;
            r.Query = q >= 0 ? r.Target.Substring(q + 1) : "";

            for (int i = 1; i < lines.Length; i++)
            {
                string ln = lines[i];
                int colon = ln.IndexOf(':');
                if (colon <= 0) { err = "malformed header"; return 400; }
                string name = ln.Substring(0, colon);
                foreach (char ch in name)
                    if (ch <= ' ' || ch >= 127 || ch == ':' || ch == '(' || ch == ')' || ch == '@' || ch == ',' || ch == ';' || ch == '"')
                    { err = "malformed header name"; return 400; }
                if (r.Headers.ContainsKey(name)) { err = "duplicate header"; return 400; }
                r.Headers[name] = ln.Substring(colon + 1).Trim();
            }
            if (r.Headers.ContainsKey("transfer-encoding")) { err = "transfer-encoding not supported"; return 400; }

            int contentLen = 0;
            string cl = r.Header("content-length");
            if (cl != null)
            {
                if (cl.Length == 0 || cl.Length > 9) { err = "bad content-length"; return cl.Length > 9 ? 413 : 400; }
                foreach (char ch in cl) if (ch < '0' || ch > '9') { err = "bad content-length"; return 400; }
                contentLen = int.Parse(cl);
                if (contentLen > Config.MaxBodyBytes) { err = "payload too large (64 KB max)"; return 413; }
            }

            if (contentLen > 0)
            {
                int have = all.Length - headerEnd;
                var body = new MemoryStream();
                body.Write(all, headerEnd, Math.Min(have, contentLen));
                while (body.Length < contentLen)
                {
                    int n;
                    try { n = s.Read(chunk, 0, (int)Math.Min(chunk.Length, contentLen - body.Length)); } catch { return -1; }
                    if (n <= 0) { err = "incomplete body"; return 400; }
                    body.Write(chunk, 0, n);
                }
                try { r.Body = new UTF8Encoding(false, true).GetString(body.ToArray()); }
                catch { err = "body is not valid UTF-8"; return 400; }
            }
            req = r;
            return 0;
        }

        // ---- dispatch ----

        Response Dispatch(Request r)
        {
            string host = r.Header("host");
            if (!Security.ValidateHostHeader(host)) return JsonErr(403, "bad Host header");
            string origin = r.Header("origin");
            if (!Security.ValidateOriginHeader(origin, host)) return JsonErr(403, "cross-origin request refused");

            Route route;
            if (!_routes.TryGetValue(r.Path, out route)) return JsonErr(404, "not found");
            if (Array.IndexOf(route.Methods, r.Method) < 0)
            {
                Response m = JsonErr(405, "method not allowed");
                m.Headers["Allow"] = string.Join(", ", route.Methods);
                return m;
            }

            if (r.Method == "POST")
            {
                if (!Security.ValidateJsonContentType(r.Header("content-type")))
                    return JsonErr(415, "Content-Type must be application/json");
                if (route.IsWrite)
                {
                    if (!_pairing.ValidateToken(r.Header("x-bridge-token")))
                        return JsonErr(401, _pairing.IsPaired ? "invalid or missing X-Bridge-Token" : "not paired: open the dashboard and tap Pair this phone");
                    if (!_limiter.TryAcquire())
                    {
                        Response t = JsonErr(429, "too many writes (20 per minute)");
                        t.Headers["Retry-After"] = "10";
                        return t;
                    }
                }
            }
            return route.Handler(r);
        }

        Response WithJson(Request r, Func<JsonElement, ApiResult> handler)
        {
            if (string.IsNullOrWhiteSpace(r.Body)) return JsonErr(400, "empty body");
            try
            {
                using (JsonDocument d = JsonDocument.Parse(r.Body))
                {
                    if (d.RootElement.ValueKind != JsonValueKind.Object) return JsonErr(400, "body must be a JSON object");
                    return Api(handler(d.RootElement));
                }
            }
            catch (JsonException) { return JsonErr(400, "body is not valid JSON"); }
        }

        Response HandlePair(Request r)
        {
            string token, error;
            int rc = _pairing.TryPair(out token, out error);
            if (rc == 200) return Json(200, "{\"ok\":true,\"token\":" + J.Str(token) + "}");
            return JsonErr(rc, error);
        }

        Response HandleShutdown(Request r)
        {
            Response resp = Json(200, "{\"ok\":true,\"status\":\"shutting_down\"}");
            resp.After = () => Task.Run(() =>
            {
                Thread.Sleep(150);
                Stop();
                if (_cfg.OnShutdown != null) _cfg.OnShutdown();
            });
            return resp;
        }

        string BuildHealth()
        {
            string busErr;
            bool busOk = false;
            try { busOk = _backend.EnsureBus(out busErr); } catch { }
            var sb = new StringBuilder();
            sb.Append("{\"ok\":").Append(busOk ? "true" : "false");
            sb.Append(",\"app\":").Append(J.Str(Config.AppId));
            sb.Append(",\"version\":").Append(J.Str(Config.Version));
            sb.Append(",\"transport\":").Append(J.Str(Sanitizer.Clean(_backend.Transport)));
            sb.Append(",\"paired\":").Append(_pairing.IsPaired ? "true" : "false");
            sb.Append(",\"pairingOpen\":").Append(_pairing.PairingOpen ? "true" : "false");
            sb.Append(",\"writesAllowed\":true");
            sb.Append(",\"allowlistedSetters\":").Append(SafeSetters.Count);
            sb.Append(",\"writeRateLimitPerMin\":").Append(_limiter.Max);
            sb.Append(",\"uptimeSec\":").Append(J.Dbl((DateTime.UtcNow - _startedUtc).TotalSeconds));
            sb.Append("}");
            return sb.ToString();
        }

        Response ServeStatic(Request r)
        {
            StaticFile f = _static[r.Path];       // r.Path is an exact whitelist key
            byte[] data;
            try
            {
                string full = Path.Combine(_cfg.WebDir ?? "", f.File);
                if (string.IsNullOrEmpty(_cfg.WebDir) || !File.Exists(full)) return JsonErr(404, "web UI not installed");
                data = File.ReadAllBytes(full);
            }
            catch { return JsonErr(404, "web UI not installed"); }

            var resp = new Response { ContentType = f.ContentType };
            string ae = r.Header("accept-encoding") ?? "";
            if (f.Gzipped)
            {
                if (ae.IndexOf("gzip", StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    resp.Headers["Content-Encoding"] = "gzip";
                }
                else
                {
                    using (var inp = new GZipStream(new MemoryStream(data), CompressionMode.Decompress))
                    using (var outp = new MemoryStream())
                    {
                        inp.CopyTo(outp);
                        data = outp.ToArray();
                    }
                }
                resp.Headers["Vary"] = "Accept-Encoding";
                resp.Headers["Content-Security-Policy"] =
                    "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data:; " +
                    "connect-src 'self'; manifest-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
                resp.Headers["X-Frame-Options"] = "DENY";
            }
            resp.Body = data;
            resp.Headers["Cache-Control"] = f.MaxAge > 0 ? "public, max-age=" + f.MaxAge : "no-cache";
            return resp;
        }

        // ---- helpers ----

        static Response Json(int status, string json)
        {
            var r = new Response { Status = status, Body = Encoding.UTF8.GetBytes(json) };
            r.Headers["Cache-Control"] = "no-store";
            return r;
        }

        static Response Api(ApiResult a) { return Json(a.Status, a.Json); }
        static Response JsonErr(int status, string msg) { return Json(status, ApiResult.Err(status, msg).Json); }

        static string Query(string query, string key)
        {
            if (string.IsNullOrEmpty(query)) return null;
            foreach (string pair in query.Split('&'))
            {
                int eq = pair.IndexOf('=');
                if (eq > 0 && pair.Substring(0, eq).Equals(key, StringComparison.OrdinalIgnoreCase))
                {
                    try { return Uri.UnescapeDataString(pair.Substring(eq + 1)); } catch { return null; }
                }
            }
            return null;
        }

        static string Reason(int code)
        {
            switch (code)
            {
                case 200: return "OK";
                case 400: return "Bad Request";
                case 401: return "Unauthorized";
                case 403: return "Forbidden";
                case 404: return "Not Found";
                case 405: return "Method Not Allowed";
                case 413: return "Payload Too Large";
                case 414: return "URI Too Long";
                case 415: return "Unsupported Media Type";
                case 429: return "Too Many Requests";
                case 431: return "Request Header Fields Too Large";
                case 500: return "Internal Server Error";
                case 502: return "Bad Gateway";
                default: return "Error";
            }
        }

        static void Write(Stream s, Response r)
        {
            var sb = new StringBuilder();
            sb.Append("HTTP/1.1 ").Append(r.Status).Append(' ').Append(Reason(r.Status)).Append("\r\n");
            sb.Append("Content-Type: ").Append(r.ContentType).Append("\r\n");
            sb.Append("Content-Length: ").Append(r.Body.Length).Append("\r\n");
            sb.Append("Connection: close\r\n");
            sb.Append("X-Content-Type-Options: nosniff\r\n");
            sb.Append("Referrer-Policy: no-referrer\r\n");
            sb.Append("Cross-Origin-Resource-Policy: same-origin\r\n");
            foreach (var kv in r.Headers) sb.Append(kv.Key).Append(": ").Append(kv.Value).Append("\r\n");
            sb.Append("\r\n");
            byte[] head = Encoding.ASCII.GetBytes(sb.ToString());
            try
            {
                s.Write(head, 0, head.Length);
                if (r.Body.Length > 0) s.Write(r.Body, 0, r.Body.Length);
                s.Flush();
            }
            catch { }
        }
    }
}
