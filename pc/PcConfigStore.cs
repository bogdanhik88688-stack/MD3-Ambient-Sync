using System;
using System.Collections.Generic;
using System.IO;
using System.Text;

namespace AmbientSyncPC
{
    public class CustomWorkspaceItem
    {
        public string Id = "";
        public string Title = "";
        public string Icon = "code";
        public string Language = "html_js";
        public string Code = "";
        public int IconWidthDp = 0;
        public int IconHeightDp = 0;
        public bool Enabled = true;
    }

    public class PhoneCommandItem
    {
        public long Id;
        public string Action = "";
        public string Target = "";
        public string Extra = "";
    }

    public class PhoneAppItem
    {
        public string PackageName = "";
        public string Label = "";
        public bool IsSystem = false;
    }

    public static class JsonMini
    {
        public static string Escape(string s)
        {
            if (string.IsNullOrEmpty(s)) return "";
            var sb = new StringBuilder(s.Length + 16);
            foreach (char c in s)
            {
                switch (c)
                {
                    case '\\': sb.Append("\\\\"); break;
                    case '"': sb.Append("\\\""); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\t': sb.Append("\\t"); break;
                    default:
                        if (c < 32) sb.AppendFormat("\\u{0:X4}", (int)c);
                        else sb.Append(c);
                        break;
                }
            }
            return sb.ToString();
        }

        public static string Unescape(string s)
        {
            if (string.IsNullOrEmpty(s)) return "";
            var sb = new StringBuilder(s.Length);
            for (int i = 0; i < s.Length; i++)
            {
                char c = s[i];
                if (c == '\\' && i + 1 < s.Length)
                {
                    char n = s[++i];
                    switch (n)
                    {
                        case '\\': sb.Append('\\'); break;
                        case '"': sb.Append('"'); break;
                        case '/': sb.Append('/'); break;
                        case 'r': sb.Append('\r'); break;
                        case 'n': sb.Append('\n'); break;
                        case 't': sb.Append('\t'); break;
                        case 'u':
                            if (i + 4 < s.Length)
                            {
                                int code;
                                if (int.TryParse(s.Substring(i + 1, 4), System.Globalization.NumberStyles.HexNumber, null, out code))
                                {
                                    sb.Append((char)code);
                                    i += 4;
                                }
                            }
                            break;
                        default: sb.Append(n); break;
                    }
                }
                else
                {
                    sb.Append(c);
                }
            }
            return sb.ToString();
        }

        public static string ReadJsonString(string json, string key, string defVal)
        {
            if (string.IsNullOrEmpty(json)) return defVal;
            string pat = "\"" + key + "\"";
            int idx = json.IndexOf(pat, StringComparison.Ordinal);
            if (idx < 0) return defVal;
            int colon = json.IndexOf(':', idx + pat.Length);
            if (colon < 0) return defVal;
            int i = colon + 1;
            while (i < json.Length && char.IsWhiteSpace(json[i])) i++;
            if (i >= json.Length || json[i] != '"') return defVal;
            i++;
            var sb = new StringBuilder();
            while (i < json.Length)
            {
                char c = json[i++];
                if (c == '"') return Unescape(sb.ToString());
                if (c == '\\' && i < json.Length)
                {
                    sb.Append(c);
                    sb.Append(json[i++]);
                }
                else
                {
                    sb.Append(c);
                }
            }
            return defVal;
        }

        public static bool ReadJsonBool(string json, string key, bool defVal)
        {
            if (string.IsNullOrEmpty(json)) return defVal;
            string pat = "\"" + key + "\"";
            int idx = json.IndexOf(pat, StringComparison.Ordinal);
            if (idx < 0) return defVal;
            int colon = json.IndexOf(':', idx + pat.Length);
            if (colon < 0) return defVal;
            string rest = json.Substring(colon + 1).TrimStart();
            if (rest.StartsWith("true", StringComparison.OrdinalIgnoreCase)) return true;
            if (rest.StartsWith("false", StringComparison.OrdinalIgnoreCase)) return false;
            return defVal;
        }

