package com.nitsutech.watchbridge;

import com.nitsutech.watchbridge.data.AppDatabase;
import com.nitsutech.watchbridge.data.AppRuleEntity;
import com.nitsutech.watchbridge.data.PrefsManager;
import com.nitsutech.watchbridge.data.SenderRuleEntity;
import com.nitsutech.watchbridge.engine.DndEngine;
import com.nitsutech.watchbridge.engine.ParsedMessage;
import com.nitsutech.watchbridge.engine.RuleEvaluator;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DndEngineTest {

    private static ParsedMessage msg(String pkg, String sender, String title, boolean isGroup, boolean isCall) {
        ParsedMessage m = new ParsedMessage();
        m.packageName = pkg;
        m.senderName = sender;
        m.conversationTitle = title;
        m.isGroup = isGroup;
        m.isIncomingCall = isCall;
        return m;
    }

    private static AppRuleEntity appRule(String pkg, String name) {
        return new AppRuleEntity(pkg, name, true, true, true, 12, 0, true, false, 20, 0, 1, 0);
    }

    @Test
    public void globalTimedDndHonorsVipUrgentSpecialExceptionsAndExpiration() {
        long now = 1_000_000L;
        PrefsManager.TimedDndRule global = new PrefsManager.TimedDndRule();
        global.targetType = PrefsManager.DND_TARGET_GLOBAL;
        global.untilMs = now + 60_000L;
        global.allowVips = true;
        global.allowUrgentKeywords = false;
        global.allowedSenders = Collections.singletonList("Mama");

        List<PrefsManager.TimedDndRule> active = Collections.singletonList(global);
        AppRuleEntity wa = appRule(AppDatabase.PKG_WHATSAPP, "WhatsApp");

        // Regular contact -> silenced
        DndEngine.DndResolution r1 = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, false),
                wa, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now);
        assertTrue(r1.silenceOnWatch);

        // VIP when allowVips=true -> breaks through
        DndEngine.DndResolution r2 = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Jefe", "Jefe", false, false),
                wa, null, true, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now);
        assertFalse(r2.silenceOnWatch);

        // Urgent keyword when allowUrgentKeywords=false -> silenced
        DndEngine.DndResolution r3 = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, false),
                wa, null, false, true, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now);
        assertTrue(r3.silenceOnWatch);

        // Flip allowVips=false, keep Mama as special allowed sender -> VIP blocked, Mama allowed
        global.allowVips = false;
        DndEngine.DndResolution r4 = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Jefe", "Jefe", false, false),
                wa, null, true, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now);
        assertTrue(r4.silenceOnWatch);

        DndEngine.DndResolution r5 = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Mama", "Mama", false, false),
                wa, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now);
        assertFalse(r5.silenceOnWatch);

        // Incoming call during DND (non-VIP) -> silenced
        DndEngine.DndResolution rCall = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, true),
                wa, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now);
        assertTrue(rCall.silenceOnWatch);

        // After expiration -> resumes normal alerts
        DndEngine.DndResolution rExpired = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, false),
                wa, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now + 60_000L);
        assertFalse(rExpired.silenceOnWatch);
    }

    @Test
    public void timedModeAndPerAppChatTypeScopingWork() {
        long now = 2_000_000L;
        PrefsManager.TimedDndRule workDnd = new PrefsManager.TimedDndRule();
        workDnd.targetType = PrefsManager.DND_TARGET_MODE;
        workDnd.targetKey = String.valueOf(PrefsManager.PROFILE_WORK);
        workDnd.untilMs = 0L; // indefinite
        workDnd.allowVips = false;

        PrefsManager.TimedDndRule waGroupsDnd = new PrefsManager.TimedDndRule();
        waGroupsDnd.targetType = PrefsManager.DND_TARGET_APP;
        waGroupsDnd.targetKey = AppDatabase.PKG_WHATSAPP;
        waGroupsDnd.chatTypeScope = PrefsManager.DND_SCOPE_GROUP;
        waGroupsDnd.untilMs = now + 120_000L;
        waGroupsDnd.allowVips = true;

        List<PrefsManager.TimedDndRule> active = new ArrayList<>();
        active.add(workDnd);
        active.add(waGroupsDnd);

        AppRuleEntity wa = appRule(AppDatabase.PKG_WHATSAPP, "WhatsApp");
        AppRuleEntity teams = appRule(AppDatabase.PKG_TEAMS, "Teams");

        // In Normal mode: WA 1-on-1 rings, WA Group is silenced, Teams 1-on-1 rings
        assertFalse(DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Ana", "Ana", false, false),
                wa, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now).silenceOnWatch);
        assertTrue(DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Ana", "Familia", true, false),
                wa, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now).silenceOnWatch);
        assertFalse(DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Luis", "Luis", false, false),
                teams, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now).silenceOnWatch);

        // Switch to Work mode -> Work DND applies to Teams too
        assertTrue(DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Luis", "Luis", false, false),
                teams, null, false, false, PrefsManager.PROFILE_WORK,
                active, null, null, null, false, 18, 0, 9, 0, true, now).silenceOnWatch);
    }

    @Test
    public void strictPrecedenceAndReverseAlwaysAlertOverrides() {
        long now = 3_000_000L;
        PrefsManager.TimedDndRule global = new PrefsManager.TimedDndRule();
        global.targetType = PrefsManager.DND_TARGET_GLOBAL;
        global.untilMs = 0L;
        global.allowVips = false;

        PrefsManager.TimedDndRule senderDnd = new PrefsManager.TimedDndRule();
        senderDnd.targetType = PrefsManager.DND_TARGET_SENDER;
        senderDnd.targetKey = "Pedro";
        senderDnd.packageFilter = "*";
        senderDnd.untilMs = now + 60_000L;

        List<PrefsManager.TimedDndRule> active = Collections.singletonList(global);
        AppRuleEntity teams = appRule(AppDatabase.PKG_TEAMS, "Teams");

        // SenderRule silentWatchMode=3 ("Always Alert") breaks through Global DND even with allowVips=false
        SenderRuleEntity bossAlways = new SenderRuleEntity();
        bossAlways.senderOrChatName = "Boss";
        bossAlways.silentWatchMode = 3;
        DndEngine.DndResolution resBoss = DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Boss", "Boss", false, false),
                teams, bossAlways, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now);
        assertTrue(resBoss.forcedAlert);
        assertFalse(resBoss.silenceOnWatch);

        // App silentWatchMode=3 ("Always Alert") overrides Global DND for 1-on-1 while Groups remain silenced
        teams.silentWatchMode = 3;
        assertFalse(DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Laura", "Laura", false, false),
                teams, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now).silenceOnWatch);
        assertTrue(DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Laura", "Deploys", true, false),
                teams, null, false, false, PrefsManager.PROFILE_NORMAL,
                active, null, null, null, false, 18, 0, 9, 0, true, now).silenceOnWatch);

        // Explicit Timed Sender DND silences Pedro even if Teams 1-on-1 is set to Always Alert (Sender > App)
        assertTrue(DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Pedro", "Pedro", false, false),
                teams, null, false, false, PrefsManager.PROFILE_NORMAL,
                Collections.singletonList(senderDnd), null, null, null, false, 18, 0, 9, 0, true, now).silenceOnWatch);
    }

    @Test
    public void perModeFixedMatrixAndAfterHoursThreeStateBehavior() {
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 2, 19, 30, 0);
        long t1930 = cal.getTimeInMillis();

        AppRuleEntity teams = appRule(AppDatabase.PKG_TEAMS, "Teams");
        AppRuleEntity wa = appRule(AppDatabase.PKG_WHATSAPP, "WhatsApp");

        // Mode Work config: default SILENT, Teams 1-on-1 ALWAYS_ALERT (reverse!)
        PrefsManager.ModeDndConfig workCfg = new PrefsManager.ModeDndConfig();
        workCfg.profileId = PrefsManager.PROFILE_WORK;
        workCfg.defaultBehavior = PrefsManager.MODE_DND_SILENT;
        workCfg.allowVips = true;
        PrefsManager.ModeAppDndSetting teamsSetting = new PrefsManager.ModeAppDndSetting();
        teamsSetting.directState = PrefsManager.MODE_DND_ALWAYS_ALERT;
        teamsSetting.groupState = PrefsManager.MODE_DND_SILENT;
        workCfg.appSettings.put(AppDatabase.PKG_TEAMS, teamsSetting);

        assertFalse(DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Dev", "Dev", false, false),
                teams, null, false, false, PrefsManager.PROFILE_WORK,
                null, workCfg, null, null, false, 18, 0, 9, 0, true, t1930).silenceOnWatch);
        assertTrue(DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Amigo", "Amigo", false, false),
                wa, null, false, false, PrefsManager.PROFILE_WORK,
                null, workCfg, null, null, false, 18, 0, 9, 0, true, t1930).silenceOnWatch);

        // After-Hours 3-state: 1-on-1 = DND_SILENT (arrives silently on Watch), Groups = HIDE_VAULT
        PrefsManager.AfterHoursAppRule ahRule = new PrefsManager.AfterHoursAppRule();
        ahRule.setEffectiveBehavior(false, PrefsManager.AH_BEHAVIOR_DND_SILENT);
        ahRule.setEffectiveBehavior(true, PrefsManager.AH_BEHAVIOR_HIDE_VAULT);

        DndEngine.DndResolution ahDirect = DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Dev", "Dev", false, false),
                teams, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, ahRule, true, 18, 0, 9, 0, true, t1930);
        assertTrue(ahDirect.silenceOnWatch);
        assertFalse(ahDirect.hideAfterHoursVault);

        DndEngine.DndResolution ahGroup = DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Dev", "Canal", true, false),
                teams, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, ahRule, true, 18, 0, 9, 0, true, t1930);
        assertTrue(ahGroup.hideAfterHoursVault);
        assertFalse(ahGroup.silenceOnWatch);
    }

    @Test
    public void afterHoursDefaultsAllAppsToSilentAndHonorsCheckboxAndExceptions() {
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 2, 19, 30, 0);
        long t1930 = cal.getTimeInMillis();

        AppRuleEntity wa = appRule(AppDatabase.PKG_WHATSAPP, "WhatsApp");
        AppRuleEntity teams = appRule(AppDatabase.PKG_TEAMS, "Teams");

        // 1. No per-app rule + default deliver silent = true -> all apps arrive silently on Watch
        DndEngine.DndResolution waSilent = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, false),
                wa, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, null, true, 18, 0, 9, 0, true, true, t1930);
        assertTrue(waSilent.silenceOnWatch);
        assertFalse(waSilent.hideAfterHoursVault);

        DndEngine.DndResolution teamsGroupSilent = DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Ana", "Deploys", true, false),
                teams, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, null, true, 18, 0, 9, 0, true, true, t1930);
        assertTrue(teamsGroupSilent.silenceOnWatch);
        assertFalse(teamsGroupSilent.hideAfterHoursVault);

        // 2. Global checkbox unchecked (default deliver silent = false) -> hidden in Vault
        DndEngine.DndResolution waHidden = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, false),
                wa, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, null, true, 18, 0, 9, 0, true, false, t1930);
        assertTrue(waHidden.hideAfterHoursVault);
        assertFalse(waHidden.silenceOnWatch);

        // 3. Exceptions: VIPs, Urgent Keywords, and Incoming Calls still alert normally
        DndEngine.DndResolution vipRes = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Jefe", "Jefe", false, false),
                wa, null, true, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, null, true, 18, 0, 9, 0, true, true, t1930);
        assertFalse(vipRes.silenceOnWatch);
        assertFalse(vipRes.hideAfterHoursVault);

        DndEngine.DndResolution urgentRes = DndEngine.resolve(
                msg(AppDatabase.PKG_TEAMS, "Ana", "Ana", false, false),
                teams, null, false, true, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, null, true, 18, 0, 9, 0, true, true, t1930);
        assertFalse(urgentRes.silenceOnWatch);
        assertFalse(urgentRes.hideAfterHoursVault);

        DndEngine.DndResolution callRes = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, true),
                wa, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, null, true, 18, 0, 9, 0, true, true, t1930);
        assertFalse(callRes.silenceOnWatch);
        assertFalse(callRes.hideAfterHoursVault);

        // 4. Individual per-app/type NORMAL & custom schedule overrides
        PrefsManager.AfterHoursAppRule customWa = new PrefsManager.AfterHoursAppRule();
        customWa.setEffectiveBehavior(false, PrefsManager.AH_BEHAVIOR_NORMAL);
        customWa.setEffectiveBehavior(true, PrefsManager.AH_BEHAVIOR_HIDE_VAULT);
        customWa.groupCustomSchedule = true;
        customWa.groupStartHour = 22;
        customWa.groupStartMin = 0;
        customWa.groupEndHour = 8;
        customWa.groupEndMin = 0;
        customWa.groupDaysMask = 127;

        DndEngine.DndResolution waDirectNormal = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, false),
                wa, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, customWa, true, 18, 0, 9, 0, true, true, t1930);
        assertFalse(waDirectNormal.silenceOnWatch);
        assertFalse(waDirectNormal.hideAfterHoursVault);

        // At 19:30, group custom schedule (22:00-08:00) is not active yet -> alerts normally
        DndEngine.DndResolution waGroupBeforeCustom = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Familia", true, false),
                wa, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, customWa, true, 18, 0, 9, 0, true, true, t1930);
        assertFalse(waGroupBeforeCustom.silenceOnWatch);
        assertFalse(waGroupBeforeCustom.hideAfterHoursVault);

        // At 23:00, group custom schedule (22:00-08:00) IS active -> hidden in Vault
        cal.set(2026, Calendar.DECEMBER, 2, 23, 0, 0);
        long t2300 = cal.getTimeInMillis();
        DndEngine.DndResolution waGroupInsideCustom = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Familia", true, false),
                wa, null, false, false, PrefsManager.PROFILE_AFTER_HOURS,
                null, null, null, customWa, true, 18, 0, 9, 0, true, true, t2300);
        assertTrue(waGroupInsideCustom.hideAfterHoursVault);
        assertFalse(waGroupInsideCustom.silenceOnWatch);
    }

    @Test
    public void systemDndSilencesAlertsAndRespectsVipAndSenderExceptions() {
        long now = 5_000_000L;
        AppRuleEntity wa = appRule(AppDatabase.PKG_WHATSAPP, "WhatsApp");

        // Regular message while System DND is active -> silenced on Watch
        DndEngine.DndResolution regular = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Carlos", "Carlos", false, false),
                wa, null, false, false, PrefsManager.PROFILE_NORMAL,
                null, null, null, null, false, 18, 0, 9, 0, true, true,
                true, true, false, Collections.singletonList("Mama"), now);
        assertTrue(regular.silenceOnWatch);
        assertFalse(regular.hideAfterHoursVault);

        // VIP breaks through System DND when allowVips=true
        DndEngine.DndResolution vipAllowed = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Jefe", "Jefe", false, false),
                wa, null, true, false, PrefsManager.PROFILE_NORMAL,
                null, null, null, null, false, 18, 0, 9, 0, true, true,
                true, true, false, null, now);
        assertFalse(vipAllowed.silenceOnWatch);

        // VIP silenced when allowVips=false
        DndEngine.DndResolution vipBlocked = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Jefe", "Jefe", false, false),
                wa, null, true, false, PrefsManager.PROFILE_NORMAL,
                null, null, null, null, false, 18, 0, 9, 0, true, true,
                true, false, false, null, now);
        assertTrue(vipBlocked.silenceOnWatch);

        // Special allowed sender breaks through System DND
        DndEngine.DndResolution mama = DndEngine.resolve(
                msg(AppDatabase.PKG_WHATSAPP, "Mama", "Mama", false, false),
                wa, null, false, false, PrefsManager.PROFILE_NORMAL,
                null, null, null, null, false, 18, 0, 9, 0, true, true,
                true, false, false, Collections.singletonList("Mama"), now);
        assertFalse(mama.silenceOnWatch);
    }

    @Test
    public void senderRuleHapticOverridesAppAndVipDefaults() {
        AppRuleEntity teams = appRule(AppDatabase.PKG_TEAMS, "Teams");
        teams.hapticPattern = 0;

        SenderRuleEntity followApp = new SenderRuleEntity();
        followApp.hapticPattern = -1;
        assertEquals(0, RuleEvaluator.resolveSenderHapticPattern(followApp, teams, false, false));
        assertEquals(3, RuleEvaluator.resolveSenderHapticPattern(followApp, teams, true, false));

        SenderRuleEntity customGroup = new SenderRuleEntity();
        customGroup.hapticPattern = 4;
        customGroup.customHapticPattern = "180, 150, 350";
        assertEquals(4, RuleEvaluator.resolveSenderHapticPattern(customGroup, teams, false, false));
        assertEquals("180, 150, 350", RuleEvaluator.resolveSenderCustomHaptic(customGroup, teams, false, false));
        // Even if sender is VIP, explicit haptic on SenderRule is respected unless urgent keyword overrides
        assertEquals(4, RuleEvaluator.resolveSenderHapticPattern(customGroup, teams, true, false));
        assertEquals(3, RuleEvaluator.resolveSenderHapticPattern(customGroup, teams, true, true));
        assertEquals("", RuleEvaluator.resolveSenderCustomHaptic(customGroup, teams, true, true));
    }

    @Test
    public void computeNextOccurrenceRollsToTomorrowWhenTimeAlreadyPassed() {
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 2, 15, 0, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long now = cal.getTimeInMillis();

        // 18:30 -> same day (Dec 2)
        long sameDay = DndEngine.computeNextOccurrenceTimeMs(18, 30, now);
        Calendar c1 = Calendar.getInstance();
        c1.setTimeInMillis(sameDay);
        assertEquals(2, c1.get(Calendar.DAY_OF_MONTH));
        assertEquals(18, c1.get(Calendar.HOUR_OF_DAY));
        assertEquals(30, c1.get(Calendar.MINUTE));

        // 09:00 -> next day (Dec 3)
        long nextDay = DndEngine.computeNextOccurrenceTimeMs(9, 0, now);
        Calendar c2 = Calendar.getInstance();
        c2.setTimeInMillis(nextDay);
        assertEquals(3, c2.get(Calendar.DAY_OF_MONTH));
        assertEquals(9, c2.get(Calendar.HOUR_OF_DAY));
        assertEquals(0, c2.get(Calendar.MINUTE));
    }
}
