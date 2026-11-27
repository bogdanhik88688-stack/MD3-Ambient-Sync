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
            if (c.Width <= 0 || c.Height <= 0) return;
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
                    // COLORREF is 0x00BBGGRR
                    uint colorRef = (uint)((color.B << 16) | (color.G << 8) | color.R);
                    dw.SetBackgroundColor(colorRef);
                    dw.SetPosition(4); // DWPOS_FILL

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
        private readonly string _adbPath;
        private int _httpPort = 18493;
        private readonly int _udpPort = 18494;

        private TcpListener _tcpServer;
        private UdpClient _udpServer;
        private CancellationTokenSource _cts;

        private readonly object _colorLock = new object();
        private Color _pendingColor;
        private bool _hasPendingColor;
        private Color _currentColor = Color.FromArgb(103, 80, 164); // MD3 Primary
        private WallpaperStyleMode _styleMode = WallpaperStyleMode.SolidExact;
        private DateTime _lastApplyUtc = DateTime.MinValue;
        private Color _lastAppliedColor = Color.Empty;
        private int _stopThreshold = 32; // Euclidean RGB threshold to ignore similar colors
        private long _packetCount;
        private long _skippedCount;
        private string _adbStateText = "ADB: проверка по кнопке или при запуске";
        private string _lastSourceText = "Ожидание сигнала с телефона";
        private string _lastStopStatusText = string.Empty;
        private string _cachedLanIp;
        private string _lastAdbLabelText = string.Empty;

        private Panel _swatchPanel;
        private Label _hexLabel;
        private Label _rgbLabel;
        private Label _monitorLabel;
        private Label _adbLabel;
        private Label _sourceLabel;
        private ComboBox _styleCombo;
        private ComboBox _stopCombo;
        private TextBox _logBox;
        private NotifyIcon _trayIcon;
        private System.Windows.Forms.Timer _cooldownTimer;

        public MainForm(string cacheDir, string adbPath, int httpPort)
        {
            _httpPort = httpPort;
            _adbPath = adbPath;
            _cachedLanIp = GetLocalLanIp();
            _wallpaper = new WallpaperManager(cacheDir);
            InitUi();
            StartServers();
            TriggerAdbSetupOnceAsync();
        }

        private void InitUi()
        {
            AutoScaleMode = AutoScaleMode.None;
            Text = "MD3 Ambient Sync — Dual-Monitor Controller";
            Size = new Size(560, 600);
            MinimumSize = new Size(520, 540);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(20, 18, 24);
            ForeColor = Color.FromArgb(230, 224, 233);
            Font = new Font("Segoe UI", 10f);

            var header = new Label
            {
                Text = "MD3 Ambient Sync",
                Font = new Font("Segoe UI Semibold", 18f),
                ForeColor = Color.FromArgb(230, 224, 233),
                Location = new Point(22, 16),
                AutoSize = true
            };
            Controls.Add(header);

            var subtitle = new Label
            {
                Text = "Синхронизация цвета подсветки с обоями на 2 мониторах",
                Font = new Font("Segoe UI", 9.5f),
                ForeColor = Color.FromArgb(202, 196, 208),
                Location = new Point(24, 50),
                AutoSize = true
            };
            Controls.Add(subtitle);

            var card = new Panel
            {
                Location = new Point(24, 84),
                Size = new Size(496, 128),
                BackColor = Color.FromArgb(33, 31, 38),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            card.SizeChanged += (s, e) => NativeMethods.ApplyRoundRegion(card, 28);
            NativeMethods.ApplyRoundRegion(card, 28);
            Controls.Add(card);

            _swatchPanel = new Panel
            {
                Location = new Point(16, 16),
                Size = new Size(96, 96),
                BackColor = _currentColor
            };
            NativeMethods.ApplyRoundRegion(_swatchPanel, 24);
            card.Controls.Add(_swatchPanel);

            _hexLabel = new Label
            {
                Text = "#6750A4",
                Font = new Font("Consolas", 20f, FontStyle.Bold),
                ForeColor = Color.White,
                Location = new Point(128, 16),
                AutoSize = true
            };
            card.Controls.Add(_hexLabel);

            _rgbLabel = new Label
            {
                Text = "RGB(103, 80, 164)",
                Font = new Font("Segoe UI", 10f),
                ForeColor = Color.FromArgb(202, 196, 208),
                Location = new Point(130, 54),
                AutoSize = true
            };
            card.Controls.Add(_rgbLabel);

            _sourceLabel = new Label
            {
                Text = _lastSourceText,
                Font = new Font("Segoe UI", 9f),
                ForeColor = Color.FromArgb(208, 188, 255),
                Location = new Point(130, 82),
                Size = new Size(350, 32)
            };
            card.Controls.Add(_sourceLabel);

            var infoCard = new Panel
            {
                Location = new Point(24, 224),
                Size = new Size(496, 98),
                BackColor = Color.FromArgb(33, 31, 38),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            infoCard.SizeChanged += (s, e) => NativeMethods.ApplyRoundRegion(infoCard, 24);
            NativeMethods.ApplyRoundRegion(infoCard, 24);
            Controls.Add(infoCard);

            _monitorLabel = new Label
            {
                Text = BuildMonitorSummary(),
                Font = new Font("Segoe UI", 9.5f),
                ForeColor = Color.FromArgb(230, 224, 233),
                Location = new Point(16, 12),
                Size = new Size(464, 42)
            };
            infoCard.Controls.Add(_monitorLabel);

            _adbLabel = new Label
            {
                Text = "ADB: проверка... | Порт HTTP: " + _httpPort + " | UDP: " + _udpPort,
                Font = new Font("Segoe UI", 9.5f),
                ForeColor = Color.FromArgb(168, 218, 181),
                Location = new Point(16, 58),
                Size = new Size(464, 26)
            };
            infoCard.Controls.Add(_adbLabel);

            var modeLbl = new Label
            {
                Text = "Режим обоев:",
                Location = new Point(24, 338),
                AutoSize = true
            };
            Controls.Add(modeLbl);

            _styleCombo = new ComboBox
            {
                Location = new Point(126, 334),
                Size = new Size(195, 28),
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
                QueueColor(_currentColor, "Смена режима", true);
            };
            Controls.Add(_styleCombo);

            var testBtn = new Button
            {
                Text = "Тест цвет",
                Location = new Point(332, 332),
                Size = new Size(92, 32),
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(79, 55, 139),
                ForeColor = Color.White
            };
            testBtn.FlatAppearance.BorderSize = 0;
            NativeMethods.ApplyRoundRegion(testBtn, 18);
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
            Controls.Add(testBtn);

            var restoreBtn = new Button
            {
                Text = "Сброс",
                Location = new Point(432, 332),
                Size = new Size(88, 32),
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(54, 52, 59),
                ForeColor = Color.White
            };
            restoreBtn.FlatAppearance.BorderSize = 0;
            NativeMethods.ApplyRoundRegion(restoreBtn, 18);
            restoreBtn.Click += (s, e) =>
            {
                _wallpaper.RestoreOriginal();
                AppendLog("Восстановлены исходные обои на всех мониторах.");
            };
            Controls.Add(restoreBtn);

            var adbBtn = new Button
            {
                Text = "Обновить ADB",
                Location = new Point(332, 370),
                Size = new Size(188, 30),
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(43, 41, 48),
                ForeColor = Color.FromArgb(208, 188, 255)
            };
            adbBtn.FlatAppearance.BorderSize = 0;
            NativeMethods.ApplyRoundRegion(adbBtn, 16);
            adbBtn.Click += (s, e) => TriggerAdbSetupOnceAsync();
            Controls.Add(adbBtn);

            var stopLbl = new Label
            {
                Text = "Стоп-фильтр:",
                Location = new Point(24, 376),
                AutoSize = true
            };
            Controls.Add(stopLbl);

            _stopCombo = new ComboBox
            {
                Location = new Point(126, 372),
                Size = new Size(195, 28),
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
                AppendLog("Порог стоп-системы обоев: Δ" + _stopThreshold);
            };
            Controls.Add(_stopCombo);

            _logBox = new TextBox
            {
                Location = new Point(24, 416),
                Size = new Size(496, 128),
                Multiline = true,
                ReadOnly = true,
                ScrollBars = ScrollBars.Vertical,
                BackColor = Color.FromArgb(14, 13, 18),
                ForeColor = Color.FromArgb(190, 186, 198),
                Font = new Font("Consolas", 8.5f),
                BorderStyle = BorderStyle.FixedSingle,
                Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
            };
            Controls.Add(_logBox);

            _trayIcon = new NotifyIcon
            {
                Icon = SystemIcons.Application,
                Text = "MD3 Ambient Sync",
                Visible = true
            };
            var trayMenu = new ContextMenuStrip();
            trayMenu.Items.Add("Открыть окно", null, (s, e) => { Show(); WindowState = FormWindowState.Normal; Activate(); });
            trayMenu.Items.Add("Восстановить исходные обои", null, (s, e) => _wallpaper.RestoreOriginal());
            trayMenu.Items.Add("Выход", null, (s, e) => { _trayIcon.Visible = false; Application.Exit(); });
            _trayIcon.ContextMenuStrip = trayMenu;
            _trayIcon.DoubleClick += (s, e) => { Show(); WindowState = FormWindowState.Normal; Activate(); };

            // Event-driven one-shot cooldown timer: 0% CPU when no colors are arriving!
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
                try { if (_tcpServer != null) _tcpServer.Stop(); } catch { }
                try { if (_udpServer != null) _udpServer.Close(); } catch { }
                if (_trayIcon != null) _trayIcon.Visible = false;
            };

            HandleCreated += (s, e) =>
            {
                NativeMethods.EnableDarkTitleBar(Handle);
                UpdateAdbLabelUi();
            };
            AppendLog("Запущен сервер на 0.0.0.0:" + _httpPort + " (HTTP) и UDP:" + _udpPort + " | IP: " + _cachedLanIp);
            AppendLog(_monitorLabel.Text.Replace("\n", " | "));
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
                _currentColor = c;

                int count = _wallpaper.ApplyColor(c, _styleMode);
                _swatchPanel.BackColor = c;
                _hexLabel.Text = string.Format("#{0:X2}{1:X2}{2:X2}", c.R, c.G, c.B);
                _rgbLabel.Text = string.Format("RGB({0}, {1}, {2})", c.R, c.G, c.B);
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
                // Compare against the active target (pending color if waiting, else last applied color)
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
                    if (bypassStopSystem)
                    {
                        _lastApplyUtc = DateTime.MinValue;
                    }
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
                if (!token.IsCancellationRequested)
                    AppendLogAsync("HTTP ошибка: " + ex.Message);
            }
        }

        private void HandleHttpClient(TcpClient client)
        {
            using (client)
            {
                client.ReceiveTimeout = 3000;
                client.SendTimeout = 3000;
                try
                {
                    using (var stream = client.GetStream())
                    {
                        byte[] buf = new byte[8192];
                        int totalRead = 0;
                        int headerEnd = -1;

                        while (totalRead < buf.Length)
                        {
                            int n = stream.Read(buf, totalRead, buf.Length - totalRead);
                            if (n <= 0) break;
                            totalRead += n;
                            string partial = Encoding.UTF8.GetString(buf, 0, totalRead);
                            headerEnd = partial.IndexOf("\r\n\r\n", StringComparison.Ordinal);
                            if (headerEnd >= 0) break;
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
                                "{{\"ok\":true,\"monitors\":{0},\"hex\":\"#{1:X2}{2:X2}{3:X2}\"}}",
                                _wallpaper.Monitors.Count,
                                _currentColor.R, _currentColor.G, _currentColor.B
                            );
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
                            responseJson = "{\"ok\":true,\"service\":\"md3-ambient-sync\"}";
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
            // One-shot ADB setup without any background timer polling to keep idle CPU at 0%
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
                        _adbStateText = "Wi-Fi LAN (ADB не найден)";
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
                p.WaitForExit(3000);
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

            int port = 18493;
            for (int i = 0; i < args.Length - 1; i++)
            {
                if (args[i] == "--port") int.TryParse(args[i + 1], out port);
            }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm(cacheDir, adbPath, port));
            return 0;
        }
    }
}
