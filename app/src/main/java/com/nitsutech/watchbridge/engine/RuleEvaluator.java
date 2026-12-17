package com.nitsutech.watchbridge.engine;

import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.content.Context;
import android.os.PowerManager;

import com.nitsutech.watchbridge.data.AppDatabase;
import com.nitsutech.watchbridge.data.AppRuleEntity;
import com.nitsutech.watchbridge.data.PrefsManager;
import com.nitsutech.watchbridge.data.SenderRuleEntity;

import java.util.List;
import java.util.Locale;

public class RuleEvaluator {

    public static class Decision {
        public boolean shouldBridge = false;
        public boolean shouldRepeat = false;
        public boolean sourceSilent = false;
        public boolean silentOnWatch = false;
        public boolean coalescedByCooldown = false;
        public boolean suppressedPhoneInUse = false;
        public boolean suppressedAfterHours = false;
        public boolean isVip = false;
        public boolean isUrgentKeyword = false;
        public int repeatIntervalSec = 12;
        public int cooldownSec = 10;
        public int phoneSoundMode = 1; // 0 watch only, 1 watch+phone, 2 loud phone alarm
        public int hapticPattern = 0;
        public String customHapticPattern = "";
        public String matchedRuleName = "Default";
    }

    public static Decision evaluate(Context context, ParsedMessage msg, AppRuleEntity appRule,
                                    List<SenderRuleEntity> senderRules, PrefsManager prefs, long nowMs) {
        return evaluate(context, msg, appRule, senderRules, prefs, nowMs, false);
    }

    public static Decision evaluate(Context context, ParsedMessage msg, AppRuleEntity appRule,
                                    List<SenderRuleEntity> senderRules, PrefsManager prefs, long nowMs,
                                    boolean bypassPhoneInUse) {
        return evaluate(context, msg, appRule, senderRules, prefs, nowMs, bypassPhoneInUse, null);
    }

