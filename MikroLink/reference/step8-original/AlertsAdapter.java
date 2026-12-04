package com.mikrolink.app;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** قائمة كل التنبيهات (الخطوة 7). */
public class AlertsAdapter extends RecyclerView.Adapter<AlertsAdapter.Holder> {

    private final List<Alert> items = new ArrayList<>();

    public void submit(@NonNull List<Alert> alerts) {
        items.clear();
        items.addAll(alerts);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_alert, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        Alert a = items.get(position);
        View v = h.itemView;

        @ColorRes int accent;
        @ColorRes int light;
        int icon;
        if (a.resolved) {
            accent = R.color.success;
            light = R.color.alert_success_light;
            icon = R.drawable.ic_alert_ok;
        } else if (a.isImportant()) {
            accent = R.color.danger;
            light = R.color.danger_light;
            icon = R.drawable.ic_alert_triangle;
        } else if (Alert.SEV_WARNING.equals(a.severity)) {
            accent = R.color.alert_warning;
            light = R.color.alert_warning_light;
            icon = R.drawable.ic_alert_triangle;
        } else {
            accent = R.color.primary_blue;
            light = R.color.alert_neutral_light;
            icon = R.drawable.ic_alert_info;
        }

        h.ivIcon.setImageResource(icon);
        h.ivIcon.setColorFilter(ContextCompat.getColor(v.getContext(), accent));
        h.ivIcon.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(v.getContext(), light)));

        h.tvTitle.setText(a.title);
        h.tvSub.setText(AlertFormat.subtitleWithTime(v.getContext(), a, System.currentTimeMillis()));

        h.tvBadge.setVisibility(a.isImportant() && !a.resolved ? View.VISIBLE : View.GONE);
        h.tvResolved.setVisibility(a.resolved ? View.VISIBLE : View.GONE);
        h.viewUnread.setVisibility(a.read ? View.GONE : View.VISIBLE);
        v.setAlpha(a.resolved ? 0.7f : 1f);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView ivIcon;
        final TextView tvTitle, tvSub, tvBadge, tvResolved;
        final View viewUnread;

        Holder(@NonNull View v) {
            super(v);
            ivIcon = v.findViewById(R.id.ivIcon);
            tvTitle = v.findViewById(R.id.tvTitle);
            tvSub = v.findViewById(R.id.tvSub);
            tvBadge = v.findViewById(R.id.tvBadge);
            tvResolved = v.findViewById(R.id.tvResolved);
            viewUnread = v.findViewById(R.id.viewUnread);
        }
    }
}
