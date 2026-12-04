package com.mikrolink.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * محرك التنبيهات (الخطوة 7). يُستدعى بعد كل عيّنة (من SampleRecorder، في خيط خلفي) ويطبّق القواعد:
 * واجهة متوقفة، معالج > 90% في عيّنتين متتاليتين، ذاكرة حرة < 10%، إعادة تشغيل، وميكروتك غير متاح
 * لعيّنتين متتاليتين. لا يكرر تنبيهاً غير محلول، ويحلّ التنبيه تلقائياً عند زوال السبب.
 *
 * حالة "المتتاليتين" وآخر uptime تُحفظ في SharedPreferences (لا تحتاج تغيير جدول العيّنات).
 * تُستدعى فقط عند وجود عيّنة مسجّلة، وعيّنة "الجوال بلا إنترنت" لا تُسجَّل أصلاً فلا تصل هنا.
 */
public final class AlertEngine {

    private static final String TAG = "AlertEngine";
    private static final String PREFS = "mikrolink_alert_state";
    private static final String K_UNREACH = "unreachable_streak";
    private static final String K_CPU = "cpu_high_streak";
    private static final String K_UPTIME = "last_uptime_s";
    private static final String K_UPTIME_TS = "last_uptime_ts";
    private static final String K_RUNNING = "running_interfaces";
    /** هامش لتقلّب التوقيت عند مقارنة uptime (ثوانٍ). */
    private static final long REBOOT_TOLERANCE_S = 120;

    public static final int CPU_THRESHOLD = 90;
    public static final int MEM_FREE_MIN_PERCENT = 10;
    public static final int STREAK_REQUIRED = 2;
    private static final long REBOOT_RESOLVE_MS = 60L * 60 * 1000;
    private static final long RETENTION_MS = 30L * 24 * 60 * 60 * 1000;

    static final String TYPE_CPU = "cpu_high";
    static final String TYPE_MEM = "mem_low";
    static final String TYPE_REBOOT = "reboot";
    static final String TYPE_UNREACHABLE = "unreachable";
    static final String TYPE_IFACE_PREFIX = "iface:";

    /** لقطة العيّنة التي يقيّمها المحرك. القيم المجهولة = -1. */
    public static final class Input {
        public final long timestamp;
        /** false = فشل الوصول إلى الميكروتك (مع وجود إنترنت في الجوال). */
        public final boolean reachable;
        public final int cpuLoad;
        public final long freeMemory;
        public final long totalMemory;
        public final long uptimeSeconds;
        /** false = لم نستطع قراءة الواجهات (لا نحلّ ولا ننشئ تنبيهات واجهات). */
        public final boolean interfacesKnown;
        /** مفعّلة لكنها غير شغالة الآن. */
        @NonNull
        public final List<String> downInterfaces;
        /** مفعّلة وشغالة الآن (لمعرفة أن الواجهة كانت تعمل قبل أن تتوقف). */
        @NonNull
        public final List<String> runningInterfaces;

        public Input(long timestamp, boolean reachable, int cpuLoad, long freeMemory, long totalMemory,
                     long uptimeSeconds, boolean interfacesKnown, @Nullable List<String> downInterfaces,
                     @Nullable List<String> runningInterfaces) {
            this.timestamp = timestamp;
            this.reachable = reachable;
            this.cpuLoad = cpuLoad;
            this.freeMemory = freeMemory;
            this.totalMemory = totalMemory;
            this.uptimeSeconds = uptimeSeconds;
            this.interfacesKnown = interfacesKnown;
            this.downInterfaces = downInterfaces == null
                    ? Collections.<String>emptyList() : downInterfaces;
            this.runningInterfaces = runningInterfaces == null
                    ? Collections.<String>emptyList() : runningInterfaces;
        }
    }

    private AlertEngine() {
    }

    /** عيّنة "الميكروتك غير متاح" (مع وجود إنترنت في الجوال). */
    @NonNull
    public static Input unreachable(long timestamp) {
        return new Input(timestamp, false, -1, -1, -1, -1, false, null, null);
    }