        public static int ReadJsonInt(string json, string key, int defVal)
        {
            if (string.IsNullOrEmpty(json)) return defVal;
            string pat = "\"" + key + "\"";
            int idx = json.IndexOf(pat, StringComparison.Ordinal);
            if (idx < 0) return defVal;
            int colon = json.IndexOf(':', idx + pat.Length);
            if (colon < 0) return defVal;
            int i = colon + 1;
            while (i < json.Length && char.IsWhiteSpace(json[i])) i++;
            int start = i;
            if (i < json.Length && (json[i] == '-' || json[i] == '+')) i++;
            while (i < json.Length && char.IsDigit(json[i])) i++;
            int parsed;
            if (i > start && int.TryParse(json.Substring(start, i - start), out parsed)) return parsed;
            return defVal;
        }
    }

    public sealed class PcConfigStore
    {
        public const string APP_VERSION = "2.2.0";
        public const string UPDATE_TAG = "2.2.0-мега-апдейт";

        private readonly string _configDir;
        private readonly string _configPath;
        private readonly string _workspacesPath;
        private readonly object _lock = new object();

        public string DesignStyle = "LIQUID_GLASS"; // MD3_EXPRESSIVE or LIQUID_GLASS
        public string SyncSourceMode = "CAMERA";    // CAMERA, PC_MUSIC, OPENRGB_BLE
        public string MusicPalette = "WINTER_AURORA"; // WINTER_AURORA, NEON_CLUB, WARM_LOFI, CYBER_ICE
        public int MusicSensitivity = 3;
        public string IconStyle = "MD3";            // MD3, NOTHING, IOS
        public int IconWidthDp = 28;                // 16..56
        public int IconHeightDp = 28;               // 16..56
        public string FontPreset = "DEFAULT";       // DEFAULT, ROUNDED, MONO, SERIF, CONDENSED, CUSTOM
        public int FontSizeScalePct = 100;          // 75..145
        public string GeminiApiKey = "";
        public string GeminiModel = "gemini-2.5-flash";
        public string WakeWords = "гемини, джемини, гугл, окей гугл, эй гугл, ассистент, нолли";
        public string PrivateDnsHost = "xbox-dns.ru";
        public bool PrivateDnsEnabled = false;
        public string OpenRgbHost = "127.0.0.1";
        public int OpenRgbPort = 6742;
        public string OpenRgbDirection = "MIRROR_TO_OPENRGB"; // MIRROR_TO_OPENRGB or READ_FROM_OPENRGB
        public int ConfigVersion = 1;

        public readonly List<CustomWorkspaceItem> Workspaces = new List<CustomWorkspaceItem>();
        public readonly Queue<PhoneCommandItem> CommandQueue = new Queue<PhoneCommandItem>();
        public readonly List<PhoneAppItem> PhoneApps = new List<PhoneAppItem>();
        private long _nextCmdId = 1;

        public PcConfigStore(string appDataRoot)
        {
            _configDir = appDataRoot;
            Directory.CreateDirectory(_configDir);
            _configPath = Path.Combine(_configDir, "pc_config_v218.json");
            _workspacesPath = Path.Combine(_configDir, "pc_workspaces.txt");
            Load();
        }

