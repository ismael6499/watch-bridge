package com.nitsutech.watchbridge.wear;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Custom differentiated haptic waveforms for Galaxy Watch 8 Classic:
 * 0 = Teams Double Pulse
 * 1 = WhatsApp Long-Short
 * 2 = Group Short Tap
 * 3 = Urgent / Progressive Escalation Wake-Up
 * 4 = User Custom Pattern
 */
public class WatchHapticHelper {

    public static long[] parseCustomTimings(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return new long[]{0, 220, 180, 220};
        }
        String[] parts = raw.split("[,;\\s]+");
        List<Long> vals = new ArrayList<>();
        for (String p : parts) {
            if (p == null || p.trim().isEmpty()) continue;
            try {
                long ms = Long.parseLong(p.trim());
                if (ms > 0) {
                    vals.add(Math.max(40L, Math.min(2000L, ms)));
                    if (vals.size() >= 16) break;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (vals.isEmpty()) {
            return new long[]{0, 220, 180, 220};
        }
        long[] timings = new long[vals.size() + 1];
        timings[0] = 0L;
        for (int i = 0; i < vals.size(); i++) {
            timings[i + 1] = vals.get(i);
        }
        return timings;
    }

    public static long[] resolveTimings(int patternId, String customPattern, int escalationLevel) {
        if (escalationLevel >= 3 || patternId == 3) {
            return new long[]{0, 380, 150, 380, 150, 480};
        }
        if (patternId == 4) {
            return parseCustomTimings(customPattern);
        }
        if (patternId == 1) {
            // WhatsApp Long-Short
            return new long[]{0, 380, 180, 140};
        }
        if (patternId == 2) {
            // Group Short Double Tap
            return new long[]{0, 130, 160, 130};
        }
        if (escalationLevel == 2) {
            return new long[]{0, 240, 180, 240};
        }
        // 0 = Teams Double Pulse
        return new long[]{0, 220, 180, 220};
    }

    public static int[] resolveAmplitudes(int patternId, int len, int escalationLevel) {
        int[] amps = new int[len];
        if (escalationLevel >= 3 || patternId == 3) {
            for (int i = 1; i < len; i += 2) amps[i] = 255;
            return amps;
        }
        if (patternId == 1 && len == 4) {
            amps[1] = 240;
            amps[3] = 170;
            return amps;
        }
        int level = (escalationLevel == 2) ? 240 : 225;
        for (int i = 1; i < len; i += 2) {
            amps[i] = level;
        }
        return amps;
    }

    public static String channelKey(int patternId, String customPattern, int escalationLevel) {
        if (escalationLevel >= 3 || patternId == 3) return "p3";
        if (patternId == 4) {
            long[] t = parseCustomTimings(customPattern);
            return "c_" + Integer.toHexString(Arrays.hashCode(t));
        }
        if (patternId == 1) return "p1";
        if (patternId == 2) return "p2";
        return escalationLevel == 2 ? "p0_e2" : "p0";
    }

    public static void playPattern(Context context, int patternId, int escalationLevel) {
        playPattern(context, patternId, "", escalationLevel);
    }

    public static void playPattern(Context context, int patternId, String customPattern, int escalationLevel) {
        try {
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) return;

            long[] timings = resolveTimings(patternId, customPattern, escalationLevel);
            VibrationEffect effect;
            if (vibrator.hasAmplitudeControl()) {
                int[] amplitudes = resolveAmplitudes(patternId, timings.length, escalationLevel);
                effect = VibrationEffect.createWaveform(timings, amplitudes, -1);
            } else {
                effect = VibrationEffect.createWaveform(timings, -1);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                VibrationAttributes attrs = new VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_ALARM)
                        .build();
                vibrator.vibrate(effect, attrs);
            } else {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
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
