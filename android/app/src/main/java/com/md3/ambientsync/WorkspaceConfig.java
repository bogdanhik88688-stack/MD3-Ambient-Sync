package com.md3.ambientsync;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persistent Workspace & v2.2.0 Customization Config:
 * - Icon Style (MD3 / Nothing / iOS) & ZERO Emojis (clean icon keys)
 * - Resizable Workspace Icons (Width x Height dp globally + per-workspace)
 * - Typography Preset / Custom .ttf/.otf Font / Global Size Scale %
 * - 3 Selectable Animations for EVERY Element (Clock, Plate, Swipe, Scan Media, Icons, Switches, Voice Orb)
 * - Scan Media backdrop (Animation / Photo / GIF / Video) & Clock Plate Dynamic Ambient Tint
 */
public final class WorkspaceConfig {
    public enum UiDesignStyle {
        MD3_EXPRESSIVE("MD3 Expressive", "MD3"),
        LIQUID_GLASS("Liquid Glass", "Стекло");

        public final String label;
        public final String shortLabel;

        UiDesignStyle(String label, String shortLabel) {
            this.label = label;
            this.shortLabel = shortLabel;
        }

        public static UiDesignStyle fromName(String n) {
            if (n != null) {
                for (UiDesignStyle s : values()) if (s.name().equals(n)) return s;
            }
            return LIQUID_GLASS;
        }
    }

    public enum SyncSourceMode {
        CAMERA("Камера телефона", "Камера"),
        PC_MUSIC("Музыка с ПК", "Музыка"),
        OPENRGB_BLE("OpenRGB / Nollie + BLE", "Nollie");

        public final String label;
        public final String shortLabel;

        SyncSourceMode(String label, String shortLabel) {
            this.label = label;
            this.shortLabel = shortLabel;
        }

        public static SyncSourceMode fromName(String n) {
            if (n != null) {
                for (SyncSourceMode m : values()) if (m.name().equals(n)) return m;
            }
            return CAMERA;
        }
    }

    public enum SwipeAnimStyle {
        SPRING_PARALLAX("Пружина"),
        CUBE_3D("3D Куб"),
        FADE_ZOOM("Масштаб");

        public final String label;

        SwipeAnimStyle(String label) {
            this.label = label;
        }

        public static SwipeAnimStyle fromName(String n) {
            if (n != null) {
                for (SwipeAnimStyle s : values()) if (s.name().equals(n)) return s;
            }
            return SPRING_PARALLAX;
        }
    }

    public enum ClockPlateStyle {
        GLASS_3D("Жидкое стекло"),
        NEON_GLOW("Неон + обводка"),
        TONAL_CARD("MD3 Карточка"),
        AMOLED_CLEAN("AMOLED Контур");

        public final String label;

        ClockPlateStyle(String label) {
            this.label = label;
        }

        public static ClockPlateStyle fromName(String n) {
            if (n != null) {
                for (ClockPlateStyle s : values()) if (s.name().equals(n)) return s;
            }
            return GLASS_3D;
        }
    }

    public enum PlateAnimStyle {
        BREATHE("Дыхание"),
        PARALLAX_SHIMMER("Блик стекла"),
        PULSE_GLOW("Пульс цвета");

        public final String label;
        PlateAnimStyle(String label) { this.label = label; }
        public static PlateAnimStyle fromName(String n) {
            if (n != null) for (PlateAnimStyle s : values()) if (s.name().equalsIgnoreCase(n)) return s;
            return BREATHE;
        }
    }

    public enum ScanAnimStyle {
        KEN_BURNS("Зум / Движ"),
        FLOAT_ORBIT("Парение"),
        PRISM_SHIFT("Перелив");

        public final String label;
        ScanAnimStyle(String label) { this.label = label; }
        public static ScanAnimStyle fromName(String n) {
            if (n != null) for (ScanAnimStyle s : values()) if (s.name().equalsIgnoreCase(n)) return s;
            return KEN_BURNS;
        }
    }

    public enum IconAnimStyle {
        LIVE_PULSE("Живой пульс"),
        SPRING_POP("Пружина"),
        ROTATE_GLOW("Поворот");

        public final String label;
        IconAnimStyle(String label) { this.label = label; }
        public static IconAnimStyle fromName(String n) {
            if (n != null) for (IconAnimStyle s : values()) if (s.name().equalsIgnoreCase(n)) return s;
            return LIVE_PULSE;
        }
    }

