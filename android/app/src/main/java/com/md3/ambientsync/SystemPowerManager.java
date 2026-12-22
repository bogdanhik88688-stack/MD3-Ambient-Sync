package com.md3.ambientsync;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.os.Process;
import android.provider.Settings;
import android.view.Window;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Manages v2.1.8.5 performance & Kiosk Isolation for weak GT-I9300I (Samsung S3 Duos, 1.37 GB RAM, Android 14):
 * 1) Power profiles (`OPTIMAL = 902 MHz` without OS Battery Saver starvation)
 * 2) Aggressive Root Kiosk Isolation on start/boot: kills background bloat, pauses SystemUI & GMS (`SIGSTOP`),
 *    removes Lockscreen & screen timeout, protects our PID (`oom_score_adj = -900`), drops caches
 * 3) Clean system restoration (`SIGCONT`, lockscreen & normal Android active phase) ONLY when user presses Exit
 */
public final class SystemPowerManager {
    public enum PowerMode {
        NORMAL("Обычный", "Обычн.", 3000L, -1f, false, true, false, 1401600),
        ECO("Эко", "Эко", 3000L, 0.14f, true, true, false, 787200),
        OPTIMAL("Самый оптимальный", "Оптим.", 15000L, 0.72f, true, false, true, 902000),
        ULTRA_ECO("Ультра-Эконом", "Ультра", 20000L, 0.06f, true, false, true, 333000);

        public final String label;
        public final String shortLabel;
        public final long scanIntervalMs;
        public final float screenBrightness;
        public final boolean amoledBlack;
        public final boolean previewVisible;
        public final boolean cameraSleepBetweenScans;
        public final int cpuMaxFreqKhz;

        PowerMode(
                String label,
                String shortLabel,
                long scanIntervalMs,
                float screenBrightness,
                boolean amoledBlack,
                boolean previewVisible,
                boolean cameraSleepBetweenScans,
                int cpuMaxFreqKhz) {
            this.label = label;
            this.shortLabel = shortLabel;
            this.scanIntervalMs = scanIntervalMs;
            this.screenBrightness = screenBrightness;
            this.amoledBlack = amoledBlack;
            this.previewVisible = previewVisible;
            this.cameraSleepBetweenScans = cameraSleepBetweenScans;
            this.cpuMaxFreqKhz = cpuMaxFreqKhz;
        }

        public static PowerMode fromName(String name) {
            if ("ULTRA".equals(name) || "ULTRA_ECO".equals(name)) return ULTRA_ECO;
            if (name != null) {
                for (PowerMode m : values()) {
                    if (m.name().equals(name)) return m;
                }
            }
            return OPTIMAL;
        }
    }

    public interface CleanupCallback {
        void onFinished(int stoppedCount, boolean usedRoot);
    }

    public static final class BatterySnapshot {
        public final int level;
        public final float tempC;
        public final boolean charging;

        BatterySnapshot(int level, float tempC, boolean charging) {
            this.level = level;
            this.tempC = tempC;
            this.charging = charging;
        }

        public String formatCompact() {
            return String.format(Locale.US, "%s%d%% %.0f°C", charging ? "+" : "", level, tempC);
        }
    }

    private static volatile boolean lastRootGranted = true;
    private static volatile boolean kioskIsolated = false;
    private static volatile boolean resumePausedKiosk = false;

    public static boolean hasLastRootGrant() {
        return lastRootGranted;
    }

    public static boolean isKioskIsolated() {
        return kioskIsolated;
    }

    public static boolean consumeResumeReisolateFlag() {
        boolean v = resumePausedKiosk;
        resumePausedKiosk = false;
        return v;
    }

    // Core Android drivers/services we NEVER force-stop
    private static final Set<String> SAFE_KEEP_PACKAGES = new HashSet<>(Arrays.asList(
            "com.md3.ambientsync",
            "android",
            "com.android.systemui",
            "com.android.phone",
            "com.android.bluetooth",
            "com.android.settings",
            "com.android.shell",
            "com.android.permissioncontroller",
            "com.topjohnwu.magisk",
            "io.github.huskydg.magisk",
            "com.android.camera",
            "com.android.camera2",
            "org.lineageos.aperture",
            "com.android.providers.settings",
            "com.android.providers.media",
            "com.android.providers.media.module"
    ));

