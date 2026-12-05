using System;
using System.Collections.Generic;
using System.Text;
using System.Text.Json;

namespace PanelPilot.Core
{
    /// <summary>AVOC picture/game status (35 read-only getters) and allowlisted setters.</summary>
    public sealed class AvocService
    {
        readonly IBridgeBackend _b;
        public AvocService(IBridgeBackend backend) { _b = backend; }

        static readonly Dictionary<string, int> HdmiSources = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase)
        {
            { "hdmi1", 0x00080001 }, { "hdmi2", 0x00080002 }, { "hdmi3", 0x00080003 }, { "hdmi4", 0x00080004 },
        };
        static readonly Dictionary<int, string> DeviceTypeNames = new Dictionary<int, string> { { 0, "default" }, { 17, "pc" } };
        static readonly Dictionary<int, string> GameModeNames = new Dictionary<int, string> { { 0, "off" }, { 1, "on" }, { 2, "auto" } };
        static readonly Dictionary<int, string> PeakBrightnessNames = new Dictionary<int, string> { { 0, "off" }, { 1, "medium" }, { 2, "high" } };
        static readonly Dictionary<int, string> PictureModes = new Dictionary<int, string>
        {
            { 0, "NONE" }, { 65536, "DYNAMIC" }, { 65537, "STANDARD" }, { 65538, "MOVIE" }, { 65541, "DYNAMIC_PC" },
            { 65542, "NATURAL" }, { 65547, "GAME" }, { 327705, "NEW_HOME" }, { 393216, "STANDARD_HDR" },
            { 393217, "MOVIE_HDR" }, { 393222, "GAME_HDR" }, { 393223, "GAME_HDR_AMD" }, { 393224, "DYNAMIC_HDR" },
            { 458753, "STANDARD_PC" }, { 458754, "GAME_PC" }, { 458755, "DYNAMIC_PC_HDR" }, { 458756, "STANDARD_PC_HDR" },
            { 458757, "GAME_PC_HDR" }, { 458758, "GAME_PC_HDR_AMD" }, { 458759, "GAME_PC_FREESYNC_PREMIUM_PRO" },
            { 589824, "INTELLIGENT" }, { 589825, "INTELLIGENT_HDR" }, { 655360, "FILM_MAKER" }, { 655361, "FILM_MAKER_HDR" },
        };

        static string BuildTuple(string[] types, int[] args)
        {
            if (types == null || types.Length == 0) return null;
            var sb = new StringBuilder("(");
            for (int i = 0; i < types.Length; i++)
            {
                if (i > 0) sb.Append(", ");
                if (types[i] == "y") sb.Append("byte ").Append((byte)args[i]);
                else sb.Append("int32 ").Append(args[i]);
            }
            if (types.Length == 1) sb.Append(",");
            sb.Append(")");
            return sb.ToString();
        }

