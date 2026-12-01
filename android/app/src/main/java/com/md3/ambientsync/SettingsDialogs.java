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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;

/**
 * Unified Settings hub for v2.1.8:
 * - Design selector (Material Design 3 Expressive vs Liquid Glass) + Winter Snow
 * - Sync Source switcher (Camera / PC Music / OpenRGB + Nollie + BLE without scanning)
 * - Clock & Screen Editor + Gemini AI & Private DNS quick settings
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
    }

    public static void showMainSettingsDialog(final Activity act, final SettingsHost host) {
        final WorkspaceConfig ws = host.getWorkspaceConfig();
        final LinearLayout root = createContainer(act);

        LinearLayout tabRow = new LinearLayout(act);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.bottomMargin = dp(act, 10);
        root.addView(tabRow, trLp);

        final TextView tabLook = makeBtn(act, "🎨 Дизайн и Вид", true);
        final TextView tabScreens = makeBtn(act, "📱 Экраны", false);
        final TextView tabHardware = makeBtn(act, "⚙ Источник / ИИ", false);
        LinearLayout.LayoutParams tLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp1.rightMargin = dp(act, 6);
        LinearLayout.LayoutParams tLp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp2.rightMargin = dp(act, 6);
        tabRow.addView(tabLook, tLp1);
        tabRow.addView(tabScreens, tLp2);
        tabRow.addView(tabHardware, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        root.addView(body);

        final int[] activeTab = new int[]{0};
        final AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("⚙ Настройки MD3 Ambient Sync v2.1.8.5")
                .setView(wrapScroll(act, root))
                .setPositiveButton("Готово", null)
                .create();

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            styleBtn(act, tabLook, activeTab[0] == 0);
            styleBtn(act, tabScreens, activeTab[0] == 1);
            styleBtn(act, tabHardware, activeTab[0] == 2);
            body.removeAllViews();

            if (activeTab[0] == 0) {
                buildAppearanceTab(act, host, ws, body, renderRef[0]);
            } else if (activeTab[0] == 1) {
                buildScreenEditorTab(act, host, ws, body, renderRef[0]);
            } else {
                buildHardwareTab(act, host, ws, body, dialog, renderRef[0]);
            }
        };

        tabLook.setOnClickListener(v -> { activeTab[0] = 0; renderRef[0].run(); });
        tabScreens.setOnClickListener(v -> { activeTab[0] = 1; renderRef[0].run(); });
        tabHardware.setOnClickListener(v -> { activeTab[0] = 2; renderRef[0].run(); });

        renderRef[0].run();
        dialog.show();
    }

    private static void buildAppearanceTab(
            final Activity act,
            final SettingsHost host,
            final WorkspaceConfig ws,
            LinearLayout body,
            final Runnable rerender) {
        body.addView(makeSectionTitle(act, "Выбор дизайна интерфейса (v2.1.8.5 ❄)"));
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

        CheckBox chkSnow = makeCheck(act, "❄ Зимне-весёлый снегопад на фоне", ws.winterSnowEnabled);
        chkSnow.setOnCheckedChangeListener((bv, chk) -> {
            ws.winterSnowEnabled = chk;
            ws.saveSettings();
            host.onVisualSettingsChanged();
        });
        body.addView(chkSnow);

        final TextView glassLbl = makeSubText(act, "Прозрачность / блик стекла: " + ws.glassIntensityPct + "%");
        body.addView(glassLbl);
        SeekBar glassSeek = new SeekBar(act);
        glassSeek.setMax(70); // 30..100%
        glassSeek.setProgress(Math.max(0, ws.glassIntensityPct - 30));
        glassSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                ws.glassIntensityPct = 30 + p;
                glassLbl.setText("Прозрачность / блик стекла: " + ws.glassIntensityPct + "%");
                if (fromUser) {
                    ws.saveSettings();
                    host.onVisualSettingsChanged();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        body.addView(glassSeek);

        body.addView(makeSectionTitle(act, "Анимация смены цифр часов"));
        final ExpressiveViews.ClockAnimStyle[] cStyles = ExpressiveViews.ClockAnimStyle.values();
        LinearLayout rowA = new LinearLayout(act);
        rowA.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout rowB = new LinearLayout(act);
        rowB.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < cStyles.length; i++) {
            final ExpressiveViews.ClockAnimStyle s = cStyles[i];
            boolean sel = host.getClockAnimStyle() == s;
            TextView b = makeBtn(act, s.label, sel);
            b.setOnClickListener(v -> {
                host.setClockAnimStyle(s);
                rerender.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp(act, 5);
            if (i < 3) rowA.addView(b, lp);
            else rowB.addView(b, lp);
        }
        body.addView(rowA);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rbLp.topMargin = dp(act, 6);
        rbLp.bottomMargin = dp(act, 10);
        body.addView(rowB, rbLp);

        body.addView(makeSectionTitle(act, "Подложка под часы на главном экране"));
        CheckBox chkPlate = makeCheck(act, "Показывать подложку-плашку за часами", ws.clockPlateEnabled);
        chkPlate.setOnCheckedChangeListener((bv, chk) -> {
            ws.clockPlateEnabled = chk;
            ws.saveSettings();
            host.onVisualSettingsChanged();
        });
        body.addView(chkPlate);

        LinearLayout plateGrid1 = new LinearLayout(act);
        plateGrid1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout plateGrid2 = new LinearLayout(act);
        plateGrid2.setOrientation(LinearLayout.HORIZONTAL);
        WorkspaceConfig.ClockPlateStyle[] pStyles = WorkspaceConfig.ClockPlateStyle.values();
        for (int i = 0; i < pStyles.length; i++) {
            final WorkspaceConfig.ClockPlateStyle ps = pStyles[i];
            TextView b = makeBtn(act, ps.label, ws.clockPlateStyle == ps);
            b.setOnClickListener(v -> {
                ws.clockPlateStyle = ps;
                ws.clockPlateEnabled = true;
                ws.saveSettings();
                host.onVisualSettingsChanged();
                rerender.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 2 == 0) lp.rightMargin = dp(act, 6);
            if (i < 2) plateGrid1.addView(b, lp);
            else plateGrid2.addView(b, lp);
        }
        body.addView(plateGrid1);
        LinearLayout.LayoutParams pg2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pg2Lp.topMargin = dp(act, 6);
        pg2Lp.bottomMargin = dp(act, 8);
        body.addView(plateGrid2, pg2Lp);

        final TextView radiusLbl = makeSubText(act, "Скругление подложки: " + ws.clockPlateRadiusDp + "dp");
        body.addView(radiusLbl);
        SeekBar radSeek = new SeekBar(act);
        radSeek.setMax(30);
        radSeek.setProgress(Math.max(0, ws.clockPlateRadiusDp - 10));
        radSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                ws.clockPlateRadiusDp = 10 + p;
                radiusLbl.setText("Скругление подложки: " + ws.clockPlateRadiusDp + "dp");
                if (fromUser) {
                    ws.saveSettings();
                    host.onVisualSettingsChanged();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        body.addView(radSeek);

        body.addView(makeSectionTitle(act, "Анимация пролистывания рабочих столов (3 шт.)"));
        WorkspaceConfig.SwipeAnimStyle[] swStyles = WorkspaceConfig.SwipeAnimStyle.values();
        LinearLayout swRow = new LinearLayout(act);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < swStyles.length; i++) {
            final WorkspaceConfig.SwipeAnimStyle sa = swStyles[i];
            TextView b = makeBtn(act, sa.label, ws.swipeAnimStyle == sa);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < swStyles.length - 1) lp.rightMargin = dp(act, 5);
            b.setOnClickListener(v -> {
                ws.swipeAnimStyle = sa;
                ws.saveSettings();
                host.onVisualSettingsChanged();
                rerender.run();
            });
            swRow.addView(b, lp);
        }
        body.addView(swRow);
    }

    private static void buildScreenEditorTab(
            final Activity act,
            final SettingsHost host,
            final WorkspaceConfig ws,
            LinearLayout body,
            final Runnable rerender) {
        body.addView(makeSubText(act,
                "Настраивайте порядок и содержимое экранов (код-экраны можно также создавать и пушить прямо с ПК!)."));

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

            TextView tvTitle = new TextView(act);
            tvTitle.setText(page.icon + " " + (idx + 1) + ". " + page.title
                    + (page.enabled ? "" : " (скрыт)"));
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvTitle.setTextColor(0xFFFFFFFF);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            top.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView upBtn = makeSmallBtn(act, "▲", false);
            TextView dnBtn = makeSmallBtn(act, "▼", false);
            TextView edBtn = makeSmallBtn(act, "✏", false);
            top.addView(upBtn);
            top.addView(dnBtn);
            top.addView(edBtn);

            upBtn.setOnClickListener(v -> {
                ws.movePage(idx, -1);
                host.onWorkspacesChanged();
                rerender.run();
            });
            dnBtn.setOnClickListener(v -> {
                ws.movePage(idx, 1);
                host.onWorkspacesChanged();
                rerender.run();
            });
            edBtn.setOnClickListener(v -> showEditPageDialog(act, host, ws, page, rerender));

            if (!page.locked) {
                TextView visBtn = makeSmallBtn(act, page.enabled ? "👁" : "🚫", page.enabled);
                visBtn.setOnClickListener(v -> {
                    page.enabled = !page.enabled;
                    ws.savePages();
                    host.onWorkspacesChanged();
                    rerender.run();
                });
                top.addView(visBtn);

                TextView delBtn = makeSmallBtn(act, "✕", false);
                delBtn.setOnClickListener(v -> {
                    ws.removePage(idx);
                    host.onWorkspacesChanged();
                    rerender.run();
                });
                top.addView(delBtn);
            }

            String desc = page.type.defaultTitle
                    + (page.type == WorkspaceConfig.ScreenType.WEATHER
                            ? " • Город: " + host.getWeatherController().getCityName()
                            : (page.noteText.isEmpty() ? "" : " • " + page.noteText));
            card.addView(makeSubText(act, desc));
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

        TextView btnReset = makeBtn(act, "↺ Сбросить", false);
        btnReset.setOnClickListener(v -> {
            ws.resetDefaults();
            host.onWorkspacesChanged();
            rerender.run();
        });
        bottomRow.addView(btnReset, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private static void buildHardwareTab(
            final Activity act,
            final SettingsHost host,
            final WorkspaceConfig ws,
            LinearLayout body,
            final AlertDialog parentDialog,
            final Runnable rerender) {
        body.addView(makeSectionTitle(act, "Источник синхронизации подсветки (или откл. скана):"));
        WorkspaceConfig.SyncSourceMode[] sModes = WorkspaceConfig.SyncSourceMode.values();
        for (final WorkspaceConfig.SyncSourceMode sm : sModes) {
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

        body.addView(makeSectionTitle(act, "Gemini AI (модели API) & Частный DNS (xbox-dns.ru)"));
        LinearLayout aiRow = new LinearLayout(act);
        aiRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView bVoice = makeBtn(act, "🎙 Gemini & Модели", true);
        TextView bDns = makeBtn(act, "🌐 Частный DNS", true);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        l1.rightMargin = dp(act, 6);
        aiRow.addView(bVoice, l1);
        aiRow.addView(bDns, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(aiRow);

        bVoice.setOnClickListener(v -> { parentDialog.dismiss(); host.openVoiceSettings(); });
        bDns.setOnClickListener(v -> { parentDialog.dismiss(); host.openDnsSettings(); });

        body.addView(makeSectionTitle(act, "Питание и камера"));
        LinearLayout row1 = new LinearLayout(act);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        SystemPowerManager.PowerMode[] modes = SystemPowerManager.PowerMode.values();
        for (int i = 0; i < modes.length; i++) {
            final SystemPowerManager.PowerMode pm = modes[i];
            TextView b = makeBtn(act, pm.shortLabel, host.getPowerMode() == pm);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < modes.length - 1) lp.rightMargin = dp(act, 4);
            b.setOnClickListener(v -> {
                host.setPowerMode(pm);
                rerender.run();
            });
            row1.addView(b, lp);
        }
        body.addView(row1);

        LinearLayout row2 = new LinearLayout(act);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dp(act, 8);
        body.addView(row2, r2Lp);

        TextView bCam = makeBtn(act, host.isFrontCamera() ? "Кам: Фронт" : "Кам: Тыл", false);
        TextView bWb = makeBtn(act, host.isFixedWb() ? "ББ: Фикс" : "ББ: Авто", host.isFixedWb());
        TextView bZone = makeBtn(act, host.isFullFrameZone() ? "Зона: Вся" : "Зона: Центр", host.isFullFrameZone());
        TextView bLed = makeBtn(act, host.isRootLed() ? "LED: Root" : "LED: Ув", host.isRootLed());
        addRow4(act, row2, bCam, bWb, bZone, bLed);

        bCam.setOnClickListener(v -> { host.toggleCameraLens(); rerender.run(); });
        bWb.setOnClickListener(v -> { host.toggleWb(); rerender.run(); });
        bZone.setOnClickListener(v -> { host.toggleZone(); rerender.run(); });
        bLed.setOnClickListener(v -> { host.toggleRootLed(); rerender.run(); });

        body.addView(makeSectionTitle(act, "Доп. параметры экрана и комфорта"));
        CheckBox chkBoot = makeCheck(act, "Автозапуск при старте телефона + очистка фона", host.isBootAutostart());
        chkBoot.setOnCheckedChangeListener((bv, c) -> host.setBootAutostart(c));
        body.addView(chkBoot);

        CheckBox chkKiosk = makeCheck(act, "🛡 Киоск-изоляция (скрыть SystemUI, блок. экран и мусор до Выхода)", host.isKioskIsolation());
        chkKiosk.setOnCheckedChangeListener((bv, c) -> host.setKioskIsolation(c));
        body.addView(chkKiosk);

        CheckBox chkBurn = makeCheck(act, "Защита AMOLED (плавный микро-сдвиг пикселей)", ws.burnInShiftEnabled);
        chkBurn.setOnCheckedChangeListener((bv, c) -> {
            ws.burnInShiftEnabled = c;
            ws.saveSettings();
        });
        body.addView(chkBurn);

        CheckBox chkAutoDrawer = makeCheck(act, "Автосворачивать выдвижные кнопки через 15с", ws.autoCollapseDrawer);
        chkAutoDrawer.setOnCheckedChangeListener((bv, c) -> {
            ws.autoCollapseDrawer = c;
            ws.saveSettings();
        });
        body.addView(chkAutoDrawer);

        CheckBox chkTheater = makeCheck(act, "Приглушать рамки карточек (фокус на цифрах)", ws.theaterDimClockOnly);
        chkTheater.setOnCheckedChangeListener((bv, c) -> {
            ws.theaterDimClockOnly = c;
            ws.saveSettings();
            host.onVisualSettingsChanged();
        });
        body.addView(chkTheater);

        body.addView(makeSectionTitle(act, "Быстрый доступ к модулям"));
        LinearLayout qRow = new LinearLayout(act);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView bBle = makeBtn(act, "📡 Лента BLE", false);
        TextView bPc = makeBtn(act, "🖥 ПК IP", false);
        TextView bNight = makeBtn(act, "🌙 Ночь", false);
        TextView bClean = makeBtn(act, "🧹 ОЗУ", false);
        addRow4(act, qRow, bBle, bPc, bNight, bClean);
        body.addView(qRow);

        bBle.setOnClickListener(v -> { parentDialog.dismiss(); host.openBlePicker(); });
        bPc.setOnClickListener(v -> { parentDialog.dismiss(); host.openPcIp(); });
        bNight.setOnClickListener(v -> { parentDialog.dismiss(); host.openNightMode(); });
        bClean.setOnClickListener(v -> host.runCleanup());

        if (host.isPcResumeHold()) {
            TextView bPcOn = makeBtn(act, "▶ Компьютер снова включен (возобновить скан)", true);
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pLp.topMargin = dp(act, 8);
            bPcOn.setOnClickListener(v -> {
                host.triggerPcResumed();
                rerender.run();
            });
            body.addView(bPcOn, pLp);
        }
    }

    private static void showEditPageDialog(
            final Activity act,
            final SettingsHost host,
            final WorkspaceConfig ws,
            final WorkspaceConfig.WorkspacePage page,
            final Runnable rerender) {
        LinearLayout box = createContainer(act);

        final EditText etTitle = new EditText(act);
        etTitle.setHint("Название экрана");
        etTitle.setTextColor(0xFFFFFFFF);
        etTitle.setHintTextColor(0x88CAC4D0);
        etTitle.setText(page.title);
        box.addView(etTitle);

        final EditText etNote = new EditText(act);
        etNote.setHint("Подпись / заметка на экране");
        etNote.setTextColor(0xFFFFFFFF);
        etNote.setHintTextColor(0x88CAC4D0);
        etNote.setText(page.noteText);
        box.addView(etNote);

        final EditText etCode = new EditText(act);
        if (page.type == WorkspaceConfig.ScreenType.CODE_WIDGET) {
            etCode.setHint("HTML / CSS / JS код");
            etCode.setTextColor(0xFFFFFFFF);
            etCode.setText(page.htmlCode);
            box.addView(etCode);
        }

        final String[] chosenIcon = new String[]{page.icon};
        LinearLayout iconRow = new LinearLayout(act);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] icons = new String[]{"🕒", "🌤", "🎙", "🎛", "⚡", "❄", "🎵", "🧩"};
        final TextView[] iconBtns = new TextView[icons.length];
        for (int i = 0; i < icons.length; i++) {
            final String ic = icons[i];
            TextView ib = makeSmallBtn(act, ic, ic.equals(chosenIcon[0]));
            iconBtns[i] = ib;
            ib.setOnClickListener(v -> {
                chosenIcon[0] = ic;
                for (int k = 0; k < icons.length; k++) {
                    styleBtn(act, iconBtns[k], icons[k].equals(ic));
                }
            });
            iconRow.addView(ib, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        box.addView(iconRow);

        final CheckBox chkMiniClock = new CheckBox(act);
        chkMiniClock.setText("Показывать мини-часы на экране");
        chkMiniClock.setChecked(page.showMiniClock);
        box.addView(chkMiniClock);

        final CheckBox chkPalette = new CheckBox(act);
        chkPalette.setText("Показывать быструю палитру цветов света");
        chkPalette.setChecked(page.showQuickPalette);
        box.addView(chkPalette);

        if (page.type == WorkspaceConfig.ScreenType.WEATHER) {
            TextView bCity = makeBtn(act, "📍 Выбрать город: " + host.getWeatherController().getCityName(), true);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.topMargin = dp(act, 8);
            bCity.setOnClickListener(v -> showCityPickerDialog(act, host.getWeatherController(), () -> {
                host.onWeatherCityPicked();
                bCity.setText("📍 Выбрать город: " + host.getWeatherController().getCityName());
                rerender.run();
            }));
            box.addView(bCity, cLp);
        }

        new AlertDialog.Builder(act)
                .setTitle("Редактировать экран")
                .setView(wrapScroll(act, box))
                .setPositiveButton("Сохранить", (d, w) -> {
                    String t = etTitle.getText().toString().trim();
                    if (!t.isEmpty()) page.title = t;
                    page.noteText = etNote.getText().toString().trim();
                    if (page.type == WorkspaceConfig.ScreenType.CODE_WIDGET) {
                        page.htmlCode = etCode.getText().toString();
                    }
                    page.icon = chosenIcon[0];
                    page.showMiniClock = chkMiniClock.isChecked();
                    page.showQuickPalette = chkPalette.isChecked();
                    ws.savePages();
                    host.onWorkspacesChanged();
                    rerender.run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private static void showAddPageDialog(
            final Activity act,
            final SettingsHost host,
            final WorkspaceConfig ws,
            final Runnable rerender) {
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

        box.addView(makeSubText(act, "Тип нового экрана:"));
        final TextView[] typeBtns = new TextView[types.length];
        for (int i = 0; i < types.length; i++) {
            final int k = i;
            TextView b = makeBtn(act, types[i].defaultIcon + " " + types[i].defaultTitle, i == 0);
            typeBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(act, 5);
            b.setOnClickListener(v -> {
                picked[0] = k;
                for (int j = 0; j < types.length; j++) {
                    styleBtn(act, typeBtns[j], j == k);
                }
            });
            box.addView(b, lp);
        }

        final EditText etTitle = new EditText(act);
        etTitle.setHint("Название (необязательно)");
        box.addView(etTitle);

        final EditText etNote = new EditText(act);
        etNote.setHint("Заметка / описание для экрана");
        box.addView(etNote);

        final CheckBox chkClock = new CheckBox(act);
        chkClock.setText("Мини-часы сверху на карточке");
        chkClock.setChecked(true);
        box.addView(chkClock);

        final CheckBox chkPal = new CheckBox(act);
        chkPal.setText("Кнопки быстрого цвета подсветки");
        chkPal.setChecked(true);
        box.addView(chkPal);

        new AlertDialog.Builder(act)
                .setTitle("Новый экран рабочего стола")
                .setView(wrapScroll(act, box))
                .setPositiveButton("Добавить", (d, w) -> {
                    ws.addCustomPage(
                            types[picked[0]],
                            etTitle.getText().toString(),
                            etNote.getText().toString(),
                            chkClock.isChecked(),
                            chkPal.isChecked());
                    host.onWorkspacesChanged();
                    rerender.run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    public static void showCityPickerDialog(
            final Activity act,
            final WeatherController weather,
            final Runnable onSelected) {
        LinearLayout root = createContainer(act);

        LinearLayout searchRow = new LinearLayout(act);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(searchRow);

        final EditText etSearch = new EditText(act);
        etSearch.setHint("Введите город или посёлок (напр. Казань)");
        etSearch.setTextColor(0xFFFFFFFF);
        etSearch.setHintTextColor(0x88CAC4D0);
        etSearch.setInputType(InputType.TYPE_CLASS_TEXT);
        etSearch.setSingleLine(true);
        searchRow.addView(etSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnSearch = makeBtn(act, "🔍 Найти", true);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.leftMargin = dp(act, 6);
        searchRow.addView(btnSearch, sbLp);

        final TextView statusTxt = makeSubText(act, "Текущий город: " + weather.getCityName());
        statusTxt.setPadding(0, dp(act, 6), 0, dp(act, 6));
        root.addView(statusTxt);

        final LinearLayout listContainer = new LinearLayout(act);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        final AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("Выбор населённого пункта")
                .setView(wrapScroll(act, root))
                .setNegativeButton("Закрыть", null)
                .create();

        final Runnable[] doSearch = new Runnable[1];
        doSearch[0] = () -> {
            String q = etSearch.getText().toString().trim();
            statusTxt.setText(q.isEmpty() ? "Популярные города (или введите запрос):" : "Поиск «" + q + "»...");
            weather.searchCitiesAsync(q, (results, err) -> {
                if (!dialog.isShowing()) return;
                listContainer.removeAllViews();
                if (results.isEmpty()) {
                    listContainer.addView(makeSubText(act, err == null
                            ? "Ничего не найдено. Проверьте написание."
                            : "Офлайн поиск: " + err));
                    return;
                }
                statusTxt.setText("Найдено: " + results.size() + " (нажмите для выбора)");
                for (final WeatherController.CityOption opt : results) {
                    boolean isCur = opt.name.equalsIgnoreCase(weather.getCityName());
                    TextView row = makeBtn(act,
                            (isCur ? "✓ " : "📍 ") + opt.name
                                    + (opt.region.isEmpty() ? "" : " • " + opt.region),
                            isCur);
                    row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rLp.bottomMargin = dp(act, 6);
                    row.setOnClickListener(v -> {
                        weather.selectCity(opt, (data, e2) -> onSelected.run());
                        onSelected.run();
                        dialog.dismiss();
                    });
                    listContainer.addView(row, rLp);
                }
            });
        };

        btnSearch.setOnClickListener(v -> doSearch[0].run());
        dialog.show();
        doSearch[0].run();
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

    private static CheckBox makeCheck(Activity act, String txt, boolean checked) {
        CheckBox cb = new CheckBox(act);
        cb.setText(txt);
        cb.setChecked(checked);
        cb.setTextColor(0xFFE6E1E5);
        return cb;
    }

    private static TextView makeSectionTitle(Activity act, String txt) {
        TextView tv = new TextView(act);
        tv.setText(txt);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setTextColor(0xFF7CEEFF);
        tv.setPadding(0, dp(act, 8), 0, dp(act, 5));
        return tv;
    }

    private static TextView makeSubText(Activity act, String txt) {
        TextView tv = new TextView(act);
        tv.setText(txt);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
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
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(act, 8), dp(act, 5), dp(act, 8), dp(act, 5));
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
