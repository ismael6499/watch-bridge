package com.nitsutech.watchbridge.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PrefsManager {

    public static final int PROFILE_NORMAL = 0;
    public static final int PROFILE_REPEAT = 1;
    public static final int PROFILE_WORK = 2;
    public static final int PROFILE_AFTER_HOURS = 3;

    private static final String PREF_NAME = "watchbridge_prefs";
    private static final String KEY_PROFILE = "active_profile";
    private static final String KEY_REPEAT_DURATION_MIN = "repeat_default_duration_min";
    private static final String KEY_REPEAT_END_TIME_MS = "repeat_end_time_ms";
    private static final String KEY_REPEAT_START_TIME_MS = "repeat_start_time_ms";
    private static final String KEY_MAX_REPEAT_MIN = "max_repeat_min";
    private static final String KEY_PROGRESSIVE_ESCALATION = "progressive_escalation";
    private static final String KEY_PHONE_IN_USE_SUPPRESSION = "phone_in_use_suppression";
    private static final String KEY_AUTO_TTS_REPEAT = "auto_tts_repeat";
    private static final String KEY_AFTER_HOURS_AUTO = "after_hours_auto";
    private static final String KEY_AFTER_HOURS_START_HOUR = "after_hours_start_hour";
    private static final String KEY_AFTER_HOURS_START_MIN = "after_hours_start_min";
    private static final String KEY_AFTER_HOURS_END_HOUR = "after_hours_end_hour";
    private static final String KEY_AFTER_HOURS_END_MIN = "after_hours_end_min";
    private static final String KEY_AFTER_HOURS_WEEKDAYS_ONLY = "after_hours_weekdays_only";
    private static final String KEY_AFTER_HOURS_DELIVER_SILENT = "after_hours_deliver_silent";
    private static final String KEY_AFTER_HOURS_V2_MIGRATED = "after_hours_v2_default_silent_migrated";
    private static final String KEY_AFTER_HOURS_MUTED_APPS = "after_hours_muted_apps_json";
    private static final String KEY_AFTER_HOURS_APP_RULES = "after_hours_app_rules_json";
    private static final String KEY_URGENT_KEYWORDS = "urgent_keywords";
    private static final String KEY_TEAMS_REPLIES = "teams_quick_replies";
    private static final String KEY_WA_REPLIES = "wa_quick_replies";
    private static final String KEY_VOICE_NOTES_TREE_URI = "voice_notes_tree_uri";
    private static final String KEY_MUTED_CHATS_JSON = "muted_chats_json";
    private static final String KEY_SNOOZED_CHATS_JSON = "snoozed_chats_json";
    private static final String KEY_CALL_BOOST = "call_boost_enabled";
    private static final String KEY_PHONE_BRIDGE_NOTIF = "phone_bridge_notif_enabled";
    private static final String KEY_REPEAT_POSTED_NOTIFS = "repeat_summary_notifs";
    private static final String KEY_REPEAT_BURSTS_ABSORBED = "repeat_summary_bursts";
    private static final String KEY_REPEAT_ALL_MODES = "repeat_in_all_modes";
    private static final String KEY_SAVE_PHONE_IN_USE_VAULT = "save_phone_in_use_vault";
    private static final String KEY_RESPECT_SOURCE_MUTED = "respect_source_muted";
    private static final String KEY_WORK_MUTE_GROUPS = "work_mute_groups";
    private static final String KEY_SYNC_PHONE_DISMISS = "sync_phone_dismiss";
    private static final String KEY_ESCALATION_ATTEMPT = "escalation_attempt_threshold";
    private static final String KEY_DEFAULT_SNOOZE_MIN = "default_snooze_minutes";
    private static final String KEY_WATCH_TTS_LANG = "watch_tts_language";
    private static final String KEY_TIMED_DND_RULES_JSON = "timed_dnd_rules_json";
    private static final String KEY_MODE_DND_CONFIGS_JSON = "mode_dnd_configs_json";
    private static final String KEY_GLOBAL_DND_ALLOW_VIPS = "global_dnd_allow_vips";
    private static final String KEY_GLOBAL_DND_ALLOW_URGENT = "global_dnd_allow_urgent";
    private static final String KEY_GLOBAL_DND_ALLOWED_SENDERS = "global_dnd_allowed_senders_json";
    private static final String KEY_RESPECT_SYSTEM_DND = "respect_system_dnd";
    private static final String KEY_VAULT_RETENTION_DAYS = "vault_retention_days";
    private static final String KEY_LAST_VAULT_PRUNE_MS = "last_vault_prune_ms";
    private static final String KEY_CUSTOM_VIBRATIONS_JSON = "custom_vibrations_json";

    private static final String DEFAULT_KEYWORDS = "urgent, urgente, deploy, produccion, producción, caido, caído, llamame, call me";
    public static final String DEFAULT_TEAMS_REPLIES_ES = "Ahí lo reviso|Dame 10 minutos|Estoy en reunión, ya te respondo|Ok, gracias";
    public static final String DEFAULT_WA_REPLIES_ES = "En un ratito te respondo|Ya te llamo|Dale, genial|Ok!";
    public static final String DEFAULT_TEAMS_REPLIES_EN = "Checking it now|Give me 10 min|In a meeting, I'll reply soon|Ok, thanks";
    public static final String DEFAULT_WA_REPLIES_EN = "I'll reply in a bit|Calling you soon|Sounds good!|Ok!";
    private static final String DEFAULT_TEAMS_REPLIES = DEFAULT_TEAMS_REPLIES_ES;
    private static final String DEFAULT_WA_REPLIES = DEFAULT_WA_REPLIES_ES;

    private final SharedPreferences prefs;
    private final Gson gson = new Gson();

    public PrefsManager(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public int getActiveProfile() {
        return prefs.getInt(KEY_PROFILE, PROFILE_NORMAL);
    }

    public void setActiveProfile(int profile) {
        prefs.edit().putInt(KEY_PROFILE, profile).apply();
    }

    public boolean isRepeatMode() {
        return getActiveProfile() == PROFILE_REPEAT;
    }

    public int getDefaultRepeatDurationMin() {
        return prefs.getInt(KEY_REPEAT_DURATION_MIN, 45);
    }

    public void setDefaultRepeatDurationMin(int minutes) {
        prefs.edit().putInt(KEY_REPEAT_DURATION_MIN, minutes).apply();
    }

    public long getRepeatEndTimeMs() {
        return prefs.getLong(KEY_REPEAT_END_TIME_MS, 0L);
    }

    public void setRepeatEndTimeMs(long endTimeMs) {
        prefs.edit().putLong(KEY_REPEAT_END_TIME_MS, endTimeMs).apply();
    }

    public long getRepeatStartTimeMs() {
        return prefs.getLong(KEY_REPEAT_START_TIME_MS, 0L);
    }

    public void setRepeatStartTimeMs(long startTimeMs) {
        prefs.edit().putLong(KEY_REPEAT_START_TIME_MS, startTimeMs).apply();
    }

    public int getMaxRepeatMinutes() {
        return prefs.getInt(KEY_MAX_REPEAT_MIN, 5);
    }

    public void setMaxRepeatMinutes(int minutes) {
        prefs.edit().putInt(KEY_MAX_REPEAT_MIN, minutes).apply();
    }

    public boolean isProgressiveEscalationEnabled() {
        return prefs.getBoolean(KEY_PROGRESSIVE_ESCALATION, true);
    }

    public void setProgressiveEscalationEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_PROGRESSIVE_ESCALATION, enabled).apply();
    }

    public boolean isPhoneInUseSuppressionEnabled() {
        return prefs.getBoolean(KEY_PHONE_IN_USE_SUPPRESSION, false);
    }

    public void setPhoneInUseSuppressionEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_PHONE_IN_USE_SUPPRESSION, enabled).apply();
    }

    public boolean isAutoTtsInRepeatEnabled() {
        return prefs.getBoolean(KEY_AUTO_TTS_REPEAT, false);
    }

    public void setAutoTtsInRepeatEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_TTS_REPEAT, enabled).apply();
    }

    public boolean isCallBoostEnabled() {
        return prefs.getBoolean(KEY_CALL_BOOST, true);
    }

    public void setCallBoostEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_CALL_BOOST, enabled).apply();
    }

    public boolean isPhoneBridgeNotifEnabled() {
        return prefs.getBoolean(KEY_PHONE_BRIDGE_NOTIF, false);
    }

    public void setPhoneBridgeNotifEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_PHONE_BRIDGE_NOTIF, enabled).apply();
    }

    public boolean isRepeatInAllModesEnabled() {
        return prefs.getBoolean(KEY_REPEAT_ALL_MODES, false);
    }

    public void setRepeatInAllModesEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_REPEAT_ALL_MODES, enabled).apply();
    }

    public boolean isSavePhoneInUseToVaultEnabled() {
        return prefs.getBoolean(KEY_SAVE_PHONE_IN_USE_VAULT, true);
    }

    public void setSavePhoneInUseToVaultEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SAVE_PHONE_IN_USE_VAULT, enabled).apply();
    }

    public boolean isRespectSourceMutedEnabled() {
        return prefs.getBoolean(KEY_RESPECT_SOURCE_MUTED, true);
    }

    public void setRespectSourceMutedEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_RESPECT_SOURCE_MUTED, enabled).apply();
    }

    public boolean isWorkMuteGroupsEnabled() {
        return prefs.getBoolean(KEY_WORK_MUTE_GROUPS, false);
    }

    public void setWorkMuteGroupsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_WORK_MUTE_GROUPS, enabled).apply();
    }

    public boolean isSyncDismissOnPhoneClearEnabled() {
        return prefs.getBoolean(KEY_SYNC_PHONE_DISMISS, true);
    }

    public void setSyncDismissOnPhoneClearEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SYNC_PHONE_DISMISS, enabled).apply();
    }

    public int getEscalationAttemptThreshold() {
        return Math.max(2, prefs.getInt(KEY_ESCALATION_ATTEMPT, 3));
    }

    public void setEscalationAttemptThreshold(int attempt) {
        prefs.edit().putInt(KEY_ESCALATION_ATTEMPT, Math.max(2, attempt)).apply();
    }

    public int getDefaultSnoozeMinutes() {
        return Math.max(1, prefs.getInt(KEY_DEFAULT_SNOOZE_MIN, 3));
    }

    public void setDefaultSnoozeMinutes(int minutes) {
        prefs.edit().putInt(KEY_DEFAULT_SNOOZE_MIN, Math.max(1, minutes)).apply();
    }

    public String getWatchTtsLanguage() {
        return prefs.getString(KEY_WATCH_TTS_LANG, "es");
    }

    public void setWatchTtsLanguage(String lang) {
        prefs.edit().putString(KEY_WATCH_TTS_LANG, lang == null ? "es" : lang).apply();
    }

    public boolean isAutoAfterHoursEnabled() {
        return prefs.getBoolean(KEY_AFTER_HOURS_AUTO, false);
    }

    public void setAutoAfterHoursEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AFTER_HOURS_AUTO, enabled).apply();
    }

    public int getAfterHoursStartHour() {
        return prefs.getInt(KEY_AFTER_HOURS_START_HOUR, 18);
    }

    public int getAfterHoursStartMin() {
        return prefs.getInt(KEY_AFTER_HOURS_START_MIN, 0);
    }

    public void setAfterHoursStart(int hour, int minute) {
        prefs.edit()
                .putInt(KEY_AFTER_HOURS_START_HOUR, hour)
                .putInt(KEY_AFTER_HOURS_START_MIN, minute)
                .apply();
    }

    public int getAfterHoursEndHour() {
        return prefs.getInt(KEY_AFTER_HOURS_END_HOUR, 9);
    }

    public int getAfterHoursEndMin() {
        return prefs.getInt(KEY_AFTER_HOURS_END_MIN, 0);
    }

    public void setAfterHoursEnd(int hour, int minute) {
        prefs.edit()
                .putInt(KEY_AFTER_HOURS_END_HOUR, hour)
                .putInt(KEY_AFTER_HOURS_END_MIN, minute)
                .apply();
    }

    public boolean isAfterHoursWeekdaysOnly() {
        return prefs.getBoolean(KEY_AFTER_HOURS_WEEKDAYS_ONLY, true);
    }

    public void setAfterHoursWeekdaysOnly(boolean weekdaysOnly) {
        prefs.edit().putBoolean(KEY_AFTER_HOURS_WEEKDAYS_ONLY, weekdaysOnly).apply();
    }

    public boolean isAfterHoursDeliverSilentDefault() {
        return prefs.getBoolean(KEY_AFTER_HOURS_DELIVER_SILENT, true);
    }

    public void setAfterHoursDeliverSilentDefault(boolean deliverSilent) {
        prefs.edit().putBoolean(KEY_AFTER_HOURS_DELIVER_SILENT, deliverSilent).apply();
    }

    public static final int AH_BEHAVIOR_NORMAL = 0;
    public static final int AH_BEHAVIOR_DND_SILENT = 1;
    public static final int AH_BEHAVIOR_HIDE_VAULT = 2;

    public static class AfterHoursAppRule {
        public boolean directMuted = true;
        public boolean groupMuted = true;
        public int directBehavior = AH_BEHAVIOR_DND_SILENT; // 0 = Normal, 1 = DND Silent on Watch, 2 = Hide in Vault
        public int groupBehavior = AH_BEHAVIOR_DND_SILENT;
        public boolean directCustomSchedule = false;
        public int directStartHour = 18;
        public int directStartMin = 0;
        public int directEndHour = 9;
        public int directEndMin = 0;
        public int directDaysMask = 62;
        public boolean groupCustomSchedule = false;
        public int groupStartHour = 18;
        public int groupStartMin = 0;
        public int groupEndHour = 9;
        public int groupEndMin = 0;
        public int groupDaysMask = 62;

        public int getEffectiveBehavior(boolean isGroup) {
            boolean muted = isGroup ? groupMuted : directMuted;
            if (!muted) return AH_BEHAVIOR_NORMAL;
            int raw = isGroup ? groupBehavior : directBehavior;
            return raw == AH_BEHAVIOR_DND_SILENT ? AH_BEHAVIOR_DND_SILENT : AH_BEHAVIOR_HIDE_VAULT;
        }

        public void setEffectiveBehavior(boolean isGroup, int behavior) {
            boolean muted = behavior == AH_BEHAVIOR_DND_SILENT || behavior == AH_BEHAVIOR_HIDE_VAULT;
            if (isGroup) {
                groupMuted = muted;
                groupBehavior = behavior;
            } else {
                directMuted = muted;
                directBehavior = behavior;
            }
        }

        public AfterHoursAppRule copy() {
            AfterHoursAppRule c = new AfterHoursAppRule();
            c.directMuted = directMuted;
            c.groupMuted = groupMuted;
            c.directBehavior = directBehavior;
            c.groupBehavior = groupBehavior;
            c.directCustomSchedule = directCustomSchedule;
            c.directStartHour = directStartHour;
            c.directStartMin = directStartMin;
            c.directEndHour = directEndHour;
            c.directEndMin = directEndMin;
            c.directDaysMask = directDaysMask;
            c.groupCustomSchedule = groupCustomSchedule;
            c.groupStartHour = groupStartHour;
            c.groupStartMin = groupStartMin;
            c.groupEndHour = groupEndHour;
            c.groupEndMin = groupEndMin;
            c.groupDaysMask = groupDaysMask;
            return c;
        }
    }

    public Map<String, AfterHoursAppRule> getAfterHoursAppRules() {
        boolean v2Migrated = prefs.getBoolean(KEY_AFTER_HOURS_V2_MIGRATED, false);
        if (prefs.contains(KEY_AFTER_HOURS_APP_RULES)) {
            String json = prefs.getString(KEY_AFTER_HOURS_APP_RULES, "{}");
            try {
                Type type = new TypeToken<HashMap<String, AfterHoursAppRule>>() {}.getType();
                Map<String, AfterHoursAppRule> map = gson.fromJson(json, type);
                Map<String, AfterHoursAppRule> result = map != null ? map : new HashMap<>();
                if (!v2Migrated) {
                    int defBehavior = isAfterHoursDeliverSilentDefault() ? AH_BEHAVIOR_DND_SILENT : AH_BEHAVIOR_HIDE_VAULT;
                    for (AfterHoursAppRule r : result.values()) {
                        if (r != null) {
                            r.setEffectiveBehavior(false, defBehavior);
                            r.setEffectiveBehavior(true, defBehavior);
                        }
                    }
                    prefs.edit()
                            .putBoolean(KEY_AFTER_HOURS_V2_MIGRATED, true)
                            .putString(KEY_AFTER_HOURS_APP_RULES, gson.toJson(result))
                            .apply();
                }
                return result;
            } catch (Exception e) {
                return new HashMap<>();
            }
        }
        if (!v2Migrated) {
            prefs.edit().putBoolean(KEY_AFTER_HOURS_V2_MIGRATED, true).apply();
        }
        return new HashMap<>();
    }

    public void setAfterHoursAppRules(Map<String, AfterHoursAppRule> rules) {
        Map<String, AfterHoursAppRule> clean = rules != null ? rules : new HashMap<>();
        Set<String> legacyMuted = new HashSet<>();
        for (Map.Entry<String, AfterHoursAppRule> entry : clean.entrySet()) {
            AfterHoursAppRule r = entry.getValue();
            if (r != null && (r.directMuted || r.groupMuted)) {
                legacyMuted.add(entry.getKey());
            }
        }
        prefs.edit()
                .putBoolean(KEY_AFTER_HOURS_V2_MIGRATED, true)
                .putString(KEY_AFTER_HOURS_APP_RULES, gson.toJson(clean))
                .putString(KEY_AFTER_HOURS_MUTED_APPS, gson.toJson(legacyMuted))
                .apply();
    }

    public AfterHoursAppRule getAfterHoursRuleForPackage(String packageName) {
        if (packageName == null) return buildDefaultAfterHoursRule();
        AfterHoursAppRule r = getAfterHoursAppRules().get(packageName);
        return r != null ? r.copy() : buildDefaultAfterHoursRule();
    }

    public AfterHoursAppRule buildDefaultAfterHoursRule() {
        AfterHoursAppRule def = new AfterHoursAppRule();
        int defBehavior = isAfterHoursDeliverSilentDefault() ? AH_BEHAVIOR_DND_SILENT : AH_BEHAVIOR_HIDE_VAULT;
        def.setEffectiveBehavior(false, defBehavior);
        def.setEffectiveBehavior(true, defBehavior);
        def.directStartHour = getAfterHoursStartHour();
        def.directStartMin = getAfterHoursStartMin();
        def.directEndHour = getAfterHoursEndHour();
        def.directEndMin = getAfterHoursEndMin();
        def.directDaysMask = isAfterHoursWeekdaysOnly() ? 62 : 127;
        def.groupStartHour = def.directStartHour;
        def.groupStartMin = def.directStartMin;
        def.groupEndHour = def.directEndHour;
        def.groupEndMin = def.directEndMin;
        def.groupDaysMask = def.directDaysMask;
        return def;
    }

    public void setAfterHoursRuleForPackage(String packageName, AfterHoursAppRule rule) {
        if (packageName == null) return;
        Map<String, AfterHoursAppRule> map = getAfterHoursAppRules();
        if (rule == null) {
            map.remove(packageName);
        } else {
            map.put(packageName, rule.copy());
        }
        setAfterHoursAppRules(map);
    }

    public Set<String> getAfterHoursMutedPackages() {
        if (!prefs.contains(KEY_AFTER_HOURS_MUTED_APPS)) {
            Set<String> def = new HashSet<>();
            def.add(AppDatabase.PKG_TEAMS);
            return def;
        }
        String json = prefs.getString(KEY_AFTER_HOURS_MUTED_APPS, "[]");
        try {
            Type type = new TypeToken<HashSet<String>>() {}.getType();
            Set<String> set = gson.fromJson(json, type);
            return set != null ? set : new HashSet<>();
        } catch (Exception e) {
            return new HashSet<>();
        }
    }

    public void setAfterHoursMutedPackages(Set<String> packages) {
        Set<String> clean = packages != null ? packages : new HashSet<>();
        prefs.edit().putString(KEY_AFTER_HOURS_MUTED_APPS, gson.toJson(clean)).apply();
    }

    public boolean isPackageMutedInAfterHours(String packageName) {
        if (packageName == null) return false;
        AfterHoursAppRule r = getAfterHoursAppRules().get(packageName);
        return r != null && (r.directMuted || r.groupMuted);
    }

    public String getUrgentKeywordsRaw() {
        return prefs.getString(KEY_URGENT_KEYWORDS, DEFAULT_KEYWORDS);
    }

    public void setUrgentKeywordsRaw(String raw) {
        prefs.edit().putString(KEY_URGENT_KEYWORDS, raw == null ? "" : raw).apply();
    }

    public List<String> getUrgentKeywordsList() {
        String raw = getUrgentKeywordsRaw();
        List<String> out = new ArrayList<>();
        if (TextUtils.isEmpty(raw)) return out;
        for (String part : raw.split(",")) {
            String trimmed = part.trim().toLowerCase();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }

    public String getTeamsQuickRepliesRaw() {
        return prefs.getString(KEY_TEAMS_REPLIES, DEFAULT_TEAMS_REPLIES);
    }

    public void setTeamsQuickRepliesRaw(String raw) {
        prefs.edit().putString(KEY_TEAMS_REPLIES, raw == null ? DEFAULT_TEAMS_REPLIES : raw).apply();
    }

    public String getWhatsAppQuickRepliesRaw() {
        return prefs.getString(KEY_WA_REPLIES, DEFAULT_WA_REPLIES);
    }

    public void setWhatsAppQuickRepliesRaw(String raw) {
        prefs.edit().putString(KEY_WA_REPLIES, raw == null ? DEFAULT_WA_REPLIES : raw).apply();
    }

    public String[] getQuickRepliesForPackage(String packageName) {
        String raw = AppDatabase.PKG_TEAMS.equals(packageName)
                ? getTeamsQuickRepliesRaw()
                : getWhatsAppQuickRepliesRaw();
        String[] parts = raw.split("\\|");
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) list.add(t);
        }
        return list.toArray(new String[0]);
    }

    public String getVoiceNotesTreeUri() {
        return prefs.getString(KEY_VOICE_NOTES_TREE_URI, "");
    }

    public void setVoiceNotesTreeUri(String uri) {
        prefs.edit().putString(KEY_VOICE_NOTES_TREE_URI, uri == null ? "" : uri).apply();
    }

    public void resetRepeatCounters() {
        prefs.edit()
                .putLong(KEY_REPEAT_START_TIME_MS, System.currentTimeMillis())
                .putInt(KEY_REPEAT_POSTED_NOTIFS, 0)
                .putInt(KEY_REPEAT_BURSTS_ABSORBED, 0)
                .apply();
    }

    public void incrementRepeatNotifs() {
        prefs.edit().putInt(KEY_REPEAT_POSTED_NOTIFS, prefs.getInt(KEY_REPEAT_POSTED_NOTIFS, 0) + 1).apply();
    }

    public void incrementRepeatBurstsAbsorbed() {
        prefs.edit().putInt(KEY_REPEAT_BURSTS_ABSORBED, prefs.getInt(KEY_REPEAT_BURSTS_ABSORBED, 0) + 1).apply();
    }

    public int getRepeatPostedNotifs() {
        return prefs.getInt(KEY_REPEAT_POSTED_NOTIFS, 0);
    }

    public int getRepeatBurstsAbsorbed() {
        return prefs.getInt(KEY_REPEAT_BURSTS_ABSORBED, 0);
    }

    public Map<String, Long> getMutedChats() {
        return readMap(KEY_MUTED_CHATS_JSON);
    }

    public void muteChatUntil(String conversationKey, long untilMs) {
        Map<String, Long> map = getMutedChats();
        map.put(conversationKey, untilMs);
        saveMap(KEY_MUTED_CHATS_JSON, map);
    }

    public void unmuteChat(String conversationKey) {
        Map<String, Long> map = getMutedChats();
        map.remove(conversationKey);
        saveMap(KEY_MUTED_CHATS_JSON, map);
    }

    public boolean isChatMuted(String conversationKey) {
        Map<String, Long> map = getMutedChats();
        Long until = map.get(conversationKey);
        if (until == null) return false;
        if (System.currentTimeMillis() > until) {
            map.remove(conversationKey);
            saveMap(KEY_MUTED_CHATS_JSON, map);
            return false;
        }
        return true;
    }

    public Map<String, Long> getSnoozedChats() {
        return readMap(KEY_SNOOZED_CHATS_JSON);
    }

    public void snoozeChatUntil(String conversationKey, long untilMs) {
        Map<String, Long> map = getSnoozedChats();
        map.put(conversationKey, untilMs);
        saveMap(KEY_SNOOZED_CHATS_JSON, map);
    }

    public void clearSnooze(String conversationKey) {
        Map<String, Long> map = getSnoozedChats();
        map.remove(conversationKey);
        saveMap(KEY_SNOOZED_CHATS_JSON, map);
    }

    private Map<String, Long> readMap(String key) {
        String json = prefs.getString(key, "{}");
        try {
            Type type = new TypeToken<HashMap<String, Long>>() {}.getType();
            Map<String, Long> map = gson.fromJson(json, type);
            return map != null ? map : new HashMap<>();
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    private void saveMap(String key, Map<String, Long> map) {
        prefs.edit().putString(key, gson.toJson(map)).apply();
    }

    // =========================================================================
    // Timed & Per-Mode Do Not Disturb (DND) System
    // =========================================================================

    public static final int DND_TARGET_GLOBAL = 0;
    public static final int DND_TARGET_MODE = 1;
    public static final int DND_TARGET_APP = 2;
    public static final int DND_TARGET_SENDER = 3;

    public static final int DND_SCOPE_BOTH = 0;
    public static final int DND_SCOPE_DIRECT = 1;
    public static final int DND_SCOPE_GROUP = 2;

    public static final int MODE_DND_NORMAL = 0;
    public static final int MODE_DND_SILENT = 1;
    public static final int MODE_DND_HIDE_VAULT = 2;
    public static final int MODE_DND_ALWAYS_ALERT = 3;

    public static class TimedDndRule {
        public String id = "";
        public int targetType = DND_TARGET_GLOBAL;
        public String targetKey = "";
        public String targetLabel = "";
        public String packageFilter = "*";
        public int chatTypeScope = DND_SCOPE_BOTH;
        public long untilMs = 0L; // 0 = indefinite until resumed
        public boolean allowVips = true;
        public boolean allowUrgentKeywords = false;
        public List<String> allowedSenders = new ArrayList<>();
        public long createdAtMs = 0L;

        public boolean isActiveAt(long nowMs) {
            return untilMs <= 0L || nowMs < untilMs;
        }

        public TimedDndRule copy() {
            TimedDndRule c = new TimedDndRule();
            c.id = id;
            c.targetType = targetType;
            c.targetKey = targetKey;
            c.targetLabel = targetLabel;
            c.packageFilter = packageFilter;
            c.chatTypeScope = chatTypeScope;
            c.untilMs = untilMs;
            c.allowVips = allowVips;
            c.allowUrgentKeywords = allowUrgentKeywords;
            c.allowedSenders = allowedSenders != null ? new ArrayList<>(allowedSenders) : new ArrayList<>();
            c.createdAtMs = createdAtMs;
            return c;
        }
    }

    public static class ModeAppDndSetting {
        public int directState = MODE_DND_NORMAL;
        public int groupState = MODE_DND_NORMAL;

        public ModeAppDndSetting copy() {
            ModeAppDndSetting c = new ModeAppDndSetting();
            c.directState = directState;
            c.groupState = groupState;
            return c;
        }
    }

    public static class ModeDndConfig {
        public int profileId = PROFILE_NORMAL;
        public int defaultBehavior = MODE_DND_NORMAL;
        public boolean allowVips = true;
        public boolean allowUrgentKeywords = false;
        public List<String> allowedSenders = new ArrayList<>();
        public Map<String, ModeAppDndSetting> appSettings = new HashMap<>();

        public ModeDndConfig copy() {
            ModeDndConfig c = new ModeDndConfig();
            c.profileId = profileId;
            c.defaultBehavior = defaultBehavior;
            c.allowVips = allowVips;
            c.allowUrgentKeywords = allowUrgentKeywords;
            c.allowedSenders = allowedSenders != null ? new ArrayList<>(allowedSenders) : new ArrayList<>();
            c.appSettings = new HashMap<>();
            if (appSettings != null) {
                for (Map.Entry<String, ModeAppDndSetting> e : appSettings.entrySet()) {
                    if (e.getValue() != null) {
                        c.appSettings.put(e.getKey(), e.getValue().copy());
                    }
                }
            }
            return c;
        }
    }

    public static String buildTimedDndId(int targetType, String targetKey, String packageFilter, int chatTypeScope) {
        String key = targetKey == null ? "" : targetKey.trim().toLowerCase(java.util.Locale.ROOT);
        String pkg = packageFilter == null || packageFilter.trim().isEmpty() ? "*" : packageFilter.trim();
        return targetType + "|" + key + "|" + pkg + "|" + chatTypeScope;
    }

    public List<TimedDndRule> getTimedDndRules() {
        String json = prefs.getString(KEY_TIMED_DND_RULES_JSON, "[]");
        try {
            Type type = new TypeToken<ArrayList<TimedDndRule>>() {}.getType();
            List<TimedDndRule> list = gson.fromJson(json, type);
            return list != null ? list : new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public List<TimedDndRule> getActiveTimedDndRules(long nowMs) {
        List<TimedDndRule> all = getTimedDndRules();
        List<TimedDndRule> active = new ArrayList<>();
        boolean pruned = false;
        for (TimedDndRule r : all) {
            if (r != null && r.isActiveAt(nowMs)) {
                active.add(r);
            } else {
                pruned = true;
            }
        }
        if (pruned) {
            setTimedDndRules(active);
        }
        return active;
    }

    public void setTimedDndRules(List<TimedDndRule> rules) {
        List<TimedDndRule> clean = rules != null ? rules : new ArrayList<>();
        prefs.edit().putString(KEY_TIMED_DND_RULES_JSON, gson.toJson(clean)).apply();
    }

    public void upsertTimedDndRule(TimedDndRule rule) {
        if (rule == null) return;
        if (TextUtils.isEmpty(rule.id)) {
            rule.id = buildTimedDndId(rule.targetType, rule.targetKey, rule.packageFilter, rule.chatTypeScope);
        }
        if (rule.createdAtMs <= 0L) {
            rule.createdAtMs = System.currentTimeMillis();
        }
        List<TimedDndRule> list = getActiveTimedDndRules(System.currentTimeMillis());
        List<TimedDndRule> next = new ArrayList<>();
        boolean replaced = false;
        for (TimedDndRule existing : list) {
            if (rule.id.equals(existing.id)) {
                next.add(rule.copy());
                replaced = true;
            } else {
                next.add(existing);
            }
        }
        if (!replaced) {
            next.add(rule.copy());
        }
        setTimedDndRules(next);
    }

    public void removeTimedDndRule(String id) {
        if (TextUtils.isEmpty(id)) return;
        List<TimedDndRule> list = getTimedDndRules();
        List<TimedDndRule> next = new ArrayList<>();
        for (TimedDndRule r : list) {
            if (r != null && !id.equals(r.id)) {
                next.add(r);
            }
        }
        setTimedDndRules(next);
    }

    public void clearAllTimedDndRules() {
        setTimedDndRules(new ArrayList<>());
    }

    public long getSoonestTimedDndExpirationMs(long nowMs) {
        long min = Long.MAX_VALUE;
        for (TimedDndRule r : getActiveTimedDndRules(nowMs)) {
            if (r.untilMs > nowMs && r.untilMs < min) {
                min = r.untilMs;
            }
        }
        return min == Long.MAX_VALUE ? 0L : min;
    }

    public Map<Integer, ModeDndConfig> getModeDndConfigs() {
        String json = prefs.getString(KEY_MODE_DND_CONFIGS_JSON, "{}");
        Map<Integer, ModeDndConfig> map = new HashMap<>();
        try {
            Type type = new TypeToken<HashMap<Integer, ModeDndConfig>>() {}.getType();
            Map<Integer, ModeDndConfig> parsed = gson.fromJson(json, type);
            if (parsed != null) {
                map.putAll(parsed);
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    public ModeDndConfig getModeDndConfig(int profileId) {
        ModeDndConfig cfg = getModeDndConfigs().get(profileId);
        if (cfg != null) {
            return cfg.copy();
        }
        ModeDndConfig def = new ModeDndConfig();
        def.profileId = profileId;
        if (profileId == PROFILE_AFTER_HOURS) {
            def.allowVips = true;
            def.allowUrgentKeywords = true;
        }
        return def;
    }

    public void setModeDndConfig(int profileId, ModeDndConfig config) {
        Map<Integer, ModeDndConfig> all = getModeDndConfigs();
        if (config == null) {
            all.remove(profileId);
        } else {
            ModeDndConfig copy = config.copy();
            copy.profileId = profileId;
            all.put(profileId, copy);
        }
        setModeDndConfigs(all);
    }

    public void setModeDndConfigs(Map<Integer, ModeDndConfig> configs) {
        Map<Integer, ModeDndConfig> clean = configs != null ? configs : new HashMap<>();
        prefs.edit().putString(KEY_MODE_DND_CONFIGS_JSON, gson.toJson(clean)).apply();
    }

    public boolean isGlobalDndAllowVips() {
        return prefs.getBoolean(KEY_GLOBAL_DND_ALLOW_VIPS, true);
    }

    public void setGlobalDndAllowVips(boolean allow) {
        prefs.edit().putBoolean(KEY_GLOBAL_DND_ALLOW_VIPS, allow).apply();
    }

    public boolean isGlobalDndAllowUrgent() {
        return prefs.getBoolean(KEY_GLOBAL_DND_ALLOW_URGENT, false);
    }

    public void setGlobalDndAllowUrgent(boolean allow) {
        prefs.edit().putBoolean(KEY_GLOBAL_DND_ALLOW_URGENT, allow).apply();
    }

    public List<String> getGlobalDndAllowedSenders() {
        String json = prefs.getString(KEY_GLOBAL_DND_ALLOWED_SENDERS, "[]");
        try {
            Type type = new TypeToken<ArrayList<String>>() {}.getType();
            List<String> list = gson.fromJson(json, type);
            return list != null ? list : new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public void setGlobalDndAllowedSenders(List<String> senders) {
        List<String> clean = senders != null ? senders : new ArrayList<>();
        prefs.edit().putString(KEY_GLOBAL_DND_ALLOWED_SENDERS, gson.toJson(clean)).apply();
    }

    public boolean isRespectSystemDndEnabled() {
        return prefs.getBoolean(KEY_RESPECT_SYSTEM_DND, true);
    }

    public void setRespectSystemDndEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_RESPECT_SYSTEM_DND, enabled).apply();
    }

    public int getVaultRetentionDays() {
        return prefs.getInt(KEY_VAULT_RETENTION_DAYS, 14);
    }

    public void setVaultRetentionDays(int days) {
        prefs.edit().putInt(KEY_VAULT_RETENTION_DAYS, Math.max(0, days)).apply();
    }

    public void pruneExpiredHistoryIfNeeded(Context context) {
        int days = getVaultRetentionDays();
        if (days <= 0 || context == null) return;
        long now = System.currentTimeMillis();
        long lastPrune = prefs.getLong(KEY_LAST_VAULT_PRUNE_MS, 0L);
        if (now - lastPrune < 6 * 3_600_000L) return;
        prefs.edit().putLong(KEY_LAST_VAULT_PRUNE_MS, now).apply();
        long cutoff = now - (days * 86_400_000L);
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> db.chatMessageDao().deleteExpiredDismissedSync(cutoff));
    }

    // =========================================================================
    // Saved Custom Vibration Presets (reusable across App Rules & Sender Rules)
    // =========================================================================

    public static class CustomVibrationPreset {
        public String id = "";
        public String name = "";
        public String patternMs = "";
    }

    public List<CustomVibrationPreset> getCustomVibrationPresets() {
        String json = prefs.getString(KEY_CUSTOM_VIBRATIONS_JSON, "[]");
        try {
            Type type = new TypeToken<ArrayList<CustomVibrationPreset>>() {}.getType();
            List<CustomVibrationPreset> list = gson.fromJson(json, type);
            return list != null ? list : new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public void setCustomVibrationPresets(List<CustomVibrationPreset> presets) {
        List<CustomVibrationPreset> clean = presets != null ? presets : new ArrayList<>();
        prefs.edit().putString(KEY_CUSTOM_VIBRATIONS_JSON, gson.toJson(clean)).apply();
    }

    public CustomVibrationPreset saveCustomVibrationPreset(String name, String patternMs) {
        String cleanName = name == null ? "" : name.trim();
        String cleanPattern = patternMs == null ? "" : patternMs.trim();
        if (cleanName.isEmpty() || cleanPattern.isEmpty()) return null;

        List<CustomVibrationPreset> list = getCustomVibrationPresets();
        CustomVibrationPreset updated = null;
        for (CustomVibrationPreset p : list) {
            if (p != null && cleanName.equalsIgnoreCase(p.name)) {
                p.name = cleanName;
                p.patternMs = cleanPattern;
                updated = p;
                break;
            }
        }
        if (updated == null) {
            updated = new CustomVibrationPreset();
            updated.id = "vib_" + System.currentTimeMillis();
            updated.name = cleanName;
            updated.patternMs = cleanPattern;
            list.add(updated);
        }
        setCustomVibrationPresets(list);
        return updated;
    }

    public void deleteCustomVibrationPreset(String id) {
        if (TextUtils.isEmpty(id)) return;
        List<CustomVibrationPreset> list = getCustomVibrationPresets();
        List<CustomVibrationPreset> next = new ArrayList<>();
        for (CustomVibrationPreset p : list) {
            if (p != null && !id.equals(p.id)) {
                next.add(p);
            }
        }
        setCustomVibrationPresets(next);
    }
}
