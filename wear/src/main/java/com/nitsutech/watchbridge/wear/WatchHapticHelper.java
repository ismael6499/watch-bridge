package com.nitsutech.watchbridge.wear;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * Custom differentiated haptic waveforms for Galaxy Watch 8 Classic:
 * 0 = Teams Double Pulse
 * 1 = WhatsApp Long-Short
 * 2 = Group Short Tap
 * 3 = Urgent / Progressive Escalation Wake-Up
 */
public class WatchHapticHelper {

    public static void playPattern(Context context, int patternId, int escalationLevel) {
        try {
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) return;

            long[] timings;
            int[] amplitudes;

            if (escalationLevel >= 3 || patternId == 3) {
                // Strong wake-up rhythm
                timings = new long[]{0, 400, 120, 400, 120, 500, 120, 500};
                amplitudes = new int[]{0, 255, 0, 255, 0, 255, 0, 255};
            } else if (patternId == 0) {
                // Teams Double Pulse
                timings = new long[]{0, 180, 90, 180};
                amplitudes = new int[]{0, 210, 0, 210};
            } else if (patternId == 1) {
                // WhatsApp Long-Short
                timings = new long[]{0, 320, 100, 120};
                amplitudes = new int[]{0, 220, 0, 160};
            } else if (escalationLevel == 2) {
                // Group Medium Double Tap
                timings = new long[]{0, 200, 90, 200};
                amplitudes = new int[]{0, 235, 0, 235};
            } else {
                // Group Short Double Tap
                timings = new long[]{0, 160, 80, 160};
                amplitudes = new int[]{0, 210, 0, 210};
            }

            boolean isAlarmUsage = escalationLevel >= 3 || patternId == 3;
            VibrationEffect effect = VibrationEffect.createWaveform(timings, amplitudes, -1);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                VibrationAttributes attrs = new VibrationAttributes.Builder()
                        .setUsage(isAlarmUsage ? VibrationAttributes.USAGE_ALARM : VibrationAttributes.USAGE_NOTIFICATION)
                        .build();
                vibrator.vibrate(effect, attrs);
            } else {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(isAlarmUsage ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                vibrator.vibrate(effect, attrs);
            }
        } catch (Exception ignored) {
        }
    }

    private static final android.os.Handler CALL_HANDLER = new android.os.Handler(android.os.Looper.getMainLooper());
    private static volatile boolean callRingLoopActive = false;

    public static void startCallRingLoop(Context context) {
        stopCallRingLoop();
        callRingLoopActive = true;
        final Context appCtx = context.getApplicationContext();
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!callRingLoopActive) return;
                playPattern(appCtx, 3, 3);
                CALL_HANDLER.postDelayed(this, 1600L);
            }
        };
        CALL_HANDLER.post(tick);
    }

    public static void stopCallRingLoop() {
        callRingLoopActive = false;
        CALL_HANDLER.removeCallbacksAndMessages(null);
    }
}