    /**
     * يبني المدخل من ردود RouterOS الخام:
     * resource = أول صف من /system/resource/print (cpu-load، free-memory، total-memory، uptime)،
     * interfaces = صفوف /interface/print (name، running، disabled). أيّ منهما null = غير معروف.
     */
    @NonNull
    public static Input fromSnapshot(long timestamp, @Nullable Map<String, String> resource,
                                     @Nullable List<Map<String, String>> interfaces) {
        int cpu = -1;
        long free = -1, total = -1, uptime = -1;
        if (resource != null) {
            cpu = (int) parseLong(resource.get("cpu-load"));
            free = parseLong(resource.get("free-memory"));
            total = parseLong(resource.get("total-memory"));
            uptime = parseUptimeSeconds(resource.get("uptime"));
        }
        List<String> down = new ArrayList<>();
        List<String> running = new ArrayList<>();
        if (interfaces != null) {
            for (Map<String, String> row : interfaces) {
                String name = row.get("name");
                if (name == null || name.isEmpty()) continue;
                if (!isFalse(row.get("disabled"))) continue; // معطّلة يدوياً: ليست عطلاً
                if (isFalse(row.get("running"))) down.add(name);
                else running.add(name);
            }
        }
        return new Input(timestamp, true, cpu, free, total, uptime, interfaces != null, down, running);
    }

    /**
     * يقيّم العيّنة وينشئ/يحلّ التنبيهات ويرسل إشعارات النظام للجديد منها.
     * يحجب الخيط: يُستدعى من خيط خلفي فقط. يعيد التنبيهات الجديدة (قد تكون فارغة).
     */
    @NonNull
    public static synchronized List<Alert> onSample(@NonNull Context context, @NonNull Input in) {
        List<Alert> created = new ArrayList<>();
        try {
            Context app = context.getApplicationContext();
            AlertStore store = AlertStore.get(app);
            SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            SharedPreferences.Editor ed = sp.edit();

            store.pruneOlderThan(System.currentTimeMillis() - RETENTION_MS);

            if (!in.reachable) {
                int streak = sp.getInt(K_UNREACH, 0) + 1;
                ed.putInt(K_UNREACH, streak);
                if (streak >= STREAK_REQUIRED) {
                    add(created, store.insertIfNoActive(TYPE_UNREACHABLE, Alert.SEV_IMPORTANT,
                            app.getString(R.string.alert_title_unreachable),
                            app.getString(R.string.alert_sub_unreachable), in.timestamp));
                }
                // بقية القواعد تحتاج بيانات الجهاز: لا نقيّمها ولا نحلّ شيئاً الآن
            } else {
                ed.putInt(K_UNREACH, 0);
                store.resolveType(TYPE_UNREACHABLE);

                // --- المعالج ---
                if (in.cpuLoad >= 0) {
                    int s = in.cpuLoad > CPU_THRESHOLD ? sp.getInt(K_CPU, 0) + 1 : 0;
                    ed.putInt(K_CPU, s);
                    if (s >= STREAK_REQUIRED) {
                        add(created, store.insertIfNoActive(TYPE_CPU, Alert.SEV_WARNING,
                                app.getString(R.string.alert_title_cpu),
                                app.getString(R.string.alert_sub_cpu, in.cpuLoad), in.timestamp));
                    } else if (in.cpuLoad <= CPU_THRESHOLD) {
                        store.resolveType(TYPE_CPU);
                    }
                }

                // --- الذاكرة الحرة ---
                if (in.totalMemory > 0 && in.freeMemory >= 0) {
                    if (in.freeMemory * 100 < in.totalMemory * MEM_FREE_MIN_PERCENT) {
                        int pct = (int) (in.freeMemory * 100 / in.totalMemory);
                        add(created, store.insertIfNoActive(TYPE_MEM, Alert.SEV_WARNING,
                                app.getString(R.string.alert_title_mem),
                                app.getString(R.string.alert_sub_mem, pct), in.timestamp));
                    } else {
                        store.resolveType(TYPE_MEM);
                    }
                }

                // --- إعادة التشغيل: uptime أقل من السابق ---
                if (in.uptimeSeconds >= 0) {
                    long last = sp.getLong(K_UPTIME, -1);
                    long lastTs = sp.getLong(K_UPTIME_TS, -1);
                    // المتوقع = uptime السابق + الزمن المنقضي. أقل منه بهامش = أُعيد التشغيل (حتى لو طال الفاصل)
                    long elapsed = lastTs >= 0 ? Math.max(0, (in.timestamp - lastTs) / 1000) : 0;
                    if (last >= 0 && lastTs >= 0 && in.uptimeSeconds + REBOOT_TOLERANCE_S < last + elapsed) {
                        add(created, store.insertIfNoActive(TYPE_REBOOT, Alert.SEV_WARNING,
                                app.getString(R.string.alert_title_reboot),
                                app.getString(R.string.alert_sub_reboot), in.timestamp));
                    }
                    ed.putLong(K_UPTIME, in.uptimeSeconds);
                    ed.putLong(K_UPTIME_TS, in.timestamp);
                }
                // حدث لحظي: نعتبره محلولاً بعد ساعة
                store.resolveOlderThan(TYPE_REBOOT, in.timestamp - REBOOT_RESOLVE_MS);

                // --- الواجهات المتوقفة ---
                if (in.interfacesKnown) {
                    // نُنبّه فقط للواجهة التي رأيناها شغالة ثم توقفت (المنفذ الفارغ بلا كابل ليس عطلاً)
                    Set<String> down = new HashSet<>(in.downInterfaces);
                    Set<String> prevRunning = new HashSet<>(
                            sp.getStringSet(K_RUNNING, Collections.<String>emptySet()));
                    for (String name : in.downInterfaces) {
                        if (!prevRunning.contains(name)) continue;
                        add(created, store.insertIfNoActive(TYPE_IFACE_PREFIX + name, Alert.SEV_IMPORTANT,
                                app.getString(R.string.alert_title_iface), name, in.timestamp));
                    }
                    store.resolveInterfacesNotIn(down);
                    Set<String> next = new HashSet<>(in.runningInterfaces);
                    for (String n : prevRunning) if (down.contains(n)) next.add(n); // تبقى "معروفة" حتى تعود
                    ed.putStringSet(K_RUNNING, next);
                }
            }
            ed.apply();

            for (Alert a : created) AlertNotifier.notifyNew(app, a);
        } catch (Throwable t) {
            Log.w(TAG, "onSample failed: " + t.getClass().getSimpleName());
        }
        return created;
    }

