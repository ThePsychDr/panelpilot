using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;
using System.Text.Json;

namespace PanelPilot.Core
{
    public static class VconfKeys
    {
        public const string AvePower = "memory/ave/powerconsumption";
        public const string PanelDisplayTime = "db/sysman/panel_display_time";
        public const string ShortComps = "db/sp-kpi/qd_off_sensing_cnt";
        public const string ShortCompResult = "db/sysman/off_sensing_result";
        public const string ShortCompTime = "db/sysman/off_sensing_time";
        public const string LongComps = "db/sp-kpi/qd_pixel_refresh_cnt";
        public const string LongCompResult = "db/sysman/el_sensing_result";
        public const string LongCompTime = "db/sysman/el_sensing_time";
        public const string PmicErrors = "db/frc_tcon/pmic_error_count";
        public const string MicomErrors = "db/frc_tcon/micom_error_count";
        public const string ScreensaverCount = "db/window_system/screensaver_running_count";
        public const string AutoProtectionTime = "db/menu/system/auto_protection_time";
        public const string ScreensaverBlocking = "memory/rscm/rscm_screensaver_blocking";
        public const string PowerState = "memory/sysman/power_state";
        public const string DevIp = "db/sdk/develop/ip";
        public const string DevMode = "db/sdk/develop/mode";
        public const string HomeRecommendation = "db/eden/homeRecommendation";
        public const string LauncherList = "db/eden/launcher/list";
    }

    /// <summary>
    /// System-level, no-root features: telemetry, OLED screensaver work mode (with a 10 s watchdog that always
    /// restores the default), dev-mode IP, Smart Hub read/write.
    /// </summary>
    public sealed class SystemService
    {
        readonly IBridgeBackend _b;
        readonly string _dataDir;
        readonly object _lock = new object();
        System.Threading.Timer _timer;
        DateTime? _expiry;
        string _lever;
        int? _startPower;

        public SystemService(IBridgeBackend backend, string dataDir)
        {
            _b = backend;
            _dataDir = dataDir;
        }

        string FlagPath { get { return string.IsNullOrEmpty(_dataDir) ? null : System.IO.Path.Combine(_dataDir, "screensaver_work.flag"); } }

        public void Start()
        {
            RecoverOrphanWorkMode();
            _timer = new System.Threading.Timer(_ => WatchdogTick(), null, TimeSpan.FromSeconds(10), TimeSpan.FromSeconds(10));
        }

        public void Stop()
        {
            try { if (_timer != null) { _timer.Dispose(); _timer = null; } } catch { }
            // OLED safety: always restore the default screensaver when the service goes away.
            RestoreDefault(false);
        }

        void RecoverOrphanWorkMode()
        {
            try
            {
                string flag = FlagPath;
                if (!string.IsNullOrEmpty(flag) && System.IO.File.Exists(flag))
                {
                    _b.VconfSetInt(VconfKeys.AutoProtectionTime, 1);
                    _b.VconfSetInt(VconfKeys.ScreensaverBlocking, 0);
                    System.IO.File.Delete(flag);
                }
            }
            catch { }
        }

        void WatchdogTick()
        {
            bool restore = false;
            lock (_lock)
            {
                if (_expiry.HasValue)
                {
                    if (DateTime.UtcNow >= _expiry.Value) restore = true;
                    else if (_startPower.HasValue && _startPower.Value != 0)
                    {
                        int? cur = _b.VconfGetInt(VconfKeys.PowerState);
                        if (cur.HasValue && cur.Value == 0) restore = true;   // TV went to standby
                    }
                }
            }
            if (restore) RestoreDefault(true);
        }

        public int RestoreDefault(bool force)
        {
            string lever;
            lock (_lock)
            {
                if (!force && !_expiry.HasValue) return 0;
                lever = _lever;
                _expiry = null; _lever = null; _startPower = null;
            }
            int rc;
            if (lever == "rscm_screensaver_blocking")
                rc = _b.VconfSetInt(VconfKeys.ScreensaverBlocking, 0);
            else
            {
                rc = _b.VconfSetInt(VconfKeys.AutoProtectionTime, 1);
                if (rc != 0 && _b.VconfSetInt(VconfKeys.ScreensaverBlocking, 0) == 0) rc = 0;
            }
            try
            {
                string flag = FlagPath;
                if (!string.IsNullOrEmpty(flag) && System.IO.File.Exists(flag)) System.IO.File.Delete(flag);
            }
            catch { }
            return rc;
        }