        public void Load()
        {
            lock (_lock)
            {
                if (File.Exists(_configPath))
                {
                    try
                    {
                        string raw = File.ReadAllText(_configPath, Encoding.UTF8);
                        DesignStyle = JsonMini.ReadJsonString(raw, "designStyle", DesignStyle);
                        SyncSourceMode = JsonMini.ReadJsonString(raw, "syncSourceMode", SyncSourceMode);
                        MusicPalette = JsonMini.ReadJsonString(raw, "musicPalette", MusicPalette);
                        MusicSensitivity = Math.Max(1, Math.Min(5, JsonMini.ReadJsonInt(raw, "musicSensitivity", 3)));
                        IconStyle = NormalizeIconStyle(JsonMini.ReadJsonString(raw, "iconStyle", IconStyle));
                        IconWidthDp = Math.Max(16, Math.Min(72, JsonMini.ReadJsonInt(raw, "iconWidthDp", IconWidthDp)));
                        IconHeightDp = Math.Max(16, Math.Min(72, JsonMini.ReadJsonInt(raw, "iconHeightDp", IconHeightDp)));
                        FontPreset = NormalizeFontPreset(JsonMini.ReadJsonString(raw, "fontPreset", FontPreset));
                        FontSizeScalePct = Math.Max(75, Math.Min(145, JsonMini.ReadJsonInt(raw, "fontSizeScalePct", FontSizeScalePct)));
                        GeminiApiKey = JsonMini.ReadJsonString(raw, "geminiApiKey", "");
                        GeminiModel = NormalizeGeminiModel(JsonMini.ReadJsonString(raw, "geminiModel", GeminiModel));
                        WakeWords = JsonMini.ReadJsonString(raw, "wakeWords", WakeWords);
                        PrivateDnsHost = JsonMini.ReadJsonString(raw, "privateDnsHost", "xbox-dns.ru");
                        PrivateDnsEnabled = JsonMini.ReadJsonBool(raw, "privateDnsEnabled", false);
                        OpenRgbHost = JsonMini.ReadJsonString(raw, "openRgbHost", "127.0.0.1");
                        OpenRgbPort = JsonMini.ReadJsonInt(raw, "openRgbPort", 6742);
                        OpenRgbDirection = JsonMini.ReadJsonString(raw, "openRgbDirection", "MIRROR_TO_OPENRGB");
                        ConfigVersion = Math.Max(1, JsonMini.ReadJsonInt(raw, "configVersion", 1));
                    }
                    catch { }
                }

                Workspaces.Clear();
                if (File.Exists(_workspacesPath))
                {
                    try
                    {
                        string[] blocks = File.ReadAllText(_workspacesPath, Encoding.UTF8)
                            .Split(new[] { "\n---WS_SPLIT---\n" }, StringSplitOptions.RemoveEmptyEntries);
                        foreach (string b in blocks)
                        {
                            string id = JsonMini.ReadJsonString(b, "id", "");
                            string title = JsonMini.ReadJsonString(b, "title", "Виджет");
                            string icon = JsonMini.ReadJsonString(b, "icon", "snow");
                            string lang = JsonMini.ReadJsonString(b, "language", "html_js");
                            string code = JsonMini.ReadJsonString(b, "code", "");
                            int iw = Math.Max(0, Math.Min(72, JsonMini.ReadJsonInt(b, "iconWidthDp", 0)));
                            int ih = Math.Max(0, Math.Min(72, JsonMini.ReadJsonInt(b, "iconHeightDp", 0)));
                            bool enabled = JsonMini.ReadJsonBool(b, "enabled", true);
                            if (!string.IsNullOrEmpty(id))
                            {
                                Workspaces.Add(new CustomWorkspaceItem
                                {
                                    Id = id,
                                    Title = title,
                                    Icon = icon,
                                    Language = lang,
                                    Code = code,
                                    IconWidthDp = iw,
                                    IconHeightDp = ih,
                                    Enabled = enabled
                                });
                            }
                        }
                    }
                    catch { }
                }

                if (Workspaces.Count == 0)
                {
                    Workspaces.Add(CreateTemplate("winter_aurora"));
                    SaveWorkspacesLocked();
                }
            }
        }

        public void SaveAndBumpVersion()
        {
            lock (_lock)
            {
                ConfigVersion++;
                SaveConfigLocked();
                SaveWorkspacesLocked();
            }
        }

        public static string NormalizeIconStyle(string raw)
        {
            if (string.IsNullOrWhiteSpace(raw)) return "MD3";
            string s = raw.Trim().ToUpperInvariant();
            if (s == "NOTHING" || s == "IOS") return s;
            return "MD3";
        }

        public static string NormalizeFontPreset(string raw)
        {
            if (string.IsNullOrWhiteSpace(raw)) return "DEFAULT";
            string s = raw.Trim().ToUpperInvariant();
            if (s == "ROUNDED" || s == "MONO" || s == "SERIF" || s == "CONDENSED" || s == "CUSTOM") return s;
            return "DEFAULT";
        }

