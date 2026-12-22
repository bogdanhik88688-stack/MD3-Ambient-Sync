package com.md3.ambientsync;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * Procedural Zero-Emoji Vector Icon Engine (v2.2.0):
 * Draws every app, button & workspace icon across 3 distinct styles:
 *   1) MD3     - Material Design 3 rounded tonal + expressive paths
 *   2) NOTHING - Nothing OS crisp monochrome 5x5 / 7x7 dot-matrix glyphs
 *   3) IOS     - Apple SF/iOS squircle container + crisp 2dp rounded strokes
 * Also provides live animated IconView & MD3 Switch toggle with 3 selectable animations each.
 */
public final class Md3IconDrawer {
    private Md3IconDrawer() {}

    public enum IconStyle {
        MD3("MD3"),
        NOTHING("Nothing"),
        IOS("iOS");

        public final String label;

        IconStyle(String label) {
            this.label = label;
        }

        public static IconStyle fromName(String name) {
            if (name != null) {
                for (IconStyle s : values()) {
                    if (s.name().equalsIgnoreCase(name)) return s;
                }
            }
            return MD3;
        }
    }

    public static final String KEY_CLOCK = "clock";
    public static final String KEY_WEATHER = "weather";
    public static final String KEY_VOICE = "voice";
    public static final String KEY_HUB = "hub";
    public static final String KEY_SYSTEM = "system";
    public static final String KEY_CODE = "code";
    public static final String KEY_CUSTOM = "custom";
    public static final String KEY_MUSIC = "music";
    public static final String KEY_CAMERA = "camera";
    public static final String KEY_OPENRGB = "openrgb";
    public static final String KEY_DNS = "dns";
    public static final String KEY_SETTINGS = "settings";
    public static final String KEY_POWER = "power";
    public static final String KEY_BRIGHTNESS = "brightness";
    public static final String KEY_NIGHT = "night";
    public static final String KEY_ALARM = "alarm";
    public static final String KEY_TIMER = "timer";
    public static final String KEY_BLE = "ble";
    public static final String KEY_PC = "pc";
    public static final String KEY_EXIT = "exit";
    public static final String KEY_ZONE = "zone";
    public static final String KEY_SNOW = "snow";
    public static final String KEY_CLEAN = "clean";
    public static final String KEY_PLAY = "play";
    public static final String KEY_PAUSE = "pause";
    public static final String KEY_ADD = "add";
    public static final String KEY_MEDIA = "media";
    public static final String KEY_FONT = "font";
    public static final String KEY_SPEAKER = "speaker";
    public static final String KEY_TEMP = "temp";

    private static boolean hasCp(String s, int cp) {
        return s.indexOf(cp) >= 0;
    }