        int RemainingSec()
        {
            lock (_lock)
            {
                if (!_expiry.HasValue) return 0;
                double rem = (_expiry.Value - DateTime.UtcNow).TotalSeconds;
                return rem <= 0 ? 0 : (int)Math.Ceiling(rem);
            }
        }

        string CurrentMode()
        {
            if (RemainingSec() > 0) return "work";
            int? apt = _b.VconfGetInt(VconfKeys.AutoProtectionTime);
            if (apt.HasValue && apt.Value == 0) return "work";
            int? blk = _b.VconfGetInt(VconfKeys.ScreensaverBlocking);
            if (blk.HasValue && blk.Value != 0) return "work";
            return "default";
        }

        // ---- POST /system/screensaver ----
        public ApiResult HandleScreensaver(JsonElement root)
        {
            string mode = GetString(root, "mode");
            if (mode == null) return ApiResult.Err(400, "missing string field: mode");
            mode = mode.Trim().ToLowerInvariant();

            if (mode == "default")
            {
                int rc = RestoreDefault(true);
                if (rc != 0)
                    return new ApiResult(502, "{\"ok\":false,\"screensaverMode\":" + J.Str(CurrentMode()) +
                        ",\"vconfRet\":" + rc + ",\"error\":\"vconf_set_int failed restoring default\"}");
                return ApiResult.Ok("{\"ok\":true,\"screensaverMode\":\"default\",\"screensaverWorkRemainingSec\":0}");
            }

            if (mode == "work")
            {
                int minutes = 20;
                JsonElement m;
                if (root.TryGetProperty("minutes", out m))
                {
                    int parsed;
                    if (m.ValueKind != JsonValueKind.Number || !m.TryGetInt32(out parsed))
                        return ApiResult.Err(400, "minutes must be an integer");
                    minutes = parsed;
                }
                if (minutes < 1) minutes = 1;
                if (minutes > 60) minutes = 60;

                string lever = "auto_protection_time";
                int rc = _b.VconfSetInt(VconfKeys.AutoProtectionTime, 0);
                if (rc != 0)
                {
                    lever = "rscm_screensaver_blocking";
                    rc = _b.VconfSetInt(VconfKeys.ScreensaverBlocking, 1);
                }
                if (rc != 0)
                    return new ApiResult(502, "{\"ok\":false,\"screensaverMode\":" + J.Str(CurrentMode()) +
                        ",\"vconfRet\":" + rc + ",\"error\":\"vconf_set_int failed enabling work mode\"}");

                int? pwr = _b.VconfGetInt(VconfKeys.PowerState);
                lock (_lock)
                {
                    _lever = lever;
                    _expiry = DateTime.UtcNow.AddMinutes(minutes);
                    _startPower = pwr;
                }
                try
                {
                    string flag = FlagPath;
                    if (!string.IsNullOrEmpty(flag)) System.IO.File.WriteAllText(flag, DateTime.UtcNow.ToString("o"));
                }
                catch { }
                return ApiResult.Ok("{\"ok\":true,\"screensaverMode\":\"work\",\"minutes\":" + minutes +
                    ",\"screensaverWorkRemainingSec\":" + RemainingSec() + ",\"lever\":" + J.Str(lever) + "}");
            }

            return ApiResult.Err(400, "invalid mode (must be default or work)");
        }

        // ---- POST /system/devip ----
        public ApiResult HandleDevIp(JsonElement root)
        {
            string ip = GetString(root, "ip");
            if (ip == null) return ApiResult.Err(400, "missing string field: ip");
            if (!Security.ValidateDevIp(ip))
                return ApiResult.Err(400, "ip must be a private LAN address (10.x, 172.16-31.x, 192.168.x) or 127.0.0.1");

            string previous = _b.VconfGetStr(VconfKeys.DevIp);
            int rc = _b.VconfSetStr(VconfKeys.DevIp, ip);
            string readback = _b.VconfGetStr(VconfKeys.DevIp);
            if (rc != 0 || readback != ip)
                return new ApiResult(502, "{\"ok\":false,\"devIp\":" + J.Str(readback) + ",\"vconfRet\":" + rc +
                    ",\"error\":\"vconf_set_str failed or readback mismatch\"}");
            return ApiResult.Ok("{\"ok\":true,\"devIp\":" + J.Str(readback) + ",\"previousIp\":" + J.Str(previous) +
                ",\"rebootRequired\":true}");
        }

