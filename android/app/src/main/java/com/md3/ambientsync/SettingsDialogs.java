package com.md3.ambientsync;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;

/**
 * Redesigned Material Design 3 Settings Hub for v2.2.0 (Zero Emojis!):
 * - Tab 0: Дизайн, Стиль Иконок (MD3 / Nothing / iOS) + Размеры (ШxВ), Шрифт (.ttf/.otf + размер), Подложка часов
 * - Tab 1: Анимации (по 3 анимации к каждому элементу + старое Размытие часов)
 * - Tab 2: Скан / Медиа (GIF / Видео / Фото вместо "СКАН...") + Ультра-Эконом (20с, 333 МГц, без рамок)
 * - Tab 3: Экраны и Столы (размеры иконок, векторные ключи, редактор)
 * - Tab 4: ИИ, DNS, BLE (до 6 устр. с приоритетом) и Система
 */
public final class SettingsDialogs {
    private SettingsDialogs() {}

    public interface SettingsHost {
        WorkspaceConfig getWorkspaceConfig();
        WeatherController getWeatherController();
        ExpressiveViews.ClockAnimStyle getClockAnimStyle();
        void setClockAnimStyle(ExpressiveViews.ClockAnimStyle style);
        SystemPowerManager.PowerMode getPowerMode();
        void setPowerMode(SystemPowerManager.PowerMode mode);
        boolean isBootAutostart();
        void setBootAutostart(boolean enabled);
        boolean isKioskIsolation();
        void setKioskIsolation(boolean enabled);
        boolean isFrontCamera();
        void toggleCameraLens();
        boolean isFixedWb();
        void toggleWb();
        boolean isFullFrameZone();
        void toggleZone();
        boolean isRootLed();
        void toggleRootLed();
        boolean isPcResumeHold();
        void triggerPcResumed();
        void onVisualSettingsChanged();
        void onSyncSourceChanged();
        void onWorkspacesChanged();
        void onWeatherCityPicked();
        void openNightMode();
        void openBrightness();
        void openAlarms();
        void openTimers();
        void openBlePicker();
        void openPcIp();
        void openVoiceSettings();
        void openDnsSettings();
        void runCleanup();
        void pickCustomFontFile();
        void pickScanMediaFile(boolean videoOnly);
        void resetScanMediaToDefault();
        String getScanMediaLabel();
        String getCustomFontLabel();
    }

