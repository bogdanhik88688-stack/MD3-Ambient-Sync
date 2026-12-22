package com.md3.ambientsync;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Manages user alarms & countdown timers, persistence, system AlarmManager fallback,
 * and pleasant + reliable alarm ringing (MediaPlayer on STREAM_ALARM with AudioTrack synth fallback + vibration).
 */
public final class AlarmTimerManager {
    public interface Listener {
        void onAlertTriggered(boolean isAlarm, long itemId, String title, String subtitle);
        void onAlertStopped();
    }

    public static final class AlarmItem {
        public long id;
        public int hour;
        public int minute;
        public boolean enabled;
        public boolean repeatDaily;
        public String label;
        public String lastFiredMinuteKey = "";

        public AlarmItem(long id, int hour, int minute, boolean enabled, boolean repeatDaily, String label) {
            this.id = id;
            this.hour = hour;
            this.minute = minute;
            this.enabled = enabled;
            this.repeatDaily = repeatDaily;
            this.label = label == null ? "" : label;
        }

        public String formatTime() {
            return String.format(Locale.US, "%02d:%02d", hour, minute);
        }
    }

    public static final class TimerItem {
        public long id;
        public String label;
        public long durationMs;
        public long remainingMs;
        public boolean running;
        public long lastTickElapsedMs;

        public TimerItem(long id, String label, long durationMs, long remainingMs, boolean running) {
            this.id = id;
            this.label = label == null ? "" : label;
            this.durationMs = durationMs;
            this.remainingMs = remainingMs;
            this.running = running;
            this.lastTickElapsedMs = running ? SystemClock.elapsedRealtime() : 0L;
        }

        public String formatRemaining() {
            long totalSec = Math.max(0L, (remainingMs + 999L) / 1000L);
            long h = totalSec / 3600L;
            long m = (totalSec % 3600L) / 60L;
            long s = totalSec % 60L;
            if (h > 0L) {
                return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
            }
            return String.format(Locale.US, "%02d:%02d", m, s);
        }
    }

    private static final String PREF_ALARMS_JSON = "alarms_json_v1";
    private static final String PREF_TIMERS_JSON = "timers_json_v1";
    private static final long MAX_RING_MS = 120_000L;

    private final Context context;
    private final SharedPreferences prefs;
    private final List<AlarmItem> alarms = new ArrayList<>();
    private final List<TimerItem> timers = new ArrayList<>();
    private Listener listener;

    private volatile boolean ringing = false;
    private volatile boolean ringingIsAlarm = true;
    private volatile long ringingItemId = -1L;
    private volatile long ringStartedElapsedMs = 0L;
    private MediaPlayer mediaPlayer;
    private Thread synthThread;
    private volatile boolean synthStop = false;
    private Vibrator vibrator;

    public AlarmTimerManager(Context context, SharedPreferences prefs) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
        this.vibrator = (Vibrator) this.context.getSystemService(Context.VIBRATOR_SERVICE);
        load();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean isRinging() {
        return ringing;
    }

    public boolean isRingingAlarm() {
        return ringingIsAlarm;
    }

    public long getRingingItemId() {
        return ringingItemId;
    }

    public synchronized List<AlarmItem> getAlarms() {
        return new ArrayList<>(alarms);
    }

    public synchronized List<TimerItem> getTimers() {
        return new ArrayList<>(timers);
    }

    public synchronized AlarmItem addOrUpdateAlarm(long existingId, int hour, int minute, boolean repeatDaily, String label) {
        String safeLabel = (label == null || label.trim().isEmpty()) ? "Будильник" : label.trim();
        AlarmItem target = null;
        if (existingId > 0) {
            for (AlarmItem a : alarms) {
                if (a.id == existingId) {
                    target = a;
                    break;
                }
            }
        }
        if (target == null) {
            target = new AlarmItem(System.currentTimeMillis() + alarms.size(), hour, minute, true, repeatDaily, safeLabel);
            alarms.add(target);
        } else {
            target.hour = hour;
            target.minute = minute;
            target.repeatDaily = repeatDaily;
            target.label = safeLabel;
            target.enabled = true;
            target.lastFiredMinuteKey = "";
        }
        sortAlarms();
        saveAlarms();
        scheduleNextSystemAlarm();
        return target;
    }

    public synchronized void toggleAlarm(long id, boolean enabled) {
        for (AlarmItem a : alarms) {
            if (a.id == id) {
                a.enabled = enabled;
                if (enabled) a.lastFiredMinuteKey = "";
                break;
            }
        }
        saveAlarms();
        scheduleNextSystemAlarm();
    }