        // ---- /system/smarthub ----
        string SmartHubState()
        {
            return "{\"ok\":true,\"homeRecommendation\":" + J.Str(_b.VconfGetStr(VconfKeys.HomeRecommendation)) +
                   ",\"launcherList\":" + J.Str(_b.VconfGetStr(VconfKeys.LauncherList)) + "}";
        }

        public ApiResult GetSmartHub() { return ApiResult.Ok(SmartHubState()); }

        public ApiResult HandleSmartHub(JsonElement root)
        {
            string hr = null, ll = null;
            JsonElement e;
            if (root.TryGetProperty("homeRecommendation", out e))
            {
                if (e.ValueKind != JsonValueKind.String) return ApiResult.Err(400, "homeRecommendation must be the string true or false");
                hr = e.GetString();
            }
            if (root.TryGetProperty("launcherList", out e))
            {
                if (e.ValueKind != JsonValueKind.String) return ApiResult.Err(400, "launcherList must be a string containing a JSON object");
                ll = e.GetString();
            }
            string problem = Security.ValidateSmartHubWrite(hr, ll);
            if (problem != null) return ApiResult.Err(400, problem);

            if (hr != null)
            {
                int rc = _b.VconfSetStr(VconfKeys.HomeRecommendation, hr);
                string rb = _b.VconfGetStr(VconfKeys.HomeRecommendation);
                if (rc != 0 || rb != hr)
                    return new ApiResult(502, "{\"ok\":false,\"field\":\"homeRecommendation\",\"vconfRet\":" + rc +
                        ",\"error\":\"vconf_set_str failed or readback mismatch\"}");
            }
            if (ll != null)
            {
                int rc = _b.VconfSetStr(VconfKeys.LauncherList, ll);
                string rb = _b.VconfGetStr(VconfKeys.LauncherList);
                if (rc != 0 || rb != ll)
                    return new ApiResult(502, "{\"ok\":false,\"field\":\"launcherList\",\"vconfRet\":" + rc +
                        ",\"error\":\"vconf_set_str failed or readback mismatch\"}");
            }
            return ApiResult.Ok(SmartHubState());
        }

        // ---- GET /system/telemetry ----
        static readonly System.Text.RegularExpressions.Regex IntField = new System.Text.RegularExpressions.Regex(
            "\"([A-Za-z0-9_]+)\"\\s*:\\s*\"?(-?[0-9]+)\"?", System.Text.RegularExpressions.RegexOptions.Compiled);

