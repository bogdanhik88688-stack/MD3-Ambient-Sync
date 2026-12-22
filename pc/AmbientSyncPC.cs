using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

namespace AmbientSyncPC
{
    public class MainForm : Form, IPcBridgeHost
    {
        private readonly PcConfigStore _config;
        private readonly WallpaperManager _wallpaper;
        private readonly PcAudioMusicEngine _audioEngine;
        private readonly OpenRgbSdkClient _openRgb;
        private PcHttpBridge _bridge;

        private string _adbPath;
        private readonly int _httpPort = 18493;
        private readonly int _udpPort = 18494;

        private readonly object _colorLock = new object();
        private Color _pendingColor;
        private bool _hasPendingColor;
        private Color _currentColor = Color.FromArgb(0, 212, 255);
        private Color _animStartColor = Color.FromArgb(103, 80, 164);
        private Color _animDisplayColor = Color.FromArgb(0, 212, 255);
        private WallpaperStyleMode _styleMode = WallpaperStyleMode.LiquidGlass;
        private DateTime _lastApplyUtc = DateTime.MinValue;
        private Color _lastAppliedColor = Color.Empty;
        private int _stopThreshold = 32;
        private long _packetCount;
        private long _skippedCount;
        private string _adbStateText = "ADB: проверка при запуске";
        private string _lastSourceText = "Ожидание телефона / музыки с ПК";
        private string _lastStopStatusText = string.Empty;
        private string _cachedLanIp;
        private string _lastAdbLabelText = string.Empty;
        private int _bassVal, _midVal, _highVal;

        // On-demand 60fps animation state (0% CPU when idle!)
        private float _colorLerpT = 1f;
        private float _pulseGlow = 0f;
        private float _tabPillX = 0f;
        private float _tabPillTargetX = 0f;
        private float _toastAlpha = 0f;
        private string _toastMessage = string.Empty;
        private int _toastHoldFrames = 0;
        private int _activeTab = 0;

        private System.Windows.Forms.Timer _animTimer;
        private System.Windows.Forms.Timer _cooldownTimer;
        private System.Windows.Forms.Timer _mediaOpenRgbTimer;

        private BufferedPanel _topHeader;
        private BufferedPanel _tabBarPanel;
        private BufferedPanel _heroCanvas;
        private BufferedPanel _monitorPreviewCanvas;
        private BufferedPanel _musicSpectrumCanvas;
        private BufferedPanel[] _tabPages = new BufferedPanel[4];

        private Label _hexLabel;
        private Label _rgbLabel;
        private Label _sourceLabel;
        private Label _nowPlayingLabel;
        private Label _volumeLabel;

        // Tab 0 (Overview & Music)
        private ComboBox _syncSourceCombo;
        private ComboBox _musicPaletteCombo;

        // Tab 1 (Gemini, DNS & Phone Launcher)
        private TextBox _geminiTokenBox;
        private ComboBox _geminiModelCombo;
        private bool _updatingGeminiModelUi = false;
        private TextBox _wakeWordsBox;
        private TextBox _dnsHostBox;
        private CheckBox _dnsEnableChk;
        private ComboBox _phoneAppsCombo;

        // Tab 2 (Workspace Code Studio)
        private ComboBox _wsSelectCombo;
        private TextBox _wsTitleBox;
        private TextBox _wsIconBox;
        private NumericUpDown _wsIconWNud;
        private NumericUpDown _wsIconHNud;
        private CheckBox _wsEnableChk;
        private TextBox _wsCodeBox;
        private bool _updatingWsUi = false;

        // Tab 3 (ADB, OpenRGB & Settings)
        private Label _monitorLabel;
        private Label _adbLabel;
        private Label _openRgbLabel;
        private TextBox _openRgbHostBox;
        private ComboBox _openRgbDirCombo;
        private ComboBox _designCombo;
        private ComboBox _styleCombo;
        private ComboBox _stopCombo;
        private ComboBox _iconStyleCombo;
        private NumericUpDown _globalIconWNud;
        private NumericUpDown _globalIconHNud;
        private ComboBox _fontPresetCombo;
        private NumericUpDown _fontScaleNud;
        private bool _updatingGlobalUi = false;
        private CheckBox _autostartChk;
        private TextBox _logBox;
        private NotifyIcon _trayIcon;

        public PcConfigStore Config { get { return _config; } }
        public PcAudioMusicEngine AudioEngine { get { return _audioEngine; } }
        public OpenRgbSdkClient OpenRgb { get { return _openRgb; } }
        public WallpaperManager Wallpaper { get { return _wallpaper; } }
        public Color CurrentColor { get { return _currentColor; } }

        private bool _skipAdbInit = false;

        public MainForm(string cacheDir, string adbPath, int httpPort) : this(cacheDir, adbPath, httpPort, false) { }

        public MainForm(string cacheDir, string adbPath, int httpPort, bool skipAdbInit)
        {
            _httpPort = httpPort;
            _skipAdbInit = skipAdbInit;
            _adbPath = ResolveBestAdbPath(adbPath);
            _cachedLanIp = GetLocalLanIp();

            string appData = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "MD3AmbientSync");
            _config = new PcConfigStore(appData);
            _wallpaper = new WallpaperManager(cacheDir);
            _openRgb = new OpenRgbSdkClient();
            _audioEngine = new PcAudioMusicEngine(OnMusicColorFrame);

            InitUi();
            ApplyDesignThemeColors();
            ApplySyncSourceEngineState();

            _bridge = new PcHttpBridge(this, _httpPort, _udpPort);
            _bridge.Start();
            if (!_skipAdbInit) TriggerAdbSetupOnceAsync();
        }

        private bool IsLiquidGlass()
        {
            return string.Equals(_config.DesignStyle, "LIQUID_GLASS", StringComparison.OrdinalIgnoreCase);
        }

