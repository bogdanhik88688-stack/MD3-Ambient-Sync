package com.md3.ambientsync;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;

import java.util.Calendar;
import java.util.Locale;

/**
 * Smart Night Mode controller:
 * - Supports 2 independent user-configurable schedules (e.g. Night + Daytime quiet hour, wraps midnight cleanly)
 * - Supports automatic light-sensor activation with hysteresis & anti-flicker debounce (CM36651 on GT-I9300I)
 * - Supports manual override: AUTO / FORCE_NIGHT / FORCE_DAY
 */
public final class NightModeController implements SensorEventListener {
    public enum OverrideMode {
        AUTO("Авто"),
        FORCE_NIGHT("Всегда ночь"),
        FORCE_DAY("Всегда день");

        public final String label;

        OverrideMode(String label) {
            this.label = label;
        }

        public static OverrideMode fromName(String name) {
            for (OverrideMode m : values()) {
                if (m.name().equals(name)) return m;
            }
            return AUTO;
        }
    }

    public interface Listener {
        void onNightStateChanged(boolean active, String reasonLabel);
        void onLuxUpdated(float lux, boolean sensorPresent);
    }

    public static final class ScheduleSlot {
        public boolean enabled;
        public int startMin; // 0..1439
        public int endMin;   // 0..1439

        ScheduleSlot(boolean enabled, int startMin, int endMin) {
            this.enabled = enabled;
            this.startMin = startMin;
            this.endMin = endMin;
        }

        public boolean matches(int minuteOfDay) {
            if (!enabled) return false;
            if (startMin == endMin) return true;
            if (startMin < endMin) {
                return minuteOfDay >= startMin && minuteOfDay < endMin;
            }
            // Spans midnight (e.g. 23:00 -> 07:00)
            return minuteOfDay >= startMin || minuteOfDay < endMin;
        }

        public String formatRange() {
            return String.format(Locale.US, "%02d:%02d–%02d:%02d",
                    startMin / 60, startMin % 60, endMin / 60, endMin % 60);
        }
    }

    private final SharedPreferences prefs;
    private final SensorManager sensorManager;
    private final Sensor lightSensor;

    public final ScheduleSlot slot1;
    public final ScheduleSlot slot2;
    public boolean autoLightEnabled;
    public float luxThreshold;
    public OverrideMode overrideMode;
    public float nightBrightness;
    public boolean warmPalette;
    public boolean muteLightsAndCam;

    private float currentLux = -1f;
    private boolean autoLightNightState = false;
    private long candidateSinceMs = 0L;
    private boolean candidateTargetNight = false;
    private boolean sensorRegistered = false;

    private boolean active = false;
    private String activeReason = "День";
    private Listener listener;

    public NightModeController(Context context, SharedPreferences prefs) {
        this.prefs = prefs;
        this.sensorManager = (SensorManager) context.getApplicationContext().getSystemService(Context.SENSOR_SERVICE);
        this.lightSensor = (sensorManager != null) ? sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT) : null;

        this.slot1 = new ScheduleSlot(
                prefs.getBoolean("night_s1_en", false),
                prefs.getInt("night_s1_start", 23 * 60),
                prefs.getInt("night_s1_end", 7 * 60)
        );
        this.slot2 = new ScheduleSlot(
                prefs.getBoolean("night_s2_en", false),
                prefs.getInt("night_s2_start", 13 * 60),
                prefs.getInt("night_s2_end", 15 * 60)
        );
        this.autoLightEnabled = prefs.getBoolean("night_auto_lux", false);
        this.luxThreshold = prefs.getFloat("night_lux_thresh", 8.0f);
        this.overrideMode = OverrideMode.fromName(prefs.getString("night_override", OverrideMode.AUTO.name()));
        this.nightBrightness = prefs.getFloat("night_brightness", 0.04f);
        this.warmPalette = prefs.getBoolean("night_warm_palette", true);
        this.muteLightsAndCam = prefs.getBoolean("night_mute_hw", true);

        evaluate(Calendar.getInstance(), false);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean hasLightSensor() {
        return lightSensor != null;
    }

    public float getCurrentLux() {
        return currentLux;
    }

