package com.nitsutech.watchbridge.service;

import android.app.ActivityOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;

import com.nitsutech.watchbridge.R;
import com.nitsutech.watchbridge.data.AppDatabase;
import com.nitsutech.watchbridge.data.AppRuleEntity;
import com.nitsutech.watchbridge.data.ChatMessageEntity;
import com.nitsutech.watchbridge.data.PrefsManager;
import com.nitsutech.watchbridge.data.SenderRuleEntity;
import com.nitsutech.watchbridge.engine.ActionCache;
import com.nitsutech.watchbridge.engine.CooldownTracker;
import com.nitsutech.watchbridge.engine.NotificationParser;
import com.nitsutech.watchbridge.engine.ParsedMessage;
import com.nitsutech.watchbridge.engine.RuleEvaluator;
import com.nitsutech.watchbridge.receiver.ScheduleAndTimerReceiver;
import com.nitsutech.watchbridge.wear.WearDataLayerManager;
import com.nitsutech.watchbridge.widget.BridgeWidgetUpdater;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Single unified controller for Profile switching, Reply execution, Mark Read, Snooze, Mute, VIP,
 * and Watch <-> Phone command execution.
 */
public class ProfileController {

    public static long computeEndTimeForMinutes(int minutes, long nowMs) {
        return minutes > 0 ? nowMs + (minutes * 60_000L) : 0L;
    }

