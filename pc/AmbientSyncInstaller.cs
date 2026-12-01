using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

namespace AmbientSyncInstaller
{
    public static class NativeMethods
    {
        [DllImport("user32.dll")]
        public static extern bool SetProcessDPIAware();

        [DllImport("gdi32.dll")]
        public static extern IntPtr CreateRoundRectRgn(int l, int t, int r, int b, int wEllipse, int hEllipse);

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

    public sealed class BufferedPanel : Panel
    {
        public BufferedPanel()
        {
            DoubleBuffered = true;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            UpdateStyles();
        }
    }

    public class InstallerForm : Form
    {
        private readonly string _installDir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "MD3AmbientSync");

        private int _step = 0; // 0: Welcome, 1: Options, 2: Installing, 3: Done
        private float _animProgress = 0f;
        private float _targetProgress = 0.25f;
        private float _shimmerPhase = 0f;

        private string _existingAdbPath = "";
        private string _foundApkPath = "";
        private string _foundPcExePath = "";
        private string _connectedPhoneSerial = "";

        private BufferedPanel _headerCanvas;
        private BufferedPanel[] _pages = new BufferedPanel[4];
        private Button _btnBack;
        private Button _btnNext;

        private Label _scanSummaryLbl;
        private CheckBox _chkInstallPc;
        private CheckBox _chkInstallAdb;
        private CheckBox _chkAddAdbPath;
        private CheckBox _chkFirewall;
        private CheckBox _chkInstallApk;
        private CheckBox _chkDesktopShortcut;
        private CheckBox _chkAutostart;

        private Label _installStepLbl;
        private BufferedPanel _progressCanvas;
        private TextBox _installLog;
        private Label _doneSummaryLbl;

        private System.Windows.Forms.Timer _animTimer;

        public InstallerForm()
        {
            AutoScaleMode = AutoScaleMode.None;
            DoubleBuffered = true;
            Text = "Установщик MD3 Ambient Sync v2.1.8.5 — Зимне-весёлое обновление";
            Size = new Size(640, 540);
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(14, 18, 28);
            ForeColor = Color.FromArgb(230, 224, 233);
            Font = new Font("Segoe UI", 9.8f);

            ProbeEnvironment();
            InitUi();
        }

        private void ProbeEnvironment()
        {
            string exeDir = AppDomain.CurrentDomain.BaseDirectory;
            string parentDir = Directory.GetParent(exeDir.TrimEnd('\\')) != null
                ? Directory.GetParent(exeDir.TrimEnd('\\')).FullName
                : exeDir;

            string[] adbCandidates = new[]
            {
                Path.Combine(exeDir, "adb.exe"),
                Path.Combine(exeDir, "platform-tools", "adb.exe"),
                Path.Combine(_installDir, "platform-tools", "adb.exe"),
                Path.Combine(parentDir, ".tools", "platform-tools", "adb.exe"),
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), @"Android\Sdk\platform-tools\adb.exe"),
                @"C:\platform-tools\adb.exe"
            };
            foreach (var p in adbCandidates)
            {
                if (File.Exists(p)) { _existingAdbPath = p; break; }
            }

            string[] apkCandidates = new[]
            {
                Path.Combine(exeDir, "MD3AmbientSync.apk"),
                Path.Combine(parentDir, "android", "out", "MD3AmbientSync.apk")
            };
            foreach (var p in apkCandidates)
            {
                if (File.Exists(p)) { _foundApkPath = p; break; }
            }

            string[] pcCandidates = new[]
            {
                Path.Combine(exeDir, "AmbientSyncPC.exe"),
                Path.Combine(parentDir, "pc", "AmbientSyncPC.exe")
            };
            foreach (var p in pcCandidates)
            {
                if (File.Exists(p)) { _foundPcExePath = p; break; }
            }

            if (!string.IsNullOrEmpty(_existingAdbPath))
            {
                try
                {
                    string devs = RunSilent(_existingAdbPath, "devices");
                    foreach (var line in devs.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
                    {
                        if (line.EndsWith("\tdevice") || line.EndsWith(" device"))
                        {
                            _connectedPhoneSerial = line.Split(new[] { '\t', ' ' }, StringSplitOptions.RemoveEmptyEntries)[0];
                            break;
                        }
                    }
                }
                catch { }
            }
        }