        public static string NormalizeGeminiModel(string raw)
        {
            if (string.IsNullOrWhiteSpace(raw)) return "gemini-2.5-flash";
            string m = raw.Trim();
            if (m.StartsWith("models/", StringComparison.OrdinalIgnoreCase))
            {
                m = m.Substring("models/".Length).Trim();
            }
            if (string.IsNullOrEmpty(m) || string.Equals(m, "gemini-3.5-flash", StringComparison.OrdinalIgnoreCase))
            {
                return "gemini-2.5-flash";
            }
            return m;
        }

        private void SaveConfigLocked()
        {
            var sb = new StringBuilder();
            sb.Append("{\n");
            sb.AppendFormat("  \"designStyle\": \"{0}\",\n", JsonMini.Escape(DesignStyle));
            sb.AppendFormat("  \"syncSourceMode\": \"{0}\",\n", JsonMini.Escape(SyncSourceMode));
            sb.AppendFormat("  \"musicPalette\": \"{0}\",\n", JsonMini.Escape(MusicPalette));
            sb.AppendFormat("  \"musicSensitivity\": {0},\n", MusicSensitivity);
            sb.AppendFormat("  \"iconStyle\": \"{0}\",\n", JsonMini.Escape(NormalizeIconStyle(IconStyle)));
            sb.AppendFormat("  \"iconWidthDp\": {0},\n", Math.Max(16, Math.Min(72, IconWidthDp)));
            sb.AppendFormat("  \"iconHeightDp\": {0},\n", Math.Max(16, Math.Min(72, IconHeightDp)));
            sb.AppendFormat("  \"fontPreset\": \"{0}\",\n", JsonMini.Escape(NormalizeFontPreset(FontPreset)));
            sb.AppendFormat("  \"fontSizeScalePct\": {0},\n", Math.Max(75, Math.Min(145, FontSizeScalePct)));
            sb.AppendFormat("  \"geminiApiKey\": \"{0}\",\n", JsonMini.Escape(GeminiApiKey));
            sb.AppendFormat("  \"geminiModel\": \"{0}\",\n", JsonMini.Escape(NormalizeGeminiModel(GeminiModel)));
            sb.AppendFormat("  \"wakeWords\": \"{0}\",\n", JsonMini.Escape(WakeWords));
            sb.AppendFormat("  \"privateDnsHost\": \"{0}\",\n", JsonMini.Escape(PrivateDnsHost));
            sb.AppendFormat("  \"privateDnsEnabled\": {0},\n", PrivateDnsEnabled ? "true" : "false");
            sb.AppendFormat("  \"openRgbHost\": \"{0}\",\n", JsonMini.Escape(OpenRgbHost));
            sb.AppendFormat("  \"openRgbPort\": {0},\n", OpenRgbPort);
            sb.AppendFormat("  \"openRgbDirection\": \"{0}\",\n", JsonMini.Escape(OpenRgbDirection));
            sb.AppendFormat("  \"configVersion\": {0}\n", ConfigVersion);
            sb.Append("}\n");
            File.WriteAllText(_configPath, sb.ToString(), Encoding.UTF8);
        }

        private void SaveWorkspacesLocked()
        {
            var sb = new StringBuilder();
            for (int i = 0; i < Workspaces.Count; i++)
            {
                var w = Workspaces[i];
                if (i > 0) sb.Append("\n---WS_SPLIT---\n");
                sb.Append("{");
                sb.AppendFormat("\"id\":\"{0}\",", JsonMini.Escape(w.Id));
                sb.AppendFormat("\"title\":\"{0}\",", JsonMini.Escape(w.Title));
                sb.AppendFormat("\"icon\":\"{0}\",", JsonMini.Escape(w.Icon));
                sb.AppendFormat("\"language\":\"{0}\",", JsonMini.Escape(w.Language));
                sb.AppendFormat("\"iconWidthDp\":{0},", Math.Max(0, Math.Min(72, w.IconWidthDp)));
                sb.AppendFormat("\"iconHeightDp\":{0},", Math.Max(0, Math.Min(72, w.IconHeightDp)));
                sb.AppendFormat("\"enabled\":{0},", w.Enabled ? "true" : "false");
                sb.AppendFormat("\"code\":\"{0}\"", JsonMini.Escape(w.Code));
                sb.Append("}");
            }
            File.WriteAllText(_workspacesPath, sb.ToString(), Encoding.UTF8);
        }

