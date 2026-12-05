namespace PanelPilot
{
    /// <summary>Single source of truth for identity. The package ID must match src/tizen-manifest.xml.</summary>
    public static class Config
    {
        public const string AppId = "dev.thepsychdr.panelpilot";
        public const string ProductName = "PanelPilot";
        public const string Version = "1.0.0";
        public const int DefaultPort = 47812;

        public const int MaxHeaderBytes = 16 * 1024;
        public const int MaxBodyBytes = 64 * 1024;
        public const int WriteRatePerMin = 20;
        public const int PairWindowMinutes = 10;
    }
}