    public enum SwitchAnimStyle {
        MORPH_PILL("Морф MD3"),
        SPRING_OVERSHOOT("Отскок"),
        GLIDE_FADE("Плавный");

        public final String label;
        SwitchAnimStyle(String label) { this.label = label; }
        public static SwitchAnimStyle fromName(String n) {
            if (n != null) for (SwitchAnimStyle s : values()) if (s.name().equalsIgnoreCase(n)) return s;
            return MORPH_PILL;
        }
    }

    public enum OrbAnimStyle {
        WAVE_SPECTRUM("Спектр"),
        ORBIT_RINGS("Орбиты"),
        CRYSTAL_CORE("Кристалл");

        public final String label;
        OrbAnimStyle(String label) { this.label = label; }
        public static OrbAnimStyle fromName(String n) {
            if (n != null) for (OrbAnimStyle s : values()) if (s.name().equalsIgnoreCase(n)) return s;
            return WAVE_SPECTRUM;
        }
    }

    public enum ScreenType {
        CLOCK_MAIN("Часы + Скан", Md3IconDrawer.KEY_CLOCK),
        WEATHER("Погода", Md3IconDrawer.KEY_WEATHER),
        MUSIC_VOICE("Музыка + Gemini", Md3IconDrawer.KEY_VOICE),
        CONTROLS_HUB("Хаб / DNS / OpenRGB", Md3IconDrawer.KEY_HUB),
        SYSTEM_MONITOR("Система / ЦП / LED", Md3IconDrawer.KEY_SYSTEM),
        CODE_WIDGET("Код-виджет (с ПК)", Md3IconDrawer.KEY_CODE),
        CUSTOM_BOARD("Заметка / Доска", Md3IconDrawer.KEY_CUSTOM);

        public final String defaultTitle;
        public final String defaultIcon;

        ScreenType(String defaultTitle, String defaultIcon) {
            this.defaultTitle = defaultTitle;
            this.defaultIcon = defaultIcon;
        }

        public static ScreenType fromName(String n) {
            if (n != null) {
                for (ScreenType t : values()) if (t.name().equals(n)) return t;
            }
            return CUSTOM_BOARD;
        }
    }

    public static final class WorkspacePage {
        public final String id;
        public final ScreenType type;
        public String title;
        public String icon; // clean icon key
        public boolean enabled;
        public boolean locked;
        public String noteText;
        public String htmlCode;
        public boolean showMiniClock;
        public boolean showQuickPalette;
        public int iconWidthDp;   // 0 = inherit global
        public int iconHeightDp;  // 0 = inherit global

        public WorkspacePage(
                String id, ScreenType type, String title, String icon,
                boolean enabled, boolean locked, String noteText,
                String htmlCode, boolean showMiniClock, boolean showQuickPalette,
                int iconWidthDp, int iconHeightDp) {
            this.id = id;
            this.type = type;
            this.title = title;
            this.icon = Md3IconDrawer.normalizeIconKey(icon);
            this.enabled = enabled;
            this.locked = locked;
            this.noteText = noteText == null ? "" : noteText;
            this.htmlCode = htmlCode == null ? "" : htmlCode;
            this.showMiniClock = showMiniClock;
            this.showQuickPalette = showQuickPalette;
            this.iconWidthDp = iconWidthDp;
            this.iconHeightDp = iconHeightDp;
        }
    }

    private final SharedPreferences prefs;
    private final List<WorkspacePage> pages = new ArrayList<>();

    public UiDesignStyle designStyle = UiDesignStyle.LIQUID_GLASS;
    public SyncSourceMode syncSourceMode = SyncSourceMode.CAMERA;
    public boolean winterSnowEnabled = true;
    public int glassIntensityPct = 78;

    public Md3IconDrawer.IconStyle iconStyle = Md3IconDrawer.IconStyle.MD3;
    public int iconWidthDp = 28;
    public int iconHeightDp = 28;

    public FontManager.FontPreset fontPreset = FontManager.FontPreset.DEFAULT;
    public int fontSizeScalePct = 100;

    public SwipeAnimStyle swipeAnimStyle = SwipeAnimStyle.SPRING_PARALLAX;
    public PlateAnimStyle plateAnimStyle = PlateAnimStyle.BREATHE;
    public ScanAnimStyle scanAnimStyle = ScanAnimStyle.KEN_BURNS;
    public IconAnimStyle iconAnimStyle = IconAnimStyle.LIVE_PULSE;
    public SwitchAnimStyle switchAnimStyle = SwitchAnimStyle.MORPH_PILL;
    public OrbAnimStyle orbAnimStyle = OrbAnimStyle.WAVE_SPECTRUM;

