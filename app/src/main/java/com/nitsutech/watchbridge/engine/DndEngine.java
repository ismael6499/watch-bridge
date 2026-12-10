package com.nitsutech.watchbridge.engine;

import com.nitsutech.watchbridge.data.AppRuleEntity;
import com.nitsutech.watchbridge.data.PrefsManager;
import com.nitsutech.watchbridge.data.SenderRuleEntity;
import com.nitsutech.watchbridge.receiver.ScheduleAndTimerReceiver;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Pure DND evaluation and time-window calculation engine.
 * Enforces strict precedence: Sender/Group > App (1-on-1 / Group) > Active Mode > Global.
 */
public class DndEngine {

    public static class DndResolution {
        public boolean silenceOnWatch = false;
        public boolean hideAfterHoursVault = false;
        public boolean forcedAlert = false;
        public String matchedDndLabel = "";
    }

    public static long computeNextOccurrenceTimeMs(int hour, int minute, long nowMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= nowMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return cal.getTimeInMillis();
    }

    public static List<String> parseAllowedSenders(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }

    public static String joinAllowedSenders(List<String> list) {
        if (list == null || list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String item : list) {
            if (item == null) continue;
            String t = item.trim();
            if (t.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(t);
        }
        return sb.toString();
    }

    public static boolean matchesSenderList(String senderName, String conversationTitle, List<String> patterns) {
        if (patterns == null || patterns.isEmpty()) return false;
        String senderLow = senderName == null ? "" : senderName.toLowerCase(Locale.ROOT);
        String titleLow = conversationTitle == null ? "" : conversationTitle.toLowerCase(Locale.ROOT);
        for (String p : patterns) {
            if (p == null) continue;
            String q = p.trim().toLowerCase(Locale.ROOT);
            if (!q.isEmpty() && (senderLow.contains(q) || titleLow.contains(q))) {
                return true;
            }
        }
        return false;
    }

    public static DndResolution resolve(
            ParsedMessage msg,
            AppRuleEntity appRule,
            SenderRuleEntity matchedSender,
            boolean isVip,
            boolean isUrgentKeyword,
            int activeProfile,
            List<PrefsManager.TimedDndRule> activeTimedRules,
            PrefsManager.ModeDndConfig modeConfig,
            PrefsManager.ModeDndConfig afterHoursModeConfig,
            PrefsManager.AfterHoursAppRule ahRule,
            boolean autoAfterHoursEnabled,
            int ahStartH, int ahStartM,
            int ahEndH, int ahEndM,
            boolean ahWeekdaysOnly,
            long nowMs
    ) {
        return resolve(
                msg, appRule, matchedSender, isVip, isUrgentKeyword, activeProfile,
                activeTimedRules, modeConfig, afterHoursModeConfig, ahRule,
                autoAfterHoursEnabled, ahStartH, ahStartM, ahEndH, ahEndM,
                ahWeekdaysOnly, true, nowMs
        );
    }

    public static DndResolution resolve(
            ParsedMessage msg,
            AppRuleEntity appRule,
            SenderRuleEntity matchedSender,
            boolean isVip,
            boolean isUrgentKeyword,
            int activeProfile,
            List<PrefsManager.TimedDndRule> activeTimedRules,
            PrefsManager.ModeDndConfig modeConfig,
            PrefsManager.ModeDndConfig afterHoursModeConfig,
            PrefsManager.AfterHoursAppRule ahRule,
            boolean autoAfterHoursEnabled,
            int ahStartH, int ahStartM,
            int ahEndH, int ahEndM,
            boolean ahWeekdaysOnly,
            boolean ahDeliverSilentDefault,
            long nowMs
    ) {
        return resolve(
                msg, appRule, matchedSender, isVip, isUrgentKeyword, activeProfile,
                activeTimedRules, modeConfig, afterHoursModeConfig, ahRule,
                autoAfterHoursEnabled, ahStartH, ahStartM, ahEndH, ahEndM,
                ahWeekdaysOnly, ahDeliverSilentDefault,
                false, true, false, null, nowMs
        );
    }

    public static DndResolution resolve(
            ParsedMessage msg,
            AppRuleEntity appRule,
            SenderRuleEntity matchedSender,
            boolean isVip,
            boolean isUrgentKeyword,
            int activeProfile,
            List<PrefsManager.TimedDndRule> activeTimedRules,
            PrefsManager.ModeDndConfig modeConfig,
            PrefsManager.ModeDndConfig afterHoursModeConfig,
            PrefsManager.AfterHoursAppRule ahRule,
            boolean autoAfterHoursEnabled,
            int ahStartH, int ahStartM,
            int ahEndH, int ahEndM,
            boolean ahWeekdaysOnly,
            boolean ahDeliverSilentDefault,
            boolean systemDndActive,
            boolean systemDndAllowVips,
            boolean systemDndAllowUrgent,
            List<String> systemDndAllowedSenders,
            long nowMs
    ) {
        DndResolution res = new DndResolution();
        if (msg == null) return res;

        String pkg = msg.packageName == null ? "" : msg.packageName;
        boolean isGroup = msg.isGroup;
        boolean isCall = msg.isIncomingCall;

        // =====================================================================
        // LAYER 1: PERSONA / GRUPO (Timed Sender DND > Static SenderRule)
        // =====================================================================
        PrefsManager.TimedDndRule timedSender = findBestTimedSenderRule(msg, activeTimedRules, nowMs);
        if (timedSender != null) {
            boolean bypassedByAllowed = matchesSenderList(msg.senderName, msg.conversationTitle, timedSender.allowedSenders);
            boolean bypassedByUrgent = timedSender.allowUrgentKeywords && isUrgentKeyword;
            boolean bypassedByVipInGroup = isGroup && timedSender.allowVips && isVip;
            if (!bypassedByAllowed && !bypassedByUrgent && !bypassedByVipInGroup) {
                res.silenceOnWatch = true;
                res.matchedDndLabel = timedSender.targetLabel;
                return res;
            }
        }

        if (matchedSender != null) {
            if (matchedSender.silentWatchMode == 3) {
                res.forcedAlert = true;
                res.matchedDndLabel = matchedSender.senderOrChatName;
                return res;
            }
            if ((matchedSender.silentWatchMode == 1 || matchedSender.silentWatchMode == 2)
                    && ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                    matchedSender.silentWatchMode,
                    matchedSender.silentStartHour, matchedSender.silentStartMin,
                    matchedSender.silentEndHour, matchedSender.silentEndMin,
                    matchedSender.silentDaysMask, nowMs)) {
                boolean bypassedUrgent = matchedSender.silentAllowUrgent && isUrgentKeyword;
                boolean bypassedVipGroup = isGroup && isVip;
                if (!bypassedUrgent && !bypassedVipGroup) {
                    res.silenceOnWatch = true;
                    res.matchedDndLabel = matchedSender.senderOrChatName;
                    return res;
                }
            }
        }

        // =====================================================================
        // LAYER 2: APP (1-on-1 / Group > Whole App)
        // =====================================================================
        PrefsManager.TimedDndRule timedApp = findBestTimedScopedRule(
                PrefsManager.DND_TARGET_APP, pkg, isGroup, activeTimedRules, nowMs);
        if (timedApp != null) {
            if (!isBypassedByRuleExceptions(msg, isVip, isUrgentKeyword,
                    timedApp.allowVips, timedApp.allowUrgentKeywords, timedApp.allowedSenders)) {
                res.silenceOnWatch = true;
                res.matchedDndLabel = timedApp.targetLabel;
                return res;
            }
        }

        if (appRule != null) {
            int appSilentMode = isGroup ? appRule.groupSilentWatchMode : appRule.silentWatchMode;
            if (appSilentMode == 3) {
                res.forcedAlert = true;
                res.matchedDndLabel = appRule.appName;
                return res;
            }
            boolean appSilentActive = isGroup
                    ? ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                            appRule.groupSilentWatchMode,
                            appRule.groupSilentStartHour, appRule.groupSilentStartMin,
                            appRule.groupSilentEndHour, appRule.groupSilentEndMin,
                            appRule.groupSilentDaysMask, nowMs)
                    : ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                            appRule.silentWatchMode,
                            appRule.silentStartHour, appRule.silentStartMin,
                            appRule.silentEndHour, appRule.silentEndMin,
                            appRule.silentDaysMask, nowMs);
            if (appSilentActive) {
                List<String> appAllowed = parseAllowedSenders(appRule.silentAllowedSenders);
                if (!isBypassedByRuleExceptions(msg, isVip, isUrgentKeyword,
                        appRule.silentAllowVips, appRule.silentAllowUrgent, appAllowed)) {
                    res.silenceOnWatch = true;
                    res.matchedDndLabel = appRule.appName;
                    return res;
                }
            }
        }

        // =====================================================================
        // LAYER 3: ACTIVE MODE (Timed Mode DND > After-Hours > Fixed Mode Config)
        // =====================================================================
        PrefsManager.TimedDndRule timedMode = findBestTimedScopedRule(
                PrefsManager.DND_TARGET_MODE, String.valueOf(activeProfile), isGroup, activeTimedRules, nowMs);
        if (timedMode != null) {
            if (!isBypassedByRuleExceptions(msg, isVip, isUrgentKeyword,
                    timedMode.allowVips, timedMode.allowUrgentKeywords, timedMode.allowedSenders)) {
                res.silenceOnWatch = true;
                res.matchedDndLabel = timedMode.targetLabel;
                return res;
            }
        }

        // 3b. After-Hours Schedule & Per-App 3-State Behavior
        int ahBehavior = ScheduleAndTimerReceiver.getAfterHoursRuleBehaviorNow(
                ahRule,
                isGroup,
                activeProfile == PrefsManager.PROFILE_AFTER_HOURS,
                autoAfterHoursEnabled,
                ahStartH, ahStartM,
                ahEndH, ahEndM,
                ahWeekdaysOnly,
                ahDeliverSilentDefault,
                nowMs
        );
        if (ahBehavior != PrefsManager.AH_BEHAVIOR_NORMAL && !isCall) {
            boolean ahAllowVips = afterHoursModeConfig == null || afterHoursModeConfig.allowVips;
            boolean ahAllowUrgent = afterHoursModeConfig == null || afterHoursModeConfig.allowUrgentKeywords;
            List<String> ahAllowed = afterHoursModeConfig != null ? afterHoursModeConfig.allowedSenders : null;
            boolean bypassed = isBypassedByRuleExceptions(msg, isVip, isUrgentKeyword, ahAllowVips, ahAllowUrgent, ahAllowed);
            if (!bypassed) {
                if (ahBehavior == PrefsManager.AH_BEHAVIOR_HIDE_VAULT) {
                    res.hideAfterHoursVault = true;
                    res.matchedDndLabel = "After-Hours";
                    return res;
                } else if (ahBehavior == PrefsManager.AH_BEHAVIOR_DND_SILENT) {
                    res.silenceOnWatch = true;
                    res.matchedDndLabel = "After-Hours";
                    return res;
                }
            }
        }

        // 3c. Fixed Per-Mode DND Config (Normal, Repeat, Work, After-Hours)
        if (modeConfig != null) {
            int state = modeConfig.defaultBehavior;
            if (modeConfig.appSettings != null) {
                PrefsManager.ModeAppDndSetting appSetting = modeConfig.appSettings.get(pkg);
                if (appSetting != null) {
                    int specific = isGroup ? appSetting.groupState : appSetting.directState;
                    if (specific != PrefsManager.MODE_DND_NORMAL) {
                        state = specific;
                    }
                }
            }
            if (state == PrefsManager.MODE_DND_ALWAYS_ALERT) {
                res.forcedAlert = true;
                return res;
            }
            if (state == PrefsManager.MODE_DND_SILENT || state == PrefsManager.MODE_DND_HIDE_VAULT) {
                boolean bypassed = isBypassedByRuleExceptions(
                        msg, isVip, isUrgentKeyword,
                        modeConfig.allowVips, modeConfig.allowUrgentKeywords, modeConfig.allowedSenders);
                if (!bypassed) {
                    if (state == PrefsManager.MODE_DND_HIDE_VAULT && !isCall) {
                        res.hideAfterHoursVault = true;
                        return res;
                    } else if (state == PrefsManager.MODE_DND_SILENT) {
                        res.silenceOnWatch = true;
                        return res;
                    }
                }
            }
        }

        // =====================================================================
        // LAYER 4: GLOBAL TIMED DND & SYSTEM ANDROID DND
        // =====================================================================
        PrefsManager.TimedDndRule timedGlobal = findBestTimedScopedRule(
                PrefsManager.DND_TARGET_GLOBAL, "", isGroup, activeTimedRules, nowMs);
        if (timedGlobal != null) {
            if (!isBypassedByRuleExceptions(msg, isVip, isUrgentKeyword,
                    timedGlobal.allowVips, timedGlobal.allowUrgentKeywords, timedGlobal.allowedSenders)) {
                res.silenceOnWatch = true;
                res.matchedDndLabel = timedGlobal.targetLabel;
                return res;
            }
        }

        if (systemDndActive) {
            if (!isBypassedByRuleExceptions(msg, isVip, isUrgentKeyword,
                    systemDndAllowVips, systemDndAllowUrgent, systemDndAllowedSenders)) {
                res.silenceOnWatch = true;
                res.matchedDndLabel = "System DND";
                return res;
            }
        }

        return res;
    }

    private static boolean isBypassedByRuleExceptions(
            ParsedMessage msg,
            boolean isVip,
            boolean isUrgentKeyword,
            boolean allowVips,
            boolean allowUrgent,
            List<String> allowedSenders
    ) {
        if (matchesSenderList(msg.senderName, msg.conversationTitle, allowedSenders)) {
            return true;
        }
        if (allowVips && isVip) {
            return true;
        }
        return allowUrgent && isUrgentKeyword;
    }

    private static PrefsManager.TimedDndRule findBestTimedSenderRule(
            ParsedMessage msg,
            List<PrefsManager.TimedDndRule> rules,
            long nowMs
    ) {
        if (rules == null || rules.isEmpty()) return null;
        String senderLow = msg.senderName == null ? "" : msg.senderName.toLowerCase(Locale.ROOT);
        String titleLow = msg.conversationTitle == null ? "" : msg.conversationTitle.toLowerCase(Locale.ROOT);
        PrefsManager.TimedDndRule best = null;
        int bestScore = -1;
        for (PrefsManager.TimedDndRule r : rules) {
            if (r == null || r.targetType != PrefsManager.DND_TARGET_SENDER || !r.isActiveAt(nowMs)) continue;
            if (r.targetKey == null || r.targetKey.trim().isEmpty()) continue;
            String pkgFilter = (r.packageFilter == null || r.packageFilter.trim().isEmpty()) ? "*" : r.packageFilter;
            if (!"*".equals(pkgFilter) && !pkgFilter.equals(msg.packageName)) continue;
            if (r.chatTypeScope == PrefsManager.DND_SCOPE_DIRECT && msg.isGroup) continue;
            if (r.chatTypeScope == PrefsManager.DND_SCOPE_GROUP && !msg.isGroup) continue;

            String q = r.targetKey.trim().toLowerCase(Locale.ROOT);
            if (!senderLow.contains(q) && !titleLow.contains(q)) continue;

            int score = q.length()
                    + ("*".equals(pkgFilter) ? 0 : 20)
                    + (r.chatTypeScope == PrefsManager.DND_SCOPE_BOTH ? 0 : 10);
            if (score > bestScore) {
                bestScore = score;
                best = r;
            }
        }
        return best;
    }

    private static PrefsManager.TimedDndRule findBestTimedScopedRule(
            int targetType,
            String targetKey,
            boolean isGroup,
            List<PrefsManager.TimedDndRule> rules,
            long nowMs
    ) {
        if (rules == null || rules.isEmpty()) return null;
        String expectedKey = targetKey == null ? "" : targetKey;
        PrefsManager.TimedDndRule best = null;
        int bestScore = -1;
        for (PrefsManager.TimedDndRule r : rules) {
            if (r == null || r.targetType != targetType || !r.isActiveAt(nowMs)) continue;
            if (targetType != PrefsManager.DND_TARGET_GLOBAL) {
                String rKey = r.targetKey == null ? "" : r.targetKey;
                if (!expectedKey.equals(rKey)) continue;
            }
            if (r.chatTypeScope == PrefsManager.DND_SCOPE_DIRECT && isGroup) continue;
            if (r.chatTypeScope == PrefsManager.DND_SCOPE_GROUP && !isGroup) continue;

            int score = r.chatTypeScope == PrefsManager.DND_SCOPE_BOTH ? 1 : 10;
            if (score > bestScore) {
                bestScore = score;
                best = r;
            }
        }
        return best;
    }
}