    /** Normalizes legacy emoji/raw icon strings saved in v2.1.8 configs into clean vector keys. */
    public static String normalizeIconKey(String raw) {
        if (raw == null) return KEY_CUSTOM;
        String s = raw.trim().toLowerCase();
        if (s.contains("clock") || hasCp(s, 0x1F552)) return KEY_CLOCK;
        if (hasCp(s, 0x23F1)) return KEY_TIMER;
        if (hasCp(s, 0x23F0)) return KEY_ALARM;
        if (s.contains("weather") || hasCp(s, 0x1F324) || hasCp(s, 0x2600) || hasCp(s, 0x1F327)) return KEY_WEATHER;
        if (s.contains("voice") || hasCp(s, 0x1F399) || s.contains("mic")) return KEY_VOICE;
        if (s.contains("hub") || hasCp(s, 0x1F39B) || hasCp(s, 0x229E)) return KEY_HUB;
        if (s.contains("system") || hasCp(s, 0x26A1)) return KEY_SYSTEM;
        if (s.contains("code") || hasCp(s, 0x1F9E9)) return KEY_CODE;
        if (s.contains("music") || hasCp(s, 0x1F3B5)) return KEY_MUSIC;
        if (s.contains("camera") || hasCp(s, 0x1F4F7)) return KEY_CAMERA;
        if (s.contains("rgb") || s.contains("nollie") || hasCp(s, 0x1F308)) return KEY_OPENRGB;
        if (s.contains("dns") || hasCp(s, 0x1F310)) return KEY_DNS;
        if (s.contains("set") || hasCp(s, 0x2699)) return KEY_SETTINGS;
        if (s.contains("night") || hasCp(s, 0x1F319)) return KEY_NIGHT;
        if (s.contains("ble") || hasCp(s, 0x1F4E1)) return KEY_BLE;
        if (s.contains("pc") || hasCp(s, 0x1F5A5)) return KEY_PC;
        if (s.contains("snow") || hasCp(s, 0x2744)) return KEY_SNOW;
        if (s.contains("spek") || s.contains("speaker") || hasCp(s, 0x1F50A) || hasCp(s, 0x1F509)) return KEY_SPEAKER;
        if (s.contains("temp") || hasCp(s, 0x1F321)) return KEY_TEMP;
        if (s.contains("media") || s.contains("gif") || s.contains("anim")) return KEY_MEDIA;
        if (s.contains("font")) return KEY_FONT;
        if (s.contains("exit") || hasCp(s, 0x2715)) return KEY_EXIT;
        if (s.contains("zone") || hasCp(s, 0x26F6)) return KEY_ZONE;
        if (s.contains("play") || hasCp(s, 0x25B6)) return KEY_PLAY;
        if (s.contains("pause") || hasCp(s, 0x23F8)) return KEY_PAUSE;
        if (s.equals(KEY_CLOCK) || s.equals(KEY_WEATHER) || s.equals(KEY_VOICE) || s.equals(KEY_HUB)
                || s.equals(KEY_SYSTEM) || s.equals(KEY_CODE) || s.equals(KEY_MUSIC) || s.equals(KEY_CAMERA)
                || s.equals(KEY_OPENRGB) || s.equals(KEY_DNS) || s.equals(KEY_SETTINGS) || s.equals(KEY_POWER)
                || s.equals(KEY_BRIGHTNESS) || s.equals(KEY_NIGHT) || s.equals(KEY_ALARM) || s.equals(KEY_TIMER)
                || s.equals(KEY_BLE) || s.equals(KEY_PC) || s.equals(KEY_EXIT) || s.equals(KEY_ZONE)
                || s.equals(KEY_SNOW) || s.equals(KEY_CLEAN) || s.equals(KEY_PLAY) || s.equals(KEY_PAUSE)
                || s.equals(KEY_ADD) || s.equals(KEY_MEDIA) || s.equals(KEY_FONT) || s.equals(KEY_SPEAKER)
                || s.equals(KEY_TEMP) || s.equals(KEY_CUSTOM)) {
            return s;
        }
        return KEY_CUSTOM;
    }

    public static String labelForKey(String key) {
        String k = normalizeIconKey(key);
        if (KEY_CLOCK.equals(k)) return "Часы";
        if (KEY_WEATHER.equals(k)) return "Погода";
        if (KEY_VOICE.equals(k)) return "Голос";
        if (KEY_HUB.equals(k)) return "Хаб";
        if (KEY_SYSTEM.equals(k)) return "Система";
        if (KEY_CODE.equals(k)) return "Код";
        if (KEY_MUSIC.equals(k)) return "Музыка";
        if (KEY_CAMERA.equals(k)) return "Камера";
        if (KEY_OPENRGB.equals(k)) return "RGB";
        if (KEY_DNS.equals(k)) return "DNS";
        if (KEY_SETTINGS.equals(k)) return "Настройки";
        if (KEY_POWER.equals(k)) return "Питание";
        if (KEY_BRIGHTNESS.equals(k)) return "Яркость";
        if (KEY_NIGHT.equals(k)) return "Ночь";
        if (KEY_ALARM.equals(k)) return "Буд.";
        if (KEY_TIMER.equals(k)) return "Таймер";
        if (KEY_BLE.equals(k)) return "BLE";
        if (KEY_PC.equals(k)) return "ПК";
        if (KEY_SNOW.equals(k)) return "Зима";
        if (KEY_MEDIA.equals(k)) return "Медиа";
        if (KEY_FONT.equals(k)) return "Шрифт";
        return "Экран";
    }

