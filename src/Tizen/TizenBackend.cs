using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using PanelPilot.Core;

namespace PanelPilot.Tizen
{
    /// <summary>
    /// Real-TV backend: GDBus (libgio-2.0, kdbus on Tizen 6.5) for the AVOC service, libvconf for system keys,
    /// sysfs/proc for telemetry. Every node is optional: a missing path yields null, never an exception.
    /// </summary>
    public sealed class TizenBackend : IBridgeBackend
    {
        const int G_BUS_TYPE_SYSTEM = 1;
        const string AvocDest = "org.tizen.tv.avoc";
        const string AvocPath = "/org/tizen/tv/avoc";
        const string AvocIface = "org.tizen.tv.avoc.AvOutputControl";

        readonly object _busLock = new object();
        readonly object _vconfLock = new object();
        readonly object _cpuLock = new object();
        readonly string _dataDir;
        IntPtr _gconn = IntPtr.Zero;

        bool _hasCpuSample;
        ulong _prevCpuTotal, _prevCpuIdle;
        double _lastCpuPct;

        public TizenBackend(string dataDir)
        {
            _dataDir = dataDir;
            SeedCpuSample();
            string ignored;
            EnsureBus(out ignored);
        }

        // ---- P/Invoke ----

        [DllImport("libc.so.6", EntryPoint = "free")]
        static extern void libc_free(IntPtr ptr);

        [DllImport("libvconf.so.0", EntryPoint = "vconf_get_int", CharSet = CharSet.Ansi)]
        static extern int vconf_get_int(string key, out int val);

        [DllImport("libvconf.so.0", EntryPoint = "vconf_set_int", CharSet = CharSet.Ansi)]
        static extern int vconf_set_int(string key, int val);

        [DllImport("libvconf.so.0", EntryPoint = "vconf_get_str", CharSet = CharSet.Ansi)]
        static extern IntPtr vconf_get_str(string key);

        [DllImport("libvconf.so.0", EntryPoint = "vconf_set_str", CharSet = CharSet.Ansi)]
        static extern int vconf_set_str(string key, string val);

        [StructLayout(LayoutKind.Sequential)]
        struct GError
        {
            public uint domain;
            public int code;
            public IntPtr message;
        }

        [DllImport("libgio-2.0.so.0", EntryPoint = "g_bus_get_sync")]
        static extern IntPtr g_bus_get_sync(int busType, IntPtr cancellable, out IntPtr error);

        [DllImport("libgio-2.0.so.0", EntryPoint = "g_dbus_connection_is_closed")]
        static extern int g_dbus_connection_is_closed(IntPtr conn);

