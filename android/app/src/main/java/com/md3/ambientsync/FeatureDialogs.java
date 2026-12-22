package com.md3.ambientsync;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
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

import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Interactive MD3-styled dialogs for user-controlled settings:
 * - Brightness control (manual slider + presets + profile auto)
 * - Bluetooth LED controller scanner & device picker
 * - Alarms manager (add/edit/toggle/delete + test chime)
 * - Timers manager (quick presets + custom HH:MM:SS + live countdown)
 * - Night Mode manager (2 custom time schedules + auto light sensor + night brightness & mute)
 */
public final class FeatureDialogs {
    private FeatureDialogs() {}

    public interface BrightnessHost {
        boolean isCustomBrightnessEnabled();
        float getCustomBrightness();
        float getProfileDefaultBrightness();
        boolean isNightModeActive();
        void onBrightnessUpdated(boolean customEnabled, float customBrightness);
    }

    public interface NightHost {
        void onNightConfigChanged();
    }

    public interface AlarmHost {
        void onAlarmsChanged();
        void onTestRing();
    }

    public interface TimerHost {
        void onTimersChanged();
    }

    public static void showBrightnessDialog(final Activity act, final BrightnessHost host) {
        final float initialCustom = host.isCustomBrightnessEnabled()
                ? host.getCustomBrightness()
                : Math.max(0.05f, host.getProfileDefaultBrightness() < 0f ? 0.72f : host.getProfileDefaultBrightness());
        final int[] curPct = new int[]{Math.max(3, Math.min(100, Math.round(initialCustom * 100f)))};
        final boolean[] customOn = new boolean[]{host.isCustomBrightnessEnabled()};

        LinearLayout root = createDialogContainer(act);

        if (host.isNightModeActive()) {
            TextView note = makeSubText(act, "Сейчас активен Ночной режим. Дневная яркость сохранится и применится при выходе из ночного режима.");
            note.setTextColor(0xFFFFB74D);
            root.addView(note);
        }

        final CheckBox chkCustom = new CheckBox(act);
        int profPct = host.getProfileDefaultBrightness() < 0f ? 100 : Math.round(host.getProfileDefaultBrightness() * 100f);
        chkCustom.setText("Своя яркость (иначе по профилю: " + profPct + "%)");
        chkCustom.setChecked(customOn[0]);
        root.addView(chkCustom);

        final TextView pctLabel = new TextView(act);
        pctLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        pctLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        pctLabel.setPadding(0, dp(act, 8), 0, dp(act, 6));
        pctLabel.setText("Яркость: " + curPct[0] + "%");
        root.addView(pctLabel);

        final SeekBar seek = new SeekBar(act);
        seek.setMax(97); // 3% .. 100%
        seek.setProgress(Math.max(0, curPct[0] - 3));
        root.addView(seek);

        LinearLayout presets = new LinearLayout(act);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(act, 10);
        root.addView(presets, prLp);

        int[] presetVals = new int[]{15, 40, 72, 100};
        for (int i = 0; i < presetVals.length; i++) {
            final int p = presetVals[i];
            TextView btn = makeDialogBtn(act, p + "%", false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < presetVals.length - 1) lp.rightMargin = dp(act, 6);
            btn.setOnClickListener(v -> {
                customOn[0] = true;
                chkCustom.setChecked(true);
                curPct[0] = p;
                seek.setProgress(Math.max(0, p - 3));
                pctLabel.setText("Яркость: " + p + "%");
                host.onBrightnessUpdated(true, p / 100f);
            });
            presets.addView(btn, lp);
        }

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                curPct[0] = progress + 3;
                pctLabel.setText("Яркость: " + curPct[0] + "%");
                if (fromUser) {
                    customOn[0] = true;
                    chkCustom.setChecked(true);
                    host.onBrightnessUpdated(true, curPct[0] / 100f);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        chkCustom.setOnCheckedChangeListener((buttonView, isChecked) -> {
            customOn[0] = isChecked;
            host.onBrightnessUpdated(customOn[0], curPct[0] / 100f);
        });

        new AlertDialog.Builder(act)
                .setTitle("Яркость экрана")
                .setView(wrapScroll(act, root))
                .setNeutralButton("По профилю", (d, w) -> host.onBrightnessUpdated(false, curPct[0] / 100f))
                .setPositiveButton("Готово", (d, w) -> host.onBrightnessUpdated(customOn[0], curPct[0] / 100f))
                .show();
    }

    public static void showBluetoothPickerDialog(final Activity act, final BleStripController ble) {
        final Handler uiHandler = new Handler(Looper.getMainLooper());
        LinearLayout root = createDialogContainer(act);

        final TextView configuredTitle = makeSubText(act,
                "Настроенные BLE-устройства (до " + BleStripController.MAX_CONFIGURED_DEVICES + ", синхронизация в несколько подходов по приоритету):");
        configuredTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        configuredTitle.setTextColor(0xFF7CEEFF);
        configuredTitle.setPadding(0, 0, 0, dp(act, 6));
        root.addView(configuredTitle);

        final LinearLayout configuredContainer = new LinearLayout(act);
        configuredContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(configuredContainer);

        final TextView scanStatus = makeSubText(act, "Сканирование Bluetooth LE устройств...");
        scanStatus.setPadding(0, dp(act, 10), 0, dp(act, 6));
        root.addView(scanStatus);

        final LinearLayout listContainer = new LinearLayout(act);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        final AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("Bluetooth LE подсветка (до 6 шт.)")
                .setView(wrapScroll(act, root))
                .setNeutralButton("Сброс (MELK-OA10)", (d, w) -> ble.resetToDefaultAutoSearch())
                .setNegativeButton("Закрыть", null)
                .create();

        final Runnable[] renderConfiguredRef = new Runnable[1];
        renderConfiguredRef[0] = () -> {
            configuredContainer.removeAllViews();
            List<BleStripController.ConfiguredBleDevice> saved = ble.getConfiguredDevices();
            configuredTitle.setText("Настроенные BLE (" + saved.size() + "/" + BleStripController.MAX_CONFIGURED_DEVICES + ") — очередь приоритета:");
            if (saved.isEmpty()) {
                configuredContainer.addView(makeSubText(act, "Список пуст (автопоиск MELK-OA10). Добавьте до 6 устройств ниже."));
                return;
            }
            for (int i = 0; i < saved.size(); i++) {
                final BleStripController.ConfiguredBleDevice cfg = saved.get(i);
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(act, 8), dp(act, 7), dp(act, 8), dp(act, 7));
                styleDialogItem(act, card, cfg.enabled);

                LinearLayout info = new LinearLayout(act);
                info.setOrientation(LinearLayout.VERTICAL);
                String stateTxt = cfg.ready ? "Готово" : (cfg.connected ? "Подкл." : (cfg.enabled ? "Ожидание" : "Выкл"));
                TextView tvT = new TextView(act);
                tvT.setText("#" + (cfg.priority + 1) + "  " + (cfg.name.isEmpty() ? cfg.mac : cfg.name));
                tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tvT.setTextColor(0xFFFFFFFF);
                info.addView(tvT);
                info.addView(makeSubText(act, cfg.mac + " • " + stateTxt));
                card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnUp = makeDialogBtn(act, "Выше", false);
                TextView btnDn = makeDialogBtn(act, "Ниже", false);
                TextView btnOn = makeDialogBtn(act, cfg.enabled ? "ВКЛ" : "ВЫКЛ", cfg.enabled);
                TextView btnDel = makeDialogBtn(act, "X", false);

                btnUp.setPadding(dp(act, 7), dp(act, 5), dp(act, 7), dp(act, 5));
                btnDn.setPadding(dp(act, 7), dp(act, 5), dp(act, 7), dp(act, 5));
                btnOn.setPadding(dp(act, 7), dp(act, 5), dp(act, 7), dp(act, 5));
                btnDel.setPadding(dp(act, 7), dp(act, 5), dp(act, 7), dp(act, 5));

                LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                gp.leftMargin = dp(act, 4);
                card.addView(btnUp, gp);
                card.addView(btnDn, gp);
                card.addView(btnOn, gp);
                card.addView(btnDel, gp);

                btnUp.setOnClickListener(v -> { ble.moveDevicePriority(cfg.mac, -1); renderConfiguredRef[0].run(); });
                btnDn.setOnClickListener(v -> { ble.moveDevicePriority(cfg.mac, 1); renderConfiguredRef[0].run(); });
                btnOn.setOnClickListener(v -> { ble.setDeviceEnabled(cfg.mac, !cfg.enabled); renderConfiguredRef[0].run(); });
                btnDel.setOnClickListener(v -> { ble.removeDevice(cfg.mac); renderConfiguredRef[0].run(); });

                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cLp.bottomMargin = dp(act, 5);
                configuredContainer.addView(card, cLp);
            }
        };

        final Runnable rescanAction = () -> ble.startDevicePickerScan((devices, scanningNow) -> uiHandler.post(() -> {
            if (!dialog.isShowing()) return;
            renderConfiguredRef[0].run();
            scanStatus.setText(scanningNow
                    ? "Поиск рядом... найдено: " + devices.size()
                    : "Найдено рядом: " + devices.size() + " (нажмите для добавления)");
            listContainer.removeAllViews();

            if (devices.isEmpty()) {
                listContainer.addView(makeSubText(act, "Устройства пока не видны. Включите Bluetooth и питание контроллера."));
                return;
            }

            for (final BleStripController.BleDeviceCandidate dev : devices) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
                styleDialogItem(act, row, dev.selected);

                LinearLayout textCol = new LinearLayout(act);
                textCol.setOrientation(LinearLayout.VERTICAL);
                String title = dev.name.isEmpty() ? "(Безымянное BLE устройство)" : dev.name;
                TextView tvName = new TextView(act);
                tvName.setText((dev.selected ? "[OK] " : "") + title + (dev.connected ? " • подключено" : ""));
                tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                tvName.setTypeface(Typeface.create("sans-serif-medium", dev.selected ? Typeface.BOLD : Typeface.NORMAL));
                textCol.addView(tvName);

                textCol.addView(makeSubText(act, dev.mac + " • сигнал " + dev.rssi + " дБм"));
                row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnPick = makeDialogBtn(act, dev.selected ? "Добавлено" : "+ Добавить", dev.selected);
                row.addView(btnPick);

                View.OnClickListener pickClick = v -> {
                    String chosenName = dev.name.isEmpty() ? dev.mac : dev.name;
                    if (ble.addOrEnableDevice(dev.mac, chosenName)) {
                        renderConfiguredRef[0].run();
                    } else {
                        scanStatus.setText("Достигнут лимит 6 устройств — удалите ненужное выше");
                    }
                };
                row.setOnClickListener(pickClick);
                btnPick.setOnClickListener(pickClick);

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(act, 6);
                listContainer.addView(row, rLp);
            }
        }));