    public static Decision evaluate(Context context, ParsedMessage msg, AppRuleEntity appRule,
                                    List<SenderRuleEntity> senderRules, PrefsManager prefs, long nowMs,
                                    boolean bypassPhoneInUse, PrefsManager.AfterHoursAppRule ahOverride) {
        Decision d = new Decision();
        if (msg == null || appRule == null) {
            return d;
        }

        int profile = prefs.getActiveProfile();
        boolean repeatMode = profile == PrefsManager.PROFILE_REPEAT;
        boolean workMode = profile == PrefsManager.PROFILE_WORK;
        boolean allowRepeatNow = repeatMode || prefs.isRepeatInAllModesEnabled();

        // 1. Check urgent keywords
        d.isUrgentKeyword = containsUrgentKeyword(msg.senderName + " " + msg.messageText, prefs.getUrgentKeywordsList());

        // 2. Priority 1: Match most specific SenderRule
        SenderRuleEntity matchedSender = findMatchingSenderRule(msg, senderRules);
        if (matchedSender != null) {
            d.isVip = matchedSender.isVip;
            d.matchedRuleName = matchedSender.senderOrChatName;
            d.repeatIntervalSec = Math.max(3, matchedSender.repeatIntervalSec);
            d.cooldownSec = Math.max(0, matchedSender.cooldownSec);
            if (matchedSender.actionMode == 2 && !d.isVip && !d.isUrgentKeyword) {
                d.shouldBridge = false;
                return d;
            }
            d.shouldBridge = true;
            d.shouldRepeat = allowRepeatNow && (matchedSender.actionMode == 0 || d.isVip || d.isUrgentKeyword);
            d.phoneSoundMode = matchedSender.phoneAlarmOverride ? 2 : appRule.phoneSoundMode;
            d.hapticPattern = resolveSenderHapticPattern(matchedSender, appRule, d.isVip, d.isUrgentKeyword);
            d.customHapticPattern = resolveSenderCustomHaptic(matchedSender, appRule, d.isVip, d.isUrgentKeyword);
        } else {
            // 3. Priority 2: App-level & Chat-Type rule
            if (!appRule.enabled && !d.isUrgentKeyword) {
                return d;
            }

            boolean typeEnabled = msg.isGroup ? appRule.groupEnabled : appRule.directEnabled;
            if (!typeEnabled && !d.isUrgentKeyword) {
                return d;
            }

            d.shouldBridge = true;
            d.matchedRuleName = appRule.appName + (msg.isGroup ? " (Group)" : " (Direct)");
            boolean typeRepeat = msg.isGroup ? appRule.groupRepeatEnabled : appRule.directRepeatEnabled;
            d.shouldRepeat = allowRepeatNow && (typeRepeat || d.isUrgentKeyword || msg.isIncomingCall);
            d.repeatIntervalSec = msg.isGroup ? Math.max(3, appRule.groupRepeatIntervalSec) : Math.max(3, appRule.directRepeatIntervalSec);
            d.cooldownSec = msg.isGroup ? Math.max(0, appRule.groupCooldownSec) : Math.max(0, appRule.directCooldownSec);
            d.phoneSoundMode = appRule.phoneSoundMode;
            d.hapticPattern = (d.isUrgentKeyword || msg.isIncomingCall) ? 3 : appRule.hapticPattern;
            d.customHapticPattern = (d.isUrgentKeyword || msg.isIncomingCall) ? "" : (appRule.customHapticPattern != null ? appRule.customHapticPattern : "");
        }

        // Call Boost during Repeat Mode (or whenever repeating across modes is enabled)
        if (msg.isIncomingCall && allowRepeatNow && prefs.isCallBoostEnabled()) {
            d.shouldBridge = true;
            d.shouldRepeat = true;
            d.repeatIntervalSec = 4;
            d.cooldownSec = 0;
            d.phoneSoundMode = 2;
            d.hapticPattern = 3;
        }

        // Temporary Chat Mute check (can only be bypassed by VIP or incoming call)
        if (prefs.isChatMuted(msg.conversationKey) && !d.isVip && !msg.isIncomingCall) {
            d.shouldBridge = false;
            d.shouldRepeat = false;
            return d;
        }

        // Work Focus optional Group Chat mute
        if (workMode && msg.isGroup && prefs.isWorkMuteGroupsEnabled()
                && !d.isVip && !d.isUrgentKeyword && !msg.isIncomingCall
                && (matchedSender == null || matchedSender.silentWatchMode != 3)) {
            d.shouldBridge = false;
            d.shouldRepeat = false;
            return d;
        }

        // Unified DND & After-Hours resolution (Sender/Group > App 1-on-1/Group > Active Mode > Global)
        PrefsManager.AfterHoursAppRule effectiveAh = ahOverride != null
                ? ahOverride
                : prefs.getAfterHoursRuleForPackage(msg.packageName);
        boolean sysDnd = prefs.isRespectSystemDndEnabled() && isSystemDndActive(context);
        DndEngine.DndResolution dndRes = DndEngine.resolve(
                msg,
                appRule,
                matchedSender,
                d.isVip,
                d.isUrgentKeyword,
                profile,
                prefs.getActiveTimedDndRules(nowMs),
                prefs.getModeDndConfig(profile),
                prefs.getModeDndConfig(PrefsManager.PROFILE_AFTER_HOURS),
                effectiveAh,
                prefs.isAutoAfterHoursEnabled(),
                prefs.getAfterHoursStartHour(),
                prefs.getAfterHoursStartMin(),
                prefs.getAfterHoursEndHour(),
                prefs.getAfterHoursEndMin(),
                prefs.isAfterHoursWeekdaysOnly(),
                prefs.isAfterHoursDeliverSilentDefault(),
                sysDnd,
                prefs.isGlobalDndAllowVips(),
                prefs.isGlobalDndAllowUrgent(),
                prefs.getGlobalDndAllowedSenders(),
                nowMs
        );

        if (dndRes.hideAfterHoursVault) {
            d.shouldBridge = false;
            d.shouldRepeat = false;
            d.suppressedAfterHours = true;
            return d;
        }

        // Idea #9: Optional Smart Phone-In-Use Suppression in non-Repeat profiles
        if (!bypassPhoneInUse && !repeatMode && prefs.isPhoneInUseSuppressionEnabled() && !d.isVip && !msg.isIncomingCall && isPhoneActivelyInUse(context)) {
            d.shouldBridge = false;
            d.shouldRepeat = false;
            d.suppressedPhoneInUse = true;
            return d;
        }

        if (dndRes.silenceOnWatch) {
            d.silentOnWatch = true;
            d.shouldRepeat = false;
            d.phoneSoundMode = 0;
            return d;
        }

        // Source chat is muted / silent (no sound & no vibration in WhatsApp/Teams):
        // Bridge normally to thread & watch without repeating and without vibrating the watch.
        if (msg.isSourceSilent && prefs.isRespectSourceMutedEnabled()
                && !d.isVip && !d.isUrgentKeyword && !msg.isIncomingCall && !dndRes.forcedAlert) {
            d.sourceSilent = true;
            d.shouldRepeat = false;
            d.phoneSoundMode = 0;
            return d;
        }

        // Burst Cooling Time check (VIPs, Calls, and Urgent Keywords bypass burst cooldown)
        if (!d.isVip && !d.isUrgentKeyword && !msg.isIncomingCall) {
            if (CooldownTracker.isInCooldown(msg.conversationKey, d.cooldownSec, nowMs)) {
                d.coalescedByCooldown = true;
                return d;
            }
        }

        CooldownTracker.recordAlertDispatched(msg.conversationKey, nowMs);
        return d;
    }

