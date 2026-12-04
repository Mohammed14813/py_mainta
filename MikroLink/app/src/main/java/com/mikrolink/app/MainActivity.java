package com.mikrolink.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.mikrolink.app.net.ConnectionManager;
import com.mikrolink.app.net.ErrorText;
import com.mikrolink.app.net.RouterOsException;
import com.mikrolink.app.net.RouterSnapshot;
import com.mikrolink.app.net.SessionManager;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dashboard. Every number comes from the router; when unavailable it shows "--" (never invented values). */
public class MainActivity extends Activity {
    private static final long REFRESH_MS = 15_000;
    private static final int GREEN = Color.rgb(0x12, 0xA8, 0x74);
    private static final int RED = Color.rgb(0xEF, 0x44, 0x44);
    private static final int GRAY = Color.rgb(0x71, 0x80, 0x96);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SwipeRefreshLayout swipe;
    private TextView tvConnState, tvDeviceName, tvDeviceSub, tvUsers, tvUsersNote, tvBoxes, tvBoxesNote;
    private TextView tvCpu, tvMemory, tvUptime;
    private Button btnRetry;
    private boolean resumed, loading;

    private final Runnable autoRefresh = new Runnable() {
        @Override public void run() { if (resumed) refresh(); }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(12, 35, 73));
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        setContentView(R.layout.activity_main);

        // No live session (e.g. process was restarted) -> back to the login screen.
        if (!ConnectionManager.get().hasSession()) { goToLogin(false); return; }

        swipe = findViewById(R.id.swipe);
        tvConnState = findViewById(R.id.tvConnState);
        tvDeviceName = findViewById(R.id.tvDeviceName);
        tvDeviceSub = findViewById(R.id.tvDeviceSub);
        tvUsers = findViewById(R.id.tvConnectedUsers);
        tvUsersNote = findViewById(R.id.tvConnectedUsersNote);
        tvBoxes = findViewById(R.id.tvActiveBoxes);
        tvBoxesNote = findViewById(R.id.tvActiveBoxesNote);
        tvCpu = findViewById(R.id.tvCpu);
        tvMemory = findViewById(R.id.tvMemory);
        tvUptime = findViewById(R.id.tvUptime);
        btnRetry = findViewById(R.id.btnRetry);

        swipe.setOnRefreshListener(this::refresh);
        btnRetry.setOnClickListener(v -> refresh());
        findViewById(R.id.navSettings).setOnClickListener(v -> showSettings());