    public synchronized void deleteAlarm(long id) {
        for (int i = alarms.size() - 1; i >= 0; i--) {
            if (alarms.get(i).id == id) {
                alarms.remove(i);
            }
        }
        saveAlarms();
        scheduleNextSystemAlarm();
    }

    public synchronized TimerItem startNewTimer(long durationMs, String label) {
        if (durationMs < 1000L) durationMs = 1000L;
        String safeLabel = (label == null || label.trim().isEmpty())
                ? formatShortDuration(durationMs)
                : label.trim();
        TimerItem item = new TimerItem(System.currentTimeMillis() + timers.size(), safeLabel, durationMs, durationMs, true);
        timers.add(0, item);
        saveTimers();
        return item;
    }

    public synchronized void toggleTimerPause(long id) {
        long now = SystemClock.elapsedRealtime();
        for (TimerItem t : timers) {
            if (t.id == id) {
                if (t.running) {
                    t.remainingMs = Math.max(0L, t.remainingMs - Math.max(0L, now - t.lastTickElapsedMs));
                    t.running = false;
                } else {
                    if (t.remainingMs <= 0L) t.remainingMs = t.durationMs;
                    t.lastTickElapsedMs = now;
                    t.running = true;
                }
                break;
            }
        }
        saveTimers();
    }

    public synchronized void resetTimer(long id) {
        for (TimerItem t : timers) {
            if (t.id == id) {
                t.running = false;
                t.remainingMs = t.durationMs;
                t.lastTickElapsedMs = 0L;
                break;
            }
        }
        saveTimers();
    }

    public synchronized void deleteTimer(long id) {
        for (int i = timers.size() - 1; i >= 0; i--) {
            if (timers.get(i).id == id) {
                timers.remove(i);
            }
        }
        saveTimers();
    }

    public synchronized String formatNextAlarmBadge(Calendar nowCal) {
        AlarmItem best = findNextAlarm(nowCal);
        if (best == null) return "";
        return "Буд. " + best.formatTime();
    }

    public synchronized String formatActiveTimerBadge() {
        TimerItem soonest = null;
        for (TimerItem t : timers) {
            if (t.running && t.remainingMs > 0L) {
                if (soonest == null || t.remainingMs < soonest.remainingMs) {
                    soonest = t;
                }
            }
        }
        if (soonest == null) return "";
        return "Тайм. " + soonest.formatRemaining();
    }

    public synchronized int countEnabledAlarms() {
        int c = 0;
        for (AlarmItem a : alarms) if (a.enabled) c++;
        return c;
    }

    public synchronized int countRunningTimers() {
        int c = 0;
        for (TimerItem t : timers) if (t.running && t.remainingMs > 0L) c++;
        return c;
    }