    public static boolean isSessionSilencedByDnd(
            Context context,
            String conversationKey,
            String packageName,
            String senderName,
            String conversationTitle,
            String messageText,
            boolean isGroup,
            boolean isCall,
            AppRuleEntity appRule,
            List<SenderRuleEntity> senderRules,
            PrefsManager prefs,
            long nowMs
    ) {
        if (prefs == null || packageName == null) return false;
        ParsedMessage msg = new ParsedMessage();
        msg.conversationKey = conversationKey == null ? "" : conversationKey;
        msg.packageName = packageName;
        msg.senderName = senderName == null ? "" : senderName;
        msg.conversationTitle = conversationTitle == null ? "" : conversationTitle;
        msg.messageText = messageText == null ? "" : messageText;
        msg.isGroup = isGroup;
        msg.isIncomingCall = isCall;

        SenderRuleEntity matchedSender = findMatchingSenderRule(msg, senderRules);
        boolean isVip = matchedSender != null && matchedSender.isVip;
        boolean isUrgent = containsUrgentKeyword(msg.senderName + " " + msg.messageText, prefs.getUrgentKeywordsList());
        int profile = prefs.getActiveProfile();

        boolean sysDnd = prefs.isRespectSystemDndEnabled() && isSystemDndActive(context);
        DndEngine.DndResolution res = DndEngine.resolve(
                msg,
                appRule,
                matchedSender,
                isVip,
                isUrgent,
                profile,
                prefs.getActiveTimedDndRules(nowMs),
                prefs.getModeDndConfig(profile),
                prefs.getModeDndConfig(PrefsManager.PROFILE_AFTER_HOURS),
                prefs.getAfterHoursRuleForPackage(packageName),
                prefs.isAutoAfterHoursEnabled(),
                prefs.getAfterHoursStartHour(),
                prefs.getAfterHoursStartMin(),
                prefs.getAfterHoursEndHour(),
                prefs.getAfterHoursEndMin(),
                prefs.isAfterHoursWeekdaysOnly(),
                prefs.isAfterHoursDeliverSilentDefault(),
                sysDnd,
                prefs.isGlobalDndAllowVips(),
                prefs.isGlobalDndAllowUrgent(),
                prefs.getGlobalDndAllowedSenders(),
                nowMs
        );
        return res.silenceOnWatch || res.hideAfterHoursVault;
    }

