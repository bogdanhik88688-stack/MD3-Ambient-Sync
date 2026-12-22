package com.md3.ambientsync;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Global typography & custom font (.ttf / .otf) manager for MD3 Ambient Sync v2.2.0:
 * - Built-in presets (Roboto, Condensed, Mono, Serif, Thin)
 * - Custom user .ttf / .otf file imported from phone storage or pushed from PC
 * - Global scale percentage (75% .. 145%)
 */
public final class FontManager {
    public enum FontPreset {
        DEFAULT("Стандарт (Sans)", "sans-serif"),
        MEDIUM("MD3 Medium", "sans-serif-medium"),
        CONDENSED("Компактный (Condensed)", "sans-serif-condensed"),
        MONO("Техно (Monospace)", "monospace"),
        SERIF("Классика (Serif)", "serif"),
        CUSTOM("Свой шрифт (.ttf/.otf)", "custom");

        public final String label;
        public final String family;

        FontPreset(String label, String family) {
            this.label = label;
            this.family = family;
        }

        public static FontPreset fromName(String name) {
            if (name != null) {
                for (FontPreset f : values()) {
                    if (f.name().equalsIgnoreCase(name)) return f;
                }
            }
            return DEFAULT;
        }
    }

    private FontManager() {}

    private static Typeface cachedCustomTypeface = null;
    private static String cachedCustomPath = "";

    public static File getCustomFontFile(Context ctx) {
        return new File(ctx.getFilesDir(), "user_custom_font.ttf");
    }

    public static boolean installCustomFontFromUri(Context ctx, SharedPreferences prefs, Uri uri, String displayName) {
        if (ctx == null || uri == null) return false;
        File dst = getCustomFontFile(ctx);
        try (InputStream is = ctx.getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(dst)) {
            if (is == null) return false;
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
                total += n;
                if (total > 16 * 1024 * 1024) return false;
            }
            fos.flush();
            Typeface tf = Typeface.createFromFile(dst);
            if (tf == null) return false;
            cachedCustomTypeface = tf;
            cachedCustomPath = dst.getAbsolutePath();
            if (prefs != null) {
                prefs.edit()
                        .putString("font_preset", FontPreset.CUSTOM.name())
                        .putString("custom_font_name", displayName == null ? "custom.ttf" : displayName)
                        .apply();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean installCustomFontBytes(Context ctx, SharedPreferences prefs, byte[] bytes, String fileName) {
        if (ctx == null || bytes == null || bytes.length < 32) return false;
        File dst = getCustomFontFile(ctx);
        try (FileOutputStream fos = new FileOutputStream(dst)) {
            fos.write(bytes);
            fos.flush();
            Typeface tf = Typeface.createFromFile(dst);
            if (tf == null) return false;
            cachedCustomTypeface = tf;
            cachedCustomPath = dst.getAbsolutePath();
            if (prefs != null) {
                prefs.edit()
                        .putString("font_preset", FontPreset.CUSTOM.name())
                        .putString("custom_font_name", fileName == null ? "pc_font.ttf" : fileName)
                        .apply();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static Typeface resolveTypeface(Context ctx, FontPreset preset, int style) {
        if (preset == FontPreset.CUSTOM) {
            File f = getCustomFontFile(ctx);
            if (f.exists()) {
                try {
                    if (cachedCustomTypeface == null || !f.getAbsolutePath().equals(cachedCustomPath)) {
                        cachedCustomTypeface = Typeface.createFromFile(f);
                        cachedCustomPath = f.getAbsolutePath();
                    }
                    if (cachedCustomTypeface != null) {
                        return Typeface.create(cachedCustomTypeface, style);
                    }
                } catch (Exception ignored) {}
            }
        }
        String fam = (preset == null || preset == FontPreset.CUSTOM) ? "sans-serif-medium" : preset.family;
        return Typeface.create(fam, style);
    }

    private static final int TAG_BASE_SP = 0x5A012201;

    public static void applyTypographyRecursively(View root, Context ctx, FontPreset preset, int scalePct, boolean isClockDigit) {
        if (root == null) return;
        float scale = Math.max(0.70f, Math.min(1.50f, scalePct / 100f));
        if (root instanceof TextView) {
            TextView tv = (TextView) root;
            int style = tv.getTypeface() != null ? tv.getTypeface().getStyle() : Typeface.NORMAL;
            tv.setTypeface(resolveTypeface(ctx, preset, style));

            Object baseObj = tv.getTag(TAG_BASE_SP);
            float baseSp;
            if (baseObj instanceof Float) {
                baseSp = (Float) baseObj;
            } else {
                baseSp = tv.getTextSize() / ctx.getResources().getDisplayMetrics().scaledDensity;
                tv.setTag(TAG_BASE_SP, baseSp);
            }
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSp * scale);
            return;
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                applyTypographyRecursively(vg.getChildAt(i), ctx, preset, scalePct, isClockDigit);
            }
        }
    }
}