    public static void showMainSettingsDialog(final Activity act, final SettingsHost host) {
        final WorkspaceConfig ws = host.getWorkspaceConfig();
        final LinearLayout root = createContainer(act);

        LinearLayout tabRow1 = new LinearLayout(act);
        tabRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.bottomMargin = dp(act, 6);
        root.addView(tabRow1, trLp);

        final TextView tabLook = makeBtn(act, "Вид / Шрифт", true);
        final TextView tabAnim = makeBtn(act, "Анимации", false);
        final TextView tabMedia = makeBtn(act, "Скан / Питание", false);
        final TextView tabScreens = makeBtn(act, "Экраны", false);
        final TextView tabAi = makeBtn(act, "BLE / ИИ / ПК", false);

        LinearLayout.LayoutParams tLpGap = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLpGap.rightMargin = dp(act, 5);
        tabRow1.addView(tabLook, tLpGap);
        tabRow1.addView(tabAnim, tLpGap);
        tabRow1.addView(tabMedia, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout tabRow2 = new LinearLayout(act);
        tabRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tr2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tr2Lp.bottomMargin = dp(act, 10);
        root.addView(tabRow2, tr2Lp);
        tabRow2.addView(tabScreens, tLpGap);
        tabRow2.addView(tabAi, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        root.addView(body);

        final int[] activeTab = new int[]{0};
        final AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("Настройки MD3 Ambient Sync v2.2")
                .setView(wrapScroll(act, root))
                .setPositiveButton("Готово", null)
                .create();

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            styleBtn(act, tabLook, activeTab[0] == 0);
            styleBtn(act, tabAnim, activeTab[0] == 1);
            styleBtn(act, tabMedia, activeTab[0] == 2);
            styleBtn(act, tabScreens, activeTab[0] == 3);
            styleBtn(act, tabAi, activeTab[0] == 4);
            body.removeAllViews();

            switch (activeTab[0]) {
                case 0: buildAppearanceAndFontTab(act, host, ws, body, renderRef[0]); break;
                case 1: buildAnimationsTab(act, host, ws, body, renderRef[0]); break;
                case 2: buildMediaAndPowerTab(act, host, ws, body, renderRef[0]); break;
                case 3: buildScreenEditorTab(act, host, ws, body, renderRef[0]); break;
                default: buildHardwareAndAiTab(act, host, ws, body, dialog, renderRef[0]); break;
            }
        };

        tabLook.setOnClickListener(v -> { activeTab[0] = 0; renderRef[0].run(); });
        tabAnim.setOnClickListener(v -> { activeTab[0] = 1; renderRef[0].run(); });
        tabMedia.setOnClickListener(v -> { activeTab[0] = 2; renderRef[0].run(); });
        tabScreens.setOnClickListener(v -> { activeTab[0] = 3; renderRef[0].run(); });
        tabAi.setOnClickListener(v -> { activeTab[0] = 4; renderRef[0].run(); });

        renderRef[0].run();
        dialog.show();
    }

    private static void buildAppearanceAndFontTab(
            final Activity act, final SettingsHost host, final WorkspaceConfig ws, LinearLayout body, final Runnable rerender) {
        body.addView(makeSectionTitle(act, "Тема интерфейса (MD3 & Liquid Glass)"));
        LinearLayout designRow = new LinearLayout(act);
        designRow.setOrientation(LinearLayout.HORIZONTAL);
        WorkspaceConfig.UiDesignStyle[] dStyles = WorkspaceConfig.UiDesignStyle.values();
        for (int i = 0; i < dStyles.length; i++) {
            final WorkspaceConfig.UiDesignStyle ds = dStyles[i];
            TextView b = makeBtn(act, ds.label, ws.designStyle == ds);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < dStyles.length - 1) lp.rightMargin = dp(act, 6);
            b.setOnClickListener(v -> {
                ws.designStyle = ds;
                ws.saveSettings();
                host.onVisualSettingsChanged();
                rerender.run();
            });
            designRow.addView(b, lp);
        }
        body.addView(designRow);

        body.addView(makeMd3ToggleRow(act, ws, "Зимне-весёлый снегопад на фоне", ws.winterSnowEnabled, chk -> {
            ws.winterSnowEnabled = chk;
            ws.saveSettings();
            host.onVisualSettingsChanged();
        }));

        final TextView glassLbl = makeSubText(act, "Прозрачность / блик стекла: " + ws.glassIntensityPct + "%");
        body.addView(glassLbl);
        SeekBar glassSeek = new SeekBar(act);
        glassSeek.setMax(70);
        glassSeek.setProgress(Math.max(0, ws.glassIntensityPct - 30));
        glassSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                ws.glassIntensityPct = 30 + p;
                glassLbl.setText("Прозрачность / блик стекла: " + ws.glassIntensityPct + "%");
                if (fromUser) { ws.saveSettings(); host.onVisualSettingsChanged(); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        body.addView(glassSeek);

        body.addView(makeSectionTitle(act, "Стиль иконок без эмодзи (3 набора)"));
        LinearLayout iconStyleRow = new LinearLayout(act);
        iconStyleRow.setOrientation(LinearLayout.HORIZONTAL);
        Md3IconDrawer.IconStyle[] iStyles = Md3IconDrawer.IconStyle.values();
        for (int i = 0; i < iStyles.length; i++) {
            final Md3IconDrawer.IconStyle st = iStyles[i];
            boolean sel = ws.iconStyle == st;
            LinearLayout card = new LinearLayout(act);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            card.setPadding(dp(act, 6), dp(act, 8), dp(act, 6), dp(act, 8));
            styleCardItem(act, card, sel);

            Md3IconDrawer.AnimatedIconView preview = new Md3IconDrawer.AnimatedIconView(act);
            preview.configure(Md3IconDrawer.KEY_SETTINGS, st, ws.iconAnimStyle, sel ? 0xFF7CEEFF : 0xFFE6E1E5, true);
            card.addView(preview, new LinearLayout.LayoutParams(dp(act, 28), dp(act, 28)));

            TextView lbl = new TextView(act);
            lbl.setText(st.label);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            lbl.setTextColor(sel ? 0xFFFFFFFF : 0xFFDAD4E2);
            lbl.setGravity(Gravity.CENTER);
            card.addView(lbl);

            card.setOnClickListener(v -> {
                ws.iconStyle = st;
                ws.saveSettings();
                host.onVisualSettingsChanged();
                rerender.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < iStyles.length - 1) lp.rightMargin = dp(act, 6);
            iconStyleRow.addView(card, lp);
        }
        body.addView(iconStyleRow);

        body.addView(makeSectionTitle(act, "Размер иконок на рабочих столах"));
        final TextView wLbl = makeSubText(act, "Ширина иконок: " + ws.iconWidthDp + " dp");
        body.addView(wLbl);
        SeekBar wSeek = new SeekBar(act);
        wSeek.setMax(48); // 16..64
        wSeek.setProgress(Math.max(0, ws.iconWidthDp - 16));
        wSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                ws.iconWidthDp = 16 + p;
                wLbl.setText("Ширина иконок: " + ws.iconWidthDp + " dp");
                if (fromUser) { ws.saveSettings(); host.onWorkspacesChanged(); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        body.addView(wSeek);

        final TextView hLbl = makeSubText(act, "Длина (высота) иконок: " + ws.iconHeightDp + " dp");
        body.addView(hLbl);
        SeekBar hSeek = new SeekBar(act);
        hSeek.setMax(48);
        hSeek.setProgress(Math.max(0, ws.iconHeightDp - 16));
        hSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                ws.iconHeightDp = 16 + p;
                hLbl.setText("Длина (высота) иконок: " + ws.iconHeightDp + " dp");
                if (fromUser) { ws.saveSettings(); host.onWorkspacesChanged(); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        body.addView(hSeek);

        body.addView(makeSectionTitle(act, "Шрифт, размер и загрузка .ttf / .otf"));
        FontManager.FontPreset[] fonts = FontManager.FontPreset.values();
        for (int row = 0; row < 2; row++) {
            LinearLayout fRow = new LinearLayout(act);
            fRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                int idx = row * 3 + col;
                if (idx >= fonts.length) break;
                final FontManager.FontPreset fp = fonts[idx];
                TextView fb = makeBtn(act, fp.label, ws.fontPreset == fp);
                fb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                fb.setOnClickListener(v -> {
                    ws.fontPreset = fp;
                    ws.saveSettings();
                    host.onVisualSettingsChanged();
                    rerender.run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col < 2) lp.rightMargin = dp(act, 4);
                fRow.addView(fb, lp);
            }
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.bottomMargin = dp(act, 5);
            body.addView(fRow, rl);
        }

        TextView btnLoadFont = makeBtn(act, "Загрузить свой .ttf / .otf (" + host.getCustomFontLabel() + ")", false);
        btnLoadFont.setOnClickListener(v -> host.pickCustomFontFile());
        body.addView(btnLoadFont);

        final TextView fSzLbl = makeSubText(act, "Масштаб шрифта: " + ws.fontSizeScalePct + "%");
        fSzLbl.setPadding(0, dp(act, 6), 0, 0);
        body.addView(fSzLbl);
        SeekBar fSzSeek = new SeekBar(act);
        fSzSeek.setMax(70); // 75% .. 145%
        fSzSeek.setProgress(Math.max(0, ws.fontSizeScalePct - 75));
        fSzSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                ws.fontSizeScalePct = 75 + p;
                fSzLbl.setText("Масштаб шрифта: " + ws.fontSizeScalePct + "%");
                if (fromUser) { ws.saveSettings(); host.onVisualSettingsChanged(); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        body.addView(fSzSeek);

        body.addView(makeSectionTitle(act, "Подложка под часы (перекраска в цвет скана)"));
        body.addView(makeMd3ToggleRow(act, ws, "Показывать подложку-плашку за часами", ws.clockPlateEnabled, chk -> {
            ws.clockPlateEnabled = chk;
            ws.saveSettings();
            host.onVisualSettingsChanged();
        }));
        body.addView(makeMd3ToggleRow(act, ws, "Перекрашивать подложку в отсканированный цвет", ws.clockPlateTintedByAmbient, chk -> {
            ws.clockPlateTintedByAmbient = chk;
            ws.saveSettings();
            host.onVisualSettingsChanged();
        }));

        WorkspaceConfig.ClockPlateStyle[] pStyles = WorkspaceConfig.ClockPlateStyle.values();
        for (int row = 0; row < 2; row++) {
            LinearLayout pg = new LinearLayout(act);
            pg.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 2; col++) {
                int idx = row * 2 + col;
                final WorkspaceConfig.ClockPlateStyle ps = pStyles[idx];
                TextView b = makeBtn(act, ps.label, ws.clockPlateStyle == ps);
                b.setOnClickListener(v -> {
                    ws.clockPlateStyle = ps;
                    ws.clockPlateEnabled = true;
                    ws.saveSettings();
                    host.onVisualSettingsChanged();
                    rerender.run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col == 0) lp.rightMargin = dp(act, 6);
                pg.addView(b, lp);
            }
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.bottomMargin = dp(act, 5);
            body.addView(pg, glp);
        }
    }

    private static void buildAnimationsTab(
            final Activity act, final SettingsHost host, final WorkspaceConfig ws, LinearLayout body, final Runnable rerender) {
        body.addView(makeSectionTitle(act, "1. Цифры часов (включая старое Размытие)"));
        final ExpressiveViews.ClockAnimStyle[] cStyles = ExpressiveViews.ClockAnimStyle.values();
        for (int row = 0; row < 2; row++) {
            LinearLayout r = new LinearLayout(act);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                int idx = row * 3 + col;
                if (idx >= cStyles.length) break;
                final ExpressiveViews.ClockAnimStyle s = cStyles[idx];
                TextView b = makeBtn(act, s.label, host.getClockAnimStyle() == s);
                b.setOnClickListener(v -> { host.setClockAnimStyle(s); rerender.run(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col < 2) lp.rightMargin = dp(act, 5);
                r.addView(b, lp);
            }
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.bottomMargin = dp(act, 5);
            body.addView(r, rl);
        }

        body.addView(makeSectionTitle(act, "2. Анимация подложки часов (3 шт.)"));
        add3ChoiceRow(act, body,
                new String[]{
                        WorkspaceConfig.PlateAnimStyle.BREATHE.label,
                        WorkspaceConfig.PlateAnimStyle.PARALLAX_SHIMMER.label,
                        WorkspaceConfig.PlateAnimStyle.PULSE_GLOW.label
                },
                ws.plateAnimStyle.ordinal(),
                idx -> { ws.plateAnimStyle = WorkspaceConfig.PlateAnimStyle.values()[idx]; ws.saveSettings(); host.onVisualSettingsChanged(); rerender.run(); });

        body.addView(makeSectionTitle(act, "3. Перелистывание рабочих столов (3 шт.)"));
        add3ChoiceRow(act, body,
                new String[]{
                        WorkspaceConfig.SwipeAnimStyle.SPRING_PARALLAX.label,
                        WorkspaceConfig.SwipeAnimStyle.CUBE_3D.label,
                        WorkspaceConfig.SwipeAnimStyle.FADE_ZOOM.label
                },
                ws.swipeAnimStyle.ordinal(),
                idx -> { ws.swipeAnimStyle = WorkspaceConfig.SwipeAnimStyle.values()[idx]; ws.saveSettings(); host.onVisualSettingsChanged(); rerender.run(); });

        body.addView(makeSectionTitle(act, "4. Окно скана и фонового медиа (3 шт.)"));
        add3ChoiceRow(act, body,
                new String[]{
                        WorkspaceConfig.ScanAnimStyle.KEN_BURNS.label,
                        WorkspaceConfig.ScanAnimStyle.FLOAT_ORBIT.label,
                        WorkspaceConfig.ScanAnimStyle.PRISM_SHIFT.label
                },
                ws.scanAnimStyle.ordinal(),
                idx -> { ws.scanAnimStyle = WorkspaceConfig.ScanAnimStyle.values()[idx]; ws.saveSettings(); host.onVisualSettingsChanged(); rerender.run(); });

        body.addView(makeSectionTitle(act, "5. Живые иконки (3 шт.)"));
        add3ChoiceRow(act, body,
                new String[]{
                        WorkspaceConfig.IconAnimStyle.LIVE_PULSE.label,
                        WorkspaceConfig.IconAnimStyle.SPRING_POP.label,
                        WorkspaceConfig.IconAnimStyle.ROTATE_GLOW.label
                },
                ws.iconAnimStyle.ordinal(),
                idx -> { ws.iconAnimStyle = WorkspaceConfig.IconAnimStyle.values()[idx]; ws.saveSettings(); host.onVisualSettingsChanged(); rerender.run(); });

        body.addView(makeSectionTitle(act, "6. Живые переключатели MD3 (3 шт.)"));
        add3ChoiceRow(act, body,
                new String[]{
                        WorkspaceConfig.SwitchAnimStyle.MORPH_PILL.label,
                        WorkspaceConfig.SwitchAnimStyle.SPRING_OVERSHOOT.label,
                        WorkspaceConfig.SwitchAnimStyle.GLIDE_FADE.label
                },
                ws.switchAnimStyle.ordinal(),
                idx -> { ws.switchAnimStyle = WorkspaceConfig.SwitchAnimStyle.values()[idx]; ws.saveSettings(); host.onVisualSettingsChanged(); rerender.run(); });

        body.addView(makeSectionTitle(act, "7. Голосовой орб Gemini AI (3 шт.)"));
        add3ChoiceRow(act, body,
                new String[]{
                        WorkspaceConfig.OrbAnimStyle.WAVE_SPECTRUM.label,
                        WorkspaceConfig.OrbAnimStyle.ORBIT_RINGS.label,
                        WorkspaceConfig.OrbAnimStyle.CRYSTAL_CORE.label
                },
                ws.orbAnimStyle.ordinal(),
                idx -> { ws.orbAnimStyle = WorkspaceConfig.OrbAnimStyle.values()[idx]; ws.saveSettings(); host.onVisualSettingsChanged(); rerender.run(); });
    }

    private static void buildMediaAndPowerTab(
            final Activity act, final SettingsHost host, final WorkspaceConfig ws, LinearLayout body, final Runnable rerender) {
        body.addView(makeSectionTitle(act, "Окно скана: GIF / Анимация / Видео / Фото"));
        body.addView(makeSubText(act, "Заменяет текст ожидания на ваш медиафайл: " + host.getScanMediaLabel()));

        LinearLayout mRow = new LinearLayout(act);
        mRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(act, 6);
        body.addView(mRow, mrLp);

        TextView btnImgGif = makeBtn(act, "Фото / GIF", true);
        TextView btnVideo = makeBtn(act, "Видео", true);
        TextView btnReset = makeBtn(act, "Анимация MD3", false);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bLp.rightMargin = dp(act, 5);
        mRow.addView(btnImgGif, bLp);
        mRow.addView(btnVideo, bLp);
        mRow.addView(btnReset, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnImgGif.setOnClickListener(v -> host.pickScanMediaFile(false));
        btnVideo.setOnClickListener(v -> host.pickScanMediaFile(true));
        btnReset.setOnClickListener(v -> { host.resetScanMediaToDefault(); rerender.run(); });

        body.addView(makeSectionTitle(act, "Режим питания и процессор (Ультра-Эконом: 20с, 333 МГц, без LED и рамок)"));
        SystemPowerManager.PowerMode[] modes = SystemPowerManager.PowerMode.values();
        LinearLayout pRow = new LinearLayout(act);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < modes.length; i++) {
            final SystemPowerManager.PowerMode pm = modes[i];
            TextView b = makeBtn(act, pm.shortLabel, host.getPowerMode() == pm);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < modes.length - 1) lp.rightMargin = dp(act, 4);
            b.setOnClickListener(v -> { host.setPowerMode(pm); rerender.run(); });
            pRow.addView(b, lp);
        }
        body.addView(pRow);

        body.addView(makeSectionTitle(act, "Источник синхронизации и камера"));
        for (final WorkspaceConfig.SyncSourceMode sm : WorkspaceConfig.SyncSourceMode.values()) {
            TextView b = makeBtn(act, sm.label, ws.syncSourceMode == sm);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(act, 5);
            b.setOnClickListener(v -> {
                ws.syncSourceMode = sm;
                ws.saveSettings();
                host.onSyncSourceChanged();
                rerender.run();
            });
            body.addView(b, lp);
        }

        LinearLayout camRow = new LinearLayout(act);
        camRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = dp(act, 4);
        body.addView(camRow, crLp);

        TextView bCam = makeBtn(act, host.isFrontCamera() ? "Кам: Фронт" : "Кам: Тыл", false);
        TextView bWb = makeBtn(act, host.isFixedWb() ? "ББ: Фикс" : "ББ: Авто", host.isFixedWb());
        TextView bZone = makeBtn(act, host.isFullFrameZone() ? "Зона: Вся" : "Зона: Центр", host.isFullFrameZone());
        TextView bLed = makeBtn(act, host.isRootLed() ? "LED: Root" : "LED: Ув", host.isRootLed());
        addRow4(act, camRow, bCam, bWb, bZone, bLed);

        bCam.setOnClickListener(v -> { host.toggleCameraLens(); rerender.run(); });
        bWb.setOnClickListener(v -> { host.toggleWb(); rerender.run(); });
        bZone.setOnClickListener(v -> { host.toggleZone(); rerender.run(); });
        bLed.setOnClickListener(v -> { host.toggleRootLed(); rerender.run(); });
    }

    private static void buildScreenEditorTab(
            final Activity act, final SettingsHost host, final WorkspaceConfig ws, LinearLayout body, final Runnable rerender) {
        body.addView(makeSubText(act,
                "Настраивайте рабочие столы, векторные иконки (без эмодзи) и индивидуальные размеры."));

        List<WorkspaceConfig.WorkspacePage> pages = ws.getAllPages();
        for (int i = 0; i < pages.size(); i++) {
            final int idx = i;
            final WorkspaceConfig.WorkspacePage page = pages.get(i);

            LinearLayout card = new LinearLayout(act);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
            styleCardItem(act, card, page.enabled);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.topMargin = dp(act, 7);
            body.addView(card, cLp);

            LinearLayout top = new LinearLayout(act);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(top);

            Md3IconDrawer.AnimatedIconView iv = new Md3IconDrawer.AnimatedIconView(act);
            iv.configure(page.icon, ws.iconStyle, ws.iconAnimStyle, page.enabled ? 0xFF7CEEFF : 0xFF9AA3B2, true);
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(act, 22), dp(act, 22));
            ivLp.rightMargin = dp(act, 8);
            top.addView(iv, ivLp);

            TextView tvTitle = new TextView(act);
            tvTitle.setText((idx + 1) + ". " + page.title + (page.enabled ? "" : " (скрыт)"));
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvTitle.setTextColor(0xFFFFFFFF);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            top.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView upBtn = makeSmallBtn(act, "Up", false);
            TextView dnBtn = makeSmallBtn(act, "Dn", false);
            TextView edBtn = makeSmallBtn(act, "Изм.", false);
            top.addView(upBtn);
            top.addView(dnBtn);
            top.addView(edBtn);

            upBtn.setOnClickListener(v -> { ws.movePage(idx, -1); host.onWorkspacesChanged(); rerender.run(); });
            dnBtn.setOnClickListener(v -> { ws.movePage(idx, 1); host.onWorkspacesChanged(); rerender.run(); });
            edBtn.setOnClickListener(v -> showEditPageDialog(act, host, ws, page, rerender));

            if (!page.locked) {
                TextView visBtn = makeSmallBtn(act, page.enabled ? "Вид." : "Скр.", page.enabled);
                visBtn.setOnClickListener(v -> {
                    page.enabled = !page.enabled;
                    ws.savePages();
                    host.onWorkspacesChanged();
                    rerender.run();
                });
                top.addView(visBtn);

                TextView delBtn = makeSmallBtn(act, "X", false);
                delBtn.setOnClickListener(v -> { ws.removePage(idx); host.onWorkspacesChanged(); rerender.run(); });
                top.addView(delBtn);
            }

            String sizeMeta = (page.iconWidthDp > 0 && page.iconHeightDp > 0)
                    ? (" • иконка " + page.iconWidthDp + "x" + page.iconHeightDp + "dp")
                    : "";
            card.addView(makeSubText(act, page.type.defaultTitle + sizeMeta));
        }

        LinearLayout bottomRow = new LinearLayout(act);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(act, 10);
        body.addView(bottomRow, brLp);

        TextView btnAdd = makeBtn(act, "+ Добавить экран", true);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
        aLp.rightMargin = dp(act, 6);
        btnAdd.setOnClickListener(v -> showAddPageDialog(act, host, ws, rerender));
        bottomRow.addView(btnAdd, aLp);

        TextView btnReset = makeBtn(act, "Сбросить столы", false);
        btnReset.setOnClickListener(v -> { ws.resetDefaults(); host.onWorkspacesChanged(); rerender.run(); });
        bottomRow.addView(btnReset, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private static void buildHardwareAndAiTab(
            final Activity act, final SettingsHost host, final WorkspaceConfig ws, LinearLayout body,
            final AlertDialog parentDialog, final Runnable rerender) {
        body.addView(makeSectionTitle(act, "Модули Gemini AI, Частный DNS и 6x BLE"));
        LinearLayout aiRow = new LinearLayout(act);
        aiRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView bVoice = makeBtn(act, "Gemini AI", true);
        TextView bDns = makeBtn(act, "Частный DNS", true);
        TextView bBle = makeBtn(act, "BLE (до 6)", true);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        l1.rightMargin = dp(act, 6);
        aiRow.addView(bVoice, l1);
        aiRow.addView(bDns, l1);
        aiRow.addView(bBle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(aiRow);

        bVoice.setOnClickListener(v -> { parentDialog.dismiss(); host.openVoiceSettings(); });
        bDns.setOnClickListener(v -> { parentDialog.dismiss(); host.openDnsSettings(); });
        bBle.setOnClickListener(v -> { parentDialog.dismiss(); host.openBlePicker(); });

        body.addView(makeSectionTitle(act, "Изоляция и экран"));
        body.addView(makeMd3ToggleRow(act, ws, "Автозапуск + очистка при старте телефона", host.isBootAutostart(), host::setBootAutostart));
        body.addView(makeMd3ToggleRow(act, ws, "Киоск-изоляция (скрыть SystemUI и экран блокировки)", host.isKioskIsolation(), host::setKioskIsolation));
        body.addView(makeMd3ToggleRow(act, ws, "Защита AMOLED (плавный сдвиг пикселей)", ws.burnInShiftEnabled, c -> {
            ws.burnInShiftEnabled = c; ws.saveSettings();
        }));
        body.addView(makeMd3ToggleRow(act, ws, "Автосворачивать панель кнопок через 15с", ws.autoCollapseDrawer, c -> {
            ws.autoCollapseDrawer = c; ws.saveSettings();
        }));
        body.addView(makeMd3ToggleRow(act, ws, "Приглушать рамки карточек", ws.theaterDimClockOnly, c -> {
            ws.theaterDimClockOnly = c; ws.saveSettings(); host.onVisualSettingsChanged();
        }));

        LinearLayout qRow = new LinearLayout(act);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(act, 8);
        body.addView(qRow, qLp);
        TextView bPc = makeBtn(act, "ПК IP / Wi-Fi", false);
        TextView bNight = makeBtn(act, "Ночной режим", false);
        TextView bBright = makeBtn(act, "Яркость", false);
        TextView bClean = makeBtn(act, "Очистка ОЗУ", false);
        addRow4(act, qRow, bPc, bNight, bBright, bClean);

        bPc.setOnClickListener(v -> { parentDialog.dismiss(); host.openPcIp(); });
        bNight.setOnClickListener(v -> { parentDialog.dismiss(); host.openNightMode(); });
        bBright.setOnClickListener(v -> { parentDialog.dismiss(); host.openBrightness(); });
        bClean.setOnClickListener(v -> host.runCleanup());
    }

    private static void showEditPageDialog(
            final Activity act, final SettingsHost host, final WorkspaceConfig ws,
            final WorkspaceConfig.WorkspacePage page, final Runnable rerender) {
        LinearLayout box = createContainer(act);

        final EditText etTitle = new EditText(act);
        etTitle.setHint("Название экрана");
        etTitle.setTextColor(0xFFFFFFFF);
        etTitle.setText(page.title);
        box.addView(etTitle);

        final EditText etNote = new EditText(act);
        etNote.setHint("Подпись / заметка");
        etNote.setTextColor(0xFFFFFFFF);
        etNote.setText(page.noteText);
        box.addView(etNote);

        final String[] chosenKey = new String[]{Md3IconDrawer.normalizeIconKey(page.icon)};
        final String[] keys = Md3IconDrawer.selectableKeys();
        LinearLayout iconRow = new LinearLayout(act);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] keyBtns = new TextView[keys.length];
        for (int i = 0; i < keys.length; i++) {
            final String k = keys[i];
            TextView kb = makeSmallBtn(act, Md3IconDrawer.labelForKey(k), k.equals(chosenKey[0]));
            kb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            keyBtns[i] = kb;
            kb.setOnClickListener(v -> {
                chosenKey[0] = k;
                for (int m = 0; m < keys.length; m++) styleBtn(act, keyBtns[m], keys[m].equals(k));
            });
            iconRow.addView(kb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        box.addView(iconRow);

        final int[] pw = new int[]{page.iconWidthDp};
        final int[] ph = new int[]{page.iconHeightDp};
        final TextView wLbl = makeSubText(act, "Ширина иконки экрана: " + (pw[0] == 0 ? "Глобально" : pw[0] + "dp"));
        box.addView(wLbl);
        SeekBar wSeek = new SeekBar(act);
        wSeek.setMax(56);
        wSeek.setProgress(pw[0]);
        wSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean u) {
                pw[0] = p; wLbl.setText("Ширина иконки экрана: " + (p < 16 ? "Глобально" : p + "dp"));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(wSeek);

        final TextView hLbl = makeSubText(act, "Высота иконки экрана: " + (ph[0] == 0 ? "Глобально" : ph[0] + "dp"));
        box.addView(hLbl);
        SeekBar hSeek = new SeekBar(act);
        hSeek.setMax(56);
        hSeek.setProgress(ph[0]);
        hSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean u) {
                ph[0] = p; hLbl.setText("Высота иконки экрана: " + (p < 16 ? "Глобально" : p + "dp"));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(hSeek);

        new AlertDialog.Builder(act)
                .setTitle("Настроить экран")
                .setView(wrapScroll(act, box))
                .setPositiveButton("Сохранить", (d, w) -> {
                    String t = etTitle.getText().toString().trim();
                    if (!t.isEmpty()) page.title = t;
                    page.noteText = etNote.getText().toString().trim();
                    page.icon = chosenKey[0];
                    page.iconWidthDp = pw[0] < 16 ? 0 : pw[0];
                    page.iconHeightDp = ph[0] < 16 ? 0 : ph[0];
                    ws.savePages();
                    host.onWorkspacesChanged();
                    rerender.run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private static void showAddPageDialog(
            final Activity act, final SettingsHost host, final WorkspaceConfig ws, final Runnable rerender) {
        LinearLayout box = createContainer(act);
        final WorkspaceConfig.ScreenType[] types = new WorkspaceConfig.ScreenType[]{
                WorkspaceConfig.ScreenType.CUSTOM_BOARD,
                WorkspaceConfig.ScreenType.MUSIC_VOICE,
                WorkspaceConfig.ScreenType.CODE_WIDGET,
                WorkspaceConfig.ScreenType.SYSTEM_MONITOR,
                WorkspaceConfig.ScreenType.WEATHER,
                WorkspaceConfig.ScreenType.CONTROLS_HUB
        };
        final int[] picked = new int[]{0};
        final TextView[] btns = new TextView[types.length];
        for (int i = 0; i < types.length; i++) {
            final int k = i;
            TextView b = makeBtn(act, types[i].defaultTitle, i == 0);
            btns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(act, 5);
            b.setOnClickListener(v -> {
                picked[0] = k;
                for (int j = 0; j < types.length; j++) styleBtn(act, btns[j], j == k);
            });
            box.addView(b, lp);
        }
        final EditText etTitle = new EditText(act);
        etTitle.setHint("Название");
        box.addView(etTitle);

        new AlertDialog.Builder(act)
                .setTitle("Новый рабочий стол")
                .setView(wrapScroll(act, box))
                .setPositiveButton("Добавить", (d, w) -> {
                    ws.addCustomPage(types[picked[0]], etTitle.getText().toString(), "", true, true);
                    host.onWorkspacesChanged();
                    rerender.run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    public static void showCityPickerDialog(
            final Activity act, final WeatherController weather, final Runnable onSelected) {
        LinearLayout root = createContainer(act);
        LinearLayout searchRow = new LinearLayout(act);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(searchRow);

        final EditText etSearch = new EditText(act);
        etSearch.setHint("Введите город (напр. Казань)");
        etSearch.setTextColor(0xFFFFFFFF);
        etSearch.setHintTextColor(0x88CAC4D0);
        etSearch.setInputType(InputType.TYPE_CLASS_TEXT);
        etSearch.setSingleLine(true);
        searchRow.addView(etSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnSearch = makeBtn(act, "Найти", true);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.leftMargin = dp(act, 6);
        searchRow.addView(btnSearch, sbLp);

        final TextView statusTxt = makeSubText(act, "Текущий город: " + weather.getCityName());
        statusTxt.setPadding(0, dp(act, 6), 0, dp(act, 6));
        root.addView(statusTxt);

        final LinearLayout listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);

        final AlertDialog dlg = new AlertDialog.Builder(act)
                .setTitle("Город для погоды")
                .setView(wrapScroll(act, root))
                .setNegativeButton("Закрыть", null)
                .create();

        btnSearch.setOnClickListener(v -> {
            String q = etSearch.getText().toString().trim();
            if (q.isEmpty()) return;
            statusTxt.setText("Поиск города «" + q + "»...");
            weather.searchCitiesAsync(q, (list, err) -> {
                listBox.removeAllViews();
                if (list == null || list.isEmpty()) {
                    statusTxt.setText(err != null && !err.isEmpty() ? ("Ошибка: " + err) : "Ничего не найдено");
                    return;
                }
                statusTxt.setText("Выберите город:");
                for (final WeatherController.CityOption opt : list) {
                    TextView row = makeBtn(act, opt.name + (opt.region.isEmpty() ? "" : " (" + opt.region + ")"), false);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.bottomMargin = dp(act, 5);
                    row.setOnClickListener(rv -> {
                        weather.selectCity(opt, (data, wErr) -> {
                            if (onSelected != null) onSelected.run();
                        });
                        if (onSelected != null) onSelected.run();
                        dlg.dismiss();
                    });
                    listBox.addView(row, lp);
                }
            });
        });
        dlg.show();
    }

    private interface BoolCb { void onChange(boolean v); }
    private interface IntCb { void onPick(int idx); }

    private static View makeMd3ToggleRow(
            Activity act, WorkspaceConfig ws, String text, boolean initial, final BoolCb cb) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(act, 5), 0, dp(act, 5));

        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextColor(0xFFE6E1E5);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Md3IconDrawer.Md3ToggleView sw = new Md3IconDrawer.Md3ToggleView(act, initial);
        sw.configureAppearance(0xFF7CEEFF, ws.switchAnimStyle, false, false);
        sw.setOnCheckedListener(cb::onChange);
        row.addView(sw, new LinearLayout.LayoutParams(dp(act, 48), dp(act, 28)));
        return row;
    }

    private static void add3ChoiceRow(Activity act, LinearLayout body, String[] labels, int activeIdx, final IntCb cb) {
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            TextView b = makeBtn(act, labels[i], i == activeIdx);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            b.setOnClickListener(v -> cb.onPick(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < labels.length - 1) lp.rightMargin = dp(act, 5);
            r.addView(b, lp);
        }
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rl.bottomMargin = dp(act, 6);
        body.addView(r, rl);
    }

    private static void addRow4(Activity act, LinearLayout row, View a, View b, View c, View d) {
        View[] arr = new View[]{a, b, c, d};
        for (int i = 0; i < arr.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < arr.length - 1) lp.rightMargin = dp(act, 4);
            row.addView(arr[i], lp);
        }
    }

    private static LinearLayout createContainer(Activity act) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 8));
        return root;
    }

    private static ScrollView wrapScroll(Activity act, View content) {
        ScrollView sv = new ScrollView(act);
        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private static TextView makeSectionTitle(Activity act, String txt) {
        TextView tv = new TextView(act);
        tv.setText(txt);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setTextColor(0xFF7CEEFF);
        tv.setPadding(0, dp(act, 8), 0, dp(act, 4));
        return tv;
    }

    private static TextView makeSubText(Activity act, String txt) {
        TextView tv = new TextView(act);
        tv.setText(txt);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tv.setTextColor(0xFFCAC4D0);
        return tv;
    }

    private static TextView makeBtn(Activity act, String text, boolean active) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(act, 9), dp(act, 8), dp(act, 9), dp(act, 8));
        styleBtn(act, tv, active);
        return tv;
    }

    private static TextView makeSmallBtn(Activity act, String text, boolean active) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(act, 7), dp(act, 5), dp(act, 7), dp(act, 5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(act, 4);
        tv.setLayoutParams(lp);
        styleBtn(act, tv, active);
        return tv;
    }

    private static void styleBtn(Activity act, TextView tv, boolean active) {
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(act, 14));
        gd.setColor(active ? 0xFF285C73 : 0x22FFFFFF);
        gd.setStroke(dp(act, 1), active ? 0xFF7CEEFF : 0x44FFFFFF);
        tv.setBackground(gd);
        tv.setTextColor(active ? 0xFFFFFFFF : 0xFFE6E1E5);
    }

    private static void styleCardItem(Activity act, View v, boolean active) {
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(act, 16));
        gd.setColor(active ? 0x24337A99 : 0x10FFFFFF);
        gd.setStroke(dp(act, 1), active ? 0xFF7CEEFF : 0x33FFFFFF);
        v.setBackground(gd);
    }

    private static int dp(Activity act, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, act.getResources().getDisplayMetrics()));
    }
}