        // ---- GET /avoc/status ----
        public string BuildStatusJson(string sourceName)
        {
            string src = (sourceName ?? "hdmi4").Trim().ToLowerInvariant();
            int hdmi;
            if (!HdmiSources.TryGetValue(src, out hdmi)) { src = "hdmi4"; hdmi = HdmiSources["hdmi4"]; }

            string srcZero = "(int32 " + hdmi + ", int32 0)";
            const string zero = "(int32 0,)";
            var calls = new Tuple<string, string, string>[]
            {
                Tuple.Create("pcMode", "GetPcMode", (string)null),
                Tuple.Create("hdmiDeviceType", "GetHdmiDeviceType", srcZero),
                Tuple.Create("uhdColorMode", "GetUhdColorMode", srcZero),
                Tuple.Create("extUhdColorMode", "GetExtendedUhdColorMode", srcZero),
                Tuple.Create("gameMode", "GetGameMode", zero),
                Tuple.Create("realGameMode", "GetRealGameMode", zero),
                Tuple.Create("checkGameMode", "CheckGameMode", (string)null),
                Tuple.Create("lowInputLag", "GetLowInputLagStatus", (string)null),
                Tuple.Create("pictureMode", "GetPictureMode", zero),
                Tuple.Create("peakBrightness", "GetPeakBrightness", zero),
                Tuple.Create("checkPeakBrightness", "CheckPeakBrightness", (string)null),
                Tuple.Create("hdrStatus", "GetHdrStatus", (string)null),
                Tuple.Create("hdrType", "GetHdrType", (string)null),
                Tuple.Create("hdrStatusScaler0", "GetHdrStatusByScaler", zero),
                Tuple.Create("hgigMode", "GetHgigMode", zero),
                Tuple.Create("checkHgigMode", "CheckHgigMode", (string)null),
                Tuple.Create("hdr10PlusMode", "GetHdr10PlusMode", zero),
                Tuple.Create("hdr10PlusGaming", "GetHdr10PlusGaming", (string)null),
                Tuple.Create("sharpness", "GetSharpness", zero),
                Tuple.Create("smcOnOff", "GetSmoothMotionControl", srcZero),
                Tuple.Create("smcBlur", "GetSmcBlurReduction", srcZero),
                Tuple.Create("smcJudder", "GetSmcJudderReduction", srcZero),
                Tuple.Create("autoMotionPlus", "GetAutoMotionPlus", zero),
                Tuple.Create("digitalCleanView", "GetDigitalCleanView", zero),
                Tuple.Create("dynamicBlackEq", "GetDynamicBlackEq", (string)null),
                Tuple.Create("adaptivePicture", "GetAdaptivePicture", (string)null),
                Tuple.Create("brightness", "GetBrightness", zero),
                Tuple.Create("contrast", "GetContrast", zero),
                Tuple.Create("gamma", "GetGamma", zero),
                Tuple.Create("gammaConfig", "GetGammaConfig", zero),
                Tuple.Create("dynamicContrast", "GetDynamicContrast", zero),
                Tuple.Create("colorSpace", "GetColorSpace", zero),
                Tuple.Create("colorTone", "GetColorToneMode", zero),
                Tuple.Create("hdmiBlackLevel", "GetHdmiBlackLevel", zero),
                Tuple.Create("filmmakerAuto", "GetFilmmakerAutoMode", (string)null),
            };

            var sw = System.Diagnostics.Stopwatch.StartNew();
            var results = new Dictionary<string, AvocResult>(calls.Length);
            int okCount = 0;
            foreach (var c in calls)
            {
                AvocResult cr = _b.AvocCall(c.Item2, c.Item3);
                results[c.Item1] = cr;
                if (cr.Ok) okCount++;
            }
            sw.Stop();

            Func<string, long?> val = k => results.ContainsKey(k) ? results[k].PrimaryValue : null;
            Func<Dictionary<int, string>, long?, bool, string> lookup = (map, v, hexFallback) =>
            {
                if (!v.HasValue) return null;
                string name;
                if (map.TryGetValue((int)v.Value, out name)) return name;
                return hexFallback ? string.Format("UNKNOWN(0x{0:X8})", v.Value) : "unknown(" + v.Value + ")";
            };

            long? pm = val("pictureMode"), dt = val("hdmiDeviceType"), gm = val("gameMode"), pb = val("peakBrightness");

            var sb = new StringBuilder();
            sb.Append("{\"ok\":").Append(okCount > 0 ? "true" : "false");
            sb.Append(",\"capturedAt\":").Append(J.Str(DateTime.UtcNow.ToString("o")));
            sb.Append(",\"getterCount\":").Append(calls.Length);
            sb.Append(",\"okCount\":").Append(okCount);
            sb.Append(",\"elapsedMs\":").Append(J.Dbl(sw.Elapsed.TotalMilliseconds));
            sb.Append(",\"source\":").Append(J.Str(src));
            sb.Append(",\"hdmiSourceId\":").Append(hdmi);
            sb.Append(",\"hdmiDeviceType\":").Append(J.Num(dt));
            sb.Append(",\"hdmiDeviceTypeName\":").Append(J.Str(lookup(DeviceTypeNames, dt, false)));
            sb.Append(",\"gameMode\":").Append(J.Num(gm));
            sb.Append(",\"gameModeName\":").Append(J.Str(lookup(GameModeNames, gm, false)));
            sb.Append(",\"pictureMode\":").Append(J.Num(pm));
            sb.Append(",\"pictureModeHex\":").Append(pm.HasValue ? J.Str(string.Format("0x{0:X8}", pm.Value)) : "null");
            sb.Append(",\"pictureModeName\":").Append(J.Str(lookup(PictureModes, pm, true)));
            sb.Append(",\"peakBrightness\":").Append(J.Num(pb));
            sb.Append(",\"peakBrightnessName\":").Append(J.Str(lookup(PeakBrightnessNames, pb, false)));
            foreach (string k in new[] { "pcMode", "uhdColorMode", "extUhdColorMode", "realGameMode", "checkGameMode", "lowInputLag",
                "checkPeakBrightness", "hdrStatus", "hdrType", "hdrStatusScaler0", "hgigMode", "checkHgigMode", "hdr10PlusMode",
                "hdr10PlusGaming", "sharpness", "smcOnOff", "smcBlur", "smcJudder", "autoMotionPlus", "digitalCleanView",
                "dynamicBlackEq", "adaptivePicture", "brightness", "contrast", "gamma", "gammaConfig", "dynamicContrast",
                "colorSpace", "colorTone", "hdmiBlackLevel", "filmmakerAuto" })
                sb.Append(",").Append(J.Str(k)).Append(":").Append(J.Num(val(k)));
            sb.Append("}");
            return sb.ToString();
        }

