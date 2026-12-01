package com.md3.ambientsync;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Manages workspace screens, design styles (MD3 Expressive / Liquid Glass),
 * sync source modes (Camera / PC Music / OpenRGB + BLE), and PC-pushed code workspaces for v2.1.8.
 */
public final class WorkspaceConfig {
    public enum UiDesignStyle {
        MD3_EXPRESSIVE("Material Design 3 Expressive"),
        LIQUID_GLASS("Liquid Glass (Жидкое стекло)");

        public final String label;

        UiDesignStyle(String label) {
            this.label = label;
        }

        public static UiDesignStyle fromName(String name) {
            if (name != null) {
                for (UiDesignStyle s : values()) {
                    if (s.name().equalsIgnoreCase(name)) return s;
                }
            }
            return LIQUID_GLASS;
        }
    }

    public enum SyncSourceMode {
        CAMERA("📷 Камера (скан)", "📷 Камера"),
        PC_MUSIC("🎵 Музыка с ПК (без камеры)", "🎵 Музыка ПК"),
        OPENRGB_BLE("🌈 OpenRGB / Nollie + BLE (без скана)", "🌈 OpenRGB");

        public final String label;
        public final String shortLabel;

        SyncSourceMode(String label, String shortLabel) {
            this.label = label;
            this.shortLabel = shortLabel;
        }