    public static String formatTriggerTimeHm(long triggerMs) {
        if (triggerMs <= 0L) return "";
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(triggerMs));
    }

    public static long computeModeEndTimeMs(int newProfile, int customMinutes, int defaultMinutes, long nowMs) {
        if (newProfile == PrefsManager.PROFILE_NORMAL) {
            return 0L;
        }
        int durationMin = customMinutes >= 0 ? customMinutes : defaultMinutes;
        return computeEndTimeForMinutes(durationMin, nowMs);
    }

    public static void setProfile(Context context, int newProfile, int customModeMinutes) {
        PrefsManager prefs = new PrefsManager(context);
        int previousProfile = prefs.getActiveProfile();
        prefs.setActiveProfile(newProfile);

        long endMs = computeModeEndTimeMs(
                newProfile, customModeMinutes, prefs.getDefaultRepeatDurationMin(), System.currentTimeMillis());
        if (endMs > 0L) {
            prefs.setRepeatEndTimeMs(endMs);
            ScheduleAndTimerReceiver.scheduleRepeatAutoOff(context, endMs);
        } else {
            prefs.setRepeatEndTimeMs(0L);
            ScheduleAndTimerReceiver.cancelRepeatAutoOff(context);
        }

        if (newProfile == PrefsManager.PROFILE_REPEAT) {
            if (previousProfile != PrefsManager.PROFILE_REPEAT) {
                prefs.resetRepeatCounters();
            }
        } else if (previousProfile == PrefsManager.PROFILE_REPEAT) {
            PersistentRepeatForegroundService.stopRepeatForeground(context);
        }

        PersistentRepeatForegroundService.stopSessionsSilencedByDnd(context);
        BridgeWidgetUpdater.updateAllWidgets(context);
        WearDataLayerManager.syncStateAsync(context);
        context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                .setPackage(context.getPackageName()));
    }

    public static void setModeTimerDuration(Context context, int minutes) {
        if (context == null) return;
        int safeMin = Math.max(0, minutes);
        PrefsManager prefs = new PrefsManager(context);
        prefs.setDefaultRepeatDurationMin(safeMin);
        int active = prefs.getActiveProfile();
        if (active != PrefsManager.PROFILE_NORMAL) {
            setProfile(context, active, safeMin);
        } else {
            BridgeWidgetUpdater.updateAllWidgets(context);
            WearDataLayerManager.syncStateAsync(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        }
    }

    public static void startTimedDnd(Context context, PrefsManager.TimedDndRule rule) {
        if (context == null || rule == null) return;
        PrefsManager prefs = new PrefsManager(context);
        prefs.upsertTimedDndRule(rule);
        ScheduleAndTimerReceiver.scheduleNextDndExpirationAlarm(context, prefs);
        PersistentRepeatForegroundService.stopSessionsSilencedByDnd(context);
        BridgeWidgetUpdater.updateAllWidgets(context);
        WearDataLayerManager.syncStateAsync(context);
        context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                .setPackage(context.getPackageName()));
    }

    public static void resumeDndRule(Context context, String ruleId) {
        if (context == null) return;
        PrefsManager prefs = new PrefsManager(context);
        if ("ALL".equals(ruleId) || TextUtils.isEmpty(ruleId)) {
            prefs.clearAllTimedDndRules();
        } else {
            prefs.removeTimedDndRule(ruleId);
        }
        ScheduleAndTimerReceiver.scheduleNextDndExpirationAlarm(context, prefs);
        BridgeWidgetUpdater.updateAllWidgets(context);
        WearDataLayerManager.syncStateAsync(context);
        context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                .setPackage(context.getPackageName()));
    }

    public static void toggleRepeatMode(Context context) {
        PrefsManager prefs = new PrefsManager(context);
        if (prefs.isRepeatMode()) {
            setProfile(context, PrefsManager.PROFILE_NORMAL, 0);
        } else {
            setProfile(context, PrefsManager.PROFILE_REPEAT, prefs.getDefaultRepeatDurationMin());
        }
    }

    public static boolean executeReply(Context context, String conversationKey, String replyText) {
        if (TextUtils.isEmpty(conversationKey) || TextUtils.isEmpty(replyText)) {
            return false;
        }
        boolean dispatchedToOriginalApp = false;
        ActionCache.CachedActions cached = ActionCache.get(conversationKey);
        if (cached != null && cached.replyAction != null && cached.replyAction.actionIntent != null) {
            RemoteInput[] remoteInputs = cached.replyAction.getRemoteInputs();
            if (remoteInputs != null && remoteInputs.length > 0) {
                try {
                    Intent replyIntent = new Intent();
                    Bundle bundle = new Bundle();
                    for (RemoteInput ri : remoteInputs) {
                        bundle.putCharSequence(ri.getResultKey(), replyText);
                    }
                    RemoteInput.addResultsToIntent(remoteInputs, replyIntent, bundle);
                    ActionCache.recordOutgoingReply(conversationKey, replyText);
                    cached.replyAction.actionIntent.send(context, 0, replyIntent);
                    dispatchedToOriginalApp = true;
                } catch (PendingIntent.CanceledException ignored) {
                }
            }
        }

        PersistentRepeatForegroundService.stopChatSession(context, conversationKey);
        ProxyNotificationHelper.cancelNotificationForChat(context, conversationKey);

        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            db.chatMessageDao().markConversationRead(conversationKey);
            ChatMessageEntity outgoing = new ChatMessageEntity();
            outgoing.conversationKey = conversationKey;
            outgoing.packageName = cached != null ? cached.packageName : "";
            outgoing.appLabel = cached != null ? cached.appLabel : "";
            outgoing.conversationTitle = cached != null ? cached.conversationTitle : "";
            outgoing.senderName = context.getString(R.string.me_label);
            outgoing.messageText = replyText;
            outgoing.timestamp = System.currentTimeMillis();
            outgoing.isOutgoing = true;
            outgoing.isRead = true;
            outgoing.isDismissed = true;
            db.chatMessageDao().insert(outgoing);
            WearDataLayerManager.syncStateBlocking(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        });
        return dispatchedToOriginalApp;
    }

    public static void executeAnswerCall(Context context, String conversationKey) {
        ActionCache.CachedActions cached = ActionCache.get(conversationKey);
        if (cached != null) {
            if (!TextUtils.isEmpty(cached.originalNotificationKey)) {
                ActionCache.clearActiveCallForSbnKey(cached.originalNotificationKey);
            }
            if (cached.answerCallIntent != null) {
                sendCallPendingIntent(cached.answerCallIntent);
            }
        }
        AlertAudioHelper.routeCallAudioToWatchBluetooth(context);
        PersistentRepeatForegroundService.stopChatSession(context, conversationKey);
        ProxyNotificationHelper.cancelNotificationForChat(context, conversationKey);
        WearDataLayerManager.sendCallEndedAsync(context, conversationKey);
    }

    public static void executeDeclineCall(Context context, String conversationKey) {
        ActionCache.CachedActions cached = ActionCache.get(conversationKey);
        if (cached != null) {
            if (!TextUtils.isEmpty(cached.originalNotificationKey)) {
                ActionCache.clearActiveCallForSbnKey(cached.originalNotificationKey);
            }
            if (cached.declineCallIntent != null) {
                sendCallPendingIntent(cached.declineCallIntent);
            }
        }
        AlertAudioHelper.clearCallAudioRouting(context);
        PersistentRepeatForegroundService.stopChatSession(context, conversationKey);
        ProxyNotificationHelper.cancelNotificationForChat(context, conversationKey);
        WearDataLayerManager.sendCallEndedAsync(context, conversationKey);
    }

    public static void executeCustomAction(Context context, String conversationKey, int actionIndex) {
        if (TextUtils.isEmpty(conversationKey) || actionIndex < 0) return;
        ActionCache.CachedActions cached = ActionCache.get(conversationKey);
        if (cached != null && cached.extraActions != null && actionIndex < cached.extraActions.size()) {
            Notification.Action act = cached.extraActions.get(actionIndex);
            if (act != null && act.actionIntent != null) {
                sendCallPendingIntent(act.actionIntent);
            }
        }
        PersistentRepeatForegroundService.stopChatSession(context, conversationKey);
        ProxyNotificationHelper.cancelNotificationForChat(context, conversationKey);
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            db.chatMessageDao().markConversationRead(conversationKey);
            WearDataLayerManager.syncStateBlocking(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        });
    }

    private static void sendCallPendingIntent(PendingIntent pi) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions opts = ActivityOptions.makeBasic();
                opts.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                pi.send(null, 0, null, null, null, null, opts.toBundle());
            } else {
                pi.send();
            }
        } catch (Exception e) {
            try {
                pi.send();
            } catch (PendingIntent.CanceledException ignored) {
            }
        }
    }

    public static void executeMarkAsRead(Context context, String conversationKey) {
        if (TextUtils.isEmpty(conversationKey)) return;
        ActionCache.CachedActions cached = ActionCache.get(conversationKey);
        if (cached != null && cached.markReadAction != null && cached.markReadAction.actionIntent != null) {
            try {
                cached.markReadAction.actionIntent.send();
            } catch (PendingIntent.CanceledException ignored) {
            }
        }
        PersistentRepeatForegroundService.stopChatSession(context, conversationKey);
        ProxyNotificationHelper.cancelNotificationForChat(context, conversationKey);
        BridgeNotificationListenerService.cancelOriginalForConversation(conversationKey);
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            db.chatMessageDao().markConversationRead(conversationKey);
            WearDataLayerManager.syncStateBlocking(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        });
    }

    public static void dismissConversation(Context context, String conversationKey) {
        if (TextUtils.isEmpty(conversationKey)) return;
        PersistentRepeatForegroundService.stopChatSession(context, conversationKey);
        ProxyNotificationHelper.cancelNotificationForChat(context, conversationKey);
        BridgeNotificationListenerService.cancelOriginalForConversation(conversationKey);
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            db.chatMessageDao().dismissConversation(conversationKey);
            WearDataLayerManager.syncStateBlocking(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        });
    }

    public static void dismissSingleMessage(Context context, long messageId) {
        if (messageId <= 0) return;
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            db.chatMessageDao().dismissMessageById(messageId);
            WearDataLayerManager.syncStateBlocking(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        });
    }

    public static void deleteVaultOrHistoryItem(Context context, long messageId) {
        if (messageId <= 0) return;
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            db.chatMessageDao().deleteById(messageId);
            WearDataLayerManager.syncStateBlocking(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        });
    }

    public static void clearDeletedVault(Context context) {
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            db.chatMessageDao().deleteAllDeletedVault();
            WearDataLayerManager.syncStateBlocking(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        });
    }

    public static void snoozeChat(Context context, String conversationKey, int minutes) {
        if (TextUtils.isEmpty(conversationKey)) return;
        PrefsManager prefs = new PrefsManager(context);
        long until = System.currentTimeMillis() + (Math.max(1, minutes) * 60_000L);
        prefs.snoozeChatUntil(conversationKey, until);
        ProxyNotificationHelper.cancelNotificationForChat(context, conversationKey);
        ScheduleAndTimerReceiver.scheduleSnoozeWakeup(context, conversationKey, until);
        WearDataLayerManager.syncStateAsync(context);
        context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                .setPackage(context.getPackageName()));
    }

    public static void muteChat(Context context, String conversationKey, int minutes) {
        if (TextUtils.isEmpty(conversationKey)) return;
        PrefsManager prefs = new PrefsManager(context);
        if (minutes <= 0) {
            prefs.unmuteChat(conversationKey);
        } else {
            prefs.muteChatUntil(conversationKey, System.currentTimeMillis() + (minutes * 60_000L));
            PersistentRepeatForegroundService.stopChatSession(context, conversationKey);
            ProxyNotificationHelper.cancelNotificationForChat(context, conversationKey);
        }
        WearDataLayerManager.syncStateAsync(context);
        context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                .setPackage(context.getPackageName()));
    }

    public static void toggleVipForSender(Context context, String senderName, String packageName) {
        if (TextUtils.isEmpty(senderName)) return;
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            SenderRuleEntity existing = db.senderRuleDao().getExactByNameSync(senderName.trim());
            if (existing != null) {
                existing.isVip = !existing.isVip;
                if (existing.isVip) {
                    existing.actionMode = 0;
                    existing.cooldownSec = 0;
                }
                db.senderRuleDao().upsert(existing);
            } else {
                SenderRuleEntity vipRule = new SenderRuleEntity();
                vipRule.senderOrChatName = senderName.trim();
                vipRule.packageFilter = TextUtils.isEmpty(packageName) ? "*" : packageName;
                vipRule.chatTypeFilter = 0;
                vipRule.actionMode = 0;
                vipRule.repeatIntervalSec = 10;
                vipRule.cooldownSec = 0;
                vipRule.isVip = true;
                vipRule.phoneAlarmOverride = true;
                db.senderRuleDao().upsert(vipRule);
            }
            WearDataLayerManager.syncStateBlocking(context);
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
        });
    }

    public static void setPhoneRingerMode(Context context, int ringerMode) {
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (ringerMode == AudioManager.RINGER_MODE_SILENT) {
                if (nm != null && !nm.isNotificationPolicyAccessGranted()) {
                    Intent i = new Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(i);
                    return;
                }
            } else if (nm != null && nm.isNotificationPolicyAccessGranted()) {
                if (nm.getCurrentInterruptionFilter() != android.app.NotificationManager.INTERRUPTION_FILTER_ALL) {
                    nm.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL);
                }
            }
            if (am != null) {
                am.setRingerMode(ringerMode);
            }
        } catch (Exception ignored) {
        }
        WearDataLayerManager.syncStateAsync(context);
    }

    public static void toggleAppEnabled(Context context, String packageName, boolean enabled) {
        if (TextUtils.isEmpty(packageName)) return;
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            AppRuleEntity r = db.appRuleDao().getByPackageSync(packageName);
            if (r != null) {
                r.enabled = enabled;
                db.appRuleDao().upsert(r);
                WearDataLayerManager.syncStateBlocking(context);
                context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                        .setPackage(context.getPackageName()));
            }
        });
    }

    public static void toggleAppGroupEnabled(Context context, String packageName, boolean groupEnabled) {
        if (TextUtils.isEmpty(packageName)) return;
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            AppRuleEntity r = db.appRuleDao().getByPackageSync(packageName);
            if (r != null) {
                r.groupEnabled = groupEnabled;
                db.appRuleDao().upsert(r);
                WearDataLayerManager.syncStateBlocking(context);
                context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                        .setPackage(context.getPackageName()));
            }
        });
    }

    public static void updateAppTimers(Context context, String packageName, int repeatSec, int cooldownSec) {
        if (TextUtils.isEmpty(packageName)) return;
        AppDatabase db = AppDatabase.getInstance(context);
        db.executor().execute(() -> {
            AppRuleEntity r = db.appRuleDao().getByPackageSync(packageName);
            if (r != null) {
                if (repeatSec > 0) r.directRepeatIntervalSec = repeatSec;
                if (cooldownSec >= 0) r.directCooldownSec = cooldownSec;
                db.appRuleDao().upsert(r);
                WearDataLayerManager.syncStateBlocking(context);
                context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                        .setPackage(context.getPackageName()));
            }
        });
    }

    public static void triggerTestAlert(Context context) {
        AppDatabase db = AppDatabase.getInstance(context);
        PrefsManager prefs = new PrefsManager(context);
        db.executor().execute(() -> {
            String testKey = "test|" + AppDatabase.PKG_TEAMS + "|watchbridge-test";
            ChatMessageEntity msg = new ChatMessageEntity();
            msg.conversationKey = testKey;
            msg.packageName = AppDatabase.PKG_TEAMS;
            msg.appLabel = "Microsoft Teams";
            msg.conversationTitle = "WatchBridge Test Ping";
            msg.senderName = "Test Alert (Teams)";
            msg.messageText = context.getString(R.string.test_alert_message_body);
            msg.timestamp = System.currentTimeMillis();
            msg.isGroup = false;
            msg.notificationKind = com.nitsutech.watchbridge.wear.WearProtocol.KIND_CHAT;
            msg.canReply = true;
            msg.canMarkRead = true;
            msg.hasVoiceNote = true;
            db.chatMessageDao().insert(msg);

            List<ChatMessageEntity> thread = db.chatMessageDao().getActiveThreadSync(testKey);
            if (prefs.isPhoneBridgeNotifEnabled()) {
                ProxyNotificationHelper.postOrRepingProxyNotification(
                        context, testKey, AppDatabase.PKG_TEAMS, "Microsoft Teams",
                        "WatchBridge Test Ping", false, true, false, false, thread, prefs
                );
            }

            com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload tick =
                    new com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload();
            tick.conversationKey = testKey;
            tick.packageName = AppDatabase.PKG_TEAMS;
            tick.appLabel = "Microsoft Teams";
            tick.conversationTitle = "WatchBridge Test Ping";
            tick.senderName = "Test Alert (Teams)";
            tick.messageText = msg.messageText;
            tick.attemptCount = 1;
            tick.hapticPattern = 0;
            tick.escalationLevel = 1;
            tick.notificationKind = com.nitsutech.watchbridge.wear.WearProtocol.KIND_CHAT;
            tick.canReply = true;
            tick.canMarkRead = true;
            tick.isRepeating = true;
            tick.hasVoiceNote = true;
            tick.quickReplies = java.util.Arrays.asList(prefs.getQuickRepliesForPackage(AppDatabase.PKG_TEAMS));
            WearDataLayerManager.syncStateBlocking(context);
            WearDataLayerManager.sendAlertTickAsync(context, tick);

            PersistentRepeatForegroundService.enqueueRepeat(
                    context, testKey, AppDatabase.PKG_TEAMS, "Microsoft Teams",
                    "WatchBridge Test Ping", "Test Alert (Teams)",
                    msg.messageText, false, false, 10, 0, 0, true, ""
            );
        });
    }

    public static void triggerTestNormalTeamsMessage(Context context, java.util.function.Consumer<String> onResult) {
        AppDatabase db = AppDatabase.getInstance(context);
        PrefsManager prefs = new PrefsManager(context);
        db.executor().execute(() -> {
            db.ensureDefaultsSync();
            long now = System.currentTimeMillis();
            String convKey = "test-normal|" + AppDatabase.PKG_TEAMS + "|sample-chat";
            CooldownTracker.clearCooldown(convKey);

            ParsedMessage parsed = new ParsedMessage();
            parsed.conversationKey = convKey;
            parsed.packageName = AppDatabase.PKG_TEAMS;
            parsed.appLabel = "Microsoft Teams";
            parsed.conversationTitle = "Teams Normal Test";
            parsed.senderName = context.getString(R.string.test_normal_sender_name);
            parsed.messageText = context.getString(R.string.test_normal_message_body);
            parsed.timestamp = now;
            parsed.isGroup = false;
            parsed.isIncomingCall = false;
            parsed.isSourceSilent = false;
            parsed.notificationKind = com.nitsutech.watchbridge.wear.WearProtocol.KIND_CHAT;
            parsed.canReply = true;
            parsed.canMarkRead = true;

            AppRuleEntity appRule = db.appRuleDao().getByPackageSync(AppDatabase.PKG_TEAMS);
            List<SenderRuleEntity> senderRules = db.senderRuleDao().getAllSync();
            RuleEvaluator.Decision decision = RuleEvaluator.evaluate(
                    context, parsed, appRule, senderRules, prefs, now, true);

            if (!decision.shouldBridge) {
                if (decision.suppressedAfterHours) {
                    ChatMessageEntity entity = new ChatMessageEntity();
                    entity.conversationKey = convKey;
                    entity.packageName = parsed.packageName;
                    entity.appLabel = parsed.appLabel;
                    entity.conversationTitle = parsed.conversationTitle;
                    entity.senderName = parsed.senderName;
                    entity.messageText = parsed.messageText;
                    entity.timestamp = now;
                    entity.isDismissed = true;
                    entity.isAfterHoursMuted = true;
                    db.chatMessageDao().insert(entity);
                }
                String msg = context.getString(R.string.toast_test_normal_blocked);
                if (onResult != null) onResult.accept(msg);
                return;
            }

            ChatMessageEntity entity = new ChatMessageEntity();
            entity.conversationKey = convKey;
            entity.packageName = parsed.packageName;
            entity.appLabel = parsed.appLabel;
            entity.conversationTitle = parsed.conversationTitle;
            entity.senderName = parsed.senderName;
            entity.messageText = parsed.messageText;
            entity.timestamp = now;
            entity.isGroup = false;
            entity.notificationKind = parsed.notificationKind;
            entity.canReply = true;
            entity.canMarkRead = true;
            entity.wasSilenced = decision.silentOnWatch;
            db.chatMessageDao().insert(entity);

            List<ChatMessageEntity> thread = db.chatMessageDao().getActiveThreadSync(convKey);
            if (prefs.isPhoneBridgeNotifEnabled()) {
                ProxyNotificationHelper.postOrRepingProxyNotification(
                        context, convKey, parsed.packageName, parsed.appLabel,
                        parsed.conversationTitle, false, false, decision.silentOnWatch,
                        false, decision.silentOnWatch, thread, prefs
                );
            }
            if (!decision.silentOnWatch) {
                AlertAudioHelper.playPhoneAlert(context, decision.phoneSoundMode, false);
            }

            com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload tick =
                    new com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload();
            tick.conversationKey = convKey;
            tick.packageName = parsed.packageName;
            tick.appLabel = parsed.appLabel;
            tick.conversationTitle = parsed.conversationTitle;
            tick.senderName = parsed.senderName;
            tick.messageText = parsed.messageText;
            tick.attemptCount = 1;
            tick.hapticPattern = decision.hapticPattern;
            tick.customHapticPattern = decision.customHapticPattern;
            tick.escalationLevel = 1;
            tick.notificationKind = parsed.notificationKind;
            tick.canReply = true;
            tick.canMarkRead = true;
            tick.isRepeating = decision.shouldRepeat;
            tick.silentOnWatch = decision.silentOnWatch;
            tick.quickReplies = java.util.Arrays.asList(prefs.getQuickRepliesForPackage(parsed.packageName));
            WearDataLayerManager.syncAndSendAlertBlocking(context, tick);

            String resultMsg;
            if (decision.silentOnWatch) {
                resultMsg = context.getString(R.string.toast_test_normal_silent);
            } else if (decision.shouldRepeat) {
                PersistentRepeatForegroundService.enqueueRepeat(
                        context, convKey, parsed.packageName, parsed.appLabel,
                        parsed.conversationTitle, parsed.senderName, parsed.messageText,
                        false, false, decision.repeatIntervalSec,
                        decision.phoneSoundMode, decision.hapticPattern, decision.customHapticPattern,
                        false, "", false
                );
                resultMsg = context.getString(R.string.toast_test_normal_repeat_fmt, decision.repeatIntervalSec);
            } else {
                resultMsg = context.getString(R.string.toast_test_normal_once);
            }
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
            if (onResult != null) onResult.accept(resultMsg);
        });
    }

    public static void triggerTestCall(Context context) {
        com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload tick =
                new com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload();
        tick.conversationKey = "test|" + AppDatabase.PKG_WHATSAPP + "|test-call";
        tick.packageName = AppDatabase.PKG_WHATSAPP;
        tick.appLabel = "WhatsApp";
        tick.conversationTitle = "Test Call (WhatsApp)";
        tick.senderName = "Test Call (WhatsApp)";
        tick.messageText = "Incoming call";
        tick.attemptCount = 1;
        tick.hapticPattern = 3;
        tick.escalationLevel = 3;
        tick.notificationKind = com.nitsutech.watchbridge.wear.WearProtocol.KIND_CALL;
        tick.isCall = true;
        tick.canAnswerCall = true;
        tick.canDeclineCall = true;
        WearDataLayerManager.sendAlertTickAsync(context, tick);
    }

    public static void triggerTestImageMessage(Context context, int photoCount, java.util.function.Consumer<String> onResult) {
        final int count = Math.max(0, Math.min(6, photoCount));
        AppDatabase db = AppDatabase.getInstance(context);
        PrefsManager prefs = new PrefsManager(context);
        db.executor().execute(() -> {
            db.ensureDefaultsSync();
            long now = System.currentTimeMillis();
            String convKey = "test-img|" + AppDatabase.PKG_WHATSAPP + "|photo-test";

            ParsedMessage parsed = new ParsedMessage();
            parsed.conversationKey = convKey;
            parsed.packageName = AppDatabase.PKG_WHATSAPP;
            parsed.appLabel = "WhatsApp";
            parsed.conversationTitle = context.getString(R.string.test_images_conv_title);
            parsed.senderName = context.getString(R.string.test_images_sender_name);
            parsed.timestamp = now;
            parsed.isGroup = false;
            parsed.notificationKind = com.nitsutech.watchbridge.wear.WearProtocol.KIND_CHAT;
            parsed.canReply = true;
            parsed.canMarkRead = true;
            if (count == 0) {
                parsed.messageText = context.getString(R.string.test_images_msg_zero);
            } else if (count == 1) {
                parsed.messageText = context.getString(R.string.test_images_msg_one);
            } else {
                parsed.messageText = context.getString(R.string.test_images_msg_multi_fmt, count);
            }

            if (count > 0) {
                int[] palette = new int[]{0xFF1565C0, 0xFF2E7D32, 0xFFEF6C00, 0xFF6A1B9A};
                int sampleCount = Math.min(count, 4);
                List<Bitmap> bitmaps = new ArrayList<>(sampleCount);
                for (int i = 0; i < sampleCount; i++) {
                    bitmaps.add(createSamplePhotoBitmap(i + 1, palette[i]));
                }
                NotificationParser.saveBitmapsToMediaFields(context, bitmaps, count, parsed);
            }

            ChatMessageEntity entity = new ChatMessageEntity();
            entity.conversationKey = convKey;
            entity.packageName = parsed.packageName;
            entity.appLabel = parsed.appLabel;
            entity.conversationTitle = parsed.conversationTitle;
            entity.senderName = parsed.senderName;
            entity.messageText = parsed.messageText;
            entity.timestamp = now;
            entity.isGroup = false;
            entity.notificationKind = parsed.notificationKind;
            entity.canReply = true;
            entity.canMarkRead = true;
            entity.mediaPath = parsed.mediaPath;
            entity.mediaBase64 = parsed.mediaBase64;
            db.chatMessageDao().insert(entity);

            List<ChatMessageEntity> thread = db.chatMessageDao().getActiveThreadSync(convKey);
            if (prefs.isPhoneBridgeNotifEnabled()) {
                ProxyNotificationHelper.postOrRepingProxyNotification(
                        context, convKey, parsed.packageName, parsed.appLabel,
                        parsed.conversationTitle, false, false, false,
                        false, false, thread, prefs
                );
            }

            com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload tick =
                    new com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload();
            tick.conversationKey = convKey;
            tick.packageName = parsed.packageName;
            tick.appLabel = parsed.appLabel;
            tick.conversationTitle = parsed.conversationTitle;
            tick.senderName = parsed.senderName;
            tick.messageText = parsed.messageText;
            tick.attemptCount = 1;
            tick.hapticPattern = 1;
            tick.escalationLevel = 1;
            tick.notificationKind = parsed.notificationKind;
            tick.canReply = true;
            tick.canMarkRead = true;
            tick.isRepeating = false;
            tick.silentOnWatch = false;
            tick.mediaBase64 = parsed.mediaBase64;
            tick.appColor = 0xFF21C063;
            tick.quickReplies = Arrays.asList(prefs.getQuickRepliesForPackage(AppDatabase.PKG_WHATSAPP));
            WearDataLayerManager.syncAndSendAlertBlocking(context, tick);

            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
            if (onResult != null) {
                onResult.accept(context.getString(R.string.toast_test_images_sent_fmt, count));
            }
        });
    }

    private static Bitmap createSamplePhotoBitmap(int index, int bgColor) {
        Bitmap bmp = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(bgColor);

        Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        circlePaint.setColor(0x33FFFFFF);
        canvas.drawCircle(120f, 120f, 76f, circlePaint);

        Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        borderPaint.setColor(0x55FFFFFF);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(6f);
        canvas.drawRect(8f, 8f, 232f, 232f, borderPaint);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(68f);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float centerY = 120f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText("#" + index, 120f, centerY, textPaint);
        return bmp;
    }

    public static void triggerTestAppMessage(Context context, AppRuleEntity ruleSnapshot, boolean isGroup,
                                             java.util.function.Consumer<String> onResult) {
        triggerTestAppMessage(context, ruleSnapshot, isGroup, null, onResult);
    }

    public static void triggerTestAppMessage(Context context, AppRuleEntity ruleSnapshot, boolean isGroup,
                                             PrefsManager.AfterHoursAppRule ahOverride,
                                             java.util.function.Consumer<String> onResult) {
        AppDatabase db = AppDatabase.getInstance(context);
        PrefsManager prefs = new PrefsManager(context);
        db.executor().execute(() -> {
            db.ensureDefaultsSync();
            long now = System.currentTimeMillis();
            AppRuleEntity appRule = ruleSnapshot != null
                    ? ruleSnapshot
                    : db.appRuleDao().getByPackageSync(AppDatabase.PKG_TEAMS);
            if (appRule == null) {
                if (onResult != null) onResult.accept(context.getString(R.string.toast_test_app_blocked_disabled));
                return;
            }

            String convKey = "test-app|" + appRule.packageName + "|" + (isGroup ? "grp" : "dm");
            ParsedMessage parsed = new ParsedMessage();
            parsed.conversationKey = convKey;
            parsed.packageName = appRule.packageName;
            parsed.appLabel = appRule.appName;
            parsed.conversationTitle = isGroup
                    ? context.getString(R.string.test_app_group_title_fmt, appRule.appName)
                    : context.getString(R.string.test_app_direct_title_fmt, appRule.appName);
            parsed.senderName = isGroup
                    ? context.getString(R.string.test_app_group_sender)
                    : context.getString(R.string.test_app_direct_sender);
            parsed.messageText = isGroup
                    ? context.getString(R.string.test_app_group_body)
                    : context.getString(R.string.test_app_direct_body);
            parsed.timestamp = now;
            parsed.isGroup = isGroup;
            parsed.isIncomingCall = false;
            parsed.isSourceSilent = false;
            parsed.notificationKind = com.nitsutech.watchbridge.wear.WearProtocol.KIND_CHAT;
            parsed.canReply = true;
            parsed.canMarkRead = true;

            List<SenderRuleEntity> senderRules = db.senderRuleDao().getAllSync();
            dispatchSimulatedMessage(context, db, prefs, appRule, senderRules, parsed, null, ahOverride, onResult);
        });
    }

    public static void triggerTestSenderRule(Context context, SenderRuleEntity ruleSnapshot,
                                             java.util.function.Consumer<String> onResult) {
        if (ruleSnapshot == null || ruleSnapshot.senderOrChatName == null
                || ruleSnapshot.senderOrChatName.trim().isEmpty()) {
            if (onResult != null) onResult.accept(context.getString(R.string.toast_test_sender_need_name));
            return;
        }
        AppDatabase db = AppDatabase.getInstance(context);
        PrefsManager prefs = new PrefsManager(context);
        db.executor().execute(() -> {
            db.ensureDefaultsSync();
            long now = System.currentTimeMillis();

            AppRuleEntity appRule = null;
            if ("*".equals(ruleSnapshot.packageFilter)) {
                for (AppRuleEntity r : db.appRuleDao().getAllSync()) {
                    if (r.enabled) {
                        appRule = r;
                        break;
                    }
                }
                if (appRule == null) {
                    appRule = db.appRuleDao().getByPackageSync(AppDatabase.PKG_WHATSAPP);
                }
            } else {
                appRule = db.appRuleDao().getByPackageSync(ruleSnapshot.packageFilter);
                if (appRule == null) {
                    String pkg = ruleSnapshot.packageFilter;
                    appRule = new AppRuleEntity(pkg, pkg, true,
                            true, true, 12, 0,
                            true, false, 20, 0,
                            1, 0);
                }
            }
            if (appRule == null) {
                if (onResult != null) onResult.accept(context.getString(R.string.toast_test_app_blocked_disabled));
                return;
            }

            boolean isGroup = ruleSnapshot.chatTypeFilter == 2;
            String cleanName = ruleSnapshot.senderOrChatName.trim();
            String convKey = "test-sender|" + appRule.packageName + "|"
                    + cleanName.toLowerCase(Locale.ROOT) + "|" + (isGroup ? "grp" : "dm");

            ParsedMessage parsed = new ParsedMessage();
            parsed.conversationKey = convKey;
            parsed.packageName = appRule.packageName;
            parsed.appLabel = appRule.appName;
            parsed.conversationTitle = cleanName;
            parsed.senderName = cleanName;
            parsed.messageText = context.getString(R.string.test_sender_body_fmt, cleanName);
            parsed.timestamp = now;
            parsed.isGroup = isGroup;
            parsed.isIncomingCall = false;
            parsed.isSourceSilent = false;
            parsed.notificationKind = com.nitsutech.watchbridge.wear.WearProtocol.KIND_CHAT;
            parsed.canReply = true;
            parsed.canMarkRead = true;

            List<SenderRuleEntity> existingRules = db.senderRuleDao().getAllSync();
            List<SenderRuleEntity> senderRules = new ArrayList<>();
            boolean replaced = false;
            for (SenderRuleEntity sr : existingRules) {
                if (ruleSnapshot.id > 0 && sr.id == ruleSnapshot.id) {
                    senderRules.add(ruleSnapshot);
                    replaced = true;
                } else {
                    senderRules.add(sr);
                }
            }
            if (!replaced) {
                senderRules.add(0, ruleSnapshot);
            }

            dispatchSimulatedMessage(context, db, prefs, appRule, senderRules, parsed, ruleSnapshot, null, onResult);
        });
    }

    private static void dispatchSimulatedMessage(
            Context context,
            AppDatabase db,
            PrefsManager prefs,
            AppRuleEntity appRule,
            List<SenderRuleEntity> senderRules,
            ParsedMessage parsed,
            SenderRuleEntity testedSenderRule,
            PrefsManager.AfterHoursAppRule ahOverride,
            java.util.function.Consumer<String> onResult
    ) {
        long now = parsed.timestamp;
        String convKey = parsed.conversationKey;
        boolean isGroup = parsed.isGroup;

        int appColor = 0;
        if (AppDatabase.PKG_TEAMS.equals(parsed.packageName)) appColor = 0xFF7F85F5;
        else if (AppDatabase.PKG_WHATSAPP.equals(parsed.packageName)
                || AppDatabase.PKG_WHATSAPP_BUSINESS.equals(parsed.packageName)) appColor = 0xFF21C063;

        RuleEvaluator.Decision decision = RuleEvaluator.evaluate(
                context, parsed, appRule, senderRules, prefs, now, true, ahOverride);

        if (!decision.shouldBridge && !decision.coalescedByCooldown) {
            String blockedMsg;
            if (decision.suppressedAfterHours) {
                ChatMessageEntity entity = new ChatMessageEntity();
                entity.conversationKey = convKey;
                entity.packageName = parsed.packageName;
                entity.appLabel = parsed.appLabel;
                entity.conversationTitle = parsed.conversationTitle;
                entity.senderName = parsed.senderName;
                entity.messageText = parsed.messageText;
                entity.timestamp = now;
                entity.isGroup = isGroup;
                entity.isDismissed = true;
                entity.isAfterHoursMuted = true;
                db.chatMessageDao().insert(entity);
                blockedMsg = context.getString(R.string.toast_test_app_blocked_after_hours);
            } else if (testedSenderRule != null && testedSenderRule.actionMode == 2 && !testedSenderRule.isVip) {
                blockedMsg = context.getString(R.string.toast_test_sender_muted);
            } else if (prefs.getActiveProfile() == PrefsManager.PROFILE_WORK
                    && isGroup && prefs.isWorkMuteGroupsEnabled()) {
                blockedMsg = context.getString(R.string.toast_test_app_blocked_work_groups);
            } else if (testedSenderRule == null
                    && (!appRule.enabled || !(isGroup ? appRule.groupEnabled : appRule.directEnabled))) {
                blockedMsg = context.getString(R.string.toast_test_app_blocked_disabled);
            } else {
                blockedMsg = context.getString(R.string.toast_test_normal_blocked);
            }
            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
            if (onResult != null) onResult.accept(blockedMsg);
            return;
        }

        ChatMessageEntity entity = new ChatMessageEntity();
        entity.conversationKey = convKey;
        entity.packageName = parsed.packageName;
        entity.appLabel = parsed.appLabel;
        entity.conversationTitle = parsed.conversationTitle;
        entity.senderName = parsed.senderName;
        entity.messageText = parsed.messageText;
        entity.timestamp = now;
        entity.isGroup = isGroup;
        entity.notificationKind = parsed.notificationKind;
        entity.canReply = true;
        entity.canMarkRead = true;
        entity.wasCoalesced = decision.coalescedByCooldown;
        entity.wasSilenced = decision.silentOnWatch || decision.coalescedByCooldown;
        db.chatMessageDao().insert(entity);

        List<ChatMessageEntity> thread = db.chatMessageDao().getActiveThreadSync(convKey);
        if (decision.coalescedByCooldown) {
            PersistentRepeatForegroundService.updateActiveSessionContent(
                    convKey, parsed.senderName, parsed.messageText, parsed.hasVoiceNote, parsed.mediaBase64);
            if (prefs.isPhoneBridgeNotifEnabled()) {
                ProxyNotificationHelper.postOrRepingProxyNotification(
                        context, convKey, parsed.packageName, parsed.appLabel,
                        parsed.conversationTitle, isGroup, false, true,
                        false, true, thread, prefs
                );
            }
            com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload tick =
                    new com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload();
            tick.conversationKey = convKey;
            tick.packageName = parsed.packageName;
            tick.appLabel = parsed.appLabel;
            tick.conversationTitle = parsed.conversationTitle;
            tick.senderName = parsed.senderName;
            tick.messageText = parsed.messageText;
            tick.attemptCount = 1;
            tick.hapticPattern = decision.hapticPattern;
            tick.customHapticPattern = decision.customHapticPattern;
            tick.escalationLevel = 1;
            tick.notificationKind = parsed.notificationKind;
            tick.canReply = true;
            tick.canMarkRead = true;
            tick.isRepeating = PersistentRepeatForegroundService.isConversationRepeating(convKey);
            tick.silentOnWatch = true;
            tick.isGroup = isGroup;
            tick.appColor = appColor;
            tick.quickReplies = Arrays.asList(prefs.getQuickRepliesForPackage(parsed.packageName));
            WearDataLayerManager.syncAndSendAlertBlocking(context, tick);

            context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                    .setPackage(context.getPackageName()));
            if (onResult != null) {
                onResult.accept(context.getString(R.string.toast_test_app_cooldown_silent_fmt, decision.cooldownSec));
            }
            return;
        }

        if (prefs.isPhoneBridgeNotifEnabled()) {
            ProxyNotificationHelper.postOrRepingProxyNotification(
                    context, convKey, parsed.packageName, parsed.appLabel,
                    parsed.conversationTitle, isGroup, false, decision.silentOnWatch,
                    false, decision.silentOnWatch, thread, prefs
            );
        }
        if (!decision.silentOnWatch) {
            AlertAudioHelper.playPhoneAlert(context, decision.phoneSoundMode, false);
        }

        com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload tick =
                new com.nitsutech.watchbridge.wear.WearProtocol.AlertTickPayload();
        tick.conversationKey = convKey;
        tick.packageName = parsed.packageName;
        tick.appLabel = parsed.appLabel;
        tick.conversationTitle = parsed.conversationTitle;
        tick.senderName = parsed.senderName;
        tick.messageText = parsed.messageText;
        tick.attemptCount = 1;
        tick.hapticPattern = decision.hapticPattern;
        tick.customHapticPattern = decision.customHapticPattern;
        tick.escalationLevel = 1;
        tick.notificationKind = parsed.notificationKind;
        tick.canReply = true;
        tick.canMarkRead = true;
        tick.isRepeating = decision.shouldRepeat && !decision.silentOnWatch;
        tick.silentOnWatch = decision.silentOnWatch;
        tick.isGroup = isGroup;
        tick.appColor = appColor;
        tick.quickReplies = Arrays.asList(prefs.getQuickRepliesForPackage(parsed.packageName));
        WearDataLayerManager.syncAndSendAlertBlocking(context, tick);

        String resultMsg;
        if (decision.silentOnWatch) {
            resultMsg = context.getString(R.string.toast_test_normal_silent);
        } else if (decision.shouldRepeat) {
            PersistentRepeatForegroundService.enqueueRepeat(
                    context, convKey, parsed.packageName, parsed.appLabel,
                    parsed.conversationTitle, parsed.senderName, parsed.messageText,
                    isGroup, false, decision.repeatIntervalSec,
                    decision.phoneSoundMode, decision.hapticPattern, decision.customHapticPattern,
                    false, "", false
            );
            if (prefs.isProgressiveEscalationEnabled()) {
                resultMsg = context.getString(
                        R.string.toast_test_app_repeat_escalate_fmt,
                        decision.repeatIntervalSec,
                        prefs.getEscalationAttemptThreshold()
                );
            } else {
                resultMsg = context.getString(R.string.toast_test_app_repeat_fmt, decision.repeatIntervalSec);
            }
        } else {
            resultMsg = context.getString(R.string.toast_test_normal_once);
        }
        context.sendBroadcast(new Intent(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST)
                .setPackage(context.getPackageName()));
        if (onResult != null) onResult.accept(resultMsg);
    }
}
