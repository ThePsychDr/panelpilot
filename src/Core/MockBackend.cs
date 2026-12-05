using System;
using System.Collections.Generic;

namespace PanelPilot.Core
{
    /// <summary>
    /// In-memory stand-in for a TV. Lets the full HTTP server and its security tests run on any machine.
    /// Every AVOC member that reaches the "firmware" is reported to onCall so tests can prove blocked
    /// methods never get through.
    /// </summary>
    public sealed class MockBackend : IBridgeBackend
    {
        readonly object _lock = new object();
        readonly Dictionary<string, int> _ints = new Dictionary<string, int>(StringComparer.Ordinal);
        readonly Dictionary<string, string> _strs = new Dictionary<string, string>(StringComparer.Ordinal);
        readonly Action<string> _onCall;
        readonly bool _dirty;

        public MockBackend(bool dirtyIdentifiers = false, Action<string> onCall = null)
        {
            _dirty = dirtyIdentifiers;
            _onCall = onCall;
            _ints[VconfKeys.PanelDisplayTime] = 12345;
            _ints[VconfKeys.ShortComps] = 40;
            _ints[VconfKeys.ShortCompResult] = 0;
            _ints[VconfKeys.ShortCompTime] = 120;
            _ints[VconfKeys.LongComps] = 6;
            _ints[VconfKeys.LongCompResult] = 0;
            _ints[VconfKeys.LongCompTime] = 4320;
            _ints[VconfKeys.PmicErrors] = 0;
            _ints[VconfKeys.MicomErrors] = 0;
            _ints[VconfKeys.ScreensaverCount] = 3;
            _ints[VconfKeys.AutoProtectionTime] = 1;
            _ints[VconfKeys.ScreensaverBlocking] = 0;
            _ints[VconfKeys.PowerState] = 1;
            _ints[VconfKeys.DevMode] = 1;
            _strs[VconfKeys.AvePower] = "{\"TEMP\":41,\"APL\":23}";
            _strs[VconfKeys.DevIp] = "192.168.1.50";
            _strs[VconfKeys.HomeRecommendation] = "true";
            _strs[VconfKeys.LauncherList] =
                "{\"list\":[{\"id\":\"HDMI1\",\"type\":\"HDMI\"},{\"id\":\"stub1\"}]}";
        }

        public string Transport { get { return _dirty ? "mock via 10.20.30.40" : "mock"; } }

        public bool EnsureBus(out string error) { error = null; return true; }

        public AvocResult AvocCall(string member, string gvariantText)
        {
            if (_onCall != null) _onCall(member);
            var r = new AvocResult { Ok = true, ElapsedMs = 0.1 };
            if (member.StartsWith("Set", StringComparison.Ordinal)) r.Values.Add(0);
            else { r.Values.Add(1); r.Values.Add(0); }
            return r;
        }

        public ICollection<string> IntrospectAvocMethods()
        {
            var set = new HashSet<string>(SafeSetters.Names, StringComparer.Ordinal);
            set.Remove("SetVrrControl");           // pretend this model lacks one setter
            set.Add("SetCalibratedValue");          // present on the bus, must never be reported or callable
            return set;
        }

        public int? VconfGetInt(string key)
        {
            lock (_lock) { int v; return _ints.TryGetValue(key, out v) ? (int?)v : null; }
        }

        public int VconfSetInt(string key, int val) { lock (_lock) { _ints[key] = val; return 0; } }

        public string VconfGetStr(string key)
        {
            lock (_lock) { string v; return _strs.TryGetValue(key, out v) ? v : null; }
        }

        public int VconfSetStr(string key, string val) { lock (_lock) { _strs[key] = val; return 0; } }

        public string VconfKeyState(string key, bool isString)
        {
            lock (_lock) return (isString ? _strs.ContainsKey(key) : _ints.ContainsKey(key)) ? "ok" : "unavailable";
        }

        public SysInfo ReadSysInfo()
        {
            return new SysInfo
            {
                SocTempC = 52, ThermalPath = "mock", CpuPct = 7.5, CpuFreqMhz = 1400, GpuPct = 12, GpuThrottled = false,
                RamUsedMiB = 900, RamTotalMiB = 2300, RamAvailMiB = 1400,
                ZramUsedMiB = 100, ZramComprMiB = 40, ZramTotalMiB = 512,
                StorageUsedMb = 800, StorageTotalMb = 2000, StorageFreeMb = 1200, StorageVolume = "mock"
            };
        }

        public PlatformInfo ReadPlatformInfo()
        {
            var p = new PlatformInfo
            {
                TizenVersion = "6.5", Profile = "tv", BuildApiTarget = "tizen80",
                Kernel = _dirty ? "5.4.1 aa:bb:cc:dd:ee:ff" : "5.4.1",
                ModelCode = _dirty ? "QE65S95BATXXC SN:0ABC1DEF234567G" : "QE65S95BATXXC",
                FirmwareVersion = _dirty ? "T-PTMAKUC-1550.4 10.20.30.40" : "T-PTMAKUC-1550.4",
                GpuNodePresent = true, ZramPresent = true
            };
            p.ThermalZones.Add(_dirty ? "thermal_zone0 10.20.30.40" : "thermal_zone0");
            return p;
        }

        public void Dispose() { }
    }
}