        private static string ResolveBestAdbPath(string candidate)
        {
            if (!string.IsNullOrEmpty(candidate) && File.Exists(candidate)) return candidate;
            string localTools = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "MD3AmbientSync", "platform-tools", "adb.exe");
            if (File.Exists(localTools)) return localTools;
            string sdkTools = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "Android", "Sdk", "platform-tools", "adb.exe");
            if (File.Exists(sdkTools)) return sdkTools;
            if (File.Exists(@"C:\platform-tools\adb.exe")) return @"C:\platform-tools\adb.exe";
            return candidate;
        }

        private void InitUi()
        {
            AutoScaleMode = AutoScaleMode.None;
            DoubleBuffered = true;
            Text = "MD3 Ambient Sync v2.2.0 — Мега-апдейт";
            Size = new Size(720, 740);
            MinimumSize = new Size(660, 680);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(14, 18, 28);
            ForeColor = Color.FromArgb(234, 240, 248);
            Font = new Font("Segoe UI", 9.6f);

            // Top Header
            _topHeader = new BufferedPanel
            {
                Location = new Point(18, 12),
                Size = new Size(668, 52),
                BackColor = Color.Transparent,
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            _topHeader.Paint += (s, e) =>
            {
                e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
                bool lg = IsLiquidGlass();
                using (var br = new SolidBrush(lg ? Color.FromArgb(155, 229, 255) : Color.FromArgb(208, 188, 255)))
                using (var fTitle = new Font("Segoe UI Semibold", 14.5f))
                using (var fSub = new Font("Segoe UI", 8.6f))
                {
                    e.Graphics.DrawString("MD3 Ambient Sync  v2.2.0", fTitle, Brushes.White, 2, 1);
                    e.Graphics.DrawString(
                        "Мега-апдейт • " + (lg ? "Liquid Glass" : "MD3 Expressive")
                        + " • Музыка • Gemini API • OpenRGB",
                        fSub, br, 3, 29);
                }
            };
            Controls.Add(_topHeader);

            var setupHeaderBtn = MakeMd3Button("Мастер / ADB", 522, 18, 162, 34,
                Color.FromArgb(46, 82, 118), Color.White);
            setupHeaderBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            setupHeaderBtn.Click += (s, e) => LaunchInstallerWizard();
            Controls.Add(setupHeaderBtn);

            // 4-Tab Pill Switcher
            _tabBarPanel = new BufferedPanel
            {
                Location = new Point(18, 70),
                Size = new Size(668, 40),
                BackColor = Color.FromArgb(26, 32, 46),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            _tabBarPanel.SizeChanged += (s, e) => NativeMethods.ApplyRoundRegion(_tabBarPanel, 20);
            NativeMethods.ApplyRoundRegion(_tabBarPanel, 20);
            _tabBarPanel.Paint += PaintTabBar;
            _tabBarPanel.MouseClick += (s, e) =>
            {
                int w = Math.Max(1, _tabBarPanel.Width / 4);
                int idx = Math.Max(0, Math.Min(3, e.X / w));
                SelectTab(idx);
            };
            Controls.Add(_tabBarPanel);

            // Hero Card (Swatch + Color + Source + Now Playing)
            _heroCanvas = new BufferedPanel
            {
                Location = new Point(18, 118),
                Size = new Size(668, 128),
                BackColor = Color.FromArgb(24, 30, 44),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            _heroCanvas.SizeChanged += (s, e) => NativeMethods.ApplyRoundRegion(_heroCanvas, 24);
            NativeMethods.ApplyRoundRegion(_heroCanvas, 24);
            _heroCanvas.Paint += PaintHeroCard;
            Controls.Add(_heroCanvas);

            _hexLabel = new Label
            {
                Text = "#00D4FF",
                Font = new Font("Consolas", 19f, FontStyle.Bold),
                ForeColor = Color.White,
                BackColor = Color.Transparent,
                Location = new Point(122, 12),
                AutoSize = true
            };
            _heroCanvas.Controls.Add(_hexLabel);

            _rgbLabel = new Label
            {
                Text = "RGB(0, 212, 255) • Режим ожидания (0% CPU)",
                Font = new Font("Segoe UI", 9.2f),
                ForeColor = Color.FromArgb(200, 216, 232),
                BackColor = Color.Transparent,
                Location = new Point(124, 46),
                AutoSize = true
            };
            _heroCanvas.Controls.Add(_rgbLabel);

            _sourceLabel = new Label
            {
                Text = _lastSourceText,
                Font = new Font("Segoe UI", 9.0f),
                ForeColor = Color.FromArgb(148, 224, 255),
                BackColor = Color.Transparent,
                Location = new Point(124, 70),
                Size = new Size(526, 22)
            };
            _heroCanvas.Controls.Add(_sourceLabel);

            _nowPlayingLabel = new Label
            {
                Text = "Сейчас играет: (не обнаружено)",
                Font = new Font("Segoe UI Semibold", 9.2f),
                ForeColor = Color.FromArgb(182, 242, 200),
                BackColor = Color.Transparent,
                Location = new Point(124, 94),
                Size = new Size(526, 22)
            };
            _heroCanvas.Controls.Add(_nowPlayingLabel);

            // 4 Tab Content Panels
            for (int i = 0; i < 4; i++)
            {
                _tabPages[i] = new BufferedPanel
                {
                    Location = new Point(18, 254),
                    Size = new Size(668, 304),
                    BackColor = Color.FromArgb(24, 30, 44),
                    Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
                    Visible = (i == 0)
                };
                _tabPages[i].SizeChanged += (s, e) => NativeMethods.ApplyRoundRegion((Control)s, 22);
                NativeMethods.ApplyRoundRegion(_tabPages[i], 22);
                Controls.Add(_tabPages[i]);
            }

            BuildTab0OverviewMusic(_tabPages[0]);
            BuildTab1GeminiDnsApps(_tabPages[1]);
            BuildTab2WorkspaceCodeStudio(_tabPages[2]);
            BuildTab3AdbOpenRgbSettings(_tabPages[3]);

            // Bottom Log
            _logBox = new TextBox
            {
                Location = new Point(18, 566),
                Size = new Size(668, 122),
                Multiline = true,
                ReadOnly = true,
                ScrollBars = ScrollBars.Vertical,
                BackColor = Color.FromArgb(12, 14, 20),
                ForeColor = Color.FromArgb(188, 204, 220),
                Font = new Font("Consolas", 8.5f),
                BorderStyle = BorderStyle.FixedSingle,
                Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
            };
            Controls.Add(_logBox);

            _trayIcon = new NotifyIcon
            {
                Icon = SystemIcons.Application,
                Text = "MD3 Ambient Sync v2.2.0",
                Visible = true
            };
            var trayMenu = new ContextMenuStrip();
            trayMenu.Items.Add("Открыть окно", null, (s, e) => { Show(); WindowState = FormWindowState.Normal; Activate(); });
            trayMenu.Items.Add("Восстановить обои", null, (s, e) => { _wallpaper.RestoreOriginal(); ShowToast("Обои восстановлены"); });
            trayMenu.Items.Add("Выход", null, (s, e) => { _trayIcon.Visible = false; Application.Exit(); });
            _trayIcon.ContextMenuStrip = trayMenu;
            _trayIcon.DoubleClick += (s, e) => { Show(); WindowState = FormWindowState.Normal; Activate(); };

            _animTimer = new System.Windows.Forms.Timer { Interval = 16 };
            _animTimer.Tick += OnAnimationFrame;

            _cooldownTimer = new System.Windows.Forms.Timer { Interval = 1850 };
            _cooldownTimer.Tick += (s, e) =>
            {
                _cooldownTimer.Stop();
                ProcessPendingColorOnUiThread();
            };

            // Light 650ms UI/NowPlaying/OpenRGB refresher (active tab updates smoothly when visible)
            _mediaOpenRgbTimer = new System.Windows.Forms.Timer { Interval = 700 };
            _mediaOpenRgbTimer.Tick += OnPeriodicMediaAndOpenRgbTick;
            _mediaOpenRgbTimer.Start();

            FormClosing += (s, e) =>
            {
                if (_cooldownTimer != null) _cooldownTimer.Stop();
                if (_animTimer != null) _animTimer.Stop();
                if (_mediaOpenRgbTimer != null) _mediaOpenRgbTimer.Stop();
                if (_bridge != null) _bridge.Stop();
                if (_audioEngine != null) _audioEngine.Dispose();
                if (_openRgb != null) _openRgb.Dispose();
                if (_trayIcon != null) _trayIcon.Visible = false;
            };

            HandleCreated += (s, e) =>
            {
                NativeMethods.EnableDarkTitleBar(Handle);
                UpdateAdbLabelUi();
                RefreshNowPlayingUi();
            };

            AppendLog("Запущен MD3 Ambient Sync " + PcConfigStore.UPDATE_TAG + " | HTTP:" + _httpPort + " | IP: " + _cachedLanIp);
            AppendLog(BuildMonitorSummary());
        }

        private void BuildTab0OverviewMusic(BufferedPanel p)
        {
            p.Controls.Add(new Label
            {
                Text = "Источник подсветки:",
                Font = new Font("Segoe UI Semibold", 9.6f),
                ForeColor = Color.FromArgb(165, 232, 255),
                Location = new Point(16, 14),
                AutoSize = true
            });

            _syncSourceCombo = new ComboBox
            {
                Location = new Point(172, 10),
                Size = new Size(276, 28),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _syncSourceCombo.Items.Add("Камера телефона (классика)");
            _syncSourceCombo.Items.Add("Музыка с ПК (без камеры)");
            _syncSourceCombo.Items.Add("OpenRGB / Nollie + BLE (без скана)");
            _syncSourceCombo.SelectedIndex = ModeToIndex(_config.SyncSourceMode);
            _syncSourceCombo.SelectedIndexChanged += (s, e) =>
            {
                _config.SyncSourceMode = IndexToMode(_syncSourceCombo.SelectedIndex);
                _config.SaveAndBumpVersion();
                ApplySyncSourceEngineState();
                ShowToast("Режим: " + _config.SyncSourceMode);
            };
            p.Controls.Add(_syncSourceCombo);

            _musicPaletteCombo = new ComboBox
            {
                Location = new Point(458, 10),
                Size = new Size(192, 28),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _musicPaletteCombo.Items.Add("Зимнее сияние");
            _musicPaletteCombo.Items.Add("Неон Клуб");
            _musicPaletteCombo.Items.Add("Тёплый Лоу-Фай");
            _musicPaletteCombo.Items.Add("Кибер Лёд");
            _musicPaletteCombo.SelectedIndex = PaletteToIndex(_config.MusicPalette);
            _musicPaletteCombo.SelectedIndexChanged += (s, e) =>
            {
                string[] keys = { "WINTER_AURORA", "NEON_CLUB", "WARM_LOFI", "CYBER_ICE" };
                _config.MusicPalette = keys[Math.Max(0, Math.Min(3, _musicPaletteCombo.SelectedIndex))];
                _config.SaveAndBumpVersion();
                ApplySyncSourceEngineState();
            };
            p.Controls.Add(_musicPaletteCombo);

            // Monitors preview left
            _monitorPreviewCanvas = new BufferedPanel
            {
                Location = new Point(16, 48),
                Size = new Size(312, 126),
                BackColor = Color.FromArgb(16, 20, 30)
            };
            NativeMethods.ApplyRoundRegion(_monitorPreviewCanvas, 16);
            _monitorPreviewCanvas.Paint += PaintMonitorPreviews;
            p.Controls.Add(_monitorPreviewCanvas);

            // Live Audio Spectrum Box right
            _musicSpectrumCanvas = new BufferedPanel
            {
                Location = new Point(338, 48),
                Size = new Size(312, 126),
                BackColor = Color.FromArgb(16, 20, 30)
            };
            NativeMethods.ApplyRoundRegion(_musicSpectrumCanvas, 16);
            _musicSpectrumCanvas.Paint += PaintSpectrumCanvas;
            p.Controls.Add(_musicSpectrumCanvas);

            // Volume Control + Stream Audio Button Row
            _volumeLabel = new Label
            {
                Text = "Громкость ПК: --%",
                Font = new Font("Segoe UI Semibold", 9.6f),
                ForeColor = Color.White,
                Location = new Point(16, 190),
                Size = new Size(156, 24)
            };
            p.Controls.Add(_volumeLabel);

            var volDownBtn = MakeMd3Button("Тише (-10%)", 174, 184, 134, 34, Color.FromArgb(46, 56, 78), Color.White);
            volDownBtn.Click += (s, e) =>
            {
                int v = _audioEngine.SetOrAdjustMasterVolume(-10, true);
                RefreshNowPlayingUi();
                ShowToast("Громкость ПК: " + v + "%");
            };
            p.Controls.Add(volDownBtn);

            var volUpBtn = MakeMd3Button("Громче (+10%)", 316, 184, 140, 34, Color.FromArgb(46, 56, 78), Color.White);
            volUpBtn.Click += (s, e) =>
            {
                int v = _audioEngine.SetOrAdjustMasterVolume(10, true);
                RefreshNowPlayingUi();
                ShowToast("Громкость ПК: " + v + "%");
            };
            p.Controls.Add(volUpBtn);

            var phoneSpkBtn = MakeMd3Button("Звук ПК на телефон", 464, 184, 186, 34, Color.FromArgb(35, 92, 108), Color.White);
            phoneSpkBtn.Click += (s, e) =>
            {
                _config.EnqueuePhoneCommand("toggle_pc_audio", "toggle", "");
                ShowToast("Команда вывода звука отправлена на телефон");
                AppendLog("Отправлена команда трансляции звука ПК -> динамик телефона.");
            };
            p.Controls.Add(phoneSpkBtn);

            // Quick color / restore action row
            var testBtn = MakeMd3Button("Выбрать цвет", 16, 234, 152, 38, Color.FromArgb(65, 58, 128), Color.White);
            testBtn.Click += (s, e) =>
            {
                using (var dlg = new ColorDialog { Color = _currentColor, FullOpen = true })
                {
                    if (dlg.ShowDialog(this) == DialogResult.OK)
                    {
                        QueueColor(dlg.Color, "Ручной выбор на ПК", true);
                    }
                }
            };
            p.Controls.Add(testBtn);

            var winterBtn = MakeMd3Button("Зимний пресет", 176, 234, 152, 38, Color.FromArgb(32, 92, 128), Color.White);
            winterBtn.Click += (s, e) =>
            {
                Color[] samples = { Color.FromArgb(0, 229, 255), Color.FromArgb(124, 212, 255), Color.FromArgb(0, 230, 155), Color.FromArgb(164, 125, 255) };
                QueueColor(samples[(int)(DateTime.UtcNow.Ticks % samples.Length)], "Зимнее сияние", true);
            };
            p.Controls.Add(winterBtn);

            var openRgbTestBtn = MakeMd3Button("Тест OpenRGB/Nollie", 336, 234, 166, 38, Color.FromArgb(52, 80, 66), Color.FromArgb(198, 255, 214));
            openRgbTestBtn.Click += (s, e) => TestOpenRgbConnectionAsync();
            p.Controls.Add(openRgbTestBtn);

            var restoreBtn = MakeMd3Button("Сбросить обои", 510, 234, 140, 38, Color.FromArgb(54, 52, 62), Color.White);
            restoreBtn.Click += (s, e) =>
            {
                _wallpaper.RestoreOriginal();
                ShowToast("Обои восстановлены");
            };
            p.Controls.Add(restoreBtn);
        }

        private void BuildTab1GeminiDnsApps(BufferedPanel p)
        {
            p.Controls.Add(new Label
            {
                Text = "Токен Google AI Studio (Gemini API) — переброс на телефон:",
                Font = new Font("Segoe UI Semibold", 9.4f),
                ForeColor = Color.FromArgb(170, 234, 255),
                Location = new Point(16, 10),
                AutoSize = true
            });

            _geminiTokenBox = new TextBox
            {
                Location = new Point(16, 32),
                Size = new Size(390, 26),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                UseSystemPasswordChar = true,
                Text = _config.GeminiApiKey
            };
            p.Controls.Add(_geminiTokenBox);

            var eyeBtn = MakeMd3Button("Вид", 412, 30, 42, 28, Color.FromArgb(44, 52, 68), Color.White);
            eyeBtn.Click += (s, e) => { _geminiTokenBox.UseSystemPasswordChar = !_geminiTokenBox.UseSystemPasswordChar; };
            p.Controls.Add(eyeBtn);

            var pushTokenBtn = MakeMd3Button("На телефон", 458, 30, 120, 28, Color.FromArgb(40, 102, 130), Color.White);
            pushTokenBtn.Click += (s, e) =>
            {
                _config.GeminiApiKey = _geminiTokenBox.Text.Trim();
                if (_geminiModelCombo.SelectedItem != null)
                {
                    _config.GeminiModel = PcConfigStore.NormalizeGeminiModel(_geminiModelCombo.SelectedItem.ToString());
                }
                _config.WakeWords = _wakeWordsBox.Text.Trim();
                _config.SaveAndBumpVersion();
                _config.EnqueuePhoneCommand("sync_token", _config.GeminiApiKey, _config.WakeWords);
                _config.EnqueuePhoneCommand("set_gemini_model", _config.GeminiModel, "");
                PushTokenAndPrefsOverAdbIfReady();
                ShowToast("Токен и модель " + _config.GeminiModel + " отправлены!");
                AppendLog("Gemini API (" + _config.GeminiModel + ") сохранён и передан на телефон.");
            };
            p.Controls.Add(pushTokenBtn);

            var testGemBtn = MakeMd3Button("Тест", 584, 30, 66, 28, Color.FromArgb(52, 82, 68), Color.White);
            testGemBtn.Click += (s, e) => TestGeminiTokenAsync(_geminiTokenBox.Text.Trim());
            p.Controls.Add(testGemBtn);

            p.Controls.Add(new Label
            {
                Text = "Модель:",
                Font = new Font("Segoe UI Semibold", 9.0f),
                ForeColor = Color.FromArgb(170, 234, 255),
                Location = new Point(16, 70),
                AutoSize = true
            });

            _geminiModelCombo = new ComboBox
            {
                Location = new Point(92, 66),
                Size = new Size(314, 28),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            PopulateGeminiModelCombo(new[] { "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro", "gemini-2.0-flash" }, _config.GeminiModel);
            _geminiModelCombo.SelectedIndexChanged += (s, e) =>
            {
                if (_updatingGeminiModelUi || _geminiModelCombo.SelectedItem == null) return;
                _config.GeminiModel = PcConfigStore.NormalizeGeminiModel(_geminiModelCombo.SelectedItem.ToString());
                _config.SaveAndBumpVersion();
                _config.EnqueuePhoneCommand("set_gemini_model", _config.GeminiModel, "");
                PushTokenAndPrefsOverAdbIfReady();
                AppendLog("Модель Gemini переключена на: " + _config.GeminiModel);
                ShowToast("Модель: " + _config.GeminiModel);
            };
            p.Controls.Add(_geminiModelCombo);

            var refreshModelsBtn = MakeMd3Button("Модели из API", 412, 65, 134, 28, Color.FromArgb(44, 52, 68), Color.White);
            refreshModelsBtn.Click += (s, e) => RefreshGeminiModelsAsync(_geminiTokenBox.Text.Trim(), false);
            p.Controls.Add(refreshModelsBtn);

            var applyModelBtn = MakeMd3Button("Применить", 552, 65, 98, 28, Color.FromArgb(46, 56, 78), Color.White);
            applyModelBtn.Click += (s, e) =>
            {
                if (_geminiModelCombo.SelectedItem != null)
                {
                    _config.GeminiModel = PcConfigStore.NormalizeGeminiModel(_geminiModelCombo.SelectedItem.ToString());
                }
                _config.SaveAndBumpVersion();
                _config.EnqueuePhoneCommand("set_gemini_model", _config.GeminiModel, "");
                PushTokenAndPrefsOverAdbIfReady();
                ShowToast("Применена модель " + _config.GeminiModel);
            };
            p.Controls.Add(applyModelBtn);

            p.Controls.Add(new Label
            {
                Text = "Имена (через ,):",
                Font = new Font("Segoe UI", 9.0f),
                ForeColor = Color.FromArgb(208, 218, 232),
                Location = new Point(16, 104),
                AutoSize = true
            });

            _wakeWordsBox = new TextBox
            {
                Location = new Point(146, 102),
                Size = new Size(364, 24),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Text = _config.WakeWords
            };
            p.Controls.Add(_wakeWordsBox);

            var saveWakeBtn = MakeMd3Button("Сохранить имена", 518, 100, 132, 28, Color.FromArgb(46, 56, 78), Color.White);
            saveWakeBtn.Click += (s, e) =>
            {
                _config.WakeWords = _wakeWordsBox.Text.Trim();
                _config.SaveAndBumpVersion();
                ShowToast("Слова активации обновлены");
            };
            p.Controls.Add(saveWakeBtn);

            // Private DNS Bypass Box
            p.Controls.Add(new Label
            {
                Text = "Частный DNS (обход ограничений, напр. xbox-dns.ru):",
                Font = new Font("Segoe UI Semibold", 9.4f),
                ForeColor = Color.FromArgb(170, 234, 255),
                Location = new Point(16, 134),
                AutoSize = true
            });

            _dnsHostBox = new TextBox
            {
                Location = new Point(16, 158),
                Size = new Size(216, 26),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Text = _config.PrivateDnsHost
            };
            p.Controls.Add(_dnsHostBox);

            var xboxBtn = MakeMd3Button("xbox-dns.ru", 238, 156, 102, 28, Color.FromArgb(44, 52, 68), Color.FromArgb(165, 240, 200));
            xboxBtn.Click += (s, e) => { _dnsHostBox.Text = "xbox-dns.ru"; _dnsEnableChk.Checked = true; };
            p.Controls.Add(xboxBtn);

            _dnsEnableChk = new CheckBox
            {
                Text = "Вкл. на телефоне",
                Location = new Point(348, 158),
                Size = new Size(140, 24),
                ForeColor = Color.White,
                Checked = _config.PrivateDnsEnabled
            };
            p.Controls.Add(_dnsEnableChk);

            var applyDnsBtn = MakeMd3Button("Применить DNS", 494, 156, 156, 28, Color.FromArgb(52, 92, 114), Color.White);
            applyDnsBtn.Click += (s, e) =>
            {
                _config.PrivateDnsHost = _dnsHostBox.Text.Trim();
                _config.PrivateDnsEnabled = _dnsEnableChk.Checked;
                _config.SaveAndBumpVersion();
                _config.EnqueuePhoneCommand("set_dns", _config.PrivateDnsEnabled ? _config.PrivateDnsHost : "off", "");
                ApplyPrivateDnsOverAdbAsync(_config.PrivateDnsEnabled ? _config.PrivateDnsHost : "off");
                ShowToast(_config.PrivateDnsEnabled ? ("DNS: " + _config.PrivateDnsHost) : "Частный DNS выкл");
            };
            p.Controls.Add(applyDnsBtn);

            // Remote Phone App Launcher
            p.Controls.Add(new Label
            {
                Text = "Открыть приложение на телефоне (удалённо с ПК):",
                Font = new Font("Segoe UI Semibold", 9.4f),
                ForeColor = Color.FromArgb(170, 234, 255),
                Location = new Point(16, 192),
                AutoSize = true
            });

            var btnSettings = MakeMd3Button("Настройки Android", 16, 214, 166, 30, Color.FromArgb(65, 58, 128), Color.White);
            btnSettings.Click += (s, e) => LaunchOnPhone("open_settings", "android.settings.SETTINGS");
            p.Controls.Add(btnSettings);

            var btnDev = MakeMd3Button("Разработка", 188, 214, 118, 30, Color.FromArgb(44, 52, 68), Color.White);
            btnDev.Click += (s, e) => LaunchOnPhone("open_settings", "android.settings.APPLICATION_DEVELOPMENT_SETTINGS");
            p.Controls.Add(btnDev);

            var btnBat = MakeMd3Button("Батарея", 312, 214, 102, 30, Color.FromArgb(44, 52, 68), Color.White);
            btnBat.Click += (s, e) => LaunchOnPhone("open_settings", "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS");
            p.Controls.Add(btnBat);

            var btnDnsSys = MakeMd3Button("Сеть", 420, 214, 86, 30, Color.FromArgb(44, 52, 68), Color.White);
            btnDnsSys.Click += (s, e) => LaunchOnPhone("open_settings", "android.settings.WIRELESS_SETTINGS");
            p.Controls.Add(btnDnsSys);

            var btnBackHome = MakeMd3Button("Вернуть Часы", 512, 214, 138, 30, Color.FromArgb(35, 92, 108), Color.White);
            btnBackHome.Click += (s, e) => LaunchOnPhone("open_app", "com.md3.ambientsync");
            p.Controls.Add(btnBackHome);

            _phoneAppsCombo = new ComboBox
            {
                Location = new Point(16, 254),
                Size = new Size(346, 28),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            PopulateDefaultPhoneAppsCombo();
            p.Controls.Add(_phoneAppsCombo);

            var launchSelBtn = MakeMd3Button("Открыть выбранное", 370, 252, 168, 30, Color.FromArgb(52, 82, 68), Color.White);
            launchSelBtn.Click += (s, e) =>
            {
                string item = _phoneAppsCombo.SelectedItem as string;
                if (string.IsNullOrEmpty(item)) return;
                int pipe = item.LastIndexOf('(');
                string pkg = pipe > 0 ? item.Substring(pipe + 1).TrimEnd(')') : item.Trim();
                LaunchOnPhone("open_app", pkg);
            };
            p.Controls.Add(launchSelBtn);

            var scanAppsBtn = MakeMd3Button("Список", 544, 252, 106, 30, Color.FromArgb(44, 52, 68), Color.White);
            scanAppsBtn.Click += (s, e) => FetchPhoneAppsViaAdbAsync();
            p.Controls.Add(scanAppsBtn);
        }

        private void BuildTab2WorkspaceCodeStudio(BufferedPanel p)
        {
            p.Controls.Add(new Label
            {
                Text = "Конструктор рабочих столов для телефона (HTML / CSS / JS):",
                Font = new Font("Segoe UI Semibold", 9.4f),
                ForeColor = Color.FromArgb(170, 234, 255),
                Location = new Point(16, 12),
                AutoSize = true
            });

            _wsSelectCombo = new ComboBox
            {
                Location = new Point(16, 36),
                Size = new Size(216, 28),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _wsSelectCombo.SelectedIndexChanged += (s, e) =>
            {
                if (!_updatingWsUi) LoadSelectedWorkspaceIntoEditor();
            };
            p.Controls.Add(_wsSelectCombo);

            var newWsBtn = MakeMd3Button("+ Новый", 238, 34, 84, 28, Color.FromArgb(52, 82, 68), Color.White);
            newWsBtn.Click += (s, e) =>
            {
                var nw = PcConfigStore.CreateTemplate("winter_aurora");
                nw.Id = "ws_custom_" + (DateTime.UtcNow.Ticks % 100000);
                nw.Title = "Мой стол #" + (_config.Workspaces.Count + 1);
                nw.Icon = "code";
                _config.Workspaces.Add(nw);
                RefreshWorkspaceCombo(_config.Workspaces.Count - 1);
                ShowToast("Создан новый рабочий стол");
            };
            p.Controls.Add(newWsBtn);

            string[][] tplDefs = {
                new[]{"Снег", "winter_aurora"},
                new[]{"Спектр", "music_viz"},
                new[]{"Nollie", "nollie_panel"},
                new[]{"Gemini", "gemini_widget"}
            };
            int tx = 328;
            foreach (var td in tplDefs)
            {
                string key = td[1];
                var tb = MakeMd3Button(td[0], tx, 34, 78, 28, Color.FromArgb(44, 52, 68), Color.FromArgb(215, 240, 255));
                tb.Click += (s, e) =>
                {
                    var tpl = PcConfigStore.CreateTemplate(key);
                    _wsTitleBox.Text = tpl.Title;
                    _wsIconBox.Text = tpl.Icon;
                    _wsCodeBox.Text = (tpl.Code ?? "").Replace("\r\n", "\n").Replace("\n", "\r\n");
                    _wsEnableChk.Checked = true;
                };
                p.Controls.Add(tb);
                tx += 82;
            }

            _wsTitleBox = new TextBox
            {
                Location = new Point(16, 70),
                Size = new Size(146, 24),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle
            };
            p.Controls.Add(_wsTitleBox);

            _wsIconBox = new TextBox
            {
                Location = new Point(166, 70),
                Size = new Size(56, 24),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                TextAlign = HorizontalAlignment.Center
            };
            p.Controls.Add(_wsIconBox);

            p.Controls.Add(new Label
            {
                Text = "Ш×В:",
                Font = new Font("Segoe UI", 8.0f),
                ForeColor = Color.FromArgb(170, 215, 235),
                Location = new Point(226, 73),
                AutoSize = true
            });

            _wsIconWNud = new NumericUpDown
            {
                Location = new Point(258, 70),
                Size = new Size(44, 24),
                Minimum = 0,
                Maximum = 72,
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle
            };
            p.Controls.Add(_wsIconWNud);

            _wsIconHNud = new NumericUpDown
            {
                Location = new Point(304, 70),
                Size = new Size(44, 24),
                Minimum = 0,
                Maximum = 72,
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle
            };
            p.Controls.Add(_wsIconHNud);

            _wsEnableChk = new CheckBox
            {
                Text = "Вкл",
                Location = new Point(354, 70),
                Size = new Size(56, 24),
                ForeColor = Color.White,
                Checked = true
            };
            p.Controls.Add(_wsEnableChk);

            var pushWsBtn = MakeMd3Button("На телефон", 414, 68, 138, 28, Color.FromArgb(40, 102, 130), Color.White);
            pushWsBtn.Click += (s, e) => SaveAndPushCurrentWorkspace();
            p.Controls.Add(pushWsBtn);

            var delWsBtn = MakeMd3Button("Удалить", 558, 68, 92, 28, Color.FromArgb(95, 36, 48), Color.White);
            delWsBtn.Click += (s, e) => DeleteSelectedWorkspace();
            p.Controls.Add(delWsBtn);

            _wsCodeBox = new TextBox
            {
                Location = new Point(16, 102),
                Size = new Size(634, 188),
                Multiline = true,
                ScrollBars = ScrollBars.Both,
                WordWrap = false,
                AcceptsReturn = true,
                AcceptsTab = true,
                BackColor = Color.FromArgb(12, 15, 22),
                ForeColor = Color.FromArgb(196, 232, 248),
                Font = new Font("Consolas", 8.5f),
                BorderStyle = BorderStyle.FixedSingle
            };
            p.Controls.Add(_wsCodeBox);

            RefreshWorkspaceCombo(0);
        }

        private void BuildTab3AdbOpenRgbSettings(BufferedPanel p)
        {
            _monitorLabel = new Label
            {
                Text = BuildMonitorSummary(),
                Font = new Font("Segoe UI", 9.2f),
                ForeColor = Color.FromArgb(230, 236, 244),
                Location = new Point(16, 12),
                Size = new Size(634, 20)
            };
            p.Controls.Add(_monitorLabel);

            _adbLabel = new Label
            {
                Text = "ADB: проверка... | Порт HTTP: " + _httpPort + " | UDP: " + _udpPort,
                Font = new Font("Segoe UI Semibold", 9.2f),
                ForeColor = Color.FromArgb(168, 232, 194),
                Location = new Point(16, 36),
                Size = new Size(634, 20)
            };
            p.Controls.Add(_adbLabel);

            var adbBtn = MakeMd3Button("Обновить ADB", 16, 62, 152, 32, Color.FromArgb(65, 58, 128), Color.White);
            adbBtn.Click += (s, e) => TriggerAdbSetupOnceAsync();
            p.Controls.Add(adbBtn);

            var fwBtn = MakeMd3Button("Порты", 174, 62, 114, 32, Color.FromArgb(44, 52, 68), Color.White);
            fwBtn.Click += (s, e) => OpenFirewallPorts();
            p.Controls.Add(fwBtn);

            var copyIpBtn = MakeMd3Button("IP: " + _cachedLanIp, 294, 62, 168, 32, Color.FromArgb(44, 52, 68), Color.White);
            copyIpBtn.Click += (s, e) =>
            {
                try { Clipboard.SetText(_cachedLanIp); ShowToast("IP скопирован: " + _cachedLanIp); } catch { }
            };
            p.Controls.Add(copyIpBtn);

            var wizBtn = MakeMd3Button("Мастер / Установка", 468, 62, 182, 32, Color.FromArgb(52, 82, 68), Color.White);
            wizBtn.Click += (s, e) => LaunchInstallerWizard();
            p.Controls.Add(wizBtn);

            // OpenRGB / Nollie section
            p.Controls.Add(new Label
            {
                Text = "OpenRGB / Nollie SDK (TCP):",
                Location = new Point(16, 108),
                AutoSize = true
            });
            _openRgbHostBox = new TextBox
            {
                Location = new Point(188, 104),
                Size = new Size(134, 24),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Text = _config.OpenRgbHost + ":" + _config.OpenRgbPort
            };
            p.Controls.Add(_openRgbHostBox);

            _openRgbDirCombo = new ComboBox
            {
                Location = new Point(328, 103),
                Size = new Size(192, 26),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _openRgbDirCombo.Items.Add("Отправлять в OpenRGB");
            _openRgbDirCombo.Items.Add("Читать из OpenRGB → Тел.");
            _openRgbDirCombo.SelectedIndex = (_config.OpenRgbDirection == "READ_FROM_OPENRGB") ? 1 : 0;
            _openRgbDirCombo.SelectedIndexChanged += (s, e) =>
            {
                _config.OpenRgbDirection = (_openRgbDirCombo.SelectedIndex == 1) ? "READ_FROM_OPENRGB" : "MIRROR_TO_OPENRGB";
                _config.SaveAndBumpVersion();
            };
            p.Controls.Add(_openRgbDirCombo);

            var testOrgbBtn = MakeMd3Button("Тест OpenRGB", 526, 102, 124, 28, Color.FromArgb(52, 82, 68), Color.White);
            testOrgbBtn.Click += (s, e) =>
            {
                ParseHostPort(_openRgbHostBox.Text, out _config.OpenRgbHost, out _config.OpenRgbPort);
                _config.SaveAndBumpVersion();
                TestOpenRgbConnectionAsync();
            };
            p.Controls.Add(testOrgbBtn);

            _openRgbLabel = new Label
            {
                Text = _openRgb.StatusText,
                Font = new Font("Segoe UI", 8.8f),
                ForeColor = Color.FromArgb(165, 224, 245),
                Location = new Point(16, 134),
                Size = new Size(634, 18)
            };
            p.Controls.Add(_openRgbLabel);

            // UI Design + Wallpaper Style + Stop Filter
            p.Controls.Add(new Label { Text = "Дизайн (UI):", Location = new Point(16, 166), AutoSize = true });
            _designCombo = new ComboBox
            {
                Location = new Point(136, 162),
                Size = new Size(210, 26),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _designCombo.Items.Add("Material Design 3 Expressive");
            _designCombo.Items.Add("Liquid Glass (Жидкое стекло)");
            _designCombo.SelectedIndex = IsLiquidGlass() ? 1 : 0;
            _designCombo.SelectedIndexChanged += (s, e) =>
            {
                _config.DesignStyle = _designCombo.SelectedIndex == 1 ? "LIQUID_GLASS" : "MD3_EXPRESSIVE";
                _config.SaveAndBumpVersion();
                ApplyDesignThemeColors();
                ShowToast("Дизайн: " + _config.DesignStyle);
            };
            p.Controls.Add(_designCombo);

            p.Controls.Add(new Label { Text = "Стиль обоев:", Location = new Point(16, 200), AutoSize = true });
            _styleCombo = new ComboBox
            {
                Location = new Point(136, 196),
                Size = new Size(210, 26),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _styleCombo.Items.Add("Точный цвет (заливка)");
            _styleCombo.Items.Add("MD3 Свечение (градиент)");
            _styleCombo.Items.Add("Liquid Glass (иней и блик)");
            _styleCombo.SelectedIndex = 2;
            _styleCombo.SelectedIndexChanged += (s, e) =>
            {
                if (_styleCombo.SelectedIndex == 0) _styleMode = WallpaperStyleMode.SolidExact;
                else if (_styleCombo.SelectedIndex == 1) _styleMode = WallpaperStyleMode.Md3Glow;
                else _styleMode = WallpaperStyleMode.LiquidGlass;
                QueueColor(_currentColor, "Смена стиля обоев", true);
            };
            p.Controls.Add(_styleCombo);

            p.Controls.Add(new Label { Text = "Стоп-фильтр:", Location = new Point(362, 166), AutoSize = true });
            _stopCombo = new ComboBox
            {
                Location = new Point(458, 162),
                Size = new Size(192, 26),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _stopCombo.Items.Add("Мягкий (Δ18)");
            _stopCombo.Items.Add("Обычный (Δ32) — эконом");
            _stopCombo.Items.Add("Строгий (Δ55)");
            _stopCombo.Items.Add("Выкл (порог Δ5)");
            _stopCombo.SelectedIndex = 1;
            _stopCombo.SelectedIndexChanged += (s, e) =>
            {
                switch (_stopCombo.SelectedIndex)
                {
                    case 0: _stopThreshold = 18; break;
                    case 2: _stopThreshold = 55; break;
                    case 3: _stopThreshold = 5; break;
                    default: _stopThreshold = 32; break;
                }
            };
            p.Controls.Add(_stopCombo);

            p.Controls.Add(new Label { Text = "Стиль иконок:", Location = new Point(362, 200), AutoSize = true });
            _iconStyleCombo = new ComboBox
            {
                Location = new Point(458, 196),
                Size = new Size(192, 26),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _iconStyleCombo.Items.Add("Material Design 3");
            _iconStyleCombo.Items.Add("Nothing Style");
            _iconStyleCombo.Items.Add("iOS Clean Style");
            _iconStyleCombo.SelectedIndex = IconStyleToIndex(_config.IconStyle);
            _iconStyleCombo.SelectedIndexChanged += (s, e) =>
            {
                if (_updatingGlobalUi) return;
                _config.IconStyle = IndexToIconStyle(_iconStyleCombo.SelectedIndex);
                _config.SaveAndBumpVersion();
                ShowToast("Иконки: " + _config.IconStyle);
            };
            p.Controls.Add(_iconStyleCombo);

            p.Controls.Add(new Label { Text = "Иконки (Ш×В dp):", Location = new Point(16, 234), AutoSize = true });
            _globalIconWNud = new NumericUpDown
            {
                Location = new Point(136, 230),
                Size = new Size(64, 24),
                Minimum = 16,
                Maximum = 72,
                Value = Math.Max(16, Math.Min(72, _config.IconWidthDp)),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle
            };
            _globalIconWNud.ValueChanged += (s, e) => OnGlobalTypographyOrIconChanged();
            p.Controls.Add(_globalIconWNud);

            p.Controls.Add(new Label { Text = "×", Location = new Point(204, 234), AutoSize = true });
            _globalIconHNud = new NumericUpDown
            {
                Location = new Point(220, 230),
                Size = new Size(64, 24),
                Minimum = 16,
                Maximum = 72,
                Value = Math.Max(16, Math.Min(72, _config.IconHeightDp)),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle
            };
            _globalIconHNud.ValueChanged += (s, e) => OnGlobalTypographyOrIconChanged();
            p.Controls.Add(_globalIconHNud);

            p.Controls.Add(new Label { Text = "Шрифт / %:", Location = new Point(362, 234), AutoSize = true });
            _fontPresetCombo = new ComboBox
            {
                Location = new Point(438, 230),
                Size = new Size(146, 26),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(36, 44, 62),
                ForeColor = Color.White
            };
            _fontPresetCombo.Items.Add("Стандарт");
            _fontPresetCombo.Items.Add("Округлый");
            _fontPresetCombo.Items.Add("Моноширинный");
            _fontPresetCombo.Items.Add("С засечками");
            _fontPresetCombo.Items.Add("Узкий");
            _fontPresetCombo.Items.Add("Свой TTF/OTF");
            _fontPresetCombo.SelectedIndex = FontPresetToIndex(_config.FontPreset);
            _fontPresetCombo.SelectedIndexChanged += (s, e) => OnGlobalTypographyOrIconChanged();
            p.Controls.Add(_fontPresetCombo);

            _fontScaleNud = new NumericUpDown
            {
                Location = new Point(590, 230),
                Size = new Size(60, 24),
                Minimum = 75,
                Maximum = 145,
                Increment = 5,
                Value = Math.Max(75, Math.Min(145, _config.FontSizeScalePct)),
                BackColor = Color.FromArgb(16, 20, 30),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle
            };
            _fontScaleNud.ValueChanged += (s, e) => OnGlobalTypographyOrIconChanged();
            p.Controls.Add(_fontScaleNud);

            _autostartChk = new CheckBox
            {
                Text = "Автозапуск MD3 Ambient Sync при входе в Windows",
                Location = new Point(16, 268),
                Size = new Size(420, 24),
                ForeColor = Color.FromArgb(230, 236, 244),
                Checked = IsAutostartEnabled()
            };
            _autostartChk.CheckedChanged += (s, e) => SetAutostart(_autostartChk.Checked);
            p.Controls.Add(_autostartChk);

            p.Controls.Add(new Label
            {
                Text = "Версия " + PcConfigStore.APP_VERSION + " • Мега-апдейт",
                Font = new Font("Segoe UI Semibold", 8.6f),
                ForeColor = Color.FromArgb(148, 224, 255),
                Location = new Point(450, 270),
                Size = new Size(200, 20),
                TextAlign = ContentAlignment.MiddleRight
            });
        }

        private void ApplyDesignThemeColors()
        {
            bool lg = IsLiquidGlass();
            BackColor = lg ? Color.FromArgb(12, 18, 28) : Color.FromArgb(18, 17, 23);
            Color cardBg = lg ? Color.FromArgb(20, 30, 44) : Color.FromArgb(28, 26, 34);
            _tabBarPanel.BackColor = lg ? Color.FromArgb(22, 34, 50) : Color.FromArgb(30, 28, 36);
            _heroCanvas.BackColor = cardBg;
            for (int i = 0; i < 4; i++) _tabPages[i].BackColor = cardBg;
            _topHeader.Invalidate();
            _tabBarPanel.Invalidate();
            _heroCanvas.Invalidate();
        }

        private void ApplySyncSourceEngineState()
        {
            bool musicOn = string.Equals(_config.SyncSourceMode, "PC_MUSIC", StringComparison.OrdinalIgnoreCase);
            _audioEngine.SetConfig(musicOn, _config.MusicPalette, _config.MusicSensitivity);
            if (musicOn)
            {
                _sourceLabel.Text = "Активна синхронизация музыки ПК (" + _config.MusicPalette + ")";
            }
            else if (string.Equals(_config.SyncSourceMode, "OPENRGB_BLE", StringComparison.OrdinalIgnoreCase))
            {
                _sourceLabel.Text = "Режим OpenRGB / Nollie + BLE (скан камеры отключён)";
                TestOpenRgbConnectionAsync();
            }
        }

        private void OnMusicColorFrame(Color c, int bass, int mid, int high)
        {
            _bassVal = bass;
            _midVal = mid;
            _highVal = high;
            if (string.Equals(_config.SyncSourceMode, "PC_MUSIC", StringComparison.OrdinalIgnoreCase))
            {
                QueueColor(c, string.Format("Музыка ПК (B:{0} M:{1} H:{2})", bass, mid, high), false);
            }
        }

        private void OnPeriodicMediaAndOpenRgbTick(object sender, EventArgs e)
        {
            RefreshNowPlayingUi();
            if (_musicSpectrumCanvas != null && _activeTab == 0 && _musicSpectrumCanvas.Visible)
            {
                _musicSpectrumCanvas.Invalidate();
            }
            if (string.Equals(_config.SyncSourceMode, "OPENRGB_BLE", StringComparison.OrdinalIgnoreCase) &&
                string.Equals(_config.OpenRgbDirection, "READ_FROM_OPENRGB", StringComparison.OrdinalIgnoreCase))
            {
                ThreadPool.QueueUserWorkItem(_ =>
                {
                    Color c;
                    if (_openRgb.TryReadDominantColor(_config.OpenRgbHost, _config.OpenRgbPort, out c))
                    {
                        QueueColor(c, "OpenRGB / Nollie", false);
                    }
                });
            }
        }

        private void RefreshNowPlayingUi()
        {
            if (_nowPlayingLabel == null || _nowPlayingLabel.IsDisposed) return;
            var np = _audioEngine.GetNowPlayingInfo();
            int vol = _audioEngine.GetMasterVolumePercent();
            string trackStr = string.IsNullOrEmpty(np.Title)
                ? "Сейчас играет: (тишина)"
                : (string.IsNullOrEmpty(np.Artist)
                    ? string.Format("Трек: {0} [{1}]", np.Title, np.AppName)
                    : string.Format("Трек: {0} — {1} [{2}]", np.Artist, np.Title, np.AppName));
            if (_nowPlayingLabel.Text != trackStr) _nowPlayingLabel.Text = trackStr;
            if (_volumeLabel != null && !_volumeLabel.IsDisposed)
            {
                string vs = "Громкость ПК: " + vol + "%";
                if (_volumeLabel.Text != vs) _volumeLabel.Text = vs;
            }
            if (_openRgbLabel != null && !_openRgbLabel.IsDisposed && _openRgbLabel.Text != _openRgb.StatusText)
            {
                _openRgbLabel.Text = _openRgb.StatusText;
            }
        }

        public bool OnIncomingPhoneColor(Color parsed, string source, bool manualBypass)
        {
            return QueueColor(parsed, source, manualBypass);
        }

        public void OnPhoneAppsUpdated()
        {
            try
            {
                if (IsHandleCreated && !IsDisposed)
                {
                    BeginInvoke(new Action(() =>
                    {
                        var apps = _config.GetPhoneAppsSnapshot();
                        if (apps.Count == 0 || _phoneAppsCombo == null) return;
                        _phoneAppsCombo.Items.Clear();
                        foreach (var a in apps)
                        {
                            _phoneAppsCombo.Items.Add(a.Label + " (" + a.PackageName + ")");
                        }
                        if (_phoneAppsCombo.Items.Count > 0) _phoneAppsCombo.SelectedIndex = 0;
                        AppendLog("Получен список приложений с телефона (" + apps.Count + " шт.)");
                    }));
                }
            }
            catch { }
        }

        public void OnPhoneConfigUpdated()
        {
            try
            {
                if (IsHandleCreated && !IsDisposed)
                {
                    BeginInvoke(new Action(() =>
                    {
                        _updatingGlobalUi = true;
                        try
                        {
                            _designCombo.SelectedIndex = IsLiquidGlass() ? 1 : 0;
                            _syncSourceCombo.SelectedIndex = ModeToIndex(_config.SyncSourceMode);
                            if (_iconStyleCombo != null) _iconStyleCombo.SelectedIndex = IconStyleToIndex(_config.IconStyle);
                            if (_globalIconWNud != null) _globalIconWNud.Value = Math.Max(16, Math.Min(72, _config.IconWidthDp));
                            if (_globalIconHNud != null) _globalIconHNud.Value = Math.Max(16, Math.Min(72, _config.IconHeightDp));
                            if (_fontPresetCombo != null) _fontPresetCombo.SelectedIndex = FontPresetToIndex(_config.FontPreset);
                            if (_fontScaleNud != null) _fontScaleNud.Value = Math.Max(75, Math.Min(145, _config.FontSizeScalePct));
                            _dnsHostBox.Text = _config.PrivateDnsHost;
                            _dnsEnableChk.Checked = _config.PrivateDnsEnabled;
                            _wakeWordsBox.Text = _config.WakeWords;
                            if (!string.IsNullOrEmpty(_config.GeminiApiKey)) _geminiTokenBox.Text = _config.GeminiApiKey;
                            SelectOrAddGeminiModel(_config.GeminiModel);
                            ApplyDesignThemeColors();
                            ApplySyncSourceEngineState();
                            RefreshWorkspaceCombo(0);
                        }
                        finally { _updatingGlobalUi = false; }
                    }));
                }
            }
            catch { }
        }

        private void RefreshWorkspaceCombo(int selectIdx)
        {
            if (_wsSelectCombo == null) return;
            _updatingWsUi = true;
            _wsSelectCombo.Items.Clear();
            foreach (var w in _config.Workspaces)
            {
                _wsSelectCombo.Items.Add(w.Icon + " " + w.Title + (w.Enabled ? "" : " (скрыт)"));
            }
            if (_config.Workspaces.Count > 0)
            {
                _wsSelectCombo.SelectedIndex = Math.Max(0, Math.Min(_config.Workspaces.Count - 1, selectIdx));
            }
            _updatingWsUi = false;
            LoadSelectedWorkspaceIntoEditor();
        }

        private void LoadSelectedWorkspaceIntoEditor()
        {
            int idx = _wsSelectCombo.SelectedIndex;
            if (idx < 0 || idx >= _config.Workspaces.Count) return;
            var w = _config.Workspaces[idx];
            _wsTitleBox.Text = w.Title;
            _wsIconBox.Text = w.Icon;
            if (_wsIconWNud != null) _wsIconWNud.Value = Math.Max(0, Math.Min(72, w.IconWidthDp));
            if (_wsIconHNud != null) _wsIconHNud.Value = Math.Max(0, Math.Min(72, w.IconHeightDp));
            _wsEnableChk.Checked = w.Enabled;
            _wsCodeBox.Text = (w.Code ?? "").Replace("\r\n", "\n").Replace("\n", "\r\n");
        }

        private void OnGlobalTypographyOrIconChanged()
        {
            if (_updatingGlobalUi) return;
            if (_globalIconWNud != null) _config.IconWidthDp = (int)_globalIconWNud.Value;
            if (_globalIconHNud != null) _config.IconHeightDp = (int)_globalIconHNud.Value;
            if (_fontPresetCombo != null) _config.FontPreset = IndexToFontPreset(_fontPresetCombo.SelectedIndex);
            if (_fontScaleNud != null) _config.FontSizeScalePct = (int)_fontScaleNud.Value;
            _config.SaveAndBumpVersion();
            ShowToast("Настройки отправлены на телефон");
        }

        private static int IconStyleToIndex(string st)
        {
            string u = (st ?? "").ToUpperInvariant();
            if (u == "NOTHING") return 1;
            if (u == "IOS") return 2;
            return 0;
        }

        private static string IndexToIconStyle(int idx)
        {
            if (idx == 1) return "NOTHING";
            if (idx == 2) return "IOS";
            return "MD3";
        }

        private static int FontPresetToIndex(string fp)
        {
            string u = (fp ?? "").ToUpperInvariant();
            if (u == "ROUNDED") return 1;
            if (u == "MONO") return 2;
            if (u == "SERIF") return 3;
            if (u == "CONDENSED") return 4;
            if (u == "CUSTOM") return 5;
            return 0;
        }

        private static string IndexToFontPreset(int idx)
        {
            switch (idx)
            {
                case 1: return "ROUNDED";
                case 2: return "MONO";
                case 3: return "SERIF";
                case 4: return "CONDENSED";
                case 5: return "CUSTOM";
                default: return "DEFAULT";
            }
        }

        private void SaveAndPushCurrentWorkspace()
        {
            int idx = _wsSelectCombo.SelectedIndex;
            if (idx < 0 || idx >= _config.Workspaces.Count) return;
            var w = _config.Workspaces[idx];
            w.Title = string.IsNullOrWhiteSpace(_wsTitleBox.Text) ? "Свой стол" : _wsTitleBox.Text.Trim();
            w.Icon = string.IsNullOrWhiteSpace(_wsIconBox.Text) ? "code" : _wsIconBox.Text.Trim();
            if (_wsIconWNud != null) w.IconWidthDp = (int)_wsIconWNud.Value;
            if (_wsIconHNud != null) w.IconHeightDp = (int)_wsIconHNud.Value;
            w.Enabled = _wsEnableChk.Checked;
            w.Code = _wsCodeBox.Text;
            _config.SaveAndBumpVersion();
            RefreshWorkspaceCombo(idx);
            ShowToast("Стол отправлен на телефон!");
            AppendLog("Рабочий стол «" + w.Title + "» сохранён и отправлен на телефон.");
        }

        private void DeleteSelectedWorkspace()
        {
            if (_config.Workspaces.Count <= 1) { ShowToast("Нужен хотя бы 1 стол"); return; }
            int idx = _wsSelectCombo.SelectedIndex;
            if (idx < 0 || idx >= _config.Workspaces.Count) return;
            _config.Workspaces.RemoveAt(idx);
            _config.SaveAndBumpVersion();
            RefreshWorkspaceCombo(Math.Max(0, idx - 1));
            ShowToast("Рабочий стол удалён");
        }

        private void PopulateDefaultPhoneAppsCombo()
        {
            _phoneAppsCombo.Items.Clear();
            string[] presets = {
                "Настройки Android (com.android.settings)",
                "Chrome Браузер (com.android.chrome)",
                "YouTube (com.google.android.youtube)",
                "Magisk (com.topjohnwu.magisk)",
                "MD3 Ambient Sync (com.md3.ambientsync)",
                "VK X (ua.itaysonlab.vkx)",
                "Файлы / Проводник (com.speedsoftware.rootexplorer)"
            };
            foreach (string s in presets) _phoneAppsCombo.Items.Add(s);
            _phoneAppsCombo.SelectedIndex = 0;
        }

        private void FetchPhoneAppsViaAdbAsync()
        {
            _adbPath = ResolveBestAdbPath(_adbPath);
            if (string.IsNullOrEmpty(_adbPath) || !File.Exists(_adbPath))
            {
                ShowToast("ADB не найден (жду через Wi-Fi)");
                return;
            }
            ThreadPool.QueueUserWorkItem(_ =>
            {
                string outStr = RunProcess(_adbPath, "shell \"pm list packages -3\"");
                var list = new List<string>();
                foreach (string line in outStr.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
                {
                    if (line.StartsWith("package:"))
                    {
                        string pkg = line.Substring(8).Trim();
                        list.Add(pkg + " (" + pkg + ")");
                    }
                }
                if (list.Count > 0 && IsHandleCreated && !IsDisposed)
                {
                    BeginInvoke(new Action(() =>
                    {
                        _phoneAppsCombo.Items.Clear();
                        _phoneAppsCombo.Items.Add("Настройки Android (com.android.settings)");
                        foreach (string s in list) _phoneAppsCombo.Items.Add(s);
                        _phoneAppsCombo.SelectedIndex = 0;
                        ShowToast("Найдено приложений: " + list.Count);
                    }));
                }
            });
        }

        private void LaunchOnPhone(string action, string target)
        {
            _config.EnqueuePhoneCommand(action, target, "");
            _adbPath = ResolveBestAdbPath(_adbPath);
            ThreadPool.QueueUserWorkItem(_ =>
            {
                if (!string.IsNullOrEmpty(_adbPath) && File.Exists(_adbPath))
                {
                    if (action == "open_settings")
                    {
                        RunProcess(_adbPath, "shell am start -a " + target);
                    }
                    else if (action == "open_app" && !string.IsNullOrEmpty(target))
                    {
                        RunProcess(_adbPath, "shell monkey -p " + target + " -c android.intent.category.LAUNCHER 1");
                    }
                }
            });
            ShowToast("Запуск: " + target);
            AppendLog("Команда запуска на телефоне: " + action + " -> " + target);
        }

        private void ApplyPrivateDnsOverAdbAsync(string hostOrOff)
        {
            _adbPath = ResolveBestAdbPath(_adbPath);
            if (string.IsNullOrEmpty(_adbPath) || !File.Exists(_adbPath)) return;
            ThreadPool.QueueUserWorkItem(_ =>
            {
                if (hostOrOff == "off")
                {
                    RunProcess(_adbPath, "shell su -c \"settings put global private_dns_mode off\"");
                }
                else
                {
                    RunProcess(_adbPath, "shell su -c \"settings put global private_dns_mode hostname && settings put global private_dns_specifier " + hostOrOff + "\"");
                }
                AppendLogAsync("Private DNS на телефоне (ADB root): " + hostOrOff);
            });
        }

        private void PushTokenAndPrefsOverAdbIfReady()
        {
            _adbPath = ResolveBestAdbPath(_adbPath);
            if (string.IsNullOrEmpty(_adbPath) || !File.Exists(_adbPath)) return;
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try
                {
                    // Trigger immediate reverse check + sync ping broadcast on phone
                    RunProcess(_adbPath, "reverse tcp:" + _httpPort + " tcp:" + _httpPort);
                    RunProcess(_adbPath, "shell am broadcast -a com.md3.ambientsync.SYNC_NOW");
                }
                catch { }
            });
        }

        private void PopulateGeminiModelCombo(IEnumerable<string> models, string selectModel)
        {
            if (_geminiModelCombo == null) return;
            _updatingGeminiModelUi = true;
            try
            {
                _geminiModelCombo.Items.Clear();
                string target = PcConfigStore.NormalizeGeminiModel(selectModel);
                var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                if (models != null)
                {
                    foreach (string raw in models)
                    {
                        string m = PcConfigStore.NormalizeGeminiModel(raw);
                        if (!string.IsNullOrEmpty(m) && seen.Add(m))
                        {
                            _geminiModelCombo.Items.Add(m);
                        }
                    }
                }
                if (seen.Add(target)) _geminiModelCombo.Items.Insert(0, target);
                int idx = _geminiModelCombo.Items.IndexOf(target);
                if (idx >= 0) _geminiModelCombo.SelectedIndex = idx;
                else if (_geminiModelCombo.Items.Count > 0) _geminiModelCombo.SelectedIndex = 0;
            }
            finally { _updatingGeminiModelUi = false; }
        }

        private void SelectOrAddGeminiModel(string modelId)
        {
            if (_geminiModelCombo == null) return;
            _updatingGeminiModelUi = true;
            try
            {
                string m = PcConfigStore.NormalizeGeminiModel(modelId);
                int idx = _geminiModelCombo.Items.IndexOf(m);
                if (idx < 0)
                {
                    _geminiModelCombo.Items.Insert(0, m);
                    idx = 0;
                }
                _geminiModelCombo.SelectedIndex = idx;
            }
            finally { _updatingGeminiModelUi = false; }
        }

        private void RefreshGeminiModelsAsync(string key, bool silent)
        {
            if (string.IsNullOrWhiteSpace(key))
            {
                if (!silent) ShowToast("Сначала введите API-ключ Gemini!");
                return;
            }
            ThreadPool.QueueUserWorkItem(_ =>
            {
                string err;
                var list = PcHttpBridge.FetchGeminiModelsFromApi(key, out err);
                BeginInvoke(new Action(() =>
                {
                    if (list.Count > 0)
                    {
                        string current = PcConfigStore.NormalizeGeminiModel(_config.GeminiModel);
                        if (!list.Contains(current)) current = list[0];
                        PopulateGeminiModelCombo(list, current);
                        _config.GeminiModel = current;
                        _config.SaveAndBumpVersion();
                        _config.EnqueuePhoneCommand("set_gemini_model", _config.GeminiModel, "");
                        if (!silent) ShowToast("Загружено моделей из API: " + list.Count);
                        AppendLog("Модели Gemini из Google AI Studio API (" + list.Count + "): " + string.Join(", ", list));
                    }
                    else
                    {
                        if (!silent) ShowToast("Не удалось получить модели API");
                        AppendLog("Ошибка списка моделей Gemini API: " + err);
                    }
                }));
            });
        }

        private void TestGeminiTokenAsync(string key)
        {
            if (string.IsNullOrWhiteSpace(key))
            {
                ShowToast("Введите API-ключ Gemini!");
                return;
            }
            string activeModel = PcConfigStore.NormalizeGeminiModel(
                (_geminiModelCombo != null && _geminiModelCombo.SelectedItem != null)
                    ? _geminiModelCombo.SelectedItem.ToString()
                    : _config.GeminiModel);
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try
                {
                    ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
                    string url = "https://generativelanguage.googleapis.com/v1beta/models/"
                        + Uri.EscapeDataString(activeModel) + ":generateContent?key=" + Uri.EscapeDataString(key);
                    var req = (HttpWebRequest)WebRequest.Create(url);
                    req.Method = "POST";
                    req.ContentType = "application/json";
                    req.Timeout = 10000;
                    byte[] body = Encoding.UTF8.GetBytes("{\"contents\":[{\"parts\":[{\"text\":\"Ответь одним словом: Готов\"}]}]}");
                    using (var rs = req.GetRequestStream()) rs.Write(body, 0, body.Length);
                    using (var resp = (HttpWebResponse)req.GetResponse())
                    {
                        BeginInvoke(new Action(() => ShowToast(activeModel + " OK (" + (int)resp.StatusCode + ")!")));
                        AppendLogAsync("Проверка " + activeModel + ": УСПЕШНО (HTTP " + (int)resp.StatusCode + ").");
                    }
                    RefreshGeminiModelsAsync(key, true);
                }
                catch (Exception ex)
                {
                    BeginInvoke(new Action(() => ShowToast("Ошибка " + activeModel + " — жму список API...")));
                    AppendLogAsync("Ошибка теста " + activeModel + ": " + ex.Message);
                    RefreshGeminiModelsAsync(key, false);
                }
            });
        }

        private void TestOpenRgbConnectionAsync()
        {
            ThreadPool.QueueUserWorkItem(_ =>
            {
                bool ok = _openRgb.EnsureConnectedAndRefresh(_config.OpenRgbHost, _config.OpenRgbPort, true);
                if (ok) _openRgb.SetCustomModeOnAll();
                AppendLogAsync(_openRgb.StatusText);
                BeginInvoke(new Action(() =>
                {
                    RefreshNowPlayingUi();
                    ShowToast(ok ? ("OpenRGB: " + _openRgb.ControllerCount + " устр.") : "OpenRGB (6742) не запущен");
                }));
            });
        }

        private static int ModeToIndex(string mode)
        {
            if (mode == "PC_MUSIC") return 1;
            if (mode == "OPENRGB_BLE") return 2;
            return 0;
        }

        private static string IndexToMode(int i)
        {
            if (i == 1) return "PC_MUSIC";
            if (i == 2) return "OPENRGB_BLE";
            return "CAMERA";
        }

        private static int PaletteToIndex(string pal)
        {
            if (pal == "NEON_CLUB") return 1;
            if (pal == "WARM_LOFI") return 2;
            if (pal == "CYBER_ICE") return 3;
            return 0;
        }

        private static void ParseHostPort(string raw, out string host, out int port)
        {
            host = "127.0.0.1";
            port = 6742;
            if (string.IsNullOrWhiteSpace(raw)) return;
            string[] parts = raw.Trim().Split(':');
            if (parts.Length >= 1 && !string.IsNullOrEmpty(parts[0])) host = parts[0].Trim();
            if (parts.Length >= 2) int.TryParse(parts[1].Trim(), out port);
            if (port <= 0) port = 6742;
        }

        private Button MakeMd3Button(string text, int x, int y, int w, int h, Color bg, Color fg)
        {
            var btn = new Button
            {
                Text = text,
                Location = new Point(x, y),
                Size = new Size(w, h),
                FlatStyle = FlatStyle.Flat,
                BackColor = bg,
                ForeColor = fg,
                Font = new Font("Segoe UI Semibold", 9.0f),
                Cursor = Cursors.Hand
            };
            btn.FlatAppearance.BorderSize = 0;
            NativeMethods.ApplyRoundRegion(btn, 16);
            return btn;
        }

        public void SelectTab(int index)
        {
            _activeTab = index;
            for (int i = 0; i < 4; i++)
            {
                _tabPages[i].Visible = (i == index);
            }
            int tabW = Math.Max(1, _tabBarPanel.Width / 4);
            _tabPillTargetX = index * tabW;
            StartAnimLoop();
        }

        private void StartAnimLoop()
        {
            if (_animTimer != null && !_animTimer.Enabled)
            {
                _animTimer.Start();
            }
        }

        private void OnAnimationFrame(object sender, EventArgs e)
        {
            bool needMore = false;

            if (_colorLerpT < 1f)
            {
                _colorLerpT = Math.Min(1f, _colorLerpT + 0.08f);
                float ease = 1f - (float)Math.Pow(1f - _colorLerpT, 3);
                _animDisplayColor = Color.FromArgb(
                    LerpInt(_animStartColor.R, _currentColor.R, ease),
                    LerpInt(_animStartColor.G, _currentColor.G, ease),
                    LerpInt(_animStartColor.B, _currentColor.B, ease));
                needMore = true;
            }

            if (_pulseGlow > 0.01f)
            {
                _pulseGlow *= 0.88f;
                if (_pulseGlow < 0.01f) _pulseGlow = 0f;
                else needMore = true;
            }

            float dx = _tabPillTargetX - _tabPillX;
            if (Math.Abs(dx) > 0.8f)
            {
                _tabPillX += dx * 0.28f;
                needMore = true;
            }
            else
            {
                _tabPillX = _tabPillTargetX;
            }

            if (_toastHoldFrames > 0)
            {
                _toastHoldFrames--;
                _toastAlpha = Math.Min(1f, _toastAlpha + 0.2f);
                needMore = true;
            }
            else if (_toastAlpha > 0.01f)
            {
                _toastAlpha = Math.Max(0f, _toastAlpha - 0.1f);
                needMore = true;
            }

            _tabBarPanel.Invalidate();
            _heroCanvas.Invalidate();
            if (_monitorPreviewCanvas != null) _monitorPreviewCanvas.Invalidate();

            if (!needMore)
            {
                _animTimer.Stop();
            }
        }

        private void ShowToast(string msg)
        {
            _toastMessage = msg;
            _toastHoldFrames = 110;
            _toastAlpha = 0.2f;
            StartAnimLoop();
        }

        private void PaintTabBar(object sender, PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            int w = _tabBarPanel.Width;
            int h = _tabBarPanel.Height;
            int tabW = Math.Max(1, w / 4);
            bool lg = IsLiquidGlass();

            if (lg)
            {
                using (var glassPen = new Pen(Color.FromArgb(65, 220, 245, 255), 1.2f))
                {
                    g.DrawPath(glassPen, CreateRoundRect(1, 1, w - 3, h - 3, 18));
                }
            }

            int pillX = (int)Math.Round(_tabPillX) + 4;
            using (var path = CreateRoundRect(pillX, 4, tabW - 8, h - 8, 16))
            using (var br = new SolidBrush(lg ? Color.FromArgb(44, 108, 138) : Color.FromArgb(79, 55, 139)))
            {
                g.FillPath(br, path);
                if (lg)
                {
                    using (var rim = new Pen(Color.FromArgb(145, 195, 248, 255), 1.2f)) g.DrawPath(rim, path);
                }
            }

            string[] names = { "Обзор и Музыка", "Gemini, DNS, App", "Столы (Код)", "ADB / OpenRGB" };
            using (var font = new Font("Segoe UI Semibold", 8.9f))
            {
                for (int i = 0; i < 4; i++)
                {
                    Color fg = (i == _activeTab) ? Color.White : Color.FromArgb(198, 206, 218);
                    TextRenderer.DrawText(g, names[i], font, new Rectangle(i * tabW, 0, tabW, h),
                        fg, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.NoPrefix);
                }
            }
        }

        private void PaintHeroCard(object sender, PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            bool lg = IsLiquidGlass();

            if (lg)
            {
                using (var bgGrad = new LinearGradientBrush(new Rectangle(0, 0, _heroCanvas.Width, _heroCanvas.Height),
                    Color.FromArgb(42, 180, 232, 255), Color.FromArgb(10, 255, 255, 255), 18f))
                {
                    g.FillRectangle(bgGrad, 0, 0, _heroCanvas.Width, _heroCanvas.Height);
                }
                using (var rim = new Pen(Color.FromArgb(95, 215, 248, 255), 1.5f))
                {
                    g.DrawPath(rim, CreateRoundRect(1, 1, _heroCanvas.Width - 3, _heroCanvas.Height - 3, 22));
                }
            }

            Color c = _animDisplayColor;
            int cx = 62, cy = 64, rOuter = (int)(52 + _pulseGlow * 10);
            if (_pulseGlow > 0.02f)
            {
                using (var haloBr = new SolidBrush(Color.FromArgb((int)(90 * _pulseGlow), c)))
                {
                    g.FillEllipse(haloBr, cx - rOuter, cy - rOuter, rOuter * 2, rOuter * 2);
                }
            }
            using (var path = CreateRoundRect(16, 18, 92, 92, 24))
            using (var br = new SolidBrush(c))
            using (var pen = new Pen(Color.FromArgb(170, 255, 255, 255), 1.6f))
            {
                g.FillPath(br, path);
                g.DrawPath(pen, path);
            }

            if (_toastAlpha > 0.02f && !string.IsNullOrEmpty(_toastMessage))
            {
                int a = (int)(225 * _toastAlpha);
                using (var tPath = CreateRoundRect(_heroCanvas.Width - 268, 10, 254, 28, 14))
                using (var tBr = new SolidBrush(Color.FromArgb(a, 34, 66, 92)))
                using (var txtBr = new SolidBrush(Color.FromArgb((int)(255 * _toastAlpha), 232, 248, 255)))
                using (var f = new Font("Segoe UI Semibold", 8.4f))
                using (var sf = new StringFormat { Alignment = StringAlignment.Center, LineAlignment = StringAlignment.Center })
                {
                    g.FillPath(tBr, tPath);
                    g.DrawString(_toastMessage, f, txtBr, new RectangleF(_heroCanvas.Width - 268, 10, 254, 28), sf);
                }
            }
        }

        private void PaintMonitorPreviews(object sender, PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            int cnt = Math.Max(1, _wallpaper.Monitors.Count);
            int pad = 10;
            int totalW = _monitorPreviewCanvas.Width - pad * 2;
            int totalH = _monitorPreviewCanvas.Height - pad * 2;
            int gap = 10;
            int boxW = (totalW - gap * (cnt - 1)) / cnt;

            for (int i = 0; i < cnt; i++)
            {
                int x = pad + i * (boxW + gap);
                int y = pad + 4;
                int h = totalH - 20;
                using (var path = CreateRoundRect(x, y, boxW, h, 14))
                {
                    if (_styleMode != WallpaperStyleMode.SolidExact)
                    {
                        using (var br = new LinearGradientBrush(new Rectangle(x, y, boxW, h),
                            _animDisplayColor, Color.FromArgb(Math.Max(0, _animDisplayColor.R - 45), Math.Max(0, _animDisplayColor.G - 45), Math.Max(0, _animDisplayColor.B - 45)), 45f))
                        {
                            g.FillPath(br, path);
                        }
                    }
                    else
                    {
                        using (var br = new SolidBrush(_animDisplayColor)) g.FillPath(br, path);
                    }
                    using (var pen = new Pen(Color.FromArgb(140, 255, 255, 255), 1.4f)) g.DrawPath(pen, path);
                }
                string dimText = i < _wallpaper.Monitors.Count
                    ? string.Format("#{0} • {1}x{2}", i + 1, _wallpaper.Monitors[i].Rect.Width, _wallpaper.Monitors[i].Rect.Height)
                    : string.Format("Экран #{0}", i + 1);
                using (var f = new Font("Segoe UI", 8.0f))
                using (var sf = new StringFormat { Alignment = StringAlignment.Center })
                {
                    g.DrawString(dimText, f, Brushes.LightGray, x + boxW / 2f, y + h + 3, sf);
                }
            }
        }

        private void PaintSpectrumCanvas(object sender, PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            int w = _musicSpectrumCanvas.Width;
            int h = _musicSpectrumCanvas.Height;
            using (var f = new Font("Segoe UI Semibold", 8.8f))
            {
                g.DrawString("Аудио-спектр ПК (WASAPI Loopback)", f, Brushes.LightSkyBlue, 10, 8);
            }
            int[] vals = {
                _bassVal, (_bassVal * 3 + _midVal) / 4, _midVal, (_midVal + _highVal) / 2,
                _highVal, _bassVal / 2 + 12, _midVal / 2 + 14, _highVal / 2 + 10
            };
            int barW = 28;
            int startX = 16;
            for (int i = 0; i < vals.Length; i++)
            {
                int v = Math.Max(8, Math.Min(100, vals[i]));
                int bh = (int)((h - 42) * (v / 100f));
                int bx = startX + i * (barW + 8);
                int by = h - 12 - bh;
                using (var pth = CreateRoundRect(bx, by, barW, bh, 8))
                using (var br = new LinearGradientBrush(new Rectangle(bx, by, barW, Math.Max(8, bh)),
                    Color.FromArgb(124, 238, 255), _animDisplayColor, 90f))
                {
                    g.FillPath(br, pth);
                }
            }
        }

        private static GraphicsPath CreateRoundRect(int x, int y, int w, int h, int radius)
        {
            int d = Math.Min(radius, Math.Min(w, h));
            var path = new GraphicsPath();
            if (d <= 0) { path.AddRectangle(new Rectangle(x, y, w, h)); return path; }
            path.AddArc(x, y, d, d, 180, 90);
            path.AddArc(x + w - d, y, d, d, 270, 90);
            path.AddArc(x + w - d, y + h - d, d, d, 0, 90);
            path.AddArc(x, y + h - d, d, d, 90, 90);
            path.CloseFigure();
            return path;
        }

        private static int LerpInt(int a, int b, float t)
        {
            return Math.Max(0, Math.Min(255, (int)Math.Round(a + (b - a) * t)));
        }

        private void LaunchInstallerWizard()
        {
            string exeDir = AppDomain.CurrentDomain.BaseDirectory;
            string rootDir = Directory.GetParent(exeDir.TrimEnd('\\')).FullName;
            string[] candidates = new[]
            {
                Path.Combine(exeDir, "MD3AmbientSyncSetup.exe"),
                Path.Combine(rootDir, "dist", "MD3AmbientSyncSetup.exe"),
                Path.Combine(rootDir, "pc", "MD3AmbientSyncSetup.exe")
            };
            foreach (var path in candidates)
            {
                if (File.Exists(path))
                {
                    Process.Start(new ProcessStartInfo { FileName = path, UseShellExecute = true });
                    ShowToast("Открыт Мастер установки");
                    return;
                }
            }
            OpenFirewallPorts();
            TriggerAdbSetupOnceAsync();
        }

        private void OpenFirewallPorts()
        {
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try
                {
                    RunProcess("netsh", "advfirewall firewall add rule name=\"MD3 Ambient Sync HTTP\" dir=in action=allow protocol=TCP localport=18493");
                    RunProcess("netsh", "advfirewall firewall add rule name=\"MD3 Ambient Sync UDP\" dir=in action=allow protocol=UDP localport=18494");
                    AppendLogAsync("Правила брандмауэра применены (TCP 18493, UDP 18494).");
                    BeginInvoke(new Action(() => ShowToast("Брандмауэр настроен")));
                }
                catch (Exception ex) { AppendLogAsync("Netsh: " + ex.Message); }
            });
        }

        private static bool IsAutostartEnabled()
        {
            try
            {
                using (var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", false))
                {
                    return key != null && key.GetValue("MD3AmbientSync") != null;
                }
            }
            catch { return false; }
        }

        private void SetAutostart(bool enable)
        {
            try
            {
                using (var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", true))
                {
                    if (key == null) return;
                    if (enable)
                    {
                        key.SetValue("MD3AmbientSync", "\"" + Process.GetCurrentProcess().MainModule.FileName + "\"");
                        ShowToast("Автозапуск включён");
                    }
                    else
                    {
                        key.DeleteValue("MD3AmbientSync", false);
                        ShowToast("Автозапуск отключён");
                    }
                }
            }
            catch { }
        }

        private static string GetLocalLanIp()
        {
            try
            {
                foreach (var ip in Dns.GetHostEntry(Dns.GetHostName()).AddressList)
                {
                    if (ip.AddressFamily == AddressFamily.InterNetwork &&
                        !IPAddress.IsLoopback(ip) &&
                        !ip.ToString().StartsWith("169.254.") &&
                        (ip.ToString().StartsWith("192.168.") || ip.ToString().StartsWith("10.") || ip.ToString().StartsWith("172.")))
                    {
                        return ip.ToString();
                    }
                }
            }
            catch { }
            return "127.0.0.1";
        }

        private string BuildMonitorSummary()
        {
            var sb = new StringBuilder();
            sb.AppendFormat("Мониторов: {0}", _wallpaper.Monitors.Count);
            foreach (var m in _wallpaper.Monitors)
            {
                sb.AppendFormat("  [#{0}: {1}x{2}]", m.Index + 1, m.Rect.Width, m.Rect.Height);
            }
            return sb.ToString();
        }

        private void UpdateAdbLabelUi()
        {
            string adbText = _adbStateText + " | " + _cachedLanIp + ":" + _httpPort;
            if (_lastAdbLabelText != adbText && _adbLabel != null && !_adbLabel.IsDisposed)
            {
                _lastAdbLabelText = adbText;
                _adbLabel.Text = adbText;
            }
        }

        private void ScheduleUiColorDispatch(bool immediate)
        {
            try
            {
                if (!IsHandleCreated || IsDisposed) return;
                BeginInvoke(new Action(() =>
                {
                    if (immediate)
                    {
                        _cooldownTimer.Stop();
                        ProcessPendingColorOnUiThread();
                        return;
                    }
                    double elapsedMs = (DateTime.UtcNow - _lastApplyUtc).TotalMilliseconds;
                    if (elapsedMs >= 1800)
                    {
                        _cooldownTimer.Stop();
                        ProcessPendingColorOnUiThread();
                    }
                    else if (!_cooldownTimer.Enabled)
                    {
                        _cooldownTimer.Interval = Math.Max(100, (int)Math.Ceiling(1850 - elapsedMs));
                        _cooldownTimer.Start();
                    }
                }));
            }
            catch { }
        }

        private void ProcessPendingColorOnUiThread()
        {
            Color? toApply = null;
            string sourceCopy;
            string stopTextCopy;
            long pkgCopy;
            long skipCopy;
            lock (_colorLock)
            {
                sourceCopy = _lastSourceText;
                stopTextCopy = _lastStopStatusText;
                pkgCopy = _packetCount;
                skipCopy = _skippedCount;
                if (_hasPendingColor)
                {
                    toApply = _pendingColor;
                    _hasPendingColor = false;
                }
            }

            if (toApply.HasValue)
            {
                Color c = toApply.Value;
                _lastApplyUtc = DateTime.UtcNow;
                _lastAppliedColor = c;
                _animStartColor = _animDisplayColor;
                _currentColor = c;
                _colorLerpT = 0f;
                _pulseGlow = 1f;
                StartAnimLoop();

                int count = _wallpaper.ApplyColor(c, _styleMode);
                if (!string.Equals(_config.OpenRgbDirection, "READ_FROM_OPENRGB", StringComparison.OrdinalIgnoreCase) && _openRgb.IsConnected)
                {
                    ThreadPool.QueueUserWorkItem(_ => _openRgb.PushColorToAll(c, _config.OpenRgbHost, _config.OpenRgbPort));
                }
                _hexLabel.Text = string.Format("#{0:X2}{1:X2}{2:X2}", c.R, c.G, c.B);
                _rgbLabel.Text = string.Format("RGB({0}, {1}, {2}) • {3}", c.R, c.G, c.B, IsLiquidGlass() ? "Liquid Glass" : "MD3 Expressive");
                _sourceLabel.Text = sourceCopy + " • смен: " + pkgCopy + " • стоп: " + skipCopy;
                AppendLog(string.Format("Цвет ({0} мон.): {1} [{2}]", count, _hexLabel.Text, sourceCopy));
            }
            else if (!string.IsNullOrEmpty(stopTextCopy))
            {
                string targetLabel = stopTextCopy + " • стоп: " + skipCopy;
                if (_sourceLabel.Text != targetLabel) _sourceLabel.Text = targetLabel;
            }

            UpdateAdbLabelUi();
        }

        public bool QueueColor(Color c, string source, bool bypassStopSystem)
        {
            bool accepted = true;
            lock (_colorLock)
            {
                Color refColor = _hasPendingColor ? _pendingColor : _lastAppliedColor;
                if (!bypassStopSystem && !refColor.IsEmpty)
                {
                    int dr = c.R - refColor.R;
                    int dg = c.G - refColor.G;
                    int db = c.B - refColor.B;
                    double dist = Math.Sqrt(dr * dr + dg * dg + db * db);
                    if (dist < _stopThreshold)
                    {
                        _skippedCount++;
                        _lastStopStatusText = string.Format("Стоп: схожий цвет Δ{0:F0} < {1}", dist, _stopThreshold);
                        accepted = false;
                    }
                }
                if (accepted)
                {
                    _pendingColor = c;
                    _hasPendingColor = true;
                    _lastSourceText = source;
                    _lastStopStatusText = string.Empty;
                    _packetCount++;
                    if (bypassStopSystem) _lastApplyUtc = DateTime.MinValue;
                }
            }
            ScheduleUiColorDispatch(bypassStopSystem);
            return accepted;
        }

        private void TriggerAdbSetupOnceAsync()
        {
            _adbPath = ResolveBestAdbPath(_adbPath);
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try
                {
                    if (!string.IsNullOrEmpty(_adbPath) && File.Exists(_adbPath))
                    {
                        string devs = RunProcess(_adbPath, "devices");
                        string readySerial = null;
                        bool hasUnauthorized = false;

                        foreach (var rawLine in devs.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
                        {
                            string line = rawLine.Trim();
                            if (line.StartsWith("List of devices", StringComparison.OrdinalIgnoreCase)) continue;
                            if (line.EndsWith("\tdevice") || line.EndsWith(" device"))
                            {
                                readySerial = line.Split(new[] { '\t', ' ' }, StringSplitOptions.RemoveEmptyEntries)[0];
                                break;
                            }
                            if (line.Contains("unauthorized")) hasUnauthorized = true;
                        }

                        if (!string.IsNullOrEmpty(readySerial))
                        {
                            RunProcess(_adbPath, "-s " + readySerial + " reverse tcp:" + _httpPort + " tcp:" + _httpPort);
                            AppendLogAsync("ADB reverse tcp:" + _httpPort + " настроен (" + readySerial + ")");
                            _adbStateText = "ADB: подключён (" + readySerial + ")";
                            BeginInvoke(new Action(() => ShowToast("ADB подключён: " + readySerial)));
                        }
                        else
                        {
                            _adbStateText = hasUnauthorized
                                ? "ADB: разрешите отладку на телефоне"
                                : "Wi-Fi LAN (или нажми «Обновить ADB»)";
                        }
                    }
                    else
                    {
                        _adbStateText = "Wi-Fi LAN (установите ADB в Мастере)";
                    }
                }
                catch { _adbStateText = "Wi-Fi LAN"; }
                try
                {
                    if (IsHandleCreated && !IsDisposed) BeginInvoke(new Action(UpdateAdbLabelUi));
                }
                catch { }
            });
        }

        private static string RunProcess(string exe, string args)
        {
            var psi = new ProcessStartInfo
            {
                FileName = exe,
                Arguments = args,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            };
            psi.EnvironmentVariables["ADB_LIBUSB"] = "0";
            using (var p = Process.Start(psi))
            {
                string outStr = p.StandardOutput.ReadToEnd();
                p.WaitForExit(4500);
                return outStr;
            }
        }

        private void AppendLog(string line)
        {
            if (_logBox == null || _logBox.IsDisposed) return;
            string entry = "[" + DateTime.Now.ToString("HH:mm:ss") + "] " + line + Environment.NewLine;
            _logBox.AppendText(entry);
        }

        public void AppendLogAsync(string line)
        {
            try
            {
                if (IsHandleCreated && !IsDisposed) BeginInvoke(new Action(() => AppendLog(line)));
            }
            catch { }
        }

        [STAThread]
        public static int Main(string[] args)
        {
            NativeMethods.SetProcessDPIAware();
            string exeDir = AppDomain.CurrentDomain.BaseDirectory;
            string rootDir = Directory.GetParent(exeDir.TrimEnd('\\')).FullName;
            string cacheDir = Path.Combine(exeDir, "cache");
            string adbPath = Path.Combine(rootDir, ".tools", "platform-tools", "adb.exe");
            if (!File.Exists(adbPath))
            {
                string alt = Path.Combine(exeDir, "adb.exe");
                if (File.Exists(alt)) adbPath = alt;
            }

            if (args.Length >= 2 && args[0] == "--apply-once")
            {
                Color c;
                if (!PcHttpBridge.TryParseColor(args[1], out c)) return 2;
                WallpaperStyleMode m = (args.Length >= 3 && args[2] == "glow")
                    ? WallpaperStyleMode.Md3Glow
                    : WallpaperStyleMode.SolidExact;
                var mgr = new WallpaperManager(cacheDir);
                int cnt = mgr.ApplyColor(c, m);
                Console.WriteLine("APPLIED=" + cnt + " MONITORS=" + mgr.Monitors.Count);
                return cnt > 0 ? 0 : 1;
            }

            if (args.Length >= 1 && args[0] == "--restore")
            {
                var mgr = new WallpaperManager(cacheDir);
                mgr.RestoreOriginal();
                Console.WriteLine("RESTORED");
                return 0;
            }

            if (args.Length >= 1 && args[0] == "--probe")
            {
                var mgr = new WallpaperManager(cacheDir);
                Console.WriteLine("MONITORS=" + mgr.Monitors.Count);
                return 0;
            }

            string captureOut = null;
            int captureTab = 0;
            int port = 18493;
            for (int i = 0; i < args.Length - 1; i++)
            {
                if (args[i] == "--port") int.TryParse(args[i + 1], out port);
                if (args[i] == "--capture-ui") captureOut = args[i + 1];
                if (args[i] == "--capture-tab") int.TryParse(args[i + 1], out captureTab);
            }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            var form = new MainForm(cacheDir, adbPath, port, !string.IsNullOrEmpty(captureOut));
            if (!string.IsNullOrEmpty(captureOut))
            {
                form.Shown += (s, e) =>
                {
                    form.SelectTab(captureTab);
                    form._tabPillX = form._tabPillTargetX;
                    form._tabBarPanel.Invalidate();
                    form._bassVal = 78;
                    form._midVal = 62;
                    form._highVal = 45;
                    form.QueueColor(Color.FromArgb(0, 229, 255), "Музыка ПК / USB ADB (v2.2.0)", true);
                    var t = new System.Windows.Forms.Timer { Interval = 800 };
                    t.Tick += (s2, e2) =>
                    {
                        t.Stop();
                        using (var bmp = new Bitmap(form.Width, form.Height))
                        {
                            form.DrawToBitmap(bmp, new Rectangle(0, 0, form.Width, form.Height));
                            bmp.Save(captureOut, ImageFormat.Png);
                        }
                        if (form._bridge != null) form._bridge.Stop();
                        if (form._audioEngine != null) form._audioEngine.Dispose();
                        if (form._openRgb != null) form._openRgb.Dispose();
                        if (form._trayIcon != null) form._trayIcon.Visible = false;
                        form._wallpaper.RestoreOriginal();
                        Environment.Exit(0);
                    };
                    t.Start();
                };
            }
            Application.Run(form);
            return 0;
        }
    }
}