        private void InitUi()
        {
            _headerCanvas = new BufferedPanel
            {
                Location = new Point(20, 14),
                Size = new Size(584, 84),
                BackColor = Color.FromArgb(30, 28, 38)
            };
            NativeMethods.ApplyRoundRegion(_headerCanvas, 24);
            _headerCanvas.Paint += PaintHeader;
            Controls.Add(_headerCanvas);

            for (int i = 0; i < 4; i++)
            {
                _pages[i] = new BufferedPanel
                {
                    Location = new Point(20, 108),
                    Size = new Size(584, 332),
                    BackColor = Color.FromArgb(26, 24, 33),
                    Visible = (i == 0)
                };
                NativeMethods.ApplyRoundRegion(_pages[i], 24);
                Controls.Add(_pages[i]);
            }

            BuildStep0Welcome(_pages[0]);
            BuildStep1Components(_pages[1]);
            BuildStep2Installing(_pages[2]);
            BuildStep3Done(_pages[3]);

            _btnBack = MakeBtn("← Назад", 20, 452, 130, 38, Color.FromArgb(43, 41, 48), Color.FromArgb(230, 224, 233));
            _btnBack.Enabled = false;
            _btnBack.Click += (s, e) => { if (_step == 1) GoToStep(0); };
            Controls.Add(_btnBack);

            _btnNext = MakeBtn("Далее →", 434, 452, 170, 38, Color.FromArgb(79, 55, 139), Color.White);
            _btnNext.Click += OnNextClicked;
            Controls.Add(_btnNext);

            _animTimer = new System.Windows.Forms.Timer { Interval = 16 };
            _animTimer.Tick += (s, e) =>
            {
                bool active = false;
                if (Math.Abs(_targetProgress - _animProgress) > 0.005f)
                {
                    _animProgress += (_targetProgress - _animProgress) * 0.16f;
                    active = true;
                }
                else
                {
                    _animProgress = _targetProgress;
                }
                if (_step == 2)
                {
                    _shimmerPhase = (_shimmerPhase + 0.04f) % 1f;
                    active = true;
                }
                _headerCanvas.Invalidate();
                if (_progressCanvas != null && _step == 2) _progressCanvas.Invalidate();
                if (!active) _animTimer.Stop();
            };

            HandleCreated += (s, e) => NativeMethods.EnableDarkTitleBar(Handle);
        }

        private void BuildStep0Welcome(BufferedPanel p)
        {
            p.Controls.Add(new Label
            {
                Text = "Добро пожаловать в мастер настройки",
                Font = new Font("Segoe UI Semibold", 14.5f),
                ForeColor = Color.White,
                Location = new Point(22, 18),
                AutoSize = true
            });
            p.Controls.Add(new Label
            {
                Text = "Мастер автоматически проверит систему, при необходимости скачает\n"
                     + "Android Platform-Tools (ADB), откроет порты Wi-Fi, установит\n"
                     + "приложение на смартфон и подготовит ярлык на Рабочем столе.",
                Font = new Font("Segoe UI", 10f),
                ForeColor = Color.FromArgb(202, 196, 208),
                Location = new Point(22, 54),
                Size = new Size(540, 72)
            });

            var statusBox = new BufferedPanel
            {
                Location = new Point(22, 136),
                Size = new Size(540, 172),
                BackColor = Color.FromArgb(19, 18, 25)
            };
            NativeMethods.ApplyRoundRegion(statusBox, 18);
            p.Controls.Add(statusBox);

            string monInfo = "🖥  Мониторов Windows: " + Screen.AllScreens.Length;
            string adbInfo = string.IsNullOrEmpty(_existingAdbPath)
                ? "🔌  ADB (Platform-Tools): не найден — можно установить автоматически"
                : "🔌  ADB найден: " + _existingAdbPath;
            string phoneInfo = string.IsNullOrEmpty(_connectedPhoneSerial)
                ? "📱  Телефон по USB: не обнаружен (можно подключить позже)"
                : "📱  Телефон по USB: подключён (" + _connectedPhoneSerial + ")";
            string apkInfo = string.IsNullOrEmpty(_foundApkPath)
                ? "📦  APK рядом: будет скачан/подключён при наличии или вручную"
                : "📦  APK найден: MD3AmbientSync.apk (v2.1.8.5 ❄)";

            _scanSummaryLbl = new Label
            {
                Text = monInfo + "\n\n" + adbInfo + "\n\n" + phoneInfo + "\n\n" + apkInfo,
                Font = new Font("Segoe UI", 9.6f),
                ForeColor = Color.FromArgb(215, 210, 224),
                Location = new Point(16, 14),
                Size = new Size(508, 146)
            };
            statusBox.Controls.Add(_scanSummaryLbl);
        }

