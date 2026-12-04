package com.mikrolink.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * جدول `alerts` (الخطوة 7) في قاعدة مستقلة alerts.db.
 * استُخدم SQLiteOpenHelper بدل Room حتى لا نغيّر AppDatabase ولا نحتاج Migration.
 * كل الدوال تحجب الخيط: استدعها من خيط خلفي فقط (انظر AlertRepository).
 */
public final class AlertStore extends SQLiteOpenHelper {

    private static final String DB_NAME = "alerts.db";
    private static final int DB_VERSION = 1;
    private static final String IFACE_PREFIX = "iface:";

    private static AlertStore instance;

    public static synchronized AlertStore get(@NonNull Context context) {
        if (instance == null) instance = new AlertStore(context.getApplicationContext());
        return instance;
    }

    private AlertStore(Context c) {
        super(c, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE alerts ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "timestamp INTEGER NOT NULL,"
                + "type TEXT NOT NULL,"
                + "severity TEXT NOT NULL,"
                + "title TEXT NOT NULL,"
                + "subtitle TEXT,"
                + "read INTEGER NOT NULL DEFAULT 0,"
                + "resolved INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX idx_alerts_type_resolved ON alerts(type, resolved)");
        db.execSQL("CREATE INDEX idx_alerts_timestamp ON alerts(timestamp)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // لا ترقيات بعد
    }

    /** يضيف تنبيهاً إلا إن وُجد تنبيه غير محلول من نفس النوع. يعيد الجديد أو null. */
    @Nullable
    public synchronized Alert insertIfNoActive(@NonNull String type, @NonNull String severity,
                                               @NonNull String title, @Nullable String subtitle,
                                               long timestamp) {
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.rawQuery("SELECT 1 FROM alerts WHERE type=? AND resolved=0 LIMIT 1",
                new String[]{type});
        try {
            if (c.moveToFirst()) return null;
        } finally {
            c.close();
        }
        ContentValues v = new ContentValues();
        v.put("timestamp", timestamp);
        v.put("type", type);
        v.put("severity", severity);
        v.put("title", title);
        v.put("subtitle", subtitle);
        v.put("read", 0);
        v.put("resolved", 0);
        long id = db.insert("alerts", null, v);
        if (id < 0) return null;
        return new Alert(id, timestamp, type, severity, title, subtitle, false, false);
    }

    /** يعلّم كل التنبيهات غير المحلولة من هذا النوع كمحلولة. */
    public synchronized void resolveType(@NonNull String type) {
        ContentValues v = new ContentValues();
        v.put("resolved", 1);
        getWritableDatabase().update("alerts", v, "type=? AND resolved=0", new String[]{type});
    }

    /** يحلّ تنبيهات النوع الأقدم من الوقت المعطى (للأحداث اللحظية مثل إعادة التشغيل). */
    public synchronized void resolveOlderThan(@NonNull String type, long before) {
        ContentValues v = new ContentValues();
        v.put("resolved", 1);
        getWritableDatabase().update("alerts", v, "type=? AND resolved=0 AND timestamp<?",
                new String[]{type, String.valueOf(before)});
    }

    /** يحلّ تنبيهات الواجهات التي لم تعد في قائمة المتوقفة الآن. */
    public synchronized void resolveInterfacesNotIn(@NonNull Set<String> downNames) {
        SQLiteDatabase db = getWritableDatabase();
        List<String> toResolve = new ArrayList<>();
        Cursor c = db.rawQuery("SELECT type FROM alerts WHERE resolved=0 AND type LIKE 'iface:%'", null);
        try {
            while (c.moveToNext()) {
                String type = c.getString(0);
                if (!downNames.contains(type.substring(IFACE_PREFIX.length()))) toResolve.add(type);
            }
        } finally {
            c.close();
        }
        for (String type : toResolve) resolveType(type);
    }

    @NonNull
    public synchronized List<Alert> listAll(int limit) {
        List<Alert> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,timestamp,type,severity,title,subtitle,read,resolved FROM alerts"
                        + " ORDER BY timestamp DESC, id DESC LIMIT " + Math.max(1, limit), null);
        try {
            while (c.moveToNext()) out.add(fromCursor(c));
        } finally {
            c.close();
        }
        return out;
    }

    /** أحدث تنبيه غير محلول، أو null. */
    @Nullable
    public synchronized Alert latestUnresolved() {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,timestamp,type,severity,title,subtitle,read,resolved FROM alerts"
                        + " WHERE resolved=0 ORDER BY timestamp DESC, id DESC LIMIT 1", null);
        try {
            return c.moveToFirst() ? fromCursor(c) : null;
        } finally {
            c.close();
        }
    }

    /** غير المقروء وغير المحلول (المحلول لا يزعج الجرس؛ الإشعار وصل وقت ظهوره). */
    public synchronized int unreadCount() {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM alerts WHERE read=0 AND resolved=0", null);
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    /** عدد التنبيهات غير المحلولة التي يبدأ نوعها بالبادئة (مثل "iface:"). */
    public synchronized int activeCount(@NonNull String typePrefix) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM alerts WHERE resolved=0 AND substr(type,1,?)=?",
                new String[]{String.valueOf(typePrefix.length()), typePrefix});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    public synchronized void markAllRead() {
        ContentValues v = new ContentValues();
        v.put("read", 1);
        getWritableDatabase().update("alerts", v, "read=0", null);
    }

    /** حذف تلقائي للأقدم (يُستدعى من AlertEngine). */
    public synchronized void pruneOlderThan(long before) {
        getWritableDatabase().delete("alerts", "timestamp<?", new String[]{String.valueOf(before)});
    }

    /** لتسجيل الخروج (الخطوة 8): يمسح كل التنبيهات. */
    public synchronized void clearAll() {
        getWritableDatabase().delete("alerts", null, null);
    }

    private static Alert fromCursor(Cursor c) {
        return new Alert(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3),
                c.getString(4), c.isNull(5) ? null : c.getString(5),
                c.getInt(6) != 0, c.getInt(7) != 0);
    }
}
