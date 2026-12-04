package com.mikrolink.app;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.snackbar.Snackbar;

/**
 * الشاشة الرئيسية (الخطوة 4):
 * - المستخدمون المتصلون والصناديق العاملة من الميكروتك مباشرة (لا أرقام تجريبية).
 * - تحديث تلقائي كل 15 ثانية أثناء ظهور الشاشة فقط + سحب للأسفل للتحديث اليدوي.
 * - تحميل: "..." ، خطأ أو انقطاع: "--" (وليس 0).
 * - شريط أحمر عند انقطاع الاتصال + إعادة اتصال تلقائية كل 10 ثوانٍ (3 محاولات)
 *   + زر "إعادة الاتصال" + زر العودة إلى SplashActivity عند الفشل النهائي.
 * - اسم جهاز الميكروتك (identity) في الهيدر.
 *
 * الخطوة 5: سجلّ العيّنات:
 * - تسجيل عيّنة كل 5 دقائق أثناء ظهور الشاشة (والعامل يسجّل في الخلفية كل 15 دقيقة).
 * - نسبة التشغيل و+N اليوم و"مستقرة الآن" تُحسب من العيّنات المسجّلة (أو تُخفى/"--").
 *
 * الخطوة 6: المخطط الحقيقي (متوسط المتصلين + الذروة) لليوم أو الأسبوع.
 *
 * الخطوة 7: التنبيهات الحقيقية:
 * - بطاقة التنبيه = أحدث تنبيه غير محلول من AlertStore، أو "كل شيء يعمل بشكل طبيعي"
 *   (فقط والاتصال سليم؛ عند الانقطاع نعرض "لا يمكن التحقق" بدل ادّعاء السلامة).
 * - رقم الجرس = عدد التنبيهات غير المقروءة (يختفي عند 0).
 * - الضغط على الجرس أو البطاقة يفتح AlertsActivity.
 * - طلب صلاحية الإشعارات (Android 13+) مرة واحدة بعد أول دخول ناجح.
 */
public class MainActivity extends AppCompatActivity {

    private static final long REFRESH_INTERVAL_MS = 15_000L;
    private static final long RECONNECT_INTERVAL_MS = 10_000L;
    private static final int MAX_RECONNECT_ATTEMPTS = 3;
    /** تسجيل عيّنة في الواجهة كل 5 دقائق (SampleRecorder يمنع التكرار القريب). */
    private static final long SAMPLE_INTERVAL_MS = 5 * 60_000L;

    /** OK: متصل. LOST: منقطع ونحاول تلقائياً. FAILED: فشلت المحاولات (أو لا بيانات محفوظة). */
    private enum LinkState {OK, LOST, FAILED}

    private final Handler handler = new Handler(Looper.getMainLooper());