        public void EnqueuePhoneCommand(string action, string target, string extra)
        {
            lock (_lock)
            {
                if (CommandQueue.Count > 24) CommandQueue.Dequeue();
                CommandQueue.Enqueue(new PhoneCommandItem
                {
                    Id = _nextCmdId++,
                    Action = action ?? "",
                    Target = target ?? "",
                    Extra = extra ?? ""
                });
            }
        }

        public List<PhoneCommandItem> DrainCommands()
        {
            lock (_lock)
            {
                var list = new List<PhoneCommandItem>();
                while (CommandQueue.Count > 0) list.Add(CommandQueue.Dequeue());
                return list;
            }
        }

        public void SetPhoneApps(List<PhoneAppItem> apps)
        {
            lock (_lock)
            {
                PhoneApps.Clear();
                PhoneApps.AddRange(apps);
            }
        }

        public List<PhoneAppItem> GetPhoneAppsSnapshot()
        {
            lock (_lock)
            {
                return new List<PhoneAppItem>(PhoneApps);
            }
        }

        public string BuildWorkspacesJsonArray()
        {
            lock (_lock)
            {
                var sb = new StringBuilder("[");
                for (int i = 0; i < Workspaces.Count; i++)
                {
                    var w = Workspaces[i];
                    if (i > 0) sb.Append(",");
                    sb.Append("{");
                    sb.AppendFormat("\"id\":\"{0}\",", JsonMini.Escape(w.Id));
                    sb.AppendFormat("\"title\":\"{0}\",", JsonMini.Escape(w.Title));
                    sb.AppendFormat("\"icon\":\"{0}\",", JsonMini.Escape(w.Icon));
                    sb.AppendFormat("\"language\":\"{0}\",", JsonMini.Escape(w.Language));
                    sb.AppendFormat("\"enabled\":{0},", w.Enabled ? "true" : "false");
                    sb.AppendFormat("\"code\":\"{0}\"", JsonMini.Escape(w.Code));
                    sb.Append("}");
                }
                sb.Append("]");
                return sb.ToString();
            }
        }

