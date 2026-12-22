using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;

namespace AmbientSyncPC
{
    public interface IPcBridgeHost
    {
        PcConfigStore Config { get; }
        PcAudioMusicEngine AudioEngine { get; }
        OpenRgbSdkClient OpenRgb { get; }
        WallpaperManager Wallpaper { get; }
        Color CurrentColor { get; }
        bool OnIncomingPhoneColor(Color parsed, string source, bool manualBypass);
        void OnPhoneAppsUpdated();
        void OnPhoneConfigUpdated();
        void AppendLogAsync(string line);
    }

    public sealed class PcHttpBridge : IDisposable
    {
        private readonly IPcBridgeHost _host;
        private readonly int _httpPort;
        private readonly int _udpPort;
        private TcpListener _tcpServer;
        private UdpClient _udpServer;
        private CancellationTokenSource _cts;

        public PcHttpBridge(IPcBridgeHost host, int httpPort, int udpPort)
        {
            _host = host;
            _httpPort = httpPort;
            _udpPort = udpPort;
        }

        public void Start()
        {
            _cts = new CancellationTokenSource();
            var httpThread = new Thread(() => RunHttpLoop(_cts.Token)) { IsBackground = true, Name = "PcHttpLoop" };
            httpThread.Start();

            if (_httpPort == 18493)
            {
                var udpThread = new Thread(() => RunUdpDiscoveryLoop(_cts.Token)) { IsBackground = true, Name = "PcUdpDiscovery" };
                udpThread.Start();
            }
        }

        public void Stop()
        {
            try { if (_cts != null) _cts.Cancel(); } catch { }
            try { if (_tcpServer != null) _tcpServer.Stop(); } catch { }
            try { if (_udpServer != null) _udpServer.Close(); } catch { }
        }

        public void Dispose()
        {
            Stop();
        }

        private void RunHttpLoop(CancellationToken token)
        {
            try
            {
                _tcpServer = new TcpListener(IPAddress.Any, _httpPort);
                _tcpServer.Start();
                while (!token.IsCancellationRequested)
                {
                    var client = _tcpServer.AcceptTcpClient();
                    ThreadPool.QueueUserWorkItem(_ => HandleHttpClient(client, token));
                }
            }
            catch (Exception ex)
            {
                if (!token.IsCancellationRequested) _host.AppendLogAsync("HTTP ошибка: " + ex.Message);
            }
        }

