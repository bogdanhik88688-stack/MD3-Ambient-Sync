package com.md3.ambientsync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.io.OutputStreamWriter;

/**
 * Starts MD3 Ambient Sync BEFORE isolating background system bloatware on phone boot (v2.1.8.5).
 * Immediately brings MainActivity to front and isolates SystemUI / lockscreen / bloatware until user taps Exit.
 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
                && !"com.htc.intent.action.QUICKBOOT_POWERON".equals(action)) {
            return;
        }

        Context storageCtx = context.createDeviceProtectedStorageContext();
        SharedPreferences prefs = storageCtx.getSharedPreferences("md3_boot_prefs", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("boot_autostart", true)) {
            return;
        }

        boolean isLockedBoot = Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action);
        final PendingResult pr = goAsync();

        new Thread(() -> {
            try {
                // 1) Launch clock activity directly first
                try {
                    Intent launch = new Intent(context, MainActivity.class);
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    launch.putExtra("from_boot", true);
                    context.startActivity(launch);
                } catch (Exception ignored) {}

                if (!isLockedBoot) {
                    Process p = null;
                    try {
                        p = Runtime.getRuntime().exec(new String[]{"su"});
                        try (OutputStreamWriter w = new OutputStreamWriter(p.getOutputStream())) {
                            w.write("cmd lock_settings set-disabled true 2>/dev/null\n");
                            w.write("wm dismiss-keyguard 2>/dev/null\n");
                            w.write("am start -n com.md3.ambientsync/.MainActivity --ez from_boot true\n");
                            w.write("exit\n");
                            w.flush();
                        }
                        p.waitFor();
                    } catch (Exception ignored) {
                    } finally {
                        if (p != null) {
                            try { p.destroy(); } catch (Exception ignored) {}
                        }
                    }

                    // 2) Give MainActivity time to settle, then engage full Kiosk Isolation at 902 MHz
                    Thread.sleep(1600L);
                    boolean kioskOn = prefs.getBoolean("kiosk_isolation_enabled", true);
                    SystemPowerManager.enterKioskIsolationAsync(context, 902000, kioskOn, null);
                }
            } catch (Exception ignored) {
            } finally {
                pr.finish();
            }
        }, "BootStartupThread").start();
    }
}
