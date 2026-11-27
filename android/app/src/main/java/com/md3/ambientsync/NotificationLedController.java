package com.md3.ambientsync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.OutputStreamWriter;

/**
 * Controls the Samsung Galaxy S3 Duos physical notification LED indicator via:
 * 1) Direct Linux kernel sysfs RGB brightness nodes (/sys/class/leds/led_r,g,b with max_brightness scaling)
 * 2) Standard Android Notification light channel + FLAG_SHOW_LIGHTS
 */
public final class NotificationLedController {
    private static final int NOTIFICATION_ID = 18493;
    private static final String CHANNEL_PREFIX = "ambient_led_slot_";

    private final Context context;
    private final NotificationManager nm;
    private final HandlerThread workerThread;
    private final Handler workerHandler;

    private int channelSlot = 0;
    private int lastColor = 0;
    private long lastNotifyMs = 0L;
    private boolean rootSysfsEnabled = true;
    private boolean sysfsDiscovered = false;

    private LedTarget sysfsTarget = null;
    private Process suProcess = null;
    private BufferedWriter suWriter = null;
    private boolean suFailed = false;
    private String activeModeLabel = "Аппаратный LED (sysfs)";

    private static final class LedTarget {
        enum Kind { RGB_BRIGHTNESS, SAMSUNG_SEC_LED }
        final Kind kind;
        final String pathR;
        final String pathG;
        final String pathB;
        final String pathBlink;
        final int maxR;
        final int maxG;
        final int maxB;

        LedTarget(Kind kind, String r, String g, String b, String blink, int maxR, int maxG, int maxB) {
            this.kind = kind;
            this.pathR = r;
            this.pathG = g;
            this.pathB = b;
            this.pathBlink = blink;
            this.maxR = maxR;
            this.maxG = maxG;
            this.maxB = maxB;
        }
    }

    public NotificationLedController(Context context) {
        this.context = context.getApplicationContext();
        this.nm = (NotificationManager) this.context.getSystemService(Context.NOTIFICATION_SERVICE);
        this.workerThread = new HandlerThread("AmbientLedThread");
        this.workerThread.start();
        this.workerHandler = new Handler(this.workerThread.getLooper());
    }

    public void setRootSysfsEnabled(boolean enabled) {
        this.rootSysfsEnabled = enabled;
        this.suFailed = false;
    }

    public boolean isRootSysfsEnabled() {
        return rootSysfsEnabled;
    }

    public String getActiveModeLabel() {
        return activeModeLabel;
    }

    public void applyColor(final int r, final int g, final int b, final boolean force) {
        final int rgb = Color.rgb(r, g, b);
        workerHandler.post(() -> {
            long now = System.currentTimeMillis();
            if (!force && rgb == lastColor && (now - lastNotifyMs) < 3000) {
                return;
            }
            lastColor = rgb;
            lastNotifyMs = now;

            boolean wroteSysfs = tryUpdateHardwareSysfs(r, g, b);
            postNotificationLed(r, g, b, rgb);

            if (wroteSysfs) {
                activeModeLabel = "Аппаратный LED (root sysfs)";
            } else {
                activeModeLabel = "Notification LED + Экранный LED";
            }
        });
    }

    public void muteTemporarily() {
        workerHandler.post(() -> {
            lastColor = 0;
            if (nm != null) {
                nm.cancel(NOTIFICATION_ID);
            }
            if (sysfsTarget != null && sysfsTarget.kind == LedTarget.Kind.RGB_BRIGHTNESS) {
                writeRgbBatch(sysfsTarget.pathR, "0", sysfsTarget.pathG, "0", sysfsTarget.pathB, "0");
            } else if (sysfsTarget != null && sysfsTarget.pathBlink != null) {
                writeLedValue(sysfsTarget.pathBlink, "0x000000 0 0");
            }
        });
    }