    // الواجهة
    private View rootMain, headerMain, bottomNav;
    private SwipeRefreshLayout swipe;
    private TextView tvUserName, tvDeviceName, tvConnectedUsers, tvActiveBoxes;
    private View layoutConnectionBar, btnReconnect, btnBackToSplash;
    private TextView tvConnDetail;
    private ProgressBar progressConn;
    // الخطوة 5
    private TextView tvConnectedUsersDelta, tvActiveBoxesStatus, tvUptimeLabel, tvUptimePercent;
    private ProgressBar progressUptime;
    // الخطوة 6
    private BarChartView barChart;
    private TextView tvChartEmpty, tvActivityPeriod, tvLegendOnline, tvLegendOffline;
    private View layoutLegend;
    private StatsRepository.Period period = StatsRepository.Period.TODAY;
    private int chartGeneration = 0;
    // الخطوة 7
    private View cardAlert, flNotification;
    private TextView tvAlertTitle, tvAlertSub, tvAlertBadge, tvBadgeCount;
    private View ivAlertIcon; // قد لا يكون ImageView في التخطيط: نتحقق عند الاستخدام
    @Nullable
    private AlertRepository.Home lastHome;
    private int alertsGeneration = 0;
    private static final String ALERT_PREFS = "mikrolink_alert_state";
    private static final String KEY_NOTIF_ASKED = "notif_permission_asked";
    private final ActivityResultLauncher<String> notifPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                // لا شيء: AlertNotifier يتحقق من الصلاحية عند كل إشعار
            });

    // الحالة
    private LinkState linkState = LinkState.OK;
    private boolean resumed = false;
    private boolean loading = false;        // طلب تحديث جارٍ
    private boolean hasData = false;        // عُرضت أرقام حقيقية سابقاً
    private int generation = 0;             // لإبطال ردود قديمة بعد انقطاع/إعادة اتصال
    private int identityGeneration = 0;
    private int summaryGeneration = 0;
    private int currentUsers = -1;          // آخر عدد متصلين حي (-1 = غير معروف)

    private boolean connecting = false;     // محاولة إعادة اتصال جارية
    private boolean manualAttempt = false;
    private boolean missingCreds = false;
    private int attemptsDone = 0;

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            refresh();
        }
    };

    private final Runnable sampleTask = new Runnable() {
        @Override
        public void run() {
            sampleNowIfDue();
            scheduleNextSample();
        }
    };

    private final Runnable reconnectTask = new Runnable() {
        @Override
        public void run() {
            tryReconnect(false);
        }
    };

    // ------------------------------------------------------------------
    // دورة الحياة
    // ------------------------------------------------------------------

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        setContentView(R.layout.activity_main);
        // الشريط السفلي أبيض: أيقونات شريط التنقل داكنة
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightNavigationBars(true);

        bindViews();
        applyInsets();
        setupHeader();
        setupSwipe();
        setupConnectionBar();
        setupNavigation();
        setupChart();
        setupAlerts();

        showValuesLoading();
        renderSummary(null);
        renderBar();
        renderAlerts();
        loadIdentity();

        // بدء تسجيل العيّنات في الخلفية بعد أول دخول ناجح (الوصول إلى هنا يعني نجاح الاتصال).
        // آمن للتكرار: لا يعيد الجدولة إن كان العامل مجدولاً.
        SampleScheduler.start(getApplicationContext());
        reloadSummary();
        reloadAlerts();
        maybeAskNotificationPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        AlertNotifier.setAppVisible(true);
        reloadAlerts();
        reloadChart(); // قد يكون العامل سجّل عيّنات أثناء غيابنا
        switch (linkState) {
            case OK:
                handler.removeCallbacks(refreshTask);
                refresh();
                startSampling();
                break;
            case LOST:
                scheduleReconnect();
                break;
            case FAILED:
            default:
                renderBar();
                break;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // التحديث التلقائي أثناء ظهور الشاشة فقط
        resumed = false;
        AlertNotifier.setAppVisible(false);
        handler.removeCallbacks(refreshTask);
        handler.removeCallbacks(reconnectTask);
        handler.removeCallbacks(sampleTask);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
    }

    // ------------------------------------------------------------------
    // تهيئة الواجهة
    // ------------------------------------------------------------------

    private void bindViews() {
        rootMain = findViewById(R.id.rootMain);
        headerMain = findViewById(R.id.headerMain);
        bottomNav = findViewById(R.id.bottomNav);
        swipe = findViewById(R.id.swipeRefresh);
        tvUserName = findViewById(R.id.tvUserName);
        tvDeviceName = findViewById(R.id.tvDeviceName);
        tvConnectedUsers = findViewById(R.id.tvConnectedUsers);
        tvActiveBoxes = findViewById(R.id.tvActiveBoxes);
        layoutConnectionBar = findViewById(R.id.layoutConnectionBar);
        tvConnDetail = findViewById(R.id.tvConnDetail);
        progressConn = findViewById(R.id.progressConn);
        tvConnectedUsersDelta = findViewById(R.id.tvConnectedUsersDelta);
        tvActiveBoxesStatus = findViewById(R.id.tvActiveBoxesStatus);
        tvUptimeLabel = findViewById(R.id.tvUptimeLabel);
        tvUptimePercent = findViewById(R.id.tvUptimePercent);
        progressUptime = findViewById(R.id.progressUptime);
        barChart = findViewById(R.id.barChart);
        tvChartEmpty = findViewById(R.id.tvChartEmpty);
        tvActivityPeriod = findViewById(R.id.tvActivityPeriod);
        tvLegendOnline = findViewById(R.id.tvLegendOnline);
        tvLegendOffline = findViewById(R.id.tvLegendOffline);
        layoutLegend = findViewById(R.id.layoutLegend);
        btnReconnect = findViewById(R.id.btnReconnect);
        btnBackToSplash = findViewById(R.id.btnBackToSplash);
        cardAlert = findViewById(R.id.cardAlert);
        flNotification = findViewById(R.id.flNotification);
        tvAlertTitle = findViewById(R.id.tvAlertTitle);
        tvAlertSub = findViewById(R.id.tvAlertSub);
        tvAlertBadge = findViewById(R.id.tvAlertBadge);
        tvBadgeCount = findViewById(R.id.tvBadgeCount);
        ivAlertIcon = findViewById(R.id.ivAlertIcon);
    }

    private void applyInsets() {
        final int headerTop = headerMain.getPaddingTop();
        final int navBottom = bottomNav.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(rootMain, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, 0);
            headerMain.setPaddingRelative(headerMain.getPaddingStart(), headerTop + bars.top,
                    headerMain.getPaddingEnd(), headerMain.getPaddingBottom());
            bottomNav.setPaddingRelative(bottomNav.getPaddingStart(), bottomNav.getPaddingTop(),
                    bottomNav.getPaddingEnd(), navBottom + bars.bottom);
            return windowInsets;
        });
    }

    private void setupHeader() {
        // اسم المستخدم = اسم الدخول إلى الميكروتك
        String user = SessionManager.getInstance(this).getUsername();
        tvUserName.setText(user == null || user.isEmpty() ? getString(R.string.value_unavailable) : user);
    }

    private void setupSwipe() {
        swipe.setColorSchemeResources(R.color.primary_blue);
        swipe.setOnRefreshListener(() -> {
            if (linkState == LinkState.OK) {
                handler.removeCallbacks(refreshTask);
                if (loading) return; // الطلب الجاري سيوقف المؤشر عند انتهائه
                refresh();
            } else {
                // منقطع: السحب يحاول إعادة الاتصال يدوياً
                swipe.setRefreshing(false);
                if (!connecting) tryReconnect(true);
            }
        });
    }

    private void setupConnectionBar() {
        btnReconnect.setOnClickListener(v -> {
            handler.removeCallbacks(reconnectTask);
            tryReconnect(true);
        });
        btnBackToSplash.setOnClickListener(v -> backToSplash());
    }

    private void setupNavigation() {
        findViewById(R.id.navHome).setOnClickListener(v -> {
            // نحن في الرئيسية أصلاً
        });
        findViewById(R.id.navSettings).setOnClickListener(
                v -> startActivity(new Intent(this, SettingsActivity.class)));

        View.OnClickListener comingSoon = v -> Snackbar
                .make(rootMain, R.string.coming_soon, Snackbar.LENGTH_SHORT)
                .setAnchorView(bottomNav)
                .show();
        int[] ids = {R.id.navSearch, R.id.navSupport, R.id.navAdd,
                R.id.tvViewAll, R.id.cardActionDebts, R.id.cardActionCards,
                R.id.cardActionPages, R.id.cardActionScan};
        for (int id : ids) {
            View view = findViewById(id);
            if (view != null) view.setOnClickListener(comingSoon);
        }
    }

    // ------------------------------------------------------------------
    // التحديث
    // ------------------------------------------------------------------

    private void refresh() {
        if (isGone() || loading || linkState != LinkState.OK) return;

        if (!ConnectionManager.getInstance().isConnected()) {
            onConnectionLost();
            return;
        }

        loading = true;
        final int gen = ++generation;
        // "..." فقط إن لم يكن لدينا رقم سابق (حتى لا يومض الرقم كل 15 ثانية)
        if (!hasData) showValuesLoading();

        RouterApi.fetchHotspotStats(new ConnectionManager.Callback<RouterApi.HotspotStats>() {
            @Override
            public void onSuccess(RouterApi.HotspotStats stats) {
                if (gen != generation || isGone()) return;
                loading = false;
                swipe.setRefreshing(false);
                hasData = true;
                currentUsers = stats.connectedUsers;
                renderStats(stats);
                reloadSummary();
                reloadAlerts(); // يحدّث "قبل X" وأي تنبيه جديد من العامل
                scheduleRefresh();
            }

            @Override
            public void onError(Exception error) {
                if (gen != generation || isGone()) return;
                loading = false;
                swipe.setRefreshing(false);

                if (ConnectionErrorMessages.isCancelled(error)) {
                    scheduleRefresh();
                } else if (error instanceof RouterOsTrapException) {
                    // الاتصال سليم لكن الأمر مرفوض (صلاحيات) أو خدمة الهوت سبوت غير موجودة
                    hasData = false;
                    currentUsers = -1;
                    showValuesUnavailable();
                    reloadSummary();
                    scheduleRefresh();
                } else {
                    onConnectionLost();
                }
            }
        });
    }

    private void scheduleRefresh() {
        handler.removeCallbacks(refreshTask);
        if (resumed && linkState == LinkState.OK && !isGone()) {
            handler.postDelayed(refreshTask, REFRESH_INTERVAL_MS);
        }
    }

    private void loadIdentity() {
        final int gen = ++identityGeneration;
        setDeviceName(getString(R.string.value_loading));
        RouterApi.fetchIdentity(new ConnectionManager.Callback<String>() {
            @Override
            public void onSuccess(String name) {
                if (gen != identityGeneration || isGone()) return;
                setDeviceName(name == null || name.isEmpty()
                        ? getString(R.string.value_unavailable) : name);
            }

            @Override
            public void onError(Exception error) {
                if (gen != identityGeneration || isGone()) return;
                // فشل جلب الاسم (صلاحيات أو انقطاع): الانقطاع تكتشفه دورة التحديث
                setDeviceName(getString(R.string.value_unavailable));
            }
        });
    }

    private void setDeviceName(String value) {
        tvDeviceName.setText(getString(R.string.header_device_format, value));
    }

    // ------------------------------------------------------------------
    // عرض الأرقام
    // ------------------------------------------------------------------

    private void showValuesLoading() {
        tvConnectedUsers.setText(R.string.value_loading);
        tvActiveBoxes.setText(R.string.value_loading);
    }

    private void showValuesUnavailable() {
        tvConnectedUsers.setText(R.string.value_unavailable);
        tvActiveBoxes.setText(R.string.value_unavailable);
    }

    private void renderStats(RouterApi.HotspotStats stats) {
        tvConnectedUsers.setText(String.valueOf(stats.connectedUsers));
        // -1 = لم نستطع حساب الصناديق (صلاحيات): "--" وليس 0
        tvActiveBoxes.setText(stats.activeBoxes >= 0
                ? String.valueOf(stats.activeBoxes) : getString(R.string.value_unavailable));
    }

    // ------------------------------------------------------------------
    // سجلّ العيّنات والنسب الحقيقية (الخطوة 5)
    // ------------------------------------------------------------------

    /** يبدأ دورة التسجيل: عيّنة الآن (إن استحقت) ثم كل 5 دقائق أثناء ظهور الشاشة. */
    private void startSampling() {
        handler.removeCallbacks(sampleTask);
        sampleNowIfDue();
        scheduleNextSample();
    }

    private void scheduleNextSample() {
        handler.removeCallbacks(sampleTask);
        if (resumed && linkState == LinkState.OK && !isGone()) {
            handler.postDelayed(sampleTask, SAMPLE_INTERVAL_MS);
        }
    }

    private void sampleNowIfDue() {
        if (!resumed || linkState != LinkState.OK || isGone()) return;
        SampleRecorder.takeSampleIfDue(getApplicationContext(), SampleRecorder.MIN_SPACING_MS,
                new SampleRecorder.Listener() {
                    @Override
                    public void onDone(@NonNull SampleRecorder.Outcome outcome) {
                        if (!isGone() && outcome != SampleRecorder.Outcome.SKIPPED) {
                            reloadSummary();
                            reloadChart();
                            reloadAlerts();
                        }
                    }
                });
    }

    private void setupChart() {
        applyPeriodLabel();
        tvActivityPeriod.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, v);
            menu.getMenu().add(0, 1, 0, R.string.period_today);
            menu.getMenu().add(0, 2, 1, R.string.period_week);
            menu.setOnMenuItemClickListener(item -> {
                StatsRepository.Period p = item.getItemId() == 2
                        ? StatsRepository.Period.WEEK : StatsRepository.Period.TODAY;
                if (p != period) {
                    period = p;
                    applyPeriodLabel();
                    reloadChart();
                }
                return true;
            });
            menu.show();
        });
        // المفتاح يصدق على ما يُعرض: ● متوسط المتصلين، ● الذروة
        tvLegendOnline.setText(legendText(R.string.legend_avg, R.color.primary_blue));
        tvLegendOffline.setText(legendText(R.string.legend_peak, R.color.cyan));
    }

    private void applyPeriodLabel() {
        tvActivityPeriod.setText(getString(R.string.period_dropdown, getString(
                period == StatsRepository.Period.WEEK ? R.string.period_week : R.string.period_today)));
    }

    private CharSequence legendText(int textRes, int colorRes) {
        SpannableString sp = new SpannableString("● " + getString(textRes));
        sp.setSpan(new ForegroundColorSpan(ContextCompat.getColor(this, colorRes)),
                0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sp;
    }

    private void reloadChart() {
        final int gen = ++chartGeneration;
        StatsRepository.loadChart(getApplicationContext(), period, new StatsRepository.ChartListener() {
            @Override
            public void onChart(@NonNull StatsRepository.Period p, @NonNull StatsRepository.ChartData data) {
                if (gen != chartGeneration || isGone()) return;
                renderChart(p, data);
            }
        });
    }

    private void renderChart(StatsRepository.Period p, StatsRepository.ChartData data) {
        if (!data.hasData) {
            // لا عيّنات في هذه الفترة: لا أعمدة وهمية
            barChart.setVisibility(View.GONE);
            layoutLegend.setVisibility(View.GONE);
            tvChartEmpty.setVisibility(View.VISIBLE);
            return;
        }
        String[] labels = new String[data.labelKeys.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = p == StatsRepository.Period.WEEK
                    ? dayShortName(data.labelKeys[i])
                    : getString(R.string.hour_label, data.labelKeys[i]);
        }
        barChart.setLabels(labels);
        barChart.setData(data.average, data.peakExtra);
        tvChartEmpty.setVisibility(View.GONE);
        barChart.setVisibility(View.VISIBLE);
        layoutLegend.setVisibility(View.VISIBLE);
    }

    private String dayShortName(int calendarDay) {
        int res;
        switch (calendarDay) {
            case java.util.Calendar.SATURDAY: res = R.string.day_sat; break;
            case java.util.Calendar.SUNDAY: res = R.string.day_sun; break;
            case java.util.Calendar.MONDAY: res = R.string.day_mon; break;
            case java.util.Calendar.TUESDAY: res = R.string.day_tue; break;
            case java.util.Calendar.WEDNESDAY: res = R.string.day_wed; break;
            case java.util.Calendar.THURSDAY: res = R.string.day_thu; break;
            default: res = R.string.day_fri; break;
        }
        return getString(res);
    }

    /** يعيد حساب النسب من قاعدة البيانات (خيط خلفي) ويعرضها. */
    private void reloadSummary() {
        final int gen = ++summaryGeneration;
        StatsRepository.loadSummary(getApplicationContext(), currentUsers,
                new StatsRepository.Listener() {
                    @Override
                    public void onSummary(@NonNull StatsRepository.Summary summary) {
                        if (gen != summaryGeneration || isGone()) return;
                        renderSummary(summary);
                    }
                });
    }

    /** null = لا بيانات بعد (حالة فارغة صادقة). */
    private void renderSummary(StatsRepository.Summary s) {
        // --- نسبة التشغيل ---
        Integer uptime = s == null ? null : s.uptimePercent;
        if (uptime == null) {
            tvUptimePercent.setText(R.string.value_unavailable);
            tvUptimeLabel.setText(R.string.uptime_rate_collecting);
            progressUptime.setProgress(0);
        } else {
            tvUptimePercent.setText(getString(R.string.percent_format, uptime));
            tvUptimeLabel.setText(R.string.uptime_rate);
            progressUptime.setProgress(uptime);
        }

        // --- +N اليوم (تُخفى إن لم تتوفر عيّنة اليوم أو الرقم الحي) ---
        Integer delta = (s == null || linkState != LinkState.OK) ? null : s.dailyDelta;
        if (delta == null) {
            tvConnectedUsersDelta.setVisibility(View.GONE);
        } else {
            String signed = delta > 0 ? "+" + delta : String.valueOf(delta); // السالب فيه "-" أصلاً
            tvConnectedUsersDelta.setText(getString(R.string.delta_today, signed));
            int colorRes = delta > 0 ? R.color.success
                    : delta < 0 ? R.color.danger : R.color.text_secondary;
            tvConnectedUsersDelta.setTextColor(ContextCompat.getColor(this, colorRes));
            tvConnectedUsersDelta.setVisibility(View.VISIBLE);
        }

        // --- مستقرة الآن / توجد مشاكل (تُخفى عند عدم كفاية العيّنات أو انقطاع الاتصال) ---
        StatsRepository.Stability st = (s == null || linkState != LinkState.OK)
                ? StatsRepository.Stability.UNKNOWN : s.stability;
        if (st == StatsRepository.Stability.STABLE) {
            tvActiveBoxesStatus.setText(R.string.status_stable);
            tvActiveBoxesStatus.setTextColor(ContextCompat.getColor(this, R.color.success));
            tvActiveBoxesStatus.setVisibility(View.VISIBLE);
        } else if (st == StatsRepository.Stability.PROBLEMS) {
            tvActiveBoxesStatus.setText(R.string.status_problems);
            tvActiveBoxesStatus.setTextColor(ContextCompat.getColor(this, R.color.danger));
            tvActiveBoxesStatus.setVisibility(View.VISIBLE);
        } else {
            tvActiveBoxesStatus.setVisibility(View.GONE);
        }
    }

    // ------------------------------------------------------------------
    // التنبيهات الحقيقية (الخطوة 7)
    // ------------------------------------------------------------------

    private void setupAlerts() {
        View.OnClickListener open = v -> startActivity(new Intent(this, AlertsActivity.class));
        flNotification.setOnClickListener(open);
        cardAlert.setOnClickListener(open);
        // لا نعرض شيئاً قبل أول قراءة من قاعدة التنبيهات (لا نص تجريبي من التخطيط)
        cardAlert.setVisibility(View.GONE);
        tvBadgeCount.setVisibility(View.GONE);
    }

    private void reloadAlerts() {
        final int gen = ++alertsGeneration;
        AlertRepository.loadHome(getApplicationContext(), new AlertRepository.HomeListener() {
            @Override
            public void onHome(@NonNull AlertRepository.Home home) {
                if (gen != alertsGeneration || isGone()) return;
                lastHome = home;
                renderAlerts();
            }
        });
    }

    /** يرسم الجرس والبطاقة من آخر قراءة (lastHome) وحالة الاتصال الحالية. */
    private void renderAlerts() {
        AlertRepository.Home home = lastHome;
        if (home == null) {
            cardAlert.setVisibility(View.GONE);
            tvBadgeCount.setVisibility(View.GONE);
            return;
        }

        // --- رقم الجرس ---
        if (home.unread > 0) {
            tvBadgeCount.setText(home.unread > 99 ? getString(R.string.badge_overflow)
                    : String.valueOf(home.unread));
            tvBadgeCount.setVisibility(View.VISIBLE);
        } else {
            tvBadgeCount.setVisibility(View.GONE);
        }

        // --- البطاقة ---
        cardAlert.setVisibility(View.VISIBLE);
        Alert a = home.latest;
        if (a != null) {
            tvAlertTitle.setText(a.title);
            tvAlertSub.setText(AlertFormat.subtitleWithTime(this, a, System.currentTimeMillis()));
            tvAlertBadge.setText(R.string.alert_important);
            tvAlertBadge.setVisibility(a.isImportant() ? View.VISIBLE : View.GONE);
            if (a.isImportant()) {
                styleAlertCard(R.color.danger_light, R.color.danger, R.drawable.ic_alert_triangle);
            } else if (Alert.SEV_WARNING.equals(a.severity)) {
                styleAlertCard(R.color.alert_warning_light, R.color.alert_warning, R.drawable.ic_alert_triangle);
            } else {
                styleAlertCard(R.color.alert_neutral_light, R.color.primary_blue, R.drawable.ic_alert_info);
            }
        } else if (linkState == LinkState.OK) {
            tvAlertTitle.setText(R.string.alert_all_ok);
            tvAlertSub.setText(R.string.alert_all_ok_sub);
            tvAlertBadge.setVisibility(View.GONE);
            styleAlertCard(R.color.alert_success_light, R.color.success, R.drawable.ic_alert_ok);
        } else {
            // منقطعون: لا نقول "كل شيء طبيعي" لأننا لا نستطيع التحقق
            tvAlertTitle.setText(R.string.alert_unknown_state);
            tvAlertSub.setText(R.string.alert_unknown_state_sub);
            tvAlertBadge.setVisibility(View.GONE);
            styleAlertCard(R.color.alert_neutral_light, R.color.text_secondary, R.drawable.ic_alert_info);
        }
    }

    private void styleAlertCard(int bgColorRes, int accentColorRes, int iconRes) {
        int bg = ContextCompat.getColor(this, bgColorRes);
        int accent = ContextCompat.getColor(this, accentColorRes);
        if (cardAlert instanceof CardView) {
            ((CardView) cardAlert).setCardBackgroundColor(bg);
        } else {
            cardAlert.setBackgroundColor(bg);
        }
        tvAlertTitle.setTextColor(accent);
        tvAlertSub.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        if (ivAlertIcon instanceof ImageView) {
            ((ImageView) ivAlertIcon).setImageResource(iconRes);
            ((ImageView) ivAlertIcon).setColorFilter(accent);
        }
    }

    /**
     * يطلب صلاحية الإشعارات (Android 13+) مرة واحدة فقط بعد أول دخول ناجح،
     * بعد رسالة توضيحية قصيرة (وليس نافذة النظام مباشرة).
     */
    private void maybeAskNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (ContextCompat.checkSelfPermission(this, "android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED) return;
        SharedPreferences sp = getSharedPreferences(ALERT_PREFS, MODE_PRIVATE);
        if (sp.getBoolean(KEY_NOTIF_ASKED, false)) return;
        sp.edit().putBoolean(KEY_NOTIF_ASKED, true).apply();
        new AlertDialog.Builder(this)
                .setTitle(R.string.notif_perm_title)
                .setMessage(R.string.notif_perm_message)
                .setPositiveButton(R.string.notif_perm_allow,
                        (d, w) -> notifPermissionLauncher.launch("android.permission.POST_NOTIFICATIONS"))
                .setNegativeButton(R.string.notif_perm_later, null)
                .show();
    }

    // ------------------------------------------------------------------
    // الانقطاع وإعادة الاتصال
    // ------------------------------------------------------------------

    private void onConnectionLost() {
        if (linkState != LinkState.OK) return;
        linkState = LinkState.LOST;
        generation++;            // إبطال أي رد قديم
        identityGeneration++;
        loading = false;
        hasData = false;
        attemptsDone = 0;
        missingCreds = false;
        swipe.setRefreshing(false);
        handler.removeCallbacks(refreshTask);
        handler.removeCallbacks(sampleTask);
        currentUsers = -1;
        showValuesUnavailable();
        reloadSummary();        // يخفي +N اليوم وحالة الاستقرار (لا نعرض شيئاً قديماً)
        renderAlerts();         // حالة "لا يمكن التحقق" بدل "كل شيء طبيعي"
        renderBar();
        scheduleReconnect();
    }

    /** يجدول المحاولة التالية بعد 10 ثوانٍ، أو ينتقل إلى الفشل النهائي بعد 3 محاولات. */
    private void scheduleReconnect() {
        if (!resumed || connecting || linkState != LinkState.LOST || isGone()) return;
        handler.removeCallbacks(reconnectTask);
        if (attemptsDone >= MAX_RECONNECT_ATTEMPTS) {
            linkState = LinkState.FAILED;
            renderBar();
            return;
        }
        renderBar();
        handler.postDelayed(reconnectTask, RECONNECT_INTERVAL_MS);
    }

    /**
     * @param manual true عند الضغط على الزر أو السحب (لا تُحتسب من المحاولات الثلاث).
     */
    private void tryReconnect(final boolean manual) {
        if (connecting || isGone()) return;
        handler.removeCallbacks(reconnectTask);

        SessionManager s = SessionManager.getInstance(this);
        final String host = s.getHost();
        final String user = s.getUsername();
        final String pass = s.getPassword();
        if (host == null || host.isEmpty() || user == null || pass == null) {
            // لم يُحفظ شيء (تذكرني غير مفعّل): لا يمكن الاتصال تلقائياً
            missingCreds = true;
            linkState = LinkState.FAILED;
            renderBar();
            return;
        }

        connecting = true;
        manualAttempt = manual;
        if (!manual) attemptsDone++;
        renderBar();

        final ConnectionManager cm = ConnectionManager.getInstance();
        cm.disconnect(); // ننظّف الاتصال الميت قبل المحاولة
        cm.connect(host, s.getPort(), user, pass, s.isUseTls(), s.isTrustAll(),
                new ConnectionManager.Callback<Void>() {
                    @Override
                    public void onSuccess(Void result) {
                        connecting = false;
                        if (isGone()) return;
                        onReconnected();
                    }

                    @Override
                    public void onError(Exception error) {
                        connecting = false;
                        if (isGone()) return;
                        onReconnectFailed(error);
                    }
                });
    }

    private void onReconnected() {
        linkState = LinkState.OK;
        attemptsDone = 0;
        missingCreds = false;
        hasData = false;
        loading = false;
        generation++;
        renderBar();            // يخفي الشريط
        renderAlerts();
        showValuesLoading();
        loadIdentity();
        if (resumed) {          // وإلا يتولاها onResume
            refresh();
            startSampling();
        }
    }

    private void onReconnectFailed(Exception error) {
        // فشلت محاولة إعادة اتصال حقيقية: سجّل عيّنة "غير متاح" إن كان للجوال إنترنت
        // (SampleRecorder يتجاهل أخطاء كلمة المرور/TLS ويحترم الحد الأدنى بين العيّنات)
        SampleRecorder.recordUnreachableIfDue(getApplicationContext(),
                SampleRecorder.MIN_SPACING_MS, error, new SampleRecorder.Listener() {
                    @Override
                    public void onDone(@NonNull SampleRecorder.Outcome outcome) {
                        if (!isGone() && outcome != SampleRecorder.Outcome.SKIPPED) {
                            reloadSummary();
                            reloadChart();
                            reloadAlerts();
                        }
                    }
                });
        if (attemptsDone >= MAX_RECONNECT_ATTEMPTS) {
            linkState = LinkState.FAILED;
            renderBar();
        } else {
            linkState = LinkState.LOST;
            scheduleReconnect();
        }
    }

    private void backToSplash() {
        ConnectionManager.getInstance().disconnect();
        startActivity(new Intent(this, SplashActivity.class));
        finish();
    }

    /** يرسم شريط الاتصال حسب الحالة الحالية. */
    private void renderBar() {
        if (linkState == LinkState.OK) {
            layoutConnectionBar.setVisibility(View.GONE);
            return;
        }
        layoutConnectionBar.setVisibility(View.VISIBLE);
        btnBackToSplash.setVisibility(linkState == LinkState.FAILED ? View.VISIBLE : View.GONE);
        btnReconnect.setVisibility(missingCreds ? View.GONE : View.VISIBLE);

        if (connecting) {
            progressConn.setVisibility(View.VISIBLE);
            btnReconnect.setEnabled(false);
            tvConnDetail.setText(manualAttempt
                    ? getString(R.string.conn_trying_manual)
                    : getString(R.string.conn_trying, attemptsDone, MAX_RECONNECT_ATTEMPTS));
        } else if (linkState == LinkState.FAILED) {
            progressConn.setVisibility(View.GONE);
            btnReconnect.setEnabled(true);
            tvConnDetail.setText(missingCreds ? R.string.conn_no_creds : R.string.conn_failed);
        } else {
            progressConn.setVisibility(View.GONE);
            btnReconnect.setEnabled(true);
            tvConnDetail.setText(getString(R.string.conn_waiting,
                    Math.min(attemptsDone + 1, MAX_RECONNECT_ATTEMPTS), MAX_RECONNECT_ATTEMPTS));
        }
    }

    private boolean isGone() {
        return isFinishing() || isDestroyed();
    }
}