    public ClockPlateStyle clockPlateStyle = ClockPlateStyle.GLASS_3D;
    public int clockPlateRadiusDp = 24;
    public boolean clockPlateEnabled = true;
    public boolean clockPlateTintedByAmbient = true;

    public boolean burnInShiftEnabled = false;
    public boolean autoCollapseDrawer = true;
    public boolean theaterDimClockOnly = false;
    public int ambientSensitivityBias = 0;

    public WorkspaceConfig(SharedPreferences prefs) {
        this.prefs = prefs;
        load();
    }

    public void load() {
        designStyle = UiDesignStyle.fromName(prefs.getString("ui_design_style", UiDesignStyle.LIQUID_GLASS.name()));
        syncSourceMode = SyncSourceMode.fromName(prefs.getString("sync_source_mode", SyncSourceMode.CAMERA.name()));
        winterSnowEnabled = prefs.getBoolean("winter_snow_enabled", true);
        glassIntensityPct = prefs.getInt("glass_intensity_pct", 78);

        iconStyle = Md3IconDrawer.IconStyle.fromName(prefs.getString("icon_style", Md3IconDrawer.IconStyle.MD3.name()));
        iconWidthDp = Math.max(16, Math.min(72, prefs.getInt("icon_width_dp", 28)));
        iconHeightDp = Math.max(16, Math.min(72, prefs.getInt("icon_height_dp", 28)));

        fontPreset = FontManager.FontPreset.fromName(prefs.getString("font_preset", FontManager.FontPreset.DEFAULT.name()));
        fontSizeScalePct = Math.max(75, Math.min(145, prefs.getInt("font_size_scale_pct", 100)));

        swipeAnimStyle = SwipeAnimStyle.fromName(prefs.getString("ws_swipe_anim", SwipeAnimStyle.SPRING_PARALLAX.name()));
        plateAnimStyle = PlateAnimStyle.fromName(prefs.getString("plate_anim_style", PlateAnimStyle.BREATHE.name()));
        scanAnimStyle = ScanAnimStyle.fromName(prefs.getString("scan_anim_style", ScanAnimStyle.KEN_BURNS.name()));
        iconAnimStyle = IconAnimStyle.fromName(prefs.getString("icon_anim_style", IconAnimStyle.LIVE_PULSE.name()));
        switchAnimStyle = SwitchAnimStyle.fromName(prefs.getString("switch_anim_style", SwitchAnimStyle.MORPH_PILL.name()));
        orbAnimStyle = OrbAnimStyle.fromName(prefs.getString("orb_anim_style", OrbAnimStyle.WAVE_SPECTRUM.name()));

        clockPlateStyle = ClockPlateStyle.fromName(prefs.getString("clock_plate_style", ClockPlateStyle.GLASS_3D.name()));
        clockPlateRadiusDp = prefs.getInt("clock_plate_radius", 24);
        clockPlateEnabled = prefs.getBoolean("clock_plate_enabled", true);
        clockPlateTintedByAmbient = prefs.getBoolean("clock_plate_ambient_tint", true);

        burnInShiftEnabled = prefs.getBoolean("burn_in_shift", false);
        autoCollapseDrawer = prefs.getBoolean("auto_collapse_drawer", true);
        theaterDimClockOnly = prefs.getBoolean("theater_dim_clock", false);
        ambientSensitivityBias = prefs.getInt("ambient_sens_bias", 0);

        pages.clear();
        String json = prefs.getString("ws_pages_json", "");
        if (!json.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    ScreenType st = ScreenType.fromName(o.optString("type", "CUSTOM_BOARD"));
                    pages.add(new WorkspacePage(
                            o.optString("id", "ws_" + i),
                            st,
                            o.optString("title", st.defaultTitle),
                            o.optString("icon", st.defaultIcon),
                            o.optBoolean("enabled", true),
                            o.optBoolean("locked", st == ScreenType.CLOCK_MAIN),
                            o.optString("note", ""),
                            o.optString("html", ""),
                            o.optBoolean("mini_clock", true),
                            o.optBoolean("quick_pal", true),
                            o.optInt("icon_w", 0),
                            o.optInt("icon_h", 0)
                    ));
                }
            } catch (Exception ignored) {
                pages.clear();
            }
        }
        if (pages.isEmpty()) {
            resetDefaults();
        } else {
            ensureClockFirstAndLocked();
            ensureMusicVoiceScreenPresent();
        }
    }

    private void ensureClockFirstAndLocked() {
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i).type == ScreenType.CLOCK_MAIN) {
                WorkspacePage p = pages.remove(i);
                p.enabled = true;
                p.locked = true;
                pages.add(0, p);
                return;
            }
        }
        pages.add(0, new WorkspacePage(
                "clock_main", ScreenType.CLOCK_MAIN, "Часы + Скан", Md3IconDrawer.KEY_CLOCK,
                true, true, "Главный экран времени и Ambient подсветки", "", false, false, 0, 0));
        savePages();
    }

    private void ensureMusicVoiceScreenPresent() {
        for (WorkspacePage p : pages) {
            if (p.type == ScreenType.MUSIC_VOICE) return;
        }
        int insertAt = Math.min(2, pages.size());
        pages.add(insertAt, new WorkspacePage(
                "music_voice", ScreenType.MUSIC_VOICE, "Музыка + Gemini", Md3IconDrawer.KEY_VOICE,
                true, false, "Синхронизация музыки ПК и голосовой ассистент", "", true, true, 0, 0));
        savePages();
    }

    public boolean mergeRemoteCodeWorkspaces(JSONArray remoteArray) {
        if (remoteArray == null) return false;
        boolean changed = false;
        try {
            List<String> incomingIds = new ArrayList<>();
            for (int i = 0; i < remoteArray.length(); i++) {
                JSONObject o = remoteArray.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "").trim();
                String title = o.optString("title", "Экран ПК").trim();
                String icon = Md3IconDrawer.normalizeIconKey(o.optString("icon", Md3IconDrawer.KEY_CODE));
                String code = o.optString("code", "");
                boolean en = o.optBoolean("enabled", true);
                int iw = o.optInt("iconWidthDp", 0);
                int ih = o.optInt("iconHeightDp", 0);
                if (id.isEmpty()) continue;
                incomingIds.add(id);

                WorkspacePage existing = null;
                for (WorkspacePage p : pages) {
                    if (id.equals(p.id)) {
                        existing = p;
                        break;
                    }
                }
                if (existing == null) {
                    pages.add(new WorkspacePage(id, ScreenType.CODE_WIDGET, title, icon, en, false,
                            "Создано на ПК", code, true, false, iw, ih));
                    changed = true;
                } else {
                    if (!title.equals(existing.title) || !icon.equals(existing.icon)
                            || !code.equals(existing.htmlCode) || existing.enabled != en
                            || existing.iconWidthDp != iw || existing.iconHeightDp != ih) {
                        existing.title = title;
                        existing.icon = icon;
                        existing.htmlCode = code;
                        existing.enabled = en;
                        existing.iconWidthDp = iw;
                        existing.iconHeightDp = ih;
                        changed = true;
                    }
                }
            }
            if (changed) savePages();
        } catch (Exception ignored) {}
        return changed;
    }

    public void resetDefaults() {
        pages.clear();
        pages.add(new WorkspacePage("clock_main", ScreenType.CLOCK_MAIN, "Часы + Скан", Md3IconDrawer.KEY_CLOCK, true, true,
                "Основной циферблат + датчик света", "", false, false, 0, 0));
        pages.add(new WorkspacePage("music_voice", ScreenType.MUSIC_VOICE, "Музыка + Gemini", Md3IconDrawer.KEY_VOICE, true, false,
                "Музыка с ПК + Gemini AI ассистент", "", true, true, 0, 0));
        pages.add(new WorkspacePage("weather_main", ScreenType.WEATHER, "Погода", Md3IconDrawer.KEY_WEATHER, true, false,
                "Прогноз Open-Meteo", "", true, false, 0, 0));
        pages.add(new WorkspacePage("controls_hub", ScreenType.CONTROLS_HUB, "Быстрый пульт", Md3IconDrawer.KEY_HUB, true, false,
                "Будильники, DNS, OpenRGB, Палитра", "", true, true, 0, 0));
        pages.add(new WorkspacePage("system_mon", ScreenType.SYSTEM_MONITOR, "Система", Md3IconDrawer.KEY_SYSTEM, true, false,
                "Состояние Samsung S3 Neo / CPU / ОЗУ", "", true, false, 0, 0));
        savePages();
    }

    public List<WorkspacePage> getAllPages() { return pages; }

    public List<WorkspacePage> getEnabledPages() {
        List<WorkspacePage> out = new ArrayList<>();
        for (WorkspacePage p : pages) if (p.enabled) out.add(p);
        return out;
    }

    public void movePage(int index, int delta) {
        if (index <= 0 || index >= pages.size()) return;
        int next = index + delta;
        if (next <= 0 || next >= pages.size()) return;
        WorkspacePage item = pages.remove(index);
        pages.add(next, item);
        savePages();
    }

    public void addCustomPage(
            ScreenType type, String title, String note, boolean showMiniClock, boolean showQuickPal) {
        String id = "ws_" + type.name().toLowerCase() + "_" + (System.currentTimeMillis() % 100000L);
        String finalTitle = (title == null || title.trim().isEmpty()) ? type.defaultTitle : title.trim();
        String defaultCode = type == ScreenType.CODE_WIDGET
                ? "<html><body style='margin:0;padding:16px;color:#fff;font-family:sans-serif;background:transparent'>"
                + "<div style='background:rgba(255,255,255,0.12);border-radius:20px;padding:16px;border:1px solid rgba(255,255,255,0.28)'>"
                + "<div style='font-size:20px;font-weight:700'>" + finalTitle + "</div>"
                + "<div id='t' style='font-size:34px;font-weight:800;margin-top:8px'>--:--</div>"
                + "</div><script>window.onAmbientSyncData=function(s){document.getElementById('t').textContent=s.time;}</script></body></html>"
                : "";
        pages.add(new WorkspacePage(
                id, type, finalTitle, type.defaultIcon,
                true, false, note == null ? "" : note.trim(),
                defaultCode, showMiniClock, showQuickPal, 0, 0));
        savePages();
    }

    public void removePage(int index) {
        if (index < 0 || index >= pages.size()) return;
        if (pages.get(index).locked) return;
        pages.remove(index);
        savePages();
    }

    public void saveSettings() {
        prefs.edit()
                .putString("ui_design_style", designStyle.name())
                .putString("sync_source_mode", syncSourceMode.name())
                .putBoolean("winter_snow_enabled", winterSnowEnabled)
                .putInt("glass_intensity_pct", glassIntensityPct)
                .putString("icon_style", iconStyle.name())
                .putInt("icon_width_dp", iconWidthDp)
                .putInt("icon_height_dp", iconHeightDp)
                .putString("font_preset", fontPreset.name())
                .putInt("font_size_scale_pct", fontSizeScalePct)
                .putString("ws_swipe_anim", swipeAnimStyle.name())
                .putString("plate_anim_style", plateAnimStyle.name())
                .putString("scan_anim_style", scanAnimStyle.name())
                .putString("icon_anim_style", iconAnimStyle.name())
                .putString("switch_anim_style", switchAnimStyle.name())
                .putString("orb_anim_style", orbAnimStyle.name())
                .putString("clock_plate_style", clockPlateStyle.name())
                .putInt("clock_plate_radius", clockPlateRadiusDp)
                .putBoolean("clock_plate_enabled", clockPlateEnabled)
                .putBoolean("clock_plate_ambient_tint", clockPlateTintedByAmbient)
                .putBoolean("burn_in_shift", burnInShiftEnabled)
                .putBoolean("auto_collapse_drawer", autoCollapseDrawer)
                .putBoolean("theater_dim_clock", theaterDimClockOnly)
                .putInt("ambient_sens_bias", ambientSensitivityBias)
                .apply();
    }

    public void savePages() {
        JSONArray arr = new JSONArray();
        for (WorkspacePage p : pages) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("type", p.type.name());
                o.put("title", p.title);
                o.put("icon", Md3IconDrawer.normalizeIconKey(p.icon));
                o.put("enabled", p.enabled);
                o.put("locked", p.locked);
                o.put("note", p.noteText);
                o.put("html", p.htmlCode);
                o.put("mini_clock", p.showMiniClock);
                o.put("quick_pal", p.showQuickPalette);
                o.put("icon_w", p.iconWidthDp);
                o.put("icon_h", p.iconHeightDp);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        prefs.edit().putString("ws_pages_json", arr.toString()).apply();
    }
}
