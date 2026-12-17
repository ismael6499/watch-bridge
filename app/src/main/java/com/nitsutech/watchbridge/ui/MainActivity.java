package com.nitsutech.watchbridge.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.TimePickerDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.nitsutech.watchbridge.R;
import com.nitsutech.watchbridge.data.AppDatabase;
import com.nitsutech.watchbridge.data.AppRuleEntity;
import com.nitsutech.watchbridge.data.ChatMessageEntity;
import com.nitsutech.watchbridge.data.PrefsManager;
import com.nitsutech.watchbridge.data.SenderRuleEntity;
import com.nitsutech.watchbridge.engine.ActionCache;
import com.nitsutech.watchbridge.engine.DndEngine;
import com.nitsutech.watchbridge.receiver.ScheduleAndTimerReceiver;
import com.nitsutech.watchbridge.service.BridgeNotificationListenerService;
import com.nitsutech.watchbridge.service.PersistentRepeatForegroundService;
import com.nitsutech.watchbridge.service.ProfileController;
import com.nitsutech.watchbridge.wear.WearDataLayerManager;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends AppCompatActivity {

    public static final String EXTRA_OPEN_TAB = "open_tab";

    private PrefsManager prefs;
    private AppDatabase db;

    // Navigation & Back-Stack History
    private BottomNavigationView bottomNav;
    private View tabHome;
    private View tabApps;
    private View tabRules;
    private View tabVault;
    private final Deque<Integer> navBackStack = new ArrayDeque<>();
    private int currentTabId = R.id.nav_home;
    private boolean isRestoringBack = false;

    // Tab 1: Home / Hub
    private TextView tvWatchConnStatus;
    private TextView tvActiveProfileStatus;
    private TextView tvPermListenerStatus;
    private TextView tvPermPostStatus;
    private TextView tvPermDndStatus;
    private TextView tvPermBatteryStatus;
    private TextView tvPermVoiceFolderStatus;
    private TextView tvActiveAlertsCount;
    private TextView tvSessionBriefing;
    private ChipGroup cgRepeatDuration;
    private Chip chipRepeatCustom;
    private LinearLayout llRepeatCustomRow;
    private EditText etRepeatCustomMinutes;
    private Button btnRepeatCustomApply;
    private TextView tvModeTimerPreview;
    private boolean isUpdatingDurationChips = false;
    private TextView tvDndHubStatus;
    private LinearLayout llActiveDndList;
    private Button btnHubResumeAllDnd;

    // Tab 2: Apps
    private AppRulesAdapter appRulesAdapter;

    // Tab 3: Sender Rules & Keywords
    private SenderRulesAdapter senderRulesAdapter;
    private EditText etUrgentKeywords;
    private EditText etTeamsReplies;
    private EditText etWaReplies;

    // Tab 4: Vault, History & Settings
    private VaultHistoryAdapter vaultAdapter;
    private EditText etVaultSearch;
    private String vaultSearchQuery = "";
    private List<ChatMessageEntity> vaultRawList = new ArrayList<>();
    private ChipGroup cgVaultFilter;
    private int currentVaultFilter = 0; // 0 = All, 1 = Deleted Vault, 2 = Coalesced
    private SwitchMaterial swRepeatAllModes;
    private SwitchMaterial swProgressiveEscalation;
    private SwitchMaterial swPhoneInUseSuppression;
    private SwitchMaterial swSavePhoneInUseVault;
    private SwitchMaterial swRespectSourceMuted;
    private SwitchMaterial swRespectSystemDnd;
    private SwitchMaterial swWorkMuteGroups;
    private SwitchMaterial swSyncPhoneDismiss;
    private SwitchMaterial swAutoTtsRepeat;
    private SwitchMaterial swCallBoost;
    private SwitchMaterial swAutoAfterHours;
    private Button btnConfigAfterHours;
    private SwitchMaterial swPhoneBridgeNotif;
    private Spinner spMaxRepeatMinutes;
    private Spinner spEscalationAttempt;
    private Spinner spSnoozeMinutes;
    private Spinner spWatchTtsLang;
    private Spinner spVaultRetention;

    private final ActivityResultLauncher<String> notifPermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> refreshUi());

    private final ActivityResultLauncher<Uri> voiceTreeLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
                if (uri != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                        );
                        prefs.setVoiceNotesTreeUri(uri.toString());
                    } catch (Exception ignored) {
                    }
                    refreshUi();
                }
            });

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = new PrefsManager(this);
        db = AppDatabase.getInstance(this);
        prefs.pruneExpiredHistoryIfNeeded(this);

        bindViews();
        setupNavigationAndBackStack();
        setupTab1Listeners();
        setupTab2Listeners();
        setupTab3Listeners();
        setupTab4Listeners();

        int openTab = getIntent() != null ? getIntent().getIntExtra(EXTRA_OPEN_TAB, 0) : 0;
        if (openTab == 1) selectTab(R.id.nav_apps, false);
        else if (openTab == 2) selectTab(R.id.nav_rules, false);
        else if (openTab == 3) selectTab(R.id.nav_vault, false);
        else selectTab(R.id.nav_home, false);

        requestBluetoothConnectIfNeeded();
    }

    private void requestBluetoothConnectIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                notifPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT);
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(PersistentRepeatForegroundService.ACTION_STATE_BROADCAST);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(stateReceiver, filter);
        }
        refreshUi();
        checkConnectedWatch();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(stateReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    private void bindViews() {
        bottomNav = findViewById(R.id.bottom_navigation);
        tabHome = findViewById(R.id.tab_home_container);
        tabApps = findViewById(R.id.tab_apps_container);
        tabRules = findViewById(R.id.tab_rules_container);
        tabVault = findViewById(R.id.tab_vault_container);

        tvWatchConnStatus = findViewById(R.id.tv_watch_conn_status);
        tvActiveProfileStatus = findViewById(R.id.tv_active_profile_status);
        tvPermListenerStatus = findViewById(R.id.tv_perm_listener);
        tvPermPostStatus = findViewById(R.id.tv_perm_post_notif);
        tvPermDndStatus = findViewById(R.id.tv_perm_dnd);
        tvPermBatteryStatus = findViewById(R.id.tv_perm_battery);
        tvPermVoiceFolderStatus = findViewById(R.id.tv_perm_voice_folder);
        tvActiveAlertsCount = findViewById(R.id.tv_active_alerts_count);
        tvSessionBriefing = findViewById(R.id.tv_session_briefing);
        cgRepeatDuration = findViewById(R.id.cg_repeat_duration);
        chipRepeatCustom = findViewById(R.id.chip_repeat_custom);
        llRepeatCustomRow = findViewById(R.id.ll_repeat_custom_row);
        etRepeatCustomMinutes = findViewById(R.id.et_repeat_custom_minutes);
        btnRepeatCustomApply = findViewById(R.id.btn_repeat_custom_apply);
        tvModeTimerPreview = findViewById(R.id.tv_mode_timer_preview);
        tvDndHubStatus = findViewById(R.id.tv_dnd_hub_status);
        llActiveDndList = findViewById(R.id.ll_active_dnd_list);
        btnHubResumeAllDnd = findViewById(R.id.btn_hub_resume_all_dnd);

        etUrgentKeywords = findViewById(R.id.et_urgent_keywords);
        etTeamsReplies = findViewById(R.id.et_teams_replies);
        etWaReplies = findViewById(R.id.et_wa_replies);

        cgVaultFilter = findViewById(R.id.cg_vault_filter);
        etVaultSearch = findViewById(R.id.et_vault_search);
        swRepeatAllModes = findViewById(R.id.sw_repeat_all_modes);
        swProgressiveEscalation = findViewById(R.id.sw_progressive_escalation);
        swPhoneInUseSuppression = findViewById(R.id.sw_phone_in_use_suppression);
        swSavePhoneInUseVault = findViewById(R.id.sw_save_phone_in_use_vault);
        swRespectSourceMuted = findViewById(R.id.sw_respect_source_muted);
        swRespectSystemDnd = findViewById(R.id.sw_respect_system_dnd);
        swWorkMuteGroups = findViewById(R.id.sw_work_mute_groups);
        swSyncPhoneDismiss = findViewById(R.id.sw_sync_phone_dismiss);
        swAutoTtsRepeat = findViewById(R.id.sw_auto_tts_repeat);
        swCallBoost = findViewById(R.id.sw_call_boost);
        swAutoAfterHours = findViewById(R.id.sw_auto_after_hours);
        btnConfigAfterHours = findViewById(R.id.btn_config_after_hours);
        swPhoneBridgeNotif = findViewById(R.id.sw_phone_bridge_notif);
        spMaxRepeatMinutes = findViewById(R.id.sp_max_repeat_minutes);
        spEscalationAttempt = findViewById(R.id.sp_escalation_attempt);
        spSnoozeMinutes = findViewById(R.id.sp_snooze_minutes);
        spWatchTtsLang = findViewById(R.id.sp_watch_tts_lang);
        spVaultRetention = findViewById(R.id.sp_vault_retention);
    }

    private void setupNavigationAndBackStack() {
        bottomNav.setOnItemSelectedListener(item -> {
            selectTab(item.getItemId(), !isRestoringBack);
            return true;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (currentTabId == R.id.nav_vault && !vaultSearchQuery.isEmpty()) {
                    etVaultSearch.setText("");
                    return;
                }
                if (currentTabId == R.id.nav_vault && currentVaultFilter != 0) {
                    currentVaultFilter = 0;
                    cgVaultFilter.check(R.id.chip_vault_all);
                    loadVaultHistoryAsync();
                    return;
                }
                if (!navBackStack.isEmpty()) {
                    Integer prevTab = navBackStack.pop();
                    isRestoringBack = true;
                    bottomNav.setSelectedItemId(prevTab);
                    isRestoringBack = false;
                    return;
                }
                if (currentTabId != R.id.nav_home) {
                    isRestoringBack = true;
                    bottomNav.setSelectedItemId(R.id.nav_home);
                    isRestoringBack = false;
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
    }

    private void selectTab(int tabId, boolean pushHistory) {
        if (pushHistory && currentTabId != tabId) {
            if (navBackStack.isEmpty() || navBackStack.peek() != currentTabId) {
                navBackStack.push(currentTabId);
            }
        }
        currentTabId = tabId;
        tabHome.setVisibility(tabId == R.id.nav_home ? View.VISIBLE : View.GONE);
        tabApps.setVisibility(tabId == R.id.nav_apps ? View.VISIBLE : View.GONE);
        tabRules.setVisibility(tabId == R.id.nav_rules ? View.VISIBLE : View.GONE);
        tabVault.setVisibility(tabId == R.id.nav_vault ? View.VISIBLE : View.GONE);
    }

    private void setupTab1Listeners() {
        findViewById(R.id.btn_sync_watch_now).setOnClickListener(v -> {
            WearDataLayerManager.syncStateAsync(this);
            checkConnectedWatch();
            Toast.makeText(this, R.string.toast_sync_sent, Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_profile_normal).setOnClickListener(v -> ProfileController.setProfile(this, PrefsManager.PROFILE_NORMAL, 0));
        findViewById(R.id.btn_profile_repeat).setOnClickListener(v -> ProfileController.setProfile(this, PrefsManager.PROFILE_REPEAT, -1));
        findViewById(R.id.btn_profile_work).setOnClickListener(v -> ProfileController.setProfile(this, PrefsManager.PROFILE_WORK, -1));
        findViewById(R.id.btn_profile_after_hours).setOnClickListener(v -> ProfileController.setProfile(this, PrefsManager.PROFILE_AFTER_HOURS, -1));

        findViewById(R.id.btn_hub_quick_dnd).setOnClickListener(v -> showStartDndDialog(
                PrefsManager.DND_TARGET_GLOBAL, "", getString(R.string.dnd_target_global_label), "*", PrefsManager.DND_SCOPE_BOTH
        ));
        btnHubResumeAllDnd.setOnClickListener(v -> {
            ProfileController.resumeDndRule(this, "ALL");
            Toast.makeText(this, R.string.toast_dnd_resumed, Toast.LENGTH_SHORT).show();
            refreshUi();
        });
        findViewById(R.id.btn_hub_mode_dnd_matrix).setOnClickListener(v -> showModeDndMatrixDialog());

        cgRepeatDuration.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (isUpdatingDurationChips || checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == R.id.chip_repeat_custom) {
                llRepeatCustomRow.setVisibility(View.VISIBLE);
                int curDur = prefs.getDefaultRepeatDurationMin();
                if (curDur > 0 && TextUtils.isEmpty(etRepeatCustomMinutes.getText())) {
                    etRepeatCustomMinutes.setText(String.valueOf(curDur));
                }
                updateCustomModeTimerButtonPreview();
                etRepeatCustomMinutes.requestFocus();
                return;
            }
            llRepeatCustomRow.setVisibility(View.GONE);
            int mins = 45;
            if (id == R.id.chip_repeat_manual) mins = 0;
            else if (id == R.id.chip_repeat_15) mins = 15;
            else if (id == R.id.chip_repeat_25) mins = 25;
            else if (id == R.id.chip_repeat_30) mins = 30;
            else if (id == R.id.chip_repeat_45) mins = 45;
            else if (id == R.id.chip_repeat_60) mins = 60;
            chipRepeatCustom.setText(R.string.repeat_dur_custom);
            ProfileController.setModeTimerDuration(this, mins);
            showModeTimerSetToast(mins);
        });

        chipRepeatCustom.setOnClickListener(v -> {
            llRepeatCustomRow.setVisibility(View.VISIBLE);
            int curDur = prefs.getDefaultRepeatDurationMin();
            if (curDur > 0 && TextUtils.isEmpty(etRepeatCustomMinutes.getText())) {
                etRepeatCustomMinutes.setText(String.valueOf(curDur));
            }
            updateCustomModeTimerButtonPreview();
            etRepeatCustomMinutes.requestFocus();
        });

        etRepeatCustomMinutes.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (llRepeatCustomRow.getVisibility() == View.VISIBLE) {
                    updateCustomModeTimerButtonPreview();
                }
            }
        });

        btnRepeatCustomApply.setOnClickListener(v -> {
            int mins = parseNonNegInt(etRepeatCustomMinutes.getText().toString(), 0);
            if (mins <= 0) {
                Toast.makeText(this, R.string.toast_dnd_need_minutes, Toast.LENGTH_SHORT).show();
                return;
            }
            llRepeatCustomRow.setVisibility(View.GONE);
            ProfileController.setModeTimerDuration(this, mins);
            showModeTimerSetToast(mins);
        });

        findViewById(R.id.btn_grant_listener).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        findViewById(R.id.btn_grant_post_notif).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
        });

        findViewById(R.id.btn_grant_dnd).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));

        findViewById(R.id.btn_grant_battery).setOnClickListener(v -> {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });

        findViewById(R.id.btn_grant_voice_folder).setOnClickListener(v -> showVoiceAccessPicker());

        findViewById(R.id.btn_stop_all_alerts).setOnClickListener(v -> {
            PersistentRepeatForegroundService.stopAllSessions(this);
            Toast.makeText(this, R.string.toast_alerts_stopped, Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_test_watch_alert).setOnClickListener(v -> {
            ProfileController.triggerTestAlert(this);
            Toast.makeText(this, R.string.toast_test_alert_sent, Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_test_normal_message).setOnClickListener(v ->
                ProfileController.triggerTestNormalTeamsMessage(this, statusMsg ->
                        runOnUiThread(() -> {
                            Toast.makeText(this, statusMsg, Toast.LENGTH_SHORT).show();
                            refreshUi();
                        })));

        findViewById(R.id.btn_test_watch_call).setOnClickListener(v -> {
            ProfileController.triggerTestCall(this);
            Toast.makeText(this, R.string.toast_test_call_sent, Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_test_replay_active).setOnClickListener(v ->
                BridgeNotificationListenerService.replayActiveNotificationsNow(this, sentCount ->
                        runOnUiThread(() -> {
                            if (sentCount < 0) {
                                Toast.makeText(this, R.string.toast_replay_no_listener, Toast.LENGTH_SHORT).show();
                            } else if (sentCount == 0) {
                                Toast.makeText(this, R.string.toast_replay_empty, Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(this, getString(R.string.toast_replay_sent_fmt, sentCount), Toast.LENGTH_SHORT).show();
                            }
                            refreshUi();
                        })));

        TextView tvTestImagesCount = findViewById(R.id.tv_test_images_count);
        SeekBar seekTestImages = findViewById(R.id.seek_test_images_count);
        tvTestImagesCount.setText(getString(R.string.label_test_images_count_fmt, seekTestImages.getProgress()));
        seekTestImages.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tvTestImagesCount.setText(getString(R.string.label_test_images_count_fmt, progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        findViewById(R.id.btn_test_watch_images).setOnClickListener(v ->
                ProfileController.triggerTestImageMessage(this, seekTestImages.getProgress(), statusMsg ->
                        runOnUiThread(() -> {
                            Toast.makeText(this, statusMsg, Toast.LENGTH_SHORT).show();
                            refreshUi();
                        })));
    }

    private void setupTab2Listeners() {
        RecyclerView rvApps = findViewById(R.id.rv_app_rules);
        rvApps.setLayoutManager(new LinearLayoutManager(this));
        appRulesAdapter = new AppRulesAdapter(new AppRulesAdapter.Listener() {
            @Override
            public void onToggleEnabled(AppRuleEntity rule, boolean enabled) {
                rule.enabled = enabled;
                db.executor().execute(() -> {
                    db.appRuleDao().upsert(rule);
                    WearDataLayerManager.syncStateBlocking(MainActivity.this);
                });
            }

            @Override
            public void onEditTimers(AppRuleEntity rule) {
                showEditAppRuleDialog(rule);
            }

            @Override
            public void onDndApp(AppRuleEntity rule) {
                showStartDndDialog(
                        PrefsManager.DND_TARGET_APP,
                        rule.packageName,
                        rule.appName,
                        "*",
                        PrefsManager.DND_SCOPE_BOTH
                );
            }

            @Override
            public void onTestApp(AppRuleEntity rule) {
                showTestAppMenu(rule);
            }
        });
        rvApps.setAdapter(appRulesAdapter);

        findViewById(R.id.btn_add_app_rule).setOnClickListener(v -> showPickInstalledAppDialog());
    }

    private void showTestAppMenu(AppRuleEntity rule) {
        String[] options = new String[]{
                getString(R.string.opt_test_app_direct),
                getString(R.string.opt_test_app_group)
        };
        newAlertDialogBuilder()
                .setTitle(getString(R.string.dlg_test_app_title_fmt, rule.appName))
                .setItems(options, (d, which) -> {
                    boolean isGroup = which == 1;
                    ProfileController.triggerTestAppMessage(MainActivity.this, rule, isGroup, statusMsg ->
                            runOnUiThread(() -> {
                                Toast.makeText(MainActivity.this, statusMsg, Toast.LENGTH_LONG).show();
                                refreshUi();
                            }));
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void setupTab3Listeners() {
        RecyclerView rvRules = findViewById(R.id.rv_sender_rules);
        rvRules.setLayoutManager(new LinearLayoutManager(this));
        senderRulesAdapter = new SenderRulesAdapter(new SenderRulesAdapter.Listener() {
            @Override
            public void onEditRule(SenderRuleEntity rule) {
                showEditSenderRuleDialog(rule);
            }

            @Override
            public void onDeleteRule(SenderRuleEntity rule) {
                db.executor().execute(() -> {
                    db.senderRuleDao().delete(rule);
                    WearDataLayerManager.syncStateBlocking(MainActivity.this);
                    runOnUiThread(MainActivity.this::loadSenderRulesAsync);
                });
            }

            @Override
            public void onDndRule(SenderRuleEntity rule) {
                showStartDndDialog(
                        PrefsManager.DND_TARGET_SENDER,
                        rule.senderOrChatName,
                        rule.senderOrChatName,
                        rule.packageFilter,
                        rule.chatTypeFilter
                );
            }

            @Override
            public void onTestRule(SenderRuleEntity rule) {
                ProfileController.triggerTestSenderRule(MainActivity.this, rule, statusMsg ->
                        runOnUiThread(() -> {
                            Toast.makeText(MainActivity.this, statusMsg, Toast.LENGTH_LONG).show();
                            refreshUi();
                        }));
            }
        });
        rvRules.setAdapter(senderRulesAdapter);

        findViewById(R.id.btn_add_sender_rule).setOnClickListener(v -> showEditSenderRuleDialog(null));
        findViewById(R.id.btn_pick_recent_sender).setOnClickListener(v -> showPickRecentSenderDialog());

        etUrgentKeywords.setText(prefs.getUrgentKeywordsRaw());
        etTeamsReplies.setText(prefs.getTeamsQuickRepliesRaw());
        etWaReplies.setText(prefs.getWhatsAppQuickRepliesRaw());

        findViewById(R.id.btn_replies_preset_es).setOnClickListener(v -> {
            etTeamsReplies.setText(PrefsManager.DEFAULT_TEAMS_REPLIES_ES);
            etWaReplies.setText(PrefsManager.DEFAULT_WA_REPLIES_ES);
            prefs.setTeamsQuickRepliesRaw(PrefsManager.DEFAULT_TEAMS_REPLIES_ES);
            prefs.setWhatsAppQuickRepliesRaw(PrefsManager.DEFAULT_WA_REPLIES_ES);
            WearDataLayerManager.syncStateAsync(this);
            Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_replies_preset_en).setOnClickListener(v -> {
            etTeamsReplies.setText(PrefsManager.DEFAULT_TEAMS_REPLIES_EN);
            etWaReplies.setText(PrefsManager.DEFAULT_WA_REPLIES_EN);
            prefs.setTeamsQuickRepliesRaw(PrefsManager.DEFAULT_TEAMS_REPLIES_EN);
            prefs.setWhatsAppQuickRepliesRaw(PrefsManager.DEFAULT_WA_REPLIES_EN);
            WearDataLayerManager.syncStateAsync(this);
            Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_save_keywords_replies).setOnClickListener(v -> {
            prefs.setUrgentKeywordsRaw(etUrgentKeywords.getText().toString().trim());
            prefs.setTeamsQuickRepliesRaw(etTeamsReplies.getText().toString().trim());
            prefs.setWhatsAppQuickRepliesRaw(etWaReplies.getText().toString().trim());
            WearDataLayerManager.syncStateAsync(this);
            Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show();
        });
    }

    private void setupTab4Listeners() {
        RecyclerView rvVault = findViewById(R.id.rv_vault_history);
        rvVault.setLayoutManager(new LinearLayoutManager(this));
        vaultAdapter = new VaultHistoryAdapter(item -> {
            ProfileController.deleteVaultOrHistoryItem(this, item.id);
            loadVaultHistoryAsync();
        });
        rvVault.setAdapter(vaultAdapter);

        cgVaultFilter.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == R.id.chip_vault_deleted) currentVaultFilter = 1;
            else if (id == R.id.chip_vault_coalesced) currentVaultFilter = 2;
            else if (id == R.id.chip_vault_after_hours) currentVaultFilter = 3;
            else currentVaultFilter = 0;
            loadVaultHistoryAsync();
        });

        etVaultSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                vaultSearchQuery = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                applyVaultFilterAndSubmit();
            }
        });

        findViewById(R.id.btn_clear_vault).setOnClickListener(v -> {
            if (currentVaultFilter == 1) {
                ProfileController.clearDeletedVault(this);
            } else {
                db.executor().execute(() -> {
                    db.chatMessageDao().deleteAllMessages();
                    WearDataLayerManager.syncStateBlocking(this);
                    runOnUiThread(this::loadVaultHistoryAsync);
                });
            }
        });

        swRepeatAllModes.setChecked(prefs.isRepeatInAllModesEnabled());
        swRepeatAllModes.setOnCheckedChangeListener((b, c) -> prefs.setRepeatInAllModesEnabled(c));

        swProgressiveEscalation.setChecked(prefs.isProgressiveEscalationEnabled());
        swProgressiveEscalation.setOnCheckedChangeListener((b, c) -> prefs.setProgressiveEscalationEnabled(c));

        swPhoneInUseSuppression.setChecked(prefs.isPhoneInUseSuppressionEnabled());
        swPhoneInUseSuppression.setOnCheckedChangeListener((b, c) -> prefs.setPhoneInUseSuppressionEnabled(c));

        swSavePhoneInUseVault.setChecked(prefs.isSavePhoneInUseToVaultEnabled());
        swSavePhoneInUseVault.setOnCheckedChangeListener((b, c) -> prefs.setSavePhoneInUseToVaultEnabled(c));

        swRespectSourceMuted.setChecked(prefs.isRespectSourceMutedEnabled());
        swRespectSourceMuted.setOnCheckedChangeListener((b, c) -> prefs.setRespectSourceMutedEnabled(c));

        swRespectSystemDnd.setChecked(prefs.isRespectSystemDndEnabled());
        swRespectSystemDnd.setOnCheckedChangeListener((b, c) -> {
            prefs.setRespectSystemDndEnabled(c);
            if (c) {
                PersistentRepeatForegroundService.stopSessionsSilencedByDnd(this);
            }
        });

        swWorkMuteGroups.setChecked(prefs.isWorkMuteGroupsEnabled());
        swWorkMuteGroups.setOnCheckedChangeListener((b, c) -> prefs.setWorkMuteGroupsEnabled(c));

        swSyncPhoneDismiss.setChecked(prefs.isSyncDismissOnPhoneClearEnabled());
        swSyncPhoneDismiss.setOnCheckedChangeListener((b, c) -> prefs.setSyncDismissOnPhoneClearEnabled(c));

        swAutoTtsRepeat.setChecked(prefs.isAutoTtsInRepeatEnabled());
        swAutoTtsRepeat.setOnCheckedChangeListener((b, c) -> prefs.setAutoTtsInRepeatEnabled(c));

        swCallBoost.setChecked(prefs.isCallBoostEnabled());
        swCallBoost.setOnCheckedChangeListener((b, c) -> prefs.setCallBoostEnabled(c));

        swAutoAfterHours.setChecked(prefs.isAutoAfterHoursEnabled());
        updateAfterHoursSummaryLabel();
        swAutoAfterHours.setOnCheckedChangeListener((b, c) -> {
            prefs.setAutoAfterHoursEnabled(c);
            ScheduleAndTimerReceiver.evaluateNowAndReschedule(this, prefs);
            updateHomeDashboard();
        });

        btnConfigAfterHours.setOnClickListener(v -> showConfigureAfterHoursDialog());

        swPhoneBridgeNotif.setChecked(prefs.isPhoneBridgeNotifEnabled());
        swPhoneBridgeNotif.setOnCheckedChangeListener((b, c) -> prefs.setPhoneBridgeNotifEnabled(c));

        final int[] maxValues = new int[]{1, 2, 3, 5, 10, 15, 0};
        String[] maxOpts = new String[]{
                getString(R.string.max_repeat_1m),
                getString(R.string.max_repeat_2m),
                getString(R.string.max_repeat_3m),
                getString(R.string.max_repeat_5m),
                getString(R.string.max_repeat_10m),
                getString(R.string.max_repeat_15m),
                getString(R.string.max_repeat_unlimited)
        };
        bindSpinner(spMaxRepeatMinutes, maxOpts);
        int maxMin = prefs.getMaxRepeatMinutes();
        int maxIdx = 3; // default 5m
        for (int i = 0; i < maxValues.length; i++) {
            if (maxValues[i] == maxMin) {
                maxIdx = i;
                break;
            }
        }
        spMaxRepeatMinutes.setSelection(maxIdx);
        spMaxRepeatMinutes.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                prefs.setMaxRepeatMinutes(maxValues[pos]);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        final int[] escValues = new int[]{2, 3, 4, 5};
        String[] escOpts = new String[]{
                getString(R.string.esc_attempt_2),
                getString(R.string.esc_attempt_3),
                getString(R.string.esc_attempt_4),
                getString(R.string.esc_attempt_5)
        };
        bindSpinner(spEscalationAttempt, escOpts);
        int escVal = prefs.getEscalationAttemptThreshold();
        int escIdx = 1;
        for (int i = 0; i < escValues.length; i++) {
            if (escValues[i] == escVal) {
                escIdx = i;
                break;
            }
        }
        spEscalationAttempt.setSelection(escIdx);
        spEscalationAttempt.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                prefs.setEscalationAttemptThreshold(escValues[pos]);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        final int[] snoozeValues = new int[]{2, 3, 5, 10, 15};
        String[] snoozeOpts = new String[]{
                getString(R.string.snooze_2m),
                getString(R.string.snooze_3m),
                getString(R.string.snooze_5m),
                getString(R.string.snooze_10m),
                getString(R.string.snooze_15m)
        };
        bindSpinner(spSnoozeMinutes, snoozeOpts);
        int snoozeVal = prefs.getDefaultSnoozeMinutes();
        int snoozeIdx = 1;
        for (int i = 0; i < snoozeValues.length; i++) {
            if (snoozeValues[i] == snoozeVal) {
                snoozeIdx = i;
                break;
            }
        }
        spSnoozeMinutes.setSelection(snoozeIdx);
        spSnoozeMinutes.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (snoozeValues[pos] != prefs.getDefaultSnoozeMinutes()) {
                    prefs.setDefaultSnoozeMinutes(snoozeValues[pos]);
                    WearDataLayerManager.syncStateAsync(MainActivity.this);
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        final String[] ttsLangValues = new String[]{"es", "en", "auto"};
        String[] ttsLangOpts = new String[]{
                getString(R.string.tts_lang_es),
                getString(R.string.tts_lang_en),
                getString(R.string.tts_lang_auto)
        };
        bindSpinner(spWatchTtsLang, ttsLangOpts);
        String curTts = prefs.getWatchTtsLanguage();
        int ttsIdx = "en".equals(curTts) ? 1 : ("auto".equals(curTts) ? 2 : 0);
        spWatchTtsLang.setSelection(ttsIdx);
        spWatchTtsLang.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (!ttsLangValues[pos].equals(prefs.getWatchTtsLanguage())) {
                    prefs.setWatchTtsLanguage(ttsLangValues[pos]);
                    WearDataLayerManager.syncStateAsync(MainActivity.this);
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        final int[] retentionValues = new int[]{7, 14, 30, 0};
        String[] retentionOpts = new String[]{
                getString(R.string.retention_7d),
                getString(R.string.retention_14d),
                getString(R.string.retention_30d),
                getString(R.string.retention_never)
        };
        bindSpinner(spVaultRetention, retentionOpts);
        int curRetention = prefs.getVaultRetentionDays();
        int retIdx = 1; // default 14d
        for (int i = 0; i < retentionValues.length; i++) {
            if (retentionValues[i] == curRetention) {
                retIdx = i;
                break;
            }
        }
        spVaultRetention.setSelection(retIdx);
        spVaultRetention.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                int nextDays = retentionValues[pos];
                if (nextDays != prefs.getVaultRetentionDays()) {
                    prefs.setVaultRetentionDays(nextDays);
                    prefs.pruneExpiredHistoryIfNeeded(MainActivity.this);
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        findViewById(R.id.btn_export_rules_json).setOnClickListener(v -> showExportJsonDialog());
        findViewById(R.id.btn_import_rules_json).setOnClickListener(v -> showImportJsonDialog());
    }

    private void refreshUi() {
        updateHomeDashboard();
        updateAfterHoursSummaryLabel();
        loadAppRulesAsync();
        loadSenderRulesAsync();
        loadVaultHistoryAsync();
    }

    private void updateHomeDashboard() {
        int profile = prefs.getActiveProfile();
        long end = prefs.getRepeatEndTimeMs();
        long now = System.currentTimeMillis();
        long remMin = end > now ? Math.max(1L, (end - now + 59_999L) / 60_000L) : 0L;
        String endHm = remMin > 0L ? ProfileController.formatTriggerTimeHm(end) : "";
        String profileText;
        switch (profile) {
            case PrefsManager.PROFILE_REPEAT:
                profileText = remMin > 0L
                        ? getString(R.string.status_repeat_timed, remMin, endHm)
                        : getString(R.string.status_repeat_manual);
                break;
            case PrefsManager.PROFILE_WORK:
                profileText = remMin > 0L
                        ? getString(R.string.status_mode_timed_fmt, getString(R.string.profile_work_badge), remMin, endHm)
                        : getString(R.string.profile_work_badge);
                break;
            case PrefsManager.PROFILE_AFTER_HOURS:
                profileText = remMin > 0L
                        ? getString(R.string.status_mode_timed_fmt, getString(R.string.profile_after_hours_badge), remMin, endHm)
                        : getString(R.string.profile_after_hours_badge);
                break;
            default:
                profileText = getString(R.string.profile_normal_badge);
                break;
        }
        tvActiveProfileStatus.setText(profileText);

        int dur = prefs.getDefaultRepeatDurationMin();
        updateModeTimerPreview(profile, end, dur, now);
        isUpdatingDurationChips = true;
        if (dur == 0) {
            chipRepeatCustom.setText(R.string.repeat_dur_custom);
            cgRepeatDuration.check(R.id.chip_repeat_manual);
        } else if (dur == 15) {
            chipRepeatCustom.setText(R.string.repeat_dur_custom);
            cgRepeatDuration.check(R.id.chip_repeat_15);
        } else if (dur == 25) {
            chipRepeatCustom.setText(R.string.repeat_dur_custom);
            cgRepeatDuration.check(R.id.chip_repeat_25);
        } else if (dur == 30) {
            chipRepeatCustom.setText(R.string.repeat_dur_custom);
            cgRepeatDuration.check(R.id.chip_repeat_30);
        } else if (dur == 45) {
            chipRepeatCustom.setText(R.string.repeat_dur_custom);
            cgRepeatDuration.check(R.id.chip_repeat_45);
        } else if (dur == 60) {
            chipRepeatCustom.setText(R.string.repeat_dur_custom);
            cgRepeatDuration.check(R.id.chip_repeat_60);
        } else {
            chipRepeatCustom.setText(getString(R.string.repeat_dur_custom_fmt, dur));
            cgRepeatDuration.check(R.id.chip_repeat_custom);
        }
        isUpdatingDurationChips = false;

        tvActiveAlertsCount.setText(getString(R.string.active_alerts_fmt, PersistentRepeatForegroundService.getActiveSessionCount()));

        renderActiveDndHubSection();

        // Post-Session Briefing summary (Idea #12)
        int posted = prefs.getRepeatPostedNotifs();
        int bursts = prefs.getRepeatBurstsAbsorbed();
        if (posted > 0 || bursts > 0) {
            tvSessionBriefing.setVisibility(View.VISIBLE);
            tvSessionBriefing.setText(getString(R.string.repeat_briefing_fmt, posted, bursts));
        } else {
            tvSessionBriefing.setVisibility(View.GONE);
        }

        // Permissions status
        boolean listenerOk = isNotificationListenerEnabled();
        tvPermListenerStatus.setText(getString(R.string.perm_row_fmt,
                getString(R.string.perm_name_listener),
                listenerOk ? getString(R.string.perm_ok) : getString(R.string.perm_missing)));

        boolean postOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        tvPermPostStatus.setText(getString(R.string.perm_row_fmt,
                getString(R.string.perm_name_post),
                postOk ? getString(R.string.perm_ok) : getString(R.string.perm_missing)));

        android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        boolean dndOk = nm != null && nm.isNotificationPolicyAccessGranted();
        tvPermDndStatus.setText(getString(R.string.perm_row_fmt,
                getString(R.string.perm_name_dnd),
                dndOk ? getString(R.string.perm_ok) : getString(R.string.perm_missing)));

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        tvPermBatteryStatus.setText(getString(R.string.perm_row_fmt,
                getString(R.string.perm_name_battery),
                batteryOk ? getString(R.string.perm_ok) : getString(R.string.perm_missing)));

        boolean voiceOk = com.nitsutech.watchbridge.engine.NotificationParser.hasVoiceFolderAccess(this, prefs);
        tvPermVoiceFolderStatus.setText(getString(R.string.perm_row_fmt,
                getString(R.string.perm_name_voice),
                voiceOk ? getString(R.string.perm_ok) : getString(R.string.perm_optional)));
    }

    private void showModeTimerSetToast(int mins) {
        if (mins <= 0) {
            Toast.makeText(this, R.string.toast_mode_timer_manual, Toast.LENGTH_SHORT).show();
        } else {
            String hm = ProfileController.formatTriggerTimeHm(
                    ProfileController.computeEndTimeForMinutes(mins, System.currentTimeMillis()));
            Toast.makeText(this, getString(R.string.toast_mode_timer_set_fmt, mins, hm), Toast.LENGTH_SHORT).show();
        }
    }

    private void updateModeTimerPreview(int profile, long endMs, int defaultMin, long nowMs) {
        if (tvModeTimerPreview == null) return;
        if (profile != PrefsManager.PROFILE_NORMAL && endMs > nowMs) {
            long remMin = Math.max(1L, (endMs - nowMs + 59_999L) / 60_000L);
            String hm = ProfileController.formatTriggerTimeHm(endMs);
            tvModeTimerPreview.setText(getString(R.string.mode_timer_active_preview_fmt, hm, remMin));
        } else if (defaultMin > 0) {
            String hm = ProfileController.formatTriggerTimeHm(
                    ProfileController.computeEndTimeForMinutes(defaultMin, nowMs));
            tvModeTimerPreview.setText(getString(R.string.mode_timer_default_preview_fmt, defaultMin, hm));
        } else {
            tvModeTimerPreview.setText(R.string.mode_timer_manual_preview);
        }
    }

    private void updateCustomModeTimerButtonPreview() {
        int mins = parseNonNegInt(etRepeatCustomMinutes.getText().toString(), 0);
        long nowMs = System.currentTimeMillis();
        if (mins > 0) {
            String hm = ProfileController.formatTriggerTimeHm(
                    ProfileController.computeEndTimeForMinutes(mins, nowMs));
            btnRepeatCustomApply.setText(getString(R.string.btn_apply_at_fmt, hm));
            if (tvModeTimerPreview != null) {
                tvModeTimerPreview.setText(getString(R.string.mode_timer_default_preview_fmt, mins, hm));
            }
        } else {
            btnRepeatCustomApply.setText(R.string.btn_apply);
            updateModeTimerPreview(
                    prefs.getActiveProfile(), prefs.getRepeatEndTimeMs(), prefs.getDefaultRepeatDurationMin(), nowMs);
        }
    }

    private void checkConnectedWatch() {
        WearDataLayerManager.checkConnectedWatchAsync(this, (name, count) -> runOnUiThread(() -> {
            if (count > 0) {
                tvWatchConnStatus.setText(getString(R.string.watch_connected_fmt, name));
            } else {
                tvWatchConnStatus.setText(R.string.watch_disconnected);
            }
        }));
    }

    private void loadAppRulesAsync() {
        db.executor().execute(() -> {
            db.ensureDefaultsSync();
            List<AppRuleEntity> list = db.appRuleDao().getAllSync();
            List<PrefsManager.TimedDndRule> dnds = prefs.getActiveTimedDndRules(System.currentTimeMillis());
            runOnUiThread(() -> {
                appRulesAdapter.submitList(list);
                appRulesAdapter.submitActiveDnds(dnds);
            });
        });
    }

    private void loadSenderRulesAsync() {
        db.executor().execute(() -> {
            List<SenderRuleEntity> list = db.senderRuleDao().getAllSync();
            List<PrefsManager.TimedDndRule> dnds = prefs.getActiveTimedDndRules(System.currentTimeMillis());
            runOnUiThread(() -> {
                senderRulesAdapter.submitList(list);
                senderRulesAdapter.submitActiveDnds(dnds);
            });
        });
    }

    private void loadVaultHistoryAsync() {
        db.executor().execute(() -> {
            List<ChatMessageEntity> list;
            if (currentVaultFilter == 1) list = db.chatMessageDao().getDeletedVaultSync();
            else if (currentVaultFilter == 2) list = db.chatMessageDao().getCoalescedSync();
            else if (currentVaultFilter == 3) list = db.chatMessageDao().getAfterHoursSync();
            else list = db.chatMessageDao().getRecentAllSync();
            runOnUiThread(() -> {
                vaultRawList = list != null ? list : new ArrayList<>();
                applyVaultFilterAndSubmit();
            });
        });
    }

    private void applyVaultFilterAndSubmit() {
        if (vaultSearchQuery.isEmpty()) {
            vaultAdapter.submitList(vaultRawList);
            return;
        }
        List<ChatMessageEntity> filtered = new ArrayList<>();
        for (ChatMessageEntity m : vaultRawList) {
            if (m == null) continue;
            if (containsIgnoreCase(m.senderName, vaultSearchQuery)
                    || containsIgnoreCase(m.conversationTitle, vaultSearchQuery)
                    || containsIgnoreCase(m.appLabel, vaultSearchQuery)
                    || containsIgnoreCase(m.messageText, vaultSearchQuery)) {
                filtered.add(m);
            }
        }
        vaultAdapter.submitList(filtered);
    }

    private static boolean containsIgnoreCase(String text, String lowerQuery) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private Context dialogContext() {
        return new android.view.ContextThemeWrapper(this, R.style.ThemeOverlay_WatchBridge_Dialog);
    }

    private AlertDialog.Builder newAlertDialogBuilder() {
        return new AlertDialog.Builder(dialogContext());
    }

    private void showTimePicker(int h, int m, TimePickerDialog.OnTimeSetListener listener) {
        new TimePickerDialog(this, R.style.ThemeOverlay_WatchBridge_TimePicker, listener, h, m, true).show();
    }

    private void bindSpinner(Spinner sp, String[] items) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(dialogContext(), R.layout.item_spinner_text, items);
        adapter.setDropDownViewResource(R.layout.item_spinner_dropdown);
        sp.setAdapter(adapter);
    }

    private void showVoiceAccessPicker() {
        newAlertDialogBuilder()
                .setTitle(R.string.dlg_wa_audio_access_title)
                .setMessage(R.string.dlg_wa_audio_access_msg)
                .setPositiveButton(R.string.dlg_wa_grant_all_files, (d, w) -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        try {
                            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                            i.setData(Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                            return;
                        } catch (Exception ignored) {
                        }
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                            return;
                        } catch (Exception ignored) {
                        }
                    }
                    launchVoiceTreeWithHint();
                })
                .setNeutralButton(R.string.dlg_wa_pick_folder, (d, w) -> launchVoiceTreeWithHint())
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void launchVoiceTreeWithHint() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Uri hint = Uri.parse("content://com.android.externalstorage.documents/document/primary%3AAndroid%2Fmedia%2Fcom.whatsapp%2FWhatsApp%2FMedia%2FWhatsApp%20Voice%20Notes");
                voiceTreeLauncher.launch(hint);
                return;
            } catch (Exception ignored) {
            }
        }
        voiceTreeLauncher.launch(null);
    }

    private void updateAfterHoursSummaryLabel() {
        String startStr = String.format(Locale.US, "%02d:%02d",
                prefs.getAfterHoursStartHour(), prefs.getAfterHoursStartMin());
        String endStr = String.format(Locale.US, "%02d:%02d",
                prefs.getAfterHoursEndHour(), prefs.getAfterHoursEndMin());
        String daysStr = getString(prefs.isAfterHoursWeekdaysOnly()
                ? R.string.after_hours_days_weekdays
                : R.string.after_hours_days_daily);
        int silentCount = 0;
        int vaultCount = 0;
        for (PrefsManager.AfterHoursAppRule r : prefs.getAfterHoursAppRules().values()) {
            if (r == null) continue;
            int d = r.getEffectiveBehavior(false);
            int g = r.getEffectiveBehavior(true);
            if (d == PrefsManager.AH_BEHAVIOR_DND_SILENT) silentCount++;
            else if (d == PrefsManager.AH_BEHAVIOR_HIDE_VAULT) vaultCount++;
            if (g == PrefsManager.AH_BEHAVIOR_DND_SILENT) silentCount++;
            else if (g == PrefsManager.AH_BEHAVIOR_HIDE_VAULT) vaultCount++;
        }
        String modeSummary;
        if (silentCount == 0 && vaultCount == 0) {
            modeSummary = getString(prefs.isAfterHoursDeliverSilentDefault()
                    ? R.string.ah_summary_all_silent
                    : R.string.ah_summary_all_vault);
        } else if (vaultCount == 0) {
            modeSummary = getString(R.string.ah_summary_all_silent);
        } else if (silentCount == 0) {
            modeSummary = getString(R.string.ah_summary_all_vault);
        } else {
            modeSummary = getString(R.string.ah_summary_mixed_fmt, silentCount, vaultCount);
        }
        swAutoAfterHours.setText(getString(
                R.string.setting_auto_after_hours_fmt,
                daysStr, startStr, endStr, modeSummary
        ));
    }

    private void showConfigureAfterHoursDialog() {
        db.executor().execute(() -> {
            db.ensureDefaultsSync();
            List<AppRuleEntity> apps = db.appRuleDao().getAllSync();
            runOnUiThread(() -> openAfterHoursDialogWithApps(apps));
        });
    }

    private void openAfterHoursDialogWithApps(List<AppRuleEntity> apps) {
        View v = LayoutInflater.from(dialogContext()).inflate(R.layout.dialog_after_hours_config, null);
        Button btnStart = v.findViewById(R.id.btn_ah_start_time);
        Button btnEnd = v.findViewById(R.id.btn_ah_end_time);
        CheckBox cbWeekdays = v.findViewById(R.id.cb_ah_weekdays_only);
        CheckBox cbGlobalSilent = v.findViewById(R.id.cb_ah_global_deliver_silent);
        LinearLayout llApps = v.findViewById(R.id.ll_ah_apps_list);

        final int[] startHm = new int[]{prefs.getAfterHoursStartHour(), prefs.getAfterHoursStartMin()};
        final int[] endHm = new int[]{prefs.getAfterHoursEndHour(), prefs.getAfterHoursEndMin()};
        Runnable refreshTimeBtns = () -> {
            btnStart.setText(getString(R.string.dlg_ah_start_btn_fmt,
                    String.format(Locale.US, "%02d:%02d", startHm[0], startHm[1])));
            btnEnd.setText(getString(R.string.dlg_ah_end_btn_fmt,
                    String.format(Locale.US, "%02d:%02d", endHm[0], endHm[1])));
        };
        refreshTimeBtns.run();

        btnStart.setOnClickListener(view -> showTimePicker(startHm[0], startHm[1], (picker, h, m) -> {
            startHm[0] = h;
            startHm[1] = m;
            refreshTimeBtns.run();
        }));

        btnEnd.setOnClickListener(view -> showTimePicker(endHm[0], endHm[1], (picker, h, m) -> {
            endHm[0] = h;
            endHm[1] = m;
            refreshTimeBtns.run();
        }));

        cbWeekdays.setChecked(prefs.isAfterHoursWeekdaysOnly());
        cbGlobalSilent.setChecked(prefs.isAfterHoursDeliverSilentDefault());

        Map<String, PrefsManager.AfterHoursAppRule> draftRules = prefs.getAfterHoursAppRules();
        List<Runnable> rowSyncCallbacks = new ArrayList<>();
        for (AppRuleEntity app : apps) {
            PrefsManager.AfterHoursAppRule rule = draftRules.computeIfAbsent(
                    app.packageName, k -> prefs.buildDefaultAfterHoursRule());

            LinearLayout card = new LinearLayout(dialogContext());
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_dialog_input);
            int pad = Math.round(10 * getResources().getDisplayMetrics().density);
            card.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = Math.round(8 * getResources().getDisplayMetrics().density);
            card.setLayoutParams(cardLp);

            TextView tvTitle = new TextView(dialogContext());
            tvTitle.setText(app.appName);
            tvTitle.setTextColor(getColor(R.color.text_primary));
            tvTitle.setTextSize(14f);
            tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            card.addView(tvTitle);

            card.addView(buildAfterHoursTypeRow(app.appName, false, rule, cbGlobalSilent, rowSyncCallbacks));
            card.addView(buildAfterHoursTypeRow(app.appName, true, rule, cbGlobalSilent, rowSyncCallbacks));
            llApps.addView(card);
        }

        cbGlobalSilent.setOnClickListener(view -> {
            int nextBehavior = cbGlobalSilent.isChecked()
                    ? PrefsManager.AH_BEHAVIOR_DND_SILENT
                    : PrefsManager.AH_BEHAVIOR_HIDE_VAULT;
            for (PrefsManager.AfterHoursAppRule rule : draftRules.values()) {
                if (rule == null) continue;
                if (rule.getEffectiveBehavior(false) != PrefsManager.AH_BEHAVIOR_NORMAL) {
                    rule.setEffectiveBehavior(false, nextBehavior);
                }
                if (rule.getEffectiveBehavior(true) != PrefsManager.AH_BEHAVIOR_NORMAL) {
                    rule.setEffectiveBehavior(true, nextBehavior);
                }
            }
            for (Runnable cb : rowSyncCallbacks) {
                cb.run();
            }
        });

        newAlertDialogBuilder()
                .setTitle(R.string.dlg_after_hours_title)
                .setView(v)
                .setPositiveButton(R.string.btn_save, (d, w) -> {
                    prefs.setAfterHoursStart(startHm[0], startHm[1]);
                    prefs.setAfterHoursEnd(endHm[0], endHm[1]);
                    prefs.setAfterHoursWeekdaysOnly(cbWeekdays.isChecked());
                    prefs.setAfterHoursDeliverSilentDefault(cbGlobalSilent.isChecked());
                    prefs.setAfterHoursAppRules(draftRules);

                    ScheduleAndTimerReceiver.evaluateNowAndReschedule(this, prefs);
                    PersistentRepeatForegroundService.stopSessionsSilencedByDnd(this);
                    WearDataLayerManager.syncStateAsync(this);
                    refreshUi();
                    Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private LinearLayout buildAfterHoursTypeRow(
            String appName,
            boolean isGroup,
            PrefsManager.AfterHoursAppRule rule,
            CheckBox cbGlobalSilent,
            List<Runnable> rowSyncCallbacks
    ) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout container = new LinearLayout(dialogContext());
        container.setOrientation(LinearLayout.VERTICAL);
        int topPad = Math.round(6 * d);
        container.setPadding(0, topPad, 0, Math.round(2 * d));

        LinearLayout row = new LinearLayout(dialogContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);

        TextView tvType = new TextView(dialogContext());
        tvType.setText(isGroup ? R.string.ah_type_group : R.string.ah_type_direct);
        tvType.setTextColor(getColor(R.color.text_primary));
        tvType.setTextSize(13f);
        tvType.setTypeface(null, android.graphics.Typeface.BOLD);
        tvType.setMinWidth(Math.round(52 * d));

        Spinner spApply = new Spinner(dialogContext());
        spApply.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bindSpinner(spApply, new String[]{
                getString(R.string.ah_apply_after_hours),
                getString(R.string.ah_apply_normal)
        });

        Button btnSched = new com.google.android.material.button.MaterialButton(
                dialogContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        btnSched.setAllCaps(false);
        btnSched.setTextSize(11f);
        btnSched.setTextColor(getColor(R.color.dialog_accent));

        CheckBox cbSilent = new CheckBox(dialogContext());
        cbSilent.setText(R.string.dlg_ah_deliver_silent_cb);
        cbSilent.setTextColor(getColor(R.color.text_primary));
        cbSilent.setTextSize(12f);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cbLp.setMarginStart(Math.round(8 * d));
        cbSilent.setLayoutParams(cbLp);

        final boolean[] isSyncing = new boolean[]{false};
        Runnable refreshRow = () -> {
            isSyncing[0] = true;
            int behavior = rule.getEffectiveBehavior(isGroup);
            boolean active = behavior != PrefsManager.AH_BEHAVIOR_NORMAL;
            spApply.setSelection(active ? 0 : 1);
            cbSilent.setChecked(active
                    ? (behavior == PrefsManager.AH_BEHAVIOR_DND_SILENT)
                    : cbGlobalSilent.isChecked());
            cbSilent.setEnabled(active);
            cbSilent.setAlpha(active ? 1.0f : 0.45f);
            btnSched.setText(formatAfterHoursScheduleLabel(rule, isGroup));
            btnSched.setEnabled(active);
            btnSched.setAlpha(active ? 1.0f : 0.45f);
            isSyncing[0] = false;
        };
        refreshRow.run();
        if (rowSyncCallbacks != null) {
            rowSyncCallbacks.add(refreshRow);
        }

        spApply.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (isSyncing[0]) return;
                if (pos == 1) {
                    rule.setEffectiveBehavior(isGroup, PrefsManager.AH_BEHAVIOR_NORMAL);
                } else {
                    rule.setEffectiveBehavior(isGroup, cbSilent.isChecked()
                            ? PrefsManager.AH_BEHAVIOR_DND_SILENT
                            : PrefsManager.AH_BEHAVIOR_HIDE_VAULT);
                }
                refreshRow.run();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        cbSilent.setOnClickListener(view -> {
            if (isSyncing[0]) return;
            if (rule.getEffectiveBehavior(isGroup) != PrefsManager.AH_BEHAVIOR_NORMAL) {
                rule.setEffectiveBehavior(isGroup, cbSilent.isChecked()
                        ? PrefsManager.AH_BEHAVIOR_DND_SILENT
                        : PrefsManager.AH_BEHAVIOR_HIDE_VAULT);
                refreshRow.run();
            }
        });

        btnSched.setOnClickListener(view -> showAfterHoursSchedulePicker(
                appName, isGroup, rule, false, refreshRow));

        row.addView(tvType);
        row.addView(spApply);
        row.addView(btnSched);
        container.addView(row);
        container.addView(cbSilent);
        return container;
    }

    private String formatAfterHoursScheduleLabel(PrefsManager.AfterHoursAppRule rule, boolean isGroup) {
        boolean custom = isGroup ? rule.groupCustomSchedule : rule.directCustomSchedule;
        if (!custom) {
            return getString(R.string.ah_sched_global);
        }
        int sH = isGroup ? rule.groupStartHour : rule.directStartHour;
        int sM = isGroup ? rule.groupStartMin : rule.directStartMin;
        int eH = isGroup ? rule.groupEndHour : rule.directEndHour;
        int eM = isGroup ? rule.groupEndMin : rule.directEndMin;
        return String.format(Locale.US, "%02d:%02d–%02d:%02d", sH, sM, eH, eM);
    }

    private String formatAfterHoursButtonDetail(PrefsManager.AfterHoursAppRule rule, boolean isGroup) {
        int behavior = rule.getEffectiveBehavior(isGroup);
        String modeTag = getString(behavior == PrefsManager.AH_BEHAVIOR_DND_SILENT
                ? R.string.ah_mode_short_silent
                : R.string.ah_mode_short_vault);
        return modeTag + " • " + formatAfterHoursScheduleLabel(rule, isGroup);
    }

    private void showAfterHoursSchedulePicker(
            String appName,
            boolean isGroup,
            PrefsManager.AfterHoursAppRule rule,
            boolean showMuteToggle,
            Runnable onUpdated
    ) {
        LinearLayout container = new LinearLayout(dialogContext());
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad, pad, pad);

        Spinner spAhApply = null;
        CheckBox cbAhSilent = null;
        if (showMuteToggle) {
            spAhApply = new Spinner(dialogContext());
            bindSpinner(spAhApply, new String[]{
                    getString(R.string.ah_apply_after_hours),
                    getString(R.string.ah_apply_normal)
            });
            cbAhSilent = new CheckBox(dialogContext());
            cbAhSilent.setText(R.string.dlg_ah_deliver_silent_cb);
            cbAhSilent.setTextColor(getColor(R.color.text_primary));
            cbAhSilent.setTextSize(13f);

            int curBehavior = rule.getEffectiveBehavior(isGroup);
            boolean active = curBehavior != PrefsManager.AH_BEHAVIOR_NORMAL;
            spAhApply.setSelection(active ? 0 : 1);
            cbAhSilent.setChecked(active
                    ? (curBehavior == PrefsManager.AH_BEHAVIOR_DND_SILENT)
                    : prefs.isAfterHoursDeliverSilentDefault());
            cbAhSilent.setEnabled(active);
            cbAhSilent.setAlpha(active ? 1.0f : 0.45f);

            final CheckBox cbRef = cbAhSilent;
            spAhApply.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                    boolean en = pos == 0;
                    cbRef.setEnabled(en);
                    cbRef.setAlpha(en ? 1.0f : 0.45f);
                }

                @Override
                public void onNothingSelected(android.widget.AdapterView<?> parent) {
                }
            });

            container.addView(spAhApply);
            container.addView(cbAhSilent);
        }

        View schedView = LayoutInflater.from(dialogContext()).inflate(R.layout.include_silent_watch_schedule, container, false);
        ((TextView) schedView.findViewById(R.id.tv_silent_section_title)).setText(R.string.ah_mode_label);
        Spinner spMode = schedView.findViewById(R.id.sp_dlg_silent_mode);
        View schedBox = schedView.findViewById(R.id.ll_dlg_silent_schedule);
        Button btnStart = schedView.findViewById(R.id.btn_dlg_silent_start);
        Button btnEnd = schedView.findViewById(R.id.btn_dlg_silent_end);

        int[] dayConstants = new int[]{
                java.util.Calendar.MONDAY, java.util.Calendar.TUESDAY, java.util.Calendar.WEDNESDAY,
                java.util.Calendar.THURSDAY, java.util.Calendar.FRIDAY, java.util.Calendar.SATURDAY,
                java.util.Calendar.SUNDAY
        };
        CheckBox[] dayBoxes = new CheckBox[]{
                schedView.findViewById(R.id.cb_day_mon),
                schedView.findViewById(R.id.cb_day_tue),
                schedView.findViewById(R.id.cb_day_wed),
                schedView.findViewById(R.id.cb_day_thu),
                schedView.findViewById(R.id.cb_day_fri),
                schedView.findViewById(R.id.cb_day_sat),
                schedView.findViewById(R.id.cb_day_sun)
        };
        int initMask = isGroup ? rule.groupDaysMask : rule.directDaysMask;
        if (initMask == 0) initMask = ScheduleAndTimerReceiver.DAYS_WEEKDAYS;
        for (int i = 0; i < dayBoxes.length; i++) {
            int bit = 1 << (dayConstants[i] - 1);
            dayBoxes[i].setChecked((initMask & bit) != 0);
        }

        final int[] startHm = new int[]{
                isGroup ? rule.groupStartHour : rule.directStartHour,
                isGroup ? rule.groupStartMin : rule.directStartMin
        };
        final int[] endHm = new int[]{
                isGroup ? rule.groupEndHour : rule.directEndHour,
                isGroup ? rule.groupEndMin : rule.directEndMin
        };
        Runnable refreshTimes = () -> {
            btnStart.setText(getString(R.string.dlg_ah_start_btn_fmt,
                    String.format(Locale.US, "%02d:%02d", startHm[0], startHm[1])));
            btnEnd.setText(getString(R.string.dlg_ah_end_btn_fmt,
                    String.format(Locale.US, "%02d:%02d", endHm[0], endHm[1])));
        };
        refreshTimes.run();

        btnStart.setOnClickListener(view -> showTimePicker(startHm[0], startHm[1], (picker, h, m) -> {
            startHm[0] = h;
            startHm[1] = m;
            refreshTimes.run();
        }));
        btnEnd.setOnClickListener(view -> showTimePicker(endHm[0], endHm[1], (picker, h, m) -> {
            endHm[0] = h;
            endHm[1] = m;
            refreshTimes.run();
        }));

        bindSpinner(spMode, new String[]{
                getString(R.string.ah_sched_global),
                getString(R.string.ah_sched_custom)
        });
        boolean isCustomInit = isGroup ? rule.groupCustomSchedule : rule.directCustomSchedule;
        spMode.setSelection(isCustomInit ? 1 : 0);
        schedBox.setVisibility(isCustomInit ? View.VISIBLE : View.GONE);
        spMode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                schedBox.setVisibility(pos == 1 ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        container.addView(schedView);

        String typeLabel = getString(isGroup ? R.string.ah_type_group : R.string.ah_type_direct);
        final Spinner spAhApplyFinal = spAhApply;
        final CheckBox cbAhSilentFinal = cbAhSilent;
        newAlertDialogBuilder()
                .setTitle(getString(R.string.ah_sched_picker_title_fmt, appName, typeLabel))
                .setView(container)
                .setPositiveButton(R.string.btn_ok, (d, w) -> {
                    if (spAhApplyFinal != null && cbAhSilentFinal != null) {
                        if (spAhApplyFinal.getSelectedItemPosition() == 1) {
                            rule.setEffectiveBehavior(isGroup, PrefsManager.AH_BEHAVIOR_NORMAL);
                        } else {
                            rule.setEffectiveBehavior(isGroup, cbAhSilentFinal.isChecked()
                                    ? PrefsManager.AH_BEHAVIOR_DND_SILENT
                                    : PrefsManager.AH_BEHAVIOR_HIDE_VAULT);
                        }
                    }
                    boolean custom = spMode.getSelectedItemPosition() == 1;
                    int mask = 0;
                    for (int i = 0; i < dayBoxes.length; i++) {
                        if (dayBoxes[i].isChecked()) {
                            mask |= (1 << (dayConstants[i] - 1));
                        }
                    }
                    if (isGroup) {
                        rule.groupCustomSchedule = custom;
                        rule.groupStartHour = startHm[0];
                        rule.groupStartMin = startHm[1];
                        rule.groupEndHour = endHm[0];
                        rule.groupEndMin = endHm[1];
                        rule.groupDaysMask = mask;
                    } else {
                        rule.directCustomSchedule = custom;
                        rule.directStartHour = startHm[0];
                        rule.directStartMin = startHm[1];
                        rule.directEndHour = endHm[0];
                        rule.directEndMin = endHm[1];
                        rule.directDaysMask = mask;
                    }
                    if (onUpdated != null) onUpdated.run();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private static class SilentWatchUiHelper {
        Spinner spMode;
        int startHour;
        int startMin;
        int endHour;
        int endMin;
        CheckBox[] dayBoxes;
        int[] dayConstants;

        int getSelectedMode() {
            return Math.max(0, spMode.getSelectedItemPosition());
        }

        int readDaysMask() {
            int mask = 0;
            for (int i = 0; i < dayBoxes.length; i++) {
                if (dayBoxes[i].isChecked()) {
                    mask |= (1 << (dayConstants[i] - 1));
                }
            }
            return mask;
        }
    }

    private SilentWatchUiHelper bindSilentWatchUi(
            View root,
            boolean isSenderRule,
            int mode,
            int startH, int startM,
            int endH, int endM,
            int daysMask
    ) {
        SilentWatchUiHelper helper = new SilentWatchUiHelper();
        helper.spMode = root.findViewById(R.id.sp_dlg_silent_mode);
        helper.startHour = startH;
        helper.startMin = startM;
        helper.endHour = endH;
        helper.endMin = endM;

        View schedBox = root.findViewById(R.id.ll_dlg_silent_schedule);
        Button btnStart = root.findViewById(R.id.btn_dlg_silent_start);
        Button btnEnd = root.findViewById(R.id.btn_dlg_silent_end);

        helper.dayConstants = new int[]{
                java.util.Calendar.MONDAY, java.util.Calendar.TUESDAY, java.util.Calendar.WEDNESDAY,
                java.util.Calendar.THURSDAY, java.util.Calendar.FRIDAY, java.util.Calendar.SATURDAY,
                java.util.Calendar.SUNDAY
        };
        helper.dayBoxes = new CheckBox[]{
                root.findViewById(R.id.cb_day_mon),
                root.findViewById(R.id.cb_day_tue),
                root.findViewById(R.id.cb_day_wed),
                root.findViewById(R.id.cb_day_thu),
                root.findViewById(R.id.cb_day_fri),
                root.findViewById(R.id.cb_day_sat),
                root.findViewById(R.id.cb_day_sun)
        };
        int effMask = daysMask == 0 ? ScheduleAndTimerReceiver.DAYS_ALL : daysMask;
        for (int i = 0; i < helper.dayBoxes.length; i++) {
            int bit = 1 << (helper.dayConstants[i] - 1);
            helper.dayBoxes[i].setChecked((effMask & bit) != 0);
        }

        Runnable refreshTimes = () -> {
            btnStart.setText(getString(R.string.dlg_ah_start_btn_fmt,
                    String.format(Locale.US, "%02d:%02d", helper.startHour, helper.startMin)));
            btnEnd.setText(getString(R.string.dlg_ah_end_btn_fmt,
                    String.format(Locale.US, "%02d:%02d", helper.endHour, helper.endMin)));
        };
        refreshTimes.run();

        btnStart.setOnClickListener(v -> showTimePicker(helper.startHour, helper.startMin, (picker, h, m) -> {
            helper.startHour = h;
            helper.startMin = m;
            refreshTimes.run();
        }));

        btnEnd.setOnClickListener(v -> showTimePicker(helper.endHour, helper.endMin, (picker, h, m) -> {
            helper.endHour = h;
            helper.endMin = m;
            refreshTimes.run();
        }));

        String[] opts = isSenderRule
                ? new String[]{
                        getString(R.string.silent_mode_follow_app),
                        getString(R.string.silent_mode_all_day),
                        getString(R.string.silent_mode_schedule),
                        getString(R.string.silent_mode_never_override)
                }
                : new String[]{
                        getString(R.string.silent_mode_off),
                        getString(R.string.silent_mode_all_day),
                        getString(R.string.silent_mode_schedule),
                        getString(R.string.silent_mode_always_alert)
                };
        bindSpinner(helper.spMode, opts);
        int safeMode = Math.min(opts.length - 1, Math.max(0, mode));
        helper.spMode.setSelection(safeMode);
        schedBox.setVisibility(safeMode == 2 ? View.VISIBLE : View.GONE);
        helper.spMode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                schedBox.setVisibility(pos == 2 ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        return helper;
    }

    private void showEditAppRuleDialog(AppRuleEntity rule) {
        View v = LayoutInflater.from(dialogContext()).inflate(R.layout.dialog_edit_app_rule, null);
        SwitchMaterial swDirectEnabled = v.findViewById(R.id.sw_dlg_direct_enabled);
        SwitchMaterial swDirectRepeat = v.findViewById(R.id.sw_dlg_direct_repeat);
        EditText etDirectRepeatSec = v.findViewById(R.id.et_dlg_direct_repeat_sec);
        EditText etDirectCooldownSec = v.findViewById(R.id.et_dlg_direct_cooldown_sec);

        SwitchMaterial swGroupEnabled = v.findViewById(R.id.sw_dlg_group_enabled);
        SwitchMaterial swGroupRepeat = v.findViewById(R.id.sw_dlg_group_repeat);
        EditText etGroupRepeatSec = v.findViewById(R.id.et_dlg_group_repeat_sec);
        EditText etGroupCooldownSec = v.findViewById(R.id.et_dlg_group_cooldown_sec);

        Spinner spSoundMode = v.findViewById(R.id.sp_dlg_phone_sound);
        HapticPickerHelper hapticUi = bindHapticPicker(
                v.findViewById(R.id.inc_app_haptic),
                false,
                rule.hapticPattern,
                rule.customHapticPattern
        );
        SwitchMaterial swAppSilentVips = v.findViewById(R.id.sw_dlg_app_silent_allow_vips);
        SwitchMaterial swAppSilentUrgent = v.findViewById(R.id.sw_dlg_app_silent_allow_urgent);
        EditText etAppSilentAllowed = v.findViewById(R.id.et_dlg_app_silent_allowed_senders);

        View silentDirectRoot = v.findViewById(R.id.inc_silent_direct);
        ((TextView) silentDirectRoot.findViewById(R.id.tv_silent_section_title)).setText(R.string.dlg_silent_direct_title);
        SilentWatchUiHelper silentDirectUi = bindSilentWatchUi(
                silentDirectRoot, false,
                rule.silentWatchMode,
                rule.silentStartHour, rule.silentStartMin,
                rule.silentEndHour, rule.silentEndMin,
                rule.silentDaysMask
        );

        View silentGroupRoot = v.findViewById(R.id.inc_silent_group);
        ((TextView) silentGroupRoot.findViewById(R.id.tv_silent_section_title)).setText(R.string.dlg_silent_group_title);
        SilentWatchUiHelper silentGroupUi = bindSilentWatchUi(
                silentGroupRoot, false,
                rule.groupSilentWatchMode,
                rule.groupSilentStartHour, rule.groupSilentStartMin,
                rule.groupSilentEndHour, rule.groupSilentEndMin,
                rule.groupSilentDaysMask
        );

        swDirectEnabled.setChecked(rule.directEnabled);
        swDirectRepeat.setChecked(rule.directRepeatEnabled);
        etDirectRepeatSec.setText(String.valueOf(rule.directRepeatIntervalSec));
        etDirectCooldownSec.setText(String.valueOf(rule.directCooldownSec));

        swGroupEnabled.setChecked(rule.groupEnabled);
        swGroupRepeat.setChecked(rule.groupRepeatEnabled);
        etGroupRepeatSec.setText(String.valueOf(rule.groupRepeatIntervalSec));
        etGroupCooldownSec.setText(String.valueOf(rule.groupCooldownSec));

        bindSpinner(spSoundMode, new String[]{
                getString(R.string.sound_mode_watch_only),
                getString(R.string.sound_mode_watch_and_phone),
                getString(R.string.sound_mode_loud_alarm)
        });
        spSoundMode.setSelection(Math.min(2, Math.max(0, rule.phoneSoundMode)));

        swAppSilentVips.setChecked(rule.silentAllowVips);
        swAppSilentUrgent.setChecked(rule.silentAllowUrgent);
        etAppSilentAllowed.setText(rule.silentAllowedSenders != null ? rule.silentAllowedSenders : "");

        java.util.function.Consumer<AppRuleEntity> applyDialogFields = target -> {
            target.directEnabled = swDirectEnabled.isChecked();
            target.directRepeatEnabled = swDirectRepeat.isChecked();
            target.directRepeatIntervalSec = parsePositiveInt(etDirectRepeatSec.getText().toString(), 12);
            target.directCooldownSec = parseNonNegInt(etDirectCooldownSec.getText().toString(), 0);

            target.groupEnabled = swGroupEnabled.isChecked();
            target.groupRepeatEnabled = swGroupRepeat.isChecked();
            target.groupRepeatIntervalSec = parsePositiveInt(etGroupRepeatSec.getText().toString(), 20);
            target.groupCooldownSec = parseNonNegInt(etGroupCooldownSec.getText().toString(), 0);

            target.phoneSoundMode = spSoundMode.getSelectedItemPosition();
            target.hapticPattern = hapticUi.getSelectedPatternCode();
            target.customHapticPattern = hapticUi.getSelectedCustomPattern();
            target.silentAllowVips = swAppSilentVips.isChecked();
            target.silentAllowUrgent = swAppSilentUrgent.isChecked();
            target.silentAllowedSenders = etAppSilentAllowed.getText().toString().trim();
            target.silentWatchMode = silentDirectUi.getSelectedMode();
            target.silentStartHour = silentDirectUi.startHour;
            target.silentStartMin = silentDirectUi.startMin;
            target.silentEndHour = silentDirectUi.endHour;
            target.silentEndMin = silentDirectUi.endMin;
            target.silentDaysMask = silentDirectUi.readDaysMask();

            target.groupSilentWatchMode = silentGroupUi.getSelectedMode();
            target.groupSilentStartHour = silentGroupUi.startHour;
            target.groupSilentStartMin = silentGroupUi.startMin;
            target.groupSilentEndHour = silentGroupUi.endHour;
            target.groupSilentEndMin = silentGroupUi.endMin;
            target.groupSilentDaysMask = silentGroupUi.readDaysMask();
        };

        PrefsManager.AfterHoursAppRule ahDraft = prefs.getAfterHoursRuleForPackage(rule.packageName);
        Button btnAhDirect = v.findViewById(R.id.btn_dlg_ah_direct);
        Button btnAhGroup = v.findViewById(R.id.btn_dlg_ah_group);
        CheckBox cbAhDirectSilent = v.findViewById(R.id.cb_dlg_ah_direct_silent);
        CheckBox cbAhGroupSilent = v.findViewById(R.id.cb_dlg_ah_group_silent);
        Runnable refreshAhButtons = () -> {
            int directBehavior = ahDraft.getEffectiveBehavior(false);
            boolean directActive = directBehavior != PrefsManager.AH_BEHAVIOR_NORMAL;
            btnAhDirect.setText(directActive
                    ? getString(R.string.btn_dlg_ah_direct_fmt, formatAfterHoursButtonDetail(ahDraft, false))
                    : getString(R.string.btn_dlg_ah_direct_off));
            cbAhDirectSilent.setChecked(directActive
                    ? (directBehavior == PrefsManager.AH_BEHAVIOR_DND_SILENT)
                    : prefs.isAfterHoursDeliverSilentDefault());
            cbAhDirectSilent.setEnabled(directActive);
            cbAhDirectSilent.setAlpha(directActive ? 1.0f : 0.45f);

            int groupBehavior = ahDraft.getEffectiveBehavior(true);
            boolean groupActive = groupBehavior != PrefsManager.AH_BEHAVIOR_NORMAL;
            btnAhGroup.setText(groupActive
                    ? getString(R.string.btn_dlg_ah_group_fmt, formatAfterHoursButtonDetail(ahDraft, true))
                    : getString(R.string.btn_dlg_ah_group_off));
            cbAhGroupSilent.setChecked(groupActive
                    ? (groupBehavior == PrefsManager.AH_BEHAVIOR_DND_SILENT)
                    : prefs.isAfterHoursDeliverSilentDefault());
            cbAhGroupSilent.setEnabled(groupActive);
            cbAhGroupSilent.setAlpha(groupActive ? 1.0f : 0.45f);
        };
        refreshAhButtons.run();
        cbAhDirectSilent.setOnClickListener(view -> {
            if (ahDraft.getEffectiveBehavior(false) != PrefsManager.AH_BEHAVIOR_NORMAL) {
                ahDraft.setEffectiveBehavior(false, cbAhDirectSilent.isChecked()
                        ? PrefsManager.AH_BEHAVIOR_DND_SILENT
                        : PrefsManager.AH_BEHAVIOR_HIDE_VAULT);
                refreshAhButtons.run();
            }
        });
        cbAhGroupSilent.setOnClickListener(view -> {
            if (ahDraft.getEffectiveBehavior(true) != PrefsManager.AH_BEHAVIOR_NORMAL) {
                ahDraft.setEffectiveBehavior(true, cbAhGroupSilent.isChecked()
                        ? PrefsManager.AH_BEHAVIOR_DND_SILENT
                        : PrefsManager.AH_BEHAVIOR_HIDE_VAULT);
                refreshAhButtons.run();
            }
        });
        btnAhDirect.setOnClickListener(view ->
                showAfterHoursSchedulePicker(rule.appName, false, ahDraft, true, refreshAhButtons));
        btnAhGroup.setOnClickListener(view ->
                showAfterHoursSchedulePicker(rule.appName, true, ahDraft, true, refreshAhButtons));

        View.OnClickListener runDialogTest = btnView -> {
            boolean isGroupTest = btnView.getId() == R.id.btn_dlg_test_group;
            AppRuleEntity snapshot = new AppRuleEntity();
            snapshot.packageName = rule.packageName;
            snapshot.appName = rule.appName;
            snapshot.enabled = rule.enabled;
            applyDialogFields.accept(snapshot);
            ProfileController.triggerTestAppMessage(this, snapshot, isGroupTest, ahDraft, statusMsg ->
                    runOnUiThread(() -> {
                        Toast.makeText(this, statusMsg, Toast.LENGTH_LONG).show();
                        refreshUi();
                    }));
        };
        v.findViewById(R.id.btn_dlg_test_direct).setOnClickListener(runDialogTest);
        v.findViewById(R.id.btn_dlg_test_group).setOnClickListener(runDialogTest);

        newAlertDialogBuilder()
                .setTitle(rule.appName)
                .setView(v)
                .setPositiveButton(R.string.btn_save, (d, w) -> {
                    applyDialogFields.accept(rule);
                    prefs.setAfterHoursRuleForPackage(rule.packageName, ahDraft);
                    PersistentRepeatForegroundService.stopSessionsSilencedByDnd(this);

                    db.executor().execute(() -> {
                        db.appRuleDao().upsert(rule);
                        WearDataLayerManager.syncStateBlocking(this);
                        runOnUiThread(() -> {
                            loadAppRulesAsync();
                            updateAfterHoursSummaryLabel();
                        });
                    });
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private static class HapticOption {
        final int patternCode;
        final String savedPresetId;
        final String savedPatternMs;
        final String label;

        HapticOption(int patternCode, String savedPresetId, String savedPatternMs, String label) {
            this.patternCode = patternCode;
            this.savedPresetId = savedPresetId;
            this.savedPatternMs = savedPatternMs;
            this.label = label;
        }
    }

    private static class HapticPickerHelper {
        Spinner spHaptic;
        View llCustom;
        EditText etCustom;
        Button btnRecordPad;
        Button btnDeletePreset;
        Button btnTest;
        final List<HapticOption> options = new ArrayList<>();

        HapticOption currentOption() {
            int pos = spHaptic.getSelectedItemPosition();
            if (pos >= 0 && pos < options.size()) {
                return options.get(pos);
            }
            return null;
        }

        int getSelectedPatternCode() {
            HapticOption opt = currentOption();
            return opt != null ? opt.patternCode : 0;
        }

        String getSelectedCustomPattern() {
            HapticOption opt = currentOption();
            if (opt != null && opt.patternCode == 4) {
                return etCustom.getText().toString().trim();
            }
            return "";
        }
    }

    private HapticPickerHelper bindHapticPicker(
            View root,
            boolean includeFollowApp,
            int initPattern,
            String initCustomMs
    ) {
        HapticPickerHelper helper = new HapticPickerHelper();
        helper.spHaptic = root.findViewById(R.id.sp_dlg_haptic_pattern);
        helper.llCustom = root.findViewById(R.id.ll_dlg_custom_haptic);
        helper.etCustom = root.findViewById(R.id.et_dlg_custom_haptic);
        helper.btnRecordPad = root.findViewById(R.id.btn_haptic_record_pad);
        helper.btnDeletePreset = root.findViewById(R.id.btn_haptic_delete_preset);
        helper.btnTest = root.findViewById(R.id.btn_dlg_test_haptic);

        final boolean[] isBinding = new boolean[]{false};
        java.util.function.Consumer<HapticOption> applyOptionUi = opt -> {
            boolean isCustom = opt != null && opt.patternCode == 4;
            helper.llCustom.setVisibility(isCustom ? View.VISIBLE : View.GONE);
            if (opt != null && opt.savedPresetId != null) {
                helper.etCustom.setText(opt.savedPatternMs);
                helper.btnDeletePreset.setVisibility(View.VISIBLE);
            } else {
                helper.btnDeletePreset.setVisibility(View.GONE);
            }
            boolean canTest = opt != null && opt.patternCode >= 0;
            helper.btnTest.setVisibility(canTest ? View.VISIBLE : View.GONE);
        };

        Runnable[] rebuildRef = new Runnable[1];
        final int[] targetCode = new int[]{initPattern};
        final String[] targetCustom = new String[]{initCustomMs != null ? initCustomMs.trim() : ""};
        final String[] targetPresetId = new String[]{null};

        rebuildRef[0] = () -> {
            isBinding[0] = true;
            helper.options.clear();
            if (includeFollowApp) {
                helper.options.add(new HapticOption(-1, null, null, getString(R.string.haptic_follow_app)));
            }
            helper.options.add(new HapticOption(0, null, null, getString(R.string.haptic_teams_double)));
            helper.options.add(new HapticOption(1, null, null, getString(R.string.haptic_wa_long_short)));
            helper.options.add(new HapticOption(2, null, null, getString(R.string.haptic_group_short)));
            helper.options.add(new HapticOption(3, null, null, getString(R.string.haptic_urgent_wake)));

            for (PrefsManager.CustomVibrationPreset p : prefs.getCustomVibrationPresets()) {
                if (p == null || TextUtils.isEmpty(p.name) || TextUtils.isEmpty(p.patternMs)) continue;
                helper.options.add(new HapticOption(
                        4, p.id, p.patternMs,
                        getString(R.string.haptic_saved_prefix_fmt, p.name, p.patternMs)
                ));
            }
            helper.options.add(new HapticOption(4, null, null, getString(R.string.haptic_custom)));

            String[] labels = new String[helper.options.size()];
            for (int i = 0; i < helper.options.size(); i++) {
                labels[i] = helper.options.get(i).label;
            }
            bindSpinner(helper.spHaptic, labels);

            int selIdx = 0;
            if (targetPresetId[0] != null) {
                for (int i = 0; i < helper.options.size(); i++) {
                    if (targetPresetId[0].equals(helper.options.get(i).savedPresetId)) {
                        selIdx = i;
                        break;
                    }
                }
            } else if (targetCode[0] == 4) {
                boolean matchedSaved = false;
                if (!targetCustom[0].isEmpty()) {
                    for (int i = 0; i < helper.options.size(); i++) {
                        HapticOption o = helper.options.get(i);
                        if (o.savedPresetId != null && targetCustom[0].equals(o.savedPatternMs.trim())) {
                            selIdx = i;
                            matchedSaved = true;
                            break;
                        }
                    }
                }
                if (!matchedSaved) {
                    selIdx = helper.options.size() - 1;
                    helper.etCustom.setText(targetCustom[0]);
                }
            } else {
                for (int i = 0; i < helper.options.size(); i++) {
                    if (helper.options.get(i).patternCode == targetCode[0] && helper.options.get(i).savedPresetId == null) {
                        selIdx = i;
                        break;
                    }
                }
            }
            helper.spHaptic.setSelection(selIdx);
            applyOptionUi.accept(helper.options.get(selIdx));
            isBinding[0] = false;
        };
        rebuildRef[0].run();

        helper.spHaptic.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (isBinding[0]) return;
                HapticOption opt = helper.currentOption();
                applyOptionUi.accept(opt);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        root.findViewById(R.id.btn_haptic_add_short).setOnClickListener(v -> appendCustomHapticStep(helper.etCustom, 140, false));
        root.findViewById(R.id.btn_haptic_add_long).setOnClickListener(v -> appendCustomHapticStep(helper.etCustom, 360, false));
        root.findViewById(R.id.btn_haptic_add_pause).setOnClickListener(v -> appendCustomHapticStep(helper.etCustom, 200, true));
        root.findViewById(R.id.btn_haptic_clear).setOnClickListener(v -> helper.etCustom.setText(""));

        setupHoldToRecordPad(helper.btnRecordPad, helper.etCustom);

        root.findViewById(R.id.btn_haptic_save_preset).setOnClickListener(v -> {
            String pat = helper.etCustom.getText().toString().trim();
            if (pat.isEmpty()) {
                Toast.makeText(this, R.string.toast_haptic_need_pattern, Toast.LENGTH_SHORT).show();
                return;
            }
            Context ctx = dialogContext();
            int pad = Math.round(16 * getResources().getDisplayMetrics().density);
            int innerPad = Math.round(10 * getResources().getDisplayMetrics().density);
            android.widget.FrameLayout box = new android.widget.FrameLayout(ctx);
            box.setPadding(pad, innerPad, pad, 0);
            EditText etPresetName = new EditText(ctx);
            etPresetName.setHint(R.string.hint_save_haptic_name);
            etPresetName.setBackgroundResource(R.drawable.bg_dialog_input);
            etPresetName.setPadding(innerPad, innerPad, innerPad, innerPad);
            etPresetName.setTextColor(getColor(R.color.text_primary));
            etPresetName.setHintTextColor(getColor(R.color.text_secondary));
            HapticOption cur = helper.currentOption();
            if (cur != null && cur.savedPresetId != null) {
                for (PrefsManager.CustomVibrationPreset p : prefs.getCustomVibrationPresets()) {
                    if (cur.savedPresetId.equals(p.id)) {
                        etPresetName.setText(p.name);
                        break;
                    }
                }
            }
            box.addView(etPresetName);
            newAlertDialogBuilder()
                    .setTitle(R.string.dlg_save_haptic_title)
                    .setView(box)
                    .setPositiveButton(R.string.btn_save, (d, w) -> {
                        String name = etPresetName.getText().toString().trim();
                        if (name.isEmpty()) return;
                        PrefsManager.CustomVibrationPreset saved = prefs.saveCustomVibrationPreset(name, pat);
                        if (saved != null) {
                            targetCode[0] = 4;
                            targetCustom[0] = saved.patternMs;
                            targetPresetId[0] = saved.id;
                            rebuildRef[0].run();
                            Toast.makeText(this, R.string.toast_haptic_saved, Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show();
        });

        helper.btnDeletePreset.setOnClickListener(v -> {
            HapticOption cur = helper.currentOption();
            if (cur == null || cur.savedPresetId == null) return;
            prefs.deleteCustomVibrationPreset(cur.savedPresetId);
            targetCode[0] = 4;
            targetCustom[0] = helper.etCustom.getText().toString().trim();
            targetPresetId[0] = null;
            rebuildRef[0].run();
            Toast.makeText(this, R.string.toast_haptic_deleted, Toast.LENGTH_SHORT).show();
        });

        helper.btnTest.setOnClickListener(v -> {
            int pat = helper.getSelectedPatternCode();
            if (pat < 0) return;
            String custom = helper.getSelectedCustomPattern();
            WearDataLayerManager.sendHapticTestAsync(this, pat, custom, sent -> runOnUiThread(() ->
                    Toast.makeText(
                            this,
                            sent ? R.string.toast_haptic_test_sent : R.string.toast_haptic_test_no_watch,
                            Toast.LENGTH_SHORT
                    ).show()));
        });

        return helper;
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void setupHoldToRecordPad(Button btnRecordPad, EditText etCustom) {
        final android.os.Vibrator vibrator;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            android.os.VibratorManager vm = (android.os.VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = vm != null ? vm.getDefaultVibrator() : null;
        } else {
            vibrator = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        }
        final long[] pressStartMs = new long[]{0L};
        final long[] lastReleaseMs = new long[]{0L};

        btnRecordPad.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                if (view.getParent() != null) {
                    view.getParent().requestDisallowInterceptTouchEvent(true);
                }
                long now = android.os.SystemClock.elapsedRealtime();
                if (lastReleaseMs[0] > 0L && (now - lastReleaseMs[0]) <= 2500L) {
                    int pauseMs = (int) Math.max(60L, Math.min(2000L, now - lastReleaseMs[0]));
                    appendRecordedTiming(etCustom, pauseMs, true);
                } else {
                    etCustom.setText("");
                }
                pressStartMs[0] = now;
                btnRecordPad.setText(R.string.btn_haptic_record_active);
                if (vibrator != null && vibrator.hasVibrator()) {
                    try {
                        vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                                3000L, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                    } catch (Exception ignored) {
                    }
                }
                return true;
            } else if (action == android.view.MotionEvent.ACTION_UP
                    || action == android.view.MotionEvent.ACTION_CANCEL) {
                if (vibrator != null) {
                    try {
                        vibrator.cancel();
                    } catch (Exception ignored) {
                    }
                }
                long now = android.os.SystemClock.elapsedRealtime();
                if (pressStartMs[0] > 0L) {
                    int holdMs = (int) Math.max(50L, Math.min(2000L, now - pressStartMs[0]));
                    appendRecordedTiming(etCustom, holdMs, false);
                    pressStartMs[0] = 0L;
                    lastReleaseMs[0] = now;
                }
                btnRecordPad.setText(R.string.btn_haptic_record_idle);
                if (view.getParent() != null) {
                    view.getParent().requestDisallowInterceptTouchEvent(false);
                }
                return true;
            }
            return false;
        });
    }

    private void appendRecordedTiming(EditText et, int ms, boolean isPause) {
        String raw = et.getText().toString().trim();
        List<Integer> vals = new ArrayList<>();
        if (!raw.isEmpty()) {
            for (String p : raw.split("[,;\\s]+")) {
                if (p == null || p.trim().isEmpty()) continue;
                try {
                    int v = Integer.parseInt(p.trim());
                    if (v > 0) vals.add(v);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (isPause) {
            if (!vals.isEmpty() && vals.size() % 2 == 1) {
                vals.add(ms);
            }
        } else {
            if (vals.size() % 2 == 1) {
                vals.add(120);
            }
            vals.add(ms);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < vals.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(vals.get(i));
        }
        et.setText(sb.toString());
        et.setSelection(et.getText().length());
    }

    private void appendCustomHapticStep(EditText et, int durationMs, boolean isPause) {
        String raw = et.getText().toString().trim();
        List<Integer> vals = new ArrayList<>();
        if (!raw.isEmpty()) {
            for (String p : raw.split("[,;\\s]+")) {
                if (p == null || p.trim().isEmpty()) continue;
                try {
                    int ms = Integer.parseInt(p.trim());
                    if (ms > 0) vals.add(ms);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (isPause) {
            if (!vals.isEmpty() && vals.size() % 2 == 1) {
                vals.add(durationMs);
            } else if (!vals.isEmpty()) {
                vals.set(vals.size() - 1, durationMs);
            }
        } else {
            if (vals.size() % 2 == 1) {
                vals.add(160);
            }
            vals.add(durationMs);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < vals.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(vals.get(i));
        }
        et.setText(sb.toString());
        et.setSelection(et.getText().length());
    }

    private void showEditSenderRuleDialog(SenderRuleEntity existing) {
        View v = LayoutInflater.from(dialogContext()).inflate(R.layout.dialog_edit_sender_rule, null);
        EditText etName = v.findViewById(R.id.et_dlg_sender_name);
        Spinner spApp = v.findViewById(R.id.sp_dlg_sender_app);
        Spinner spChatType = v.findViewById(R.id.sp_dlg_sender_chat_type);
        Spinner spActionMode = v.findViewById(R.id.sp_dlg_sender_action);
        EditText etRepeatSec = v.findViewById(R.id.et_dlg_sender_repeat_sec);
        EditText etCooldownSec = v.findViewById(R.id.et_dlg_sender_cooldown_sec);
        CheckBox cbVip = v.findViewById(R.id.cb_dlg_sender_vip);
        CheckBox cbPhoneAlarm = v.findViewById(R.id.cb_dlg_sender_alarm);
        CheckBox cbSilentUrgent = v.findViewById(R.id.cb_dlg_sender_silent_urgent);

        String[] appCodes = new String[]{"*", AppDatabase.PKG_TEAMS, AppDatabase.PKG_WHATSAPP, AppDatabase.PKG_WHATSAPP_BUSINESS};
        String[] appLabels = new String[]{
                getString(R.string.scope_all_apps),
                "Microsoft Teams",
                "WhatsApp",
                "WhatsApp Business"
        };
        bindSpinner(spApp, appLabels);

        bindSpinner(spChatType, new String[]{
                getString(R.string.chat_type_both),
                getString(R.string.chat_type_direct),
                getString(R.string.chat_type_group)
        });

        bindSpinner(spActionMode, new String[]{
                getString(R.string.rule_mode_repeat),
                getString(R.string.rule_mode_once),
                getString(R.string.rule_mode_mute)
        });

        SenderRuleEntity target = existing != null ? existing : new SenderRuleEntity();
        etName.setText(target.senderOrChatName);
        for (int i = 0; i < appCodes.length; i++) {
            if (appCodes[i].equals(target.packageFilter)) {
                spApp.setSelection(i);
                break;
            }
        }
        spChatType.setSelection(Math.min(2, Math.max(0, target.chatTypeFilter)));
        spActionMode.setSelection(Math.min(2, Math.max(0, target.actionMode)));
        etRepeatSec.setText(String.valueOf(target.repeatIntervalSec));
        etCooldownSec.setText(String.valueOf(target.cooldownSec));
        cbVip.setChecked(target.isVip);
        cbPhoneAlarm.setChecked(target.phoneAlarmOverride);
        cbSilentUrgent.setChecked(target.silentAllowUrgent);
        HapticPickerHelper senderHapticUi = bindHapticPicker(
                v.findViewById(R.id.inc_sender_haptic),
                true,
                target.hapticPattern,
                target.customHapticPattern
        );
        SilentWatchUiHelper silentUi = bindSilentWatchUi(
                v, true,
                target.silentWatchMode,
                target.silentStartHour, target.silentStartMin,
                target.silentEndHour, target.silentEndMin,
                target.silentDaysMask
        );

        java.util.function.Consumer<SenderRuleEntity> applySenderFields = dest -> {
            dest.senderOrChatName = etName.getText().toString().trim();
            dest.packageFilter = appCodes[spApp.getSelectedItemPosition()];
            dest.chatTypeFilter = spChatType.getSelectedItemPosition();
            dest.actionMode = spActionMode.getSelectedItemPosition();
            dest.repeatIntervalSec = parsePositiveInt(etRepeatSec.getText().toString(), 10);
            dest.cooldownSec = parseNonNegInt(etCooldownSec.getText().toString(), 0);
            dest.isVip = cbVip.isChecked();
            dest.phoneAlarmOverride = cbPhoneAlarm.isChecked();
            dest.hapticPattern = senderHapticUi.getSelectedPatternCode();
            dest.customHapticPattern = senderHapticUi.getSelectedCustomPattern();
            dest.silentAllowUrgent = cbSilentUrgent.isChecked();
            dest.silentWatchMode = silentUi.getSelectedMode();
            dest.silentStartHour = silentUi.startHour;
            dest.silentStartMin = silentUi.startMin;
            dest.silentEndHour = silentUi.endHour;
            dest.silentEndMin = silentUi.endMin;
            dest.silentDaysMask = silentUi.readDaysMask();
        };

        v.findViewById(R.id.btn_dlg_test_sender).setOnClickListener(btnView -> {
            SenderRuleEntity snapshot = new SenderRuleEntity();
            snapshot.id = target.id;
            applySenderFields.accept(snapshot);
            ProfileController.triggerTestSenderRule(this, snapshot, statusMsg ->
                    runOnUiThread(() -> {
                        Toast.makeText(this, statusMsg, Toast.LENGTH_LONG).show();
                        refreshUi();
                    }));
        });

        newAlertDialogBuilder()
                .setTitle(existing == null ? R.string.dlg_new_sender_rule : R.string.dlg_edit_sender_rule)
                .setView(v)
                .setPositiveButton(R.string.btn_save, (d, w) -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) return;
                    applySenderFields.accept(target);

                    db.executor().execute(() -> {
                        db.senderRuleDao().upsert(target);
                        WearDataLayerManager.syncStateBlocking(this);
                        runOnUiThread(this::loadSenderRulesAsync);
                    });
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void showPickRecentSenderDialog() {
        List<ActionCache.CachedActions> recent = ActionCache.getRecentContacts();
        if (recent.isEmpty()) {
            Toast.makeText(this, R.string.toast_no_recent_contacts, Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[recent.size()];
        for (int i = 0; i < recent.size(); i++) {
            ActionCache.CachedActions c = recent.get(i);
            labels[i] = (c.isGroup ? c.conversationTitle : c.senderName) + " (" + c.appLabel + ")";
        }
        newAlertDialogBuilder()
                .setTitle(R.string.btn_pick_recent)
                .setItems(labels, (d, idx) -> {
                    ActionCache.CachedActions c = recent.get(idx);
                    SenderRuleEntity draft = new SenderRuleEntity();
                    draft.senderOrChatName = c.isGroup ? c.conversationTitle : c.senderName;
                    draft.packageFilter = c.packageName;
                    draft.chatTypeFilter = c.isGroup ? 2 : 1;
                    draft.repeatIntervalSec = 10;
                    draft.cooldownSec = 0;
                    showEditSenderRuleDialog(draft);
                })
                .show();
    }

    private void showPickInstalledAppDialog() {
        PackageManager pm = getPackageManager();
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN);
        launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<android.content.pm.ResolveInfo> resolved = pm.queryIntentActivities(launcherIntent, 0);
        List<ApplicationInfo> launchable = new ArrayList<>();
        java.util.Set<String> seenPkgs = new java.util.HashSet<>();
        for (android.content.pm.ResolveInfo ri : resolved) {
            if (ri.activityInfo != null && ri.activityInfo.applicationInfo != null) {
                String pkg = ri.activityInfo.packageName;
                if (!getPackageName().equals(pkg) && seenPkgs.add(pkg)) {
                    launchable.add(ri.activityInfo.applicationInfo);
                }
            }
        }
        launchable.sort((a, b) -> pm.getApplicationLabel(a).toString().compareToIgnoreCase(pm.getApplicationLabel(b).toString()));
        String[] labels = new String[launchable.size()];
        for (int i = 0; i < launchable.size(); i++) {
            labels[i] = pm.getApplicationLabel(launchable.get(i)).toString();
        }
        newAlertDialogBuilder()
                .setTitle(R.string.btn_add_app)
                .setItems(labels, (d, idx) -> {
                    ApplicationInfo ai = launchable.get(idx);
                    String label = pm.getApplicationLabel(ai).toString();
                    AppRuleEntity rule = new AppRuleEntity(
                            ai.packageName, label, true,
                            true, false, 15, 0,
                            true, false, 25, 0,
                            0, 1
                    );
                    db.executor().execute(() -> {
                        db.appRuleDao().upsert(rule);
                        WearDataLayerManager.syncStateBlocking(this);
                        runOnUiThread(this::loadAppRulesAsync);
                    });
                })
                .show();
    }

    private void showExportJsonDialog() {
        db.executor().execute(() -> {
            List<AppRuleEntity> apps = db.appRuleDao().getAllSync();
            List<SenderRuleEntity> senders = db.senderRuleDao().getAllSync();
            java.util.Map<String, Object> exportObj = new java.util.LinkedHashMap<>();
            exportObj.put("appRules", apps);
            exportObj.put("senderRules", senders);
            exportObj.put("modeDndConfigs", prefs.getModeDndConfigs());
            exportObj.put("globalDndAllowVips", prefs.isGlobalDndAllowVips());
            exportObj.put("globalDndAllowUrgent", prefs.isGlobalDndAllowUrgent());
            exportObj.put("globalDndAllowedSenders", prefs.getGlobalDndAllowedSenders());
            exportObj.put("afterHoursAutoEnabled", prefs.isAutoAfterHoursEnabled());
            exportObj.put("afterHoursStartHour", prefs.getAfterHoursStartHour());
            exportObj.put("afterHoursStartMin", prefs.getAfterHoursStartMin());
            exportObj.put("afterHoursEndHour", prefs.getAfterHoursEndHour());
            exportObj.put("afterHoursEndMin", prefs.getAfterHoursEndMin());
            exportObj.put("afterHoursWeekdaysOnly", prefs.isAfterHoursWeekdaysOnly());
            exportObj.put("afterHoursDeliverSilentDefault", prefs.isAfterHoursDeliverSilentDefault());
            exportObj.put("afterHoursAppRules", prefs.getAfterHoursAppRules());
            exportObj.put("urgentKeywords", prefs.getUrgentKeywordsRaw());
            exportObj.put("teamsQuickReplies", prefs.getTeamsQuickRepliesRaw());
            exportObj.put("whatsAppQuickReplies", prefs.getWhatsAppQuickRepliesRaw());
            exportObj.put("respectSystemDnd", prefs.isRespectSystemDndEnabled());
            exportObj.put("vaultRetentionDays", prefs.getVaultRetentionDays());
            exportObj.put("customVibrationPresets", prefs.getCustomVibrationPresets());
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            String json = gson.toJson(exportObj);
            runOnUiThread(() -> newAlertDialogBuilder()
                    .setTitle(R.string.btn_export_rules)
                    .setMessage(json)
                    .setNeutralButton(R.string.btn_copy, (d, w) -> {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("WatchBridgeRules", json));
                            Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setPositiveButton(R.string.btn_ok, null)
                    .show());
        });
    }

    private void showImportJsonDialog() {
        Context ctx = dialogContext();
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        int innerPad = Math.round(10 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout container = new android.widget.FrameLayout(ctx);
        container.setPadding(pad, innerPad, pad, 0);
        EditText input = new EditText(ctx);
        input.setHint(R.string.hint_paste_rules_json);
        input.setBackgroundResource(R.drawable.bg_dialog_input);
        input.setPadding(innerPad, innerPad, innerPad, innerPad);
        input.setTextColor(getColor(R.color.text_primary));
        input.setHintTextColor(getColor(R.color.text_secondary));
        input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        input.setMinLines(6);
        input.setMaxLines(12);
        container.addView(input);
        newAlertDialogBuilder()
                .setTitle(R.string.btn_import_rules)
                .setView(container)
                .setPositiveButton(R.string.btn_save, (d, w) -> {
                    String raw = input.getText().toString().trim();
                    if (raw.isEmpty()) return;
                    db.executor().execute(() -> {
                        try {
                            Gson gson = new Gson();
                            JsonElement el = JsonParser.parseString(raw);
                            JsonObject obj = el.getAsJsonObject();
                            if (obj.has("appRules") && obj.get("appRules").isJsonArray()) {
                                List<AppRuleEntity> importedApps = gson.fromJson(
                                        obj.get("appRules"),
                                        new TypeToken<List<AppRuleEntity>>() {}.getType()
                                );
                                if (importedApps != null) {
                                    for (AppRuleEntity r : importedApps) {
                                        if (r != null && !TextUtils.isEmpty(r.packageName)) {
                                            db.appRuleDao().upsert(r);
                                        }
                                    }
                                }
                            }
                            if (obj.has("senderRules") && obj.get("senderRules").isJsonArray()) {
                                List<SenderRuleEntity> importedSenders = gson.fromJson(
                                        obj.get("senderRules"),
                                        new TypeToken<List<SenderRuleEntity>>() {}.getType()
                                );
                                if (importedSenders != null) {
                                    for (SenderRuleEntity sr : importedSenders) {
                                        if (sr != null && !TextUtils.isEmpty(sr.senderOrChatName)) {
                                            db.senderRuleDao().upsert(sr);
                                        }
                                    }
                                }
                            }
                            if (obj.has("modeDndConfigs") && obj.get("modeDndConfigs").isJsonObject()) {
                                Map<Integer, PrefsManager.ModeDndConfig> importedModes = gson.fromJson(
                                        obj.get("modeDndConfigs"),
                                        new TypeToken<Map<Integer, PrefsManager.ModeDndConfig>>() {}.getType()
                                );
                                if (importedModes != null) {
                                    prefs.setModeDndConfigs(importedModes);
                                }
                            }
                            if (obj.has("globalDndAllowVips")) {
                                prefs.setGlobalDndAllowVips(obj.get("globalDndAllowVips").getAsBoolean());
                            }
                            if (obj.has("globalDndAllowUrgent")) {
                                prefs.setGlobalDndAllowUrgent(obj.get("globalDndAllowUrgent").getAsBoolean());
                            }
                            if (obj.has("globalDndAllowedSenders") && obj.get("globalDndAllowedSenders").isJsonArray()) {
                                List<String> allowed = gson.fromJson(
                                        obj.get("globalDndAllowedSenders"),
                                        new TypeToken<List<String>>() {}.getType()
                                );
                                if (allowed != null) {
                                    prefs.setGlobalDndAllowedSenders(allowed);
                                }
                            }
                            if (obj.has("afterHoursAutoEnabled")) {
                                prefs.setAutoAfterHoursEnabled(obj.get("afterHoursAutoEnabled").getAsBoolean());
                            }
                            if (obj.has("afterHoursStartHour") && obj.has("afterHoursStartMin")) {
                                prefs.setAfterHoursStart(
                                        obj.get("afterHoursStartHour").getAsInt(),
                                        obj.get("afterHoursStartMin").getAsInt()
                                );
                            }
                            if (obj.has("afterHoursEndHour") && obj.has("afterHoursEndMin")) {
                                prefs.setAfterHoursEnd(
                                        obj.get("afterHoursEndHour").getAsInt(),
                                        obj.get("afterHoursEndMin").getAsInt()
                                );
                            }
                            if (obj.has("afterHoursWeekdaysOnly")) {
                                prefs.setAfterHoursWeekdaysOnly(obj.get("afterHoursWeekdaysOnly").getAsBoolean());
                            }
                            if (obj.has("afterHoursDeliverSilentDefault")) {
                                prefs.setAfterHoursDeliverSilentDefault(obj.get("afterHoursDeliverSilentDefault").getAsBoolean());
                            }
                            if (obj.has("afterHoursAppRules") && obj.get("afterHoursAppRules").isJsonObject()) {
                                Map<String, PrefsManager.AfterHoursAppRule> importedAh = gson.fromJson(
                                        obj.get("afterHoursAppRules"),
                                        new TypeToken<Map<String, PrefsManager.AfterHoursAppRule>>() {}.getType()
                                );
                                if (importedAh != null) {
                                    prefs.setAfterHoursAppRules(importedAh);
                                }
                            }
                            if (obj.has("urgentKeywords")) {
                                prefs.setUrgentKeywordsRaw(obj.get("urgentKeywords").getAsString());
                            }
                            if (obj.has("teamsQuickReplies")) {
                                prefs.setTeamsQuickRepliesRaw(obj.get("teamsQuickReplies").getAsString());
                            }
                            if (obj.has("whatsAppQuickReplies")) {
                                prefs.setWhatsAppQuickRepliesRaw(obj.get("whatsAppQuickReplies").getAsString());
                            }
                            if (obj.has("respectSystemDnd")) {
                                prefs.setRespectSystemDndEnabled(obj.get("respectSystemDnd").getAsBoolean());
                            }
                            if (obj.has("vaultRetentionDays")) {
                                prefs.setVaultRetentionDays(obj.get("vaultRetentionDays").getAsInt());
                            }
                            if (obj.has("customVibrationPresets") && obj.get("customVibrationPresets").isJsonArray()) {
                                List<PrefsManager.CustomVibrationPreset> importedVibs = gson.fromJson(
                                        obj.get("customVibrationPresets"),
                                        new TypeToken<List<PrefsManager.CustomVibrationPreset>>() {}.getType()
                                );
                                if (importedVibs != null) {
                                    prefs.setCustomVibrationPresets(importedVibs);
                                }
                            }
                            ScheduleAndTimerReceiver.evaluateNowAndReschedule(this, prefs);
                            PersistentRepeatForegroundService.stopSessionsSilencedByDnd(this);
                            WearDataLayerManager.syncStateBlocking(this);
                            runOnUiThread(() -> {
                                swAutoAfterHours.setChecked(prefs.isAutoAfterHoursEnabled());
                                swRespectSystemDnd.setChecked(prefs.isRespectSystemDndEnabled());
                                etUrgentKeywords.setText(prefs.getUrgentKeywordsRaw());
                                etTeamsReplies.setText(prefs.getTeamsQuickRepliesRaw());
                                etWaReplies.setText(prefs.getWhatsAppQuickRepliesRaw());
                                refreshUi();
                                Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show();
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(this, R.string.toast_import_error, Toast.LENGTH_SHORT).show());
                        }
                    });
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void renderActiveDndHubSection() {
        long nowMs = System.currentTimeMillis();
        List<PrefsManager.TimedDndRule> active = prefs.getActiveTimedDndRules(nowMs);
        llActiveDndList.removeAllViews();
        if (active.isEmpty()) {
            tvDndHubStatus.setText(R.string.dnd_none_active);
            btnHubResumeAllDnd.setVisibility(View.GONE);
            return;
        }
        tvDndHubStatus.setText(getString(R.string.dnd_active_count_fmt, active.size()));
        btnHubResumeAllDnd.setVisibility(View.VISIBLE);

        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(8 * d);
        int marginB = Math.round(6 * d);
        for (PrefsManager.TimedDndRule r : active) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.bg_dialog_input);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = marginB;
            row.setLayoutParams(rowLp);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvTitle = new TextView(this);
            tvTitle.setText("🌙 " + formatDndTargetDisplay(r));
            tvTitle.setTextColor(getColor(R.color.text_primary));
            tvTitle.setTextSize(13f);
            tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);

            String sub = formatDndTimingSummary(r.untilMs, nowMs)
                    + " • " + (r.allowVips ? getString(R.string.dnd_vips_allowed_tag) : getString(R.string.dnd_vips_blocked_tag))
                    + (r.allowUrgentKeywords ? " • " + getString(R.string.dnd_urgent_allowed_tag) : "");
            if (r.allowedSenders != null && !r.allowedSenders.isEmpty()) {
                sub += " • +" + r.allowedSenders.size();
            }
            TextView tvSub = new TextView(this);
            tvSub.setText(sub);
            tvSub.setTextColor(getColor(R.color.text_secondary));
            tvSub.setTextSize(11f);

            textCol.addView(tvTitle);
            textCol.addView(tvSub);

            Button btnResume = new com.google.android.material.button.MaterialButton(
                    this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            btnResume.setText(R.string.btn_resume_dnd);
            btnResume.setAllCaps(false);
            btnResume.setTextSize(11f);
            btnResume.setTextColor(getColor(R.color.ok_green));
            btnResume.setOnClickListener(v -> {
                ProfileController.resumeDndRule(this, r.id);
                Toast.makeText(this, R.string.toast_dnd_resumed, Toast.LENGTH_SHORT).show();
                refreshUi();
            });

            row.addView(textCol);
            row.addView(btnResume);
            llActiveDndList.addView(row);
        }
    }

    private String formatDndTargetDisplay(PrefsManager.TimedDndRule r) {
        String base;
        if (r.targetType == PrefsManager.DND_TARGET_GLOBAL) {
            base = getString(R.string.dnd_target_global_label);
        } else if (r.targetType == PrefsManager.DND_TARGET_MODE) {
            int p = parseNonNegInt(r.targetKey, PrefsManager.PROFILE_NORMAL);
            base = profileDisplayName(p);
        } else {
            base = !TextUtils.isEmpty(r.targetLabel) ? r.targetLabel : r.targetKey;
        }
        if (r.chatTypeScope == PrefsManager.DND_SCOPE_DIRECT) {
            return base + " (" + getString(R.string.ah_type_direct) + ")";
        } else if (r.chatTypeScope == PrefsManager.DND_SCOPE_GROUP) {
            return base + " (" + getString(R.string.ah_type_group) + ")";
        }
        return base;
    }

    private String formatDndTimingSummary(long untilMs, long nowMs) {
        if (untilMs <= 0L) return getString(R.string.dnd_indefinite);
        String hm = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(new java.util.Date(untilMs));
        long remMin = Math.max(1L, (untilMs - nowMs + 59_999L) / 60_000L);
        return getString(R.string.dnd_until_time_fmt, hm) + " (" + getString(R.string.dnd_remaining_min_fmt, remMin) + ")";
    }

    private String profileDisplayName(int profileId) {
        switch (profileId) {
            case PrefsManager.PROFILE_REPEAT:
                return getString(R.string.btn_mode_repeat);
            case PrefsManager.PROFILE_WORK:
                return getString(R.string.btn_mode_work);
            case PrefsManager.PROFILE_AFTER_HOURS:
                return getString(R.string.btn_mode_after_hours);
            default:
                return getString(R.string.btn_mode_normal);
        }
    }

    private void showStartDndDialog(
            int initialTargetType,
            String initialTargetKey,
            String initialTargetLabel,
            String initialPkgFilter,
            int initialScope
    ) {
        db.executor().execute(() -> {
            db.ensureDefaultsSync();
            List<AppRuleEntity> apps = db.appRuleDao().getAllSync();
            runOnUiThread(() -> openStartDndDialogWithApps(
                    apps, initialTargetType, initialTargetKey, initialTargetLabel, initialPkgFilter, initialScope));
        });
    }

    private void openStartDndDialogWithApps(
            List<AppRuleEntity> apps,
            int initialTargetType,
            String initialTargetKey,
            String initialTargetLabel,
            String initialPkgFilter,
            int initialScope
    ) {
        View v = LayoutInflater.from(dialogContext()).inflate(R.layout.dialog_start_dnd, null);
        Spinner spType = v.findViewById(R.id.sp_dnd_target_type);
        View boxMode = v.findViewById(R.id.ll_dnd_target_mode_box);
        Spinner spMode = v.findViewById(R.id.sp_dnd_target_mode);
        View boxApp = v.findViewById(R.id.ll_dnd_target_app_box);
        Spinner spApp = v.findViewById(R.id.sp_dnd_target_app);
        View boxSender = v.findViewById(R.id.ll_dnd_target_sender_box);
        EditText etSender = v.findViewById(R.id.et_dnd_target_sender);
        Button btnPickSender = v.findViewById(R.id.btn_dnd_pick_sender);
        Spinner spScope = v.findViewById(R.id.sp_dnd_chat_scope);

        ChipGroup cgDur = v.findViewById(R.id.cg_dnd_duration);
        EditText etCustomMin = v.findViewById(R.id.et_dnd_custom_minutes);
        Button btnPickUntil = v.findViewById(R.id.btn_dnd_pick_until_time);
        TextView tvDndPreview = v.findViewById(R.id.tv_dnd_trigger_preview);

        SwitchMaterial swAllowVips = v.findViewById(R.id.sw_dnd_allow_vips);
        SwitchMaterial swAllowUrgent = v.findViewById(R.id.sw_dnd_allow_urgent);
        EditText etAllowedSenders = v.findViewById(R.id.et_dnd_allowed_senders);
        Button btnPickException = v.findViewById(R.id.btn_dnd_pick_exception);

        bindSpinner(spType, new String[]{
                getString(R.string.dnd_type_global),
                getString(R.string.dnd_type_mode),
                getString(R.string.dnd_type_app),
                getString(R.string.dnd_type_sender)
        });

        final int[] modeIds = new int[]{
                PrefsManager.PROFILE_NORMAL, PrefsManager.PROFILE_REPEAT,
                PrefsManager.PROFILE_WORK, PrefsManager.PROFILE_AFTER_HOURS
        };
        bindSpinner(spMode, new String[]{
                profileDisplayName(PrefsManager.PROFILE_NORMAL),
                profileDisplayName(PrefsManager.PROFILE_REPEAT),
                profileDisplayName(PrefsManager.PROFILE_WORK),
                profileDisplayName(PrefsManager.PROFILE_AFTER_HOURS)
        });

        String[] appNames = new String[apps.size()];
        int initAppIdx = 0;
        for (int i = 0; i < apps.size(); i++) {
            appNames[i] = apps.get(i).appName;
            if (apps.get(i).packageName.equals(initialTargetKey)) {
                initAppIdx = i;
            }
        }
        bindSpinner(spApp, appNames);
        if (!apps.isEmpty()) spApp.setSelection(initAppIdx);

        bindSpinner(spScope, new String[]{
                getString(R.string.dnd_scope_all),
                getString(R.string.dnd_scope_direct),
                getString(R.string.dnd_scope_group)
        });
        spScope.setSelection(Math.min(2, Math.max(0, initialScope)));

        if (initialTargetType == PrefsManager.DND_TARGET_MODE) {
            int p = parseNonNegInt(initialTargetKey, prefs.getActiveProfile());
            for (int i = 0; i < modeIds.length; i++) {
                if (modeIds[i] == p) {
                    spMode.setSelection(i);
                    break;
                }
            }
        } else {
            int curP = prefs.getActiveProfile();
            for (int i = 0; i < modeIds.length; i++) {
                if (modeIds[i] == curP) {
                    spMode.setSelection(i);
                    break;
                }
            }
        }
        if (initialTargetType == PrefsManager.DND_TARGET_SENDER && !TextUtils.isEmpty(initialTargetKey)) {
            etSender.setText(initialTargetKey);
        }

        swAllowVips.setChecked(prefs.isGlobalDndAllowVips());
        swAllowUrgent.setChecked(prefs.isGlobalDndAllowUrgent());
        etAllowedSenders.setText(DndEngine.joinAllowedSenders(prefs.getGlobalDndAllowedSenders()));

        Runnable refreshTargetBoxes = () -> {
            int pos = spType.getSelectedItemPosition();
            boxMode.setVisibility(pos == PrefsManager.DND_TARGET_MODE ? View.VISIBLE : View.GONE);
            boxApp.setVisibility(pos == PrefsManager.DND_TARGET_APP ? View.VISIBLE : View.GONE);
            boxSender.setVisibility(pos == PrefsManager.DND_TARGET_SENDER ? View.VISIBLE : View.GONE);
        };
        spType.setSelection(Math.min(3, Math.max(0, initialTargetType)));
        refreshTargetBoxes.run();
        spType.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                refreshTargetBoxes.run();
                if (pos == PrefsManager.DND_TARGET_MODE) {
                    PrefsManager.ModeDndConfig mc = prefs.getModeDndConfig(modeIds[spMode.getSelectedItemPosition()]);
                    swAllowVips.setChecked(mc.allowVips);
                    swAllowUrgent.setChecked(mc.allowUrgentKeywords);
                    etAllowedSenders.setText(DndEngine.joinAllowedSenders(mc.allowedSenders));
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        btnPickSender.setOnClickListener(view -> showPickContactOrRuleDialog(picked -> etSender.setText(picked)));
        btnPickException.setOnClickListener(view -> showPickContactOrRuleDialog(picked -> {
            List<String> cur = DndEngine.parseAllowedSenders(etAllowedSenders.getText().toString());
            if (!cur.contains(picked)) {
                cur.add(picked);
                etAllowedSenders.setText(DndEngine.joinAllowedSenders(cur));
            }
        }));

        java.util.Calendar calNow = java.util.Calendar.getInstance();
        calNow.add(java.util.Calendar.HOUR_OF_DAY, 1);
        final int[] untilHm = new int[]{calNow.get(java.util.Calendar.HOUR_OF_DAY), 0};
        Runnable refreshUntilBtn = () -> btnPickUntil.setText(getString(
                R.string.btn_dnd_pick_until_fmt,
                String.format(Locale.US, "%02d:%02d", untilHm[0], untilHm[1])
        ));
        Runnable refreshDndPreview = () -> {
            long nowMs = System.currentTimeMillis();
            int checkedChip = cgDur.getCheckedChipId();
            if (checkedChip == R.id.chip_dnd_indef) {
                tvDndPreview.setText(R.string.dnd_preview_indefinite);
                return;
            }
            if (checkedChip == R.id.chip_dnd_custom) {
                int mins = parseNonNegInt(etCustomMin.getText().toString(), 0);
                if (mins <= 0) {
                    tvDndPreview.setText(R.string.dnd_preview_enter_minutes);
                    return;
                }
            }
            long untilMs = resolveDndUntilMs(checkedChip, etCustomMin, untilHm[0], untilHm[1], nowMs);
            if (untilMs <= 0L) {
                tvDndPreview.setText(R.string.dnd_preview_indefinite);
                return;
            }
            String hm = ProfileController.formatTriggerTimeHm(untilMs);
            tvDndPreview.setText(getString(
                    isSameCalendarDay(nowMs, untilMs) ? R.string.dnd_preview_ends_fmt : R.string.dnd_preview_ends_tomorrow_fmt,
                    hm));
        };
        refreshUntilBtn.run();
        refreshDndPreview.run();
        btnPickUntil.setOnClickListener(view -> showTimePicker(untilHm[0], untilHm[1], (picker, h, m) -> {
            untilHm[0] = h;
            untilHm[1] = m;
            refreshUntilBtn.run();
            refreshDndPreview.run();
        }));

        etCustomMin.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                refreshDndPreview.run();
            }
        });

        cgDur.setOnCheckedStateChangeListener((group, checkedIds) -> {
            int checked = checkedIds.isEmpty() ? R.id.chip_dnd_1h : checkedIds.get(0);
            etCustomMin.setVisibility(checked == R.id.chip_dnd_custom ? View.VISIBLE : View.GONE);
            btnPickUntil.setVisibility(checked == R.id.chip_dnd_until ? View.VISIBLE : View.GONE);
            refreshDndPreview.run();
        });

        AlertDialog dlg = newAlertDialogBuilder()
                .setTitle(R.string.dlg_dnd_title)
                .setView(v)
                .setPositiveButton(R.string.btn_save, null)
                .setNegativeButton(R.string.btn_cancel, null)
                .create();

        dlg.setOnShowListener(dialogInterface -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(btn -> {
            int targetType = spType.getSelectedItemPosition();
            String targetKey = "";
            String targetLabel = getString(R.string.dnd_target_global_label);
            String pkgFilter = TextUtils.isEmpty(initialPkgFilter) ? "*" : initialPkgFilter;

            if (targetType == PrefsManager.DND_TARGET_MODE) {
                int pid = modeIds[spMode.getSelectedItemPosition()];
                targetKey = String.valueOf(pid);
                targetLabel = profileDisplayName(pid);
            } else if (targetType == PrefsManager.DND_TARGET_APP) {
                if (apps.isEmpty()) return;
                AppRuleEntity app = apps.get(spApp.getSelectedItemPosition());
                targetKey = app.packageName;
                targetLabel = app.appName;
            } else if (targetType == PrefsManager.DND_TARGET_SENDER) {
                targetKey = etSender.getText().toString().trim();
                if (targetKey.isEmpty()) {
                    Toast.makeText(this, R.string.toast_dnd_need_target, Toast.LENGTH_SHORT).show();
                    return;
                }
                targetLabel = targetKey;
            }

            long nowMs = System.currentTimeMillis();
            int checkedChip = cgDur.getCheckedChipId();
            if (checkedChip == R.id.chip_dnd_custom && parseNonNegInt(etCustomMin.getText().toString(), 0) <= 0) {
                Toast.makeText(this, R.string.toast_dnd_need_minutes, Toast.LENGTH_SHORT).show();
                return;
            }
            long untilMs = resolveDndUntilMs(checkedChip, etCustomMin, untilHm[0], untilHm[1], nowMs);

            PrefsManager.TimedDndRule rule = new PrefsManager.TimedDndRule();
            rule.targetType = targetType;
            rule.targetKey = targetKey;
            rule.targetLabel = targetLabel;
            rule.packageFilter = pkgFilter;
            rule.chatTypeScope = spScope.getSelectedItemPosition();
            rule.untilMs = untilMs;
            rule.allowVips = swAllowVips.isChecked();
            rule.allowUrgentKeywords = swAllowUrgent.isChecked();
            rule.allowedSenders = DndEngine.parseAllowedSenders(etAllowedSenders.getText().toString());
            rule.createdAtMs = nowMs;

            if (targetType == PrefsManager.DND_TARGET_GLOBAL) {
                prefs.setGlobalDndAllowVips(rule.allowVips);
                prefs.setGlobalDndAllowUrgent(rule.allowUrgentKeywords);
                prefs.setGlobalDndAllowedSenders(rule.allowedSenders);
            }

            ProfileController.startTimedDnd(this, rule);
            if (untilMs > 0L) {
                Toast.makeText(
                        this,
                        getString(R.string.toast_dnd_activated_until_fmt, ProfileController.formatTriggerTimeHm(untilMs)),
                        Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, R.string.toast_dnd_activated, Toast.LENGTH_SHORT).show();
            }
            dlg.dismiss();
            refreshUi();
        }));
        dlg.show();
    }

    private long resolveDndUntilMs(int checkedChip, EditText etCustomMin, int untilH, int untilM, long nowMs) {
        if (checkedChip == R.id.chip_dnd_15m) return ProfileController.computeEndTimeForMinutes(15, nowMs);
        if (checkedChip == R.id.chip_dnd_30m) return ProfileController.computeEndTimeForMinutes(30, nowMs);
        if (checkedChip == R.id.chip_dnd_1h) return ProfileController.computeEndTimeForMinutes(60, nowMs);
        if (checkedChip == R.id.chip_dnd_2h) return ProfileController.computeEndTimeForMinutes(120, nowMs);
        if (checkedChip == R.id.chip_dnd_4h) return ProfileController.computeEndTimeForMinutes(240, nowMs);
        if (checkedChip == R.id.chip_dnd_custom) {
            int mins = parseNonNegInt(etCustomMin.getText().toString(), 0);
            return ProfileController.computeEndTimeForMinutes(mins, nowMs);
        }
        if (checkedChip == R.id.chip_dnd_until) {
            return DndEngine.computeNextOccurrenceTimeMs(untilH, untilM, nowMs);
        }
        return 0L;
    }

    private static boolean isSameCalendarDay(long firstMs, long secondMs) {
        java.util.Calendar c1 = java.util.Calendar.getInstance();
        c1.setTimeInMillis(firstMs);
        java.util.Calendar c2 = java.util.Calendar.getInstance();
        c2.setTimeInMillis(secondMs);
        return c1.get(java.util.Calendar.YEAR) == c2.get(java.util.Calendar.YEAR)
                && c1.get(java.util.Calendar.DAY_OF_YEAR) == c2.get(java.util.Calendar.DAY_OF_YEAR);
    }

    private void showModeDndMatrixDialog() {
        db.executor().execute(() -> {
            db.ensureDefaultsSync();
            List<AppRuleEntity> apps = db.appRuleDao().getAllSync();
            runOnUiThread(() -> openModeDndMatrixWithApps(apps));
        });
    }

    private void openModeDndMatrixWithApps(List<AppRuleEntity> apps) {
        View v = LayoutInflater.from(dialogContext()).inflate(R.layout.dialog_mode_dnd_config, null);
        Spinner spProfile = v.findViewById(R.id.sp_mode_dnd_profile);
        Spinner spDefault = v.findViewById(R.id.sp_mode_dnd_default);
        SwitchMaterial swAllowVips = v.findViewById(R.id.sw_mode_dnd_allow_vips);
        SwitchMaterial swAllowUrgent = v.findViewById(R.id.sw_mode_dnd_allow_urgent);
        EditText etAllowed = v.findViewById(R.id.et_mode_dnd_allowed_senders);
        Button btnPickAllowed = v.findViewById(R.id.btn_mode_dnd_pick_allowed);
        LinearLayout llApps = v.findViewById(R.id.ll_mode_dnd_apps);

        final int[] modeIds = new int[]{
                PrefsManager.PROFILE_NORMAL, PrefsManager.PROFILE_REPEAT,
                PrefsManager.PROFILE_WORK, PrefsManager.PROFILE_AFTER_HOURS
        };
        bindSpinner(spProfile, new String[]{
                profileDisplayName(PrefsManager.PROFILE_NORMAL),
                profileDisplayName(PrefsManager.PROFILE_REPEAT),
                profileDisplayName(PrefsManager.PROFILE_WORK),
                profileDisplayName(PrefsManager.PROFILE_AFTER_HOURS)
        });
        bindSpinner(spDefault, new String[]{
                getString(R.string.mode_dnd_normal),
                getString(R.string.mode_dnd_silent),
                getString(R.string.mode_dnd_hide_vault)
        });

        Map<Integer, PrefsManager.ModeDndConfig> draftConfigs = new java.util.HashMap<>();
        for (int pid : modeIds) {
            draftConfigs.put(pid, prefs.getModeDndConfig(pid));
        }

        final int[] currentPid = new int[]{prefs.getActiveProfile()};
        int initSel = 0;
        for (int i = 0; i < modeIds.length; i++) {
            if (modeIds[i] == currentPid[0]) {
                initSel = i;
                break;
            }
        }

        final boolean[] isLoadingMode = new boolean[]{false};
        Runnable saveCurrentUiToDraft = () -> {
            PrefsManager.ModeDndConfig cur = draftConfigs.get(currentPid[0]);
            if (cur == null) return;
            cur.defaultBehavior = spDefault.getSelectedItemPosition();
            cur.allowVips = swAllowVips.isChecked();
            cur.allowUrgentKeywords = swAllowUrgent.isChecked();
            cur.allowedSenders = DndEngine.parseAllowedSenders(etAllowed.getText().toString());
        };

        Runnable renderModeFields = () -> {
            isLoadingMode[0] = true;
            PrefsManager.ModeDndConfig cfg = draftConfigs.get(currentPid[0]);
            if (cfg == null) {
                cfg = new PrefsManager.ModeDndConfig();
                cfg.profileId = currentPid[0];
                draftConfigs.put(currentPid[0], cfg);
            }
            spDefault.setSelection(Math.min(2, Math.max(0, cfg.defaultBehavior)));
            swAllowVips.setChecked(cfg.allowVips);
            swAllowUrgent.setChecked(cfg.allowUrgentKeywords);
            etAllowed.setText(DndEngine.joinAllowedSenders(cfg.allowedSenders));

            llApps.removeAllViews();
            float d = getResources().getDisplayMetrics().density;
            int pad = Math.round(10 * d);
            for (AppRuleEntity app : apps) {
                PrefsManager.ModeAppDndSetting setting = cfg.appSettings.computeIfAbsent(
                        app.packageName, k -> new PrefsManager.ModeAppDndSetting());

                LinearLayout card = new LinearLayout(dialogContext());
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundResource(R.drawable.bg_dialog_input);
                card.setPadding(pad, pad, pad, pad);
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                cardLp.bottomMargin = Math.round(8 * d);
                card.setLayoutParams(cardLp);

                TextView tvName = new TextView(dialogContext());
                tvName.setText(app.appName);
                tvName.setTextColor(getColor(R.color.text_primary));
                tvName.setTextSize(14f);
                tvName.setTypeface(null, android.graphics.Typeface.BOLD);
                card.addView(tvName);

                card.addView(buildModeAppStateRow(false, setting));
                card.addView(buildModeAppStateRow(true, setting));
                llApps.addView(card);
            }
            isLoadingMode[0] = false;
        };

        spProfile.setSelection(initSel);
        renderModeFields.run();
        spProfile.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (isLoadingMode[0]) return;
                int nextPid = modeIds[pos];
                if (nextPid != currentPid[0]) {
                    saveCurrentUiToDraft.run();
                    currentPid[0] = nextPid;
                    renderModeFields.run();
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        btnPickAllowed.setOnClickListener(view -> showPickContactOrRuleDialog(picked -> {
            List<String> cur = DndEngine.parseAllowedSenders(etAllowed.getText().toString());
            if (!cur.contains(picked)) {
                cur.add(picked);
                etAllowed.setText(DndEngine.joinAllowedSenders(cur));
            }
        }));

        newAlertDialogBuilder()
                .setTitle(R.string.dlg_mode_dnd_title)
                .setView(v)
                .setPositiveButton(R.string.btn_save, (d, w) -> {
                    saveCurrentUiToDraft.run();
                    prefs.setModeDndConfigs(draftConfigs);
                    PersistentRepeatForegroundService.stopSessionsSilencedByDnd(this);
                    WearDataLayerManager.syncStateAsync(this);
                    refreshUi();
                    Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private LinearLayout buildModeAppStateRow(boolean isGroup, PrefsManager.ModeAppDndSetting setting) {
        LinearLayout row = new LinearLayout(dialogContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int topPad = Math.round(4 * getResources().getDisplayMetrics().density);
        row.setPadding(0, topPad, 0, topPad);

        TextView tvType = new TextView(dialogContext());
        tvType.setText(isGroup ? R.string.ah_type_group : R.string.ah_type_direct);
        tvType.setTextColor(getColor(R.color.text_primary));
        tvType.setTextSize(13f);
        tvType.setMinWidth(Math.round(58 * getResources().getDisplayMetrics().density));

        Spinner spState = new Spinner(dialogContext());
        spState.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bindSpinner(spState, new String[]{
                getString(R.string.mode_dnd_follow),
                getString(R.string.mode_dnd_silent),
                getString(R.string.mode_dnd_hide_vault),
                getString(R.string.mode_dnd_always_alert)
        });
        spState.setSelection(Math.min(3, Math.max(0, isGroup ? setting.groupState : setting.directState)));
        spState.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (isGroup) setting.groupState = pos;
                else setting.directState = pos;
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        row.addView(tvType);
        row.addView(spState);
        return row;
    }

    private void showPickContactOrRuleDialog(java.util.function.Consumer<String> onPicked) {
        db.executor().execute(() -> {
            List<SenderRuleEntity> existingRules = db.senderRuleDao().getAllSync();
            List<ActionCache.CachedActions> recent = ActionCache.getRecentContacts();
            java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
            for (SenderRuleEntity sr : existingRules) {
                if (!TextUtils.isEmpty(sr.senderOrChatName)) {
                    names.add(sr.senderOrChatName.trim());
                }
            }
            for (ActionCache.CachedActions c : recent) {
                String label = c.isGroup ? c.conversationTitle : c.senderName;
                if (!TextUtils.isEmpty(label)) {
                    names.add(label.trim());
                }
            }
            String[] items = names.toArray(new String[0]);
            runOnUiThread(() -> {
                if (items.length == 0) {
                    Toast.makeText(this, R.string.toast_no_recent_contacts, Toast.LENGTH_SHORT).show();
                    return;
                }
                newAlertDialogBuilder()
                        .setTitle(R.string.dlg_pick_allowed_title)
                        .setItems(items, (d, idx) -> {
                            if (onPicked != null) onPicked.accept(items[idx]);
                        })
                        .show();
            });
        });
    }

    private boolean isNotificationListenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(flat)) return false;
        ComponentName cn = new ComponentName(this, BridgeNotificationListenerService.class);
        return flat.contains(cn.flattenToString()) || flat.contains(getPackageName());
    }

    private static int parsePositiveInt(String raw, int def) {
        try {
            return Math.max(3, Integer.parseInt(raw.trim()));
        } catch (Exception e) {
            return def;
        }
    }

    private static int parseNonNegInt(String raw, int def) {
        try {
            return Math.max(0, Integer.parseInt(raw.trim()));
        } catch (Exception e) {
            return def;
        }
    }
}