    public void evaluateSecondTick(Calendar cal) {
        long nowElapsed = SystemClock.elapsedRealtime();

        if (ringing && (nowElapsed - ringStartedElapsedMs) > MAX_RING_MS) {
            stopRinging();
        }

        // 1. Check active alarms matching HH:mm
        String minuteKey = String.format(Locale.US, "%04d-%02d-%02d %02d:%02d",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH),
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE));
        int h = cal.get(Calendar.HOUR_OF_DAY);
        int m = cal.get(Calendar.MINUTE);
        int s = cal.get(Calendar.SECOND);

        AlarmItem firedAlarm = null;
        synchronized (this) {
            for (AlarmItem a : alarms) {
                if (a.enabled && a.hour == h && a.minute == m && s <= 3 && !minuteKey.equals(a.lastFiredMinuteKey)) {
                    a.lastFiredMinuteKey = minuteKey;
                    if (!a.repeatDaily) {
                        a.enabled = false;
                    }
                    firedAlarm = a;
                    break;
                }
            }
            if (firedAlarm != null) {
                saveAlarms();
                scheduleNextSystemAlarm();
            }
        }

        if (firedAlarm != null) {
            triggerAlert(true, firedAlarm.id, "Будильник " + firedAlarm.formatTime(), firedAlarm.label);
        }

        // 2. Advance active timers cleanly on elapsedRealtime
        TimerItem finishedTimer = null;
        boolean timersChanged = false;
        synchronized (this) {
            for (TimerItem t : timers) {
                if (t.running) {
                    long dt = Math.max(0L, nowElapsed - t.lastTickElapsedMs);
                    t.lastTickElapsedMs = nowElapsed;
                    t.remainingMs = Math.max(0L, t.remainingMs - dt);
                    timersChanged = true;
                    if (t.remainingMs <= 0L) {
                        t.running = false;
                        if (finishedTimer == null) {
                            finishedTimer = t;
                        }
                    }
                }
            }
            if (finishedTimer != null) {
                saveTimers();
            } else if (timersChanged && (s % 5) == 0) {
                saveTimers();
            }
        }

        if (finishedTimer != null) {
            triggerAlert(false, finishedTimer.id, "Таймер завершён!", finishedTimer.label);
        }
    }

    public void triggerExternalAlarmById(long alarmId, String labelHint) {
        AlarmItem found = null;
        synchronized (this) {
            for (AlarmItem a : alarms) {
                if (a.id == alarmId) {
                    Calendar cal = Calendar.getInstance();
                    String minuteKey = String.format(Locale.US, "%04d-%02d-%02d %02d:%02d",
                            cal.get(Calendar.YEAR),
                            cal.get(Calendar.MONTH) + 1,
                            cal.get(Calendar.DAY_OF_MONTH),
                            cal.get(Calendar.HOUR_OF_DAY),
                            cal.get(Calendar.MINUTE));
                    if (minuteKey.equals(a.lastFiredMinuteKey)) return;
                    a.lastFiredMinuteKey = minuteKey;
                    if (!a.repeatDaily) a.enabled = false;
                    found = a;
                    saveAlarms();
                    scheduleNextSystemAlarm();
                    break;
                }
            }
        }
        String title = found != null ? ("Будильник " + found.formatTime()) : "Будильник";
        String sub = found != null ? found.label : (labelHint == null ? "Время вышло" : labelHint);
        triggerAlert(true, alarmId, title, sub);
    }

    public void snoozeActiveAlert() {
        boolean wasAlarm = ringingIsAlarm;
        stopRinging();
        if (wasAlarm) {
            startNewTimer(5L * 60_000L, "Отложен (+5 мин)");
        } else {
            startNewTimer(60_000L, "Повтор (+1 мин)");
        }
    }

    public void stopRinging() {
        ringing = false;
        ringingItemId = -1L;
        synthStop = true;
        if (synthThread != null) {
            try { synthThread.interrupt(); } catch (Exception ignored) {}
            synthThread = null;
        }
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }
        if (listener != null) {
            listener.onAlertStopped();
        }
    }

    private void triggerAlert(boolean isAlarm, long id, String title, String subtitle) {
        stopAudioOnly();
        ringing = true;
        ringingIsAlarm = isAlarm;
        ringingItemId = id;
        ringStartedElapsedMs = SystemClock.elapsedRealtime();

        startSoundAndVibration(isAlarm);
        if (listener != null) {
            listener.onAlertTriggered(isAlarm, id, title, subtitle);
        }
    }

    private void stopAudioOnly() {
        synthStop = true;
        if (synthThread != null) {
            try { synthThread.interrupt(); } catch (Exception ignored) {}
            synthThread = null;
        }
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }
    }

    @SuppressWarnings("deprecation")
    private void startSoundAndVibration(boolean isAlarm) {
        boolean playedMedia = false;
        Uri[] candidates = isAlarm
                ? new Uri[]{
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                }
                : new Uri[]{
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                };

        for (Uri uri : candidates) {
            if (uri == null) continue;
            MediaPlayer mp = null;
            try {
                mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                mp.setDataSource(context, uri);
                mp.setLooping(true);
                mp.prepare();
                mp.start();
                mediaPlayer = mp;
                playedMedia = true;
                break;
            } catch (Exception ignored) {
                if (mp != null) {
                    try { mp.release(); } catch (Exception ignored2) {}
                }
            }
        }

        if (!playedMedia) {
            startSynthAlarmLoop(isAlarm);
        }

        if (vibrator != null && vibrator.hasVibrator()) {
            try {
                long[] pattern = isAlarm ? new long[]{0, 450, 350, 450, 700} : new long[]{0, 300, 250, 300, 600};
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
            } catch (Exception ignored) {}
        }
    }

    private void startSynthAlarmLoop(final boolean isAlarm) {
        synthStop = false;
        synthThread = new Thread(() -> {
            final int sr = 22050;
            final double[] notes = isAlarm
                    ? new double[]{523.25, 659.25, 783.99, 1046.50}
                    : new double[]{659.25, 783.99, 987.77};
            AudioTrack track = null;
            try {
                int toneSamples = (int) (sr * 0.16);
                int gapSamples = (int) (sr * 0.06);
                int totalSamples = (toneSamples + gapSamples) * notes.length + (int) (sr * 0.45);
                short[] pcm = new short[totalSamples];
                int pos = 0;
                for (double freq : notes) {
                    for (int i = 0; i < toneSamples; i++) {
                        double t = i / (double) sr;
                        double env = Math.min(1.0, i / 200.0) * Math.exp(-t * 8.0);
                        pcm[pos++] = (short) (Math.sin(2.0 * Math.PI * freq * t) * 20000.0 * env);
                    }
                    pos += gapSamples;
                }

                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(sr)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(pcm.length * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build();
                track.write(pcm, 0, pcm.length);
                track.setLoopPoints(0, pcm.length, -1);
                track.play();

                while (!synthStop && !Thread.currentThread().isInterrupted()) {
                    Thread.sleep(200L);
                }
            } catch (Exception ignored) {
            } finally {
                if (track != null) {
                    try { track.stop(); } catch (Exception ignored) {}
                    try { track.release(); } catch (Exception ignored) {}
                }
            }
        }, "AlarmSynthAudio");
        synthThread.start();
    }

    public void scheduleNextSystemAlarm() {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        Intent baseIntent = new Intent(context, AlarmReceiver.class);
        PendingIntent cancelPi = PendingIntent.getBroadcast(
                context, 4201, baseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        AlarmItem next = findNextAlarm(Calendar.getInstance());
        if (next == null) {
            am.cancel(cancelPi);
            return;
        }

        long triggerAtMs = computeTriggerMillis(next, Calendar.getInstance());
        Intent fireIntent = new Intent(context, AlarmReceiver.class);
        fireIntent.putExtra("alarm_id", next.id);
        fireIntent.putExtra("alarm_label", next.label);
        PendingIntent firePi = PendingIntent.getBroadcast(
                context, 4201, fireIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, firePi);
            } else {
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerAtMs, firePi), firePi);
            }
        } catch (SecurityException | IllegalStateException e) {
            try {
                am.set(AlarmManager.RTC_WAKEUP, triggerAtMs, firePi);
            } catch (Exception ignored) {}
        }
    }

    private AlarmItem findNextAlarm(Calendar nowCal) {
        AlarmItem best = null;
        long bestMs = Long.MAX_VALUE;
        for (AlarmItem a : alarms) {
            if (!a.enabled) continue;
            long ms = computeTriggerMillis(a, nowCal);
            if (ms < bestMs) {
                bestMs = ms;
                best = a;
            }
        }
        return best;
    }

    private static long computeTriggerMillis(AlarmItem a, Calendar nowCal) {
        Calendar target = (Calendar) nowCal.clone();
        target.set(Calendar.HOUR_OF_DAY, a.hour);
        target.set(Calendar.MINUTE, a.minute);
        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);
        if (target.getTimeInMillis() <= nowCal.getTimeInMillis()) {
            target.add(Calendar.DAY_OF_YEAR, 1);
        }
        return target.getTimeInMillis();
    }

    private void sortAlarms() {
        Collections.sort(alarms, (a, b) -> Integer.compare(a.hour * 60 + a.minute, b.hour * 60 + b.minute));
    }

    private synchronized void load() {
        alarms.clear();
        timers.clear();
        try {
            JSONArray arr = new JSONArray(prefs.getString(PREF_ALARMS_JSON, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                alarms.add(new AlarmItem(
                        o.getLong("id"),
                        o.getInt("hour"),
                        o.getInt("minute"),
                        o.optBoolean("enabled", true),
                        o.optBoolean("repeatDaily", true),
                        o.optString("label", "Будильник")
                ));
            }
        } catch (Exception ignored) {}
        try {
            JSONArray arr = new JSONArray(prefs.getString(PREF_TIMERS_JSON, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                long dur = o.getLong("durationMs");
                long rem = o.getLong("remainingMs");
                timers.add(new TimerItem(
                        o.getLong("id"),
                        o.optString("label", formatShortDuration(dur)),
                        dur,
                        rem > 0 ? rem : dur,
                        false
                ));
            }
        } catch (Exception ignored) {}
        sortAlarms();
    }

    private void saveAlarms() {
        try {
            JSONArray arr = new JSONArray();
            for (AlarmItem a : alarms) {
                JSONObject o = new JSONObject();
                o.put("id", a.id);
                o.put("hour", a.hour);
                o.put("minute", a.minute);
                o.put("enabled", a.enabled);
                o.put("repeatDaily", a.repeatDaily);
                o.put("label", a.label);
                arr.put(o);
            }
            prefs.edit().putString(PREF_ALARMS_JSON, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void saveTimers() {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < Math.min(timers.size(), 8); i++) {
                TimerItem t = timers.get(i);
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("label", t.label);
                o.put("durationMs", t.durationMs);
                o.put("remainingMs", t.remainingMs);
                arr.put(o);
            }
            prefs.edit().putString(PREF_TIMERS_JSON, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static String formatShortDuration(long ms) {
        long sec = Math.max(1L, ms / 1000L);
        if (sec % 3600L == 0L) return (sec / 3600L) + " ч";
        if (sec % 60L == 0L) return (sec / 60L) + " мин";
        if (sec >= 60L) return (sec / 60L) + "м " + (sec % 60L) + "с";
        return sec + " сек";
    }
}
