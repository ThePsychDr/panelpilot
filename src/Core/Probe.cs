using System;
using System.Collections.Generic;
using System.Text;

namespace PanelPilot.Core
{
    /// <summary>
    /// GET /probe: read-only compatibility report for other Samsung models. Calls no setters, reads only,
    /// and scrubs IPv4 / MAC / serial-looking values from every string before returning.
    /// </summary>
    public static class Probe
    {
        static readonly string[] IntKeys =
        {
            VconfKeys.PanelDisplayTime, VconfKeys.ShortComps, VconfKeys.ShortCompResult, VconfKeys.ShortCompTime,
            VconfKeys.LongComps, VconfKeys.LongCompResult, VconfKeys.LongCompTime, VconfKeys.PmicErrors,
            VconfKeys.MicomErrors, VconfKeys.ScreensaverCount, VconfKeys.AutoProtectionTime,
            VconfKeys.ScreensaverBlocking, VconfKeys.PowerState, VconfKeys.DevMode,
        };
        static readonly string[] StrKeys =
        {
            VconfKeys.AvePower, VconfKeys.DevIp, VconfKeys.HomeRecommendation, VconfKeys.LauncherList,
        };

        static string S(string s) { return J.Str(Sanitizer.Clean(s)); }
        static string SM(string s) { return J.Str(Sanitizer.Clean(s, true)); }

        public static string Build(IBridgeBackend b, DateTime startedUtc, bool paired)
        {
            string busErr;
            bool bus = false;
            try { bus = b.EnsureBus(out busErr); } catch { }

            PlatformInfo p = null;
            try { p = b.ReadPlatformInfo(); } catch { }
            p = p ?? new PlatformInfo();

            ICollection<string> methods = null;
            try { methods = b.IntrospectAvocMethods(); } catch { }

            var sb = new StringBuilder();
            sb.Append("{\"probeVersion\":1");
            sb.Append(",\"app\":").Append(J.Str(Config.AppId));
            sb.Append(",\"appVersion\":").Append(J.Str(Config.Version));

            sb.Append(",\"platform\":{\"tizenVersion\":").Append(S(p.TizenVersion));
            sb.Append(",\"profile\":").Append(S(p.Profile));
            sb.Append(",\"buildApiTarget\":").Append(S(p.BuildApiTarget));
            sb.Append(",\"kernel\":").Append(S(p.Kernel)).Append("}");

            sb.Append(",\"model\":{\"modelCode\":").Append(SM(p.ModelCode));
            sb.Append(",\"firmwareVersion\":").Append(SM(p.FirmwareVersion)).Append("}");

            // D-Bus
            sb.Append(",\"dbus\":{\"connected\":").Append(bus ? "true" : "false");
            sb.Append(",\"transport\":").Append(S(b.Transport));
            sb.Append(",\"avocIntrospectOk\":").Append(methods != null ? "true" : "false");
            sb.Append(",\"setterPresent\":{");
            bool first = true;
            int settersPresent = 0;
            foreach (string name in SafeSetters.Names)
            {
                bool present = methods != null && methods.Contains(name);
                if (present) settersPresent++;
                if (!first) sb.Append(',');
                first = false;
                sb.Append(J.Str(name)).Append(":").Append(methods == null ? "null" : (present ? "true" : "false"));
            }
            sb.Append("}}");

            // vconf
            sb.Append(",\"libvconf\":{\"keys\":{");
            first = true;
            int keysOk = 0, keysTotal = 0;
            Action<string, bool> probeKey = (key, isStr) =>
            {
                string st = "unavailable";
                try { st = b.VconfKeyState(key, isStr); } catch { }
                if (st == "ok") keysOk++;
                keysTotal++;
                if (!first) sb.Append(',');
                first = false;
                sb.Append(J.Str(key)).Append(":").Append(J.Str(st == "ok" ? "ok" : "unavailable"));
            };
            foreach (string k in IntKeys) probeKey(k, false);
            foreach (string k in StrKeys) probeKey(k, true);
            sb.Append("}}");

            // sysfs
            SysInfo s = null;
            try { s = b.ReadSysInfo(); } catch { }
            s = s ?? new SysInfo();
            sb.Append(",\"sysfs\":{\"thermalZonesFound\":[");
            for (int i = 0; i < p.ThermalZones.Count; i++)
            {
                if (i > 0) sb.Append(',');
                sb.Append(S(p.ThermalZones[i]));
            }
            sb.Append("],\"thermalChosen\":").Append(S(s.ThermalPath));
            sb.Append(",\"socTempReadable\":").Append(s.SocTempC.HasValue ? "true" : "false");
            sb.Append(",\"gpuNode\":").Append(J.Bool(p.GpuNodePresent));
            sb.Append(",\"zram\":").Append(J.Bool(p.ZramPresent));
            sb.Append(",\"storageVolume\":").Append(S(s.StorageVolume)).Append("}");

            // panel hours
            int? ticks = null; try { ticks = b.VconfGetInt(VconfKeys.PanelDisplayTime); } catch { }
            sb.Append(",\"panelHours\":{\"rawTicks\":").Append(J.Num(ticks));
            sb.Append(",\"hoursAssuming6PerHour\":").Append(J.Dbl1(ticks.HasValue ? (double?)Math.Round(ticks.Value / 6.0, 1) : null)).Append("}");

            // smart hub (lengths only, never contents)
            string hr = null, ll = null;
            try { hr = b.VconfGetStr(VconfKeys.HomeRecommendation); ll = b.VconfGetStr(VconfKeys.LauncherList); } catch { }
            sb.Append(",\"smarthub\":{\"homeRecommendationReadable\":").Append(hr != null ? "true" : "false");
            sb.Append(",\"launcherListReadable\":").Append(ll != null ? "true" : "false");
            sb.Append(",\"launcherListLength\":").Append(ll != null ? ll.Length.ToString() : "null").Append("}");

            sb.Append(",\"service\":{\"uptimeSec\":").Append(J.Dbl((DateTime.UtcNow - startedUtc).TotalSeconds));
            sb.Append(",\"tokenPaired\":").Append(paired ? "true" : "false").Append("}");

            // verdict
            var tiles = new List<string>();
            bool panelOk = ticks.HasValue;
            bool gameOk = bus && (methods == null || settersPresent > 0);
            bool screensaverOk = false;
            try { screensaverOk = b.VconfKeyState(VconfKeys.AutoProtectionTime, false) == "ok" || b.VconfKeyState(VconfKeys.ScreensaverBlocking, false) == "ok"; } catch { }
            bool devOk = false;
            try { devOk = b.VconfKeyState(VconfKeys.DevIp, true) == "ok"; } catch { }
            bool hubOk = hr != null && ll != null;
            if (panelOk) tiles.Add("panelHealth");
            if (gameOk) tiles.Add("gameBar");
            if (screensaverOk) tiles.Add("screensaver");
            if (devOk) tiles.Add("devIp");
            if (hubOk) tiles.Add("smarthub");
            string level = tiles.Count >= 5 ? "full" : (tiles.Count >= 2 ? "partial" : "minimal");
            sb.Append(",\"verdict\":{\"level\":").Append(J.Str(level)).Append(",\"tilesAvailable\":[");
            for (int i = 0; i < tiles.Count; i++) { if (i > 0) sb.Append(','); sb.Append(J.Str(tiles[i])); }
            sb.Append("],\"vconfKeysOk\":").Append(keysOk).Append(",\"vconfKeysTotal\":").Append(keysTotal).Append("}");
            sb.Append("}");
            return sb.ToString();
        }
    }
}
