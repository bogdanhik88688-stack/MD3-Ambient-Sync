package com.md3.ambientsync;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.OutputStreamWriter;
import java.util.List;

/**
 * Enumerates installed applications for the PC Remote Launcher
 * and opens Android apps / settings panels cleanly via Intent or Root `su`.
 */
public final class RemoteAppLauncher {
    private RemoteAppLauncher() {}

    public static String buildInstalledAppsInventory(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        StringBuilder sb = new StringBuilder();
        sb.append("com.android.settings|Настройки Android|1\n");
        try {
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            for (ApplicationInfo ai : apps) {
                boolean isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                if (isSys && !"com.android.settings".equals(ai.packageName)
                        && !"com.android.chrome".equals(ai.packageName)) {
                    continue;
                }
                if ("com.android.settings".equals(ai.packageName)) continue;
                CharSequence lblCs = pm.getApplicationLabel(ai);
                String label = lblCs == null ? ai.packageName : lblCs.toString().replace('|', ' ').replace('\n', ' ').trim();
                sb.append(ai.packageName).append('|').append(label).append('|').append(isSys ? "1" : "0").append('\n');
            }
        } catch (Exception ignored) {}
        return sb.toString();
    }

    public static boolean launchTarget(Context ctx, String action, String target) {
        SystemPowerManager.resumeSystemUiTemporarily();
        try {
            if ("open_settings".equals(action)) {
                String actName = (target == null || target.trim().isEmpty())
                        ? android.provider.Settings.ACTION_SETTINGS
                        : target.trim();
                Intent i = new Intent(actName);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }
            if ("open_app".equals(action) && target != null && !target.trim().isEmpty()) {
                String pkg = target.trim();
                PackageManager pm = ctx.getPackageManager();
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(launch);
                    return true;
                }
                // Try fuzzy label match if voice command named an app instead of package token
                String low = pkg.toLowerCase(java.util.Locale.ROOT);
                for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                    String lbl = String.valueOf(pm.getApplicationLabel(ai)).toLowerCase(java.util.Locale.ROOT);
                    if (lbl.contains(low) || ai.packageName.toLowerCase(java.util.Locale.ROOT).contains(low)) {
                        Intent li = pm.getLaunchIntentForPackage(ai.packageName);
                        if (li != null) {
                            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            ctx.startActivity(li);
                            return true;
                        }
                    }
                }
            }
        } catch (Exception e) {
            // Root fallback if background launch restricted on Android 14
            runSuLaunch(action, target);
            return true;
        }
        runSuLaunch(action, target);
        return false;
    }

    private static void runSuLaunch(final String action, final String target) {
        if (target == null || target.trim().isEmpty()) return;
        final String clean = target.trim().replaceAll("[^a-zA-Z0-9._\\-]", "");
        if (clean.isEmpty()) return;
        new Thread(() -> {
            Process p = null;
            try {
                p = Runtime.getRuntime().exec(new String[]{"su"});
                try (OutputStreamWriter w = new OutputStreamWriter(p.getOutputStream())) {
                    if ("open_settings".equals(action)) {
                        w.write("am start -a " + clean + " 2>/dev/null\nexit\n");
                    } else {
                        w.write("monkey -p " + clean + " -c android.intent.category.LAUNCHER 1 2>/dev/null\nexit\n");
                    }
                    w.flush();
                }
                p.waitFor();
            } catch (Exception ignored) {
            } finally {
                if (p != null) {
                    try { p.destroy(); } catch (Exception ignored) {}
                }
            }
        }, "SuAppLaunch").start();
    }
}