        public static CustomWorkspaceItem CreateTemplate(string key)
        {
            switch (key)
            {
                case "music_viz":
                    return new CustomWorkspaceItem
                    {
                        Id = "ws_music_" + (DateTime.UtcNow.Ticks % 100000),
                        Title = "Музыка и Эквалайзер",
                        Icon = "music",
                        Language = "html_js",
                        Enabled = true,
                        Code =
@"<!DOCTYPE html>
<html><head><meta charset='utf-8'>
<style>
  body { margin:0; padding:14px; color:#fff; font-family:sans-serif; background:transparent; }
  .glass { background:rgba(255,255,255,0.11); border:1.5px solid rgba(255,255,255,0.28); border-radius:22px; padding:16px; }
  .title { font-size:20px; font-weight:800; }
  .sub { font-size:13px; color:#C4F1FF; margin-top:4px; }
  .bars { display:flex; align-items:flex-end; gap:8px; height:96px; margin-top:16px; }
  .bar { flex:1; border-radius:8px; background:linear-gradient(180deg,#80ED99,#00E5FF); transition:height 90ms; min-height:10px; }
  .btn { margin-top:14px; padding:10px 14px; border-radius:14px; border:0; background:#7CEEFF; color:#08161C; font-weight:700; font-size:13px; }
</style></head>
<body>
  <div class='glass'>
    <div class='title' id='trk'>Ожидание музыки с ПК...</div>
    <div class='sub' id='app'>Запустите любой плеер на Windows</div>
    <div class='bars' id='bars'></div>
    <button class='btn' onclick=""AmbientSync.togglePcSpeaker()"">Музыка ПК на телефон</button>
    <button class='btn' style='margin-left:8px;background:#D0BCFF' onclick=""AmbientSync.wakeAssistant()"">Спросить Gemini</button>
  </div>
  <script>
    const barsEl = document.getElementById('bars');
    for (let i = 0; i < 12; i++) { const d = document.createElement('div'); d.className='bar'; barsEl.appendChild(d); }
    window.onAmbientSyncData = function(s) {
      document.getElementById('trk').textContent = s.musicTitle ? (s.musicArtist ? s.musicArtist + ' — ' + s.musicTitle : s.musicTitle) : 'Нет активного трека';
      document.getElementById('app').textContent = (s.musicApp || 'ПК') + ' • Громкость ' + s.pcVolume + '% • ' + s.time;
      const kids = barsEl.children;
      const vals = [s.bass, s.mid, s.high];
      for (let i = 0; i < kids.length; i++) {
        const v = vals[i % 3] || 15;
        const h = Math.max(10, Math.min(94, v + ((i * 17 + s.sec * 9) % 24)));
        kids[i].style.height = h + 'px';
        kids[i].style.background = 'linear-gradient(180deg,' + s.colorHex + ',#7CEEFF)';
      }
    };
  </script>
</body></html>"
                    };

                case "nollie_panel":
                    return new CustomWorkspaceItem
                    {
                        Id = "ws_nollie_" + (DateTime.UtcNow.Ticks % 100000),
                        Title = "Пульт Nollie / OpenRGB",
                        Icon = "rgb",
                        Language = "html_js",
                        Enabled = true,
                        Code =
@"<!DOCTYPE html>
<html><head><meta charset='utf-8'>
<style>
  body { margin:0; padding:14px; color:#fff; font-family:sans-serif; background:transparent; }
  .card { background:rgba(255,255,255,0.10); border:1.5px solid rgba(255,255,255,0.28); border-radius:22px; padding:16px; }
  .grid { display:grid; grid-template-columns:repeat(4,1fr); gap:10px; margin-top:12px; }
  .pad { padding:14px 8px; border-radius:16px; border:1px solid rgba(255,255,255,0.3); color:#fff; font-weight:700; text-align:center; }
</style></head>
<body>
  <div class='card'>
    <div style='font-size:18px;font-weight:800'>Nollie + OpenRGB & BLE <span id='hex'>#6750A4</span></div>
    <div style='font-size:13px;opacity:0.85;margin-top:4px' id='st'>Быстрое управление без сканирования камеры</div>
    <div class='grid'>
      <div class='pad' style='background:#0099CC' onclick=""AmbientSync.setColor('#00E5FF')"">Лёд</div>
      <div class='pad' style='background:#7B1FA2' onclick=""AmbientSync.setColor('#AA66FF')"">Неон</div>
      <div class='pad' style='background:#C2185B' onclick=""AmbientSync.setColor('#FF2A85')"">Кибер</div>
      <div class='pad' style='background:#00897B' onclick=""AmbientSync.setColor('#00E676')"">Сияние</div>
    </div>
  </div>
  <script>
    window.onAmbientSyncData = function(s) {
      document.getElementById('hex').textContent = s.colorHex;
      document.getElementById('st').textContent = 'Источник: ' + s.syncSource + ' • OpenRGB устройств: ' + s.openRgbCount;
    };
  </script>
</body></html>"
                    };

                case "gemini_widget":
                    return new CustomWorkspaceItem
                    {
                        Id = "ws_gemini_" + (DateTime.UtcNow.Ticks % 100000),
                        Title = "Терминал Gemini AI",
                        Icon = "voice",
                        Language = "html_js",
                        Enabled = true,
                        Code =
@"<!DOCTYPE html>
<html><head><meta charset='utf-8'>
<style>
  body { margin:0; padding:14px; color:#fff; font-family:sans-serif; background:transparent; }
  .card { background:rgba(255,255,255,0.12); border:1.5px solid rgba(255,255,255,0.3); border-radius:22px; padding:14px; }
  .row { display:flex; gap:8px; margin-top:10px; }
  input { flex:1; padding:10px 12px; border-radius:14px; border:1px solid rgba(255,255,255,0.3); background:rgba(0,0,0,0.28); color:#fff; font-size:14px; }
  button { padding:10px 14px; border-radius:14px; border:0; background:#7CEEFF; color:#041A21; font-weight:800; }
  .ans { margin-top:10px; font-size:14px; line-height:1.35; color:#E8F9FF; min-height:48px; }
</style></head>
<body>
  <div class='card'>
    <div style='font-weight:800;font-size:17px'>Быстрый запрос к Gemini AI</div>
    <div class='row'>
      <input id='q' placeholder='Спроси что-нибудь или скажи «Окей Гугл»...' />
      <button onclick=""sendQ()"">Спросить</button>
    </div>
    <div class='ans' id='ans'>Нажмите «Спросить» или кнопку микрофона.</div>
  </div>
  <script>
    function sendQ() {
      const txt = document.getElementById('q').value.trim();
      if (!txt) return;
      document.getElementById('ans').textContent = 'Думаю...';
      AmbientSync.askTextCommand(txt);
    }
    window.onAmbientSyncData = function(s) {
      if (s.lastAssistantReply) document.getElementById('ans').textContent = s.lastAssistantReply;
    };
  </script>
</body></html>"
                    };

                case "winter_aurora":
                default:
                    return new CustomWorkspaceItem
                    {
                        Id = "ws_winter_aurora",
                        Title = "Зимний экран + Снег",
                        Icon = "snow",
                        Language = "html_js",
                        Enabled = true,
                        Code =
@"<!DOCTYPE html>
<html><head><meta charset='utf-8'>
<style>
  body { margin:0; overflow:hidden; color:#fff; font-family:sans-serif; background:transparent; }
  canvas { position:fixed; inset:0; pointer-events:none; }
  .box { position:relative; z-index:2; margin:12px; padding:16px 18px; border-radius:24px;
         background:linear-gradient(135deg, rgba(255,255,255,0.16), rgba(140,220,255,0.06));
         border:1.5px solid rgba(255,255,255,0.34); }
  .clk { font-size:44px; font-weight:900; letter-spacing:-1px; }
  .meta { font-size:14px; color:#CFF6FF; margin-top:4px; }
  .pill { display:inline-block; margin-top:10px; padding:6px 12px; border-radius:999px; background:rgba(0,229,255,0.22); border:1px solid rgba(140,240,255,0.5); font-size:13px; }
</style></head>
<body>
  <canvas id='snow'></canvas>
  <div class='box'>
    <div class='clk' id='clk'>--:--</div>
    <div class='meta' id='wth'>Мега-апдейт v2.2.0</div>
    <div class='pill' id='mus'>Жду музыку с ПК...</div>
  </div>
  <script>
    const c = document.getElementById('snow'), ctx = c.getContext('2d');
    function resize(){ c.width = innerWidth; c.height = innerHeight; }
    resize(); addEventListener('resize', resize);
    const flakes = Array.from({length: 16}, () => ({ x: Math.random()*700, y: Math.random()*360, r: 1.5+Math.random()*3, v: 2.0+Math.random()*3.0 }));
    function step() {
      ctx.clearRect(0,0,c.width,c.height);
      ctx.fillStyle = 'rgba(235,248,255,0.75)';
      for (const f of flakes) {
        ctx.beginPath(); ctx.arc(f.x, f.y, f.r, 0, Math.PI*2); ctx.fill();
        f.y += f.v; f.x += Math.sin(f.y*0.03)*0.6;
        if (f.y > c.height) { f.y = -4; f.x = Math.random()*c.width; }
      }
    }
    step();
    setInterval(step, 140);
    window.onAmbientSyncData = function(s) {
      document.getElementById('clk').textContent = s.time;
      document.getElementById('wth').textContent = s.weather + ' • ' + s.date;
      document.getElementById('mus').textContent = s.musicTitle ? (s.musicTitle + ' (' + s.musicApp + ')') : 'Готово к работе! Скажите «Окей Гугл»';
    };
  </script>
</body></html>"
                    };
            }
        }
    }
}