    /** لتسجيل الخروج (الخطوة 8): ينسى عدّادات المتتاليتين وآخر uptime. */
    public static synchronized void resetState(@NonNull Context context) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(K_UNREACH).remove(K_CPU).remove(K_UPTIME).remove(K_UPTIME_TS).remove(K_RUNNING).apply();
    }

    private static void add(List<Alert> list, @Nullable Alert a) {
        if (a != null) list.add(a);
    }

    private static boolean isFalse(@Nullable String v) {
        return v != null && (v.equalsIgnoreCase("false") || v.equalsIgnoreCase("no"));
    }

    private static long parseLong(@Nullable String v) {
        if (v == null) return -1;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static final Pattern UPTIME_UNITS = Pattern.compile("(\\d+)([wdhms])");
    private static final Pattern UPTIME_CLOCK = Pattern.compile("(\\d+):(\\d+):(\\d+)");

    /** يقرأ صيغ RouterOS مثل 1w2d3h4m5s أو 3h4m5s أو 1d03:04:05. -1 إن تعذّر. */
    static long parseUptimeSeconds(@Nullable String v) {
        if (v == null || v.trim().isEmpty()) return -1;
        long total = 0;
        boolean found = false;
        String rest = v.trim();
        Matcher clock = UPTIME_CLOCK.matcher(rest);
        if (clock.find()) {
            total += Long.parseLong(clock.group(1)) * 3600 + Long.parseLong(clock.group(2)) * 60
                    + Long.parseLong(clock.group(3));
            found = true;
            rest = rest.substring(0, clock.start());
        }
        Matcher m = UPTIME_UNITS.matcher(rest);
        while (m.find()) {
            long n = Long.parseLong(m.group(1));
            switch (m.group(2).charAt(0)) {
                case 'w': total += n * 604800; break;
                case 'd': total += n * 86400; break;
                case 'h': total += n * 3600; break;
                case 'm': total += n * 60; break;
                default: total += n; break;
            }
            found = true;
        }
        return found ? total : -1;
    }
}