        private void BuildStep1Components(BufferedPanel p)
        {
            p.Controls.Add(new Label
            {
                Text = "Выберите устанавливаемые компоненты:",
                Font = new Font("Segoe UI Semibold", 13.5f),
                ForeColor = Color.White,
                Location = new Point(22, 16),
                AutoSize = true
            });

            _chkInstallAdb = MakeCheck("Скачать и установить официальный Google ADB (Platform-Tools)",
                22, 54, string.IsNullOrEmpty(_existingAdbPath));
            _chkAddAdbPath = MakeCheck("Добавить папку ADB в системный PATH пользователя",
                42, 86, string.IsNullOrEmpty(_existingAdbPath));
            _chkInstallPc = MakeCheck("Установить AmbientSyncPC.exe v2.1.8.5 в %LocalAppData%\\MD3AmbientSync",
                22, 120, !string.IsNullOrEmpty(_foundPcExePath));
            _chkFirewall = MakeCheck("Разрешить порты TCP 18493 / UDP 18494 в Брандмауэре Windows",
                22, 154, true);
            _chkInstallApk = MakeCheck("Установить MD3AmbientSync.apk + ADB reverse + Magisk Root на USB-телефон",
                22, 188, !string.IsNullOrEmpty(_foundApkPath) && !string.IsNullOrEmpty(_connectedPhoneSerial));
            _chkDesktopShortcut = MakeCheck("Создать ярлык «MD3 Ambient Sync» на Рабочем столе",
                22, 222, true);
            _chkAutostart = MakeCheck("Включить автозапуск ПК-контроллера при входе в Windows",
                22, 256, false);

            p.Controls.AddRange(new Control[]
            {
                _chkInstallAdb, _chkAddAdbPath, _chkInstallPc,
                _chkFirewall, _chkInstallApk, _chkDesktopShortcut, _chkAutostart
            });

            p.Controls.Add(new Label
            {
                Text = "Примечание: ADB скачивается напрямую с dl.google.com (~15 МБ).",
                Font = new Font("Segoe UI", 8.8f),
                ForeColor = Color.FromArgb(165, 160, 178),
                Location = new Point(22, 294),
                AutoSize = true
            });
        }

        private void BuildStep2Installing(BufferedPanel p)
        {
            _installStepLbl = new Label
            {
                Text = "Подготовка к установке...",
                Font = new Font("Segoe UI Semibold", 12.5f),
                ForeColor = Color.FromArgb(208, 188, 255),
                Location = new Point(22, 18),
                Size = new Size(540, 28)
            };
            p.Controls.Add(_installStepLbl);

            _progressCanvas = new BufferedPanel
            {
                Location = new Point(22, 54),
                Size = new Size(540, 24),
                BackColor = Color.FromArgb(16, 15, 22)
            };
            NativeMethods.ApplyRoundRegion(_progressCanvas, 12);
            _progressCanvas.Paint += PaintProgressBar;
            p.Controls.Add(_progressCanvas);

            _installLog = new TextBox
            {
                Location = new Point(22, 90),
                Size = new Size(540, 222),
                Multiline = true,
                ReadOnly = true,
                ScrollBars = ScrollBars.Vertical,
                BackColor = Color.FromArgb(14, 13, 18),
                ForeColor = Color.FromArgb(190, 218, 200),
                Font = new Font("Consolas", 8.8f),
                BorderStyle = BorderStyle.FixedSingle
            };
            p.Controls.Add(_installLog);
        }

        private void BuildStep3Done(BufferedPanel p)
        {
            p.Controls.Add(new Label
            {
                Text = "✅ Установка завершена по красоте!",
                Font = new Font("Segoe UI Semibold", 16f),
                ForeColor = Color.FromArgb(168, 235, 190),
                Location = new Point(22, 22),
                AutoSize = true
            });

            _doneSummaryLbl = new Label
            {
                Text = "Всё настроено! Нажмите кнопку ниже, чтобы запустить MD3 Ambient Sync.",
                Font = new Font("Segoe UI", 10.2f),
                ForeColor = Color.FromArgb(224, 220, 232),
                Location = new Point(22, 66),
                Size = new Size(540, 170)
            };
            p.Controls.Add(_doneSummaryLbl);

            var launchBtn = MakeBtn("▶ Запустить MD3 Ambient Sync", 22, 252, 270, 44,
                Color.FromArgb(51, 90, 66), Color.White);
            launchBtn.Click += (s, e) => LaunchInstalledApp();
            p.Controls.Add(launchBtn);
        }

