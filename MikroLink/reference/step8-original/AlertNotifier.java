package com.mikrolink.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

/** إشعارات النظام للتنبيهات الجديدة (الخطوة 7). لا يرسل شيئاً أثناء ظهور الشاشة الرئيسية. */
public final class AlertNotifier {

    public static final String CHANNEL_ID = "network_alerts";
    private static final String TAG = "AlertNotifier";

    private static volatile boolean appVisible = false;

    private AlertNotifier() {
    }

    /** تستدعيها MainActivity في onResume/onPause (المستخدم يرى البطاقة فلا حاجة لإشعار). */
    public static void setAppVisible(boolean visible) {
        appVisible = visible;
    }

    public static boolean hasPermission(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(context, "android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    public static void notifyNew(@NonNull Context context, @NonNull Alert alert) {
        if (appVisible || !hasPermission(context)) return;
        try {
            ensureChannel(context);
            Intent intent = new Intent(context, AlertsActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(context, (int) alert.id, intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            NotificationCompat.Builder b = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_alert)
                    .setColor(ContextCompat.getColor(context, R.color.danger))
                    .setContentTitle(alert.title)
                    .setContentText(alert.subtitle)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            NotificationManagerCompat.from(context).notify((int) alert.id, b.build());
        } catch (Throwable t) {
            // مثلاً SecurityException إن سُحبت الصلاحية للتو
            Log.w(TAG, "notify failed: " + t.getClass().getSimpleName());
        }
    }

    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                context.getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription(context.getString(R.string.notif_channel_desc));
        nm.createNotificationChannel(ch);
    }
}