        public string BuildTelemetryJson()
        {
            var sw = System.Diagnostics.Stopwatch.StartNew();
            SysInfo s = _b.ReadSysInfo() ?? new SysInfo();

            int? aveTemp = null, apl = null;
            string ave = _b.VconfGetStr(VconfKeys.AvePower);
            if (!string.IsNullOrEmpty(ave))
            {
                foreach (System.Text.RegularExpressions.Match m in IntField.Matches(ave))
                {
                    int v;
                    if (!int.TryParse(m.Groups[2].Value, NumberStyles.Integer, CultureInfo.InvariantCulture, out v)) continue;
                    if (m.Groups[1].Value == "TEMP") aveTemp = v;
                    else if (m.Groups[1].Value == "APL") apl = v;
                }
            }

            int? ticks = _b.VconfGetInt(VconfKeys.PanelDisplayTime);
            double? hours = ticks.HasValue ? (double?)Math.Round(ticks.Value / 6.0, 1) : null;
            int? shortComps = _b.VconfGetInt(VconfKeys.ShortComps);
            int? shortRes = _b.VconfGetInt(VconfKeys.ShortCompResult);
            int? shortMin = _b.VconfGetInt(VconfKeys.ShortCompTime);
            int? longComps = _b.VconfGetInt(VconfKeys.LongComps);
            int? longRes = _b.VconfGetInt(VconfKeys.LongCompResult);
            int? longMin = _b.VconfGetInt(VconfKeys.LongCompTime);
            double? longHours = longMin.HasValue ? (double?)Math.Round(longMin.Value / 60.0, 1) : null;

            var sb = new StringBuilder();
            sb.Append("{\"ok\":true");
            sb.Append(",\"socTempC\":").Append(J.Num(s.SocTempC));
            sb.Append(",\"aveTempC\":").Append(J.Num(aveTemp));
            sb.Append(",\"apl\":").Append(J.Num(apl));
            sb.Append(",\"cpuPct\":").Append(s.CpuPct.ToString("F1", CultureInfo.InvariantCulture));
            sb.Append(",\"cpuFreqMhz\":").Append(J.Num(s.CpuFreqMhz));
            sb.Append(",\"gpuPct\":").Append(J.Num(s.GpuPct));
            sb.Append(",\"gpuThrottled\":").Append(s.GpuThrottled ? "true" : "false");
            sb.Append(",\"ramUsedMiB\":").Append(J.Num(s.RamUsedMiB));
            sb.Append(",\"ramTotalMiB\":").Append(J.Num(s.RamTotalMiB));
            sb.Append(",\"ramAvailMiB\":").Append(J.Num(s.RamAvailMiB));
            sb.Append(",\"zramUsedMiB\":").Append(J.Num(s.ZramUsedMiB));
            sb.Append(",\"zramComprMiB\":").Append(J.Num(s.ZramComprMiB));
            sb.Append(",\"zramTotalMiB\":").Append(J.Num(s.ZramTotalMiB));
            sb.Append(",\"storageUsedMb\":").Append(J.Num(s.StorageUsedMb));
            sb.Append(",\"storageTotalMb\":").Append(J.Num(s.StorageTotalMb));
            sb.Append(",\"storageFreeMb\":").Append(J.Num(s.StorageFreeMb));
            sb.Append(",\"panelTicks\":").Append(J.Num(ticks));
            sb.Append(",\"panelHours\":").Append(J.Dbl1(hours));
            sb.Append(",\"panelHoursBasis\":\"ticks/6 (calibrated on S95B)\"");
            sb.Append(",\"shortComps\":").Append(J.Num(shortComps));
            sb.Append(",\"shortCompPass\":").Append(J.Bool(shortRes.HasValue ? (bool?)(shortRes.Value == 0) : null));
            sb.Append(",\"shortCompMinSince\":").Append(J.Num(shortMin));
            sb.Append(",\"longComps\":").Append(J.Num(longComps));
            sb.Append(",\"longCompPass\":").Append(J.Bool(longRes.HasValue ? (bool?)(longRes.Value == 0) : null));
            sb.Append(",\"longCompHoursSince\":").Append(J.Dbl1(longHours));
            sb.Append(",\"pmicErrors\":").Append(J.Num(_b.VconfGetInt(VconfKeys.PmicErrors)));
            sb.Append(",\"micomErrors\":").Append(J.Num(_b.VconfGetInt(VconfKeys.MicomErrors)));
            sb.Append(",\"screensaverCount\":").Append(J.Num(_b.VconfGetInt(VconfKeys.ScreensaverCount)));
            sb.Append(",\"screensaverMode\":").Append(J.Str(CurrentMode()));
            sb.Append(",\"screensaverWorkRemainingSec\":").Append(RemainingSec());
            sb.Append(",\"devIp\":").Append(J.Str(_b.VconfGetStr(VconfKeys.DevIp)));
            sb.Append(",\"devMode\":").Append(J.Num(_b.VconfGetInt(VconfKeys.DevMode)));
            sb.Append(",\"elapsedMs\":").Append(J.Dbl(sw.Elapsed.TotalMilliseconds));
            sb.Append("}");
            return sb.ToString();
        }

        public static string GetString(JsonElement root, string name)
        {
            JsonElement e;
            if (root.ValueKind == JsonValueKind.Object && root.TryGetProperty(name, out e) && e.ValueKind == JsonValueKind.String)
                return e.GetString();
            return null;
        }
    }
}