        TextView btnRescan = makeDialogBtn(act, "Обновить поиск BLE", false);
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bsLp.bottomMargin = dp(act, 10);
        btnRescan.setOnClickListener(v -> rescanAction.run());
        root.addView(btnRescan, 3, bsLp);

        renderConfiguredRef[0].run();
        dialog.setOnDismissListener(d -> ble.stopDevicePickerScan());
        dialog.show();
        rescanAction.run();
    }

    public static void showAlarmsDialog(final Activity act, final AlarmTimerManager mgr, final AlarmHost host) {
        LinearLayout root = createDialogContainer(act);

        LinearLayout topActions = new LinearLayout(act);
        topActions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams taLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        taLp.bottomMargin = dp(act, 10);
        root.addView(topActions, taLp);

        TextView btnAdd = makeDialogBtn(act, "+ Добавить будильник", true);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        addLp.rightMargin = dp(act, 8);
        topActions.addView(btnAdd, addLp);

        TextView btnTest = makeDialogBtn(act, "Тест звонка", false);
        topActions.addView(btnTest);

        final LinearLayout listContainer = new LinearLayout(act);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        final AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("Будильники")
                .setView(wrapScroll(act, root))
                .setPositiveButton("Закрыть", null)
                .create();

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            listContainer.removeAllViews();
            List<AlarmTimerManager.AlarmItem> items = mgr.getAlarms();
            if (items.isEmpty()) {
                TextView empty = makeSubText(act, "Будильников пока нет. Нажмите «+ Добавить будильник».");
                empty.setPadding(0, dp(act, 8), 0, dp(act, 8));
                listContainer.addView(empty);
                return;
            }
            for (final AlarmTimerManager.AlarmItem a : items) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
                styleDialogItem(act, row, a.enabled);

                LinearLayout infoCol = new LinearLayout(act);
                infoCol.setOrientation(LinearLayout.VERTICAL);

                TextView tvTime = new TextView(act);
                tvTime.setText(a.formatTime());
                tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
                tvTime.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
                infoCol.addView(tvTime);

                String meta = a.label + " • " + (a.repeatDaily ? "Каждый день" : "Один раз");
                infoCol.addView(makeSubText(act, meta));
                infoCol.setOnClickListener(v -> showAlarmEditorDialog(act, mgr, a, () -> {
                    renderRef[0].run();
                    host.onAlarmsChanged();
                }));

                row.addView(infoCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnToggle = makeDialogBtn(act, a.enabled ? "ВКЛ" : "ВЫКЛ", a.enabled);
                LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                btLp.rightMargin = dp(act, 6);
                btnToggle.setOnClickListener(v -> {
                    mgr.toggleAlarm(a.id, !a.enabled);
                    renderRef[0].run();
                    host.onAlarmsChanged();
                });
                row.addView(btnToggle, btLp);

                TextView btnDel = makeDialogBtn(act, "X", false);
                btnDel.setOnClickListener(v -> {
                    mgr.deleteAlarm(a.id);
                    renderRef[0].run();
                    host.onAlarmsChanged();
                });
                row.addView(btnDel);

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(act, 6);
                listContainer.addView(row, rLp);
            }
        };

        btnAdd.setOnClickListener(v -> showAlarmEditorDialog(act, mgr, null, () -> {
            renderRef[0].run();
            host.onAlarmsChanged();
        }));
        btnTest.setOnClickListener(v -> {
            dialog.dismiss();
            host.onTestRing();
        });

        renderRef[0].run();
        dialog.show();
    }

    private static void showAlarmEditorDialog(
            final Activity act,
            final AlarmTimerManager mgr,
            final AlarmTimerManager.AlarmItem existing,
            final Runnable onSaved) {
        Calendar cal = Calendar.getInstance();
        final int[] chosenHour = new int[]{existing != null ? existing.hour : (cal.get(Calendar.HOUR_OF_DAY) + 1) % 24};
        final int[] chosenMin = new int[]{existing != null ? existing.minute : 0};

        LinearLayout root = createDialogContainer(act);

        final TextView timeBtn = makeDialogBtn(act,
                String.format(Locale.US, "Время: %02d:%02d  (изменить)", chosenHour[0], chosenMin[0]), true);
        timeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        timeBtn.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
        timeBtn.setOnClickListener(v -> new TimePickerDialog(act, (tp, h, m) -> {
            chosenHour[0] = h;
            chosenMin[0] = m;
            timeBtn.setText(String.format(Locale.US, "Время: %02d:%02d  (изменить)", h, m));
        }, chosenHour[0], chosenMin[0], true).show());
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.bottomMargin = dp(act, 10);
        root.addView(timeBtn, tbLp);

        final EditText etLabel = new EditText(act);
        etLabel.setHint("Название (например: Подъём)");
        etLabel.setText(existing != null ? existing.label : "");
        root.addView(etLabel);

        final CheckBox chkRepeat = new CheckBox(act);
        chkRepeat.setText("Повторять каждый день");
        chkRepeat.setChecked(existing == null || existing.repeatDaily);
        root.addView(chkRepeat);

        new AlertDialog.Builder(act)
                .setTitle(existing == null ? "Новый будильник" : "Редактировать будильник")
                .setView(wrapScroll(act, root))
                .setPositiveButton("Сохранить", (d, w) -> {
                    mgr.addOrUpdateAlarm(existing != null ? existing.id : -1L,
                            chosenHour[0], chosenMin[0], chkRepeat.isChecked(), etLabel.getText().toString());
                    onSaved.run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    public static void showTimersDialog(final Activity act, final AlarmTimerManager mgr, final TimerHost host) {
        final Handler uiHandler = new Handler(Looper.getMainLooper());
        LinearLayout root = createDialogContainer(act);

        TextView presetHint = makeSubText(act, "Быстрый старт таймера:");
        root.addView(presetHint);

        LinearLayout presetRow = new LinearLayout(act);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(act, 6);
        prLp.bottomMargin = dp(act, 10);
        root.addView(presetRow, prLp);

        final LinearLayout listContainer = new LinearLayout(act);
        listContainer.setOrientation(LinearLayout.VERTICAL);

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            listContainer.removeAllViews();
            List<AlarmTimerManager.TimerItem> items = mgr.getTimers();
            if (items.isEmpty()) {
                TextView empty = makeSubText(act, "Активных таймеров нет. Выберите пресет или введите время выше.");
                empty.setPadding(0, dp(act, 6), 0, dp(act, 6));
                listContainer.addView(empty);
                return;
            }
            for (final AlarmTimerManager.TimerItem t : items) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
                styleDialogItem(act, row, t.running);

                LinearLayout col = new LinearLayout(act);
                col.setOrientation(LinearLayout.VERTICAL);

                TextView tvRem = new TextView(act);
                tvRem.setText(t.formatRemaining());
                tvRem.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
                tvRem.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                col.addView(tvRem);
                col.addView(makeSubText(act, t.label + (t.running ? " • идёт" : " • пауза")));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnRun = makeDialogBtn(act, t.running ? "Пауза" : "Старт", t.running);
                LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                b1Lp.rightMargin = dp(act, 5);
                btnRun.setOnClickListener(v -> {
                    mgr.toggleTimerPause(t.id);
                    renderRef[0].run();
                    host.onTimersChanged();
                });
                row.addView(btnRun, b1Lp);

                TextView btnRst = makeDialogBtn(act, "↺", false);
                LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                b2Lp.rightMargin = dp(act, 5);
                btnRst.setOnClickListener(v -> {
                    mgr.resetTimer(t.id);
                    renderRef[0].run();
                    host.onTimersChanged();
                });
                row.addView(btnRst, b2Lp);

                TextView btnDel = makeDialogBtn(act, "X", false);
                btnDel.setOnClickListener(v -> {
                    mgr.deleteTimer(t.id);
                    renderRef[0].run();
                    host.onTimersChanged();
                });
                row.addView(btnDel);

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(act, 6);
                listContainer.addView(row, rLp);
            }
        };

        int[] quickMins = new int[]{1, 3, 5, 10, 15, 30};
        for (int i = 0; i < quickMins.length; i++) {
            final int mins = quickMins[i];
            TextView qBtn = makeDialogBtn(act, mins + "м", false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < quickMins.length - 1) lp.rightMargin = dp(act, 5);
            qBtn.setOnClickListener(v -> {
                mgr.startNewTimer(mins * 60_000L, "Таймер " + mins + " мин");
                renderRef[0].run();
                host.onTimersChanged();
            });
            presetRow.addView(qBtn, lp);
        }

        LinearLayout labelsRow = new LinearLayout(act);
        labelsRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] hmsTitles = new String[]{"Часы", "Мин", "Сек", ""};
        float[] hmsWeights = new float[]{1f, 1f, 1f, 0.85f};
        for (int i = 0; i < 4; i++) {
            TextView lbl = makeSubText(act, hmsTitles[i]);
            lbl.setGravity(Gravity.CENTER);
            labelsRow.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, hmsWeights[i]));
        }
        root.addView(labelsRow);

        // Custom H:M:S row
        LinearLayout customRow = new LinearLayout(act);
        customRow.setOrientation(LinearLayout.HORIZONTAL);
        customRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.bottomMargin = dp(act, 10);
        root.addView(customRow, crLp);

        final EditText etH = makeNumInput(act, "Ч", "0");
        final EditText etM = makeNumInput(act, "Мин", "7");
        final EditText etS = makeNumInput(act, "Сек", "0");
        customRow.addView(etH, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        customRow.addView(etM, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        customRow.addView(etS, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnCustomStart = makeDialogBtn(act, "Старт", true);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.leftMargin = dp(act, 8);
        btnCustomStart.setOnClickListener(v -> {
            int h = parseIntSafe(etH.getText().toString());
            int m = parseIntSafe(etM.getText().toString());
            int s = parseIntSafe(etS.getText().toString());
            long ms = ((h * 3600L) + (m * 60L) + s) * 1000L;
            if (ms <= 0L) ms = 60_000L;
            mgr.startNewTimer(ms, AlarmTimerManager.formatShortDuration(ms));
            renderRef[0].run();
            host.onTimersChanged();
        });
        customRow.addView(btnCustomStart, csLp);

        root.addView(listContainer);

        final AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("Таймеры")
                .setView(wrapScroll(act, root))
                .setPositiveButton("Свернуть", null)
                .create();

        final Runnable ticker = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing()) return;
                renderRef[0].run();
                uiHandler.postDelayed(this, 1000L);
            }
        };
        dialog.setOnDismissListener(d -> uiHandler.removeCallbacks(ticker));
        dialog.show();
        uiHandler.post(ticker);
    }

    public static void showNightModeDialog(final Activity act, final NightModeController night, final NightHost host) {
        final Handler uiHandler = new Handler(Looper.getMainLooper());
        LinearLayout root = createDialogContainer(act);

        // 1. Mode selector row: Auto / Force Night / Force Day
        TextView lblMode = makeSubText(act, "Управление ночным режимом:");
        root.addView(lblMode);

        LinearLayout modeRow = new LinearLayout(act);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(act, 6);
        mrLp.bottomMargin = dp(act, 10);
        root.addView(modeRow, mrLp);

        final NightModeController.OverrideMode[] allModes = NightModeController.OverrideMode.values();
        final TextView[] modeBtns = new TextView[allModes.length];
        final Runnable refreshModeButtons = () -> {
            for (int i = 0; i < allModes.length; i++) {
                boolean sel = (night.overrideMode == allModes[i]);
                styleDialogBtn(act, modeBtns[i], sel);
            }
        };

        for (int i = 0; i < allModes.length; i++) {
            final NightModeController.OverrideMode m = allModes[i];
            TextView btn = makeDialogBtn(act, m.label, night.overrideMode == m);
            modeBtns[i] = btn;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < allModes.length - 1) lp.rightMargin = dp(act, 6);
            btn.setOnClickListener(v -> {
                night.overrideMode = m;
                night.saveSettings();
                night.evaluate(Calendar.getInstance(), true);
                refreshModeButtons.run();
                host.onNightConfigChanged();
            });
            modeRow.addView(btn, lp);
        }

        // 2. Schedule 1 & Schedule 2
        root.addView(buildScheduleSlotRow(act, "Расписание 1 (Ночь)", night.slot1, () -> {
            night.saveSettings();
            night.evaluate(Calendar.getInstance(), true);
            host.onNightConfigChanged();
        }));
        root.addView(buildScheduleSlotRow(act, "Расписание 2 (День / тихий час)", night.slot2, () -> {
            night.saveSettings();
            night.evaluate(Calendar.getInstance(), true);
            host.onNightConfigChanged();
        }));

        // 3. Auto by Light Sensor
        LinearLayout lightBox = new LinearLayout(act);
        lightBox.setOrientation(LinearLayout.VERTICAL);
        lightBox.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
        styleDialogItem(act, lightBox, night.autoLightEnabled);
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lbLp.bottomMargin = dp(act, 8);
        root.addView(lightBox, lbLp);

        final CheckBox chkAutoLux = new CheckBox(act);
        chkAutoLux.setText("Авто ночной режим по датчику освещённости");
        chkAutoLux.setChecked(night.autoLightEnabled);
        chkAutoLux.setEnabled(night.hasLightSensor());
        lightBox.addView(chkAutoLux);

        final TextView liveLuxView = makeSubText(act, formatLiveLuxLine(night));
        lightBox.addView(liveLuxView);

        final TextView threshView = makeSubText(act, "Порог темноты: ≤ " + Math.round(night.luxThreshold) + " лк");
        lightBox.addView(threshView);

        SeekBar luxSeek = new SeekBar(act);
        luxSeek.setMax(49); // 1 .. 50 lx
        luxSeek.setProgress(Math.max(0, Math.min(49, Math.round(night.luxThreshold) - 1)));
        lightBox.addView(luxSeek);

        chkAutoLux.setOnCheckedChangeListener((bv, checked) -> {
            night.autoLightEnabled = checked;
            styleDialogItem(act, lightBox, checked);
            night.saveSettings();
            night.evaluate(Calendar.getInstance(), true);
            host.onNightConfigChanged();
        });
        luxSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                night.luxThreshold = p + 1f;
                threshView.setText("Порог темноты: ≤ " + (p + 1) + " лк");
                if (fromUser) {
                    night.saveSettings();
                    night.evaluate(Calendar.getInstance(), true);
                    host.onNightConfigChanged();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });

        // 4. Night appearance & hardware behavior
        final TextView nightBrView = makeSubText(act, "Яркость в ночном режиме: " + Math.round(night.nightBrightness * 100f) + "%");
        root.addView(nightBrView);

        SeekBar nightBrSeek = new SeekBar(act);
        nightBrSeek.setMax(34); // 1% .. 35%
        nightBrSeek.setProgress(Math.max(0, Math.min(34, Math.round(night.nightBrightness * 100f) - 1)));
        nightBrSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                night.nightBrightness = (p + 1) / 100f;
                nightBrView.setText("Яркость в ночном режиме: " + (p + 1) + "%");
                if (fromUser) {
                    night.saveSettings();
                    host.onNightConfigChanged();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        root.addView(nightBrSeek);

        final CheckBox chkWarm = new CheckBox(act);
        chkWarm.setText("Тёплая ночная палитра на AMOLED (без яркого света)");
        chkWarm.setChecked(night.warmPalette);
        chkWarm.setOnCheckedChangeListener((bv, checked) -> {
            night.warmPalette = checked;
            night.saveSettings();
            host.onNightConfigChanged();
        });
        root.addView(chkWarm);

        final CheckBox chkMuteHw = new CheckBox(act);
        chkMuteHw.setText("Останавливать камеру и гасить яркий LED в ночном режиме");
        chkMuteHw.setChecked(night.muteLightsAndCam);
        chkMuteHw.setOnCheckedChangeListener((bv, checked) -> {
            night.muteLightsAndCam = checked;
            night.saveSettings();
            host.onNightConfigChanged();
        });
        root.addView(chkMuteHw);

        final AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("Ночной режим")
                .setView(wrapScroll(act, root))
                .setPositiveButton("Готово", null)
                .create();

        final Runnable luxRefresher = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing()) return;
                liveLuxView.setText(formatLiveLuxLine(night));
                uiHandler.postDelayed(this, 700L);
            }
        };
        dialog.setOnDismissListener(d -> uiHandler.removeCallbacks(luxRefresher));
        dialog.show();
        uiHandler.post(luxRefresher);
    }

    public static void showVoiceAssistantDialog(
            final Activity act,
            final VoiceAssistantController va,
            final Runnable onSaved) {
        LinearLayout root = createDialogContainer(act);

        root.addView(makeSubText(act, "Google AI Studio (список моделей загружается из API). Можно вписать токен и модель на ПК и перебросить сюда по USB или Wi-Fi."));

        final EditText etKey = new EditText(act);
        etKey.setHint("API-ключ Google AI Studio (или введите на ПК)");
        etKey.setText(va.getGeminiApiKey());
        etKey.setTextColor(0xFFFFFFFF);
        etKey.setHintTextColor(0x88CAC4D0);
        etKey.setSingleLine(true);
        root.addView(etKey);

        final String[] selectedModel = new String[]{va.getGeminiModel()};
        final java.util.List<String> modelChoices = new java.util.ArrayList<>(va.getCachedModels());
        if (!modelChoices.contains(selectedModel[0])) modelChoices.add(0, selectedModel[0]);

        TextView modelHdr = makeSubText(act, "Модель Gemini (из Google AI Studio API):");
        modelHdr.setPadding(0, dp(act, 6), 0, dp(act, 2));
        root.addView(modelHdr);

        LinearLayout modelRow = new LinearLayout(act);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(modelRow);

        final TextView btnPickModel = makeDialogBtn(act, selectedModel[0] + " v", false);
        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mpLp.rightMargin = dp(act, 6);
        modelRow.addView(btnPickModel, mpLp);

        final TextView btnFetchModels = makeDialogBtn(act, "Из API", true);
        modelRow.addView(btnFetchModels);

        btnPickModel.setOnClickListener(v -> {
            String[] items = new String[modelChoices.size() + 1];
            int checked = -1;
            for (int i = 0; i < modelChoices.size(); i++) {
                items[i] = modelChoices.get(i);
                if (items[i].equals(selectedModel[0])) checked = i;
            }
            items[items.length - 1] = "Ввести имя модели вручную...";
            new AlertDialog.Builder(act)
                    .setTitle("Выберите модель Gemini")
                    .setSingleChoiceItems(items, checked, (d, idx) -> {
                        d.dismiss();
                        if (idx == items.length - 1) {
                            final EditText customBox = new EditText(act);
                            customBox.setText(selectedModel[0]);
                            customBox.setSingleLine(true);
                            new AlertDialog.Builder(act)
                                    .setTitle("ID модели Gemini")
                                    .setView(customBox)
                                    .setPositiveButton("OK", (cd, cw) -> {
                                        selectedModel[0] = GeminiVoiceClient.sanitizeModelId(customBox.getText().toString());
                                        if (!modelChoices.contains(selectedModel[0])) modelChoices.add(0, selectedModel[0]);
                                        btnPickModel.setText(selectedModel[0] + " v");
                                    })
                                    .setNegativeButton("Отмена", null)
                                    .show();
                        } else if (idx >= 0 && idx < modelChoices.size()) {
                            selectedModel[0] = modelChoices.get(idx);
                            btnPickModel.setText(selectedModel[0] + " v");
                        }
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
        });

        btnFetchModels.setOnClickListener(v -> {
            btnFetchModels.setText("...");
            va.fetchModelsAsync(etKey.getText().toString(), models -> {
                btnFetchModels.setText("Из API");
                if (models != null && !models.isEmpty()) {
                    modelChoices.clear();
                    modelChoices.addAll(models);
                    if (!modelChoices.contains(selectedModel[0])) {
                        selectedModel[0] = modelChoices.get(0);
                    }
                    btnPickModel.setText(selectedModel[0] + " v");
                    modelHdr.setText("Модель Gemini (загружено из API: " + modelChoices.size() + "):");
                } else {
                    modelHdr.setText("Не удалось загрузить модели — проверьте ключ/сеть");
                }
            });
        });

        TextView wakeTitle = makeSubText(act, "Слова активации (можно назвать ассистента как угодно, через запятую):");
        wakeTitle.setPadding(0, dp(act, 8), 0, dp(act, 2));
        root.addView(wakeTitle);

        final EditText etWake = new EditText(act);
        etWake.setHint("гемини, джемини, гугл, окей гугл, ассистент...");
        etWake.setText(va.getWakeWordsCsv());
        etWake.setTextColor(0xFFFFFFFF);
        etWake.setHintTextColor(0x88CAC4D0);
        root.addView(etWake);

        final CheckBox chkStrictWake = new CheckBox(act);
        chkStrictWake.setText("Реагировать только на слова активации");
        chkStrictWake.setChecked(va.isWakeWordOnly());
        chkStrictWake.setTextColor(0xFFE6E1E5);
        root.addView(chkStrictWake);

        final CheckBox chkPassiveMic = new CheckBox(act);
        chkPassiveMic.setText("Постоянно слушать микрофон (пробуждение голосом)");
        chkPassiveMic.setChecked(va.isPassiveListening());
        chkPassiveMic.setTextColor(0xFFE6E1E5);
        root.addView(chkPassiveMic);

        TextView offTitle = makeSubText(act,
                "Офлайн-обучение голосу без интернета (записано образцов: "
                        + va.getOfflineMatcher().getTemplateCount() + "):");
        offTitle.setPadding(0, dp(act, 8), 0, dp(act, 4));
        root.addView(offTitle);

        LinearLayout recRow = new LinearLayout(act);
        recRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(recRow);

        String[][] recDefs = new String[][]{
                {"Имя (Акт.)", "wake", "Имя активации"},
                {"Тише -10%", "vol_down", "Тише"},
                {"Громче +10%", "vol_up", "Громче"},
                {"Градусы", "temp", "Сколько градусов"}
        };
        for (int i = 0; i < recDefs.length; i++) {
            final String title = recDefs[i][0];
            final String tag = recDefs[i][1];
            final String label = recDefs[i][2];
            TextView b = makeDialogBtn(act, title, false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < recDefs.length - 1) lp.rightMargin = dp(act, 4);
            b.setOnClickListener(v -> va.recordOfflineEnrollmentBlocking(tag, label, () ->
                    offTitle.setText("Офлайн-обучение (записано образцов: " + va.getOfflineMatcher().getTemplateCount() + "):")));
            recRow.addView(b, lp);
        }

        LinearLayout rowBottom = new LinearLayout(act);
        rowBottom.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rbLp.topMargin = dp(act, 8);
        root.addView(rowBottom, rbLp);

        TextView btnClear = makeDialogBtn(act, "Сбросить образцы", false);
        btnClear.setOnClickListener(v -> {
            va.getOfflineMatcher().clearAll();
            offTitle.setText("Офлайн-обучение (образцы очищены)");
        });
        rowBottom.addView(btnClear);

        TextView btnTestCmd = makeDialogBtn(act, "Пробудить сейчас", true);
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btLp.leftMargin = dp(act, 8);
        btnTestCmd.setOnClickListener(v -> va.triggerManualActivation());
        rowBottom.addView(btnTestCmd, btLp);

        new AlertDialog.Builder(act)
                .setTitle("Ассистент Gemini AI")
                .setView(wrapScroll(act, root))
                .setPositiveButton("Сохранить", (d, w) -> {
                    va.setGeminiApiKey(etKey.getText().toString());
                    va.setGeminiModel(selectedModel[0]);
                    va.setWakeWordsCsv(etWake.getText().toString());
                    va.setWakeWordOnly(chkStrictWake.isChecked());
                    va.setPassiveListening(chkPassiveMic.isChecked());
                    if (onSaved != null) onSaved.run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    public static void showPrivateDnsDialog(
            final Activity act,
            final PrivateDnsManager dnsMgr,
            final Runnable onApplied) {
        final Handler uiHandler = new Handler(Looper.getMainLooper());
        LinearLayout root = createDialogContainer(act);

        final TextView sysState = makeSubText(act,
                "Текущий системный DNS Android: mode=" + dnsMgr.readSystemDnsMode()
                        + " • сервер=" + (dnsMgr.readSystemDnsSpecifier().isEmpty() ? "(выкл)" : dnsMgr.readSystemDnsSpecifier()));
        root.addView(sysState);

        final EditText etHost = new EditText(act);
        etHost.setHint("Например: xbox-dns.ru");
        etHost.setText(dnsMgr.getSavedHost());
        etHost.setTextColor(0xFFFFFFFF);
        etHost.setHintTextColor(0x88CAC4D0);
        etHost.setSingleLine(true);
        root.addView(etHost);

        TextView presetHint = makeSubText(act, "Быстрый выбор сервера обхода ограничений:");
        presetHint.setPadding(0, dp(act, 6), 0, dp(act, 4));
        root.addView(presetHint);

        LinearLayout pRow = new LinearLayout(act);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(pRow);
        for (int i = 0; i < PrivateDnsManager.PRESET_DNS_HOSTS.length; i++) {
            final String h = PrivateDnsManager.PRESET_DNS_HOSTS[i];
            String shortLabel = i == 0 ? "xbox-dns.ru" : (i == 1 ? "comss.one" : (i == 2 ? "AdGuard" : "Cloudflare"));
            TextView b = makeDialogBtn(act, shortLabel, h.equalsIgnoreCase(dnsMgr.getSavedHost()));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < PrivateDnsManager.PRESET_DNS_HOSTS.length - 1) lp.rightMargin = dp(act, 5);
            b.setOnClickListener(v -> etHost.setText(h));
            pRow.addView(b, lp);
        }

        LinearLayout actRow = new LinearLayout(act);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(act, 10);
        root.addView(actRow, aLp);

        TextView btnApply = makeDialogBtn(act, "Включить Частный DNS (Root)", true);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
        b1.rightMargin = dp(act, 6);
        btnApply.setOnClickListener(v -> dnsMgr.applyDnsAsync(etHost.getText().toString(), true, (ok, modeNow, specNow) -> uiHandler.post(() -> {
            sysState.setText((ok ? "Применено! " : "Нужен root / вручную: ") + "mode=" + modeNow + " • " + specNow);
            if (onApplied != null) onApplied.run();
        })));
        actRow.addView(btnApply, b1);

        TextView btnOff = makeDialogBtn(act, "Выкл DNS", false);
        btnOff.setOnClickListener(v -> dnsMgr.applyDnsAsync(etHost.getText().toString(), false, (ok, modeNow, specNow) -> uiHandler.post(() -> {
            sysState.setText("Частный DNS выключен (mode=" + modeNow + ")");
            if (onApplied != null) onApplied.run();
        })));
        actRow.addView(btnOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));

        new AlertDialog.Builder(act)
                .setTitle("Частный DNS (Обход ограничений)")
                .setView(wrapScroll(act, root))
                .setNeutralButton("Настройки сети Android", (d, w) -> {
                    try { act.startActivity(dnsMgr.buildSystemNetworkSettingsIntent()); } catch (Exception ignored) {}
                })
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private static View buildScheduleSlotRow(
            final Activity act,
            final String title,
            final NightModeController.ScheduleSlot slot,
            final Runnable onChanged) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
        styleDialogItem(act, box, slot.enabled);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.bottomMargin = dp(act, 8);
        box.setLayoutParams(bLp);

        CheckBox chk = new CheckBox(act);
        chk.setText(title);
        chk.setChecked(slot.enabled);
        box.addView(chk);

        LinearLayout times = new LinearLayout(act);
        times.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(act, 4);
        box.addView(times, tLp);

        final TextView btnStart = makeDialogBtn(act, "С " + fmtMin(slot.startMin), slot.enabled);
        final TextView btnEnd = makeDialogBtn(act, "До " + fmtMin(slot.endMin), slot.enabled);

        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sLp.rightMargin = dp(act, 6);
        times.addView(btnStart, sLp);
        times.addView(btnEnd, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        chk.setOnCheckedChangeListener((bv, checked) -> {
            slot.enabled = checked;
            styleDialogItem(act, box, checked);
            styleDialogBtn(act, btnStart, checked);
            styleDialogBtn(act, btnEnd, checked);
            onChanged.run();
        });

        btnStart.setOnClickListener(v -> new TimePickerDialog(act, (tp, h, m) -> {
            slot.startMin = h * 60 + m;
            slot.enabled = true;
            chk.setChecked(true);
            btnStart.setText("С " + fmtMin(slot.startMin));
            styleDialogItem(act, box, true);
            styleDialogBtn(act, btnStart, true);
            styleDialogBtn(act, btnEnd, true);
            onChanged.run();
        }, slot.startMin / 60, slot.startMin % 60, true).show());

        btnEnd.setOnClickListener(v -> new TimePickerDialog(act, (tp, h, m) -> {
            slot.endMin = h * 60 + m;
            slot.enabled = true;
            chk.setChecked(true);
            btnEnd.setText("До " + fmtMin(slot.endMin));
            styleDialogItem(act, box, true);
            styleDialogBtn(act, btnStart, true);
            styleDialogBtn(act, btnEnd, true);
            onChanged.run();
        }, slot.endMin / 60, slot.endMin % 60, true).show());

        return box;
    }

    private static String formatLiveLuxLine(NightModeController night) {
        if (!night.hasLightSensor()) {
            return "Датчик освещённости на устройстве не найден";
        }
        float lux = night.getCurrentLux();
        String nowStr = lux < 0f ? "измерение..." : String.format(Locale.US, "%.1f лк", lux);
        return "Сейчас в комнате: " + nowStr + " • " + night.getActiveReason();
    }

    private static String fmtMin(int minOfDay) {
        return String.format(Locale.US, "%02d:%02d", minOfDay / 60, minOfDay % 60);
    }

    private static LinearLayout createDialogContainer(Activity act) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(act, 14);
        root.setPadding(p, dp(act, 10), p, dp(act, 6));
        return root;
    }

    private static ScrollView wrapScroll(Activity act, View content) {
        ScrollView sv = new ScrollView(act);
        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private static TextView makeSubText(Activity act, String txt) {
        TextView tv = new TextView(act);
        tv.setText(txt);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setAlpha(0.85f);
        return tv;
    }

    private static TextView makeDialogBtn(Activity act, String text, boolean highlighted) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
        styleDialogBtn(act, tv, highlighted);
        return tv;
    }

    private static void styleDialogBtn(Activity act, TextView tv, boolean highlighted) {
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(act, 14));
        gd.setColor(highlighted ? 0xFF4F378B : 0x22FFFFFF);
        gd.setStroke(dp(act, 1), highlighted ? 0xFFD0BCFF : 0x44FFFFFF);
        tv.setBackground(gd);
        tv.setTextColor(highlighted ? 0xFFFFFFFF : 0xFFE6E1E5);
    }

    private static void styleDialogItem(Activity act, View v, boolean active) {
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(act, 14));
        gd.setColor(active ? 0x246750A4 : 0x10FFFFFF);
        gd.setStroke(dp(act, 1), active ? 0xFF9E86D8 : 0x33FFFFFF);
        v.setBackground(gd);
    }

    private static EditText makeNumInput(Activity act, String hint, String val) {
        EditText et = new EditText(act);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setHint(hint);
        et.setText(val);
        et.setGravity(Gravity.CENTER);
        return et;
    }

    private static int parseIntSafe(String s) {
        try {
            String t = s == null ? "" : s.trim();
            return t.isEmpty() ? 0 : Math.max(0, Integer.parseInt(t));
        } catch (Exception e) {
            return 0;
        }
    }

    private static int dp(Activity act, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, act.getResources().getDisplayMetrics()));
    }
}
