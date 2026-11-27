package com.md3.ambientsync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.io.OutputStreamWriter;

/**
 * Starts MD3 Ambient Sync BEFORE sweeping background processes on phone boot.
 * Uses standard startActivity + root fallback (am start) to bypass Android 14 BAL lock on boot.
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

        // Only launch once per boot cycle
        boolean isLockedBoot = Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action);
        final PendingResult pr = goAsync();

        new Thread(() -> {
            try {
                // 1) Launch our clock UI FIRST before trimming background processes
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

                    // 2) Give MainActivity a moment to draw, then sweep background processes
                    Thread.sleep(1800L);
                    SystemPowerManager.killBackgroundAppsAsync(context, null);
                }
            } catch (Exception ignored) {
            } finally {
                pr.finish();
            }
        }, "BootStartupThread").start();
    }
}
