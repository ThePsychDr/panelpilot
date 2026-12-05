using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;

namespace PanelPilot.Core
{
    public sealed class AvocResult
    {
        public bool Ok;
        public List<long> Values = new List<long>();
        public string Error;
        public double ElapsedMs;

        public long? PrimaryValue
        {
            get
            {
                if (!Ok || Values.Count == 0) return null;
                if (Values.Count >= 2 && Values[Values.Count - 1] != 0) return null;
                return Values[0];
            }
        }

        public long? RetCode
        {
            get
            {
                if (!Ok || Values.Count == 0) return null;
                return Values.Count >= 2 ? Values[Values.Count - 1] : 0;
            }
        }
    }

    /// <summary>Everything optional: a missing sysfs node is null, never an error.</summary>
    public sealed class SysInfo
    {
        public int? SocTempC;
        public string ThermalPath;
        public double CpuPct;
        public int? CpuFreqMhz;
        public int? GpuPct;
        public bool GpuThrottled;
        public int? RamUsedMiB, RamTotalMiB, RamAvailMiB;
        public int? ZramUsedMiB, ZramComprMiB, ZramTotalMiB;
        public long? StorageUsedMb, StorageTotalMb, StorageFreeMb;
        public string StorageVolume;
    }

    public sealed class PlatformInfo
    {
        public string TizenVersion;
        public string Profile;
        public string BuildApiTarget;
        public string Kernel;
        public string ModelCode;
        public string FirmwareVersion;
        public List<string> ThermalZones = new List<string>();
        public bool? GpuNodePresent;
        public bool? ZramPresent;
    }

    /// <summary>
    /// The only seam between the portable core and the TV. TizenBackend talks to the real firmware,
    /// MockBackend lets the whole HTTP surface run on a laptop.
    /// </summary>
    public interface IBridgeBackend : IDisposable
    {
        string Transport { get; }
        bool EnsureBus(out string error);
        AvocResult AvocCall(string member, string gvariantText);
        /// <summary>Method names exposed by the AVOC D-Bus object, or null if introspection is unavailable.</summary>
        ICollection<string> IntrospectAvocMethods();

        int? VconfGetInt(string key);
        int VconfSetInt(string key, int val);
        string VconfGetStr(string key);
        int VconfSetStr(string key, string val);
        /// <summary>"ok" or "unavailable". Read-only.</summary>
        string VconfKeyState(string key, bool isString);

        SysInfo ReadSysInfo();
        PlatformInfo ReadPlatformInfo();
    }

    public sealed class ApiResult
    {
        public int Status;
        public string Json;
        public ApiResult(int status, string json) { Status = status; Json = json; }
        public static ApiResult Ok(string json) { return new ApiResult(200, json); }
        public static ApiResult Err(int status, string message)
        {
            return new ApiResult(status, "{\"ok\":false,\"error\":" + J.Str(message) + "}");
        }
    }

    /// <summary>Tiny JSON text builders.</summary>
    public static class J
    {
        public static string Str(string s)
        {
            if (s == null) return "null";
            var sb = new StringBuilder(s.Length + 8);
            sb.Append('"');
            foreach (char c in s)
            {
                switch (c)
                {
                    case '\\': sb.Append("\\\\"); break;
                    case '"': sb.Append("\\\""); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\t': sb.Append("\\t"); break;
                    default:
                        if (c < 0x20) sb.Append("\\u").Append(((int)c).ToString("x4", CultureInfo.InvariantCulture));
                        else sb.Append(c);
                        break;
                }
            }
            sb.Append('"');
            return sb.ToString();
        }

        public static string Num(long? v) { return v.HasValue ? v.Value.ToString(CultureInfo.InvariantCulture) : "null"; }
        public static string Bool(bool? v) { return v.HasValue ? (v.Value ? "true" : "false") : "null"; }
        public static string Dbl(double v) { return v.ToString("F2", CultureInfo.InvariantCulture); }
        public static string Dbl1(double? v) { return v.HasValue ? v.Value.ToString("F1", CultureInfo.InvariantCulture) : "null"; }
    }
}