    // Bloat/background packages to force-stop cleanly on boot & kiosk start
    private static final String[] EXTRA_HEAVY_APPS = new String[]{
            "com.google.android.apps.photos",
            "com.google.android.apps.photosgo",
            "com.google.android.apps.maps",
            "com.google.android.gm",
            "com.google.android.apps.docs",
            "com.google.android.youtube",
            "com.google.android.apps.bard",
            "com.google.android.googlequicksearchbox",
            "com.google.android.projection.gearhead",
            "com.android.chrome",
            "com.android.vending",
            "com.google.android.gms",
            "ru.vk.store",
            "ru.ozon.app.android",
            "ua.itaysonlab.vkx",
            "com.pinterest",
            "org.zwanoo.android.speedtest",
            "com.drdisagree.iconify",
            "com.drdisagree.pixellauncherenhanced",
            "org.lineageos.audiofx",
            "org.lineageos.settings.doze",
            "com.android.launcher3"
    };

    // Background non-UI packages safely freezable after stopping heavy bloat (do NOT SIGSTOP SystemUI, which triggers Android 5s ANR dialog!)
    private static final String[] FREEZABLE_SYSTEM_PROCS = new String[]{
            "com.android.launcher3",
            "com.android.launcher",
            "com.drdisagree.pixellauncherenhanced",
            "com.android.wallpaper.livepicker",
            "org.lineageos.audiofx",
            "org.lineageos.settings.doze",
            "com.android.smspush"
    };

    private SystemPowerManager() {}

    public static BatterySnapshot readBattery(Context ctx) {
        Intent intent = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null) return new BatterySnapshot(0, 0f, false);
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        int scale = Math.max(1, intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
        int pct = Math.round((level * 100f) / scale);
        int tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        return new BatterySnapshot(pct, tempTenths / 10f, charging);
    }

    public static void applyWindowBrightness(Window window, float brightness) {
        if (window == null) return;
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.screenBrightness = brightness;
        window.setAttributes(lp);
    }

