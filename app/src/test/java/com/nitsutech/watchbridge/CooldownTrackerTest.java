package com.nitsutech.watchbridge;

import com.nitsutech.watchbridge.data.AppDatabase;
import com.nitsutech.watchbridge.data.AppRuleEntity;
import com.nitsutech.watchbridge.data.PrefsManager;
import com.nitsutech.watchbridge.data.SenderRuleEntity;
import com.nitsutech.watchbridge.engine.ActionCache;
import com.nitsutech.watchbridge.engine.CooldownTracker;
import com.nitsutech.watchbridge.engine.NotificationParser;
import com.nitsutech.watchbridge.engine.RuleEvaluator;
import com.nitsutech.watchbridge.receiver.ScheduleAndTimerReceiver;
import com.nitsutech.watchbridge.service.PersistentRepeatForegroundService;
import com.nitsutech.watchbridge.service.ProfileController;

import org.junit.Test;

import java.util.Calendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CooldownTrackerTest {

    @Test
    public void cooldownWindowAbsorbsBurstsAndExpiresCleanly() {
        CooldownTracker.clearAll();
        String key = "com.whatsapp|dm|juan";

        assertFalse(CooldownTracker.isInCooldown(key, 15, 10_000L));
        CooldownTracker.recordAlertDispatched(key, 10_000L);

        // Within 15 seconds cooling window -> absorbed
        assertTrue(CooldownTracker.isInCooldown(key, 15, 15_000L));
        assertTrue(CooldownTracker.isInCooldown(key, 15, 24_999L));

        // After 15 seconds -> next alert fires normally
        assertFalse(CooldownTracker.isInCooldown(key, 15, 25_000L));
    }

    @Test
    public void afterHoursOvernightAndWeekdaysWindowChecksWork() {
        // Mon-Fri 18:00 - 09:00
        assertFalse(ScheduleAndTimerReceiver.isWithinAfterHoursWindow(
                Calendar.WEDNESDAY, 17 * 60 + 59, 18, 0, 9, 0, true));
        assertTrue(ScheduleAndTimerReceiver.isWithinAfterHoursWindow(
                Calendar.WEDNESDAY, 18 * 60, 18, 0, 9, 0, true));
        assertTrue(ScheduleAndTimerReceiver.isWithinAfterHoursWindow(
                Calendar.THURSDAY, 8 * 60 + 30, 18, 0, 9, 0, true));
        assertFalse(ScheduleAndTimerReceiver.isWithinAfterHoursWindow(
                Calendar.THURSDAY, 9 * 60, 18, 0, 9, 0, true));

        // Friday night continues into Saturday 08:30, then Saturday night stays off when weekdaysOnly=true
        assertTrue(ScheduleAndTimerReceiver.isWithinAfterHoursWindow(
                Calendar.SATURDAY, 8 * 60 + 30, 18, 0, 9, 0, true));
        assertFalse(ScheduleAndTimerReceiver.isWithinAfterHoursWindow(
                Calendar.SATURDAY, 20 * 60, 18, 0, 9, 0, true));
        // Daily (weekdaysOnly=false) includes Saturday night
        assertTrue(ScheduleAndTimerReceiver.isWithinAfterHoursWindow(
                Calendar.SATURDAY, 20 * 60, 18, 0, 9, 0, false));
    }

    @Test
    public void perDaySilentScheduleHandlesCustomDaysAndAllDay() {
        int onlyTueAndFriMask = (1 << (Calendar.TUESDAY - 1)) | (1 << (Calendar.FRIDAY - 1));
        assertTrue(ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                2, 9, 0, 18, 0, onlyTueAndFriMask, Calendar.TUESDAY, 10 * 60));
        assertFalse(ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                2, 9, 0, 18, 0, onlyTueAndFriMask, Calendar.WEDNESDAY, 10 * 60));
        assertTrue(ScheduleAndTimerReceiver.isSilentRuleActiveNow(
                1, 0, 0, 0, 0, 0, Calendar.SUNDAY, 3 * 60));
    }

    @Test
    public void silentOnWatchTwoLevelPrecedenceAndVipWins() {
        AppRuleEntity app = new AppRuleEntity(
                AppDatabase.PKG_TEAMS, "Microsoft Teams", true,
                true, true, 12, 0,
                true, false, 20, 0,
                1, 0
        );
        app.silentWatchMode = 1; // App silent all day on watch even if phone sounds

        // 1. Inherits AppRule silent all day when no SenderRule overrides it
        assertTrue(RuleEvaluator.shouldSilenceOnWatch(app, null, false, false, false, 1_000L));

        // 2. SenderRule with silentWatchMode=0 inherits AppRule silence
        SenderRuleEntity chatRule = new SenderRuleEntity();
        chatRule.senderOrChatName = "Tomas";
        chatRule.packageFilter = AppDatabase.PKG_TEAMS;
        chatRule.silentWatchMode = 0;
        assertTrue(RuleEvaluator.shouldSilenceOnWatch(app, chatRule, false, false, false, 1_000L));

        // 3. SenderRule with silentWatchMode=3 explicitly overrides AppRule silence
        chatRule.silentWatchMode = 3;
        assertFalse(RuleEvaluator.shouldSilenceOnWatch(app, chatRule, false, false, false, 2_000L));

        // 4. SenderRule silent all day works even when AppRule is off
        app.silentWatchMode = 0;
        chatRule.silentWatchMode = 1;
        assertTrue(RuleEvaluator.shouldSilenceOnWatch(app, chatRule, false, false, false, 3_000L));

        // 5. VIP / Urgent / Calls win over any silent rule
        assertFalse(RuleEvaluator.shouldSilenceOnWatch(app, chatRule, true, false, false, 3_000L));
        assertFalse(RuleEvaluator.shouldSilenceOnWatch(app, chatRule, false, true, false, 3_000L));
        assertFalse(RuleEvaluator.shouldSilenceOnWatch(app, chatRule, false, false, true, 3_000L));
    }

    @Test
    public void photoCountParsingDetectsSingleAndMultiPhotoNotifications() {
        assertEquals(4, NotificationParser.parseExpectedPhotoCount("📷 4 photos"));
        assertEquals(4, NotificationParser.parseExpectedPhotoCount("4 fotos"));
        assertEquals(4, NotificationParser.parseExpectedPhotoCount("📷 7 photos"));
        assertEquals(1, NotificationParser.parseExpectedPhotoCount("📷 Photo"));
        assertEquals(1, NotificationParser.parseExpectedPhotoCount("Foto"));
        assertEquals(0, NotificationParser.parseExpectedPhotoCount("Hola todo bien"));
    }

    @Test
    public void silentChannelSoundUriDetectionHandlesEmptyAndSilentStrings() {
        assertTrue(NotificationParser.isSoundUriStringSilent(null));
        assertTrue(NotificationParser.isSoundUriStringSilent(""));
        assertTrue(NotificationParser.isSoundUriStringSilent("   "));
        assertTrue(NotificationParser.isSoundUriStringSilent("Silent"));
        assertTrue(NotificationParser.isSoundUriStringSilent("null"));
        assertFalse(NotificationParser.isSoundUriStringSilent("content://settings/system/notification_sound"));
    }

    @Test
    public void escalationLevelRespectsConfiguredAttemptThreshold() {
        // Threshold = 5 -> attempts 1..4 stay below level 3; escalates only at attempt 5+
        assertEquals(1, PersistentRepeatForegroundService.computeEscalationLevel(1, 5, true));
        assertEquals(2, PersistentRepeatForegroundService.computeEscalationLevel(2, 5, true));
        assertEquals(2, PersistentRepeatForegroundService.computeEscalationLevel(3, 5, true));
        assertEquals(2, PersistentRepeatForegroundService.computeEscalationLevel(4, 5, true));
        assertEquals(3, PersistentRepeatForegroundService.computeEscalationLevel(5, 5, true));
        assertEquals(3, PersistentRepeatForegroundService.computeEscalationLevel(6, 5, true));

        // Threshold = 3 -> escalates at attempt 3
        assertEquals(2, PersistentRepeatForegroundService.computeEscalationLevel(2, 3, true));
        assertEquals(3, PersistentRepeatForegroundService.computeEscalationLevel(3, 3, true));

        // Progressive escalation disabled -> always level 1
        assertEquals(1, PersistentRepeatForegroundService.computeEscalationLevel(5, 5, false));
    }

    @Test
    public void perChatTypeSilentScheduleEvaluatesDirectAndGroupIndependently() {
        AppRuleEntity app = new AppRuleEntity(
                AppDatabase.PKG_WHATSAPP, "WhatsApp", true,
                true, true, 12, 0,
                true, false, 20, 0,
                1, 0
        );
        // Only Groups silenced 24h; 1-on-1 Direct stays loud
        app.silentWatchMode = 0;
        app.groupSilentWatchMode = 1;
        assertFalse(RuleEvaluator.shouldSilenceOnWatch(app, null, false, false, false, false, 1_000L));
        assertTrue(RuleEvaluator.shouldSilenceOnWatch(app, null, true, false, false, false, 1_000L));

        // Only 1-on-1 Direct silenced 24h; Groups stay loud
        app.silentWatchMode = 1;
        app.groupSilentWatchMode = 0;
        assertTrue(RuleEvaluator.shouldSilenceOnWatch(app, null, false, false, false, false, 1_000L));
        assertFalse(RuleEvaluator.shouldSilenceOnWatch(app, null, true, false, false, false, 1_000L));
    }

    @Test
    public void afterHoursSupportsPerAppTypeAndCustomSchedules() {
        PrefsManager.AfterHoursAppRule rule = new PrefsManager.AfterHoursAppRule();
        rule.directMuted = true;
        rule.groupMuted = false; // Only 1-on-1 muted

        // Tuesday 19:00 -> inside global 18:00-09:00 window
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 1, 19, 0, 0);
        long t1900 = cal.getTimeInMillis();

        assertTrue(ScheduleAndTimerReceiver.isAfterHoursRuleActiveNow(
                rule, false, false, true, 18, 0, 9, 0, true, t1900));
        assertFalse(ScheduleAndTimerReceiver.isAfterHoursRuleActiveNow(
                rule, true, false, true, 18, 0, 9, 0, true, t1900));

        // Custom schedule on Groups: 20:00-08:00 all days -> false at 19:00 even if manual After-Hours is ON
        rule.groupMuted = true;
        rule.groupCustomSchedule = true;
        rule.groupStartHour = 20;
        rule.groupStartMin = 0;
        rule.groupEndHour = 8;
        rule.groupEndMin = 0;
        rule.groupDaysMask = ScheduleAndTimerReceiver.DAYS_ALL;
        assertFalse(ScheduleAndTimerReceiver.isAfterHoursRuleActiveNow(
                rule, true, true, true, 18, 0, 9, 0, true, t1900));

        // Tuesday 21:00 -> custom group schedule is now active
        cal.set(Calendar.HOUR_OF_DAY, 21);
        long t2100 = cal.getTimeInMillis();
        assertTrue(ScheduleAndTimerReceiver.isAfterHoursRuleActiveNow(
                rule, true, false, true, 18, 0, 9, 0, true, t2100));
    }

    @Test
    public void newAlertResetsEscalationAttemptAndDurationCapWhileCooldownAnchorsToVibration() {
        CooldownTracker.clearAll();
        String key = "com.whatsapp|grp|team-chat";

        PersistentRepeatForegroundService.ActiveSession session =
                new PersistentRepeatForegroundService.ActiveSession();
        session.conversationKey = key;
        session.senderName = "Alice";
        session.latestText = "Msg 1";
        session.startedAtMs = 10_000L;
        session.attemptCount = 4;
        session.repeatIntervalSec = 15;

        // Simulate repeat tick vibrating watch at t=40_000L -> cooldown anchors to 40_000L
        CooldownTracker.recordAlertDispatched(key, 40_000L);
        assertTrue(CooldownTracker.isInCooldown(key, 10, 48_000L));
        assertFalse(CooldownTracker.isInCooldown(key, 10, 50_000L));

        // New message outside cooldown at t=52_000L resets attemptCount to 1 and startedAtMs to 52_000L
        PersistentRepeatForegroundService.resetSessionTimingForNewAlert(
                session, "Bob", "Msg 2", 15, 1, 0, false, "", false, 52_000L);
        assertEquals(1, session.attemptCount);
        assertEquals(52_000L, session.startedAtMs);
        assertEquals("Bob", session.senderName);
        assertEquals("Msg 2", session.latestText);
    }

    @Test
    public void selfRepliesFromMessagingStyleAndRemoteInputAreSuppressed() {
        String conv = "com.whatsapp|dm|carlos";
        long t0 = 100_000L;
        ActionCache.recordOutgoingReplyAt(conv, "Dale, genial", t0);

        assertTrue(ActionCache.isRecentOutgoingReplyAt(conv, "Dale, genial", t0 + 1_500L));
        assertTrue(ActionCache.isRecentOutgoingReplyAt(conv, "Tú: Dale, genial", t0 + 2_000L));
        assertFalse(ActionCache.isRecentOutgoingReplyAt(conv, "Ok perfecto", t0 + 2_000L));
        assertFalse(ActionCache.isRecentOutgoingReplyAt(conv, "Dale, genial", t0 + 25_000L));

        // MessagingStyle self checks
        assertTrue(NotificationParser.isOwnMessagingStyleSender("Yo", "me", "Yo", "me", true, 2, true));
        assertTrue(NotificationParser.isOwnMessagingStyleSender("Agustin", null, "Tú", null, true, 2, true));
        assertTrue(NotificationParser.isOwnMessagingStyleSender("Yo", null, null, null, false, 2, true));
        assertFalse(NotificationParser.isOwnMessagingStyleSender("Yo", "me", "Carlos", "c1", true, 2, true));
        assertFalse(NotificationParser.isOwnMessagingStyleSender("Yo", null, null, null, false, 1, false));
    }

    @Test
    public void modeTimerAppliesToAllNonNormalModesAndSupportsCustomMinutes() {
        long now = 1_000_000L;
        assertEquals(0L, ProfileController.computeModeEndTimeMs(PrefsManager.PROFILE_NORMAL, 25, 45, now));
        assertEquals(now + 15 * 60_000L, ProfileController.computeModeEndTimeMs(PrefsManager.PROFILE_REPEAT, 15, 45, now));
        assertEquals(now + 25 * 60_000L, ProfileController.computeModeEndTimeMs(PrefsManager.PROFILE_WORK, -1, 25, now));
        assertEquals(now + 75 * 60_000L, ProfileController.computeModeEndTimeMs(PrefsManager.PROFILE_AFTER_HOURS, 75, 45, now));
        assertEquals(0L, ProfileController.computeModeEndTimeMs(PrefsManager.PROFILE_WORK, 0, 45, now));
    }

    @Test
    public void triggerTimeHelpersComputeAndFormatExpectedHour() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(2026, java.util.Calendar.DECEMBER, 5, 19, 30, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        long now = cal.getTimeInMillis();

        assertEquals(0L, ProfileController.computeEndTimeForMinutes(0, now));
        assertEquals("", ProfileController.formatTriggerTimeHm(0L));

        long end45 = ProfileController.computeEndTimeForMinutes(45, now);
        assertEquals(now + 45 * 60_000L, end45);
        assertEquals("20:15", ProfileController.formatTriggerTimeHm(end45));
    }
}