    public void turnOff() {
        workerHandler.post(() -> {
            if (nm != null) {
                nm.cancel(NOTIFICATION_ID);
            }
            if (sysfsTarget != null && sysfsTarget.kind == LedTarget.Kind.RGB_BRIGHTNESS) {
                writeLedValue(sysfsTarget.pathR, "0");
                writeLedValue(sysfsTarget.pathG, "0");
                writeLedValue(sysfsTarget.pathB, "0");
            } else if (sysfsTarget != null && sysfsTarget.pathBlink != null) {
                writeLedValue(sysfsTarget.pathBlink, "0x000000 0 0");
            }
            if (suWriter != null) {
                try {
                    suWriter.write("exit\n");
                    suWriter.flush();
                    suWriter.close();
                } catch (Exception ignored) {}
                suWriter = null;
            }
            if (suProcess != null) {
                try { suProcess.destroy(); } catch (Exception ignored) {}
                suProcess = null;
            }
            workerThread.quitSafely();
        });
    }

    @SuppressWarnings("deprecation")
    private void postNotificationLed(int r, int g, int b, int argb) {
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 33) {
            if (context.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }

        int qr = r & 0xF8;
        int qg = g & 0xF8;
        int qb = b & 0xF8;
        int qColor = Color.argb(255, qr, qg, qb);

        String prevId = CHANNEL_PREFIX + channelSlot;
        channelSlot = (channelSlot + 1) & 1;
        String channelId = CHANNEL_PREFIX + channelSlot;

        try {
            nm.deleteNotificationChannel(prevId);
        } catch (Exception ignored) {}

        NotificationChannel channel = new NotificationChannel(
                channelId,
                "Цвет LED индикатора",
                NotificationManager.IMPORTANCE_DEFAULT
        );
        channel.setDescription("Устанавливает цвет светодиода уведомлений по подсветке ПК");
        channel.enableLights(true);
        channel.setLightColor(qColor);
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);

        String hex = String.format("#%02X%02X%02X", r, g, b);
        Notification.Builder builder = new Notification.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Подсветка: " + hex)
                .setContentText("RGB(" + r + ", " + g + ", " + b + ") синхронизировано")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setColor(argb)
                .setLights(argb, 60000, 0);

        Notification notif = builder.build();
        notif.flags |= Notification.FLAG_SHOW_LIGHTS | Notification.FLAG_NO_CLEAR;
        notif.ledARGB = argb;
        notif.ledOnMS = 60000;
        notif.ledOffMS = 0;