        RouterSnapshot first = ConnectionManager.get().getLastSnapshot();
        if (first != null) show(first);      // data read during login; real, just a few seconds old
        else showLoading();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (ConnectionManager.get().hasSession()) refresh();
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        handler.removeCallbacks(autoRefresh);   // auto-refresh only while the screen is visible
    }

    private void refresh() {
        if (loading) return;
        loading = true;
        handler.removeCallbacks(autoRefresh);
        ConnectionManager.get().fetchSnapshot(new ConnectionManager.Callback<RouterSnapshot>() {
            @Override public void onSuccess(RouterSnapshot s) {
                if (isFinishing() || isDestroyed()) return;
                loading = false; swipe.setRefreshing(false);
                show(s);
                if (resumed) handler.postDelayed(autoRefresh, REFRESH_MS);
            }
            @Override public void onError(RouterOsException e) {
                if (isFinishing() || isDestroyed()) return;
                loading = false; swipe.setRefreshing(false);
                if (e instanceof RouterOsException.Auth) { goToLogin(true); return; }
                showError(ErrorText.of(MainActivity.this, e));
                if (resumed) handler.postDelayed(autoRefresh, REFRESH_MS);   // keep trying
            }
        });
    }

    private void showLoading() {
        tvUsers.setText(R.string.value_loading);
        tvBoxes.setText(R.string.value_loading);
    }

    private void show(RouterSnapshot s) {
        tvConnState.setText("●  " + getString(R.string.status_connected));
        tvConnState.setTextColor(GREEN);
        btnRetry.setVisibility(View.GONE);
        tvDeviceName.setText(s.identity != null ? s.identity : getString(R.string.value_unavailable));
        StringBuilder sub = new StringBuilder();
        if (s.boardName != null) sub.append(s.boardName);
        if (s.version != null) { if (sub.length() > 0) sub.append(" • "); sub.append("RouterOS ").append(s.version); }
        tvDeviceSub.setText(sub.length() > 0 ? sub : getString(R.string.value_unavailable));
        tvDeviceSub.setTextColor(GRAY);

        if (s.hotspotAvailable && s.connectedUsers != null) {
            tvUsers.setText(String.valueOf(s.connectedUsers));
            tvUsersNote.setText(R.string.users_note_live);
            tvBoxes.setText(String.valueOf(s.activeBoxes));
            tvBoxesNote.setText(R.string.boxes_note_live);
        } else {
            tvUsers.setText(R.string.value_unavailable);
            tvBoxes.setText(R.string.value_unavailable);
            tvUsersNote.setText(R.string.hotspot_unavailable);
            tvBoxesNote.setText(R.string.hotspot_unavailable);
        }

        tvCpu.setText(s.cpuLoad != null ? s.cpuLoad + "%" : getString(R.string.value_unavailable));
        if (s.totalMemory != null && s.totalMemory > 0 && s.freeMemory != null) {
            long usedPct = Math.round(100.0 * (s.totalMemory - s.freeMemory) / s.totalMemory);
            tvMemory.setText(usedPct + "%");
        } else {
            tvMemory.setText(R.string.value_unavailable);
        }
        tvUptime.setText(formatUptime(s.uptime));
    }

    private void showError(String message) {
        tvConnState.setText("●  " + getString(R.string.status_error));
        tvConnState.setTextColor(RED);
        tvDeviceSub.setText(message);
        tvDeviceSub.setTextColor(RED);
        btnRetry.setVisibility(View.VISIBLE);
        // numbers become "--" (never 0) because the real value is unknown
        tvUsers.setText(R.string.value_unavailable);
        tvBoxes.setText(R.string.value_unavailable);
        tvCpu.setText(R.string.value_unavailable);
        tvMemory.setText(R.string.value_unavailable);
        tvUptime.setText(R.string.value_unavailable);
    }

    private void showSettings() {
        SessionManager.Params p = ConnectionManager.get().getParams();
        RouterSnapshot s = ConnectionManager.get().getLastSnapshot();
        if (p == null) return;
        String info = getString(R.string.settings_dialog_info,
                s != null && s.identity != null ? s.identity : "--",
                s != null && s.version != null ? s.version : "--",
                p.host, p.port, p.username);
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_title)
                .setMessage(info)
                .setPositiveButton(R.string.settings_logout, (d, w) -> {
                    ConnectionManager.get().disconnect();
                    new SessionManager(this).clear();
                    goToLogin(true);
                })
                .setNegativeButton(R.string.back, null)
                .show();
    }

    private void goToLogin(boolean edit) {
        Intent i = new Intent(this, LoginActivity.class);
        i.putExtra(LoginActivity.EXTRA_EDIT, edit);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }

    /** RouterOS uptime like "3d4h12m5s" -> "3 يوم 4 ساعة 12 دقيقة". */
    static String formatUptime(String raw) {
        if (raw == null) return "--";
        Matcher m = Pattern.compile("(?:(\\d+)w)?(?:(\\d+)d)?(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?").matcher(raw);
        if (!m.matches()) return raw;
        long w = num(m.group(1)), d = num(m.group(2)) + w * 7, h = num(m.group(3)), mi = num(m.group(4)), sec = num(m.group(5));
        StringBuilder sb = new StringBuilder();
        if (d > 0) sb.append(d).append(" يوم ");
        if (h > 0) sb.append(h).append(" ساعة ");
        if (d == 0 && mi > 0) sb.append(mi).append(" دقيقة ");
        if (sb.length() == 0) sb.append(sec).append(" ثانية");
        return sb.toString().trim();
    }

    private static long num(String s) { return s == null ? 0 : Long.parseLong(s); }
}