        private void HandleHttpClient(TcpClient client, CancellationToken token)
        {
            using (client)
            {
                client.ReceiveTimeout = 8000;
                client.SendTimeout = 8000;
                try
                {
                    using (var stream = client.GetStream())
                    {
                        byte[] headerBuf = new byte[16384];
                        int totalRead = 0;
                        int headerEnd = -1;
                        while (totalRead < headerBuf.Length)
                        {
                            int n = stream.Read(headerBuf, totalRead, headerBuf.Length - totalRead);
                            if (n <= 0) break;
                            totalRead += n;
                            headerEnd = FindHeaderEnd(headerBuf, totalRead);
                            if (headerEnd >= 0) break;
                        }
                        if (totalRead == 0 || headerEnd < 0) return;

                        string headersPart = Encoding.ASCII.GetString(headerBuf, 0, headerEnd);
                        string firstLine = headersPart.Split('\n')[0].Trim();
                        string remoteIp = ((IPEndPoint)client.Client.RemoteEndPoint).Address.ToString();

                        // Live Audio Stream endpoint (long-lived PCM stream for phone speaker)
                        if (firstLine.StartsWith("GET /audio_stream", StringComparison.OrdinalIgnoreCase))
                        {
                            HandleAudioStream(stream, token, remoteIp);
                            return;
                        }

                        // Read full POST body according to Content-Length (supports up to 4MB audio WAV)
                        int bodyOffset = headerEnd + 4;
                        int initialBodyBytes = totalRead - bodyOffset;
                        var clMatch = Regex.Match(headersPart, @"Content-Length:\s*(\d+)", RegexOptions.IgnoreCase);
                        int contentLen = clMatch.Success ? Math.Min(4 * 1024 * 1024, int.Parse(clMatch.Groups[1].Value)) : 0;

                        byte[] bodyRaw = new byte[Math.Max(0, contentLen)];
                        int bodyPos = Math.Min(initialBodyBytes, bodyRaw.Length);
                        if (bodyPos > 0) Array.Copy(headerBuf, bodyOffset, bodyRaw, 0, bodyPos);

                        while (bodyPos < bodyRaw.Length)
                        {
                            int n = stream.Read(bodyRaw, bodyPos, bodyRaw.Length - bodyPos);
                            if (n <= 0) break;
                            bodyPos += n;
                        }
                        string bodyPart = bodyRaw.Length > 0 ? Encoding.UTF8.GetString(bodyRaw, 0, bodyPos) : "";

                        // Binary TTS endpoint
                        if (firstLine.StartsWith("POST /tts", StringComparison.OrdinalIgnoreCase) ||
                            firstLine.StartsWith("GET /tts", StringComparison.OrdinalIgnoreCase))
                        {
                            string ttsText = JsonMini.ReadJsonString(bodyPart, "text", "");
                            if (string.IsNullOrEmpty(ttsText))
                            {
                                var qm = Regex.Match(firstLine, @"text=([^&\s]+)");
                                if (qm.Success) ttsText = Uri.UnescapeDataString(qm.Groups[1].Value.Replace('+', ' '));
                            }
                            int vol = JsonMini.ReadJsonInt(bodyPart, "volume", 90);
                            byte[] wav = _host.AudioEngine.SynthesizeRussianWav(ttsText, vol);
                            WriteHttpResponse(stream, wav.Length > 0 ? "200 OK" : "204 No Content", "audio/wav", wav);
                            return;
                        }

                        string responseJson;
                        if (firstLine.StartsWith("GET /ping", StringComparison.OrdinalIgnoreCase) ||
                            firstLine.StartsWith("GET /status", StringComparison.OrdinalIgnoreCase))
                        {
                            var c = _host.CurrentColor;
                            var np = _host.AudioEngine.GetNowPlayingInfo();
                            int vol = _host.AudioEngine.GetMasterVolumePercent();
                            responseJson = string.Format(
                                "{{\"ok\":true,\"version\":\"{0}\",\"tag\":\"{1}\",\"monitors\":{2},\"hex\":\"#{3:X2}{4:X2}{5:X2}\",\"volume\":{6},\"playingTitle\":\"{7}\",\"playingApp\":\"{8}\"}}",
                                PcConfigStore.APP_VERSION,
                                JsonMini.Escape(PcConfigStore.UPDATE_TAG),
                                _host.Wallpaper.Monitors.Count,
                                c.R, c.G, c.B,
                                vol,
                                JsonMini.Escape(np.Title),
                                JsonMini.Escape(np.AppName));
                        }
                        else if (firstLine.StartsWith("GET /sync_state", StringComparison.OrdinalIgnoreCase))
                        {
                            var cvM = Regex.Match(firstLine, @"cv=(\d+)");
                            int clientCv = cvM.Success ? int.Parse(cvM.Groups[1].Value) : -1;
                            responseJson = BuildSyncStateJson(clientCv);
                        }
                        else if (firstLine.StartsWith("GET /nowplaying", StringComparison.OrdinalIgnoreCase))
                        {
                            var np = _host.AudioEngine.GetNowPlayingInfo();
                            int vol = _host.AudioEngine.GetMasterVolumePercent();
                            var mc = _host.AudioEngine.CurrentMusicColor;
                            responseJson = string.Format(
                                "{{\"ok\":true,\"title\":\"{0}\",\"artist\":\"{1}\",\"app\":\"{2}\",\"isPlaying\":{3},\"volumePct\":{4},\"bass\":{5},\"mid\":{6},\"high\":{7},\"r\":{8},\"g\":{9},\"b\":{10}}}",
                                JsonMini.Escape(np.Title),
                                JsonMini.Escape(np.Artist),
                                JsonMini.Escape(np.AppName),
                                np.IsPlaying ? "true" : "false",
                                vol,
                                _host.AudioEngine.BassPct,
                                _host.AudioEngine.MidPct,
                                _host.AudioEngine.HighPct,
                                mc.R, mc.G, mc.B);
                        }
                        else if (firstLine.StartsWith("POST /volume", StringComparison.OrdinalIgnoreCase))
                        {
                            int delta = JsonMini.ReadJsonInt(bodyPart, "delta", -9999);
                            int setVal = JsonMini.ReadJsonInt(bodyPart, "set", -1);
                            int nextVol = delta != -9999
                                ? _host.AudioEngine.SetOrAdjustMasterVolume(delta, true)
                                : (setVal >= 0 ? _host.AudioEngine.SetOrAdjustMasterVolume(setVal, false) : _host.AudioEngine.GetMasterVolumePercent());
                            _host.AppendLogAsync("Громкость ПК изменена с телефона: " + nextVol + "%");
                            responseJson = string.Format("{{\"ok\":true,\"volumePct\":{0}}}", nextVol);
                        }
                        else if (firstLine.StartsWith("GET /gemini_models", StringComparison.OrdinalIgnoreCase))
                        {
                            responseJson = ProxyGeminiModelsRequest(firstLine);
                        }
                        else if (firstLine.StartsWith("POST /gemini_proxy", StringComparison.OrdinalIgnoreCase))
                        {
                            responseJson = ProxyGeminiRequest(firstLine, bodyPart);
                        }
                        else if (firstLine.StartsWith("GET /phone_apps", StringComparison.OrdinalIgnoreCase))
                        {
                            var snap = _host.Config.GetPhoneAppsSnapshot();
                            var sb = new StringBuilder();
                            sb.AppendFormat("{{\"ok\":true,\"count\":{0},\"apps\":[", snap.Count);
                            for (int i = 0; i < snap.Count; i++)
                            {
                                if (i > 0) sb.Append(",");
                                sb.AppendFormat("{{\"package\":\"{0}\",\"label\":\"{1}\",\"isSystem\":{2}}}",
                                    JsonMini.Escape(snap[i].PackageName),
                                    JsonMini.Escape(snap[i].Label),
                                    snap[i].IsSystem ? "true" : "false");
                            }
                            sb.Append("]}");
                            responseJson = sb.ToString();
                        }
                        else if (firstLine.StartsWith("POST /phone_apps", StringComparison.OrdinalIgnoreCase))
                        {
                            var apps = new List<PhoneAppItem>();
                            foreach (string line in bodyPart.Split(new[] { '\n', '\r' }, StringSplitOptions.RemoveEmptyEntries))
                            {
                                string[] parts = line.Split('|');
                                if (parts.Length >= 2)
                                {
                                    apps.Add(new PhoneAppItem
                                    {
                                        PackageName = parts[0].Trim(),
                                        Label = parts[1].Trim(),
                                        IsSystem = parts.Length >= 3 && parts[2].Trim() == "1"
                                    });
                                }
                            }
                            _host.Config.SetPhoneApps(apps);
                            _host.OnPhoneAppsUpdated();
                            responseJson = string.Format("{{\"ok\":true,\"count\":{0}}}", apps.Count);
                        }
                        else if (firstLine.StartsWith("POST /config_from_phone", StringComparison.OrdinalIgnoreCase))
                        {
                            var cfg = _host.Config;
                            string dStyle = JsonMini.ReadJsonString(bodyPart, "designStyle", "");
                            string sMode = JsonMini.ReadJsonString(bodyPart, "syncSourceMode", "");
                            string iStyle = JsonMini.ReadJsonString(bodyPart, "iconStyle", "");
                            string fPreset = JsonMini.ReadJsonString(bodyPart, "fontPreset", "");
                            int iW = JsonMini.ReadJsonInt(bodyPart, "iconWidthDp", 0);
                            int iH = JsonMini.ReadJsonInt(bodyPart, "iconHeightDp", 0);
                            int fScale = JsonMini.ReadJsonInt(bodyPart, "fontSizeScalePct", 0);
                            string dnsHost = JsonMini.ReadJsonString(bodyPart, "privateDnsHost", "");
                            string wakeW = JsonMini.ReadJsonString(bodyPart, "wakeWords", "");
                            string gKey = JsonMini.ReadJsonString(bodyPart, "geminiApiKey", "");
                            string gModel = JsonMini.ReadJsonString(bodyPart, "geminiModel", "");
                            if (!string.IsNullOrEmpty(dStyle)) cfg.DesignStyle = dStyle;
                            if (!string.IsNullOrEmpty(sMode)) cfg.SyncSourceMode = sMode;
                            if (!string.IsNullOrEmpty(iStyle)) cfg.IconStyle = PcConfigStore.NormalizeIconStyle(iStyle);
                            if (iW >= 16) cfg.IconWidthDp = Math.Max(16, Math.Min(72, iW));
                            if (iH >= 16) cfg.IconHeightDp = Math.Max(16, Math.Min(72, iH));
                            if (!string.IsNullOrEmpty(fPreset)) cfg.FontPreset = PcConfigStore.NormalizeFontPreset(fPreset);
                            if (fScale >= 75) cfg.FontSizeScalePct = Math.Max(75, Math.Min(145, fScale));
                            if (!string.IsNullOrEmpty(dnsHost)) cfg.PrivateDnsHost = dnsHost;
                            if (!string.IsNullOrEmpty(wakeW)) cfg.WakeWords = wakeW;
                            if (!string.IsNullOrEmpty(gKey)) cfg.GeminiApiKey = gKey;
                            if (!string.IsNullOrEmpty(gModel)) cfg.GeminiModel = PcConfigStore.NormalizeGeminiModel(gModel);
                            if (bodyPart.Contains("\"privateDnsEnabled\""))
                            {
                                cfg.PrivateDnsEnabled = JsonMini.ReadJsonBool(bodyPart, "privateDnsEnabled", cfg.PrivateDnsEnabled);
                            }
                            cfg.SaveAndBumpVersion();
                            _host.OnPhoneConfigUpdated();
                            responseJson = "{\"ok\":true}";
                        }
                        else if (firstLine.StartsWith("GET /weather", StringComparison.OrdinalIgnoreCase))
                        {
                            responseJson = ProxyWeatherRequest(firstLine);
                        }
                        else if (firstLine.StartsWith("GET /geocode", StringComparison.OrdinalIgnoreCase))
                        {
                            responseJson = ProxyGeocodeRequest(firstLine);
                        }
                        else if (firstLine.StartsWith("POST /color", StringComparison.OrdinalIgnoreCase) ||
                                 firstLine.StartsWith("GET /color", StringComparison.OrdinalIgnoreCase))
                        {
                            Color parsed;
                            bool manualBypass = bodyPart.IndexOf("\"manual\":true", StringComparison.OrdinalIgnoreCase) >= 0
                                      || firstLine.IndexOf("manual=1", StringComparison.OrdinalIgnoreCase) >= 0;
                            if (TryParseColor(firstLine + " " + bodyPart, out parsed))
                            {
                                string src = (remoteIp == "127.0.0.1" || remoteIp == "::1")
                                    ? "USB ADB (Телефон)"
                                    : "Wi-Fi (" + remoteIp + ")";
                                bool accepted = _host.OnIncomingPhoneColor(parsed, src, manualBypass);
                                responseJson = string.Format(
                                    "{{\"ok\":true,\"skipped\":{0},\"applied\":\"#{1:X2}{2:X2}{3:X2}\",\"monitors\":{4}}}",
                                    accepted ? "false" : "true",
                                    parsed.R, parsed.G, parsed.B, _host.Wallpaper.Monitors.Count);
                            }
                            else
                            {
                                responseJson = "{\"ok\":false,\"error\":\"invalid_color\"}";
                            }
                        }
                        else
                        {
                            responseJson = "{\"ok\":true,\"service\":\"md3-ambient-sync\",\"version\":\"2.2.0\"}";
                        }

                        byte[] bodyBytes = Encoding.UTF8.GetBytes(responseJson);
                        WriteHttpResponse(stream, "200 OK", "application/json; charset=utf-8", bodyBytes);
                    }
                }
                catch { }
            }
        }

