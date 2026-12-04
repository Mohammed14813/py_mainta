package com.mikrolink.app;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** صف واحد من جدول التنبيهات (الخطوة 7). كائن غير قابل للتعديل. */
public final class Alert {

    public static final String SEV_IMPORTANT = "important";
    public static final String SEV_WARNING = "warning";
    public static final String SEV_INFO = "info";

    public final long id;
    public final long timestamp;
    /** مفتاح النوع (يستخدم أيضاً لمنع التكرار): cpu_high، mem_low، reboot، unreachable، iface:<الاسم>. */
    @NonNull
    public final String type;
    @NonNull
    public final String severity;
    @NonNull
    public final String title;
    /** نص فرعي بلا وقت (الوقت يُحسب عند العرض). */
    @Nullable
    public final String subtitle;
    public final boolean read;
    public final boolean resolved;

    public Alert(long id, long timestamp, @NonNull String type, @NonNull String severity,
                 @NonNull String title, @Nullable String subtitle, boolean read, boolean resolved) {
        this.id = id;
        this.timestamp = timestamp;
        this.type = type;
        this.severity = severity;
        this.title = title;
        this.subtitle = subtitle;
        this.read = read;
        this.resolved = resolved;
    }

    public boolean isImportant() {
        return SEV_IMPORTANT.equals(severity);
    }
}
