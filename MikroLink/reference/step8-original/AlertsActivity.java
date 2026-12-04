package com.mikrolink.app;

import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/**
 * شاشة كل التنبيهات من الأحدث (الخطوة 7). تقرأ قاعدة التنبيهات المحلية فقط (لا تحتاج اتصالاً).
 * عند الفتح تُعلَّم التنبيهات كمقروءة (تبقى نقطة "جديد" ظاهرة في هذه الزيارة).
 */
public class AlertsActivity extends AppCompatActivity {

    private final AlertsAdapter adapter = new AlertsAdapter();
    private View tvEmpty;
    private RecyclerView list;
    private int generation = 0;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_alerts);
        tvEmpty = findViewById(R.id.tvEmpty);
        list = findViewById(R.id.rvAlerts);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
    }

    @Override
    protected void onResume() {
        super.onResume();
        final int gen = ++generation;
        AlertRepository.loadAll(getApplicationContext(), true, new AlertRepository.ListListener() {
            @Override
            public void onList(@NonNull List<Alert> alerts) {
                if (gen != generation || isFinishing() || isDestroyed()) return;
                adapter.submit(alerts);
                boolean empty = alerts.isEmpty();
                tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
                list.setVisibility(empty ? View.GONE : View.VISIBLE);
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        generation++;
    }
}