        private void HandleAudioStream(NetworkStream stream, CancellationToken token, string remoteIp)
        {
            long cursor = _host.AudioEngine.IncrementStreamClients();
            _host.AppendLogAsync("Телефон подключился к аудио-стриму ПК (" + remoteIp + ")");
            try
            {
                string hdr = "HTTP/1.1 200 OK\r\n"
                           + "Content-Type: audio/pcm\r\n"
                           + "Cache-Control: no-cache\r\n"
                           + "Connection: close\r\n\r\n";
                byte[] hdrBytes = Encoding.ASCII.GetBytes(hdr);
                stream.Write(hdrBytes, 0, hdrBytes.Length);
                stream.Flush();

                while (!token.IsCancellationRequested)
                {
                    byte[] chunk = _host.AudioEngine.ReadStreamChunk(ref cursor, 4096);
                    if (chunk.Length > 0)
                    {
                        stream.Write(chunk, 0, chunk.Length);
                        stream.Flush();
                    }
                    else
                    {
                        Thread.Sleep(24);
                    }
                }
            }
            catch { }
            finally
            {
                _host.AudioEngine.DecrementStreamClients();
                _host.AppendLogAsync("Аудио-стрим на динамик телефона остановлен.");
            }
        }

        private string BuildSyncStateJson(int clientCv)
        {
            var cfg = _host.Config;
            var np = _host.AudioEngine.GetNowPlayingInfo();
            int vol = _host.AudioEngine.GetMasterVolumePercent();
            Color active = _host.CurrentColor;
            var cmds = cfg.DrainCommands();
            bool includeWs = (clientCv != cfg.ConfigVersion);

            var sb = new StringBuilder(1024);
            sb.Append("{");
            sb.AppendFormat("\"ok\":true,\"version\":\"{0}\",\"configVersion\":{1},", PcConfigStore.APP_VERSION, cfg.ConfigVersion);
            sb.AppendFormat("\"designStyle\":\"{0}\",", JsonMini.Escape(cfg.DesignStyle));
            sb.AppendFormat("\"syncSourceMode\":\"{0}\",", JsonMini.Escape(cfg.SyncSourceMode));
            sb.AppendFormat("\"iconStyle\":\"{0}\",", JsonMini.Escape(PcConfigStore.NormalizeIconStyle(cfg.IconStyle)));
            sb.AppendFormat("\"iconWidthDp\":{0},", Math.Max(16, Math.Min(72, cfg.IconWidthDp)));
            sb.AppendFormat("\"iconHeightDp\":{0},", Math.Max(16, Math.Min(72, cfg.IconHeightDp)));
            sb.AppendFormat("\"fontPreset\":\"{0}\",", JsonMini.Escape(PcConfigStore.NormalizeFontPreset(cfg.FontPreset)));
            sb.AppendFormat("\"fontSizeScalePct\":{0},", Math.Max(75, Math.Min(145, cfg.FontSizeScalePct)));
            sb.AppendFormat("\"geminiApiKey\":\"{0}\",", JsonMini.Escape(cfg.GeminiApiKey));
            sb.AppendFormat("\"geminiModel\":\"{0}\",", JsonMini.Escape(PcConfigStore.NormalizeGeminiModel(cfg.GeminiModel)));
            sb.AppendFormat("\"wakeWords\":\"{0}\",", JsonMini.Escape(cfg.WakeWords));
            sb.AppendFormat("\"privateDnsHost\":\"{0}\",", JsonMini.Escape(cfg.PrivateDnsHost));
            sb.AppendFormat("\"privateDnsEnabled\":{0},", cfg.PrivateDnsEnabled ? "true" : "false");
            sb.AppendFormat("\"pcVolume\":{0},", vol);
            sb.AppendFormat("\"playingTitle\":\"{0}\",", JsonMini.Escape(np.Title));
            sb.AppendFormat("\"playingArtist\":\"{0}\",", JsonMini.Escape(np.Artist));
            sb.AppendFormat("\"playingApp\":\"{0}\",", JsonMini.Escape(np.AppName));
            sb.AppendFormat("\"isPlaying\":{0},", np.IsPlaying ? "true" : "false");
            sb.AppendFormat("\"bass\":{0},\"mid\":{1},\"high\":{2},", _host.AudioEngine.BassPct, _host.AudioEngine.MidPct, _host.AudioEngine.HighPct);
            sb.AppendFormat("\"r\":{0},\"g\":{1},\"b\":{2},\"colorHex\":\"#{3:X2}{4:X2}{5:X2}\",", active.R, active.G, active.B, active.R, active.G, active.B);
            sb.AppendFormat("\"openRgbCount\":{0},\"openRgbStatus\":\"{1}\",", _host.OpenRgb.ControllerCount, JsonMini.Escape(_host.OpenRgb.StatusText));

            sb.Append("\"commands\":[");
            for (int i = 0; i < cmds.Count; i++)
            {
                if (i > 0) sb.Append(",");
                sb.AppendFormat("{{\"id\":{0},\"action\":\"{1}\",\"target\":\"{2}\",\"extra\":\"{3}\"}}",
                    cmds[i].Id,
                    JsonMini.Escape(cmds[i].Action),
                    JsonMini.Escape(cmds[i].Target),
                    JsonMini.Escape(cmds[i].Extra));
            }
            sb.Append("]");
            if (includeWs)
            {
                sb.Append(",\"workspaces\":").Append(cfg.BuildWorkspacesJsonArray());
            }
            sb.Append("}");
            return sb.ToString();
        }

