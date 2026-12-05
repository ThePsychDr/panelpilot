using System;
using System.Collections.Generic;

namespace PanelPilot.Core
{
    public sealed class SetterSpec
    {
        public readonly string[] ArgTypes;      // "i" (int32) or "y" (byte)
        public readonly string ReadbackMethod;
        public readonly int[] ReadbackArgIdx;   // indices into the setter args, or null
        public SetterSpec(string[] argTypes, string readbackMethod, int[] readbackArgIdx)
        {
            ArgTypes = argTypes; ReadbackMethod = readbackMethod; ReadbackArgIdx = readbackArgIdx;
        }
    }

    /// <summary>
    /// The complete, closed list of AVOC methods this app can ever call for writes: user-menu settings only.
    /// Calibration, white balance, NVRAM, ANAPEAK, panel timing and reset calls are not here and there is no
    /// flag, file or header that adds them. Anything else returns 403.
    /// </summary>
    public static class SafeSetters
    {
        static readonly Dictionary<string, SetterSpec> Map = new Dictionary<string, SetterSpec>(StringComparer.Ordinal)
        {
            { "SetHdmiDeviceType",      new SetterSpec(new[] { "i", "i", "i" }, "GetHdmiDeviceType",      new[] { 0, 2 }) },
            { "SetGameMode",            new SetterSpec(new[] { "i", "i" },      "GetGameMode",            new[] { 0 }) },
            { "SetGameModeBySource",    new SetterSpec(new[] { "i", "i", "i" }, "GetGameMode",            new[] { 2 }) },
            { "SetPeakBrightness",      new SetterSpec(new[] { "i", "i" },      "GetPeakBrightness",      new[] { 1 }) },
            { "SetPictureMode",         new SetterSpec(new[] { "i", "i" },      "GetPictureMode",         new[] { 1 }) },
            { "SetUhdColorMode",        new SetterSpec(new[] { "i", "i", "i" }, "GetUhdColorMode",        new[] { 0, 2 }) },
            { "SetHgigMode",            new SetterSpec(new[] { "i", "i" },      "GetHgigMode",            new[] { 0 }) },
            { "SetSharpness",           new SetterSpec(new[] { "y", "i" },      "GetSharpness",           new[] { 1 }) },
            { "SetBrightness",          new SetterSpec(new[] { "i", "i" },      "GetBrightness",          new[] { 1 }) },
            { "SetContrast",            new SetterSpec(new[] { "y", "i" },      "GetContrast",            new[] { 1 }) },
            { "SetColorSpace",          new SetterSpec(new[] { "i", "i" },      "GetColorSpace",          new[] { 1 }) },
            { "SetColorToneMode",       new SetterSpec(new[] { "i", "i" },      "GetColorToneMode",       new[] { 1 }) },
            { "SetGamma",               new SetterSpec(new[] { "i", "i" },      "GetGamma",               new[] { 1 }) },
            { "SetDynamicContrast",     new SetterSpec(new[] { "i", "i" },      "GetDynamicContrast",     new[] { 1 }) },
            { "SetHdmiBlackLevel",      new SetterSpec(new[] { "i", "i" },      "GetHdmiBlackLevel",      new[] { 1 }) },
            { "SetHdr10PlusMode",       new SetterSpec(new[] { "i", "i" },      "GetHdr10PlusMode",       new[] { 0 }) },
            { "SetHdr10PlusGaming",     new SetterSpec(new[] { "i" },           "GetHdr10PlusGaming",     null) },
            { "SetDynamicBlackEq",      new SetterSpec(new[] { "i", "i" },      "GetDynamicBlackEq",      null) },
            { "SetAutoMotionPlus",      new SetterSpec(new[] { "i", "i" },      "GetAutoMotionPlus",      new[] { 1 }) },
            { "SetDigitalCleanView",    new SetterSpec(new[] { "i", "i" },      "GetDigitalCleanView",    new[] { 1 }) },
            { "SetSmoothMotionControl", new SetterSpec(new[] { "i", "i", "i" }, "GetSmoothMotionControl", new[] { 0, 2 }) },
            { "SetSmcBlurReduction",    new SetterSpec(new[] { "i", "i", "i" }, "GetSmcBlurReduction",    new[] { 0, 2 }) },
            { "SetSmcJudderReduction",  new SetterSpec(new[] { "i", "i", "i" }, "GetSmcJudderReduction",  new[] { 0, 2 }) },
            { "SetBacklight",           new SetterSpec(new[] { "i", "i" },      "GetBacklight",           new[] { 1 }) },
            { "SetBlackTone",           new SetterSpec(new[] { "i", "i" },      "GetBlackTone",           new[] { 1 }) },
            { "SetBlackEnhancer",       new SetterSpec(new[] { "i", "i" },      "GetBlackEnhancer",       new[] { 1 }) },
            { "SetDynamicBacklight",    new SetterSpec(new[] { "i", "i" },      "GetDynamicBacklight",    new[] { 1 }) },
            { "SetLedHdr",              new SetterSpec(new[] { "i", "i" },      "GetLedHdr",              new[] { 1 }) },
            { "SetVrrControl",          new SetterSpec(new[] { "i", "i" },      "GetVrrControl",          new[] { 0 }) },
        };

        static readonly string[] Forbidden =
            { "calibrat", "whitebalance", "nvram", "anapeak", "paneltiming", "reset", "service", "factory" };

        static SafeSetters()
        {
            // Defense in depth: refuse to even load if someone edits a dangerous name into the table.
            foreach (string name in Map.Keys)
            {
                string low = name.ToLowerInvariant();
                foreach (string f in Forbidden)
                    if (low.Contains(f)) throw new InvalidOperationException("forbidden setter in allowlist: " + name);
            }
        }

        public static int Count { get { return Map.Count; } }
        public static IEnumerable<string> Names { get { return Map.Keys; } }
        public static bool TryGet(string method, out SetterSpec spec) { return Map.TryGetValue(method, out spec); }
    }
}