    public static boolean isSystemDndActive(Context context) {
        if (context == null) return false;
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            int filter = nm.getCurrentInterruptionFilter();
            return filter != NotificationManager.INTERRUPTION_FILTER_ALL
                    && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean shouldSilenceOnWatch(
            AppRuleEntity appRule,
            SenderRuleEntity matchedSender,
            boolean isVip,
            boolean isUrgentKeyword,
            boolean isIncomingCall,
            long nowMs
    ) {
        return shouldSilenceOnWatch(appRule, matchedSender, false, isVip, isUrgentKeyword, isIncomingCall, nowMs);
    }

    public static boolean shouldSilenceOnWatch(
            AppRuleEntity appRule,
            SenderRuleEntity matchedSender,
            boolean isGroup,
            boolean isVip,
            boolean isUrgentKeyword,
            boolean isIncomingCall,
            long nowMs
    ) {
        if (isVip || isUrgentKeyword || isIncomingCall) {
            return false;
        }
        if (matchedSender != null) {
            if (matchedSender.silentWatchMode == 3) {
                return false;
            }
            if (matchedSender.silentWatchMode == 1 || matchedSender.silentWatchMode == 2) {
                return com.nitsutech.watchbridge.receiver.ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                        matchedSender.silentWatchMode,
                        matchedSender.silentStartHour, matchedSender.silentStartMin,
                        matchedSender.silentEndHour, matchedSender.silentEndMin,
                        matchedSender.silentDaysMask, nowMs
                );
            }
        }
        if (appRule == null) return false;
        if (isGroup) {
            return com.nitsutech.watchbridge.receiver.ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                    appRule.groupSilentWatchMode,
                    appRule.groupSilentStartHour, appRule.groupSilentStartMin,
                    appRule.groupSilentEndHour, appRule.groupSilentEndMin,
                    appRule.groupSilentDaysMask, nowMs
            );
        }
        return com.nitsutech.watchbridge.receiver.ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                appRule.silentWatchMode,
                appRule.silentStartHour, appRule.silentStartMin,
                appRule.silentEndHour, appRule.silentEndMin,
                appRule.silentDaysMask, nowMs
        );
    }

    private static SenderRuleEntity findMatchingSenderRule(ParsedMessage msg, List<SenderRuleEntity> rules) {
        if (rules == null || rules.isEmpty()) return null;
        String senderLower = msg.senderName.toLowerCase(Locale.ROOT);
        String titleLower = msg.conversationTitle.toLowerCase(Locale.ROOT);
        SenderRuleEntity best = null;
        int bestScore = -1;
        for (SenderRuleEntity r : rules) {
            if (r == null || r.senderOrChatName == null || r.senderOrChatName.trim().isEmpty()) continue;
            if (!"*".equals(r.packageFilter) && !r.packageFilter.equals(msg.packageName)) continue;
            if (r.chatTypeFilter == 1 && msg.isGroup) continue;
            if (r.chatTypeFilter == 2 && !msg.isGroup) continue;

            String q = r.senderOrChatName.toLowerCase(Locale.ROOT).trim();
            boolean matches = senderLower.contains(q) || titleLower.contains(q);
            if (!matches) continue;

            int score = q.length() + (r.isVip ? 100 : 0) + ("*".equals(r.packageFilter) ? 0 : 20);
            if (score > bestScore) {
                bestScore = score;
                best = r;
            }
        }
        return best;
    }

    private static boolean containsUrgentKeyword(String haystack, List<String> keywords) {
        if (haystack == null || keywords == null || keywords.isEmpty()) return false;
        String lower = haystack.toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            if (lower.contains(kw)) return true;
        }
        return false;
    }

    private static boolean isPhoneActivelyInUse(Context context) {
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            boolean screenOn = pm != null && pm.isInteractive();
            boolean unlocked = km == null || !km.isKeyguardLocked();
            return screenOn && unlocked;
        } catch (Exception e) {
            return false;
        }
    }

    public static int resolveSenderHapticPattern(SenderRuleEntity sender, AppRuleEntity app,
                                                 boolean isVip, boolean isUrgentKeyword) {
        if (isUrgentKeyword) return 3;
        if (sender != null && sender.hapticPattern >= 0) return sender.hapticPattern;
        if (isVip) return 3;
        return app != null ? app.hapticPattern : 0;
    }

    public static String resolveSenderCustomHaptic(SenderRuleEntity sender, AppRuleEntity app,
                                                   boolean isVip, boolean isUrgentKeyword) {
        if (isUrgentKeyword) return "";
        if (sender != null && sender.hapticPattern >= 0) {
            return sender.hapticPattern == 4 && sender.customHapticPattern != null ? sender.customHapticPattern : "";
        }
        if (isVip) return "";
        return (app != null && app.hapticPattern == 4 && app.customHapticPattern != null) ? app.customHapticPattern : "";
    }
}
