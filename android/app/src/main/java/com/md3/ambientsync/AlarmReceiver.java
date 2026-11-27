package com.md3.ambientsync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Receives exact AlarmManager wakeups when the screen is off or MainActivity is backgrounded,
 * bringing MainActivity to foreground and triggering the in-app alarm banner & ringer.
 */
public final class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        long alarmId = intent != null ? intent.getLongExtra("alarm_id", -1L) : -1L;
        String label = intent != null ? intent.getStringExtra("alarm_label") : "Будильник";

        Intent launch = new Intent(context, MainActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        launch.putExtra("trigger_alarm_id", alarmId);
        launch.putExtra("trigger_alarm_label", label);
        try {
            context.startActivity(launch);
        } catch (Exception ignored) {}
    }
}