    public static void applyRootPowerProfile(final PowerMode mode) {
        final int myPid = Process.myPid();
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("id >/dev/null 2>&1 && echo ROOT_OK\n");
            sb.append("echo -900 > /proc/").append(myPid).append("/oom_score_adj 2>/dev/null\n");
            sb.append("renice -n -10 -p ").append(myPid).append(" 2>/dev/null\n");
            if (mode == PowerMode.NORMAL) {
                sb.append("settings put global low_power 0\n");
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_max_freq; do echo 1401600 > \"$f\" 2>/dev/null; done\n");
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo interactive > \"$f\" 2>/dev/null; done\n");
            } else if (mode == PowerMode.OPTIMAL) {
                sb.append("settings put global low_power 0\n");
                sb.append("echo 0 > /sys/class/leds/button-backlight/brightness 2>/dev/null\n");
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_max_freq; do echo ")
                        .append(mode.cpuMaxFreqKhz)
                        .append(" > \"$f\" 2>/dev/null; done\n");
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo interactive > \"$f\" 2>/dev/null; done\n");
            } else {
                sb.append("settings put global low_power 1\n");
                sb.append("echo 0 > /sys/class/leds/button-backlight/brightness 2>/dev/null\n");
                appendCpuCapScript(sb, mode.cpuMaxFreqKhz);
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo ").append(mode == PowerMode.ULTRA_ECO ? "powersave" : "ondemand").append(" > \"$f\" 2>/dev/null; done\n");
            }
            sb.append("exit\n");
            String out = runSuScript(sb.toString());
            if (out.contains("ROOT_OK")) {
                lastRootGranted = true;
            }
        }, "RootPowerThread").start();
    }

    public static void enterKioskIsolationAsync(
            final Context context,
            final int cpuMaxFreqKhz,
            final boolean freezeSystemUiAndLockscreen,
            final CleanupCallback callback) {
        final Context appCtx = context.getApplicationContext();
        final int myPid = Process.myPid();
        new Thread(() -> {
            Set<String> targets = collectTargetPackages(appCtx);

            ActivityManager am = (ActivityManager) appCtx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (String pkg : targets) {
                    try { am.killBackgroundProcesses(pkg); } catch (Exception ignored) {}
                }
            }

            SharedPreferences bootPrefs = appCtx.createDeviceProtectedStorageContext()
                    .getSharedPreferences("md3_boot_prefs", Context.MODE_PRIVATE);
            boolean alreadySavedPreKiosk = bootPrefs.getBoolean("pre_kiosk_saved", false);
            if (!alreadySavedPreKiosk) {
                try {
                    int prevTimeout = Settings.System.getInt(appCtx.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 60000);
                    bootPrefs.edit()
                            .putBoolean("pre_kiosk_saved", true)
                            .putInt("pre_kiosk_screen_timeout", prevTimeout)
                            .apply();
                } catch (Exception ignored) {}
            }

            StringBuilder sb = new StringBuilder();
            sb.append("id | grep -q 'uid=0' && echo ROOT_OK\n");
            sb.append("echo -900 > /proc/").append(myPid).append("/oom_score_adj 2>/dev/null\n");
            sb.append("renice -n -12 -p ").append(myPid).append(" 2>/dev/null\n");
            appendCpuCapScript(sb, cpuMaxFreqKhz);
            sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo interactive > \"$f\" 2>/dev/null; done\n");
            sb.append("settings put global low_power 0\n");

            if (freezeSystemUiAndLockscreen) {
                sb.append("if [ ! -f /data/local/tmp/.md3_lock_prev ]; then cmd lock_settings get-disabled > /data/local/tmp/.md3_lock_prev 2>/dev/null; fi\n");
                sb.append("cmd statusbar collapse 2>/dev/null\n");
                sb.append("cmd statusbar disable-for-setup true 2>/dev/null\n");
                sb.append("cmd statusbar send-disable-flag search home recents notification-peek statusbar-expansion system-icons clock notification-icons 2>/dev/null\n");
                sb.append("cmd lock_settings set-disabled true 2>/dev/null\n");
                sb.append("wm dismiss-keyguard 2>/dev/null\n");
                sb.append("settings put system screen_off_timeout 2147483647\n");
                sb.append("settings put global heads_up_notifications_enabled 0\n");
                sb.append("settings put global hide_error_dialogs 1\n");
                sb.append("settings put global policy_control immersive.full=*\n");
                sb.append("for bf in /sys/class/leds/button-backlight*/brightness; do echo 0 > \"$bf\" 2>/dev/null; done\n");
            }

            sb.append("RUNNING=\" $(ps -A -o NAME= 2>/dev/null | tr '\\n' ' ') \"\n");
            sb.append("am kill-all 2>/dev/null\n");
            int count = 0;
            for (String pkg : targets) {
                if (pkg.matches("[a-zA-Z0-9._]+")) {
                    sb.append("case \"$RUNNING\" in *\" ").append(pkg).append(" \"*) am force-stop ").append(pkg).append(" 2>/dev/null ;; esac\n");
                    count++;
                }
            }

            if (freezeSystemUiAndLockscreen) {
                // Keep GMS & Gearhead (Android Auto) restricted without triggering Binder ANRs
                sb.append("for rp in com.google.android.gms com.google.android.projection.gearhead; do\n");
                sb.append("  cmd appops set $rp RUN_IN_BACKGROUND ignore 2>/dev/null\n");
                sb.append("  cmd appops set $rp RUN_ANY_IN_BACKGROUND ignore 2>/dev/null\n");
                sb.append("  am set-standby-bucket $rp restricted 2>/dev/null\n");
                sb.append("done\n");
                // Throttle SystemUI CPU to lowest scheduling priority (+19) without killing/SIGSTOPing it
                // so ALL bars/shade/lockscreen/icons stay disabled via StatusBarManager with ZERO ANR respawn loops!
                sb.append("for sp in $(pidof com.android.systemui 2>/dev/null); do renice -n 19 -p $sp 2>/dev/null; done\n");
                for (String proc : FREEZABLE_SYSTEM_PROCS) {
                    sb.append("PIDS=$(pidof ").append(proc).append(" 2>/dev/null); ");
                    sb.append("if [ -n \"$PIDS\" ]; then kill -STOP $PIDS 2>/dev/null; fi\n");
                }
            }

            sb.append("sync 2>/dev/null; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null\n");
            sb.append("echo CLEAN_OK\nexit\n");

            String out = runSuScript(sb.toString());
            boolean ok = out.contains("ROOT_OK") || out.contains("CLEAN_OK");
            lastRootGranted = ok;
            if (ok && freezeSystemUiAndLockscreen) {
                kioskIsolated = true;
                resumePausedKiosk = false;
            }
            if (callback != null) {
                callback.onFinished(count, ok);
            }
        }, "KioskIsolationThread").start();
    }

    public static void killBackgroundAppsAsync(final Context context, final CleanupCallback callback) {
        enterKioskIsolationAsync(context, 902000, true, callback);
    }

    /**
     * Unfreezes SystemUI + Launcher temporarily when user explicitly opens Android Settings or another app from our app.
     */
    public static void resumeSystemUiTemporarily() {
        if (!kioskIsolated) return;
        resumePausedKiosk = true;
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            for (String proc : FREEZABLE_SYSTEM_PROCS) {
                sb.append("PIDS=$(pidof ").append(proc).append(" 2>/dev/null); ");
                sb.append("if [ -n \"$PIDS\" ]; then kill -CONT $PIDS 2>/dev/null; fi\n");
            }
            sb.append("cmd statusbar send-disable-flag none 2>/dev/null\n");
            sb.append("cmd statusbar disable-for-setup false 2>/dev/null\n");
            sb.append("settings delete global policy_control 2>/dev/null\n");
            sb.append("settings delete global hide_error_dialogs 2>/dev/null\n");
            sb.append("for sp in $(pidof com.android.systemui 2>/dev/null); do renice -n 0 -p $sp 2>/dev/null; done\n");
            sb.append("exit\n");
            runSuScript(sb.toString());
        }, "ResumeSysUiTemp").start();
    }

    /**
     * Restores SystemUI, Lockscreen, Heads-Up notifications, screen timeout, statusbar flags and CPU back to full active Android state ONLY on Exit.
     */
    public static void restoreSystemOnExitSync(final Context context) {
        final Context appCtx = context.getApplicationContext();
        SharedPreferences bootPrefs = appCtx.createDeviceProtectedStorageContext()
                .getSharedPreferences("md3_boot_prefs", Context.MODE_PRIVATE);
        int savedTimeout = bootPrefs.getInt("pre_kiosk_screen_timeout", 60000);
        if (savedTimeout <= 1000 || savedTimeout >= 3600000) savedTimeout = 60000;
        bootPrefs.edit().putBoolean("pre_kiosk_saved", false).apply();

        final int timeoutToRestore = savedTimeout;
        Thread t = new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            for (String proc : FREEZABLE_SYSTEM_PROCS) {
                sb.append("PIDS=$(pidof ").append(proc).append(" 2>/dev/null); ");
                sb.append("if [ -n \"$PIDS\" ]; then kill -CONT $PIDS 2>/dev/null; fi\n");
            }
            sb.append("cmd statusbar send-disable-flag none 2>/dev/null\n");
            sb.append("cmd statusbar disable-for-setup false 2>/dev/null\n");
            sb.append("PREV_LOCK=$(cat /data/local/tmp/.md3_lock_prev 2>/dev/null)\n");
            sb.append("if [ \"$PREV_LOCK\" = \"true\" ]; then cmd lock_settings set-disabled true 2>/dev/null; else cmd lock_settings set-disabled false 2>/dev/null; fi\n");
            sb.append("rm -f /data/local/tmp/.md3_lock_prev /data/local/tmp/.md3_nav_prev 2>/dev/null\n");
            sb.append("settings put system screen_off_timeout ").append(timeoutToRestore).append("\n");
            sb.append("settings put global heads_up_notifications_enabled 1\n");
            sb.append("settings delete global policy_control 2>/dev/null\n");
            sb.append("settings delete global hide_error_dialogs 2>/dev/null\n");
            sb.append("settings put global low_power 0\n");
            sb.append("for rp in com.google.android.gms com.google.android.projection.gearhead; do\n");
            sb.append("  am set-standby-bucket $rp active 2>/dev/null\n");
            sb.append("  cmd appops set $rp RUN_IN_BACKGROUND allow 2>/dev/null\n");
            sb.append("  cmd appops set $rp RUN_ANY_IN_BACKGROUND allow 2>/dev/null\n");
            sb.append("done\n");
            sb.append("for sp in $(pidof com.android.systemui 2>/dev/null); do renice -n 0 -p $sp 2>/dev/null; done\n");
            sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_max_freq; do echo 1401600 > \"$f\" 2>/dev/null; done\n");
            sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo interactive > \"$f\" 2>/dev/null; done\n");
            sb.append("am start -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null\n");
            sb.append("exit\n");
            runSuScript(sb.toString());
            kioskIsolated = false;
            resumePausedKiosk = false;
        }, "RestoreSystemOnExit");
        t.start();
        try { t.join(2400L); } catch (InterruptedException ignored) {}
    }

    private static Set<String> collectTargetPackages(Context appCtx) {
        Set<String> keep = new HashSet<>(SAFE_KEEP_PACKAGES);
        try {
            String ime = Settings.Secure.getString(appCtx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null && ime.contains("/")) {
                keep.add(ime.substring(0, ime.indexOf('/')));
            }
        } catch (Exception ignored) {}

        Set<String> targets = new HashSet<>();
        PackageManager pm = appCtx.getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        for (ApplicationInfo info : apps) {
            String pkg = info.packageName;
            if (keep.contains(pkg)) continue;
            boolean isSystem = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!isSystem && !pkg.contains("inputmethod") && !pkg.contains("keyboard") && !pkg.contains("magisk")) {
                targets.add(pkg);
            }
        }
        for (String extra : EXTRA_HEAVY_APPS) {
            if (!keep.contains(extra)) targets.add(extra);
        }
        return targets;
    }

    private static void appendCpuCapScript(StringBuilder sb, int targetKhz) {
        // Pick exact targetKhz (e.g. 333000) if kernel supports it, otherwise best <= target or min freq
        sb.append("for d in /sys/devices/system/cpu/cpu*/cpufreq; do\n");
        sb.append("  AVAIL=$(cat \"$d/scaling_available_frequencies\" 2>/dev/null)\n");
        sb.append("  PICK=").append(targetKhz).append("\n");
        sb.append("  if [ -n \"$AVAIL\" ]; then\n");
        sb.append("    BEST=\"\"; MINF=\"\"\n");
        sb.append("    for f in $AVAIL; do\n");
        sb.append("      if [ -z \"$MINF\" ] || [ \"$f\" -lt \"$MINF\" ] 2>/dev/null; then MINF=\"$f\"; fi\n");
        sb.append("      if [ \"$f\" -le ").append(targetKhz).append(" ] 2>/dev/null; then\n");
        sb.append("        if [ -z \"$BEST\" ] || [ \"$f\" -gt \"$BEST\" ] 2>/dev/null; then BEST=\"$f\"; fi\n");
        sb.append("      fi\n");
        sb.append("    done\n");
        sb.append("    if [ -n \"$BEST\" ]; then PICK=\"$BEST\"; elif [ -n \"$MINF\" ]; then PICK=\"$MINF\"; fi\n");
        sb.append("  fi\n");
        sb.append("  echo \"$PICK\" > \"$d/scaling_max_freq\" 2>/dev/null\n");
        sb.append("done\n");
    }

    private static String runSuScript(String script) {
        java.lang.Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su"});
            try (OutputStreamWriter w = new OutputStreamWriter(p.getOutputStream())) {
                w.write(script);
                w.flush();
            }
            StringBuilder out = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            p.waitFor();
            return out.toString();
        } catch (Exception e) {
            return "";
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Exception ignored) {}
            }
        }
    }
}