    public static String[] selectableKeys() {
        return new String[]{KEY_CLOCK, KEY_WEATHER, KEY_VOICE, KEY_HUB, KEY_SYSTEM, KEY_CODE, KEY_MUSIC, KEY_SNOW};
    }

    public static Drawable buildSizedDrawable(
            Context ctx, String key, IconStyle style, int color, int widthDp, int heightDp) {
        float dens = ctx.getResources().getDisplayMetrics().density;
        int wPx = Math.max(12, Math.round(widthDp * dens));
        int hPx = Math.max(12, Math.round(heightDp * dens));
        Bitmap bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        drawIcon(c, normalizeIconKey(key), style, color, wPx, hPx, 0f);
        BitmapDrawable d = new BitmapDrawable(ctx.getResources(), bmp);
        d.setBounds(0, 0, wPx, hPx);
        return d;
    }

    public static void drawIcon(
            Canvas canvas, String rawKey, IconStyle style, int color, float w, float h, float animPhase) {
        String key = normalizeIconKey(rawKey);
        if (style == null) style = IconStyle.MD3;

        float pad = Math.min(w, h) * 0.14f;
        RectF box = new RectF(pad, pad, w - pad, h - pad);
        float cx = box.centerX();
        float cy = box.centerY();
        float r = Math.min(box.width(), box.height()) * 0.44f;

        if (style == IconStyle.NOTHING) {
            drawNothingGlyph(canvas, key, color, cx, cy, r, animPhase);
            return;
        }

        if (style == IconStyle.IOS) {
            Paint podBg = new Paint(Paint.ANTI_ALIAS_FLAG);
            podBg.setColor(Color.argb(46, Color.red(color), Color.green(color), Color.blue(color)));
            float cr = Math.min(w, h) * 0.26f;
            canvas.drawRoundRect(new RectF(pad * 0.5f, pad * 0.5f, w - pad * 0.5f, h - pad * 0.5f), cr, cr, podBg);

            Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.2f, Math.min(w, h) * 0.055f));
            rim.setColor(Color.argb(145, Color.red(color), Color.green(color), Color.blue(color)));
            canvas.drawRoundRect(new RectF(pad * 0.5f, pad * 0.5f, w - pad * 0.5f, h - pad * 0.5f), cr, cr, rim);
            r *= 0.78f;
        }

        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(Math.max(1.6f, Math.min(w, h) * 0.095f));
        stroke.setColor(color);

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(style == IconStyle.MD3
                ? Color.argb(72, Color.red(color), Color.green(color), Color.blue(color))
                : Color.TRANSPARENT);

        drawVectorGlyph(canvas, key, style, fill, stroke, color, cx, cy, r, animPhase);
    }

    private static void drawVectorGlyph(
            Canvas c, String key, IconStyle style, Paint fill, Paint stroke, int solidColor,
            float cx, float cy, float r, float phase) {
        if (KEY_CLOCK.equals(key) || KEY_ALARM.equals(key) || KEY_TIMER.equals(key)) {
            if (fill.getColor() != 0) c.drawCircle(cx, cy, r, fill);
            c.drawCircle(cx, cy, r, stroke);
            float angMin = (float) (-Math.PI / 2.0 + Math.sin(phase) * 0.35);
            c.drawLine(cx, cy, cx + r * 0.55f * (float) Math.cos(angMin), cy + r * 0.55f * (float) Math.sin(angMin), stroke);
            c.drawLine(cx, cy, cx + r * 0.38f, cy, stroke);
            if (KEY_ALARM.equals(key)) {
                c.drawLine(cx - r * 0.78f, cy - r * 0.92f, cx - r * 0.38f, cy - r * 1.05f, stroke);
                c.drawLine(cx + r * 0.78f, cy - r * 0.92f, cx + r * 0.38f, cy - r * 1.05f, stroke);
            } else if (KEY_TIMER.equals(key)) {
                c.drawLine(cx - r * 0.25f, cy - r * 1.15f, cx + r * 0.25f, cy - r * 1.15f, stroke);
            }
            return;
        }
        if (KEY_VOICE.equals(key)) {
            RectF cap = new RectF(cx - r * 0.34f, cy - r * 0.85f, cx + r * 0.34f, cy + r * 0.15f);
            if (fill.getColor() != 0) c.drawRoundRect(cap, r * 0.34f, r * 0.34f, fill);
            c.drawRoundRect(cap, r * 0.34f, r * 0.34f, stroke);
            RectF arc = new RectF(cx - r * 0.62f, cy - r * 0.38f, cx + r * 0.62f, cy + r * 0.55f);
            c.drawArc(arc, 0f, 180f, false, stroke);
            c.drawLine(cx, cy + r * 0.55f, cx, cy + r * 0.92f, stroke);
            c.drawLine(cx - r * 0.42f, cy + r * 0.92f, cx + r * 0.42f, cy + r * 0.92f, stroke);
            return;
        }
        if (KEY_MUSIC.equals(key) || KEY_SPEAKER.equals(key)) {
            float pulse = 0.55f + 0.45f * Math.abs((float) Math.sin(phase));
            float[] hs = new float[]{0.5f, 0.95f * pulse + 0.15f, 0.72f};
            float bx = cx - r * 0.58f;
            for (int i = 0; i < 3; i++) {
                float x = bx + i * r * 0.58f;
                c.drawLine(x, cy + r * 0.58f, x, cy + r * 0.58f - r * 1.25f * hs[i], stroke);
            }
            return;
        }
        if (KEY_WEATHER.equals(key) || KEY_BRIGHTNESS.equals(key)) {
            float sunR = KEY_WEATHER.equals(key) ? r * 0.42f : r * 0.48f;
            float sx = KEY_WEATHER.equals(key) ? cx - r * 0.16f : cx;
            float sy = KEY_WEATHER.equals(key) ? cy - r * 0.18f : cy;
            if (fill.getColor() != 0) c.drawCircle(sx, sy, sunR, fill);
            c.drawCircle(sx, sy, sunR, stroke);
            for (int i = 0; i < 6; i++) {
                double a = (i * Math.PI / 3.0) + phase * 0.25;
                c.drawLine(
                        sx + (float) Math.cos(a) * sunR * 1.35f, sy + (float) Math.sin(a) * sunR * 1.35f,
                        sx + (float) Math.cos(a) * sunR * 1.75f, sy + (float) Math.sin(a) * sunR * 1.75f, stroke);
            }
            if (KEY_WEATHER.equals(key)) {
                RectF cl = new RectF(cx - r * 0.42f, cy - r * 0.02f, cx + r * 0.85f, cy + r * 0.78f);
                Paint solid = new Paint(fill);
                solid.setColor(solidColor);
                c.drawRoundRect(cl, r * 0.35f, r * 0.35f, fill);
                c.drawRoundRect(cl, r * 0.35f, r * 0.35f, stroke);
            }
            return;
        }
        if (KEY_NIGHT.equals(key)) {
            Path moon = new Path();
            moon.addCircle(cx - r * 0.08f, cy, r * 0.78f, Path.Direction.CW);
            Path cut = new Path();
            cut.addCircle(cx + r * 0.34f, cy - r * 0.24f, r * 0.62f, Path.Direction.CW);
            moon.op(cut, Path.Op.DIFFERENCE);
            Paint solid = new Paint(Paint.ANTI_ALIAS_FLAG);
            solid.setColor(solidColor);
            c.drawPath(moon, style == IconStyle.MD3 ? solid : stroke);
            return;
        }
        if (KEY_SYSTEM.equals(key) || KEY_POWER.equals(key)) {
            Path bolt = new Path();
            bolt.moveTo(cx + r * 0.15f, cy - r * 0.92f);
            bolt.lineTo(cx - r * 0.45f, cy + r * 0.06f);
            bolt.lineTo(cx + r * 0.04f, cy + r * 0.06f);
            bolt.lineTo(cx - r * 0.16f, cy + r * 0.92f);
            bolt.lineTo(cx + r * 0.48f, cy - r * 0.08f);
            bolt.lineTo(cx - r * 0.02f, cy - r * 0.08f);
            bolt.close();
            if (fill.getColor() != 0) c.drawPath(bolt, fill);
            c.drawPath(bolt, stroke);
            return;
        }
        if (KEY_SETTINGS.equals(key)) {
            if (fill.getColor() != 0) c.drawCircle(cx, cy, r * 0.56f, fill);
            c.drawCircle(cx, cy, r * 0.38f, stroke);
            for (int i = 0; i < 6; i++) {
                double a = i * (Math.PI / 3.0) + phase;
                c.drawLine(
                        cx + (float) Math.cos(a) * r * 0.52f, cy + (float) Math.sin(a) * r * 0.52f,
                        cx + (float) Math.cos(a) * r * 0.88f, cy + (float) Math.sin(a) * r * 0.88f, stroke);
            }
            return;
        }
        if (KEY_BLE.equals(key) || KEY_OPENRGB.equals(key)) {
            c.drawLine(cx, cy - r * 0.85f, cx, cy + r * 0.85f, stroke);
            c.drawLine(cx, cy - r * 0.85f, cx + r * 0.48f, cy - r * 0.42f, stroke);
            c.drawLine(cx + r * 0.48f, cy - r * 0.42f, cx - r * 0.42f, cy + r * 0.40f, stroke);
            c.drawLine(cx, cy + r * 0.85f, cx + r * 0.48f, cy + r * 0.42f, stroke);
            c.drawLine(cx + r * 0.48f, cy + r * 0.42f, cx - r * 0.42f, cy - r * 0.40f, stroke);
            return;
        }
        if (KEY_CAMERA.equals(key) || KEY_MEDIA.equals(key) || KEY_ZONE.equals(key)) {
            RectF body = new RectF(cx - r * 0.85f, cy - r * 0.58f, cx + r * 0.85f, cy + r * 0.68f);
            if (fill.getColor() != 0) c.drawRoundRect(body, r * 0.25f, r * 0.25f, fill);
            c.drawRoundRect(body, r * 0.25f, r * 0.25f, stroke);
            c.drawCircle(cx, cy + r * 0.05f, r * 0.34f, stroke);
            return;
        }
        if (KEY_CODE.equals(key)) {
            c.drawLine(cx - r * 0.25f, cy - r * 0.45f, cx - r * 0.72f, cy, stroke);
            c.drawLine(cx - r * 0.72f, cy, cx - r * 0.25f, cy + r * 0.45f, stroke);
            c.drawLine(cx + r * 0.25f, cy - r * 0.45f, cx + r * 0.72f, cy, stroke);
            c.drawLine(cx + r * 0.72f, cy, cx + r * 0.25f, cy + r * 0.45f, stroke);
            c.drawLine(cx + r * 0.12f, cy - r * 0.55f, cx - r * 0.12f, cy + r * 0.55f, stroke);
            return;
        }
        if (KEY_DNS.equals(key)) {
            c.drawCircle(cx, cy, r * 0.82f, stroke);
            c.drawOval(new RectF(cx - r * 0.42f, cy - r * 0.82f, cx + r * 0.42f, cy + r * 0.82f), stroke);
            c.drawLine(cx - r * 0.82f, cy, cx + r * 0.82f, cy, stroke);
            return;
        }
        if (KEY_SNOW.equals(key)) {
            for (int i = 0; i < 3; i++) {
                double a = i * (Math.PI / 3.0) + phase * 0.3;
                float dx = (float) Math.cos(a) * r * 0.82f;
                float dy = (float) Math.sin(a) * r * 0.82f;
                c.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, stroke);
            }
            return;
        }
        if (KEY_PLAY.equals(key)) {
            Path p = new Path();
            p.moveTo(cx - r * 0.42f, cy - r * 0.65f);
            p.lineTo(cx + r * 0.68f, cy);
            p.lineTo(cx - r * 0.42f, cy + r * 0.65f);
            p.close();
            Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
            sp.setColor(solidColor);
            c.drawPath(p, sp);
            return;
        }
        if (KEY_PAUSE.equals(key)) {
            c.drawLine(cx - r * 0.32f, cy - r * 0.58f, cx - r * 0.32f, cy + r * 0.58f, stroke);
            c.drawLine(cx + r * 0.32f, cy - r * 0.58f, cx + r * 0.32f, cy + r * 0.58f, stroke);
            return;
        }
        if (KEY_EXIT.equals(key)) {
            c.drawLine(cx - r * 0.58f, cy - r * 0.58f, cx + r * 0.58f, cy + r * 0.58f, stroke);
            c.drawLine(cx + r * 0.58f, cy - r * 0.58f, cx - r * 0.58f, cy + r * 0.58f, stroke);
            return;
        }
        if (KEY_ADD.equals(key)) {
            c.drawLine(cx - r * 0.65f, cy, cx + r * 0.65f, cy, stroke);
            c.drawLine(cx, cy - r * 0.65f, cx, cy + r * 0.65f, stroke);
            return;
        }
        // Hub / PC / Custom grid
        float d = r * 0.46f;
        float b = r * 0.32f;
        c.drawRoundRect(new RectF(cx - d - b, cy - d - b, cx - d + b, cy - d + b), b * 0.4f, b * 0.4f, stroke);
        c.drawRoundRect(new RectF(cx + d - b, cy - d - b, cx + d + b, cy - d + b), b * 0.4f, b * 0.4f, stroke);
        c.drawRoundRect(new RectF(cx - d - b, cy + d - b, cx - d + b, cy + d + b), b * 0.4f, b * 0.4f, stroke);
        if (fill.getColor() != 0) c.drawRoundRect(new RectF(cx + d - b, cy + d - b, cx + d + b, cy + d + b), b * 0.4f, b * 0.4f, fill);
        c.drawRoundRect(new RectF(cx + d - b, cy + d - b, cx + d + b, cy + d + b), b * 0.4f, b * 0.4f, stroke);
    }

    /** Crisp 5x5 Nothing OS dot-matrix glyphs. */
    private static void drawNothingGlyph(
            Canvas c, String key, int color, float cx, float cy, float r, float phase) {
        int[] rows;
        if (KEY_CLOCK.equals(key) || KEY_ALARM.equals(key) || KEY_TIMER.equals(key)) {
            rows = new int[]{0b01110, 0b10101, 0b10111, 0b10001, 0b01110};
        } else if (KEY_MUSIC.equals(key) || KEY_SPEAKER.equals(key)) {
            rows = ((int) (phase * 2) % 2 == 0)
                    ? new int[]{0b00100, 0b10101, 0b10101, 0b11111, 0b10101}
                    : new int[]{0b10001, 0b10101, 0b11111, 0b10101, 0b10101};
        } else if (KEY_VOICE.equals(key)) {
            rows = new int[]{0b01110, 0b01110, 0b10101, 0b01110, 0b00100};
        } else if (KEY_WEATHER.equals(key) || KEY_BRIGHTNESS.equals(key)) {
            rows = new int[]{0b10101, 0b01110, 0b11111, 0b01110, 0b10101};
        } else if (KEY_SYSTEM.equals(key) || KEY_POWER.equals(key)) {
            rows = new int[]{0b00110, 0b01100, 0b11111, 0b00110, 0b01100};
        } else if (KEY_CODE.equals(key)) {
            rows = new int[]{0b01010, 0b10001, 0b00100, 0b10001, 0b01010};
        } else if (KEY_SETTINGS.equals(key)) {
            rows = new int[]{0b10101, 0b01110, 0b11011, 0b01110, 0b10101};
        } else if (KEY_NIGHT.equals(key)) {
            rows = new int[]{0b01110, 0b11000, 0b11000, 0b11000, 0b01110};
        } else if (KEY_EXIT.equals(key)) {
            rows = new int[]{0b10001, 0b01010, 0b00100, 0b01010, 0b10001};
        } else if (KEY_ADD.equals(key)) {
            rows = new int[]{0b00100, 0b00100, 0b11111, 0b00100, 0b00100};
        } else {
            rows = new int[]{0b11011, 0b11011, 0b00000, 0b11011, 0b11011};
        }

        Paint dotP = new Paint(Paint.ANTI_ALIAS_FLAG);
        dotP.setColor(color);
        float step = (r * 1.9f) / 5f;
        float dotR = step * 0.36f;
        float startX = cx - step * 2f;
        float startY = cy - step * 2f;
        for (int row = 0; row < 5; row++) {
            for (int col = 0; col < 5; col++) {
                boolean bit = ((rows[row] >> (4 - col)) & 1) == 1;
                if (bit) {
                    c.drawCircle(startX + col * step, startY + row * step, dotR, dotP);
                }
            }
        }
    }

    /** Standalone animated vector icon view with 3 selectable animations and customizable WxH sizes. */
    public static final class AnimatedIconView extends View {
        private String iconKey = KEY_CUSTOM;
        private IconStyle iconStyle = IconStyle.MD3;
        private WorkspaceConfig.IconAnimStyle animStyle = WorkspaceConfig.IconAnimStyle.LIVE_PULSE;
        private int tintColor = 0xFFFFFFFF;
        private boolean animationsDisabled = false;
        private float animPhase = 0f;
        private ValueAnimator tapAnim;

        public AnimatedIconView(Context ctx) {
            super(ctx);
        }

        public void configure(String key, IconStyle style, WorkspaceConfig.IconAnimStyle anim, int tint, boolean noAnim) {
            this.iconKey = normalizeIconKey(key);
            this.iconStyle = style == null ? IconStyle.MD3 : style;
            this.animStyle = anim == null ? WorkspaceConfig.IconAnimStyle.LIVE_PULSE : anim;
            this.tintColor = tint;
            this.animationsDisabled = noAnim;
            invalidate();
        }

        public void stepAnimationPhase() {
            if (animationsDisabled) return;
            animPhase += 0.25f;
            if (animStyle == WorkspaceConfig.IconAnimStyle.LIVE_PULSE) {
                float sc = 1.0f + 0.055f * (float) Math.sin(animPhase);
                setScaleX(sc);
                setScaleY(sc);
            } else if (animStyle == WorkspaceConfig.IconAnimStyle.ROTATE_GLOW) {
                setRotation((float) Math.sin(animPhase * 0.6f) * 6f);
            } else {
                setScaleX(1f);
                setScaleY(1f);
                setRotation(0f);
            }
            invalidate();
        }

        public void triggerSpringPop() {
            if (animationsDisabled) return;
            if (tapAnim != null) tapAnim.cancel();
            tapAnim = ValueAnimator.ofFloat(0.84f, 1.12f, 1.0f);
            tapAnim.setDuration(260L);
            tapAnim.setInterpolator(new OvershootInterpolator());
            tapAnim.addUpdateListener(a -> {
                float s = (float) a.getAnimatedValue();
                setScaleX(s);
                setScaleY(s);
            });
            tapAnim.start();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_DOWN) triggerSpringPop();
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            drawIcon(canvas, iconKey, iconStyle, tintColor, getWidth(), getHeight(), animationsDisabled ? 0f : animPhase);
        }
    }

    /** Expressive animated MD3 Toggle Switch supporting 3 switch animations & borderless Ultra-Eco mode. */
    public static final class Md3ToggleView extends View {
        public interface OnCheckedListener {
            void onChanged(boolean checked);
        }

        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        private boolean checked = false;
        private boolean noBorders = false;
        private boolean noAnimations = false;
        private int accentColor = 0xFF7CEEFF;
        private WorkspaceConfig.SwitchAnimStyle animStyle = WorkspaceConfig.SwitchAnimStyle.MORPH_PILL;
        private float progress = 0f;
        private ValueAnimator animator;
        private OnCheckedListener listener;

        public Md3ToggleView(Context ctx, boolean initial) {
            super(ctx);
            this.checked = initial;
            this.progress = initial ? 1f : 0f;
            strokePaint.setStyle(Paint.Style.STROKE);
            setOnClickListener(v -> {
                setChecked(!checked, true);
                if (listener != null) listener.onChanged(checked);
            });
        }

        public void setOnCheckedListener(OnCheckedListener l) {
            this.listener = l;
        }

        public void configureAppearance(int accent, WorkspaceConfig.SwitchAnimStyle style, boolean noAnim, boolean noBorders) {
            this.accentColor = accent;
            this.animStyle = style == null ? WorkspaceConfig.SwitchAnimStyle.MORPH_PILL : style;
            this.noAnimations = noAnim;
            this.noBorders = noBorders;
            invalidate();
        }

        public boolean isChecked() {
            return checked;
        }

        public void setChecked(boolean chk, boolean animate) {
            if (this.checked == chk) return;
            this.checked = chk;
            if (animator != null) animator.cancel();
            if (!animate || noAnimations) {
                progress = chk ? 1f : 0f;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(progress, chk ? 1f : 0f);
            animator.setDuration(220L);
            animator.setInterpolator(animStyle == WorkspaceConfig.SwitchAnimStyle.SPRING_OVERSHOOT
                    ? new OvershootInterpolator(1.3f) : new DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 4 || h <= 4) return;
            float t = Math.max(0f, Math.min(1f, progress));
            rect.set(2f, 2f, w - 2f, h - 2f);

            int offFill = 0xFF282E3E;
            int tr = Math.round(Color.red(offFill) + (Color.red(accentColor) - Color.red(offFill)) * t);
            int tg = Math.round(Color.green(offFill) + (Color.green(accentColor) - Color.green(offFill)) * t);
            int tb = Math.round(Color.blue(offFill) + (Color.blue(accentColor) - Color.blue(offFill)) * t);
            trackPaint.setColor(Color.rgb(tr, tg, tb));
            canvas.drawRoundRect(rect, h * 0.5f, h * 0.5f, trackPaint);

            if (!noBorders) {
                strokePaint.setStrokeWidth(Math.max(1.2f, h * 0.055f));
                strokePaint.setColor(t > 0.5f ? 0x66FFFFFF : 0x558F9FB8);
                canvas.drawRoundRect(rect, h * 0.5f, h * 0.5f, strokePaint);
            }

            float minR = h * 0.26f;
            float maxR = h * 0.37f;
            float thR = (animStyle == WorkspaceConfig.SwitchAnimStyle.MORPH_PILL)
                    ? (minR + (maxR - minR) * t)
                    : h * 0.34f;
            float cx = h * 0.5f + (w - h) * progress;
            float cy = h * 0.5f;
            thumbPaint.setColor(t > 0.5f ? 0xFF06202C : 0xFFCAD4E4);
            canvas.drawCircle(cx, cy, thR, thumbPaint);
        }
    }
}
