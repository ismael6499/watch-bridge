package com.nitsutech.watchbridge.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import android.os.PowerManager;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.wear.tiles.TileService;
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.ChannelClient;
import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableListenerService;
import com.google.gson.Gson;
import com.nitsutech.watchbridge.R;
import com.nitsutech.watchbridge.complication.WatchBridgeComplicationService;
import com.nitsutech.watchbridge.receiver.WatchNotifActionReceiver;
import com.nitsutech.watchbridge.tile.WatchBridgeTileService;
import com.nitsutech.watchbridge.ui.WearMainActivity;
import com.nitsutech.watchbridge.wear.WatchAudioHelper;
import com.nitsutech.watchbridge.wear.WatchHapticHelper;
import com.nitsutech.watchbridge.wear.WatchNotifHelper;
import com.nitsutech.watchbridge.wear.WatchPrefsManager;
import com.nitsutech.watchbridge.wear.WearProtocol;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Listens for Phone -> Galaxy Watch 8 Classic updates (/watchbridge/state, /sync, /alert, /audio_*),
 * handles differentiated Haptics, Progressive Escalation (Idea #8), TTS Readout (Idea #2),
 * and Voice Note playback over the watch speaker.
 */
public class WatchWearListenerService extends WearableListenerService {

    public static final String ACTION_WATCH_STATE_UPDATED = "com.nitsutech.watchbridge.WATCH_STATE_UPDATED";
    public static final String ACTION_WATCH_ALERT_TICK = "com.nitsutech.watchbridge.WATCH_ALERT_TICK";
    public static final String ACTION_WATCH_AUDIO_READY = "com.nitsutech.watchbridge.WATCH_AUDIO_READY";
    public static final String ACTION_WATCH_CALL_ENDED = "com.nitsutech.watchbridge.WATCH_CALL_ENDED";
    public static final String EXTRA_AUDIO_FILE_PATH = "audio_file_path";
    public static final String EXTRA_ALERT_JSON = "alert_json";

    private static final String CHANNEL_WATCH_ESCALATION = "watchbridge_watch_escalation";
    private final Gson gson = new Gson();

    @Override
    public void onDataChanged(@NonNull DataEventBuffer dataEvents) {
        WatchPrefsManager prefs = new WatchPrefsManager(this);
        boolean updated = false;
        for (DataEvent event : dataEvents) {
            if (event.getType() == DataEvent.TYPE_CHANGED
                    && WearProtocol.PATH_STATE_DATA.equals(event.getDataItem().getUri().getPath())) {
                String json = DataMapItem.fromDataItem(event.getDataItem()).getDataMap().getString("state_json");
                if (json != null && !json.isEmpty()) {
                    prefs.saveStateJson(json);
                    updated = true;
                }
            }
        }
        if (updated) {
            refreshWatchSurfaces();
            sendBroadcast(new Intent(ACTION_WATCH_STATE_UPDATED).setPackage(getPackageName()));
        }
    }

    @Override
    public void onMessageReceived(@NonNull MessageEvent messageEvent) {
        String path = messageEvent.getPath();
        String raw = new String(messageEvent.getData(), StandardCharsets.UTF_8);
        WatchPrefsManager prefs = new WatchPrefsManager(this);

        if (WearProtocol.PATH_SYNC_MSG.equals(path)) {
            prefs.saveStateJson(raw);
            WearProtocol.WatchStatePayload state = prefs.getState();
            WatchNotifHelper.reconcileWithState(this, state);
            if (state.activeAlertCount == 0) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(WatchNotifHelper.ESCALATION_NOTIF_ID);
            }
            refreshWatchSurfaces();
            sendBroadcast(new Intent(ACTION_WATCH_STATE_UPDATED).setPackage(getPackageName()));
        } else if (WearProtocol.PATH_ALERT_MSG.equals(path)) {
            try {
                WearProtocol.AlertTickPayload tick = gson.fromJson(raw, WearProtocol.AlertTickPayload.class);
                if (tick != null) {
                    prefs.saveLastAlert(tick);
                    handleIncomingAlertTick(tick, prefs.getState());
                    sendBroadcast(new Intent(ACTION_WATCH_ALERT_TICK)
                            .putExtra(EXTRA_ALERT_JSON, raw)
                            .setPackage(getPackageName()));
                }
            } catch (Exception ignored) {
            }
        } else if (WearProtocol.PATH_AUDIO_MSG.equals(path)) {
            try {
                WearProtocol.AudioTransferHeader header = gson.fromJson(raw, WearProtocol.AudioTransferHeader.class);
                if (header != null) {
                    prefs.setLastFallbackTts(header.fallbackTtsText);
                    if (!header.isAudioAvailable && header.fallbackTtsText != null && !header.fallbackTtsText.isEmpty()) {
                        WatchAudioHelper.speakTts(this, header.fallbackTtsText, prefs.getState().ttsLanguage);
                    }
                }
            } catch (Exception ignored) {
            }
        } else if (WearProtocol.PATH_CALL_END_MSG.equals(path)) {
            WatchHapticHelper.stopCallRingLoop();
            WatchAudioHelper.stopCallRingtone();
            WatchNotifHelper.cancelCallNotification(this);
            if (!raw.isEmpty()) {
                WatchNotifHelper.cancelForChat(this, raw);
            }
            sendBroadcast(new Intent(ACTION_WATCH_CALL_ENDED).setPackage(getPackageName()));
        } else if (WearProtocol.PATH_TEST_HAPTIC.equals(path)) {
            try {
                WearProtocol.HapticTestPayload p = gson.fromJson(raw, WearProtocol.HapticTestPayload.class);
                if (p != null) {
                    WatchHapticHelper.playPattern(this, p.hapticPattern, p.customHapticPattern, 1);
                }
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onChannelOpened(@NonNull ChannelClient.Channel channel) {
        if (!WearProtocol.PATH_AUDIO_CHANNEL.equals(channel.getPath())) {
            return;
        }
        try {
            File outFile = new File(getCacheDir(), "watch_voice_" + System.currentTimeMillis() + ".ogg");
            try (InputStream is = Tasks.await(Wearable.getChannelClient(this).getInputStream(channel));
                 FileOutputStream fos = new FileOutputStream(outFile)) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = is.read(buf)) != -1) {
                    fos.write(buf, 0, r);
                }
            }
            Wearable.getChannelClient(this).close(channel);
            WatchPrefsManager prefs = new WatchPrefsManager(this);
            WatchAudioHelper.playVoiceFile(this, outFile, prefs.getPlaybackSpeed(), null);
            sendBroadcast(new Intent(ACTION_WATCH_AUDIO_READY)
                    .putExtra(EXTRA_AUDIO_FILE_PATH, outFile.getAbsolutePath())
                    .setPackage(getPackageName()));
        } catch (Exception ignored) {
        }
    }

    private void handleIncomingAlertTick(WearProtocol.AlertTickPayload tick, WearProtocol.WatchStatePayload state) {
        if (tick.silentOnWatch) {
            // Silent delivery: show notification card on Watch drawer without vibration, sound, TTS, or screen wake
            if (tick.isCall || tick.notificationKind == WearProtocol.KIND_CALL) {
                WatchNotifHelper.postIncomingCallNotification(this, tick);
            } else {
                WatchNotifHelper.postWatchNotification(this, tick, state);
            }
            return;
        }
        if (tick.isCall || tick.notificationKind == WearProtocol.KIND_CALL) {
            handleIncomingCall(tick);
            return;
        }
        PowerManager.WakeLock wl = null;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                @SuppressWarnings("deprecation")
                int flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP;
                wl = pm.newWakeLock(flags, "WatchBridgeWear:AlertTick");
                wl.acquire(2_500L);
            }
        } catch (Exception ignored) {
        }
        try {
            WatchNotifHelper.postWatchNotification(this, tick, state);
            WatchHapticHelper.playPattern(this, tick.hapticPattern, tick.customHapticPattern, tick.escalationLevel);

            if (tick.autoTts && tick.senderName != null && tick.messageText != null) {
                WatchAudioHelper.speakTts(this, tick.appLabel + ", " + tick.senderName + ": " + tick.messageText,
                        state != null ? state.ttsLanguage : "es");
            }

            // Idea #8 Progressive Wake-Up Escalation at Attempt 3+
            if (tick.escalationLevel >= 3) {
                WatchAudioHelper.playEscalationChime(this);
                postEscalatedWatchNotification(tick, state);
            }
        } finally {
            if (wl != null && wl.isHeld()) {
                try {
                    wl.release();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void handleIncomingCall(WearProtocol.AlertTickPayload tick) {
        WatchHapticHelper.startCallRingLoop(this);
        WatchAudioHelper.startCallRingtone(this);
        WatchNotifHelper.postIncomingCallNotification(this, tick);

        String caller = tick.senderName != null && !tick.senderName.isEmpty()
                ? tick.senderName
                : tick.conversationTitle;
        Intent callUi = new Intent(this, com.nitsutech.watchbridge.ui.WatchCallActivity.class);
        callUi.putExtra(com.nitsutech.watchbridge.ui.WatchCallActivity.EXTRA_CONV_KEY, tick.conversationKey);
        callUi.putExtra(com.nitsutech.watchbridge.ui.WatchCallActivity.EXTRA_CALLER_NAME, caller);
        callUi.putExtra(com.nitsutech.watchbridge.ui.WatchCallActivity.EXTRA_APP_LABEL, tick.appLabel);
        callUi.putExtra(com.nitsutech.watchbridge.ui.WatchCallActivity.EXTRA_CAN_ANSWER, tick.canAnswerCall);
        callUi.putExtra(com.nitsutech.watchbridge.ui.WatchCallActivity.EXTRA_CAN_DECLINE, tick.canDeclineCall);
        callUi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startActivity(callUi);
        } catch (Exception ignored) {
        }
    }

    private void postEscalatedWatchNotification(WearProtocol.AlertTickPayload tick, WearProtocol.WatchStatePayload state) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_WATCH_ESCALATION,
                    getString(R.string.watch_escalation_channel),
                    NotificationManager.IMPORTANCE_HIGH
            );
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
        int escId = WatchNotifHelper.ESCALATION_NOTIF_ID;
        Intent openIntent = new Intent(this, WearMainActivity.class);
        openIntent.putExtra(WearMainActivity.EXTRA_OPEN_CHAT_KEY, tick.conversationKey);
        openIntent.putExtra(WearMainActivity.EXTRA_ESCALATED, true);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, escId, openIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        Intent deleteIntent = new Intent(this, WatchNotifActionReceiver.class);
        deleteIntent.setAction(WatchNotifActionReceiver.ACTION_DISMISS_WATCH_NOTIF);
        deleteIntent.putExtra(WatchNotifActionReceiver.EXTRA_CONV_KEY, tick.conversationKey);
        deleteIntent.putExtra(WatchNotifActionReceiver.EXTRA_NOTIF_ID, escId);
        PendingIntent deletePi = PendingIntent.getBroadcast(
                this, escId + 1, deleteIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        Intent stopIntent = new Intent(this, WatchNotifActionReceiver.class);
        stopIntent.setAction(WatchNotifActionReceiver.ACTION_WATCH_STOP_ALERT);
        stopIntent.putExtra(WatchNotifActionReceiver.EXTRA_CONV_KEY, tick.conversationKey);
        stopIntent.putExtra(WatchNotifActionReceiver.EXTRA_NOTIF_ID, escId);
        PendingIntent stopPi = PendingIntent.getBroadcast(
                this, escId + 2, stopIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        Intent snoozeIntent = new Intent(this, WatchNotifActionReceiver.class);
        snoozeIntent.setAction(WatchNotifActionReceiver.ACTION_WATCH_SNOOZE_3M);
        snoozeIntent.putExtra(WatchNotifActionReceiver.EXTRA_CONV_KEY, tick.conversationKey);
        snoozeIntent.putExtra(WatchNotifActionReceiver.EXTRA_NOTIF_ID, escId);
        PendingIntent snoozePi = PendingIntent.getBroadcast(
                this, escId + 3, snoozeIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        int snoozeMin = (state != null && state.defaultSnoozeMinutes > 0) ? state.defaultSnoozeMinutes : 3;

        Notification n = new NotificationCompat.Builder(this, CHANNEL_WATCH_ESCALATION)
                .setSmallIcon(R.drawable.ic_watch_logo)
                .setContentTitle(tick.senderName + " (" + tick.appLabel + ")")
                .setContentText(tick.messageText)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setDeleteIntent(deletePi)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi)
                .addAction(R.drawable.ic_watch_logo, getString(R.string.wear_notif_stop), stopPi)
                .addAction(R.drawable.ic_watch_logo, getString(R.string.wear_btn_snooze_fmt, snoozeMin), snoozePi)
                .build();
        nm.notify(escId, n);
    }

    private void refreshWatchSurfaces() {
        try {
            TileService.getUpdater(this).requestUpdate(WatchBridgeTileService.class);
        } catch (Exception ignored) {
        }
        try {
            ComplicationDataSourceUpdateRequester.create(
                    this,
                    new ComponentName(this, WatchBridgeComplicationService.class)
            ).requestUpdateAll();
        } catch (Exception ignored) {
        }
    }
}
