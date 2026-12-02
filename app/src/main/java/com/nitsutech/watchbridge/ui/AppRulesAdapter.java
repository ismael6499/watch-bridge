package com.nitsutech.watchbridge.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.switchmaterial.SwitchMaterial;
import com.nitsutech.watchbridge.R;
import com.nitsutech.watchbridge.data.AppRuleEntity;
import com.nitsutech.watchbridge.data.PrefsManager;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class AppRulesAdapter extends RecyclerView.Adapter<AppRulesAdapter.VH> {

    public interface Listener {
        void onToggleEnabled(AppRuleEntity rule, boolean enabled);
        void onEditTimers(AppRuleEntity rule);
        void onDndApp(AppRuleEntity rule);
        void onTestApp(AppRuleEntity rule);
    }

    private final List<AppRuleEntity> items = new ArrayList<>();
    private final List<PrefsManager.TimedDndRule> activeDnds = new ArrayList<>();
    private final Listener listener;

    public AppRulesAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitList(List<AppRuleEntity> list) {
        items.clear();
        if (list != null) items.addAll(list);
        notifyDataSetChanged();
    }

    public void submitActiveDnds(List<PrefsManager.TimedDndRule> dnds) {
        activeDnds.clear();
        if (dnds != null) activeDnds.addAll(dnds);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_app_rule, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        AppRuleEntity item = items.get(position);
        Context ctx = h.itemView.getContext();
        h.tvName.setText(item.appName);
        h.tvPkg.setText(item.packageName);

        String directSummary = ctx.getString(
                R.string.app_rule_direct_summary,
                item.directEnabled ? ctx.getString(R.string.state_on) : ctx.getString(R.string.state_off),
                item.directRepeatEnabled ? item.directRepeatIntervalSec + "s" : ctx.getString(R.string.once_label),
                item.directCooldownSec
        );
        String groupSummary = ctx.getString(
                R.string.app_rule_group_summary,
                item.groupEnabled ? ctx.getString(R.string.state_on) : ctx.getString(R.string.state_off),
                item.groupRepeatEnabled ? item.groupRepeatIntervalSec + "s" : ctx.getString(R.string.once_label),
                item.groupCooldownSec
        );
        String silentSummary = "";
        if (item.silentWatchMode == 1) {
            silentSummary += "\n" + ctx.getString(R.string.badge_silent_direct_24h);
        } else if (item.silentWatchMode == 2) {
            String st = String.format(Locale.US, "%02d:%02d", item.silentStartHour, item.silentStartMin);
            String en = String.format(Locale.US, "%02d:%02d", item.silentEndHour, item.silentEndMin);
            silentSummary += "\n" + ctx.getString(R.string.badge_silent_direct_sched_fmt, st, en);
        } else if (item.silentWatchMode == 3) {
            silentSummary += "\n" + ctx.getString(R.string.badge_silent_override);
        }
        if (item.groupSilentWatchMode == 1) {
            silentSummary += "\n" + ctx.getString(R.string.badge_silent_group_24h);
        } else if (item.groupSilentWatchMode == 2) {
            String st = String.format(Locale.US, "%02d:%02d", item.groupSilentStartHour, item.groupSilentStartMin);
            String en = String.format(Locale.US, "%02d:%02d", item.groupSilentEndHour, item.groupSilentEndMin);
            silentSummary += "\n" + ctx.getString(R.string.badge_silent_group_sched_fmt, st, en);
        } else if (item.groupSilentWatchMode == 3) {
            silentSummary += "\n" + ctx.getString(R.string.badge_silent_override);
        }
        long nowMs = System.currentTimeMillis();
        for (PrefsManager.TimedDndRule dnd : activeDnds) {
            if (dnd.targetType == PrefsManager.DND_TARGET_APP
                    && item.packageName.equals(dnd.targetKey)
                    && dnd.isActiveAt(nowMs)) {
                String scope = dnd.chatTypeScope == PrefsManager.DND_SCOPE_DIRECT
                        ? ctx.getString(R.string.ah_type_direct)
                        : (dnd.chatTypeScope == PrefsManager.DND_SCOPE_GROUP
                        ? ctx.getString(R.string.ah_type_group)
                        : ctx.getString(R.string.chat_type_both));
                String untilStr = formatDndUntil(ctx, dnd.untilMs, nowMs);
                silentSummary += "\n" + ctx.getString(R.string.badge_app_dnd_fmt, scope, untilStr);
            }
        }
        h.tvSummary.setText(directSummary + "\n" + groupSummary + silentSummary);

        h.swEnabled.setOnCheckedChangeListener(null);
        h.swEnabled.setChecked(item.enabled);
        h.swEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> listener.onToggleEnabled(item, isChecked));
        h.btnEdit.setOnClickListener(v -> listener.onEditTimers(item));
        h.btnDnd.setOnClickListener(v -> listener.onDndApp(item));
        h.btnTest.setOnClickListener(v -> listener.onTestApp(item));
        h.itemView.setOnLongClickListener(v -> {
            listener.onTestApp(item);
            return true;
        });
    }

    private static String formatDndUntil(Context ctx, long untilMs, long nowMs) {
        if (untilMs <= 0L) return ctx.getString(R.string.dnd_indefinite);
        String hm = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(untilMs));
        long remMin = Math.max(1L, (untilMs - nowMs + 59_999L) / 60_000L);
        return ctx.getString(R.string.dnd_until_time_fmt, hm) + " (" + ctx.getString(R.string.dnd_remaining_min_fmt, remMin) + ")";
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView tvName;
        final TextView tvPkg;
        final TextView tvSummary;
        final SwitchMaterial swEnabled;
        final Button btnEdit;
        final Button btnDnd;
        final Button btnTest;

        VH(@NonNull View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tv_app_name);
            tvPkg = itemView.findViewById(R.id.tv_app_pkg);
            tvSummary = itemView.findViewById(R.id.tv_app_summary);
            swEnabled = itemView.findViewById(R.id.sw_app_enabled);
            btnEdit = itemView.findViewById(R.id.btn_edit_app_timers);
            btnDnd = itemView.findViewById(R.id.btn_app_dnd);
            btnTest = itemView.findViewById(R.id.btn_test_app_rule);
        }
    }
}
