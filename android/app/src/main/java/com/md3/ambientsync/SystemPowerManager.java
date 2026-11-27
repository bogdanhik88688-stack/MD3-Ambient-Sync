package com.md3.ambientsync;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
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
 * Manages:
 * 1) Three power profiles tailored for weak GT-I9300I battery (Super AMOLED + Snapdragon 400)
 * 2) Safe root/AM cleanup of non-essential background apps after boot launch
 * 3) Clean state restoration when user presses Exit
 */
public final class SystemPowerManager {
    public enum PowerMode {
        NORMAL("Обычный", "Обычн.", 3000L, -1f, false, true, false, 1401600),
        ECO("Эко", "Эко", 3000L, 0.14f, true, true, false, 787200),
        OPTIMAL("Самый оптимальный", "Оптим.", 15000L, 0.72f, true, false, true, 787200),
        ULTRA("Супер-Эко", "Супер", 10000L, 0.06f, true, false, true, 600000);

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
            return String.format(Locale.US, "%s%d%% %.0f°C", charging ? "⚡" : "", level, tempC);
        }
    }

    // Never kill core OS, camera, Bluetooth, IMEs, Magisk, or ourselves
    private static final Set<String> SAFE_KEEP_PACKAGES = new HashSet<>(Arrays.asList(
            "com.md3.ambientsync",
            "android",
            "com.android.systemui",
            "com.android.phone",
            "com.android.bluetooth",
            "com.android.settings",
            "com.android.shell",
            "com.android.permissioncontroller",
            "com.android.launcher3",
            "com.topjohnwu.magisk",
            "io.github.huskydg.magisk",
            "com.android.camera",
            "com.android.camera2",
            "org.lineageos.aperture",
            "com.android.providers.settings",
            "com.android.providers.media",
            "com.android.providers.media.module"
    ));

    // Known heavy background system-partition apps safe to stop in kiosk/clock mode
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
            "com.android.vending"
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
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            if (mode == PowerMode.NORMAL) {
                sb.append("settings put global low_power 0\n");
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_max_freq; do echo 1401600 > \"$f\" 2>/dev/null; done\n");
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo interactive > \"$f\" 2>/dev/null; done\n");
            } else {
                // Keep CPU max freq strictly capped at or below ECO level (787200 kHz for ECO/OPTIMAL, 600000 kHz for ULTRA)
                sb.append("settings put global low_power 1\n");
                sb.append("echo 0 > /sys/class/leds/button-backlight/brightness 2>/dev/null\n");
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_max_freq; do echo ")
                        .append(mode.cpuMaxFreqKhz)
                        .append(" > \"$f\" 2>/dev/null; done\n");
                sb.append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo ondemand > \"$f\" 2>/dev/null; done\n");
            }
            sb.append("exit\n");
            runSuScript(sb.toString());
        }, "RootPowerThread").start();
    }

    public static void killBackgroundAppsAsync(final Context context, final CleanupCallback callback) {
        final Context appCtx = context.getApplicationContext();
        new Thread(() -> {
            Set<String> keep = new HashSet<>(SAFE_KEEP_PACKAGES);

            // Preserve active keyboard / IME package
            try {
                String ime = Settings.Secure.getString(appCtx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
                if (ime != null && ime.contains("/")) {
                    keep.add(ime.substring(0, ime.indexOf('/')));
                }
            } catch (Exception ignored) {}

            // Collect non-system 3rd party packages via PackageManager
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

            // Standard ActivityManager non-root fallback first
            ActivityManager am = (ActivityManager) appCtx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (String pkg : targets) {
                    try { am.killBackgroundProcesses(pkg); } catch (Exception ignored) {}
                }
            }

            // Root batch force-stop + am kill-all
            StringBuilder sb = new StringBuilder();
            sb.append("am kill-all 2>/dev/null\n");
            int count = 0;
            for (String pkg : targets) {
                // Sanitize package token before passing to shell
                if (pkg.matches("[a-zA-Z0-9._]+")) {
                    sb.append("am force-stop ").append(pkg).append(" 2>/dev/null\n");
                    count++;
                }
            }
            sb.append("echo CLEAN_OK\nexit\n");

            String out = runSuScript(sb.toString());
            boolean usedRoot = out.contains("CLEAN_OK");
            if (callback != null) {
                callback.onFinished(count, usedRoot);
            }
        }, "AppCleanerThread").start();
    }

    private static String runSuScript(String script) {
        Process p = null;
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