        // ---- POST /avoc/set ----
        public ApiResult HandleSet(JsonElement root)
        {
            string method = SystemService.GetString(root, "method");
            if (method == null) return ApiResult.Err(400, "missing string field: method");

            SetterSpec spec;
            if (!SafeSetters.TryGet(method, out spec))
            {
                string shown = method.Length > 64 ? method.Substring(0, 64) : method;
                return new ApiResult(403, "{\"ok\":false,\"error\":\"method not in safe user-menu allowlist\",\"method\":" + J.Str(shown) + "}");
            }

            var args = new List<int>();
            JsonElement a;
            if (root.TryGetProperty("args", out a))
            {
                if (a.ValueKind != JsonValueKind.Array) return ApiResult.Err(400, "args must be an array of integers");
                foreach (JsonElement el in a.EnumerateArray())
                {
                    int v;
                    if (el.ValueKind != JsonValueKind.Number || !el.TryGetInt32(out v))
                        return ApiResult.Err(400, "non-integer argument in args");
                    args.Add(v);
                }
            }
            if (args.Count != spec.ArgTypes.Length)
                return new ApiResult(400, "{\"ok\":false,\"error\":\"argument count mismatch\",\"expected\":" + spec.ArgTypes.Length + ",\"got\":" + args.Count + "}");
            for (int i = 0; i < spec.ArgTypes.Length; i++)
                if (spec.ArgTypes[i] == "y" && (args[i] < 0 || args[i] > 255))
                    return ApiResult.Err(400, "byte argument out of range 0..255");

            AvocResult set = _b.AvocCall(method, BuildTuple(spec.ArgTypes, args.ToArray()));
            if (!set.Ok)
                return new ApiResult(502, "{\"ok\":false,\"method\":" + J.Str(method) + ",\"elapsedMs\":" + J.Dbl(set.ElapsedMs) +
                    ",\"error\":" + J.Str(set.Error) + "}");

            AvocResult rb = null;
            if (!string.IsNullOrEmpty(spec.ReadbackMethod))
            {
                string rbTuple = null;
                if (spec.ReadbackArgIdx != null && spec.ReadbackArgIdx.Length > 0)
                {
                    var types = new string[spec.ReadbackArgIdx.Length];
                    var vals = new int[spec.ReadbackArgIdx.Length];
                    for (int i = 0; i < vals.Length; i++) { types[i] = "i"; vals[i] = args[spec.ReadbackArgIdx[i]]; }
                    rbTuple = BuildTuple(types, vals);
                }
                rb = _b.AvocCall(spec.ReadbackMethod, rbTuple);
            }

            long ret = set.Values.Count > 0 ? set.Values[0] : -1;
            var sb = new StringBuilder();
            sb.Append("{\"ok\":").Append(ret == 0 ? "true" : "false");
            sb.Append(",\"method\":").Append(J.Str(method));
            sb.Append(",\"ret\":").Append(ret);
            sb.Append(",\"elapsedMs\":").Append(J.Dbl(set.ElapsedMs));
            if (rb != null)
            {
                sb.Append(",\"readback\":{\"method\":").Append(J.Str(spec.ReadbackMethod));
                sb.Append(",\"ok\":").Append(rb.Ok ? "true" : "false");
                sb.Append(",\"value\":").Append(J.Num(rb.PrimaryValue));
                sb.Append(",\"ret\":").Append(J.Num(rb.RetCode));
                sb.Append(",\"ms\":").Append(J.Dbl(rb.ElapsedMs));
                sb.Append("}");
            }
            sb.Append("}");
            return new ApiResult(200, sb.ToString());
        }
    }
}
