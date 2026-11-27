package com.md3.ambientsync;

import android.graphics.Color;

/**
 * Generates an expressive Material Design 3 dark tonal color scheme
 * dynamically derived from any detected RGB backlight seed color.
 */
public final class Md3Palette {
    public final int seed;
    public final int background;
    public final int ambientGlow;
    public final int surfaceContainerLow;
    public final int surfaceContainer;
    public final int surfaceContainerHigh;
    public final int primary;
    public final int onPrimary;
    public final int primaryContainer;
    public final int onPrimaryContainer;
    public final int secondary;
    public final int secondaryContainer;
    public final int onSecondaryContainer;
    public final int onSurface;
    public final int onSurfaceVariant;
    public final int outlineVariant;

    private Md3Palette(
            int seed,
            int background,
            int ambientGlow,
            int surfaceContainerLow,
            int surfaceContainer,
            int surfaceContainerHigh,
            int primary,
            int onPrimary,
            int primaryContainer,
            int onPrimaryContainer,
            int secondary,
            int secondaryContainer,
            int onSecondaryContainer,
            int onSurface,
            int onSurfaceVariant,
            int outlineVariant) {
        this.seed = seed;
        this.background = background;
        this.ambientGlow = ambientGlow;
        this.surfaceContainerLow = surfaceContainerLow;
        this.surfaceContainer = surfaceContainer;
        this.surfaceContainerHigh = surfaceContainerHigh;
        this.primary = primary;
        this.onPrimary = onPrimary;
        this.primaryContainer = primaryContainer;
        this.onPrimaryContainer = onPrimaryContainer;
        this.secondary = secondary;
        this.secondaryContainer = secondaryContainer;
        this.onSecondaryContainer = onSecondaryContainer;
        this.onSurface = onSurface;
        this.onSurfaceVariant = onSurfaceVariant;
        this.outlineVariant = outlineVariant;
    }

    public static Md3Palette fromSeed(int r, int g, int b) {
        int seed = Color.rgb(clamp(r), clamp(g), clamp(b));
        float[] hsv = new float[3];
        Color.colorToHSV(seed, hsv);
        float hue = hsv[0];
        float sat = hsv[1];

        // Keep readable chromatic identity even if backlight is dark or pastel
        float activeChroma = sat < 0.08f ? 0.0f : Math.max(0.28f, Math.min(0.92f, sat));
        float subtleSat = Math.min(0.32f, activeChroma * 0.42f);

        int bg = hslToColor(hue, subtleSat * 0.45f, 0.055f);
        int glow = Color.argb(120, Color.red(seed), Color.green(seed), Color.blue(seed));
        int sLow = hslToColor(hue, subtleSat * 0.55f, 0.095f);
        int sMid = hslToColor(hue, subtleSat * 0.65f, 0.135f);
        int sHigh = hslToColor(hue, subtleSat * 0.72f, 0.185f);

        int pri = hslToColor(hue, Math.min(0.95f, Math.max(0.45f, activeChroma)), 0.78f);
        int onPri = hslToColor(hue, Math.min(0.80f, activeChroma), 0.18f);
        int priCont = hslToColor(hue, Math.min(0.85f, Math.max(0.35f, activeChroma * 0.85f)), 0.28f);
        int onPriCont = hslToColor(hue, Math.min(0.95f, activeChroma), 0.92f);

        float secHue = (hue + 28f) % 360f;
        int sec = hslToColor(secHue, Math.min(0.75f, activeChroma * 0.65f), 0.74f);
        int secCont = hslToColor(secHue, subtleSat * 0.9f, 0.24f);
        int onSecCont = hslToColor(secHue, Math.min(0.80f, activeChroma), 0.89f);

        int textMain = hslToColor(hue, Math.min(0.16f, subtleSat * 0.4f), 0.93f);
        int textVar = hslToColor(hue, Math.min(0.22f, subtleSat * 0.5f), 0.76f);
        int outline = hslToColor(hue, Math.min(0.30f, subtleSat * 0.7f), 0.30f);

        return new Md3Palette(
                seed, bg, glow, sLow, sMid, sHigh,
                pri, onPri, priCont, onPriCont,
                sec, secCont, onSecCont, textMain, textVar, outline
        );
    }

    public static Md3Palette nightWarmPalette() {
        int seed = Color.rgb(185, 72, 48);
        return new Md3Palette(
                seed,
                0xFF000000,
                Color.argb(60, 185, 72, 48),
                0xFF000000,
                0xFF040202,
                0xFF140907,
                0xFFE07A62,
                0xFF280B06,
                0xFF33140E,
                0xFFFFC7B8,
                0xFFC46B54,
                0xFF1E0C08,
                0xFFE6A596,
                0xFFE4A796,
                0xFFA66B5E,
                0xFF472119
        );
    }

    public static Md3Palette lerp(Md3Palette a, Md3Palette b, float t) {
        if (t <= 0f) return a;
        if (t >= 1f) return b;
        return new Md3Palette(
                lerpColor(a.seed, b.seed, t),
                lerpColor(a.background, b.background, t),
                lerpColor(a.ambientGlow, b.ambientGlow, t),
                lerpColor(a.surfaceContainerLow, b.surfaceContainerLow, t),
                lerpColor(a.surfaceContainer, b.surfaceContainer, t),
                lerpColor(a.surfaceContainerHigh, b.surfaceContainerHigh, t),
                lerpColor(a.primary, b.primary, t),
                lerpColor(a.onPrimary, b.onPrimary, t),
                lerpColor(a.primaryContainer, b.primaryContainer, t),
                lerpColor(a.onPrimaryContainer, b.onPrimaryContainer, t),
                lerpColor(a.secondary, b.secondary, t),
                lerpColor(a.secondaryContainer, b.secondaryContainer, t),
                lerpColor(a.onSecondaryContainer, b.onSecondaryContainer, t),
                lerpColor(a.onSurface, b.onSurface, t),
                lerpColor(a.onSurfaceVariant, b.onSurfaceVariant, t),
                lerpColor(a.outlineVariant, b.outlineVariant, t)
        );
    }

    public static int lerpColor(int c1, int c2, float t) {
        int a1 = Color.alpha(c1), r1 = Color.red(c1), g1 = Color.green(c1), b1 = Color.blue(c1);
        int a2 = Color.alpha(c2), r2 = Color.red(c2), g2 = Color.green(c2), b2 = Color.blue(c2);
        return Color.argb(
                Math.round(a1 + (a2 - a1) * t),
                Math.round(r1 + (r2 - r1) * t),
                Math.round(g1 + (g2 - g1) * t),
                Math.round(b1 + (b2 - b1) * t)
        );
    }

    private static int hslToColor(float h, float s, float l) {
        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));
        float m = l - c / 2f;
        float r, g, b;
        if (h < 60f) { r = c; g = x; b = 0f; }
        else if (h < 120f) { r = x; g = c; b = 0f; }
        else if (h < 180f) { r = 0f; g = c; b = x; }
        else if (h < 240f) { r = 0f; g = x; b = c; }
        else if (h < 300f) { r = x; g = 0f; b = c; }
        else { r = c; g = 0f; b = x; }
        return Color.rgb(
                clamp(Math.round((r + m) * 255f)),
                clamp(Math.round((g + m) * 255f)),
                clamp(Math.round((b + m) * 255f))
        );
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