        public static SyncSourceMode fromName(String name) {
            if (name != null) {
                for (SyncSourceMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) return m;
                }
            }
            return CAMERA;
        }
    }

    public enum SwipeAnimStyle {
        SPRING_PARALLAX("MD3 Пружина"),
        CUBE_3D("3D Куб-Карта"),
        FADE_ZOOM("Растворение + Зум");

        public final String label;

        SwipeAnimStyle(String label) {
            this.label = label;
        }

        public static SwipeAnimStyle fromName(String name) {
            if (name != null) {
                for (SwipeAnimStyle s : values()) {
                    if (s.name().equals(name)) return s;
                }
            }
            return SPRING_PARALLAX;
        }
    }

    public enum ClockPlateStyle {
        TONAL_CARD("Тональная MD3"),
        NEON_GLOW("Неон-контур"),
        GLASS_3D("Стекло 3D"),
        AMOLED_CLEAN("AMOLED Минимум");

        public final String label;

        ClockPlateStyle(String label) {
            this.label = label;
        }

        public static ClockPlateStyle fromName(String name) {
            if (name != null) {
                for (ClockPlateStyle s : values()) {
                    if (s.name().equals(name)) return s;
                }
            }
            return GLASS_3D;
        }
    }

    public enum ScreenType {
        CLOCK_MAIN("Часы и Свет", "🕒"),
        WEATHER("Погода", "🌤"),
        MUSIC_VOICE("Музыка и Gemini", "🎙"),
        CONTROLS_HUB("Пульт и Инструменты", "🎛"),
        SYSTEM_MONITOR("Система и Диагностика", "⚡"),
        CUSTOM_BOARD("Своя заметка / Виджет", "✨"),
        CODE_WIDGET("Код-экран (ПК)", "🧩");

        public final String defaultTitle;
        public final String defaultIcon;

        ScreenType(String defaultTitle, String defaultIcon) {
            this.defaultTitle = defaultTitle;
            this.defaultIcon = defaultIcon;
        }

        public static ScreenType fromName(String name) {
            if (name != null) {
                for (ScreenType t : values()) {
                    if (t.name().equals(name)) return t;
                }
            }
            return CUSTOM_BOARD;
        }
    }

    public static final class WorkspacePage {
        public String id;
        public ScreenType type;
        public String title;
        public String icon;
        public boolean enabled;
        public boolean locked;
        public String noteText;
        public String htmlCode;
        public boolean showMiniClock;
        public boolean showQuickPalette;

        public WorkspacePage(
                String id,
                ScreenType type,
                String title,
                String icon,
                boolean enabled,
                boolean locked,
                String noteText,
                String htmlCode,
                boolean showMiniClock,
                boolean showQuickPalette) {
            this.id = id;
            this.type = type;
            this.title = title;
            this.icon = icon;
            this.enabled = enabled;
            this.locked = locked;
            this.noteText = noteText == null ? "" : noteText;
            this.htmlCode = htmlCode == null ? "" : htmlCode;
            this.showMiniClock = showMiniClock;
            this.showQuickPalette = showQuickPalette;
        }
    }

    private final SharedPreferences prefs;
    private final List<WorkspacePage> pages = new ArrayList<>();

    public UiDesignStyle designStyle;
    public SyncSourceMode syncSourceMode;
    public boolean winterSnowEnabled;
    public int glassIntensityPct;
    public SwipeAnimStyle swipeAnimStyle;
    public ClockPlateStyle clockPlateStyle;
    public int clockPlateRadiusDp;
    public boolean clockPlateEnabled;
    public boolean burnInShiftEnabled;
    public boolean autoCollapseDrawer;
    public boolean theaterDimClockOnly;
    public int ambientSensitivityBias;

    public WorkspaceConfig(SharedPreferences prefs) {
        this.prefs = prefs;
        load();
    }

    public void load() {
        designStyle = UiDesignStyle.fromName(
                prefs.getString("ui_design_style", UiDesignStyle.LIQUID_GLASS.name()));
        syncSourceMode = SyncSourceMode.fromName(
                prefs.getString("sync_source_mode", SyncSourceMode.CAMERA.name()));
        winterSnowEnabled = prefs.getBoolean("winter_snow_enabled", true);
        glassIntensityPct = Math.max(30, Math.min(100, prefs.getInt("glass_intensity_pct", 78)));
        swipeAnimStyle = SwipeAnimStyle.fromName(
                prefs.getString("ws_swipe_anim", SwipeAnimStyle.SPRING_PARALLAX.name()));
        clockPlateStyle = ClockPlateStyle.fromName(
                prefs.getString("clock_plate_style", ClockPlateStyle.GLASS_3D.name()));
        clockPlateRadiusDp = Math.max(8, Math.min(40, prefs.getInt("clock_plate_radius", 26)));
        clockPlateEnabled = prefs.getBoolean("clock_plate_enabled", true);
        burnInShiftEnabled = prefs.getBoolean("burn_in_shift", true);
        autoCollapseDrawer = prefs.getBoolean("auto_collapse_drawer", false);
        theaterDimClockOnly = prefs.getBoolean("theater_dim_clock", false);
        ambientSensitivityBias = prefs.getInt("ambient_sens_bias", 0);

        pages.clear();
        String raw = prefs.getString("ws_pages_json", "");
        if (!raw.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    ScreenType type = ScreenType.fromName(o.optString("type"));
                    String id = o.optString("id", "page_" + i);
                    String title = o.optString("title", type.defaultTitle);
                    String icon = o.optString("icon", type.defaultIcon);
                    boolean enabled = o.optBoolean("enabled", true);
                    boolean locked = o.optBoolean("locked", type == ScreenType.CLOCK_MAIN);
                    String note = o.optString("note", "");
                    String html = o.optString("html", "");
                    boolean miniClock = o.optBoolean("mini_clock", true);
                    boolean quickPal = o.optBoolean("quick_pal", true);
                    pages.add(new WorkspacePage(id, type, title, icon, enabled, locked, note, html, miniClock, quickPal));
                }
            } catch (Exception ignored) {
                pages.clear();
            }
        }
        if (pages.isEmpty()) {
            populateDefaults();
            savePages();
        } else {
            ensureMusicVoiceScreenPresent();
        }
    }

    private void ensureMusicVoiceScreenPresent() {
        if (!prefs.getBoolean("migrated_v2185_glass", false)) {
            designStyle = UiDesignStyle.LIQUID_GLASS;
            clockPlateStyle = ClockPlateStyle.GLASS_3D;
            winterSnowEnabled = true;
            prefs.edit()
                    .putBoolean("migrated_v2185_glass", true)
                    .putString("ui_design_style", designStyle.name())
                    .putString("clock_plate_style", clockPlateStyle.name())
                    .putBoolean("winter_snow_enabled", true)
                    .apply();
        }
        if (prefs.getBoolean("migrated_v218_pages", false)) return;
        boolean hasMusic = false;
        for (WorkspacePage p : pages) {
            if (p.type == ScreenType.MUSIC_VOICE) { hasMusic = true; break; }
        }
        if (!hasMusic) {
            int insertPos = Math.min(2, pages.size());
            pages.add(insertPos, new WorkspacePage(
                    "music_voice", ScreenType.MUSIC_VOICE, "Музыка и Gemini", "🎙",
                    true, false, "Синхронизация музыки ПК, OpenRGB и Gemini AI", "", true, true));
        }
        designStyle = UiDesignStyle.LIQUID_GLASS;
        clockPlateStyle = ClockPlateStyle.GLASS_3D;
        prefs.edit()
                .putBoolean("migrated_v218_pages", true)
                .putString("ui_design_style", designStyle.name())
                .putString("clock_plate_style", clockPlateStyle.name())
                .apply();
        savePages();
    }

    private void populateDefaults() {
        pages.clear();
        pages.add(new WorkspacePage(
                "main_clock", ScreenType.CLOCK_MAIN, "Главный экран", "🕒",
                true, true, "Часы с подложкой и подсветка стола", "", false, true));
        pages.add(new WorkspacePage(
                "weather_main", ScreenType.WEATHER, "Погода", "🌤",
                true, false, "Живой прогноз + выбор населённого пункта", "", true, false));
        pages.add(new WorkspacePage(
                "music_voice", ScreenType.MUSIC_VOICE, "Музыка и Gemini", "🎙",
                true, false, "Музыка с ПК, OpenRGB / Nollie и Gemini AI", "", true, true));
        pages.add(new WorkspacePage(
                "controls_hub", ScreenType.CONTROLS_HUB, "Пульт и Таймеры", "🎛",
                true, false, "Будильники, таймеры, ночной режим, DNS, BLE, ПК", "", true, true));
        prefs.edit().putBoolean("migrated_v218_pages", true).apply();
    }

    public boolean mergeRemoteCodeWorkspaces(JSONArray remoteArr) {
        if (remoteArr == null) return false;
        boolean changed = false;
        // Remove previous PC-synced code widgets then re-add current PC set cleanly
        for (int i = pages.size() - 1; i >= 0; i--) {
            WorkspacePage p = pages.get(i);
            if (p.type == ScreenType.CODE_WIDGET && p.id.startsWith("pc_")) {
                pages.remove(i);
                changed = true;
            }
        }
        for (int i = 0; i < remoteArr.length(); i++) {
            JSONObject o = remoteArr.optJSONObject(i);
            if (o == null) continue;
            String remoteId = "pc_" + o.optString("id", "w" + i);
            String title = o.optString("title", "Экран с ПК");
            String icon = o.optString("icon", "🧩");
            boolean en = o.optBoolean("enabled", true);
            String code = o.optString("code", "");
            if (!code.trim().isEmpty()) {
                pages.add(new WorkspacePage(remoteId, ScreenType.CODE_WIDGET, title, icon, en, false,
                        "Создан в Конструкторе ПК", code, false, false));
                changed = true;
            }
        }
        if (changed) savePages();
        return changed;
    }

    public void resetDefaults() {
        populateDefaults();
        savePages();
    }

    public List<WorkspacePage> getAllPages() {
        return pages;
    }

    public List<WorkspacePage> getEnabledPages() {
        List<WorkspacePage> out = new ArrayList<>();
        for (WorkspacePage p : pages) {
            if (p.enabled) out.add(p);
        }
        if (out.isEmpty() && !pages.isEmpty()) {
            pages.get(0).enabled = true;
            out.add(pages.get(0));
        }
        return out;
    }

    public void movePage(int index, int delta) {
        int next = index + delta;
        if (index < 0 || index >= pages.size() || next < 0 || next >= pages.size()) return;
        WorkspacePage item = pages.remove(index);
        pages.add(next, item);
        savePages();
    }

    public void addCustomPage(ScreenType type, String title, String note, boolean showMiniClock, boolean showQuickPal) {
        String id = "p_" + System.currentTimeMillis();
        String finalTitle = (title == null || title.trim().isEmpty()) ? type.defaultTitle : title.trim();
        String defaultCode = type == ScreenType.CODE_WIDGET
                ? "<html><body style='color:#fff;font-family:sans-serif;padding:16px'><h2>Свой код-экран</h2><p id='info'>Загрузка...</p><script>window.onAmbientSyncData=s=>document.getElementById('info').textContent=s.time+' • '+s.weather+' • '+s.colorHex;</script></body></html>"
                : "";
        pages.add(new WorkspacePage(
                id, type, finalTitle, type.defaultIcon,
                true, false, note == null ? "" : note.trim(),
                defaultCode, showMiniClock, showQuickPal));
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
                .putString("ws_swipe_anim", swipeAnimStyle.name())
                .putString("clock_plate_style", clockPlateStyle.name())
                .putInt("clock_plate_radius", clockPlateRadiusDp)
                .putBoolean("clock_plate_enabled", clockPlateEnabled)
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
                o.put("icon", p.icon);
                o.put("enabled", p.enabled);
                o.put("locked", p.locked);
                o.put("note", p.noteText);
                o.put("html", p.htmlCode);
                o.put("mini_clock", p.showMiniClock);
                o.put("quick_pal", p.showQuickPalette);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        prefs.edit().putString("ws_pages_json", arr.toString()).apply();
    }
}