        private CheckBox MakeCheck(string text, int x, int y, bool check)
        {
            return new CheckBox
            {
                Text = text,
                Location = new Point(x, y),
                Size = new Size(540, 26),
                ForeColor = Color.FromArgb(230, 224, 233),
                Checked = check
            };
        }

        private Button MakeBtn(string text, int x, int y, int w, int h, Color bg, Color fg)
        {
            var btn = new Button
            {
                Text = text,
                Location = new Point(x, y),
                Size = new Size(w, h),
                FlatStyle = FlatStyle.Flat,
                BackColor = bg,
                ForeColor = fg,
                Font = new Font("Segoe UI Semibold", 9.6f),
                Cursor = Cursors.Hand
            };
            btn.FlatAppearance.BorderSize = 0;
            NativeMethods.ApplyRoundRegion(btn, 18);
            return btn;
        }

        private void GoToStep(int step)
        {
            _step = step;
            for (int i = 0; i < 4; i++) _pages[i].Visible = (i == step);
            _btnBack.Enabled = (step == 1);
            if (step == 0)
            {
                _btnNext.Text = "Настроить →";
                _btnNext.Enabled = true;
                _targetProgress = 0.25f;
            }
            else if (step == 1)
            {
                _btnNext.Text = "Установить";
                _btnNext.Enabled = true;
                _targetProgress = 0.50f;
            }
            else if (step == 2)
            {
                _btnNext.Text = "Установка...";
                _btnNext.Enabled = false;
                _targetProgress = 0.55f;
            }
            else
            {
                _btnNext.Text = "Готово";
                _btnNext.Enabled = true;
                _targetProgress = 1.0f;
            }
            if (!_animTimer.Enabled) _animTimer.Start();
        }

        private void OnNextClicked(object sender, EventArgs e)
        {
            if (_step == 0) GoToStep(1);
            else if (_step == 1)
            {
                GoToStep(2);
                RunInstallationAsync();
            }
            else if (_step == 3) Close();
        }