        [DllImport("libgio-2.0.so.0", EntryPoint = "g_dbus_connection_call_sync", CharSet = CharSet.Ansi)]
        static extern IntPtr g_dbus_connection_call_sync(
            IntPtr conn, string busName, string objectPath, string interfaceName, string methodName,
            IntPtr parameters, IntPtr replyType, uint flags, int timeoutMsec, IntPtr cancellable, out IntPtr error);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_parse", CharSet = CharSet.Ansi)]
        static extern IntPtr g_variant_parse(IntPtr type, string text, IntPtr limit, IntPtr endptr, out IntPtr error);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_ref_sink")]
        static extern IntPtr g_variant_ref_sink(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_unref")]
        static extern void g_variant_unref(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_n_children")]
        static extern UIntPtr g_variant_n_children(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_child_value")]
        static extern IntPtr g_variant_get_child_value(IntPtr value, UIntPtr index);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_type_string")]
        static extern IntPtr g_variant_get_type_string(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_string")]
        static extern IntPtr g_variant_get_string(IntPtr value, out UIntPtr length);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_byte")]
        static extern byte g_variant_get_byte(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_int16")]
        static extern short g_variant_get_int16(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_uint16")]
        static extern ushort g_variant_get_uint16(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_int32")]
        static extern int g_variant_get_int32(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_uint32")]
        static extern uint g_variant_get_uint32(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_int64")]
        static extern long g_variant_get_int64(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_variant_get_boolean")]
        static extern int g_variant_get_boolean(IntPtr value);

        [DllImport("libglib-2.0.so.0", EntryPoint = "g_error_free")]
        static extern void g_error_free(IntPtr error);

        [DllImport("libgobject-2.0.so.0", EntryPoint = "g_object_unref")]
        static extern void g_object_unref(IntPtr obj);

        // ---- Transport ----

        public string Transport
        {
            get { return Directory.Exists("/sys/fs/kdbus") ? "gdbus-kdbus" : "gdbus-dbus"; }
        }

        static string GErrStr(IntPtr errPtr)
        {
            if (errPtr == IntPtr.Zero) return "(null GError)";
            try
            {
                GError ge = Marshal.PtrToStructure<GError>(errPtr);
                string m = ge.message == IntPtr.Zero ? "(null)" : Marshal.PtrToStringAnsi(ge.message);
                return "domain=" + ge.domain + " code=" + ge.code + " msg=" + m;
            }
            catch (Exception ex) { return "GErrEXC " + ex.GetType().Name; }
        }

        public bool EnsureBus(out string error)
        {
            error = null;
            lock (_busLock)
            {
                if (_gconn != IntPtr.Zero)
                {
                    try { if (g_dbus_connection_is_closed(_gconn) == 0) return true; } catch { }
                    try { g_object_unref(_gconn); } catch { }
                    _gconn = IntPtr.Zero;
                }
                try
                {
                    IntPtr err;
                    IntPtr c = g_bus_get_sync(G_BUS_TYPE_SYSTEM, IntPtr.Zero, out err);
                    if (c == IntPtr.Zero)
                    {
                        error = GErrStr(err);
                        if (err != IntPtr.Zero) g_error_free(err);
                        return false;
                    }
                    _gconn = c;
                    return true;
                }
                catch (Exception ex) { error = ex.GetType().Name; return false; }
            }
        }

        public AvocResult AvocCall(string member, string gvariantText)
        {
            var r = new AvocResult();
            var sw = Stopwatch.StartNew();
            lock (_busLock)
            {
                string busErr;
                if (!EnsureBus(out busErr))
                {
                    sw.Stop(); r.ElapsedMs = sw.Elapsed.TotalMilliseconds;
                    r.Error = "bus connect failed: " + busErr;
                    return r;
                }

                IntPtr param = IntPtr.Zero;
                try
                {
                    if (gvariantText != null)
                    {
                        IntPtr perr;
                        param = g_variant_parse(IntPtr.Zero, gvariantText, IntPtr.Zero, IntPtr.Zero, out perr);
                        if (param == IntPtr.Zero)
                        {
                            r.Error = "g_variant_parse: " + GErrStr(perr);
                            if (perr != IntPtr.Zero) g_error_free(perr);
                            sw.Stop(); r.ElapsedMs = sw.Elapsed.TotalMilliseconds;
                            return r;
                        }
                        g_variant_ref_sink(param);
                    }

                    IntPtr err;
                    IntPtr res = g_dbus_connection_call_sync(_gconn, AvocDest, AvocPath, AvocIface, member,
                        param, IntPtr.Zero, 0u, 5000, IntPtr.Zero, out err);
                    sw.Stop();
                    r.ElapsedMs = sw.Elapsed.TotalMilliseconds;
                    if (param != IntPtr.Zero) { g_variant_unref(param); param = IntPtr.Zero; }

                    if (res == IntPtr.Zero)
                    {
                        r.Error = GErrStr(err);
                        if (err != IntPtr.Zero) g_error_free(err);
                        return r;
                    }

                    try
                    {
                        ulong n = g_variant_n_children(res).ToUInt64();
                        for (ulong i = 0; i < n; i++)
                        {
                            IntPtr child = g_variant_get_child_value(res, (UIntPtr)i);
                            try
                            {
                                IntPtr tp = g_variant_get_type_string(child);
                                string ts = tp == IntPtr.Zero ? "" : Marshal.PtrToStringAnsi(tp);
                                if (ts == "i") r.Values.Add(g_variant_get_int32(child));
                                else if (ts == "y") r.Values.Add(g_variant_get_byte(child));
                                else if (ts == "u") r.Values.Add(g_variant_get_uint32(child));
                                else if (ts == "n") r.Values.Add(g_variant_get_int16(child));
                                else if (ts == "q") r.Values.Add(g_variant_get_uint16(child));
                                else if (ts == "x") r.Values.Add(g_variant_get_int64(child));
                                else if (ts == "b") r.Values.Add(g_variant_get_boolean(child) != 0 ? 1 : 0);
                            }
                            finally { g_variant_unref(child); }
                        }
                        r.Ok = true;
                    }
                    finally { g_variant_unref(res); }
                }
                catch (Exception ex)
                {
                    if (param != IntPtr.Zero) { try { g_variant_unref(param); } catch { } }
                    sw.Stop(); r.ElapsedMs = sw.Elapsed.TotalMilliseconds;
                    r.Error = "EXC " + ex.GetType().Name;
                }
            }
            return r;
        }

        static readonly Regex MethodNameRx = new Regex("<method\\s+name=\"([A-Za-z0-9_]+)\"", RegexOptions.Compiled);

        public ICollection<string> IntrospectAvocMethods()
        {
            lock (_busLock)
            {
                string busErr;
                if (!EnsureBus(out busErr)) return null;
                try
                {
                    IntPtr err;
                    IntPtr res = g_dbus_connection_call_sync(_gconn, AvocDest, AvocPath,
                        "org.freedesktop.DBus.Introspectable", "Introspect",
                        IntPtr.Zero, IntPtr.Zero, 0u, 5000, IntPtr.Zero, out err);
                    if (res == IntPtr.Zero)
                    {
                        if (err != IntPtr.Zero) g_error_free(err);
                        return null;
                    }
                    try
                    {
                        IntPtr child = g_variant_get_child_value(res, UIntPtr.Zero);
                        try
                        {
                            UIntPtr len;
                            IntPtr sp = g_variant_get_string(child, out len);
                            string xml = sp == IntPtr.Zero ? null : Marshal.PtrToStringAnsi(sp);
                            if (xml == null) return null;
                            var names = new HashSet<string>(StringComparer.Ordinal);
                            foreach (Match m in MethodNameRx.Matches(xml)) names.Add(m.Groups[1].Value);
                            return names;
                        }
                        finally { g_variant_unref(child); }
                    }
                    finally { g_variant_unref(res); }
                }
                catch { return null; }
            }
        }

        // ---- vconf ----

        public int? VconfGetInt(string key)
        {
            lock (_vconfLock)
            {
                try { int v; if (vconf_get_int(key, out v) == 0) return v; } catch { }
                return null;
            }
        }

        public int VconfSetInt(string key, int val)
        {
            lock (_vconfLock) { try { return vconf_set_int(key, val); } catch { return -1; } }
        }

        public string VconfGetStr(string key)
        {
            lock (_vconfLock)
            {
                IntPtr ptr = IntPtr.Zero;
                try
                {
                    ptr = vconf_get_str(key);
                    if (ptr == IntPtr.Zero) return null;
                    return Marshal.PtrToStringAnsi(ptr);
                }
                catch { return null; }
                finally { if (ptr != IntPtr.Zero) { try { libc_free(ptr); } catch { } } }
            }
        }

        public int VconfSetStr(string key, string val)
        {
            lock (_vconfLock) { try { return vconf_set_str(key, val); } catch { return -1; } }
        }

        public string VconfKeyState(string key, bool isString)
        {
            if (isString) return VconfGetStr(key) != null ? "ok" : "unavailable";
            return VconfGetInt(key).HasValue ? "ok" : "unavailable";
        }

        // ---- sysfs / proc ----

        static int? ReadIntFile(string path)
        {
            try
            {
                int v;
                if (int.TryParse(File.ReadAllText(path).Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out v)) return v;
            }
            catch { }
            return null;
        }

        static long? ReadLongFile(string path)
        {
            try
            {
                long v;
                if (long.TryParse(File.ReadAllText(path).Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out v)) return v;
            }
            catch { }
            return null;
        }

        static bool ReadProcStat(out ulong total, out ulong idle)
        {
            total = 0; idle = 0;
            try
            {
                using (var sr = new StreamReader("/proc/stat"))
                {
                    string line = sr.ReadLine();
                    if (line == null || !line.StartsWith("cpu ", StringComparison.Ordinal)) return false;
                    string[] parts = line.Split(new[] { ' ', '\t' }, StringSplitOptions.RemoveEmptyEntries);
                    if (parts.Length < 5) return false;
                    ulong sum = 0, id = 0;
                    for (int i = 1; i < parts.Length; i++)
                    {
                        ulong v;
                        if (ulong.TryParse(parts[i], NumberStyles.Integer, CultureInfo.InvariantCulture, out v))
                        {
                            sum += v;
                            if (i == 4 || i == 5) id += v;   // idle + iowait
                        }
                    }
                    total = sum; idle = id;
                    return true;
                }
            }
            catch { return false; }
        }

        void SeedCpuSample()
        {
            lock (_cpuLock)
            {
                ulong t, i;
                if (ReadProcStat(out t, out i)) { _prevCpuTotal = t; _prevCpuIdle = i; _hasCpuSample = true; }
            }
        }

        double SampleCpuPct()
        {
            lock (_cpuLock)
            {
                ulong t1, i1;
                if (!_hasCpuSample)
                {
                    if (!ReadProcStat(out t1, out i1)) return 0.0;
                    _prevCpuTotal = t1; _prevCpuIdle = i1; _hasCpuSample = true;
                    Thread.Sleep(80);
                }
                ulong t2, i2;
                if (!ReadProcStat(out t2, out i2)) return _lastCpuPct;
                if (t2 <= _prevCpuTotal)
                {
                    if (_lastCpuPct != 0.0) return _lastCpuPct;
                    Thread.Sleep(80);
                    if (!ReadProcStat(out t2, out i2)) return _lastCpuPct;
                }
                if (t2 > _prevCpuTotal)
                {
                    ulong dTotal = t2 - _prevCpuTotal;
                    ulong dIdle = i2 >= _prevCpuIdle ? (i2 - _prevCpuIdle) : 0;
                    if (dIdle > dTotal) dIdle = dTotal;
                    _lastCpuPct = Math.Round(100.0 * (double)(dTotal - dIdle) / (double)dTotal, 1);
                    _prevCpuTotal = t2; _prevCpuIdle = i2;
                }
                return _lastCpuPct;
            }
        }

        static long? ParseKb(string line)
        {
            string[] p = line.Split(new[] { ' ', '\t' }, StringSplitOptions.RemoveEmptyEntries);
            long v;
            if (p.Length >= 2 && long.TryParse(p[1], NumberStyles.Integer, CultureInfo.InvariantCulture, out v)) return v;
            return null;
        }

        // Thermal: the S95B SoC node first, then any SoC thermal node, then generic thermal zones.
        static int? ReadSocTemp(out string pathUsed)
        {
            pathUsed = null;
            var candidates = new List<string> { "/sys/devices/platform/soc/f60000.thermal/temperature" };
            try
            {
                if (Directory.Exists("/sys/devices/platform/soc"))
                    foreach (string d in Directory.GetDirectories("/sys/devices/platform/soc", "*thermal*"))
                        candidates.Add(Path.Combine(d, "temperature"));
            }
            catch { }
            try
            {
                if (Directory.Exists("/sys/class/thermal"))
                    foreach (string d in Directory.GetDirectories("/sys/class/thermal", "thermal_zone*"))
                        candidates.Add(Path.Combine(d, "temp"));
            }
            catch { }

            foreach (string c in candidates)
            {
                int? raw = ReadIntFile(c);
                if (!raw.HasValue) continue;
                int c1 = Math.Abs(raw.Value) >= 1000 ? raw.Value / 1000 : raw.Value;   // millidegrees -> degrees
                if (c1 < -40 || c1 > 150) continue;
                pathUsed = c;
                return c1;
            }
            return null;
        }

        public SysInfo ReadSysInfo()
        {
            var s = new SysInfo();
            string tp;
            s.SocTempC = ReadSocTemp(out tp);
            s.ThermalPath = tp;
            s.CpuPct = SampleCpuPct();
            int? khz = ReadIntFile("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq");
            s.CpuFreqMhz = khz.HasValue ? (int?)(khz.Value / 1000) : null;
            s.GpuPct = ReadIntFile("/sys/devices/platform/soc/sdp_gpu/dvfs_usage");
            int? thr = ReadIntFile("/sys/devices/platform/soc/sdp_gpu/thermal_throttle_on");
            s.GpuThrottled = thr.HasValue && thr.Value != 0;

            try
            {
                long? total = null, avail = null, free = null, buffers = null, cached = null;
                foreach (string line in File.ReadLines("/proc/meminfo"))
                {
                    if (line.StartsWith("MemTotal:", StringComparison.Ordinal)) total = ParseKb(line);
                    else if (line.StartsWith("MemAvailable:", StringComparison.Ordinal)) avail = ParseKb(line);
                    else if (line.StartsWith("MemFree:", StringComparison.Ordinal)) free = ParseKb(line);
                    else if (line.StartsWith("Buffers:", StringComparison.Ordinal)) buffers = ParseKb(line);
                    else if (line.StartsWith("Cached:", StringComparison.Ordinal)) cached = ParseKb(line);
                    if (total.HasValue && avail.HasValue) break;
                }
                if (total.HasValue)
                {
                    long eff = avail ?? ((free ?? 0) + (buffers ?? 0) + (cached ?? 0));
                    long used = Math.Max(0, total.Value - eff);
                    s.RamTotalMiB = (int)(total.Value / 1024);
                    s.RamAvailMiB = (int)(eff / 1024);
                    s.RamUsedMiB = (int)(used / 1024);
                }
            }
            catch { }

            try
            {
                long? disk = ReadLongFile("/sys/block/zram0/disksize");
                if (disk.HasValue) s.ZramTotalMiB = (int)(disk.Value / 1048576L);
                string[] mm = File.ReadAllText("/sys/block/zram0/mm_stat").Trim().Split(new[] { ' ', '\t' }, StringSplitOptions.RemoveEmptyEntries);
                long a, b;
                if (mm.Length >= 1 && long.TryParse(mm[0], out a)) s.ZramUsedMiB = (int)(a / 1048576L);
                if (mm.Length >= 2 && long.TryParse(mm[1], out b)) s.ZramComprMiB = (int)(b / 1048576L);
            }
            catch { }

            foreach (string vol in new[] { "/opt", "/opt/usr", _dataDir })
            {
                if (string.IsNullOrEmpty(vol)) continue;
                try
                {
                    var di = new DriveInfo(vol);
                    long total = di.TotalSize;
                    s.StorageTotalMb = total / 1048576L;
                    s.StorageFreeMb = di.AvailableFreeSpace / 1048576L;
                    s.StorageUsedMb = (total - di.TotalFreeSpace) / 1048576L;
                    s.StorageVolume = vol == _dataDir ? "app-data" : vol;
                    break;
                }
                catch { }
            }
            return s;
        }

        static string SysInfoString(string key)
        {
            try
            {
                string v;
                if (global::Tizen.System.Information.TryGetValue(key, out v)) return v;
            }
            catch { }
            return null;
        }

        public PlatformInfo ReadPlatformInfo()
        {
            var p = new PlatformInfo
            {
                Profile = "tv",
                BuildApiTarget = "tizen80",
                TizenVersion = SysInfoString("http://tizen.org/feature/platform.version"),
                ModelCode = SysInfoString("http://tizen.org/system/model_name"),
                FirmwareVersion = SysInfoString("http://tizen.org/system/build.string"),
            };
            try { p.Kernel = File.ReadAllText("/proc/sys/kernel/osrelease").Trim(); } catch { }
            try
            {
                if (Directory.Exists("/sys/class/thermal"))
                    foreach (string d in Directory.GetDirectories("/sys/class/thermal", "thermal_zone*"))
                    {
                        string type = null;
                        try { type = File.ReadAllText(Path.Combine(d, "type")).Trim(); } catch { }
                        p.ThermalZones.Add(Path.GetFileName(d) + (type != null ? " (" + type + ")" : ""));
                    }
            }
            catch { }
            p.GpuNodePresent = File.Exists("/sys/devices/platform/soc/sdp_gpu/dvfs_usage");
            p.ZramPresent = File.Exists("/sys/block/zram0/disksize");
            return p;
        }

        public void Dispose()
        {
            lock (_busLock)
            {
                if (_gconn != IntPtr.Zero)
                {
                    try { g_object_unref(_gconn); } catch { }
                    _gconn = IntPtr.Zero;
                }
            }
        }
    }
}