        public static List<string> FetchGeminiModelsFromApi(string key, out string errorMsg)
        {
            errorMsg = "";
            var result = new List<string>();
            if (string.IsNullOrWhiteSpace(key))
            {
                errorMsg = "Токен Gemini API не задан";
                return result;
            }
            try
            {
                string url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100&key=" + Uri.EscapeDataString(key.Trim());
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
                var req = (HttpWebRequest)WebRequest.Create(url);
                req.Method = "GET";
                req.Timeout = 10000;
                string raw;
                using (var resp = (HttpWebResponse)req.GetResponse())
                using (var sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
                {
                    raw = sr.ReadToEnd();
                }

                // Parse each model object containing "name": "models/..." and "supportedGenerationMethods"
                var itemMatches = Regex.Matches(raw, "\\{\\s*\"name\"\\s*:\\s*\"([^\"]+)\"[\\s\\S]*?\\}(?=\\s*,\\s*\\{\\s*\"name\"|\\s*\\])");
                var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                foreach (Match im in itemMatches)
                {
                    string obj = im.Value;
                    string rawName = im.Groups[1].Value;
                    if (obj.Contains("\"supportedGenerationMethods\"") && !obj.Contains("\"generateContent\"")) continue;
                    string id = rawName.StartsWith("models/", StringComparison.OrdinalIgnoreCase)
                        ? rawName.Substring("models/".Length).Trim() : rawName.Trim();
                    string lower = id.ToLowerInvariant();
                    if (!lower.StartsWith("gemini-")) continue;
                    if (lower.Contains("embedding") || lower.Contains("imagen") || lower.Contains("veo")
                        || lower.Contains("robotics") || lower.Contains("-tts")) continue;
                    if (seen.Add(id)) result.Add(id);
                }
            }
            catch (WebException we)
            {
                try
                {
                    if (we.Response != null)
                    {
                        using (var sr = new StreamReader(we.Response.GetResponseStream(), Encoding.UTF8))
                            errorMsg = sr.ReadToEnd();
                    }
                }
                catch { }
                if (string.IsNullOrEmpty(errorMsg)) errorMsg = we.Message;
            }
            catch (Exception ex)
            {
                errorMsg = ex.Message;
            }
            return result;
        }

        private string ProxyGeminiModelsRequest(string firstLine)
        {
            string key = _host.Config.GeminiApiKey;
            var km = Regex.Match(firstLine, @"key=([^&\s]+)");
            if (km.Success && !string.IsNullOrEmpty(km.Groups[1].Value))
            {
                key = Uri.UnescapeDataString(km.Groups[1].Value);
            }
            string err;
            var models = FetchGeminiModelsFromApi(key, out err);
            if (models.Count == 0 && !string.IsNullOrEmpty(err))
            {
                return "{\"ok\":false,\"error\":\"" + JsonMini.Escape(err) + "\",\"models\":[]}";
            }
            var sb = new StringBuilder();
            sb.Append("{\"ok\":true,\"models\":[");
            for (int i = 0; i < models.Count; i++)
            {
                if (i > 0) sb.Append(",");
                sb.AppendFormat("\"{0}\"", JsonMini.Escape(models[i]));
            }
            sb.Append("]}");
            return sb.ToString();
        }

        private string ProxyGeminiRequest(string firstLine, string bodyPart)
        {
            try
            {
                string key = _host.Config.GeminiApiKey;
                var km = Regex.Match(firstLine, @"key=([^&\s]+)");
                if (km.Success && !string.IsNullOrEmpty(km.Groups[1].Value))
                {
                    key = Uri.UnescapeDataString(km.Groups[1].Value);
                }
                if (string.IsNullOrEmpty(key))
                {
                    return "{\"error\":{\"message\":\"Токен Gemini API не задан\"}}";
                }
                string model = PcConfigStore.NormalizeGeminiModel(_host.Config.GeminiModel);
                var mm = Regex.Match(firstLine, @"model=([A-Za-z0-9\-\._]+)");
                if (mm.Success) model = PcConfigStore.NormalizeGeminiModel(mm.Groups[1].Value);

                string url = "https://generativelanguage.googleapis.com/v1beta/models/" + Uri.EscapeDataString(model) + ":generateContent?key=" + Uri.EscapeDataString(key);
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
                var req = (HttpWebRequest)WebRequest.Create(url);
                req.Method = "POST";
                req.ContentType = "application/json; charset=utf-8";
                req.Timeout = 16000;
                byte[] payload = Encoding.UTF8.GetBytes(bodyPart);
                req.ContentLength = payload.Length;
                using (var rs = req.GetRequestStream())
                {
                    rs.Write(payload, 0, payload.Length);
                }
                using (var resp = (HttpWebResponse)req.GetResponse())
                using (var sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
                {
                    return sr.ReadToEnd();
                }
            }
            catch (WebException we)
            {
                try
                {
                    if (we.Response != null)
                    {
                        using (var sr = new StreamReader(we.Response.GetResponseStream(), Encoding.UTF8))
                        {
                            return sr.ReadToEnd();
                        }
                    }
                }
                catch { }
                return "{\"error\":{\"message\":\"" + JsonMini.Escape(we.Message) + "\"}}";
            }
            catch (Exception ex)
            {
                return "{\"error\":{\"message\":\"" + JsonMini.Escape(ex.Message) + "\"}}";
            }
        }

        private static string ProxyWeatherRequest(string firstLine)
        {
            try
            {
                var latM = Regex.Match(firstLine, @"lat=([\-0-9\.]+)");
                var lonM = Regex.Match(firstLine, @"lon=([\-0-9\.]+)");
                string lat = latM.Success ? latM.Groups[1].Value : "55.7558";
                string lon = lonM.Success ? lonM.Groups[1].Value : "37.6173";
                string url = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                    + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,is_day"
                    + "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=4";
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
                using (var wc = new WebClient { Encoding = Encoding.UTF8 })
                {
                    return wc.DownloadString(url);
                }
            }
            catch { return "{\"ok\":false}"; }
        }

        private static string ProxyGeocodeRequest(string firstLine)
        {
            try
            {
                var qM = Regex.Match(firstLine, @"q=([^&\s]+)");
                string q = qM.Success ? qM.Groups[1].Value : "Moscow";
                string url = "https://geocoding-api.open-meteo.com/v1/search?name=" + q + "&count=10&language=ru&format=json";
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
                using (var wc = new WebClient { Encoding = Encoding.UTF8 })
                {
                    return wc.DownloadString(url);
                }
            }
            catch { return "{\"results\":[]}"; }
        }

        private void RunUdpDiscoveryLoop(CancellationToken token)
        {
            try
            {
                _udpServer = new UdpClient(_udpPort);
                var ep = new IPEndPoint(IPAddress.Any, 0);
                while (!token.IsCancellationRequested)
                {
                    byte[] data = _udpServer.Receive(ref ep);
                    string msg = Encoding.UTF8.GetString(data);
                    if (msg.StartsWith("MDSYNC_DISCOVER", StringComparison.Ordinal))
                    {
                        string reply = "MDSYNC_HERE:" + _httpPort + ":" + Environment.MachineName;
                        byte[] replyBytes = Encoding.UTF8.GetBytes(reply);
                        _udpServer.Send(replyBytes, replyBytes.Length, ep);
                    }
                }
            }
            catch { }
        }

        private static void WriteHttpResponse(NetworkStream stream, string status, string contentType, byte[] bodyBytes)
        {
            string header = "HTTP/1.1 " + status + "\r\n"
                          + "Content-Type: " + contentType + "\r\n"
                          + "Content-Length: " + bodyBytes.Length + "\r\n"
                          + "Connection: close\r\n\r\n";
            byte[] headerBytes = Encoding.ASCII.GetBytes(header);
            stream.Write(headerBytes, 0, headerBytes.Length);
            if (bodyBytes.Length > 0) stream.Write(bodyBytes, 0, bodyBytes.Length);
            stream.Flush();
        }

        private static int FindHeaderEnd(byte[] buf, int len)
        {
            for (int i = 0; i <= len - 4; i++)
            {
                if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n') return i;
            }
            return -1;
        }

        public static bool TryParseColor(string input, out Color color)
        {
            color = Color.Empty;
            var rm = Regex.Match(input, "\"r\"\\s*:\\s*(\\d+)");
            var gm = Regex.Match(input, "\"g\"\\s*:\\s*(\\d+)");
            var bm = Regex.Match(input, "\"b\"\\s*:\\s*(\\d+)");
            if (rm.Success && gm.Success && bm.Success)
            {
                int r = Math.Min(255, Math.Max(0, int.Parse(rm.Groups[1].Value)));
                int g = Math.Min(255, Math.Max(0, int.Parse(gm.Groups[1].Value)));
                int b = Math.Min(255, Math.Max(0, int.Parse(bm.Groups[1].Value)));
                color = Color.FromArgb(r, g, b);
                return true;
            }

            var hm = Regex.Match(input, @"#?([0-9A-Fa-f]{6})");
            if (hm.Success)
            {
                string hex = hm.Groups[1].Value;
                int r = Convert.ToInt32(hex.Substring(0, 2), 16);
                int g = Convert.ToInt32(hex.Substring(2, 2), 16);
                int b = Convert.ToInt32(hex.Substring(4, 2), 16);
                color = Color.FromArgb(r, g, b);
                return true;
            }
            return false;
        }
    }
}