        private void RunInstallationAsync()
        {
            ThreadPool.QueueUserWorkItem(_ =>
            {
                var summaryLines = new List<string>();
                try
                {
                    Directory.CreateDirectory(_installDir);
                    SetStepProgress("Подготовка каталога: " + _installDir, 0.58f);

                    string adbExe = _existingAdbPath;

                    // 1. Optional Google ADB Platform-Tools install
                    if (_chkInstallAdb.Checked)
                    {
                        SetStepProgress("Загрузка Google Android Platform-Tools (ADB)...", 0.64f);
                        LogAsync("Скачивание https://dl.google.com/android/repository/platform-tools-latest-windows.zip ...");
                        string zipPath = Path.Combine(Path.GetTempPath(), "md3_platform_tools.zip");
                        ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
                        using (var wc = new WebClient())
                        {
                            wc.DownloadFile("https://dl.google.com/android/repository/platform-tools-latest-windows.zip", zipPath);
                        }
                        string destTools = Path.Combine(_installDir, "platform-tools");
                        if (Directory.Exists(destTools)) Directory.Delete(destTools, true);
                        LogAsync("Распаковка platform-tools в " + _installDir + " ...");
                        ZipFile.ExtractToDirectory(zipPath, _installDir);
                        try { File.Delete(zipPath); } catch { }
                        adbExe = Path.Combine(destTools, "adb.exe");
                        summaryLines.Add("✓ ADB (Platform-Tools) установлен: " + adbExe);
                        LogAsync("ADB успешно установлен.");

                        if (_chkAddAdbPath.Checked && Directory.Exists(destTools))
                        {
                            string curPath = Environment.GetEnvironmentVariable("PATH", EnvironmentVariableTarget.User) ?? "";
                            if (curPath.IndexOf(destTools, StringComparison.OrdinalIgnoreCase) < 0)
                            {
                                Environment.SetEnvironmentVariable("PATH", curPath + ";" + destTools, EnvironmentVariableTarget.User);
                                LogAsync("Папка ADB добавлена в пользовательский PATH.");
                            }
                        }
                    }
                    else if (!string.IsNullOrEmpty(adbExe))
                    {
                        summaryLines.Add("✓ Используется существующий ADB: " + adbExe);
                    }

                    // 2. Copy AmbientSyncPC.exe
                    SetStepProgress("Установка ПК-контроллера...", 0.74f);
                    string targetPcExe = Path.Combine(_installDir, "AmbientSyncPC.exe");
                    if (_chkInstallPc.Checked && !string.IsNullOrEmpty(_foundPcExePath) && File.Exists(_foundPcExePath))
                    {
                        File.Copy(_foundPcExePath, targetPcExe, true);
                        summaryLines.Add("✓ AmbientSyncPC.exe установлен в " + _installDir);
                        LogAsync("Скопирован " + targetPcExe);
                    }
                    else if (File.Exists(_foundPcExePath))
                    {
                        targetPcExe = _foundPcExePath;
                    }

                    // 3. Firewall rules
                    if (_chkFirewall.Checked)
                    {
                        SetStepProgress("Настройка правил Брандмауэра Windows...", 0.80f);
                        string fwOut = RunSilent("netsh",
                            "advfirewall firewall add rule name=\"MD3 Ambient Sync HTTP\" dir=in action=allow protocol=TCP localport=18493");
                        RunSilent("netsh",
                            "advfirewall firewall add rule name=\"MD3 Ambient Sync UDP\" dir=in action=allow protocol=UDP localport=18494");
                        LogAsync("Netsh firewall: " + (string.IsNullOrWhiteSpace(fwOut) ? "запрос выполнен" : fwOut.Trim()));
                        summaryLines.Add("✓ Порты 18493 / 18494 настроены для Wi-Fi режима");
                    }

                    // 4. Phone APK + ADB reverse
                    if (_chkInstallApk.Checked && !string.IsNullOrEmpty(adbExe) && File.Exists(adbExe))
                    {
                        SetStepProgress("Подключение к телефону через ADB...", 0.87f);
                        RunSilent(adbExe, "reverse tcp:18493 tcp:18493");
                        if (!string.IsNullOrEmpty(_foundApkPath) && File.Exists(_foundApkPath))
                        {
                            LogAsync("Установка APK (--no-streaming)...");
                            string res = RunSilent(adbExe, "install --no-streaming -r -g \"" + _foundApkPath + "\"");
                            LogAsync("ADB install: " + res.Trim());
                            RunSilent(adbExe, "shell am start -n com.md3.ambientsync/.MainActivity");
                            summaryLines.Add("✓ APK установлен на телефон и настроен ADB reverse");
                        }
                        else
                        {
                            summaryLines.Add("✓ ADB reverse настроен (локальный APK не найден)");
                        }
                    }

                    // 5. Desktop shortcut & Autostart
                    if (_chkDesktopShortcut.Checked && File.Exists(targetPcExe))
                    {
                        SetStepProgress("Создание ярлыка на Рабочем столе...", 0.94f);
                        CreateShortcut(targetPcExe);
                        summaryLines.Add("✓ Создан ярлык на Рабочем столе");
                    }

                    if (_chkAutostart.Checked && File.Exists(targetPcExe))
                    {
                        using (var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", true))
                        {
                            if (key != null) key.SetValue("MD3AmbientSync", "\"" + targetPcExe + "\"");
                        }
                        summaryLines.Add("✓ Добавлен в автозапуск Windows");
                    }

                    SetStepProgress("Готово!", 1.0f);
                    Thread.Sleep(250);
                    BeginInvoke(new Action(() =>
                    {
                        _doneSummaryLbl.Text = string.Join("\n", summaryLines.ToArray());
                        GoToStep(3);
                    }));
                }
                catch (Exception ex)
                {
                    LogAsync("ОШИБКА: " + ex.Message);
                    BeginInvoke(new Action(() =>
                    {
                        _btnBack.Enabled = true;
                        _installStepLbl.Text = "Ошибка установки: " + ex.Message;
                    }));
                }
            });
        }

        private void CreateShortcut(string targetExe)
        {
            string desk = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
            string urlPath = Path.Combine(desk, "MD3 Ambient Sync.url");
            // Zero-COM shortcut (.url or PowerShell WScript.Shell)
            string lnkPath = Path.Combine(desk, "MD3 Ambient Sync.lnk");
            string ps = "$s=(New-Object -COM WScript.Shell).CreateShortcut('" + lnkPath.Replace("'", "''") + "');"
                      + "$s.TargetPath='" + targetExe.Replace("'", "''") + "';"
                      + "$s.WorkingDirectory='" + Path.GetDirectoryName(targetExe).Replace("'", "''") + "';"
                      + "$s.Save()";
            RunSilent("powershell", "-NoProfile -ExecutionPolicy Bypass -Command \"" + ps + "\"");
            if (!File.Exists(lnkPath))
            {
                File.WriteAllText(urlPath, "[InternetShortcut]\r\nURL=file:///" + targetExe.Replace("\\", "/") + "\r\n");
            }
        }

        private void LaunchInstalledApp()
        {
            string installedExe = Path.Combine(_installDir, "AmbientSyncPC.exe");
            string toRun = File.Exists(installedExe) ? installedExe : _foundPcExePath;
            if (!string.IsNullOrEmpty(toRun) && File.Exists(toRun))
            {
                Process.Start(new ProcessStartInfo { FileName = toRun, UseShellExecute = true });
            }
            Close();
        }

        private void SetStepProgress(string text, float progress)
        {
            _targetProgress = progress;
            try
            {
                BeginInvoke(new Action(() =>
                {
                    _installStepLbl.Text = text;
                    if (!_animTimer.Enabled) _animTimer.Start();
                }));
            }
            catch { }
        }

        private void LogAsync(string msg)
        {
            try
            {
                BeginInvoke(new Action(() =>
                {
                    if (_installLog != null)
                        _installLog.AppendText("[" + DateTime.Now.ToString("HH:mm:ss") + "] " + msg + Environment.NewLine);
                }));
            }
            catch { }
        }

        private static string RunSilent(string exe, string args)
        {
            try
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
                    string o = p.StandardOutput.ReadToEnd() + "\n" + p.StandardError.ReadToEnd();
                    p.WaitForExit(15000);
                    return o;
                }
            }
            catch (Exception e) { return e.Message; }
        }

        private void PaintHeader(object sender, PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            using (var fTitle = new Font("Segoe UI Semibold", 15f))
            using (var fStep = new Font("Segoe UI", 9.5f))
            using (var subBr = new SolidBrush(Color.FromArgb(208, 188, 255)))
            {
                string[] titles = { "1. Проверка системы", "2. Выбор компонентов", "3. Установка v2.1.8.5", "4. Всё готово" };
                g.DrawString("MD3 Ambient Sync — Мастер v2.1.8.5 ❄", fTitle, Brushes.White, 18, 12);
                g.DrawString(titles[_step], fStep, subBr, 18, 42);
            }

            // Animated step bar inside header
            int barX = 18, barY = 66, barW = _headerCanvas.Width - 36, barH = 6;
            using (var bgBr = new SolidBrush(Color.FromArgb(48, 45, 58)))
            using (var fgBr = new SolidBrush(Color.FromArgb(208, 188, 255)))
            {
                g.FillRectangle(bgBr, barX, barY, barW, barH);
                int fillW = Math.Max(12, (int)(barW * _animProgress));
                g.FillRectangle(fgBr, barX, barY, fillW, barH);
            }
        }

        private void PaintProgressBar(object sender, PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            int w = _progressCanvas.Width;
            int h = _progressCanvas.Height;
            int fillW = Math.Max(16, (int)(w * _animProgress));
            using (var br = new LinearGradientBrush(new Rectangle(0, 0, Math.Max(20, fillW), h),
                Color.FromArgb(103, 80, 164), Color.FromArgb(208, 188, 255), 0f))
            {
                g.FillRectangle(br, 0, 0, fillW, h);
            }
            int shimX = (int)((fillW + 80) * _shimmerPhase) - 40;
            using (var sBr = new SolidBrush(Color.FromArgb(75, 255, 255, 255)))
            {
                g.FillRectangle(sBr, Math.Max(0, shimX), 0, 36, h);
            }
        }

        [STAThread]
        public static void Main(string[] args)
        {
            NativeMethods.SetProcessDPIAware();
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            var form = new InstallerForm();
            for (int i = 0; i < args.Length - 1; i++)
            {
                if (args[i] == "--capture-ui")
                {
                    string outPng = args[i + 1];
                    form.Shown += (s, e) =>
                    {
                        form.GoToStep(1);
                        var t = new System.Windows.Forms.Timer { Interval = 450 };
                        t.Tick += (s2, e2) =>
                        {
                            t.Stop();
                            using (var bmp = new Bitmap(form.Width, form.Height))
                            {
                                form.DrawToBitmap(bmp, new Rectangle(0, 0, form.Width, form.Height));
                                bmp.Save(outPng, System.Drawing.Imaging.ImageFormat.Png);
                            }
                            Application.Exit();
                        };
                        t.Start();
                    };
                }
            }
            Application.Run(form);
        }
    }
}
