using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

namespace AmbientSyncPC
{
    [StructLayout(LayoutKind.Sequential)]
    public struct RECT
    {
        public int Left;
        public int Top;
        public int Right;
        public int Bottom;
        public int Width { get { return Right - Left; } }
        public int Height { get { return Bottom - Top; } }
    }

    [ComImport]
    [Guid("B92B56A9-8B55-4E14-9A89-0199BBB6F93B")]
    [InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface IDesktopWallpaper
    {
        [PreserveSig] int SetWallpaper([MarshalAs(UnmanagedType.LPWStr)] string monitorID, [MarshalAs(UnmanagedType.LPWStr)] string wallpaper);
        [PreserveSig] int GetWallpaper([MarshalAs(UnmanagedType.LPWStr)] string monitorID, out IntPtr wallpaperPtr);
        [PreserveSig] int GetMonitorDevicePathAt(uint monitorIndex, out IntPtr monitorIDPtr);
        [PreserveSig] int GetMonitorDevicePathCount(out uint count);
        [PreserveSig] int GetMonitorRECT([MarshalAs(UnmanagedType.LPWStr)] string monitorID, out RECT displayRect);
        [PreserveSig] int SetBackgroundColor(uint color);
        [PreserveSig] int GetBackgroundColor(out uint color);
        [PreserveSig] int SetPosition(int position);
        [PreserveSig] int GetPosition(out int position);
        [PreserveSig] int SetSlideshow(IntPtr items);
        [PreserveSig] int GetSlideshow(out IntPtr items);
        [PreserveSig] int SetSlideshowOptions(int options, uint slideshowTick);
        [PreserveSig] int GetSlideshowOptions(out int options, out uint slideshowTick);
        [PreserveSig] int AdvanceSlideshow([MarshalAs(UnmanagedType.LPWStr)] string monitorID, int direction);
        [PreserveSig] int GetStatus(out int state);
        [PreserveSig] int Enable([MarshalAs(UnmanagedType.Bool)] bool enable);
    }

    [ComImport]
    [Guid("C2CF3110-460E-4FC1-B9D0-8A1C0C9CC4BD")]
    public class DesktopWallpaperClass { }

    public class MonitorInfo
    {
        public int Index;
        public string DevicePath;
        public RECT Rect;
        public string CurrentWallpaper;
        public string OriginalWallpaper;
    }

    public static class NativeMethods
    {
        public const int SPI_SETDESKWALLPAPER = 0x0014;
        public const int SPIF_UPDATEINIFILE = 0x01;
        public const int SPIF_SENDCHANGE = 0x02;

        [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        public static extern bool SystemParametersInfo(int uAction, int uParam, string lpvParam, int fuWinIni);

        [DllImport("user32.dll")]
        public static extern bool SetProcessDPIAware();

        [DllImport("gdi32.dll")]
        public static extern IntPtr CreateRoundRectRgn(int nLeftRect, int nTopRect, int nRightRect, int nBottomRect, int nWidthEllipse, int nHeightEllipse);

        [DllImport("dwmapi.dll")]
        public static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

        public static void ApplyRoundRegion(Control c, int radius)
        {
            if (c == null || c.Width <= 0 || c.Height <= 0) return;
            IntPtr hRgn = CreateRoundRectRgn(0, 0, c.Width + 1, c.Height + 1, radius, radius);
            if (hRgn != IntPtr.Zero) c.Region = Region.FromHrgn(hRgn);
        }

        public static void EnableDarkTitleBar(IntPtr hwnd)
        {
            int val = 1;
            if (DwmSetWindowAttribute(hwnd, 20, ref val, sizeof(int)) != 0)
            {
                DwmSetWindowAttribute(hwnd, 19, ref val, sizeof(int));
            }
        }
    }

    public enum WallpaperStyleMode
    {
        SolidExact = 0,
        Md3Glow = 1
    }

    public sealed class BufferedPanel : Panel
    {
        public BufferedPanel()
        {
            DoubleBuffered = true;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            UpdateStyles();
        }
    }

    public class WallpaperManager
    {
        private readonly string _cacheDir;
        private readonly string _backupFile;
        private readonly List<MonitorInfo> _monitors = new List<MonitorInfo>();
        private int _toggle;
        private uint _originalBgColor;
        private int _originalPosition = 4;
        private readonly object _lock = new object();

        public IReadOnlyList<MonitorInfo> Monitors { get { return _monitors; } }

        public WallpaperManager(string cacheDir)
        {
            _cacheDir = cacheDir;
            _backupFile = Path.Combine(_cacheDir, "original_wallpapers.txt");
            Directory.CreateDirectory(_cacheDir);
            SnapshotCurrentState();
            SaveBackupIfNeeded();
        }

        private IDesktopWallpaper CreateCom()
        {
            return (IDesktopWallpaper)new DesktopWallpaperClass();
        }

        private static string PtrToStringAndFree(IntPtr ptr)
        {
            if (ptr == IntPtr.Zero) return string.Empty;
            try { return Marshal.PtrToStringUni(ptr) ?? string.Empty; }
            finally { Marshal.FreeCoTaskMem(ptr); }
        }

        public void SnapshotCurrentState()
        {
            lock (_lock)
            {
                _monitors.Clear();
                IDesktopWallpaper dw = CreateCom();
                try
                {
                    uint count = 0;
                    dw.GetMonitorDevicePathCount(out count);
                    dw.GetBackgroundColor(out _originalBgColor);
                    dw.GetPosition(out _originalPosition);

                    for (uint i = 0; i < count; i++)
                    {
                        IntPtr idPtr;
                        if (dw.GetMonitorDevicePathAt(i, out idPtr) != 0) continue;
                        string id = PtrToStringAndFree(idPtr);
                        if (string.IsNullOrEmpty(id)) continue;

                        RECT r;
                        int hrRect = dw.GetMonitorRECT(id, out r);
                        if (hrRect != 0 || r.Width <= 0 || r.Height <= 0) continue;

                        IntPtr wallPtr;
                        dw.GetWallpaper(id, out wallPtr);
                        string origWall = PtrToStringAndFree(wallPtr);

                        _monitors.Add(new MonitorInfo
                        {
                            Index = _monitors.Count,
                            DevicePath = id,
                            Rect = r,
                            CurrentWallpaper = origWall,
                            OriginalWallpaper = origWall
                        });
                    }
                }
                finally
                {
                    Marshal.ReleaseComObject(dw);
                }
            }
        }

        public int ApplyColor(Color color, WallpaperStyleMode mode)
        {
            lock (_lock)
            {
                if (_monitors.Count == 0) SnapshotCurrentState();

                IDesktopWallpaper dw = CreateCom();
                int updatedCount = 0;
                try
                {
                    dw.Enable(true);
                    uint colorRef = (uint)((color.B << 16) | (color.G << 8) | color.R);
                    dw.SetBackgroundColor(colorRef);
                    dw.SetPosition(4);

                    int slot = (_toggle++) & 1;

                    if (mode == WallpaperStyleMode.SolidExact)
                    {
                        string path = Path.Combine(_cacheDir, string.Format("wall_solid_{0}.bmp", slot));
                        RenderWallpaperBitmap(path, 64, 64, color, mode);
                        foreach (var mon in _monitors)
                        {
                            int hr = dw.SetWallpaper(mon.DevicePath, path);
                            if (hr == 0) updatedCount++;
                        }
                    }
                    else
                    {
                        foreach (var mon in _monitors)
                        {
                            int w = Math.Max(160, Math.Min(480, mon.Rect.Width / 3));
                            int h = Math.Max(90, Math.Min(270, mon.Rect.Height / 3));
                            string path = Path.Combine(_cacheDir, string.Format("wall_m{0}_{1}.bmp", mon.Index, slot));
                            RenderWallpaperBitmap(path, w, h, color, mode);

                            int hr = dw.SetWallpaper(mon.DevicePath, path);
                            if (hr == 0) updatedCount++;
                        }
                    }
                }
                finally
                {
                    Marshal.ReleaseComObject(dw);
                }

                if (updatedCount == 0)
                {
                    string fallbackPath = Path.Combine(_cacheDir, "wall_fallback.bmp");
                    RenderWallpaperBitmap(fallbackPath, 1920, 1080, color, mode);
                    NativeMethods.SystemParametersInfo(
                        NativeMethods.SPI_SETDESKWALLPAPER,
                        0,
                        fallbackPath,
                        NativeMethods.SPIF_UPDATEINIFILE | NativeMethods.SPIF_SENDCHANGE
                    );
                }

                return updatedCount;
            }
        }

        private void SaveBackupIfNeeded()
        {
            lock (_lock)
            {
                bool alreadyCached = false;
                foreach (var m in _monitors)
                {
                    if (!string.IsNullOrEmpty(m.OriginalWallpaper) &&
                        m.OriginalWallpaper.StartsWith(_cacheDir, StringComparison.OrdinalIgnoreCase))
                    {
                        alreadyCached = true;
                        break;
                    }
                }
                if (alreadyCached && File.Exists(_backupFile))
                {
                    LoadBackupIntoMonitors();
                    return;
                }
                var lines = new List<string>();
                lines.Add("BG|" + _originalBgColor + "|" + _originalPosition);
                foreach (var m in _monitors)
                {
                    lines.Add("MON|" + m.DevicePath + "|" + (m.OriginalWallpaper ?? string.Empty));
                }
                File.WriteAllLines(_backupFile, lines.ToArray(), Encoding.UTF8);
            }
        }

        private void LoadBackupIntoMonitors()
        {
            if (!File.Exists(_backupFile)) return;
            foreach (var line in File.ReadAllLines(_backupFile, Encoding.UTF8))
            {
                var parts = line.Split(new[] { '|' }, 3);
                if (parts.Length == 3 && parts[0] == "BG")
                {
                    uint.TryParse(parts[1], out _originalBgColor);
                    int.TryParse(parts[2], out _originalPosition);
                }
                else if (parts.Length == 3 && parts[0] == "MON")
                {
                    foreach (var m in _monitors)
                    {
                        if (m.DevicePath == parts[1]) m.OriginalWallpaper = parts[2];
                    }
                }
            }
        }

        public void RestoreOriginal()
        {
            lock (_lock)
            {
                LoadBackupIntoMonitors();
                IDesktopWallpaper dw = CreateCom();
                try
                {
                    dw.SetBackgroundColor(_originalBgColor);
                    dw.SetPosition(_originalPosition);
                    foreach (var mon in _monitors)
                    {
                        dw.SetWallpaper(mon.DevicePath, mon.OriginalWallpaper ?? string.Empty);
                    }
                }
                finally
                {
                    Marshal.ReleaseComObject(dw);
                }
            }
        }

        private static void RenderWallpaperBitmap(string filePath, int width, int height, Color baseColor, WallpaperStyleMode mode)
        {
            using (var bmp = new Bitmap(width, height, PixelFormat.Format24bppRgb))
            using (var g = Graphics.FromImage(bmp))
            {
                g.SmoothingMode = SmoothingMode.HighQuality;
                if (mode == WallpaperStyleMode.SolidExact)
                {
                    g.Clear(baseColor);
                }
                else
                {
                    Color outer = AdjustLuminance(baseColor, 0.72f);
                    Color inner = AdjustLuminance(baseColor, 1.18f);
                    g.Clear(outer);

                    using (var path = new GraphicsPath())
                    {
                        int cx = width / 2;
                        int cy = height / 2;
                        int rx = (int)(width * 0.75);
                        int ry = (int)(height * 0.85);
                        path.AddEllipse(cx - rx, cy - ry, rx * 2, ry * 2);

                        using (var pgb = new PathGradientBrush(path))
                        {
                            pgb.CenterColor = baseColor;
                            pgb.SurroundColors = new[] { outer };
                            g.FillEllipse(pgb, cx - rx, cy - ry, rx * 2, ry * 2);
                        }
                    }

                    using (var path2 = new GraphicsPath())
                    {
                        int rx2 = (int)(width * 0.36);
                        int ry2 = (int)(height * 0.44);
                        path2.AddEllipse((width / 2) - rx2, (height / 2) - ry2, rx2 * 2, ry2 * 2);
                        using (var pgb2 = new PathGradientBrush(path2))
                        {
                            pgb2.CenterColor = Color.FromArgb(95, inner);
                            pgb2.SurroundColors = new[] { Color.FromArgb(0, baseColor) };
                            g.FillEllipse(pgb2, (width / 2) - rx2, (height / 2) - ry2, rx2 * 2, ry2 * 2);
                        }
                    }
                }
                bmp.Save(filePath, ImageFormat.Bmp);
            }
        }

        private static Color AdjustLuminance(Color c, float factor)
        {
            int r = ClampByte((int)Math.Round(c.R * factor));
            int g = ClampByte((int)Math.Round(c.G * factor));
            int b = ClampByte((int)Math.Round(c.B * factor));
            return Color.FromArgb(r, g, b);
        }

        private static int ClampByte(int v)
        {
            if (v < 0) return 0;
            if (v > 255) return 255;
            return v;
        }
    }

    public class MainForm : Form
    {
        private readonly WallpaperManager _wallpaper;
        private string _adbPath;
        private int _httpPort = 18493;
        private readonly int _udpPort = 18494;

        private TcpListener _tcpServer;
        private UdpClient _udpServer;
        private CancellationTokenSource _cts;

        private readonly object _colorLock = new object();
        private Color _pendingColor;
        private bool _hasPendingColor;
        private Color _currentColor = Color.FromArgb(103, 80, 164);
        private Color _animStartColor = Color.FromArgb(103, 80, 164);
        private Color _animDisplayColor = Color.FromArgb(103, 80, 164);
        private WallpaperStyleMode _styleMode = WallpaperStyleMode.SolidExact;
        private DateTime _lastApplyUtc = DateTime.MinValue;
        private Color _lastAppliedColor = Color.Empty;
        private int _stopThreshold = 32;
        private long _packetCount;
        private long _skippedCount;
        private string _adbStateText = "ADB: проверка при запуске";
        private string _lastSourceText = "Ожидание сигнала с телефона";
        private string _lastStopStatusText = string.Empty;
        private string _cachedLanIp;
        private string _lastAdbLabelText = string.Empty;

        // Animation state (60fps ONLY during transitions -> 0% idle CPU!)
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

        private BufferedPanel _tabBarPanel;
        private BufferedPanel _heroCanvas;
        private BufferedPanel _monitorPreviewCanvas;
        private BufferedPanel[] _tabPages = new BufferedPanel[3];
        private Label _hexLabel;
        private Label _rgbLabel;
        private Label _monitorLabel;
        private Label _adbLabel;
        private Label _sourceLabel;
        private ComboBox _styleCombo;
        private ComboBox _stopCombo;
        private CheckBox _autostartChk;
        private TextBox _logBox;
        private NotifyIcon _trayIcon;

        public MainForm(string cacheDir, string adbPath, int httpPort)
        {
            _httpPort = httpPort;
            _adbPath = ResolveBestAdbPath(adbPath);
            _cachedLanIp = GetLocalLanIp();
            _wallpaper = new WallpaperManager(cacheDir);
            InitUi();
            StartServers();
            TriggerAdbSetupOnceAsync();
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
            Text = "MD3 Ambient Sync v1.8.3 — ПК Контроллер";
            Size = new Size(620, 650);
            MinimumSize = new Size(560, 580);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(18, 17, 23);
            ForeColor = Color.FromArgb(230, 224, 233);
            Font = new Font("Segoe UI", 9.8f);

            // Stationary Top Header
            var topHeader = new BufferedPanel
            {
                Location = new Point(20, 14),
                Size = new Size(564, 52),
                BackColor = Color.Transparent,
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            topHeader.Paint += (s, e) =>
            {
                e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
                using (var br = new SolidBrush(Color.FromArgb(208, 188, 255)))
                using (var fTitle = new Font("Segoe UI Semibold", 16f))
                using (var fSub = new Font("Segoe UI", 8.8f))
                {
                    e.Graphics.DrawString("MD3 Ambient Sync  v1.8.3", fTitle, Brushes.White, 2, 0);
                    e.Graphics.DrawString("Анимации обоев • USB ADB & Wi-Fi • Погодный шлюз", fSub, br, 4, 29);
                }
            };
            Controls.Add(topHeader);

            var setupHeaderBtn = MakeMd3Button("Мастер установки / ADB", 392, 22, 192, 34,
                Color.FromArgb(79, 55, 139), Color.FromArgb(234, 221, 255));
            setupHeaderBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            setupHeaderBtn.Click += (s, e) => LaunchInstallerWizard();
            Controls.Add(setupHeaderBtn);

            // Animated 3-Tab Pill Switcher (Обзор | ADB и Сеть | Настройки)
            _tabBarPanel = new BufferedPanel
            {
                Location = new Point(20, 74),
                Size = new Size(564, 40),
                BackColor = Color.FromArgb(30, 28, 36),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            _tabBarPanel.SizeChanged += (s, e) => NativeMethods.ApplyRoundRegion(_tabBarPanel, 20);
            NativeMethods.ApplyRoundRegion(_tabBarPanel, 20);
            _tabBarPanel.Paint += PaintTabBar;
            _tabBarPanel.MouseClick += (s, e) =>
            {
                int w = Math.Max(1, _tabBarPanel.Width / 3);
                int idx = Math.Max(0, Math.Min(2, e.X / w));
                SelectTab(idx);
            };
            Controls.Add(_tabBarPanel);

            // Hero Animated Ambient Swatch + Dual Monitor Live Canvas
            _heroCanvas = new BufferedPanel
            {
                Location = new Point(20, 124),
                Size = new Size(564, 132),
                BackColor = Color.FromArgb(28, 26, 34),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            _heroCanvas.SizeChanged += (s, e) => NativeMethods.ApplyRoundRegion(_heroCanvas, 26);
            NativeMethods.ApplyRoundRegion(_heroCanvas, 26);
            _heroCanvas.Paint += PaintHeroCard;
            Controls.Add(_heroCanvas);

            _hexLabel = new Label
            {
                Text = "#6750A4",
                Font = new Font("Consolas", 20f, FontStyle.Bold),
                ForeColor = Color.White,
                BackColor = Color.Transparent,
                Location = new Point(128, 16),
                AutoSize = true
            };
            _heroCanvas.Controls.Add(_hexLabel);

            _rgbLabel = new Label
            {
                Text = "RGB(103, 80, 164) • 0% CPU в простое",
                Font = new Font("Segoe UI", 9.5f),
                ForeColor = Color.FromArgb(202, 196, 208),
                BackColor = Color.Transparent,
                Location = new Point(130, 52),
                AutoSize = true
            };
            _heroCanvas.Controls.Add(_rgbLabel);

            _sourceLabel = new Label
            {
                Text = _lastSourceText,
                Font = new Font("Segoe UI", 9.2f),
                ForeColor = Color.FromArgb(208, 188, 255),
                BackColor = Color.Transparent,
                Location = new Point(130, 78),
                Size = new Size(418, 38)
            };
            _heroCanvas.Controls.Add(_sourceLabel);

            // Build Tab Pages container area
            for (int i = 0; i < 3; i++)
            {
                _tabPages[i] = new BufferedPanel
                {
                    Location = new Point(20, 266),
                    Size = new Size(564, 178),
                    BackColor = Color.FromArgb(28, 26, 34),
                    Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
                    Visible = (i == 0)
                };
                _tabPages[i].SizeChanged += (s, e) => NativeMethods.ApplyRoundRegion((Control)s, 22);
                NativeMethods.ApplyRoundRegion(_tabPages[i], 22);
                Controls.Add(_tabPages[i]);
            }

            BuildTab0Overview(_tabPages[0]);
            BuildTab1Connection(_tabPages[1]);
            BuildTab2Settings(_tabPages[2]);

            // Shared Activity Log Box below tabs
            _logBox = new TextBox
            {
                Location = new Point(20, 454),
                Size = new Size(564, 140),
                Multiline = true,
                ReadOnly = true,
                ScrollBars = ScrollBars.Vertical,
                BackColor = Color.FromArgb(14, 13, 18),
                ForeColor = Color.FromArgb(190, 186, 198),
                Font = new Font("Consolas", 8.6f),
                BorderStyle = BorderStyle.FixedSingle,
                Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
            };
            Controls.Add(_logBox);

            _trayIcon = new NotifyIcon
            {
                Icon = SystemIcons.Application,
                Text = "MD3 Ambient Sync v1.8.3",
                Visible = true
            };
            var trayMenu = new ContextMenuStrip();
            trayMenu.Items.Add("Открыть окно", null, (s, e) => { Show(); WindowState = FormWindowState.Normal; Activate(); });
            trayMenu.Items.Add("Восстановить обои", null, (s, e) => { _wallpaper.RestoreOriginal(); ShowToast("Обои восстановлены"); });
            trayMenu.Items.Add("Выход", null, (s, e) => { _trayIcon.Visible = false; Application.Exit(); });
            _trayIcon.ContextMenuStrip = trayMenu;
            _trayIcon.DoubleClick += (s, e) => { Show(); WindowState = FormWindowState.Normal; Activate(); };

            // On-demand 60fps animation timer: stops automatically when transitions finish (0% idle CPU!)
            _animTimer = new System.Windows.Forms.Timer { Interval = 16 };
            _animTimer.Tick += OnAnimationFrame;

            _cooldownTimer = new System.Windows.Forms.Timer { Interval = 1850 };
            _cooldownTimer.Tick += (s, e) =>
            {
                _cooldownTimer.Stop();
                ProcessPendingColorOnUiThread();
            };

            FormClosing += (s, e) =>
            {
                if (_cts != null) _cts.Cancel();
                if (_cooldownTimer != null) _cooldownTimer.Stop();
                if (_animTimer != null) _animTimer.Stop();
                try { if (_tcpServer != null) _tcpServer.Stop(); } catch { }
                try { if (_udpServer != null) _udpServer.Close(); } catch { }
                if (_trayIcon != null) _trayIcon.Visible = false;
            };

            HandleCreated += (s, e) =>
            {
                NativeMethods.EnableDarkTitleBar(Handle);
                UpdateAdbLabelUi();
            };

            AppendLog("Запущен MD3 Ambient Sync v1.8.3 на HTTP:" + _httpPort + " / UDP:" + _udpPort + " | IP: " + _cachedLanIp);
            AppendLog(BuildMonitorSummary());
        }

        private void BuildTab0Overview(BufferedPanel p)
        {
            var lblTitle = new Label
            {
                Text = "Превью подключённых мониторов (живой цвет)",
                Font = new Font("Segoe UI Semibold", 10f),
                ForeColor = Color.FromArgb(208, 188, 255),
                Location = new Point(16, 12),
                AutoSize = true
            };
            p.Controls.Add(lblTitle);

            _monitorPreviewCanvas = new BufferedPanel
            {
                Location = new Point(16, 38),
                Size = new Size(340, 122),
                BackColor = Color.FromArgb(18, 17, 23)
            };
            NativeMethods.ApplyRoundRegion(_monitorPreviewCanvas, 16);
            _monitorPreviewCanvas.Paint += PaintMonitorPreviews;
            p.Controls.Add(_monitorPreviewCanvas);

            var testBtn = MakeMd3Button("🎨 Тест цвета", 374, 38, 170, 38,
                Color.FromArgb(79, 55, 139), Color.White);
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

            var quickCycleBtn = MakeMd3Button("✨ Демо градиент", 374, 82, 170, 36,
                Color.FromArgb(49, 45, 62), Color.FromArgb(230, 224, 233));
            quickCycleBtn.Click += (s, e) =>
            {
                Color[] samples = { Color.FromArgb(0, 229, 255), Color.FromArgb(255, 42, 133), Color.FromArgb(0, 230, 118), Color.FromArgb(124, 77, 255) };
                Color next = samples[(int)(DateTime.UtcNow.Ticks % samples.Length)];
                QueueColor(next, "Демо пресет", true);
            };
            p.Controls.Add(quickCycleBtn);

            var restoreBtn = MakeMd3Button("↺ Сбросить обои", 374, 124, 170, 36,
                Color.FromArgb(54, 52, 59), Color.White);
            restoreBtn.Click += (s, e) =>
            {
                _wallpaper.RestoreOriginal();
                ShowToast("Исходные обои восстановлены");
                AppendLog("Восстановлены исходные обои на всех мониторах.");
            };
            p.Controls.Add(restoreBtn);
        }

        private void BuildTab1Connection(BufferedPanel p)
        {
            _monitorLabel = new Label
            {
                Text = BuildMonitorSummary(),
                Font = new Font("Segoe UI", 9.6f),
                ForeColor = Color.FromArgb(230, 224, 233),
                Location = new Point(16, 14),
                Size = new Size(530, 26)
            };
            p.Controls.Add(_monitorLabel);

            _adbLabel = new Label
            {
                Text = "ADB: проверка... | Порт HTTP: " + _httpPort + " | UDP: " + _udpPort,
                Font = new Font("Segoe UI Semibold", 9.8f),
                ForeColor = Color.FromArgb(168, 218, 181),
                Location = new Point(16, 44),
                Size = new Size(530, 26)
            };
            p.Controls.Add(_adbLabel);

            var adbBtn = MakeMd3Button("🔌 Обновить ADB USB-туннель", 16, 82, 256, 38,
                Color.FromArgb(79, 55, 139), Color.White);
            adbBtn.Click += (s, e) => TriggerAdbSetupOnceAsync();
            p.Controls.Add(adbBtn);

            var wizardBtn = MakeMd3Button("⚙ Установить ADB / APK (Мастер)", 286, 82, 260, 38,
                Color.FromArgb(51, 68, 58), Color.FromArgb(182, 242, 200));
            wizardBtn.Click += (s, e) => LaunchInstallerWizard();
            p.Controls.Add(wizardBtn);

            var fwBtn = MakeMd3Button("🛡 Открыть порты Брандмауэра", 16, 128, 256, 36,
                Color.FromArgb(43, 41, 48), Color.FromArgb(208, 188, 255));
            fwBtn.Click += (s, e) => OpenFirewallPorts();
            p.Controls.Add(fwBtn);

            var copyIpBtn = MakeMd3Button("📋 Копировать IP: " + _cachedLanIp, 286, 128, 260, 36,
                Color.FromArgb(43, 41, 48), Color.FromArgb(230, 224, 233));
            copyIpBtn.Click += (s, e) =>
            {
                try { Clipboard.SetText(_cachedLanIp); ShowToast("IP скопирован: " + _cachedLanIp); } catch { }
            };
            p.Controls.Add(copyIpBtn);
        }

        private void BuildTab2Settings(BufferedPanel p)
        {
            p.Controls.Add(new Label
            {
                Text = "Стиль обоев:",
                Location = new Point(16, 18),
                AutoSize = true
            });

            _styleCombo = new ComboBox
            {
                Location = new Point(146, 14),
                Size = new Size(220, 28),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(43, 41, 48),
                ForeColor = Color.White
            };
            _styleCombo.Items.Add("Точный цвет (заливка)");
            _styleCombo.Items.Add("MD3 Свечение (градиент)");
            _styleCombo.SelectedIndex = 0;
            _styleCombo.SelectedIndexChanged += (s, e) =>
            {
                _styleMode = _styleCombo.SelectedIndex == 1
                    ? WallpaperStyleMode.Md3Glow
                    : WallpaperStyleMode.SolidExact;
                QueueColor(_currentColor, "Смена стиля", true);
            };
            p.Controls.Add(_styleCombo);

            p.Controls.Add(new Label
            {
                Text = "Стоп-фильтр:",
                Location = new Point(16, 56),
                AutoSize = true
            });

            _stopCombo = new ComboBox
            {
                Location = new Point(146, 52),
                Size = new Size(220, 28),
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = Color.FromArgb(43, 41, 48),
                ForeColor = Color.White
            };
            _stopCombo.Items.Add("Мягкий (Δ18)");
            _stopCombo.Items.Add("Обычный (Δ32) — эконом CPU");
            _stopCombo.Items.Add("Строгий (Δ55) — макс. тишина");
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
                AppendLog("Порог стоп-фильтра: Δ" + _stopThreshold);
            };
            p.Controls.Add(_stopCombo);

            _autostartChk = new CheckBox
            {
                Text = "Запускать MD3 Ambient Sync автоматически при входе в Windows",
                Location = new Point(16, 94),
                Size = new Size(520, 26),
                ForeColor = Color.FromArgb(230, 224, 233),
                Checked = IsAutostartEnabled()
            };
            _autostartChk.CheckedChanged += (s, e) => SetAutostart(_autostartChk.Checked);
            p.Controls.Add(_autostartChk);

            var wizardBtn = MakeMd3Button("🛠 Запустить Мастер установки (ADB + Ярлык)", 16, 128, 350, 36,
                Color.FromArgb(79, 55, 139), Color.White);
            wizardBtn.Click += (s, e) => LaunchInstallerWizard();
            p.Controls.Add(wizardBtn);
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
                Font = new Font("Segoe UI Semibold", 9.4f),
                Cursor = Cursors.Hand
            };
            btn.FlatAppearance.BorderSize = 0;
            NativeMethods.ApplyRoundRegion(btn, 18);
            return btn;
        }

        private void SelectTab(int index)
        {
            _activeTab = index;
            for (int i = 0; i < 3; i++)
            {
                _tabPages[i].Visible = (i == index);
            }
            int tabW = Math.Max(1, _tabBarPanel.Width / 3);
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
            int tabW = Math.Max(1, w / 3);

            int pillX = (int)Math.Round(_tabPillX) + 4;
            using (var path = CreateRoundRect(pillX, 4, tabW - 8, h - 8, 16))
            using (var br = new SolidBrush(Color.FromArgb(79, 55, 139)))
            {
                g.FillPath(br, path);
            }

            string[] names = { "◉ Обзор", "⇄ ADB и Сеть", "⚙ Настройки" };
            using (var font = new Font("Segoe UI Semibold", 9.6f))
            {
                for (int i = 0; i < 3; i++)
                {
                    Color fg = (i == _activeTab) ? Color.White : Color.FromArgb(202, 196, 208);
                    TextRenderer.DrawText(g, names[i], font, new Rectangle(i * tabW, 0, tabW, h),
                        fg, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
                }
            }
        }

        private void PaintHeroCard(object sender, PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;

            Color c = _animDisplayColor;
            int cx = 64, cy = 66, rOuter = (int)(54 + _pulseGlow * 10);
            if (_pulseGlow > 0.02f)
            {
                using (var haloBr = new SolidBrush(Color.FromArgb((int)(90 * _pulseGlow), c)))
                {
                    g.FillEllipse(haloBr, cx - rOuter, cy - rOuter, rOuter * 2, rOuter * 2);
                }
            }
            using (var path = CreateRoundRect(16, 18, 96, 96, 26))
            using (var br = new SolidBrush(c))
            using (var pen = new Pen(Color.FromArgb(140, 255, 255, 255), 1.5f))
            {
                g.FillPath(br, path);
                g.DrawPath(pen, path);
            }

            if (_toastAlpha > 0.02f && !string.IsNullOrEmpty(_toastMessage))
            {
                int a = (int)(225 * _toastAlpha);
                using (var tPath = CreateRoundRect(_heroCanvas.Width - 235, 10, 222, 28, 14))
                using (var tBr = new SolidBrush(Color.FromArgb(a, 55, 42, 92)))
                using (var txtBr = new SolidBrush(Color.FromArgb((int)(255 * _toastAlpha), 240, 232, 255)))
                using (var f = new Font("Segoe UI Semibold", 8.6f))
                using (var sf = new StringFormat { Alignment = StringAlignment.Center, LineAlignment = StringAlignment.Center })
                {
                    g.FillPath(tBr, tPath);
                    g.DrawString(_toastMessage, f, txtBr, new RectangleF(_heroCanvas.Width - 235, 10, 222, 28), sf);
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
                int h = totalH - 18;
                using (var path = CreateRoundRect(x, y, boxW, h, 14))
                {
                    if (_styleMode == WallpaperStyleMode.Md3Glow)
                    {
                        using (var br = new LinearGradientBrush(new Rectangle(x, y, boxW, h),
                            _animDisplayColor, Color.FromArgb(Math.Max(0, _animDisplayColor.R - 40), Math.Max(0, _animDisplayColor.G - 40), Math.Max(0, _animDisplayColor.B - 40)), 45f))
                        {
                            g.FillPath(br, path);
                        }
                    }
                    else
                    {
                        using (var br = new SolidBrush(_animDisplayColor))
                        {
                            g.FillPath(br, path);
                        }
                    }
                    using (var pen = new Pen(Color.FromArgb(140, 255, 255, 255), 1.5f))
                    {
                        g.DrawPath(pen, path);
                    }
                }
                string dimText = i < _wallpaper.Monitors.Count
                    ? string.Format("#{0} • {1}x{2}", i + 1, _wallpaper.Monitors[i].Rect.Width, _wallpaper.Monitors[i].Rect.Height)
                    : string.Format("Экран #{0}", i + 1);
                using (var f = new Font("Segoe UI", 8.2f))
                using (var sf = new StringFormat { Alignment = StringAlignment.Center })
                {
                    g.DrawString(dimText, f, Brushes.LightGray, x + boxW / 2f, y + h + 2, sf);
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
            ShowToast("Выполнена быстрая настройка ADB");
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
                catch (Exception ex)
                {
                    AppendLogAsync("Для правила брандмауэра нужны права администратора: " + ex.Message);
                }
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
                _hexLabel.Text = string.Format("#{0:X2}{1:X2}{2:X2}", c.R, c.G, c.B);
                _rgbLabel.Text = string.Format("RGB({0}, {1}, {2}) • 0% CPU в простое", c.R, c.G, c.B);
                _sourceLabel.Text = sourceCopy + " • смен: " + pkgCopy + " • стоп: " + skipCopy;
                AppendLog(string.Format("Обои обновлены ({0} монитора): {1} RGB({2},{3},{4})", count, _hexLabel.Text, c.R, c.G, c.B));
            }
            else if (!string.IsNullOrEmpty(stopTextCopy))
            {
                string targetLabel = stopTextCopy + " • стоп: " + skipCopy;
                if (_sourceLabel.Text != targetLabel) _sourceLabel.Text = targetLabel;
            }

            UpdateAdbLabelUi();
        }

        private bool QueueColor(Color c, string source, bool bypassStopSystem)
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

        private void StartServers()
        {
            _cts = new CancellationTokenSource();
            var httpThread = new Thread(() => RunHttpLoop(_cts.Token)) { IsBackground = true };
            httpThread.Start();

            if (_httpPort == 18493)
            {
                var udpThread = new Thread(() => RunUdpDiscoveryLoop(_cts.Token)) { IsBackground = true };
                udpThread.Start();
            }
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
                    ThreadPool.QueueUserWorkItem(_ => HandleHttpClient(client));
                }
            }
            catch (Exception ex)
            {
                if (!token.IsCancellationRequested) AppendLogAsync("HTTP ошибка: " + ex.Message);
            }
        }

        private void HandleHttpClient(TcpClient client)
        {
            using (client)
            {
                client.ReceiveTimeout = 3500;
                client.SendTimeout = 3500;
                try
                {
                    using (var stream = client.GetStream())
                    {
                        byte[] buf = new byte[8192];
                        int totalRead = 0;
                        while (totalRead < buf.Length)
                        {
                            int n = stream.Read(buf, totalRead, buf.Length - totalRead);
                            if (n <= 0) break;
                            totalRead += n;
                            if (Encoding.UTF8.GetString(buf, 0, totalRead).IndexOf("\r\n\r\n", StringComparison.Ordinal) >= 0) break;
                        }
                        if (totalRead == 0) return;

                        string reqText = Encoding.UTF8.GetString(buf, 0, totalRead);
                        int splitIdx = reqText.IndexOf("\r\n\r\n", StringComparison.Ordinal);
                        string headersPart = splitIdx >= 0 ? reqText.Substring(0, splitIdx) : reqText;
                        string bodyPart = splitIdx >= 0 ? reqText.Substring(splitIdx + 4) : string.Empty;

                        var clMatch = Regex.Match(headersPart, @"Content-Length:\s*(\d+)", RegexOptions.IgnoreCase);
                        int contentLen = clMatch.Success ? int.Parse(clMatch.Groups[1].Value) : 0;
                        while (Encoding.UTF8.GetByteCount(bodyPart) < contentLen && totalRead < buf.Length)
                        {
                            int n = stream.Read(buf, totalRead, buf.Length - totalRead);
                            if (n <= 0) break;
                            totalRead += n;
                            bodyPart = Encoding.UTF8.GetString(buf, splitIdx + 4, totalRead - (splitIdx + 4));
                        }

                        string firstLine = headersPart.Split('\n')[0].Trim();
                        string responseJson;

                        if (firstLine.StartsWith("GET /ping", StringComparison.OrdinalIgnoreCase) ||
                            firstLine.StartsWith("GET /status", StringComparison.OrdinalIgnoreCase))
                        {
                            responseJson = string.Format(
                                "{{\"ok\":true,\"version\":\"1.8.3\",\"monitors\":{0},\"hex\":\"#{1:X2}{2:X2}{3:X2}\"}}",
                                _wallpaper.Monitors.Count,
                                _currentColor.R, _currentColor.G, _currentColor.B
                            );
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
                                string remoteIp = ((IPEndPoint)client.Client.RemoteEndPoint).Address.ToString();
                                string src = (remoteIp == "127.0.0.1" || remoteIp == "::1")
                                    ? "USB ADB (Телефон)"
                                    : "Wi-Fi (" + remoteIp + ")";
                                bool accepted = QueueColor(parsed, src, manualBypass);
                                responseJson = string.Format(
                                    "{{\"ok\":true,\"skipped\":{0},\"applied\":\"#{1:X2}{2:X2}{3:X2}\",\"monitors\":{4}}}",
                                    accepted ? "false" : "true",
                                    parsed.R, parsed.G, parsed.B, _wallpaper.Monitors.Count
                                );
                            }
                            else
                            {
                                responseJson = "{\"ok\":false,\"error\":\"invalid_color\"}";
                            }
                        }
                        else
                        {
                            responseJson = "{\"ok\":true,\"service\":\"md3-ambient-sync\",\"version\":\"1.8.3\"}";
                        }

                        byte[] bodyBytes = Encoding.UTF8.GetBytes(responseJson);
                        string header = "HTTP/1.1 200 OK\r\n" +
                                        "Content-Type: application/json; charset=utf-8\r\n" +
                                        "Content-Length: " + bodyBytes.Length + "\r\n" +
                                        "Connection: close\r\n\r\n";
                        byte[] headerBytes = Encoding.ASCII.GetBytes(header);
                        stream.Write(headerBytes, 0, headerBytes.Length);
                        stream.Write(bodyBytes, 0, bodyBytes.Length);
                    }
                }
                catch { }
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

        private static bool TryParseColor(string input, out Color color)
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
                            AppendLogAsync("ADB reverse tcp:" + _httpPort + " настроен для " + readySerial);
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
                catch
                {
                    _adbStateText = "Wi-Fi LAN";
                }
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
                p.WaitForExit(3500);
                return outStr;
            }
        }

        private void AppendLog(string line)
        {
            if (_logBox == null || _logBox.IsDisposed) return;
            string entry = "[" + DateTime.Now.ToString("HH:mm:ss") + "] " + line + Environment.NewLine;
            _logBox.AppendText(entry);
        }

        private void AppendLogAsync(string line)
        {
            try
            {
                if (IsHandleCreated) BeginInvoke(new Action(() => AppendLog(line)));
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
                if (!TryParseColor(args[1], out c)) return 2;
                WallpaperStyleMode m = (args.Length >= 3 && args[2] == "glow")
                    ? WallpaperStyleMode.Md3Glow
                    : WallpaperStyleMode.SolidExact;
                var mgr = new WallpaperManager(cacheDir);
                int cnt = mgr.ApplyColor(c, m);
                Console.WriteLine("APPLIED=" + cnt + " MONITORS=" + mgr.Monitors.Count);
                foreach (var mon in mgr.Monitors)
                {
                    Console.WriteLine("MON " + mon.Index + " " + mon.Rect.Width + "x" + mon.Rect.Height + " " + mon.DevicePath);
                }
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
                foreach (var mon in mgr.Monitors)
                {
                    Console.WriteLine("MON " + mon.Index + " " + mon.Rect.Left + "," + mon.Rect.Top + " " + mon.Rect.Width + "x" + mon.Rect.Height + " CURR=" + mon.CurrentWallpaper + " ORIG=" + mon.OriginalWallpaper);
                }
                return 0;
            }

            string captureOut = null;
            int port = 18493;
            for (int i = 0; i < args.Length - 1; i++)
            {
                if (args[i] == "--port") int.TryParse(args[i + 1], out port);
                if (args[i] == "--capture-ui") captureOut = args[i + 1];
            }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            var form = new MainForm(cacheDir, adbPath, port);
            if (!string.IsNullOrEmpty(captureOut))
            {
                form.Shown += (s, e) =>
                {
                    form.QueueColor(Color.FromArgb(0, 229, 255), "USB ADB (Galaxy S3 Duos)", true);
                    var t = new System.Windows.Forms.Timer { Interval = 750 };
                    t.Tick += (s2, e2) =>
                    {
                        t.Stop();
                        using (var bmp = new Bitmap(form.Width, form.Height))
                        {
                            form.DrawToBitmap(bmp, new Rectangle(0, 0, form.Width, form.Height));
                            bmp.Save(captureOut, ImageFormat.Png);
                        }
                        form._wallpaper.RestoreOriginal();
                        Application.Exit();
                    };
                    t.Start();
                };
            }
            Application.Run(form);
            return 0;
        }
    }
}
