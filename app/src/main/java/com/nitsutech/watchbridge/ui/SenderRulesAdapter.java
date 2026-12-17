package com.nitsutech.watchbridge.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.nitsutech.watchbridge.R;
import com.nitsutech.watchbridge.data.AppDatabase;
import com.nitsutech.watchbridge.data.PrefsManager;
import com.nitsutech.watchbridge.data.SenderRuleEntity;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class SenderRulesAdapter extends RecyclerView.Adapter<SenderRulesAdapter.VH> {

    public interface Listener {
        void onEditRule(SenderRuleEntity rule);
        void onDeleteRule(SenderRuleEntity rule);
        void onDndRule(SenderRuleEntity rule);
        void onTestRule(SenderRuleEntity rule);
    }

    private final List<SenderRuleEntity> items = new ArrayList<>();
    private final List<PrefsManager.TimedDndRule> activeDnds = new ArrayList<>();
    private final Listener listener;

    public SenderRulesAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitList(List<SenderRuleEntity> list) {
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
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_sender_rule, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        SenderRuleEntity r = items.get(position);
        Context ctx = h.itemView.getContext();
        String title = (r.isVip ? "⭐ " : "") + r.senderOrChatName;
        h.tvTitle.setText(title);

        String appScope = "*".equals(r.packageFilter)
                ? ctx.getString(R.string.scope_all_apps)
                : (AppDatabase.PKG_TEAMS.equals(r.packageFilter) ? "Teams" : (AppDatabase.PKG_WHATSAPP.equals(r.packageFilter) ? "WhatsApp" : r.packageFilter));

        String chatType = r.chatTypeFilter == 1
                ? ctx.getString(R.string.chat_type_direct)
                : (r.chatTypeFilter == 2 ? ctx.getString(R.string.chat_type_group) : ctx.getString(R.string.chat_type_both));

        String action = r.actionMode == 0
                ? ctx.getString(R.string.rule_action_repeat_fmt, r.repeatIntervalSec)
                : (r.actionMode == 1 ? ctx.getString(R.string.rule_action_once) : ctx.getString(R.string.rule_action_mute));

        String silentTag = "";
        if (r.silentWatchMode == 1) {
            silentTag = " • " + ctx.getString(R.string.badge_silent_24h);
        } else if (r.silentWatchMode == 2) {
            String st = String.format(java.util.Locale.US, "%02d:%02d", r.silentStartHour, r.silentStartMin);
            String en = String.format(java.util.Locale.US, "%02d:%02d", r.silentEndHour, r.silentEndMin);
            silentTag = " • " + ctx.getString(R.string.badge_silent_sched_fmt, st, en);
        } else if (r.silentWatchMode == 3) {
            silentTag = " • " + ctx.getString(R.string.badge_silent_override);
        }

        long nowMs = System.currentTimeMillis();
        String nameLow = r.senderOrChatName == null ? "" : r.senderOrChatName.trim().toLowerCase(Locale.ROOT);
        for (PrefsManager.TimedDndRule dnd : activeDnds) {
            if (dnd.targetType == PrefsManager.DND_TARGET_SENDER
                    && dnd.targetKey != null
                    && nameLow.equals(dnd.targetKey.trim().toLowerCase(Locale.ROOT))
                    && dnd.isActiveAt(nowMs)) {
                String untilStr = dnd.untilMs <= 0L
                        ? ctx.getString(R.string.dnd_indefinite)
                        : new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(dnd.untilMs));
                silentTag += " • " + ctx.getString(R.string.badge_sender_dnd_fmt, untilStr);
            }
        }

        String hapticTag = "";
        if (r.hapticPattern >= 0) {
            hapticTag = " • 📳 " + formatHapticName(ctx, r.hapticPattern);
        }

        h.tvDetails.setText(appScope + " • " + chatType + " • " + action + " • " + ctx.getString(R.string.cooling_fmt, r.cooldownSec) + hapticTag + silentTag);
        h.itemView.setOnClickListener(v -> listener.onEditRule(r));
        h.itemView.setOnLongClickListener(v -> {
            listener.onTestRule(r);
            return true;
        });
        h.btnDnd.setOnClickListener(v -> listener.onDndRule(r));
        h.btnTest.setOnClickListener(v -> listener.onTestRule(r));
        h.btnDelete.setOnClickListener(v -> listener.onDeleteRule(r));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static String formatHapticName(Context ctx, int pattern) {
        switch (pattern) {
            case 0: return ctx.getString(R.string.haptic_teams_double);
            case 1: return ctx.getString(R.string.haptic_wa_long_short);
            case 2: return ctx.getString(R.string.haptic_group_short);
            case 3: return ctx.getString(R.string.haptic_urgent_wake);
            case 4: return ctx.getString(R.string.haptic_custom);
            default: return "";
        }
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView tvTitle;
        final TextView tvDetails;
        final Button btnDnd;
        final Button btnTest;
        final ImageButton btnDelete;

        VH(@NonNull View itemView) {
            super(itemView);
            tvTitle = itemView.findViewById(R.id.tv_sender_rule_name);
            tvDetails = itemView.findViewById(R.id.tv_sender_rule_details);
            btnDnd = itemView.findViewById(R.id.btn_dnd_sender_rule);
            btnTest = itemView.findViewById(R.id.btn_test_sender_rule);
            btnDelete = itemView.findViewById(R.id.btn_delete_sender_rule);
        }
    }
}