    public boolean isNightActive() {
        return active;
    }

    public String getActiveReason() {
        return activeReason;
    }

    public void startSensorListening() {
        if (sensorManager != null && lightSensor != null && !sensorRegistered) {
            sensorRegistered = sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_NORMAL);
        }
    }

    public void stopSensorListening() {
        if (sensorManager != null && sensorRegistered) {
            sensorManager.unregisterListener(this);
            sensorRegistered = false;
        }
    }

    public void saveSettings() {
        prefs.edit()
                .putBoolean("night_s1_en", slot1.enabled)
                .putInt("night_s1_start", slot1.startMin)
                .putInt("night_s1_end", slot1.endMin)
                .putBoolean("night_s2_en", slot2.enabled)
                .putInt("night_s2_start", slot2.startMin)
                .putInt("night_s2_end", slot2.endMin)
                .putBoolean("night_auto_lux", autoLightEnabled)
                .putFloat("night_lux_thresh", luxThreshold)
                .putString("night_override", overrideMode.name())
                .putFloat("night_brightness", nightBrightness)
                .putBoolean("night_warm_palette", warmPalette)
                .putBoolean("night_mute_hw", muteLightsAndCam)
                .apply();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null || event.sensor.getType() != Sensor.TYPE_LIGHT) return;
        currentLux = Math.max(0f, event.values[0]);
        if (listener != null) {
            listener.onLuxUpdated(currentLux, true);
        }
        if (autoLightEnabled) {
            evaluateLightHysteresis(SystemClock.elapsedRealtime());
            evaluate(Calendar.getInstance(), true);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void evaluateLightHysteresis(long nowElapsedMs) {
        if (currentLux < 0f) return;
        float exitThreshold = Math.max(luxThreshold + 6.0f, luxThreshold * 1.8f);
        boolean wantsNight;
        if (!autoLightNightState) {
            wantsNight = currentLux <= luxThreshold;
        } else {
            wantsNight = currentLux < exitThreshold;
        }

        if (wantsNight == autoLightNightState) {
            candidateSinceMs = 0L;
            return;
        }

        if (candidateSinceMs == 0L || candidateTargetNight != wantsNight) {
            candidateSinceMs = nowElapsedMs;
            candidateTargetNight = wantsNight;
        }

        long holdMs = wantsNight ? 2500L : 4000L;
        if ((nowElapsedMs - candidateSinceMs) >= holdMs) {
            autoLightNightState = wantsNight;
            candidateSinceMs = 0L;
        }
    }

    public void evaluate(Calendar cal, boolean notifyOnChange) {
        if (autoLightEnabled) {
            evaluateLightHysteresis(SystemClock.elapsedRealtime());
        } else {
            autoLightNightState = false;
            candidateSinceMs = 0L;
        }

        int minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        boolean nextActive;
        String nextReason;

        if (overrideMode == OverrideMode.FORCE_NIGHT) {
            nextActive = true;
            nextReason = "Ночь (вручную)";
        } else if (overrideMode == OverrideMode.FORCE_DAY) {
            nextActive = false;
            nextReason = "День (вручную)";
        } else if (slot1.matches(minuteOfDay)) {
            nextActive = true;
            nextReason = "Расписание 1 (" + slot1.formatRange() + ")";
        } else if (slot2.matches(minuteOfDay)) {
            nextActive = true;
            nextReason = "Расписание 2 (" + slot2.formatRange() + ")";
        } else if (autoLightEnabled && autoLightNightState) {
            nextActive = true;
            nextReason = String.format(Locale.US, "Датчик света (%.0f лк)", Math.max(0f, currentLux));
        } else if (autoLightEnabled) {
            nextActive = false;
            nextReason = currentLux >= 0f
                    ? String.format(Locale.US, "Авто свет (%.0f лк)", currentLux)
                    : "Авто свет";
        } else {
            nextActive = false;
            nextReason = "День";
        }

        boolean changed = (nextActive != active) || !nextReason.equals(activeReason);
        active = nextActive;
        activeReason = nextReason;

        if (notifyOnChange && changed && listener != null) {
            listener.onNightStateChanged(active, activeReason);
        }
    }
}
