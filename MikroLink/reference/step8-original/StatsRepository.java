package com.mikrolink.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Calendar;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * يحسب النسب الحقيقية من جدول العيّنات (الخطوة 5):
 * <ul>
 *   <li>نسبة التشغيل لآخر 24 ساعة.</li>
 *   <li>الزيادة اليومية (+N اليوم).</li>
 *   <li>حالة "مستقرة الآن".</li>
 * </ul>
 * الحساب في خيط خلفي، والنتيجة تعود على الخيط الرئيسي. أي قيمة غير متوفرة تعود null
 * (الواجهة تعرض "--" أو تخفي العنصر، ولا تختلق رقماً).
 */
public final class StatsRepository {

    private static final String TAG = "StatsRepository";

    /** أقل عدد عيّنات لاعتماد النسبة وحالة الاستقرار. */
    public static final int MIN_SAMPLES = 3;

    /** إن كانت أحدث عيّنة أقدم من هذا فلا ندّعي "مستقرة الآن" (بيانات قديمة). */
    public static final long STALE_AFTER_MS = 40L * 60 * 1000;

    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    public enum Stability {
        /** لا تكفي العيّنات أو الأحدث قديمة: لا نعرض حالة. */
        UNKNOWN,
        STABLE,
        PROBLEMS
    }

    public static final class Summary {
        /** 0..100 أو null إن كانت العيّنات أقل من 3. */
        @Nullable
        public final Integer uptimePercent;
        /** الفرق عن أول عيّنة اليوم (قد يكون سالباً أو صفراً) أو null. */
        @Nullable
        public final Integer dailyDelta;
        @NonNull
        public final Stability stability;

        Summary(@Nullable Integer uptimePercent, @Nullable Integer dailyDelta,
                @NonNull Stability stability) {
            this.uptimePercent = uptimePercent;
            this.dailyDelta = dailyDelta;
            this.stability = stability;
        }
    }

    /** تُستدعى على الخيط الرئيسي. */
    public interface Listener {
        void onSummary(@NonNull Summary summary);
    }

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private StatsRepository() {
    }

