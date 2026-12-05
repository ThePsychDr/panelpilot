using System;
using System.IO;
using PanelPilot.Core;
using Tizen.Applications;

namespace PanelPilot.Tizen
{
    /// <summary>Headless service: starts the HTTP bridge on port 47812 and restores OLED defaults on exit.</summary>
    class App : ServiceApplication
    {
        TizenBackend _backend;
        HttpBridgeServer _server;

        protected override void OnCreate()
        {
            base.OnCreate();
            string data = Application.Current.DirectoryInfo.Data;
            string res = Application.Current.DirectoryInfo.Resource;
            _backend = new TizenBackend(data);
            _server = new HttpBridgeServer(new BridgeConfig
            {
                Port = Config.DefaultPort,
                DataDir = data,
                WebDir = Path.Combine(res, "web"),
                OnShutdown = () => Exit(),
            }, _backend);
            _server.Start();
        }

        protected override void OnTerminate()
        {
            try { if (_server != null) _server.Stop(); } catch { }
            try { if (_backend != null) _backend.Dispose(); } catch { }
            base.OnTerminate();
        }

        static void Main(string[] args)
        {
            new App().Run(args);
        }
    }
}