        nm.notify(NOTIFICATION_ID, notif);
    }

    private void discoverSysfsTarget() {
        if (sysfsDiscovered) return;
        sysfsDiscovered = true;

        // 1. Verified working on GT-I9300I Android 14: /sys/class/leds/led_{r,g,b}/brightness (max_brightness=40)
        String[][] pairs = {
                {"/sys/class/leds/led_r", "/sys/class/leds/led_g", "/sys/class/leds/led_b"},
                {"/sys/class/leds/red", "/sys/class/leds/green", "/sys/class/leds/blue"},
                {"/sys/class/leds/rgb:red", "/sys/class/leds/rgb:green", "/sys/class/leds/rgb:blue"}
        };
        for (String[] p : pairs) {
            File fr = new File(p[0], "brightness");
            File fg = new File(p[1], "brightness");
            File fb = new File(p[2], "brightness");
            if (fr.exists() && fg.exists() && fb.exists()) {
                int mr = readMaxBrightness(new File(p[0], "max_brightness"), 40);
                int mg = readMaxBrightness(new File(p[1], "max_brightness"), 40);
                int mb = readMaxBrightness(new File(p[2], "max_brightness"), 40);
                sysfsTarget = new LedTarget(
                        LedTarget.Kind.RGB_BRIGHTNESS,
                        fr.getAbsolutePath(), fg.getAbsolutePath(), fb.getAbsolutePath(), null,
                        mr, mg, mb
                );
                return;
            }
        }

        // 2. Fallback: Samsung virtual sec led nodes
        File secBlink = new File("/sys/class/sec/led/led_blink");
        File secR = new File("/sys/class/sec/led/led_r");
        File secG = new File("/sys/class/sec/led/led_g");
        File secB = new File("/sys/class/sec/led/led_b");
        if (secBlink.exists() || (secR.exists() && secG.exists() && secB.exists())) {
            sysfsTarget = new LedTarget(
                    LedTarget.Kind.SAMSUNG_SEC_LED,
                    secR.exists() ? secR.getAbsolutePath() : null,
                    secG.exists() ? secG.getAbsolutePath() : null,
                    secB.exists() ? secB.getAbsolutePath() : null,
                    secBlink.exists() ? secBlink.getAbsolutePath() : null,
                    255, 255, 255
            );
        }
    }

    private int readMaxBrightness(File f, int defVal) {
        if (!f.exists()) return defVal;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line = br.readLine();
            if (line != null) {
                int v = Integer.parseInt(line.trim());
                if (v > 0 && v <= 4095) return v;
            }
        } catch (Exception ignored) {}
        return defVal;
    }

    private static int scaleToMax(int channel255, int maxVal) {
        if (channel255 <= 4) return 0;
        int scaled = Math.round((channel255 / 255f) * maxVal);
        return Math.max(1, Math.min(maxVal, scaled));
    }

    private boolean tryUpdateHardwareSysfs(int r, int g, int b) {
        discoverSysfsTarget();
        if (sysfsTarget == null) return false;

        if (sysfsTarget.kind == LedTarget.Kind.RGB_BRIGHTNESS) {
            int sr = scaleToMax(r, sysfsTarget.maxR);
            int sg = scaleToMax(g, sysfsTarget.maxG);
            int sb = scaleToMax(b, sysfsTarget.maxB);
            return writeRgbBatch(
                    sysfsTarget.pathR, String.valueOf(sr),
                    sysfsTarget.pathG, String.valueOf(sg),
                    sysfsTarget.pathB, String.valueOf(sb)
            );
        } else if (sysfsTarget.kind == LedTarget.Kind.SAMSUNG_SEC_LED) {
            if (sysfsTarget.pathR != null && sysfsTarget.pathG != null && sysfsTarget.pathB != null) {
                if (writeRgbBatch(sysfsTarget.pathR, String.valueOf(r),
                        sysfsTarget.pathG, String.valueOf(g),
                        sysfsTarget.pathB, String.valueOf(b))) {
                    return true;
                }
            }
            if (sysfsTarget.pathBlink != null) {
                String cmd = String.format("0x%02X%02X%02X 5000 0", r, g, b);
                return writeLedValue(sysfsTarget.pathBlink, cmd);
            }
        }
        return false;
    }

    private boolean writeRgbBatch(String pR, String vR, String pG, String vG, String pB, String vB) {
        if (new File(pR).canWrite() && new File(pG).canWrite() && new File(pB).canWrite()) {
            return writeLedValue(pR, vR) && writeLedValue(pG, vG) && writeLedValue(pB, vB);
        }
        if (!rootSysfsEnabled || suFailed) return false;
        return execSuCommand("echo " + vR + " > \"" + pR + "\" && echo " + vG + " > \"" + pG + "\" && echo " + vB + " > \"" + pB + "\"");
    }

    private boolean writeLedValue(String path, String value) {
        if (path == null) return false;
        File f = new File(path);
        if (f.canWrite()) {
            try (FileWriter fw = new FileWriter(f)) {
                fw.write(value);
                fw.flush();
                return true;
            } catch (Exception ignored) {}
        }
        if (!rootSysfsEnabled || suFailed) return false;
        return execSuCommand("echo \"" + value + "\" > \"" + path + "\"");
    }

    private boolean execSuCommand(String shellLine) {
        try {
            if (suProcess == null || suWriter == null) {
                suProcess = Runtime.getRuntime().exec(new String[]{"su"});
                suWriter = new BufferedWriter(new OutputStreamWriter(suProcess.getOutputStream()));
            }
            suWriter.write(shellLine + "\n");
            suWriter.flush();
            return true;
        } catch (Exception e) {
            suFailed = true;
            suProcess = null;
            suWriter = null;
            return false;
        }
    }
}