    /**
     * @param usersNow عدد المتصلين الآن من الأرقام الحية، أو -1 إن لم يكن معروفاً
     *                 (عندها لا تُحسب الزيادة اليومية).
     */
    public static void loadSummary(@NonNull Context context, final int usersNow,
                                   @NonNull final Listener listener) {
        final Context app = context.getApplicationContext();
        IO.execute(new Runnable() {
            @Override
            public void run() {
                Summary summary;
                try {
                    // حالة الواجهات من التنبيهات (لا من عدد الواجهات الخام): المنفذ الفارغ ليس مشكلة
                    int ifaceProblems = AlertStore.get(app).activeCount("iface:");
                    summary = compute(AppDatabase.get(app).sampleDao(),
                            System.currentTimeMillis(), usersNow, ifaceProblems);
                } catch (Throwable t) {
                    Log.w(TAG, "loadSummary failed: " + t.getClass().getSimpleName());
                    summary = new Summary(null, null, Stability.UNKNOWN);
                }
                final Summary result = summary;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        listener.onSummary(result);
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // المخطط (الخطوة 6)
    // ------------------------------------------------------------------

    public enum Period {
        /** آخر 24 ساعة: 12 عموداً، كل عمود ساعتان. */
        TODAY,
        /** آخر 7 أيام (الأقدم أولاً، وآخرها اليوم). */
        WEEK
    }

    public static final class ChartData {
        /** متوسط المتصلين لكل عمود (NaN = لا عيّنات). */
        public final float[] average;
        /** الذروة ناقص المتوسط (0 للأعمدة الفارغة). */
        public final float[] peakExtra;
        /** TODAY: ساعة بداية العمود (0-23). WEEK: Calendar.DAY_OF_WEEK. */
        public final int[] labelKeys;
        /** هل يوجد عمود واحد على الأقل فيه بيانات. */
        public final boolean hasData;

        ChartData(float[] average, float[] peakExtra, int[] labelKeys, boolean hasData) {
            this.average = average;
            this.peakExtra = peakExtra;
            this.labelKeys = labelKeys;
            this.hasData = hasData;
        }
    }

    public interface ChartListener {
        void onChart(@NonNull Period period, @NonNull ChartData data);
    }

    public static void loadChart(@NonNull Context context, @NonNull final Period period,
                                 @NonNull final ChartListener listener) {
        final Context app = context.getApplicationContext();
        IO.execute(new Runnable() {
            @Override
            public void run() {
                ChartData data;
                try {
                    long now = System.currentTimeMillis();
                    long[] b = bounds(now, period);
                    data = chart(AppDatabase.get(app).sampleDao().since(b[0]), b, period);
                } catch (Throwable t) {
                    Log.w(TAG, "loadChart failed: " + t.getClass().getSimpleName());
                    int n = period == Period.WEEK ? 7 : 12;
                    float[] a = new float[n];
                    java.util.Arrays.fill(a, Float.NaN);
                    data = new ChartData(a, new float[n], new int[n], false);
                }
                final ChartData result = data;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        listener.onChart(period, result);
                    }
                });
            }
        });
    }

    /** حدود الأعمدة: n+1 قيمة (بداية كل عمود ثم نهاية الأخير). */
    static long[] bounds(long now, Period period) {
        if (period == Period.WEEK) {
            long[] b = new long[8];
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(startOfDay(now));
            c.add(Calendar.DAY_OF_YEAR, -6);
            for (int i = 0; i < 8; i++) {
                b[i] = c.getTimeInMillis();
                c.add(Calendar.DAY_OF_YEAR, 1);
            }
            return b;
        }
        long[] b = new long[13];
        long len = 2L * 60 * 60 * 1000;
        for (int i = 0; i < 13; i++) b[i] = now - DAY_MS + i * len;
        b[12] = now + 1; // تُحتسب عيّنة اللحظة الحالية
        return b;
    }

    /** المتوسط والذروة لكل عمود من العيّنات المتاحة ذات العدد المعروف فقط. */
    static ChartData chart(@NonNull List<Sample> samples, @NonNull long[] b, @NonNull Period period) {
        int n = b.length - 1;
        float[] sum = new float[n];
        int[] cnt = new int[n];
        float[] max = new float[n];
        for (Sample s : samples) {
            if (!s.reachable || s.connectedUsers < 0) continue;
            for (int i = 0; i < n; i++) {
                if (s.timestamp >= b[i] && s.timestamp < b[i + 1]) {
                    sum[i] += s.connectedUsers;
                    cnt[i]++;
                    max[i] = Math.max(max[i], s.connectedUsers);
                    break;
                }
            }
        }
        float[] avg = new float[n];
        float[] extra = new float[n];
        int[] keys = new int[n];
        boolean any = false;
        Calendar c = Calendar.getInstance();
        for (int i = 0; i < n; i++) {
            c.setTimeInMillis(b[i]);
            keys[i] = period == Period.WEEK ? c.get(Calendar.DAY_OF_WEEK) : c.get(Calendar.HOUR_OF_DAY);
            if (cnt[i] == 0) {
                avg[i] = Float.NaN;
            } else {
                avg[i] = sum[i] / cnt[i];
                extra[i] = Math.max(0f, max[i] - avg[i]);
                any = true;
            }
        }
        return new ChartData(avg, extra, keys, any);
    }

    // ------------------------------------------------------------------
    // الحسابات (دوال ثابتة بسيطة)
    // ------------------------------------------------------------------

    static Summary compute(SampleDao dao, long now, int usersNow, int ifaceProblems) {
        Integer uptime = uptimePercent(dao.since(now - DAY_MS));
        Integer delta = dailyDelta(dao.firstReachableSince(startOfDay(now)), usersNow);
        Stability stability = stability(dao.latestN(MIN_SAMPLES), now, ifaceProblems);
        return new Summary(uptime, delta, stability);
    }

    /**
     * نسبة التشغيل = العيّنات المتاحة ÷ كل العيّنات خلال 24 ساعة (العيّنات المسجّلة كلها صالحة،
     * لأن عيّنات "الجوال بلا إنترنت" لا تُسجَّل أصلاً). أقل من 3 عيّنات: null.
     * لا نُظهر 100% إن وُجدت عيّنة غير متاحة (حتى لا يُخفي التقريب عطلاً صغيراً).
     */
    @Nullable
    static Integer uptimePercent(@NonNull List<Sample> last24h) {
        int total = last24h.size();
        if (total < MIN_SAMPLES) return null;
        int ok = 0;
        for (Sample s : last24h) if (s.reachable) ok++;
        if (ok == total) return 100;
        return Math.min(99, Math.round(ok * 100f / total));
    }

    /** عدد المتصلين الآن ناقص أول عيّنة اليوم. null إن لم تتوفر عيّنة اليوم أو الرقم الحي. */
    @Nullable
    static Integer dailyDelta(@Nullable Sample firstToday, int usersNow) {
        // عيّنة اليوم الأولى قد تكون بلا رقم معروف (-1): لا نحسب فرقاً مختلقاً
        if (firstToday == null || usersNow < 0 || firstToday.connectedUsers < 0) return null;
        return usersNow - firstToday.connectedUsers;
    }

    /**
     * مستقرة الآن = آخر 3 عيّنات متاحة، ولا يوجد تنبيه واجهة متوقفة غير محلول. وإلا "توجد مشاكل".
     *
     * @param latestDesc أحدث العيّنات، الأحدث أولاً
     * @param ifaceProblems عدد تنبيهات الواجهات المتوقفة غير المحلولة (من AlertStore)
     */
    @NonNull
    static Stability stability(@NonNull List<Sample> latestDesc, long now, int ifaceProblems) {
        if (latestDesc.size() < MIN_SAMPLES) return Stability.UNKNOWN;
        Sample latest = latestDesc.get(0);
        if (now - latest.timestamp > STALE_AFTER_MS) return Stability.UNKNOWN;
        for (int i = 0; i < MIN_SAMPLES; i++) {
            if (!latestDesc.get(i).reachable) return Stability.PROBLEMS;
        }
        return ifaceProblems > 0 ? Stability.PROBLEMS : Stability.STABLE;
    }

    /** بداية اليوم المحلي (منتصف الليل). */
    static long startOfDay(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
}
