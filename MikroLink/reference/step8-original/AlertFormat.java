package com.mikrolink.app;

import android.content.Context;

import androidx.annotation.NonNull;

/** تنسيق وقت "قبل X" المحسوب من الزمن الفعلي، وسطر النص الفرعي. */
public final class AlertFormat {

    private AlertFormat() {
    }

    @NonNull
    public static String timeAgo(@NonNull Context c, long timestamp, long now) {
        long diff = Math.max(0, now - timestamp);
        long minutes = diff / 60_000L;
        if (minutes < 1) return c.getString(R.string.time_ago_now);
        if (minutes < 60) {
            int n = (int) minutes;
            return c.getResources().getQuantityString(R.plurals.time_ago_minutes, n, n);
        }
        long hours = minutes / 60;
        if (hours < 24) {
            int n = (int) hours;
            return c.getResources().getQuantityString(R.plurals.time_ago_hours, n, n);
        }
        int n = (int) (hours / 24);
        return c.getResources().getQuantityString(R.plurals.time_ago_days, n, n);
    }

    /** "<النص الفرعي> • قبل X" (أو الوقت وحده إن لم يوجد نص). */
    @NonNull
    public static String subtitleWithTime(@NonNull Context c, @NonNull Alert a, long now) {
        String time = timeAgo(c, a.timestamp, now);
        if (a.subtitle == null || a.subtitle.isEmpty()) return time;
        return c.getString(R.string.alert_sub_format, a.subtitle, time);
    }
}
