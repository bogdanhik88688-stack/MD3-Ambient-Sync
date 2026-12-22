package com.md3.ambientsync;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Range;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Always-on Desk Dashboard v2.1.8 ("Зимне-весёлое обновление"):
 * - Design Engine: Material Design 3 Expressive + Liquid Glass (Жидкое стекло) + Winter Snow
 * - Stationary top bar with Voice Gemini Orb pill, Settings, LED dome, Battery, BLE & PC badges
 * - Sync Sources: Camera Backlight Scan, PC WASAPI Music Sync (zero camera), OpenRGB/Nollie + BLE (zero camera)
 * - Voice Assistant Gemini AI (dynamic Google AI Studio models) + Offline Commands & Audio Speaker Stream from PC
 * - Private DNS (xbox-dns.ru) + Remote PC App Launcher + HTML/JS Code Workspaces pushed from PC
 */
public final class MainActivity extends Activity {
    private static final int REQ_PERMISSIONS = 1001;
    private static final int REQ_PICK_FONT = 2201;
    private static final int REQ_PICK_MEDIA_IMG_GIF = 2202;
    private static final int REQ_PICK_MEDIA_VIDEO = 2203;
    private static final String PREFS_NAME = "md3_ambient_prefs";

    private SharedPreferences prefs;
    private SharedPreferences bootPrefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final BacklightAnalyzer analyzer = new BacklightAnalyzer();
    private NotificationLedController ledController;
    private PcSyncClient pcSyncClient;
    private BleStripController bleStripController;
    private AlarmTimerManager alarmTimerManager;
    private NightModeController nightModeController;
    private WorkspaceConfig workspaceConfig;
    private WeatherController weatherController;
    private PrivateDnsManager dnsManager;
    private PcAudioStreamPlayer audioPlayer;
    private VoiceAssistantController voiceAssistant;

    // Stationary Top Header references
    private ExpressiveViews.AmbientBackdropView backdropView;
    private LinearLayout topBarContainer;
    private ExpressiveViews.LedIndicatorView ledView;
    private TextView ledTitleView;
    private TextView btnTopAssistant;
    private TextView btnTopSettings;
    private TextView batteryPillView;
    private TextView btnExit;
    private TextView pcStatusBadge;
    private TextView bleStatusBadge;
    private LinearLayout pageTabsRow;
    private final List<TextView> pageTabPills = new ArrayList<>();

    // Workspace Pager below stationary header
    private ExpressivePager workspacePager;
    private final List<View> styledSurfaceCards = new ArrayList<>();
    private final List<View> styledSubCards = new ArrayList<>();
    private final List<TextView> themedPrimaryTexts = new ArrayList<>();
    private final List<TextView> themedSecondaryTexts = new ArrayList<>();
    private final List<TextView> themedMiniClocks = new ArrayList<>();
    private final List<TextView> themedHubButtons = new ArrayList<>();
    private final List<CodeWorkspaceView> activeCodeViews = new ArrayList<>();
    private final android.util.SparseArray<CodeWorkspaceView> pageCodeViewMap = new android.util.SparseArray<>();

    // Screen 1 (Clock Main) references
    private ExpressiveViews.ExpressiveClockView clockView;
    private LinearLayout clockHeroCard;
    private LinearLayout clockPlateView;
    private LinearLayout dateDayPill;
    private TextView heroToolsBadge;
    private LinearLayout sensorCard;
    private TextView dateView;
    private TextView dayView;
    private View colorSwatchCircle;
    private TextView hexBadgeView;
    private TextView statusLineView;
    private TextureView previewTexture;
    private TextView sleepPlaceholderView;
    private ScanMediaBackdropView scanMediaBackdrop;
    private FrameLayout previewWrap;
    private ExpressiveViews.ReticleOverlayView reticleView;
    private final List<Md3IconDrawer.AnimatedIconView> liveAnimatedIcons = new ArrayList<>();
    private final List<Md3IconDrawer.AnimatedIconView> tabIconViews = new ArrayList<>();

    // Expandable drawer & CTA
    private TextView btnPcResumed;
    private TextView btnHubPcResumed;
    private TextView btnExpandDrawer;
    private LinearLayout buttonsDrawer;
    private boolean drawerExpanded = false;
    private TextView btnAnimStyle;
    private TextView btnCameraLens;
    private TextView btnWbLock;
    private TextView btnZone;
    private TextView btnPowerMode;
    private TextView btnCleanBg;
    private TextView btnRootLed;
    private TextView btnPauseCam;
    private TextView btnAlarms;
    private TextView btnTimers;
    private TextView btnNightMode;
    private TextView btnBrightness;
    private TextView btnSyncSource;

    // Music & Gemini Page live refs
    private final List<MusicVoicePageRef> musicPageRefs = new ArrayList<>();
    private final List<WeatherScreenViewRef> weatherScreenRefs = new ArrayList<>();
    private TextView sysMonitorInfoView;

    // Alert overlay
    private LinearLayout alertOverlay;
    private TextView alertTitleView;
    private TextView alertSubView;
    private TextView btnAlertStop;
    private TextView btnAlertSnooze;

    // Animated Floating Voice Assistant Overlay
    private LinearLayout voiceOverlay;
    private ExpressiveViews.VoiceOrbView overlayVoiceOrb;
    private TextView overlayVoiceState;
    private TextView overlayVoiceTranscript;
    private TextView overlayVoiceReply;

    // Dynamic MD3 / Liquid Glass palette state
    private Md3Palette currentPalette = Md3Palette.fromSeed(0, 212, 255);
    private ValueAnimator paletteAnimator;

    private final Locale ruLocale = new Locale("ru", "RU");
    private final SimpleDateFormat fmtDate = new SimpleDateFormat("d MMMM yyyy", ruLocale);
    private final SimpleDateFormat fmtDay = new SimpleDateFormat("EEEE", ruLocale);
    private final SimpleDateFormat fmtMiniClock = new SimpleDateFormat("HH:mm:ss", ruLocale);
    private int burnInStep = 0;

    // Settings & state
    private ExpressiveViews.ClockAnimStyle animStyle = ExpressiveViews.ClockAnimStyle.BLUR;
    private SystemPowerManager.PowerMode powerMode = SystemPowerManager.PowerMode.OPTIMAL;
    private boolean useFrontCamera = false;
    private boolean fixedDaylightWb = false;
    private boolean cameraPaused = false;
    private volatile boolean pcResumeHold = false;
    private boolean customBrightnessEnabled = false;
    private float customBrightnessValue = 0.72f;
    private boolean permissionsRequestedOnce = false;
    private boolean exiting = false;
    private boolean pushedAppsInventory = false;
    private int lastPcSyncCfgVersion = -1;

    // Periodic scan & anti-jitter state
    private volatile long lastScanElapsedMs = 0L;
    private int lastDetectedR = 0, lastDetectedG = 212, lastDetectedB = 255;
    private volatile boolean hasDetectedSample = false;
    private volatile int lastSyncedR = -1, lastSyncedG = -1, lastSyncedB = -1;
    private volatile int lastPcSentR = -1, lastPcSentG = -1, lastPcSentB = -1;
    private volatile boolean lastSampleStopped = false;
    private volatile double lastSampleDelta = 0.0;
    private volatile String lastOptimalStatusText = "";
    private final int stopThresholdRgb = 28;
    private boolean bleConnectedFlag = false;
    private boolean pcConnectedFlag = false;
    private String cleanupInfoBanner = "";
    private long cleanupInfoUntilMs = 0L;

    // Camera2 state
    private final Object camLock = new Object();
    private HandlerThread camThread;
    private Handler camHandler;
    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private Surface previewSurface;
    private SurfaceTexture dummyPreviewTex;
    private Surface dummyPreviewSurface;
    private Size previewSize = new Size(320, 240);
    private Range<Integer> lowestFpsRange = null;
    private volatile boolean cameraOpening = false;
    private volatile boolean activityResumed = false;
    private volatile boolean ultraSingleShotPending = false;
    private volatile int burstFrameCount = 0;
    private volatile int cameraErrorRetries = 0;

    private static final class WeatherScreenViewRef {
        TextView cityBtn;
        TextView metaBadge;
        Md3IconDrawer.AnimatedIconView bigVectorIcon;
        TextView bigIcon;
        TextView bigTemp;
        TextView condText;
        TextView statsText;
        LinearLayout forecastRow;
    }

    private static final class MusicVoicePageRef {
        ExpressiveViews.VoiceOrbView orb;
        TextView assistantState;
        TextView assistantReply;
        TextView trackTitle;
        TextView trackMeta;
        ProgressBar barBass;
        ProgressBar barMid;
        ProgressBar barHigh;
        TextView btnSpeaker;
        TextView btnSource;
    }

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            updateClockAndCountdown();
            mainHandler.postDelayed(this, 1000L - (System.currentTimeMillis() % 1000L));
        }
    };

    private final Runnable snowTickRunnable = new Runnable() {
        @Override
        public void run() {
            boolean onCodePage = workspacePager != null && pageCodeViewMap.get(workspacePager.getCurrentPage()) != null;
            if (!exiting && activityResumed && !isUltraEco()) {
                if (backdropView != null && workspaceConfig != null && workspaceConfig.winterSnowEnabled
                        && !isUiAmoled() && !onCodePage) {
                    backdropView.advanceSnowFrame();
                }
                if (scanMediaBackdrop != null && scanMediaBackdrop.getVisibility() == View.VISIBLE) {
                    scanMediaBackdrop.stepAnimationFrame();
                }
                for (Md3IconDrawer.AnimatedIconView iv : liveAnimatedIcons) {
                    if (iv != null && iv.isShown()) iv.stepAnimationPhase();
                }
                mainHandler.postDelayed(this, powerMode == SystemPowerManager.PowerMode.NORMAL ? 95L : 185L);
            }
        }
    };

    private boolean isUltraEco() {
        return powerMode == SystemPowerManager.PowerMode.ULTRA_ECO;
    }

    private final Runnable hideVoiceOverlayRunnable = () -> {
        if (voiceOverlay != null) voiceOverlay.setVisibility(View.GONE);
    };

    private final Runnable autoCollapseDrawerRunnable = () -> {
        if (drawerExpanded && workspaceConfig != null && workspaceConfig.autoCollapseDrawer) {
            setDrawerExpanded(false, true);
        }
    };

    private final Runnable ultraWakeRunnable = () -> {
        if (exiting || !activityResumed || isScanningBlocked()) return;
        if (powerMode.cameraSleepBetweenScans) {
            burstFrameCount = 0;
            ultraSingleShotPending = true;
            startCameraPipeline();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        bootPrefs = createDeviceProtectedStorageContext().getSharedPreferences("md3_boot_prefs", MODE_PRIVATE);
        if (!bootPrefs.contains("boot_autostart")) {
            bootPrefs.edit().putBoolean("boot_autostart", true).apply();
        }

        useFrontCamera = prefs.getBoolean("front_cam", false);
        fixedDaylightWb = prefs.getBoolean("fixed_wb", false);
        pcResumeHold = prefs.getBoolean("pc_resume_hold", false);
        customBrightnessEnabled = prefs.getBoolean("custom_brightness_on", false);
        customBrightnessValue = prefs.getFloat("custom_brightness_val", 0.72f);
        animStyle = ExpressiveViews.ClockAnimStyle.fromName(
                prefs.getString("clock_anim", ExpressiveViews.ClockAnimStyle.BLUR.name())
        );
        if (!prefs.getBoolean("migrated_optimal_v4", false)) {
            powerMode = SystemPowerManager.PowerMode.OPTIMAL;
            prefs.edit()
                    .putString("power_mode", powerMode.name())
                    .putBoolean("migrated_optimal_v4", true)
                    .apply();
        } else {
            powerMode = SystemPowerManager.PowerMode.fromName(
                    prefs.getString("power_mode", SystemPowerManager.PowerMode.OPTIMAL.name())
            );
        }

        workspaceConfig = new WorkspaceConfig(prefs);
        dnsManager = new PrivateDnsManager(this, prefs);

        ledController = new NotificationLedController(this);
        ledController.setRootSysfsEnabled(prefs.getBoolean("root_led", true));

        pcSyncClient = new PcSyncClient();
        pcSyncClient.setCustomIp(prefs.getString("pc_ip", ""));
        pcSyncClient.setStatusListener((connected, label) -> mainHandler.post(() -> {
            pcConnectedFlag = connected;
            if (pcStatusBadge != null) {
                pcStatusBadge.setText((connected ? "[ON] " : "[OFF] ") + label);
                styleStatusBadge(pcStatusBadge, connected);
            }
            if (connected && !pushedAppsInventory) {
                pushedAppsInventory = true;
                new Thread(() -> pcSyncClient.pushPhoneAppsAsync(
                        RemoteAppLauncher.buildInstalledAppsInventory(MainActivity.this))).start();
            }
        }));
        pcSyncClient.setBridgeSyncListener(state -> mainHandler.post(() -> onPcStateSynced(state)));

        audioPlayer = new PcAudioStreamPlayer(pcSyncClient);
        audioPlayer.setListener((streaming, lbl) -> mainHandler.post(() -> {
            if (pcSyncClient != null) pcSyncClient.setFastPollMode(streaming
                    || workspaceConfig.syncSourceMode != WorkspaceConfig.SyncSourceMode.CAMERA);
            for (MusicVoicePageRef r : musicPageRefs) {
                if (r.btnSpeaker != null) {
                    r.btnSpeaker.setText(streaming ? "Стоп звук ПК" : "Звук ПК на телефон");
                }
            }
        }));

        weatherController = new WeatherController(prefs, pcSyncClient);

        bleStripController = new BleStripController(this, prefs);
        bleStripController.setStatusListener((connected, label) -> mainHandler.post(() -> {
            bleConnectedFlag = connected;
            if (bleStatusBadge != null) {
                bleStatusBadge.setText((connected ? "[ON] " : "[OFF] ") + label);
                styleStatusBadge(bleStatusBadge, connected);
            }
        }));

        alarmTimerManager = new AlarmTimerManager(this, prefs);
        alarmTimerManager.setListener(new AlarmTimerManager.Listener() {
            @Override
            public void onAlertTriggered(boolean isAlarm, long itemId, String title, String subtitle) {
                mainHandler.post(() -> showAlertOverlay(isAlarm, title, subtitle));
            }
            @Override
            public void onAlertStopped() {
                mainHandler.post(() -> hideAlertOverlay());
            }
        });

        nightModeController = new NightModeController(this, prefs);
        nightModeController.setListener(new NightModeController.Listener() {
            @Override
            public void onNightStateChanged(boolean active, String reasonLabel) {
                mainHandler.post(() -> applyNightModeTransition());
            }
            @Override
            public void onLuxUpdated(float lux, boolean sensorPresent) {}
        });

        voiceAssistant = new VoiceAssistantController(this, prefs);
        voiceAssistant.setHost(new VoiceAssistantController.AssistantHost() {
            @Override public WeatherController getWeatherController() { return weatherController; }
            @Override public PcSyncClient getPcSyncClient() { return pcSyncClient; }
            @Override public PcAudioStreamPlayer getAudioPlayer() { return audioPlayer; }
            @Override public AlarmTimerManager getAlarmTimerManager() { return alarmTimerManager; }
            @Override public NightModeController getNightModeController() { return nightModeController; }
            @Override public void onAssistantSetColor(int r, int g, int b) { onColorDetermined(r, g, b, true); }
            @Override public void onAssistantSetSyncMode(WorkspaceConfig.SyncSourceMode m) { setSyncSourceMode(m, true); }
            @Override public void onAssistantSetDesignStyle(WorkspaceConfig.UiDesignStyle st) {
                workspaceConfig.designStyle = st;
                workspaceConfig.saveSettings();
                applyPaletteVisuals(currentPalette);
                pushPhoneConfigToPc();
            }
            @Override public void onAssistantOpenTarget(String action, String target) {
                RemoteAppLauncher.launchTarget(MainActivity.this, action, target);
            }
            @Override public void onAssistantStateChanged(VoiceAssistantController.State state, float level, String transcript, String reply) {
                updateVoiceUiState(state, level, transcript, reply);
            }
        });

        camThread = new HandlerThread("BacklightCameraThread");
        camThread.start();
        camHandler = new Handler(camThread.getLooper());

        configureWindow();
        buildExpressiveUi();
        applyPowerModeVisualsAndSystem(false);
        applyNightModeTransition();
        updateClockAndCountdown();
        syncToggleLabels();
        refreshWeatherData(false);

        handleIncomingIntent(getIntent());
        if ((getIntent() == null || !getIntent().getBooleanExtra("from_boot", false))
                && bootPrefs.getBoolean("kiosk_isolation_enabled", true)) {
            mainHandler.postDelayed(() -> runManualCleanup(false), 1600L);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra("from_boot", false)) {
            mainHandler.postDelayed(() -> runManualCleanup(false), 1200L);
        }
        int targetPage = intent.getIntExtra("page", -1);
        if (targetPage >= 0 && workspacePager != null) {
            final int tp = targetPage;
            mainHandler.post(() -> {
                if (workspacePager != null) {
                    workspacePager.setCurrentPage(tp, false);
                    updatePageTabSelection(workspacePager.getCurrentPage());
                }
            });
        }
        if (intent.getBooleanExtra("open_drawer", false)) {
            mainHandler.post(() -> setDrawerExpanded(true, false));
        }
        if (intent.getBooleanExtra("show_voice_demo", false)) {
            mainHandler.postDelayed(() -> {
                String m = voiceAssistant != null ? voiceAssistant.getGeminiModel() : GeminiVoiceClient.DEFAULT_MODEL_ID;
                updateVoiceUiState(VoiceAssistantController.State.WAKING, 0.85f,
                        "Окей Гугл, что сейчас играет на компе?",
                        "Ассистент Gemini (" + m + ") готов к голосу!");
            }, 300L);
        }
        long alarmId = intent.getLongExtra("trigger_alarm_id", -1L);
        if (alarmId != -1L) {
            String lbl = intent.getStringExtra("trigger_alarm_label");
            alarmTimerManager.triggerExternalAlarmById(alarmId, lbl);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (exiting) return;
        activityResumed = true;
        applyImmersiveMode();
        if (nightModeController != null) {
            nightModeController.startSensorListening();
            nightModeController.evaluate(Calendar.getInstance(), false);
        }
        SystemPowerManager.applyWindowBrightness(getWindow(), getEffectiveBrightness());
        mainHandler.removeCallbacks(clockTick);
        mainHandler.post(clockTick);
        restartSnowTicker();
        lastScanElapsedMs = 0L;
        if (powerMode.cameraSleepBetweenScans) {
            burstFrameCount = 0;
            ultraSingleShotPending = true;
        }
        if (!isScanningBlocked()) {
            startCameraPipeline();
        }
        if (pcSyncClient != null) {
            pcSyncClient.setFastPollMode(workspaceConfig.syncSourceMode != WorkspaceConfig.SyncSourceMode.CAMERA
                    || (audioPlayer != null && audioPlayer.isStreaming()));
            pcSyncClient.startSyncPolling();
        }
        bleStripController.startOrReconnect();
        if (weatherController != null) {
            weatherController.refreshIfStale((d, err) -> bindAllWeatherViews());
        }
        if (voiceAssistant != null) {
            voiceAssistant.restoreSavedListeningPreference();
        }
        if (ledController != null && hasDetectedSample && !isNightMutingCamera() && !isUltraEco()) {
            mainHandler.postDelayed(() -> {
                if (activityResumed && ledController != null && !isNightMutingCamera() && !isUltraEco()) {
                    ledController.applyColor(lastDetectedR, lastDetectedG, lastDetectedB, true);
                }
            }, 1100L);
        }
        if (SystemPowerManager.consumeResumeReisolateFlag()
                && bootPrefs != null
                && bootPrefs.getBoolean("kiosk_isolation_enabled", true)) {
            mainHandler.postDelayed(() -> {
                if (activityResumed && !exiting) runManualCleanup(false);
            }, 600L);
        }
        syncToggleLabels();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        super.onPause();
        if (nightModeController != null) nightModeController.stopSensorListening();
        mainHandler.removeCallbacks(clockTick);
        mainHandler.removeCallbacks(snowTickRunnable);
        mainHandler.removeCallbacks(ultraWakeRunnable);
        mainHandler.removeCallbacks(autoCollapseDrawerRunnable);
        if (pcSyncClient != null) pcSyncClient.stopSyncPolling();
        if (voiceAssistant != null) voiceAssistant.stopMicLoop();
        stopCameraPipeline(true);
        if (scanMediaBackdrop != null) scanMediaBackdrop.releaseVideo();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (paletteAnimator != null) paletteAnimator.cancel();
        mainHandler.removeCallbacksAndMessages(null);
        for (CodeWorkspaceView cw : activeCodeViews) cw.destroy();
        activeCodeViews.clear();
        if (nightModeController != null) nightModeController.stopSensorListening();
        if (alarmTimerManager != null) alarmTimerManager.stopRinging();
        stopCameraPipeline(true);
        if (camThread != null) {
            camThread.quitSafely();
            try { camThread.join(350); } catch (InterruptedException ignored) {}
            camThread = null;
            camHandler = null;
        }
        if (audioPlayer != null) audioPlayer.stopStreaming();
        if (scanMediaBackdrop != null) scanMediaBackdrop.releaseVideo();
        if (voiceAssistant != null) voiceAssistant.shutdown();
        if (ledController != null) ledController.turnOff();
        if (pcSyncClient != null) pcSyncClient.shutdown();
        if (bleStripController != null) bleStripController.shutdown();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int savedPage = workspacePager != null ? workspacePager.getCurrentPage() : 0;
        buildExpressiveUi();
        if (workspacePager != null) workspacePager.setCurrentPage(savedPage, false);
        applyPaletteVisuals(currentPalette);
        updateClockAndCountdown();
        syncToggleLabels();
        configurePreviewTransform();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            if (hasCameraPermission() && !isScanningBlocked()) {
                startCameraPipeline();
            } else if (statusLineView != null && workspaceConfig.syncSourceMode == WorkspaceConfig.SyncSourceMode.CAMERA) {
                statusLineView.setText("Нужен доступ к камере или выберите Музыка/OpenRGB");
            }
            if (voiceAssistant != null) voiceAssistant.restoreSavedListeningPreference();
            bleStripController.startOrReconnect();
        }
    }

    @SuppressWarnings("deprecation")
    private void configureWindow() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            );
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !exiting) {
            applyImmersiveMode();
        }
    }

    @Override
    public void onBackPressed() {
        if (drawerExpanded) {
            setDrawerExpanded(false, true);
            return;
        }
        if (workspacePager != null && workspacePager.getCurrentPage() != 0) {
            workspacePager.setCurrentPage(0, true);
            updatePageTabSelection(0);
            return;
        }
        if (bootPrefs != null && bootPrefs.getBoolean("kiosk_isolation_enabled", true)) {
            applyImmersiveMode();
            return;
        }
        super.onBackPressed();
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveMode() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars() | WindowInsets.Type.systemBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );
    }

    private void buildExpressiveUi() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        FrameLayout frame = new FrameLayout(this);
        frame.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        backdropView = new ExpressiveViews.AmbientBackdropView(this);
        backdropView.setAmoledBlack(isUiAmoled());
        backdropView.setLiquidGlass(workspaceConfig.designStyle == WorkspaceConfig.UiDesignStyle.LIQUID_GLASS);
        backdropView.setSnowEnabled(workspaceConfig.winterSnowEnabled);
        frame.addView(backdropView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout rootContent = new LinearLayout(this);
        rootContent.setOrientation(LinearLayout.VERTICAL);
        rootContent.setPadding(dp(12), dp(8), dp(12), dp(8));
        frame.addView(rootContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ==================== FIXED STATIONARY TOP PANEL (NEVER SWIPES) ====================
        topBarContainer = new LinearLayout(this);
        topBarContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hdrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdrLp.bottomMargin = dp(landscape ? 5 : 7);
        rootContent.addView(topBarContainer, hdrLp);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = dp(4);
        topBarContainer.addView(topBar, topLp);

        ledView = new ExpressiveViews.LedIndicatorView(this);
        LinearLayout.LayoutParams ledLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        ledLp.rightMargin = dp(6);
        topBar.addView(ledView, ledLp);

        ledTitleView = new TextView(this);
        ledTitleView.setText("LED v2.2");
        ledTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        ledTitleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        topBar.addView(ledTitleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnTopAssistant = makePillTextView("Gemini", 10.2f, true);
        LinearLayout.LayoutParams astLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        astLp.rightMargin = dp(5);
        topBar.addView(btnTopAssistant, astLp);
        btnTopAssistant.setOnClickListener(v -> {
            requestNeededPermissions();
            if (voiceAssistant != null) voiceAssistant.triggerManualActivation();
        });
        btnTopAssistant.setOnLongClickListener(v -> {
            FeatureDialogs.showVoiceAssistantDialog(this, voiceAssistant, this::pushPhoneConfigToPc);
            return true;
        });

        btnTopSettings = makePillTextView("Настройки", 10.2f, true);
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        setLp.rightMargin = dp(5);
        topBar.addView(btnTopSettings, setLp);
        btnTopSettings.setOnClickListener(v -> openMainSettings());

        batteryPillView = makePillTextView("--%", 10.2f, true);
        LinearLayout.LayoutParams batLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        batLp.rightMargin = dp(5);
        topBar.addView(batteryPillView, batLp);
        batteryPillView.setOnClickListener(v -> showPowerDialog());

        btnExit = makePillTextView("Выход", 10.2f, true);
        topBar.addView(btnExit);
        btnExit.setOnClickListener(v -> exitAppCleanly());

        // Row 2: BLE + PC + Page Indicator Pills
        LinearLayout linkBar = new LinearLayout(this);
        linkBar.setOrientation(LinearLayout.HORIZONTAL);
        linkBar.setGravity(Gravity.CENTER_VERTICAL);
        topBarContainer.addView(linkBar);

        bleStatusBadge = makePillTextView(bleStripController.getSelectedName(), 9.8f, true);
        LinearLayout.LayoutParams bleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bleLp.rightMargin = dp(5);
        linkBar.addView(bleStatusBadge, bleLp);
        bleStatusBadge.setOnClickListener(v -> openBluetoothPickerDialog());

        pcStatusBadge = makePillTextView("ПК...", 9.8f, true);
        LinearLayout.LayoutParams pcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pcLp.rightMargin = dp(5);
        linkBar.addView(pcStatusBadge, pcLp);
        pcStatusBadge.setOnClickListener(v -> showPcIpDialog());

        pageTabsRow = new LinearLayout(this);
        pageTabsRow.setOrientation(LinearLayout.HORIZONTAL);
        pageTabsRow.setGravity(Gravity.CENTER_VERTICAL);
        linkBar.addView(pageTabsRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ==================== SWIPEABLE WORKSPACE PAGER ====================
        workspacePager = new ExpressivePager(this);
        workspacePager.setSwipeAnimStyle(workspaceConfig.swipeAnimStyle);
        workspacePager.setOnPageChangeListener(this::updatePageTabSelection);
        rootContent.addView(workspacePager, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rebuildWorkspacePages(0);

        // Animated Floating Voice Assistant Overlay
        voiceOverlay = new LinearLayout(this);
        voiceOverlay.setOrientation(LinearLayout.HORIZONTAL);
        voiceOverlay.setGravity(Gravity.CENTER_VERTICAL);
        voiceOverlay.setPadding(dp(14), dp(10), dp(16), dp(10));
        voiceOverlay.setVisibility(View.GONE);
        voiceOverlay.setOnClickListener(v -> {
            mainHandler.removeCallbacks(hideVoiceOverlayRunnable);
            voiceOverlay.setVisibility(View.GONE);
        });

        overlayVoiceOrb = new ExpressiveViews.VoiceOrbView(this);
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(dp(58), dp(58));
        orbLp.rightMargin = dp(12);
        voiceOverlay.addView(overlayVoiceOrb, orbLp);

        LinearLayout vTextCol = new LinearLayout(this);
        vTextCol.setOrientation(LinearLayout.VERTICAL);
        voiceOverlay.addView(vTextCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        overlayVoiceState = new TextView(this);
        overlayVoiceState.setText("Gemini (" + voiceAssistant.getGeminiModel() + ")");
        overlayVoiceState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        overlayVoiceState.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        vTextCol.addView(overlayVoiceState);

        overlayVoiceTranscript = new TextView(this);
        overlayVoiceTranscript.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        vTextCol.addView(overlayVoiceTranscript);

        overlayVoiceReply = new TextView(this);
        overlayVoiceReply.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        overlayVoiceReply.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        vTextCol.addView(overlayVoiceReply);

        FrameLayout.LayoutParams voLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        voLp.setMargins(dp(20), dp(10), dp(20), dp(16));
        frame.addView(voiceOverlay, voLp);

        // Full-screen Alert Overlay for Alarms & Timers
        alertOverlay = new LinearLayout(this);
        alertOverlay.setOrientation(LinearLayout.VERTICAL);
        alertOverlay.setGravity(Gravity.CENTER);
        alertOverlay.setBackgroundColor(0xEE0B0A10);
        alertOverlay.setPadding(dp(24), dp(24), dp(24), dp(24));
        alertOverlay.setClickable(true);
        alertOverlay.setFocusable(true);
        alertOverlay.setVisibility(View.GONE);

        alertTitleView = new TextView(this);
        alertTitleView.setText("Будильник");
        alertTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        alertTitleView.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        alertTitleView.setTextColor(0xFFFFFFFF);
        alertTitleView.setGravity(Gravity.CENTER);
        alertOverlay.addView(alertTitleView);

        alertSubView = new TextView(this);
        alertSubView.setText("");
        alertSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        alertSubView.setTextColor(0xFFCAC4D0);
        alertSubView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        asLp.topMargin = dp(8);
        asLp.bottomMargin = dp(22);
        alertOverlay.addView(alertSubView, asLp);

        LinearLayout alertBtns = new LinearLayout(this);
        alertBtns.setOrientation(LinearLayout.HORIZONTAL);
        alertBtns.setGravity(Gravity.CENTER);
        alertOverlay.addView(alertBtns);

        btnAlertSnooze = makeActionChip("+5 мин");
        btnAlertSnooze.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        btnAlertSnooze.setPadding(dp(22), dp(14), dp(22), dp(14));
        LinearLayout.LayoutParams snLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        snLp.rightMargin = dp(14);
        alertBtns.addView(btnAlertSnooze, snLp);

        btnAlertStop = makeActionChip("СТОП");
        btnAlertStop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        btnAlertStop.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        btnAlertStop.setPadding(dp(30), dp(14), dp(30), dp(14));
        alertBtns.addView(btnAlertStop);

        btnAlertSnooze.setOnClickListener(v -> {
            if (alarmTimerManager != null) alarmTimerManager.snoozeActiveAlert();
            syncToggleLabels();
        });
        btnAlertStop.setOnClickListener(v -> {
            if (alarmTimerManager != null) alarmTimerManager.stopRinging();
            syncToggleLabels();
        });

        frame.addView(alertOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(frame);
    }

    private void rebuildWorkspacePages(int targetIndex) {
        if (powerMode.previewVisible) {
            stopCameraPipeline(false);
        }
        for (CodeWorkspaceView cw : activeCodeViews) cw.destroy();
        activeCodeViews.clear();
        pageCodeViewMap.clear();
        styledSurfaceCards.clear();
        styledSubCards.clear();
        themedPrimaryTexts.clear();
        themedSecondaryTexts.clear();
        themedMiniClocks.clear();
        themedHubButtons.clear();
        weatherScreenRefs.clear();
        musicPageRefs.clear();
        pageTabsRow.removeAllViews();
        pageTabPills.clear();
        liveAnimatedIcons.clear();
        tabIconViews.clear();
        sysMonitorInfoView = null;
        btnHubPcResumed = null;

        List<WorkspaceConfig.WorkspacePage> enabledPages = workspaceConfig.getEnabledPages();
        List<View> pageViews = new ArrayList<>();

        for (int i = 0; i < enabledPages.size(); i++) {
            final int pageIdx = i;
            WorkspaceConfig.WorkspacePage cfg = enabledPages.get(i);

            LinearLayout tabWrap = new LinearLayout(this);
            tabWrap.setOrientation(LinearLayout.HORIZONTAL);
            tabWrap.setGravity(Gravity.CENTER);
            tabWrap.setPadding(dp(6), dp(3), dp(6), dp(3));

            int iconW = cfg.iconWidthDp > 0 ? cfg.iconWidthDp : workspaceConfig.iconWidthDp;
            int iconH = cfg.iconHeightDp > 0 ? cfg.iconHeightDp : workspaceConfig.iconHeightDp;
            int tabIconW = Math.max(14, Math.min(48, Math.round(iconW * 0.68f)));
            int tabIconH = Math.max(14, Math.min(48, Math.round(iconH * 0.68f)));

            Md3IconDrawer.AnimatedIconView iv = new Md3IconDrawer.AnimatedIconView(this);
            iv.configure(cfg.icon, workspaceConfig.iconStyle, workspaceConfig.iconAnimStyle, 0xFFFFFFFF, isUltraEco());
            liveAnimatedIcons.add(iv);
            tabIconViews.add(iv);
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(tabIconW), dp(tabIconH));
            ivLp.rightMargin = dp(4);
            tabWrap.addView(iv, ivLp);

            TextView tabLbl = makePillTextView(Md3IconDrawer.labelForKey(cfg.icon), 9.5f, true);
            tabLbl.setPadding(0, 0, 0, 0);
            tabWrap.addView(tabLbl);

            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < enabledPages.size() - 1) tLp.rightMargin = dp(4);
            tabWrap.setOnClickListener(v -> workspacePager.setCurrentPage(pageIdx, !isUltraEco()));
            pageTabsRow.addView(tabWrap, tLp);
            pageTabPills.add(tabLbl);

            View pageView;
            switch (cfg.type) {
                case CLOCK_MAIN:
                    pageView = buildClockMainPage();
                    break;
                case WEATHER:
                    pageView = buildWeatherPage(cfg);
                    break;
                case MUSIC_VOICE:
                    pageView = buildMusicVoicePage(cfg);
                    break;
                case CONTROLS_HUB:
                    pageView = buildControlsHubPage(cfg);
                    break;
                case SYSTEM_MONITOR:
                    pageView = buildSystemMonitorPage(cfg);
                    break;
                case CODE_WIDGET:
                    pageView = buildCodeWidgetPage(cfg, i);
                    break;
                case CUSTOM_BOARD:
                default:
                    pageView = buildCustomBoardPage(cfg);
                    break;
            }
            pageViews.add(pageView);
        }

        workspacePager.setSwipeAnimStyle(workspaceConfig.swipeAnimStyle);
        workspacePager.setPages(pageViews, targetIndex);
        updatePageTabSelection(workspacePager.getCurrentPage());
        bindAllWeatherViews();
        syncToggleLabels();
        applyPaletteVisuals(currentPalette);
        if (powerMode.previewVisible && activityResumed && !isScanningBlocked()) {
            startCameraPipeline();
        }
    }

    private void updatePageTabSelection(int activeIndex) {
        Md3Palette p = getEffectivePalette(currentPalette);
        boolean amoled = isUiAmoled();
        for (int i = 0; i < pageTabPills.size(); i++) {
            TextView lbl = pageTabPills.get(i);
            View parentPill = (View) lbl.getParent();
            boolean sel = (i == activeIndex);
            int fill = sel ? p.primaryContainer : (amoled ? 0xFF0A0A0D : p.surfaceContainerHigh);
            int txtC = sel ? p.onPrimaryContainer : p.onSurfaceVariant;
            int stroke = sel ? p.primary : p.outlineVariant;
            styleCard(parentPill, fill, stroke, 16f);
            lbl.setTextColor(txtC);
            if (i < tabIconViews.size()) {
                tabIconViews.get(i).configure(
                        workspaceConfig.getEnabledPages().get(i).icon,
                        workspaceConfig.iconStyle, workspaceConfig.iconAnimStyle, txtC, isUltraEco());
            }
        }
        CodeWorkspaceView activeCw = pageCodeViewMap.get(activeIndex);
        for (CodeWorkspaceView cw : activeCodeViews) {
            cw.setPageActive(cw == activeCw);
        }
        if (activeCw != null) {
            activeCw.activate();
            mainHandler.removeCallbacks(snowTickRunnable);
        } else {
            restartSnowTicker();
        }
    }

    private View buildClockMainPage() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        LinearLayout mainColumns = new LinearLayout(this);
        mainColumns.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        mainColumns.setGravity(Gravity.CENTER);

        clockHeroCard = new LinearLayout(this);
        clockHeroCard.setOrientation(LinearLayout.VERTICAL);
        clockHeroCard.setGravity(Gravity.CENTER);
        clockHeroCard.setClipChildren(false);
        clockHeroCard.setClipToPadding(false);
        clockHeroCard.setPadding(dp(10), dp(landscape ? 8 : 12), dp(10), dp(landscape ? 8 : 12));
        LinearLayout.LayoutParams clockLp = landscape
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.08f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        if (landscape) clockLp.rightMargin = dp(10); else clockLp.bottomMargin = dp(8);
        mainColumns.addView(clockHeroCard, clockLp);

        clockPlateView = new LinearLayout(this);
        clockPlateView.setOrientation(LinearLayout.VERTICAL);
        clockPlateView.setGravity(Gravity.CENTER);
        clockPlateView.setClipChildren(false);
        clockPlateView.setClipToPadding(false);
        clockPlateView.setPadding(dp(18), dp(10), dp(18), dp(10));
        clockHeroCard.addView(clockPlateView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        clockView = new ExpressiveViews.ExpressiveClockView(this);
        clockPlateView.addView(clockView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dateDayPill = new LinearLayout(this);
        dateDayPill.setOrientation(LinearLayout.VERTICAL);
        dateDayPill.setGravity(Gravity.CENTER);
        dateDayPill.setPadding(dp(16), dp(6), dp(16), dp(6));
        LinearLayout.LayoutParams ddLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ddLp.topMargin = dp(landscape ? 10 : 12);
        clockHeroCard.addView(dateDayPill, ddLp);

        dayView = new TextView(this);
        dayView.setText("Вторник");
        dayView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        dayView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        dayView.setGravity(Gravity.CENTER);
        dateDayPill.addView(dayView);

        dateView = new TextView(this);
        dateView.setText("1 декабря 2026");
        dateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        dateView.setGravity(Gravity.CENTER);
        dateDayPill.addView(dateView);

        heroToolsBadge = makePillTextView("", 10.5f, true);
        heroToolsBadge.setPadding(dp(12), dp(5), dp(12), dp(5));
        heroToolsBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams htbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        htbLp.topMargin = dp(8);
        clockHeroCard.addView(heroToolsBadge, htbLp);
        heroToolsBadge.setOnClickListener(v -> {
            if (alarmTimerManager != null && alarmTimerManager.countRunningTimers() > 0) openTimersDialog();
            else if (alarmTimerManager != null && alarmTimerManager.countEnabledAlarms() > 0) openAlarmsDialog();
            else openNightModeDialog();
        });

        sensorCard = new LinearLayout(this);
        sensorCard.setOrientation(LinearLayout.VERTICAL);
        sensorCard.setGravity(Gravity.CENTER_VERTICAL);
        sensorCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams sensorLp = landscape
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.92f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mainColumns.addView(sensorCard, sensorLp);

        LinearLayout previewAndStats = new LinearLayout(this);
        previewAndStats.setOrientation(LinearLayout.HORIZONTAL);
        previewAndStats.setGravity(Gravity.CENTER_VERTICAL);
        sensorCard.addView(previewAndStats);

        previewWrap = new FrameLayout(this);
        int previewBox = dp(landscape ? 74 : 72);
        LinearLayout.LayoutParams pwLp = new LinearLayout.LayoutParams(previewBox, previewBox);
        pwLp.rightMargin = dp(10);
        previewWrap.setClipToOutline(true);
        previewWrap.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(18));
            }
        });
        previewAndStats.addView(previewWrap, pwLp);

        previewTexture = new TextureView(this);
        previewTexture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { configurePreviewTransform(); startCameraPipeline(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { configurePreviewTransform(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { stopCameraPipeline(true); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
        previewWrap.addView(previewTexture, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        reticleView = new ExpressiveViews.ReticleOverlayView(this);
        reticleView.setFullFrame(analyzer.isFullFrameMode());
        previewWrap.addView(reticleView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        scanMediaBackdrop = new ScanMediaBackdropView(this);
        scanMediaBackdrop.reloadFromConfig(prefs);
        scanMediaBackdrop.setVisibility(View.GONE);
        scanMediaBackdrop.setOnClickListener(v -> openMainSettings());
        previewWrap.addView(scanMediaBackdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sleepPlaceholderView = null;

        LinearLayout statsCol = new LinearLayout(this);
        statsCol.setOrientation(LinearLayout.VERTICAL);
        previewAndStats.addView(statsCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout hexRow = new LinearLayout(this);
        hexRow.setOrientation(LinearLayout.HORIZONTAL);
        hexRow.setGravity(Gravity.CENTER_VERTICAL);
        statsCol.addView(hexRow);

        colorSwatchCircle = new View(this);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        swLp.rightMargin = dp(8);
        hexRow.addView(colorSwatchCircle, swLp);

        hexBadgeView = new TextView(this);
        hexBadgeView.setText(formatHex(lastDetectedR, lastDetectedG, lastDetectedB));
        hexBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        hexBadgeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hexRow.addView(hexBadgeView);

        final int[][] demoPalette = new int[][]{{0, 229, 255}, {255, 42, 133}, {124, 77, 255}, {0, 230, 118}, {255, 145, 0}};
        final int[] demoIdx = new int[]{0};
        hexRow.setOnClickListener(v -> onColorDetermined(lastDetectedR, lastDetectedG, lastDetectedB, true));
        hexRow.setOnLongClickListener(v -> {
            int[] c = demoPalette[demoIdx[0] % demoPalette.length];
            demoIdx[0]++;
            onColorDetermined(c[0], c[1], c[2], true);
            return true;
        });

        statusLineView = new TextView(this);
        statusLineView.setText("Ожидание кадра...");
        statusLineView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        statusLineView.setOnClickListener(v -> {
            if (!SystemPowerManager.hasLastRootGrant()) {
                RemoteAppLauncher.launchTarget(this, "open_app", "com.topjohnwu.magisk");
            }
        });
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(2);
        statsCol.addView(statusLineView, stLp);

        // Quick Sync Source switcher chip right under status line
        btnSyncSource = makeActionChip(workspaceConfig.syncSourceMode.label);
        btnSyncSource.setPadding(dp(8), dp(5), dp(8), dp(5));
        LinearLayout.LayoutParams ssLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ssLp.topMargin = dp(6);
        sensorCard.addView(btnSyncSource, ssLp);
        btnSyncSource.setOnClickListener(v -> cycleSyncSourceMode());

        btnPcResumed = makeRedesignedButton("Компьютер снова включён", 12f);
        btnPcResumed.setVisibility(View.GONE);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(6);
        sensorCard.addView(btnPcResumed, prLp);
        btnPcResumed.setOnClickListener(v -> resumeScanningAfterNight());

        btnExpandDrawer = makeRedesignedButton("Все кнопки  v", 11.8f);
        LinearLayout.LayoutParams edLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        edLp.topMargin = dp(6);
        sensorCard.addView(btnExpandDrawer, edLp);
        btnExpandDrawer.setOnClickListener(v -> setDrawerExpanded(!drawerExpanded, !isUltraEco()));

        buttonsDrawer = new LinearLayout(this);
        buttonsDrawer.setOrientation(LinearLayout.VERTICAL);
        buttonsDrawer.setVisibility(drawerExpanded ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        drLp.topMargin = dp(6);
        sensorCard.addView(buttonsDrawer, drLp);

        LinearLayout dRow1 = new LinearLayout(this);
        dRow1.setOrientation(LinearLayout.HORIZONTAL);
        buttonsDrawer.addView(dRow1);
        btnAlarms = makeActionChip("Буд.");
        btnTimers = makeActionChip("Таймер");
        btnNightMode = makeActionChip("Ночь");
        btnBrightness = makeActionChip("72%");
        addWeightedChip(dRow1, btnAlarms, true);
        addWeightedChip(dRow1, btnTimers, true);
        addWeightedChip(dRow1, btnNightMode, true);
        addWeightedChip(dRow1, btnBrightness, false);

        LinearLayout dRow2 = new LinearLayout(this);
        dRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dr2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dr2Lp.topMargin = dp(5);
        buttonsDrawer.addView(dRow2, dr2Lp);
        btnPowerMode = makeActionChip("Оптим.");
        btnPauseCam = makeActionChip("Пауза");
        btnCleanBg = makeActionChip("Очистка");
        btnRootLed = makeActionChip("LED:Root");
        addWeightedChip(dRow2, btnPowerMode, true);
        addWeightedChip(dRow2, btnPauseCam, true);
        addWeightedChip(dRow2, btnCleanBg, true);
        addWeightedChip(dRow2, btnRootLed, false);

        LinearLayout dRow3 = new LinearLayout(this);
        dRow3.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dr3Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dr3Lp.topMargin = dp(5);
        buttonsDrawer.addView(dRow3, dr3Lp);
        btnAnimStyle = makeActionChip("Размытие");
        btnCameraLens = makeActionChip("Тыл");
        btnWbLock = makeActionChip("ББ:Авто");
        btnZone = makeActionChip("Центр");
        addWeightedChip(dRow3, btnAnimStyle, true);
        addWeightedChip(dRow3, btnCameraLens, true);
        addWeightedChip(dRow3, btnWbLock, true);
        addWeightedChip(dRow3, btnZone, false);

        btnAnimStyle.setOnClickListener(v -> { bumpDrawerTimer(); showAnimStyleDialog(); });
        btnPowerMode.setOnClickListener(v -> { bumpDrawerTimer(); showPowerDialog(); });
        btnCleanBg.setOnClickListener(v -> { bumpDrawerTimer(); runManualCleanup(true); });
        btnAlarms.setOnClickListener(v -> { bumpDrawerTimer(); openAlarmsDialog(); });
        btnTimers.setOnClickListener(v -> { bumpDrawerTimer(); openTimersDialog(); });
        btnNightMode.setOnClickListener(v -> { bumpDrawerTimer(); openNightModeDialog(); });
        btnBrightness.setOnClickListener(v -> { bumpDrawerTimer(); openBrightnessDialog(); });
        btnCameraLens.setOnClickListener(v -> { bumpDrawerTimer(); toggleCameraLensInternal(); });
        btnWbLock.setOnClickListener(v -> { bumpDrawerTimer(); toggleWbInternal(); });
        btnPauseCam.setOnClickListener(v -> { bumpDrawerTimer(); togglePauseCamInternal(); });
        btnZone.setOnClickListener(v -> { bumpDrawerTimer(); toggleZoneInternal(); });
        btnRootLed.setOnClickListener(v -> { bumpDrawerTimer(); toggleRootLedInternal(); });

        return mainColumns;
    }

    private View buildMusicVoicePage(WorkspaceConfig.WorkspacePage cfg) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setPadding(dp(12), dp(10), dp(12), dp(10));
        styledSurfaceCards.add(container);

        MusicVoicePageRef ref = new MusicVoicePageRef();

        // Left Column: Gemini AI Voice Assistant + Quick Offline Chips
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.setPadding(dp(12), dp(10), dp(12), dp(10));
        styledSubCards.add(leftCol);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lLp.rightMargin = dp(8);
        container.addView(leftCol, lLp);

        LinearLayout orbHeader = new LinearLayout(this);
        orbHeader.setOrientation(LinearLayout.HORIZONTAL);
        orbHeader.setGravity(Gravity.CENTER_VERTICAL);
        leftCol.addView(orbHeader);

        ref.orb = new ExpressiveViews.VoiceOrbView(this);
        LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        oLp.rightMargin = dp(10);
        orbHeader.addView(ref.orb, oLp);
        ref.orb.setOnClickListener(v -> {
            requestNeededPermissions();
            voiceAssistant.triggerManualActivation();
        });

        LinearLayout hdrTexts = new LinearLayout(this);
        hdrTexts.setOrientation(LinearLayout.VERTICAL);
        orbHeader.addView(hdrTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ref.assistantState = new TextView(this);
        ref.assistantState.setText(voiceAssistant.getGeminiModel());
        ref.assistantState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        ref.assistantState.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        themedPrimaryTexts.add(ref.assistantState);
        hdrTexts.addView(ref.assistantState);

        ref.assistantReply = new TextView(this);
        ref.assistantReply.setText(voiceAssistant.getLastReply());
        ref.assistantReply.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        ref.assistantReply.setMaxLines(2);
        themedSecondaryTexts.add(ref.assistantReply);
        hdrTexts.addView(ref.assistantReply);

        LinearLayout qRow1 = new LinearLayout(this);
        qRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams q1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        q1Lp.topMargin = dp(8);
        leftCol.addView(qRow1, q1Lp);

        addAssistantQuickChip(qRow1, "Градусы", "Сколько сейчас градусов?", true);
        addAssistantQuickChip(qRow1, "Время", "Сколько сейчас времени?", true);
        addAssistantQuickChip(qRow1, "Тише -10%", "Сделай тише на 10 процентов", true);
        addAssistantQuickChip(qRow1, "Громче +10%", "Сделай громче на 10 процентов", false);

        LinearLayout qRow2 = new LinearLayout(this);
        qRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams q2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        q2Lp.topMargin = dp(6);
        leftCol.addView(qRow2, q2Lp);

        addAssistantQuickChip(qRow2, "Что играет?", "Что сейчас играет на компе и в каком приложении?", true);
        addAssistantQuickChip(qRow2, "Настроить ИИ", "__SETTINGS__", false);

        LinearLayout askRow = new LinearLayout(this);
        askRow.setOrientation(LinearLayout.HORIZONTAL);
        askRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(8);
        leftCol.addView(askRow, aLp);

        final EditText etCmd = new EditText(this);
        etCmd.setHint("Напиши или скажи команду...");
        etCmd.setTextColor(0xFFFFFFFF);
        etCmd.setHintTextColor(0x88CAC4D0);
        etCmd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        etCmd.setSingleLine(true);
        askRow.addView(etCmd, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnAsk = makeRedesignedButton("Спросить", 11.5f);
        btnAsk.setPadding(dp(12), dp(7), dp(12), dp(7));
        themedHubButtons.add(btnAsk);
        btnAsk.setOnClickListener(v -> {
            String txt = etCmd.getText().toString().trim();
            if (!txt.isEmpty()) {
                etCmd.setText("");
                voiceAssistant.submitTextCommand(txt, false);
            }
        });
        askRow.addView(btnAsk);

        // Right Column: PC Music Sync + Audio Stream to Phone + OpenRGB / Nollie
        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setPadding(dp(12), dp(10), dp(12), dp(10));
        styledSubCards.add(rightCol);
        container.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout rHdr = new LinearLayout(this);
        rHdr.setOrientation(LinearLayout.HORIZONTAL);
        rightCol.addView(rHdr);

        TextView mHdr = new TextView(this);
        mHdr.setText("Музыка с ПК и OpenRGB");
        mHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        mHdr.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        themedPrimaryTexts.add(mHdr);
        rHdr.addView(mHdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (cfg.showMiniClock) rHdr.addView(makeMiniClockView());

        ref.trackTitle = new TextView(this);
        ref.trackTitle.setText("Сейчас играет: (тишина / ожидание ПК)");
        ref.trackTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        ref.trackTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        ref.trackTitle.setPadding(0, dp(6), 0, dp(2));
        themedPrimaryTexts.add(ref.trackTitle);
        rightCol.addView(ref.trackTitle);

        ref.trackMeta = new TextView(this);
        ref.trackMeta.setText("Приложение: ПК • Громкость: --%");
        ref.trackMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        themedSecondaryTexts.add(ref.trackMeta);
        rightCol.addView(ref.trackMeta);

        ref.barBass = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        ref.barMid = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        ref.barHigh = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        ProgressBar[] bars = new ProgressBar[]{ref.barBass, ref.barMid, ref.barHigh};
        for (ProgressBar pb : bars) {
            pb.setMax(100);
            pb.setProgress(12);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
            bLp.topMargin = dp(4);
            rightCol.addView(pb, bLp);
        }

        ref.btnSpeaker = makeRedesignedButton(
                (audioPlayer != null && audioPlayer.isStreaming()) ? "Стоп звук ПК" : "Звук ПК на телефон",
                12f);
        themedHubButtons.add(ref.btnSpeaker);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = dp(8);
        rightCol.addView(ref.btnSpeaker, spLp);
        ref.btnSpeaker.setOnClickListener(v -> {
            if (audioPlayer != null) audioPlayer.toggleStreaming();
        });

        LinearLayout botRow = new LinearLayout(this);
        botRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(6);
        rightCol.addView(botRow, brLp);

        ref.btnSource = makeRedesignedButton(workspaceConfig.syncSourceMode.shortLabel, 11f);
        themedHubButtons.add(ref.btnSource);
        ref.btnSource.setOnClickListener(v -> cycleSyncSourceMode());
        LinearLayout.LayoutParams s1Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        s1Lp.rightMargin = dp(6);
        botRow.addView(ref.btnSource, s1Lp);

        TextView btnDnsQuick = makeRedesignedButton("DNS: " + dnsManager.getSavedHost(), 11f);
        themedHubButtons.add(btnDnsQuick);
        btnDnsQuick.setOnClickListener(v -> FeatureDialogs.showPrivateDnsDialog(this, dnsManager, null));
        botRow.addView(btnDnsQuick, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        musicPageRefs.add(ref);
        return container;
    }

    private void addAssistantQuickChip(LinearLayout row, String label, final String cmdOrSpecial, boolean gapRight) {
        TextView btn = makeActionChip(label);
        btn.setPadding(dp(4), dp(7), dp(4), dp(7));
        themedHubButtons.add(btn);
        btn.setOnClickListener(v -> {
            if ("__SETTINGS__".equals(cmdOrSpecial)) {
                FeatureDialogs.showVoiceAssistantDialog(this, voiceAssistant, this::pushPhoneConfigToPc);
            } else {
                voiceAssistant.submitTextCommand(cmdOrSpecial, false);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (gapRight) lp.rightMargin = dp(4);
        row.addView(btn, lp);
    }

    private View buildCodeWidgetPage(WorkspaceConfig.WorkspacePage cfg, int pageIndex) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(8), dp(8), dp(8), dp(8));
        styledSurfaceCards.add(container);

        CodeWorkspaceView cw = new CodeWorkspaceView(this, cfg.title, cfg.htmlCode, new CodeWorkspaceView.BridgeHost() {
            @Override public void onJsSetColor(String hex) {
                try {
                    String h = hex.startsWith("#") ? hex.substring(1) : hex;
                    int v = Integer.parseInt(h, 16);
                    onColorDetermined((v >> 16) & 0xFF, (v >> 8) & 0xFF, v & 0xFF, true);
                } catch (Exception ignored) {}
            }
            @Override public void onJsOpenApp(String pkg) { RemoteAppLauncher.launchTarget(MainActivity.this, "open_app", pkg); }
            @Override public void onJsWakeAssistant() { voiceAssistant.triggerManualActivation(); }
            @Override public void onJsAskCommand(String text) { voiceAssistant.submitTextCommand(text, false); }
            @Override public void onJsTogglePcSpeaker() { if (audioPlayer != null) audioPlayer.toggleStreaming(); }
            @Override public void onJsAdjustVolume(int delta) {
                if (pcSyncClient != null) new Thread(() -> pcSyncClient.adjustPcVolumeBlocking(delta, true)).start();
            }
        });
        activeCodeViews.add(cw);
        pageCodeViewMap.put(pageIndex, cw);
        container.addView(cw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return container;
    }

    private View buildWeatherPage(WorkspaceConfig.WorkspacePage cfg) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(14), dp(12), dp(14), dp(12));
        styledSurfaceCards.add(container);

        WeatherScreenViewRef ref = new WeatherScreenViewRef();

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        container.addView(topRow);

        ref.cityBtn = makeRedesignedButton(weatherController.getCityName() + " v", 13f);
        ref.cityBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        themedHubButtons.add(ref.cityBtn);
        ref.cityBtn.setOnClickListener(v -> SettingsDialogs.showCityPickerDialog(
                this, weatherController, () -> refreshWeatherData(true)));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.rightMargin = dp(8);
        topRow.addView(ref.cityBtn, cLp);

        TextView btnRefresh = makeRedesignedButton("↻ Обновить", 12f);
        btnRefresh.setPadding(dp(12), dp(8), dp(12), dp(8));
        themedHubButtons.add(btnRefresh);
        btnRefresh.setOnClickListener(v -> refreshWeatherData(true));
        topRow.addView(btnRefresh);

        topRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        ref.metaBadge = new TextView(this);
        ref.metaBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        themedSecondaryTexts.add(ref.metaBadge);
        topRow.addView(ref.metaBadge);

        if (cfg.showMiniClock) topRow.addView(makeMiniClockView());

        LinearLayout midRow = new LinearLayout(this);
        midRow.setOrientation(LinearLayout.HORIZONTAL);
        midRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        mLp.topMargin = dp(8);
        mLp.bottomMargin = dp(8);
        container.addView(midRow, mLp);

        LinearLayout leftHero = new LinearLayout(this);
        leftHero.setOrientation(LinearLayout.HORIZONTAL);
        leftHero.setGravity(Gravity.CENTER_VERTICAL);
        leftHero.setPadding(dp(16), dp(10), dp(16), dp(10));
        styledSubCards.add(leftHero);
        LinearLayout.LayoutParams lhLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f);
        lhLp.rightMargin = dp(10);
        midRow.addView(leftHero, lhLp);

        ref.bigVectorIcon = new Md3IconDrawer.AnimatedIconView(this);
        ref.bigVectorIcon.configure(Md3IconDrawer.KEY_WEATHER, workspaceConfig.iconStyle, workspaceConfig.iconAnimStyle, 0xFF7CEEFF, isUltraEco());
        liveAnimatedIcons.add(ref.bigVectorIcon);
        LinearLayout.LayoutParams biLp = new LinearLayout.LayoutParams(
                dp(Math.max(36, workspaceConfig.iconWidthDp * 2)),
                dp(Math.max(36, workspaceConfig.iconHeightDp * 2)));
        biLp.rightMargin = dp(12);
        leftHero.addView(ref.bigVectorIcon, biLp);

        ref.bigIcon = null;

        LinearLayout tempCol = new LinearLayout(this);
        tempCol.setOrientation(LinearLayout.VERTICAL);
        leftHero.addView(tempCol);

        ref.bigTemp = new TextView(this);
        ref.bigTemp.setText("--°");
        ref.bigTemp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f);
        ref.bigTemp.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        themedPrimaryTexts.add(ref.bigTemp);
        tempCol.addView(ref.bigTemp);

        ref.condText = new TextView(this);
        ref.condText.setText("Загрузка погоды...");
        ref.condText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        themedSecondaryTexts.add(ref.condText);
        tempCol.addView(ref.condText);

        LinearLayout rightStats = new LinearLayout(this);
        rightStats.setOrientation(LinearLayout.VERTICAL);
        rightStats.setGravity(Gravity.CENTER_VERTICAL);
        rightStats.setPadding(dp(14), dp(10), dp(14), dp(10));
        styledSubCards.add(rightStats);
        midRow.addView(rightStats, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.9f));

        ref.statsText = new TextView(this);
        ref.statsText.setText("Ощущается: --°\nВлажность: --%\nВетер: -- км/ч");
        ref.statsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        ref.statsText.setLineSpacing(dp(4), 1f);
        themedPrimaryTexts.add(ref.statsText);
        rightStats.addView(ref.statsText);

        ref.forecastRow = new LinearLayout(this);
        ref.forecastRow.setOrientation(LinearLayout.HORIZONTAL);
        container.addView(ref.forecastRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        weatherScreenRefs.add(ref);
        return container;
    }

    private View buildControlsHubPage(WorkspaceConfig.WorkspacePage cfg) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(14), dp(12), dp(14), dp(12));
        styledSurfaceCards.add(container);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        container.addView(hdr);

        TextView title = new TextView(this);
        title.setText(cfg.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        themedPrimaryTexts.add(title);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnEditHere = makeRedesignedButton("Дизайн и Экраны", 11.5f);
        btnEditHere.setPadding(dp(12), dp(6), dp(12), dp(6));
        themedHubButtons.add(btnEditHere);
        btnEditHere.setOnClickListener(v -> openMainSettings());
        hdr.addView(btnEditHere);

        if (cfg.showMiniClock) hdr.addView(makeMiniClockView());

        LinearLayout g1 = new LinearLayout(this);
        g1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams g1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        g1Lp.topMargin = dp(8);
        container.addView(g1, g1Lp);

        addHubCardButton(g1, Md3IconDrawer.KEY_ALARM, "Будильники", "Расписание и сигнал", v -> openAlarmsDialog(), true);
        addHubCardButton(g1, Md3IconDrawer.KEY_TIMER, "Таймеры", "Обратный отсчёт", v -> openTimersDialog(), true);
        addHubCardButton(g1, Md3IconDrawer.KEY_NIGHT, "Ночной режим", "2 графика + датчик", v -> openNightModeDialog(), true);
        addHubCardButton(g1, Md3IconDrawer.KEY_DNS, "Частный DNS", dnsManager.getSavedHost(), v -> FeatureDialogs.showPrivateDnsDialog(this, dnsManager, this::pushPhoneConfigToPc), false);

        LinearLayout g2 = new LinearLayout(this);
        g2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams g2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        g2Lp.topMargin = dp(8);
        container.addView(g2, g2Lp);

        addHubCardButton(g2, Md3IconDrawer.KEY_BLE, "BLE (до 6)", bleStripController.getSelectedName(), v -> openBluetoothPickerDialog(), true);
        addHubCardButton(g2, Md3IconDrawer.KEY_VOICE, "Gemini AI", "Модель и голос", v -> FeatureDialogs.showVoiceAssistantDialog(this, voiceAssistant, this::pushPhoneConfigToPc), true);
        addHubCardButton(g2, Md3IconDrawer.KEY_POWER, "Питание", powerMode.label, v -> showPowerDialog(), true);
        addHubCardButton(g2, Md3IconDrawer.KEY_PC, "ПК / Wi-Fi IP", "Настройка ADB/LAN", v -> showPcIpDialog(), false);

        if (cfg.showQuickPalette) {
            LinearLayout swRow = new LinearLayout(this);
            swRow.setOrientation(LinearLayout.HORIZONTAL);
            swRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            swLp.topMargin = dp(8);
            container.addView(swRow, swLp);

            int[][] quickColors = new int[][]{{0, 229, 255}, {124, 77, 255}, {255, 42, 133}, {0, 230, 118}, {255, 145, 0}};
            String[] names = new String[]{"Лёд", "Неон", "Кибер", "Сияние", "Янтарь"};
            for (int i = 0; i < quickColors.length; i++) {
                final int[] c = quickColors[i];
                TextView btn = makeRedesignedButton(names[i], 11f);
                btn.setPadding(dp(6), dp(7), dp(6), dp(7));
                themedHubButtons.add(btn);
                btn.setOnClickListener(v -> onColorDetermined(c[0], c[1], c[2], true));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i < quickColors.length - 1) bp.rightMargin = dp(5);
                swRow.addView(btn, bp);
            }
        }

        btnHubPcResumed = makeRedesignedButton("Компьютер снова включён", 12.5f);
        btnHubPcResumed.setVisibility((pcResumeHold && (nightModeController == null || !nightModeController.isNightActive()))
                ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams hpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hpLp.topMargin = dp(8);
        btnHubPcResumed.setOnClickListener(v -> resumeScanningAfterNight());
        container.addView(btnHubPcResumed, hpLp);

        return container;
    }

    private View buildSystemMonitorPage(WorkspaceConfig.WorkspacePage cfg) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(14), dp(16), dp(14));
        styledSurfaceCards.add(container);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        container.addView(hdr);

        TextView title = new TextView(this);
        title.setText(cfg.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        themedPrimaryTexts.add(title);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (cfg.showMiniClock) hdr.addView(makeMiniClockView());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        styledSubCards.add(card);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        cLp.topMargin = dp(10);
        container.addView(card, cLp);

        sysMonitorInfoView = new TextView(this);
        sysMonitorInfoView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        sysMonitorInfoView.setLineSpacing(dp(4), 1f);
        themedPrimaryTexts.add(sysMonitorInfoView);
        card.addView(sysMonitorInfoView);
        updateSystemMonitorText();

        return container;
    }

    private View buildCustomBoardPage(WorkspaceConfig.WorkspacePage cfg) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(14), dp(16), dp(14));
        styledSurfaceCards.add(container);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        container.addView(hdr);

        TextView title = new TextView(this);
        title.setText(cfg.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        themedPrimaryTexts.add(title);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (cfg.showMiniClock) hdr.addView(makeMiniClockView());

        LinearLayout noteCard = new LinearLayout(this);
        noteCard.setOrientation(LinearLayout.VERTICAL);
        noteCard.setGravity(Gravity.CENTER_VERTICAL);
        noteCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        styledSubCards.add(noteCard);
        LinearLayout.LayoutParams ncLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        ncLp.topMargin = dp(10);
        container.addView(noteCard, ncLp);

        TextView noteTxt = new TextView(this);
        noteTxt.setText(cfg.noteText.isEmpty()
                ? "Пользовательский экран. Откройте Настройки -> Экраны для редактирования."
                : cfg.noteText);
        noteTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        themedPrimaryTexts.add(noteTxt);
        noteCard.addView(noteTxt);

        return container;
    }

    private void addHubCardButton(
            LinearLayout row, String iconKey, String title, String sub, View.OnClickListener listener, boolean rightGap) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(8), dp(12), dp(8));
        styledSubCards.add(card);

        LinearLayout topHdr = new LinearLayout(this);
        topHdr.setOrientation(LinearLayout.HORIZONTAL);
        topHdr.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(topHdr);

        Md3IconDrawer.AnimatedIconView iv = new Md3IconDrawer.AnimatedIconView(this);
        int wDp = Math.max(16, Math.min(54, workspaceConfig.iconWidthDp));
        int hDp = Math.max(16, Math.min(54, workspaceConfig.iconHeightDp));
        iv.configure(iconKey, workspaceConfig.iconStyle, workspaceConfig.iconAnimStyle, 0xFF7CEEFF, isUltraEco());
        liveAnimatedIcons.add(iv);
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(wDp), dp(hDp));
        ivLp.rightMargin = dp(8);
        topHdr.addView(iv, ivLp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        themedPrimaryTexts.add(t);
        topHdr.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        themedSecondaryTexts.add(s);
        card.addView(s);

        card.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (rightGap) lp.rightMargin = dp(8);
        row.addView(card, lp);
    }

    private TextView makeMiniClockView() {
        TextView mc = new TextView(this);
        mc.setText(fmtMiniClock.format(new Date()));
        mc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        mc.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        mc.setPadding(dp(10), dp(3), dp(6), dp(3));
        themedMiniClocks.add(mc);
        return mc;
    }

    private void onPcStateSynced(PcSyncClient.SyncStateSnapshot s) {
        // 1. Apply Gemini key, model & wake words pushed from PC
        if (!s.geminiApiKey.isEmpty() && !s.geminiApiKey.equals(voiceAssistant.getGeminiApiKey())) {
            voiceAssistant.setGeminiApiKey(s.geminiApiKey);
        }
        if (!s.geminiModel.isEmpty() && !GeminiVoiceClient.sanitizeModelId(s.geminiModel).equals(voiceAssistant.getGeminiModel())) {
            voiceAssistant.setGeminiModel(s.geminiModel);
        }
        if (!s.wakeWords.isEmpty() && !s.wakeWords.equals(voiceAssistant.getWakeWordsCsv())) {
            voiceAssistant.setWakeWordsCsv(s.wakeWords);
        }

        // 2. Apply PC config changes if ConfigVersion bumped on PC
        if (s.configVersion != lastPcSyncCfgVersion) {
            boolean firstSync = (lastPcSyncCfgVersion == -1);
            lastPcSyncCfgVersion = s.configVersion;

            if (!firstSync) {
                boolean visChanged = false;
                boolean rebuildNeeded = false;
                WorkspaceConfig.UiDesignStyle ds = WorkspaceConfig.UiDesignStyle.fromName(s.designStyle);
                if (!s.designStyle.isEmpty() && ds != workspaceConfig.designStyle) {
                    workspaceConfig.designStyle = ds;
                    visChanged = true;
                }
                Md3IconDrawer.IconStyle is = Md3IconDrawer.IconStyle.fromName(s.iconStyle);
                if (!s.iconStyle.isEmpty() && is != workspaceConfig.iconStyle) {
                    workspaceConfig.iconStyle = is;
                    rebuildNeeded = true;
                }
                if (s.iconWidthDp >= 16 && s.iconHeightDp >= 16
                        && (s.iconWidthDp != workspaceConfig.iconWidthDp || s.iconHeightDp != workspaceConfig.iconHeightDp)) {
                    workspaceConfig.iconWidthDp = s.iconWidthDp;
                    workspaceConfig.iconHeightDp = s.iconHeightDp;
                    rebuildNeeded = true;
                }
                if (!s.fontPreset.isEmpty()) {
                    FontManager.FontPreset fp = FontManager.FontPreset.fromName(s.fontPreset);
                    if (fp != workspaceConfig.fontPreset) { workspaceConfig.fontPreset = fp; visChanged = true; }
                }
                if (s.fontSizeScalePct >= 75 && s.fontSizeScalePct != workspaceConfig.fontSizeScalePct) {
                    workspaceConfig.fontSizeScalePct = s.fontSizeScalePct;
                    visChanged = true;
                }
                if (visChanged || rebuildNeeded) workspaceConfig.saveSettings();
                WorkspaceConfig.SyncSourceMode sm = WorkspaceConfig.SyncSourceMode.fromName(s.syncSourceMode);
                if (!s.syncSourceMode.isEmpty() && sm != workspaceConfig.syncSourceMode) {
                    setSyncSourceMode(sm, false);
                }
                if (rebuildNeeded) {
                    int cur = workspacePager != null ? workspacePager.getCurrentPage() : 0;
                    rebuildWorkspacePages(cur);
                } else if (visChanged) {
                    applyPaletteVisuals(currentPalette);
                }
            }

            if (s.workspacesJson != null && workspaceConfig.mergeRemoteCodeWorkspaces(s.workspacesJson)) {
                int cur = workspacePager != null ? workspacePager.getCurrentPage() : 0;
                rebuildWorkspacePages(cur);
            }
        }

        // 3. Execute remote launcher / DNS commands from PC
        for (PcSyncClient.RemoteCommand cmd : s.commands) {
            if ("open_settings".equals(cmd.action) || "open_app".equals(cmd.action)) {
                RemoteAppLauncher.launchTarget(this, cmd.action, cmd.target);
            } else if ("set_dns".equals(cmd.action)) {
                boolean en = !"off".equalsIgnoreCase(cmd.target);
                dnsManager.applyDnsAsync(en ? cmd.target : dnsManager.getSavedHost(), en, null);
            } else if ("toggle_pc_audio".equals(cmd.action)) {
                if (audioPlayer != null) audioPlayer.toggleStreaming();
            } else if ("sync_token".equals(cmd.action)) {
                voiceAssistant.setGeminiApiKey(cmd.target);
                if (!cmd.extra.isEmpty()) voiceAssistant.setWakeWordsCsv(cmd.extra);
            } else if ("set_gemini_model".equals(cmd.action)) {
                voiceAssistant.setGeminiModel(cmd.target);
            }
        }

        // 4. Update Music & Voice Screen widgets
        String trackLine = s.playingTitle.isEmpty()
                ? "Сейчас играет: (тишина / ожидание плеера)"
                : (s.playingArtist.isEmpty() ? s.playingTitle : (s.playingArtist + " — " + s.playingTitle));
        for (MusicVoicePageRef r : musicPageRefs) {
            if (r.trackTitle != null) r.trackTitle.setText(trackLine);
            if (r.trackMeta != null) {
                r.trackMeta.setText(String.format(Locale.US, "Приложение: %s • Громкость ПК: %d%% • OpenRGB: %d",
                        s.playingApp, s.pcVolume, s.openRgbCount));
            }
            if (r.barBass != null) r.barBass.setProgress(s.bass);
            if (r.barMid != null) r.barMid.setProgress(s.mid);
            if (r.barHigh != null) r.barHigh.setProgress(s.high);
            if (r.btnSource != null) r.btnSource.setText(workspaceConfig.syncSourceMode.shortLabel);
        }

        // 5. When in PC_MUSIC or OPENRGB_BLE mode (Camera scanning OFF!), apply color directly from PC/OpenRGB
        if (workspaceConfig.syncSourceMode != WorkspaceConfig.SyncSourceMode.CAMERA && !isScanningBlocked()) {
            applyNonCameraSyncColor(s.r, s.g, s.b,
                    workspaceConfig.syncSourceMode == WorkspaceConfig.SyncSourceMode.PC_MUSIC
                            ? "Музыка ПК (" + s.playingApp + ")"
                            : "OpenRGB / Nollie (" + s.openRgbCount + ")");
        }
    }

    private void applyNonCameraSyncColor(int r, int g, int b, String statusTxt) {
        if (r == lastDetectedR && g == lastDetectedG && b == lastDetectedB && statusLineView != null) {
            statusLineView.setText(statusTxt + " • " + formatHex(r, g, b));
            return;
        }
        lastDetectedR = r;
        lastDetectedG = g;
        lastDetectedB = b;
        hasDetectedSample = true;
        int argb = Color.rgb(r, g, b);
        String hex = formatHex(r, g, b);
        if (hexBadgeView != null) hexBadgeView.setText(hex);
        if (ledView != null) ledView.setLedState(argb, true);
        if (ledTitleView != null) ledTitleView.setText("LED " + hex);
        if (statusLineView != null) statusLineView.setText(statusTxt + " • " + hex);
        if (!isNightMutingCamera() && !isUltraEco()) {
            ledController.applyColor(r, g, b, false);
        } else if (isUltraEco()) {
            ledController.turnOff();
        }
        bleStripController.setColor(r, g, b);
        animateToColor(r, g, b);
    }

    private void updateVoiceUiState(VoiceAssistantController.State state, float level, String transcript, String reply) {
        boolean isActive = (state == VoiceAssistantController.State.WAKING
                || state == VoiceAssistantController.State.LISTENING
                || state == VoiceAssistantController.State.THINKING
                || state == VoiceAssistantController.State.SPEAKING);

        Md3Palette p = getEffectivePalette(currentPalette);
        for (MusicVoicePageRef r : musicPageRefs) {
            if (r.orb != null) {
                r.orb.configureMotion(workspaceConfig.orbAnimStyle, isUltraEco());
                r.orb.setAppearance(p.primary);
                r.orb.setActiveState(isActive, level);
            }
            if (r.assistantState != null) r.assistantState.setText(state.label);
            if (r.assistantReply != null && reply != null && !reply.isEmpty()) r.assistantReply.setText(reply);
        }

        if (voiceOverlay != null) {
            mainHandler.removeCallbacks(hideVoiceOverlayRunnable);
            if (isActive || (reply != null && !reply.isEmpty() && state != VoiceAssistantController.State.IDLE)) {
                voiceOverlay.setVisibility(View.VISIBLE);
                overlayVoiceOrb.configureMotion(workspaceConfig.orbAnimStyle, isUltraEco());
                overlayVoiceOrb.setAppearance(p.primary);
                overlayVoiceOrb.setActiveState(isActive, level);
                overlayVoiceState.setText(voiceAssistant.getGeminiModel() + " • " + state.label);
                overlayVoiceState.setTextColor(p.primary);
                overlayVoiceTranscript.setText(transcript == null || transcript.isEmpty() ? "" : ("Вы: «" + transcript + "»"));
                overlayVoiceTranscript.setTextColor(p.onSurfaceVariant);
                overlayVoiceReply.setText(reply == null ? "" : reply);
                overlayVoiceReply.setTextColor(p.onSurface);
                if (!isActive) mainHandler.postDelayed(hideVoiceOverlayRunnable, 4500L);
            } else if (voiceOverlay.getVisibility() == View.VISIBLE) {
                mainHandler.postDelayed(hideVoiceOverlayRunnable, 4200L);
            }
        }
    }

    private void cycleSyncSourceMode() {
        WorkspaceConfig.SyncSourceMode[] vals = WorkspaceConfig.SyncSourceMode.values();
        WorkspaceConfig.SyncSourceMode next = vals[(workspaceConfig.syncSourceMode.ordinal() + 1) % vals.length];
        setSyncSourceMode(next, true);
    }

    private void setSyncSourceMode(WorkspaceConfig.SyncSourceMode next, boolean syncToPc) {
        workspaceConfig.syncSourceMode = next;
        workspaceConfig.saveSettings();
        if (next == WorkspaceConfig.SyncSourceMode.CAMERA && !isScanningBlocked()) {
            lastScanElapsedMs = 0L;
            startCameraPipeline();
        } else {
            mainHandler.removeCallbacks(ultraWakeRunnable);
            stopCameraPipeline(false);
        }
        if (pcSyncClient != null) {
            pcSyncClient.setFastPollMode(next != WorkspaceConfig.SyncSourceMode.CAMERA
                    || (audioPlayer != null && audioPlayer.isStreaming()));
        }
        if (syncToPc) pushPhoneConfigToPc();
        syncToggleLabels();
    }

    private void pushPhoneConfigToPc() {
        if (pcSyncClient == null || workspaceConfig == null) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("designStyle", workspaceConfig.designStyle.name());
            obj.put("syncSourceMode", workspaceConfig.syncSourceMode.name());
            obj.put("iconStyle", workspaceConfig.iconStyle.name());
            obj.put("iconWidthDp", workspaceConfig.iconWidthDp);
            obj.put("iconHeightDp", workspaceConfig.iconHeightDp);
            obj.put("fontPreset", workspaceConfig.fontPreset.name());
            obj.put("fontSizeScalePct", workspaceConfig.fontSizeScalePct);
            obj.put("privateDnsHost", dnsManager.getSavedHost());
            obj.put("privateDnsEnabled", dnsManager.isEnabled());
            obj.put("wakeWords", voiceAssistant.getWakeWordsCsv());
            obj.put("geminiApiKey", voiceAssistant.getGeminiApiKey());
            obj.put("geminiModel", voiceAssistant.getGeminiModel());
            pcSyncClient.pushConfigToPcAsync(obj);
        } catch (Exception ignored) {}
    }

    private void refreshWeatherData(boolean force) {
        if (weatherController == null) return;
        weatherController.refreshWeatherAsync(force, (data, err) -> bindAllWeatherViews());
    }

    private void bindAllWeatherViews() {
        if (weatherController == null) return;
        WeatherController.WeatherData d = weatherController.getLatestData();
        if (d == null) return;

        Md3Palette p = getEffectivePalette(currentPalette);
        boolean amoled = isUiAmoled();
        int subCardFill = amoled ? 0xFF0A0A0D : p.surfaceContainerHigh;

        for (WeatherScreenViewRef ref : weatherScreenRefs) {
            if (ref.cityBtn != null) ref.cityBtn.setText(d.cityName + " v");
            if (ref.metaBadge != null) ref.metaBadge.setText(d.sourceTag + " • " + d.updatedTime);
            if (ref.bigVectorIcon != null) {
                ref.bigVectorIcon.configure(
                        WeatherController.iconForWmoCode(d.weatherCode, d.isDay),
                        workspaceConfig.iconStyle, workspaceConfig.iconAnimStyle, p.primary, isUltraEco());
            }
            if (ref.bigTemp != null) ref.bigTemp.setText(d.weatherCode < 0 ? "--°" : (Math.round(d.tempC) + "°C"));
            if (ref.condText != null) ref.condText.setText(WeatherController.describeWmoCode(d.weatherCode, d.isDay)
                    + (d.region.isEmpty() ? "" : " • " + d.region));
            if (ref.statsText != null) {
                ref.statsText.setText(d.weatherCode < 0
                        ? "Выберите город или проверьте сеть"
                        : String.format(Locale.US, "Ощущается: %d°C\nВлажность: %d%%\nВетер: %.0f км/ч",
                                Math.round(d.feelsLikeC), d.humidityPct, d.windKmh));
            }
            if (ref.forecastRow != null) {
                ref.forecastRow.removeAllViews();
                List<WeatherController.DailyForecast> days = d.daily;
                for (int i = 0; i < days.size(); i++) {
                    WeatherController.DailyForecast df = days.get(i);
                    LinearLayout card = new LinearLayout(this);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setGravity(Gravity.CENTER);
                    card.setPadding(dp(8), dp(6), dp(8), dp(6));
                    styleCard(card, subCardFill, p.outlineVariant, 16f);

                    TextView td = new TextView(this);
                    td.setText(df.dayLabel + " (" + WeatherController.shortBadgeForWmoCode(df.weatherCode, true) + ")");
                    td.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    td.setTextColor(p.onSurface);
                    td.setGravity(Gravity.CENTER);
                    card.addView(td);

                    TextView tt = new TextView(this);
                    tt.setText(Math.round(df.minC) + "° / " + Math.round(df.maxC) + "°");
                    tt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    tt.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    tt.setTextColor(p.primary);
                    tt.setGravity(Gravity.CENTER);
                    card.addView(tt);

                    LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    if (i < days.size() - 1) dpLp.rightMargin = dp(6);
                    ref.forecastRow.addView(card, dpLp);
                }
            }
        }
    }

    private void setDrawerExpanded(boolean expand, boolean animate) {
        drawerExpanded = expand;
        mainHandler.removeCallbacks(autoCollapseDrawerRunnable);
        if (expand && workspaceConfig != null && workspaceConfig.autoCollapseDrawer) {
            mainHandler.postDelayed(autoCollapseDrawerRunnable, 15_000L);
        }
        if (btnExpandDrawer != null) {
            btnExpandDrawer.setText(expand ? "Свернуть кнопки  ^" : "Все кнопки  v");
        }
        if (buttonsDrawer == null) return;
        buttonsDrawer.animate().cancel();
        if (!animate || isUltraEco()) {
            buttonsDrawer.setVisibility(expand ? View.VISIBLE : View.GONE);
            buttonsDrawer.setAlpha(expand ? 1f : 0f);
            buttonsDrawer.setTranslationY(0f);
            return;
        }
        if (expand) {
            buttonsDrawer.setVisibility(View.VISIBLE);
            buttonsDrawer.setAlpha(0f);
            buttonsDrawer.setTranslationY(dp(14));
            buttonsDrawer.animate().alpha(1f).translationY(0f).setDuration(240L)
                    .setInterpolator(new DecelerateInterpolator()).setListener(null).start();
        } else {
            buttonsDrawer.animate().alpha(0f).translationY(dp(10)).setDuration(180L)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(Animator animation) {
                            if (!drawerExpanded && buttonsDrawer != null) {
                                buttonsDrawer.setVisibility(View.GONE);
                                buttonsDrawer.setTranslationY(0f);
                            }
                        }
                    }).start();
        }
    }

    private void bumpDrawerTimer() {
        mainHandler.removeCallbacks(autoCollapseDrawerRunnable);
        if (drawerExpanded && workspaceConfig != null && workspaceConfig.autoCollapseDrawer) {
            mainHandler.postDelayed(autoCollapseDrawerRunnable, 15_000L);
        }
    }

    private void updateSystemMonitorText() {
        if (sysMonitorInfoView == null) return;
        SystemPowerManager.BatterySnapshot bat = SystemPowerManager.readBattery(this);
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        sysMonitorInfoView.setText(String.format(Locale.US,
                "Версия: MD3 Ambient Sync v2.2.0\n"
                        + "Дизайн: %s • Иконки: %s (%dx%ddp)\n"
                        + "Шрифт: %s (%d%%) • Источник: %s\n"
                        + "Питание: %s • %s (CPU cap %d МГц)\n"
                        + "Частный DNS: %s (%s)\n"
                        + "LED драйвер: %s • BLE: %s\n"
                        + "ПК-канал: %s • Память: %d/%d МБ",
                workspaceConfig.designStyle.label,
                workspaceConfig.iconStyle.label, workspaceConfig.iconWidthDp, workspaceConfig.iconHeightDp,
                workspaceConfig.fontPreset.label, workspaceConfig.fontSizeScalePct,
                workspaceConfig.syncSourceMode.label,
                bat.formatCompact(), powerMode.label, powerMode.cpuMaxFreqKhz / 1000,
                dnsManager.readSystemDnsMode(),
                dnsManager.readSystemDnsSpecifier().isEmpty() ? "-" : dnsManager.readSystemDnsSpecifier(),
                isUltraEco() ? "ВЫКЛ (Ультра)" : (ledController.isRootSysfsEnabled() ? "Root sysfs RGB" : "Notification"),
                bleStripController.getSelectedName(),
                pcConnectedFlag ? "Подключён" : "Ожидание",
                usedMb, maxMb));
    }

    private TextView makePillTextView(String text, float sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.create("sans-serif-medium", bold ? Typeface.BOLD : Typeface.NORMAL));
        tv.setPadding(dp(8), dp(5), dp(8), dp(5));
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        return tv;
    }

    private TextView makeRedesignedButton(String text, float sp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(12), dp(9), dp(12), dp(9));
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        return tv;
    }

    private TextView makeActionChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.6f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(2), dp(7), dp(2), dp(7));
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        return tv;
    }

    private void addWeightedChip(LinearLayout row, TextView chip, boolean rightGap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rightGap) lp.rightMargin = dp(5);
        row.addView(chip, lp);
    }

    private boolean isUiAmoled() {
        boolean nightOn = nightModeController != null && nightModeController.isNightActive();
        if (nightOn) return true;
        if (powerMode == SystemPowerManager.PowerMode.ECO || isUltraEco()) {
            return true;
        }
        return powerMode.amoledBlack
                && (workspaceConfig == null || workspaceConfig.designStyle != WorkspaceConfig.UiDesignStyle.LIQUID_GLASS);
    }

    private void styleCard(View v, int fill, int stroke, float radiusDp) {
        if (v == null) return;
        Md3Palette p = getEffectivePalette(currentPalette);
        boolean lg = workspaceConfig != null && workspaceConfig.designStyle == WorkspaceConfig.UiDesignStyle.LIQUID_GLASS;
        boolean amoled = isUiAmoled();
        boolean noBorders = isUltraEco();
        int glassPct = workspaceConfig != null ? workspaceConfig.glassIntensityPct : 78;
        v.setBackground(ExpressiveViews.LiquidGlassHelper.buildSurfaceDrawable(
                fill, stroke, p.primary, dp(radiusDp), noBorders ? 0f : dp(1), lg, amoled, glassPct, noBorders));
    }

    private void styleChip(TextView tv, int fill, int textColor, int stroke) {
        if (tv == null) return;
        Md3Palette p = getEffectivePalette(currentPalette);
        boolean lg = workspaceConfig != null && workspaceConfig.designStyle == WorkspaceConfig.UiDesignStyle.LIQUID_GLASS;
        boolean amoled = isUiAmoled();
        boolean noBorders = isUltraEco();
        int glassPct = workspaceConfig != null ? workspaceConfig.glassIntensityPct : 78;
        tv.setBackground(ExpressiveViews.LiquidGlassHelper.buildSurfaceDrawable(
                fill, stroke, p.primary, dp(16), noBorders ? 0f : dp(1), lg, amoled, glassPct, noBorders));
        tv.setTextColor(textColor);
    }

    private Md3Palette getEffectivePalette(Md3Palette base) {
        if (nightModeController != null && nightModeController.isNightActive() && nightModeController.warmPalette) {
            return Md3Palette.nightWarmPalette();
        }
        return base;
    }

    private float getEffectiveBrightness() {
        if (nightModeController != null && nightModeController.isNightActive()) return nightModeController.nightBrightness;
        if (customBrightnessEnabled) return customBrightnessValue;
        return powerMode.screenBrightness;
    }

    private boolean isNightMutingCamera() {
        return nightModeController != null && nightModeController.isNightActive() && nightModeController.muteLightsAndCam;
    }

    private boolean isScanningBlocked() {
        boolean nightOn = nightModeController != null && nightModeController.isNightActive();
        boolean nonCamSource = workspaceConfig != null && workspaceConfig.syncSourceMode != WorkspaceConfig.SyncSourceMode.CAMERA;
        return cameraPaused || pcResumeHold || nightOn || nonCamSource;
    }

    private void resumeScanningAfterNight() {
        pcResumeHold = false;
        prefs.edit().putBoolean("pc_resume_hold", false).apply();
        if (!isScanningBlocked()) {
            lastScanElapsedMs = 0L;
            burstFrameCount = 0;
            ultraSingleShotPending = powerMode.cameraSleepBetweenScans;
            startCameraPipeline();
        }
        if (ledController != null && hasDetectedSample && !isNightMutingCamera()) {
            ledController.applyColor(lastDetectedR, lastDetectedG, lastDetectedB, true);
        }
        syncToggleLabels();
    }

    private void applyNightModeTransition() {
        SystemPowerManager.applyWindowBrightness(getWindow(), getEffectiveBrightness());
        boolean nightOn = nightModeController != null && nightModeController.isNightActive();
        if (nightOn) {
            if (!pcResumeHold) {
                pcResumeHold = true;
                prefs.edit().putBoolean("pc_resume_hold", true).apply();
            }
            mainHandler.removeCallbacks(ultraWakeRunnable);
            stopCameraPipeline(false);
            if (isNightMutingCamera() && ledController != null) ledController.muteTemporarily();
            if (statusLineView != null) statusLineView.setText(nightModeController.getActiveReason() + " • скан выкл");
        } else if (pcResumeHold) {
            mainHandler.removeCallbacks(ultraWakeRunnable);
            stopCameraPipeline(false);
            if (statusLineView != null) statusLineView.setText("Цвет зафиксирован • нажмите кнопку ниже");
        } else if (!isScanningBlocked() && activityResumed) {
            lastScanElapsedMs = 0L;
            burstFrameCount = 0;
            ultraSingleShotPending = powerMode.cameraSleepBetweenScans;
            startCameraPipeline();
        }
        restartSnowTicker();
        syncToggleLabels();
    }

    private void restartSnowTicker() {
        mainHandler.removeCallbacks(snowTickRunnable);
        if (activityResumed && !isUltraEco()) {
            mainHandler.postDelayed(snowTickRunnable, powerMode == SystemPowerManager.PowerMode.NORMAL ? 95L : 185L);
        }
    }

    private void showAlertOverlay(boolean isAlarm, String title, String subtitle) {
        if (alertOverlay == null) return;
        alertTitleView.setText((isAlarm ? "Будильник: " : "Таймер: ") + title);
        alertSubView.setText(subtitle == null ? "" : subtitle);
        btnAlertSnooze.setText(isAlarm ? "+5 мин" : "+1 мин");
        alertOverlay.setVisibility(View.VISIBLE);
        applyPaletteVisuals(currentPalette);
    }

    private void hideAlertOverlay() {
        if (alertOverlay != null) alertOverlay.setVisibility(View.GONE);
    }

    private void styleStatusBadge(TextView badge, boolean connected) {
        if (badge == null) return;
        Md3Palette p = getEffectivePalette(currentPalette);
        boolean amoled = isUiAmoled();
        int bg = amoled ? (connected ? 0xFF101814 : 0xFF000000) : (connected ? p.primaryContainer : p.surfaceContainerHigh);
        styleChip(badge, bg, connected ? p.primary : p.onSurfaceVariant, connected ? p.primary : p.outlineVariant);
    }

    private void styleClockBackdropPlate(Md3Palette p, boolean amoled) {
        if (clockPlateView == null || workspaceConfig == null) return;
        if (!workspaceConfig.clockPlateEnabled) {
            clockPlateView.setBackground(null);
            return;
        }
        boolean noBorders = isUltraEco();
        boolean tintAmb = workspaceConfig.clockPlateTintedByAmbient;
        int sr = Color.red(p.seed), sg = Color.green(p.seed), sb = Color.blue(p.seed);
        int tintedMid = tintAmb
                ? Color.argb(amoled ? 232 : 210, Math.min(255, sr / 3 + 18), Math.min(255, sg / 3 + 22), Math.min(255, sb / 3 + 28))
                : (amoled ? 0xFF0F0E16 : p.surfaceContainer);
        int tintedTop = tintAmb
                ? Color.argb(amoled ? 236 : 218, Math.min(255, sr / 2 + 24), Math.min(255, sg / 2 + 28), Math.min(255, sb / 2 + 34))
                : 0xCC1B2638;
        int tintedBot = tintAmb
                ? Color.argb(amoled ? 228 : 204, Math.max(8, sr / 5 + 8), Math.max(8, sg / 5 + 10), Math.max(12, sb / 5 + 14))
                : 0xCC0D131E;

        boolean lg = workspaceConfig.designStyle == WorkspaceConfig.UiDesignStyle.LIQUID_GLASS;
        if (lg && !amoled) {
            clockPlateView.setBackground(ExpressiveViews.LiquidGlassHelper.buildSurfaceDrawable(
                    tintedMid, p.primary, p.seed, dp(workspaceConfig.clockPlateRadiusDp),
                    noBorders ? 0f : dp(1.5f), true, false, Math.min(100, workspaceConfig.glassIntensityPct + 10), noBorders));
            return;
        }
        float radius = workspaceConfig.clockPlateRadiusDp;
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(radius));
        switch (workspaceConfig.clockPlateStyle) {
            case NEON_GLOW:
                gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{tintedMid, tintedBot});
                gd.setCornerRadius(dp(radius));
                gd.setStroke(noBorders ? 0 : dp(2), p.primary);
                break;
            case GLASS_3D:
                gd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{tintedTop, tintedBot});
                gd.setCornerRadius(dp(radius));
                gd.setStroke(noBorders ? 0 : dp(1.5f), tintAmb ? p.primary : 0x88BCEEFF);
                break;
            case AMOLED_CLEAN:
                gd.setColor(tintAmb ? Color.argb(235, Math.min(48, sr / 6 + 6), Math.min(48, sg / 6 + 6), Math.min(54, sb / 6 + 8)) : 0xFF07070A);
                gd.setStroke(noBorders ? 0 : dp(1), p.outlineVariant);
                break;
            case TONAL_CARD:
            default:
                gd.setColor(tintedMid);
                gd.setStroke(noBorders ? 0 : dp(1.2f), p.primaryContainer);
                break;
        }
        clockPlateView.setBackground(gd);
    }

    private void applyPaletteVisuals(Md3Palette pBase) {
        Md3Palette p = getEffectivePalette(pBase);
        boolean nightOn = nightModeController != null && nightModeController.isNightActive();
        boolean amoled = isUiAmoled();
        boolean lg = workspaceConfig != null && workspaceConfig.designStyle == WorkspaceConfig.UiDesignStyle.LIQUID_GLASS;
        if (backdropView != null) {
            backdropView.setAmoledBlack(amoled);
            backdropView.setLiquidGlass(lg);
            backdropView.setSnowEnabled(workspaceConfig != null && workspaceConfig.winterSnowEnabled);
            backdropView.setColors(p.background, p.seed);
        }

        int cardLow = amoled ? 0xFF000000 : p.surfaceContainerLow;
        int cardMid = amoled ? 0xFF000000 : p.surfaceContainer;
        int pillFill = amoled ? 0xFF0B0A0F : p.secondaryContainer;
        int chipBase = amoled ? 0xFF0A0A0D : p.surfaceContainerHigh;
        int borderStroke = (workspaceConfig != null && workspaceConfig.theaterDimClockOnly) ? 0x1AFFFFFF : p.outlineVariant;

        styleCard(clockHeroCard, cardLow, borderStroke, 28f);
        styleClockBackdropPlate(p, amoled);
        styleCard(dateDayPill, pillFill, borderStroke, 20f);
        styleCard(sensorCard, cardMid, borderStroke, 24f);
        boolean noBorders = isUltraEco();
        if (voiceOverlay != null) {
            GradientDrawable vg = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{0xEC101E30, 0xF208101C});
            vg.setCornerRadius(dp(24));
            vg.setStroke(noBorders ? 0 : dp(1.5f), p.primary);
            voiceOverlay.setBackground(vg);
        }
        if (scanMediaBackdrop != null) {
            scanMediaBackdrop.setAppearance(p.seed, workspaceConfig.scanAnimStyle, noBorders);
        }
        if (clockView != null && workspaceConfig != null) {
            clockView.setClockTypeface(FontManager.resolveTypeface(this, workspaceConfig.fontPreset, Typeface.BOLD));
        }
        if (workspaceConfig != null && workspacePager != null) {
            FontManager.applyTypographyRecursively(workspacePager, this, workspaceConfig.fontPreset, workspaceConfig.fontSizeScalePct, false);
        }

        for (View v : styledSurfaceCards) styleCard(v, cardLow, borderStroke, 26f);
        for (View v : styledSubCards) styleCard(v, chipBase, borderStroke, 18f);
        for (TextView t : themedPrimaryTexts) t.setTextColor(p.onSurface);
        for (TextView t : themedSecondaryTexts) t.setTextColor(p.onSurfaceVariant);
        for (TextView t : themedMiniClocks) t.setTextColor(p.primary);
        for (TextView b : themedHubButtons) styleChip(b, p.primaryContainer, p.onPrimaryContainer, p.outlineVariant);

        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        float fontScale = workspaceConfig != null ? (workspaceConfig.fontSizeScalePct / 100f) : 1.0f;
        if (clockView != null) {
            clockView.setAppearance((landscape ? 52f : 50f) * fontScale, (landscape ? 44f : 42f) * fontScale,
                    p.onSurface, p.primary, p.onSurfaceVariant);
        }
        if (dayView != null) dayView.setTextColor(amoled ? p.primary : p.onSecondaryContainer);
        if (dateView != null) dateView.setTextColor(p.onSurfaceVariant);
        if (ledTitleView != null) ledTitleView.setTextColor(p.onSurfaceVariant);
        if (hexBadgeView != null) hexBadgeView.setTextColor(p.onSurface);
        if (statusLineView != null) statusLineView.setTextColor(p.onSurfaceVariant);
        if (sleepPlaceholderView != null) sleepPlaceholderView.setTextColor(p.primary);

        if (colorSwatchCircle != null) {
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(nightOn && nightModeController.muteLightsAndCam ? p.primary : p.seed);
            circle.setStroke(isUltraEco() ? 0 : dp(2), p.onSurface);
            colorSwatchCircle.setBackground(circle);
        }

        styleChip(btnTopAssistant, p.primaryContainer, p.onPrimaryContainer, p.primary);
        styleChip(btnTopSettings, p.secondaryContainer, p.onSecondaryContainer, p.primary);
        styleChip(batteryPillView, amoled ? 0xFF0A0A0D : p.surfaceContainerHigh, p.onSurface, p.outlineVariant);
        styleChip(btnExit, 0xFF4A1822, 0xFFFFB4AB, 0xFF93002A);
        styleChip(heroToolsBadge, amoled ? 0xFF100E16 : p.secondaryContainer, p.primary, p.outlineVariant);

        styleStatusBadge(bleStatusBadge, bleConnectedFlag);
        styleStatusBadge(pcStatusBadge, pcConnectedFlag);
        if (workspacePager != null) updatePageTabSelection(workspacePager.getCurrentPage());

        styleChip(btnPcResumed, p.primaryContainer, p.onPrimaryContainer, p.primary);
        styleChip(btnHubPcResumed, p.primaryContainer, p.onPrimaryContainer, p.primary);
        styleChip(btnSyncSource,
                workspaceConfig.syncSourceMode != WorkspaceConfig.SyncSourceMode.CAMERA ? p.primaryContainer : chipBase,
                p.onPrimaryContainer, p.primary);
        styleChip(btnExpandDrawer,
                drawerExpanded ? p.secondaryContainer : p.primaryContainer,
                drawerExpanded ? p.onSecondaryContainer : p.onPrimaryContainer, p.primary);

        styleChip(btnAnimStyle, amoled ? chipBase : p.primaryContainer, p.primary, p.primary);
        styleChip(btnCameraLens, chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnWbLock, fixedDaylightWb ? p.primaryContainer : chipBase, fixedDaylightWb ? p.onPrimaryContainer : p.onSurface, p.outlineVariant);
        styleChip(btnZone, analyzer.isFullFrameMode() ? p.primaryContainer : chipBase, analyzer.isFullFrameMode() ? p.onPrimaryContainer : p.onSurface, p.outlineVariant);
        styleChip(btnPowerMode, powerMode != SystemPowerManager.PowerMode.NORMAL ? p.primaryContainer : chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnCleanBg, chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnRootLed, ledController.isRootSysfsEnabled() ? p.primaryContainer : chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnPauseCam, cameraPaused ? p.primaryContainer : chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnAlarms, chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnTimers, chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnNightMode, nightOn ? p.primaryContainer : chipBase, nightOn ? p.primary : p.onSurface, p.outlineVariant);
        styleChip(btnBrightness, customBrightnessEnabled ? p.primaryContainer : chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnAlertSnooze, p.secondaryContainer, p.onSecondaryContainer, p.outlineVariant);
        styleChip(btnAlertStop, 0xFF93002A, 0xFFFFFFFF, 0xFFFFB4AB);
    }

    private long lastPaletteFrameMs = 0L;

    private void animateToColor(int r, int g, int b) {
        final Md3Palette start = currentPalette;
        final Md3Palette end = Md3Palette.fromSeed(r, g, b);
        if (isUltraEco()
                || (nightModeController != null && nightModeController.isNightActive())) {
            currentPalette = end;
            applyPaletteVisuals(currentPalette);
            bindAllWeatherViews();
            return;
        }
        if (paletteAnimator != null) paletteAnimator.cancel();

        lastPaletteFrameMs = 0L;
        paletteAnimator = ValueAnimator.ofFloat(0f, 1f);
        paletteAnimator.setDuration(280L);
        paletteAnimator.setInterpolator(new DecelerateInterpolator());
        paletteAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            long nowMs = SystemClock.uptimeMillis();
            long minStep = (powerMode == SystemPowerManager.PowerMode.NORMAL) ? 42L : 95L;
            if (t < 0.99f && (nowMs - lastPaletteFrameMs) < minStep) return;
            lastPaletteFrameMs = nowMs;
            currentPalette = Md3Palette.lerp(start, end, t);
            applyPaletteVisuals(currentPalette);
        });
        paletteAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                currentPalette = end;
                applyPaletteVisuals(currentPalette);
                bindAllWeatherViews();
            }
        });
        paletteAnimator.start();
    }

    private void updateClockAndCountdown() {
        Calendar cal = Calendar.getInstance();
        if (clockView != null) clockView.updateTime(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), cal.get(Calendar.SECOND));

        Date now = cal.getTime();
        String mini = fmtMiniClock.format(now);
        for (TextView mc : themedMiniClocks) mc.setText(mini);

        if (alarmTimerManager != null) alarmTimerManager.evaluateSecondTick(cal);
        if (nightModeController != null) nightModeController.evaluate(cal, true);

        if (dateView != null) dateView.setText(fmtDate.format(now));
        if (dayView != null) {
            String d = fmtDay.format(now);
            if (d.length() > 0) d = d.substring(0, 1).toUpperCase(ruLocale) + d.substring(1);
            dayView.setText(d);
        }

        if (batteryPillView != null) {
            SystemPowerManager.BatterySnapshot bat = SystemPowerManager.readBattery(this);
            batteryPillView.setText(bat.formatCompact() + " • " + powerMode.shortLabel);
        }

        // Push live JSON state to all CodeWorkspaces created on PC
        if (!activeCodeViews.isEmpty()) {
            try {
                PcSyncClient.SyncStateSnapshot pc = pcSyncClient != null ? pcSyncClient.getLatestState() : new PcSyncClient.SyncStateSnapshot();
                WeatherController.WeatherData wd = weatherController != null ? weatherController.getLatestData() : null;
                JSONObject st = new JSONObject();
                st.put("time", new SimpleDateFormat("HH:mm:ss", ruLocale).format(now));
                st.put("sec", cal.get(Calendar.SECOND));
                st.put("date", fmtDate.format(now));
                st.put("weather", wd != null && wd.weatherCode >= 0 ? (Math.round(wd.tempC) + "°C " + wd.cityName) : "Ожидание");
                st.put("colorHex", formatHex(lastDetectedR, lastDetectedG, lastDetectedB));
                st.put("syncSource", workspaceConfig.syncSourceMode.label);
                st.put("musicTitle", pc.playingTitle);
                st.put("musicArtist", pc.playingArtist);
                st.put("musicApp", pc.playingApp);
                st.put("pcVolume", pc.pcVolume);
                st.put("bass", pc.bass);
                st.put("mid", pc.mid);
                st.put("high", pc.high);
                st.put("openRgbCount", pc.openRgbCount);
                st.put("lastAssistantReply", voiceAssistant.getLastReply());
                for (CodeWorkspaceView cw : activeCodeViews) cw.pushLiveState(st);
            } catch (Exception ignored) {}
        }

        updateLiveToolsBadges(cal);
        if (sysMonitorInfoView != null && workspacePager != null) {
            List<WorkspaceConfig.WorkspacePage> ep = workspaceConfig.getEnabledPages();
            int cp = workspacePager.getCurrentPage();
            if (cp >= 0 && cp < ep.size() && ep.get(cp).type == WorkspaceConfig.ScreenType.SYSTEM_MONITOR) {
                updateSystemMonitorText();
            }
        }

        long nowMs = SystemClock.elapsedRealtime();
        if (statusLineView != null && !isScanningBlocked()) {
            if (!cleanupInfoBanner.isEmpty() && nowMs < cleanupInfoUntilMs) {
                statusLineView.setText(cleanupInfoBanner);
            } else if (lastScanElapsedMs > 0L) {
                long elapsed = nowMs - lastScanElapsedMs;
                int remSec = Math.max(0, (int) Math.ceil((powerMode.scanIntervalMs - elapsed) / 1000.0));
                statusLineView.setText("RGB(" + lastDetectedR + ", " + lastDetectedG + ", " + lastDetectedB + ") • скан " + remSec + "с");
            }
        }

        burnInStep++;
        if (clockHeroCard != null && workspaceConfig != null && workspaceConfig.burnInShiftEnabled && (burnInStep % 60) == 0) {
            int phase = (burnInStep / 60) % 4;
            clockHeroCard.setTranslationX((phase == 1) ? 2f : (phase == 3 ? -2f : 0f));
            clockHeroCard.setTranslationY((phase == 2) ? 2f : 0f);
        }
    }

    private void updateLiveToolsBadges(Calendar cal) {
        String timerText = alarmTimerManager != null ? alarmTimerManager.formatActiveTimerBadge() : "";
        String alarmText = alarmTimerManager != null ? alarmTimerManager.formatNextAlarmBadge(cal) : "";
        boolean nightOn = nightModeController != null && nightModeController.isNightActive();

        if (btnTimers != null) btnTimers.setText(timerText.isEmpty() ? "Таймер" : timerText);
        if (btnAlarms != null) btnAlarms.setText(alarmText.isEmpty() ? "Буд." : alarmText);
        if (btnNightMode != null) btnNightMode.setText(nightOn ? "Ночь" : "День");
        if (btnBrightness != null) {
            float effBr = getEffectiveBrightness();
            btnBrightness.setText((effBr < 0f ? 100 : Math.round(effBr * 100f)) + "%");
        }

        if (heroToolsBadge != null) {
            List<String> parts = new ArrayList<>();
            if (!timerText.isEmpty()) parts.add(timerText);
            if (!alarmText.isEmpty()) parts.add(alarmText);
            if (nightOn && nightModeController != null) parts.add(nightModeController.getActiveReason());
            if (parts.isEmpty()) heroToolsBadge.setVisibility(View.GONE);
            else {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < parts.size(); i++) {
                    if (i > 0) sb.append("  •  ");
                    sb.append(parts.get(i));
                }
                heroToolsBadge.setText(sb.toString());
                heroToolsBadge.setVisibility(View.VISIBLE);
            }
        }
    }

    private void syncToggleLabels() {
        ExpressiveViews.ClockAnimStyle effectiveAnim = animStyle;
        if (btnAnimStyle != null) btnAnimStyle.setText(animStyle.label);
        if (btnCameraLens != null) btnCameraLens.setText(useFrontCamera ? "Фронт" : "Тыл");
        if (btnWbLock != null) btnWbLock.setText(fixedDaylightWb ? "ББ:Фикс" : "ББ:Авто");
        if (btnZone != null) btnZone.setText(analyzer.isFullFrameMode() ? "Вся" : "Центр");
        if (btnPowerMode != null) btnPowerMode.setText(powerMode.shortLabel);
        if (btnRootLed != null) btnRootLed.setText(isUltraEco() ? "LED:Выкл" : (ledController.isRootSysfsEnabled() ? "LED:Root" : "LED:Ув"));
        if (btnPauseCam != null) btnPauseCam.setText(cameraPaused ? "Пуск" : "Пауза");
        if (btnSyncSource != null) btnSyncSource.setText(workspaceConfig.syncSourceMode.label);
        if (clockView != null) clockView.setAnimationStyle(effectiveAnim);

        boolean nightOn = nightModeController != null && nightModeController.isNightActive();
        boolean scanBlocked = isScanningBlocked();
        boolean showPreview = powerMode.previewVisible && !scanBlocked;
        if (previewTexture != null) previewTexture.setVisibility(showPreview ? View.VISIBLE : View.GONE);
        if (reticleView != null) reticleView.setVisibility(showPreview ? View.VISIBLE : View.GONE);
        if (scanMediaBackdrop != null) {
            scanMediaBackdrop.setVisibility(showPreview ? View.GONE : View.VISIBLE);
            scanMediaBackdrop.setAppearance(currentPalette.seed, workspaceConfig.scanAnimStyle, isUltraEco());
        }
        int resumeVis = (pcResumeHold && !nightOn) ? View.VISIBLE : View.GONE;
        if (btnPcResumed != null) btnPcResumed.setVisibility(resumeVis);
        if (btnHubPcResumed != null) btnHubPcResumed.setVisibility(resumeVis);
        if (btnExpandDrawer != null) btnExpandDrawer.setText(drawerExpanded ? "Свернуть кнопки  ^" : "Все кнопки  v");
        applyTopAndDrawerIcons();
        updateLiveToolsBadges(Calendar.getInstance());
        applyPaletteVisuals(currentPalette);
    }

    private void applyTopAndDrawerIcons() {
        if (workspaceConfig == null) return;
        Md3IconDrawer.IconStyle st = workspaceConfig.iconStyle;
        int iw = Math.max(14, Math.min(36, Math.round(workspaceConfig.iconWidthDp * 0.62f)));
        int ih = Math.max(14, Math.min(36, Math.round(workspaceConfig.iconHeightDp * 0.62f)));
        Md3Palette p = getEffectivePalette(currentPalette);
        setLeftIcon(btnTopAssistant, Md3IconDrawer.KEY_VOICE, st, p.onPrimaryContainer, iw, ih);
        setLeftIcon(btnTopSettings, Md3IconDrawer.KEY_SETTINGS, st, p.onSecondaryContainer, iw, ih);
        setLeftIcon(btnExit, Md3IconDrawer.KEY_EXIT, st, 0xFFFFB4AB, iw, ih);
        setLeftIcon(btnCameraLens, Md3IconDrawer.KEY_CAMERA, st, p.onSurface, iw, ih);
        setLeftIcon(btnPowerMode, Md3IconDrawer.KEY_POWER, st, p.onSurface, iw, ih);
        setLeftIcon(btnNightMode, Md3IconDrawer.KEY_NIGHT, st, p.onSurface, iw, ih);
        setLeftIcon(btnAlarms, Md3IconDrawer.KEY_ALARM, st, p.onSurface, iw, ih);
        setLeftIcon(btnTimers, Md3IconDrawer.KEY_TIMER, st, p.onSurface, iw, ih);
        setLeftIcon(btnBrightness, Md3IconDrawer.KEY_BRIGHTNESS, st, p.onSurface, iw, ih);
    }

    private void setLeftIcon(TextView tv, String key, Md3IconDrawer.IconStyle st, int color, int wDp, int hDp) {
        if (tv == null) return;
        tv.setCompoundDrawables(Md3IconDrawer.buildSizedDrawable(this, key, st, color, wDp, hDp), null, null, null);
        tv.setCompoundDrawablePadding(dp(4));
    }

    private void toggleCameraLensInternal() {
        useFrontCamera = !useFrontCamera;
        prefs.edit().putBoolean("front_cam", useFrontCamera).apply();
        syncToggleLabels();
        stopCameraPipeline(true);
        if (!isScanningBlocked()) startCameraPipeline();
    }

    private void toggleWbInternal() {
        fixedDaylightWb = !fixedDaylightWb;
        prefs.edit().putBoolean("fixed_wb", fixedDaylightWb).apply();
        syncToggleLabels();
        applyCameraSessionSettings();
    }

    private void toggleZoneInternal() {
        boolean next = !analyzer.isFullFrameMode();
        analyzer.setFullFrameMode(next);
        if (reticleView != null) reticleView.setFullFrame(next);
        syncToggleLabels();
    }

    private void toggleRootLedInternal() {
        boolean next = !ledController.isRootSysfsEnabled();
        ledController.setRootSysfsEnabled(next);
        prefs.edit().putBoolean("root_led", next).apply();
        syncToggleLabels();
        if (!isNightMutingCamera()) ledController.applyColor(lastDetectedR, lastDetectedG, lastDetectedB, true);
    }

    private void togglePauseCamInternal() {
        cameraPaused = !cameraPaused;
        syncToggleLabels();
        mainHandler.removeCallbacks(ultraWakeRunnable);
        if (cameraPaused) {
            stopCameraPipeline(false);
        } else if (!isScanningBlocked()) {
            lastScanElapsedMs = 0L;
            burstFrameCount = 0;
            ultraSingleShotPending = powerMode.cameraSleepBetweenScans;
            startCameraPipeline();
        }
    }

    private void openMainSettings() {
        SettingsDialogs.showMainSettingsDialog(this, new SettingsDialogs.SettingsHost() {
            @Override public WorkspaceConfig getWorkspaceConfig() { return workspaceConfig; }
            @Override public WeatherController getWeatherController() { return weatherController; }
            @Override public ExpressiveViews.ClockAnimStyle getClockAnimStyle() { return animStyle; }
            @Override public void setClockAnimStyle(ExpressiveViews.ClockAnimStyle style) {
                animStyle = style;
                prefs.edit().putString("clock_anim", style.name()).apply();
                syncToggleLabels();
            }
            @Override public SystemPowerManager.PowerMode getPowerMode() { return powerMode; }
            @Override public void setPowerMode(SystemPowerManager.PowerMode mode) {
                powerMode = mode;
                prefs.edit().putString("power_mode", powerMode.name()).apply();
                applyPowerModeVisualsAndSystem(true);
            }
            @Override public boolean isBootAutostart() { return bootPrefs.getBoolean("boot_autostart", true); }
            @Override public void setBootAutostart(boolean enabled) { bootPrefs.edit().putBoolean("boot_autostart", enabled).apply(); }
            @Override public boolean isKioskIsolation() { return bootPrefs.getBoolean("kiosk_isolation_enabled", true); }
            @Override public void setKioskIsolation(boolean enabled) {
                bootPrefs.edit().putBoolean("kiosk_isolation_enabled", enabled).apply();
                if (enabled) runManualCleanup(true);
                else SystemPowerManager.restoreSystemOnExitSync(MainActivity.this);
            }
            @Override public boolean isFrontCamera() { return useFrontCamera; }
            @Override public void toggleCameraLens() { toggleCameraLensInternal(); }
            @Override public boolean isFixedWb() { return fixedDaylightWb; }
            @Override public void toggleWb() { toggleWbInternal(); }
            @Override public boolean isFullFrameZone() { return analyzer.isFullFrameMode(); }
            @Override public void toggleZone() { toggleZoneInternal(); }
            @Override public boolean isRootLed() { return ledController.isRootSysfsEnabled(); }
            @Override public void toggleRootLed() { toggleRootLedInternal(); }
            @Override public boolean isPcResumeHold() { return pcResumeHold; }
            @Override public void triggerPcResumed() { resumeScanningAfterNight(); }
            @Override public void onVisualSettingsChanged() {
                if (workspacePager != null) workspacePager.setSwipeAnimStyle(workspaceConfig.swipeAnimStyle);
                restartSnowTicker();
                applyPaletteVisuals(currentPalette);
                pushPhoneConfigToPc();
            }
            @Override public void onSyncSourceChanged() {
                setSyncSourceMode(workspaceConfig.syncSourceMode, true);
            }
            @Override public void onWorkspacesChanged() {
                int cur = workspacePager != null ? workspacePager.getCurrentPage() : 0;
                rebuildWorkspacePages(cur);
            }
            @Override public void onWeatherCityPicked() { refreshWeatherData(true); }
            @Override public void openNightMode() { openNightModeDialog(); }
            @Override public void openBrightness() { openBrightnessDialog(); }
            @Override public void openAlarms() { openAlarmsDialog(); }
            @Override public void openTimers() { openTimersDialog(); }
            @Override public void openBlePicker() { openBluetoothPickerDialog(); }
            @Override public void openPcIp() { showPcIpDialog(); }
            @Override public void openVoiceSettings() {
                FeatureDialogs.showVoiceAssistantDialog(MainActivity.this, voiceAssistant, MainActivity.this::pushPhoneConfigToPc);
            }
            @Override public void openDnsSettings() {
                FeatureDialogs.showPrivateDnsDialog(MainActivity.this, dnsManager, MainActivity.this::pushPhoneConfigToPc);
            }
            @Override public void runCleanup() { runManualCleanup(true); }
            @Override public void pickCustomFontFile() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(i, REQ_PICK_FONT); } catch (Exception ignored) {}
            }
            @Override public void pickScanMediaFile(boolean videoOnly) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(videoOnly ? "video/*" : "image/*");
                try { startActivityForResult(i, videoOnly ? REQ_PICK_MEDIA_VIDEO : REQ_PICK_MEDIA_IMG_GIF); } catch (Exception ignored) {}
            }
            @Override public void resetScanMediaToDefault() {
                prefs.edit().putString("scan_media_type", ScanMediaBackdropView.ScanMediaType.BUILT_IN_ANIM.name())
                        .putString("scan_media_path", "").apply();
                if (scanMediaBackdrop != null) scanMediaBackdrop.reloadFromConfig(prefs);
                syncToggleLabels();
            }
            @Override public String getScanMediaLabel() {
                return ScanMediaBackdropView.ScanMediaType.fromName(prefs.getString("scan_media_type", "")).label;
            }
            @Override public String getCustomFontLabel() {
                return prefs.getString("custom_font_name", "не выбран");
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = resolveDisplayName(uri);
        if (requestCode == REQ_PICK_FONT) {
            if (FontManager.installCustomFontFromUri(this, prefs, uri, name)) {
                workspaceConfig.fontPreset = FontManager.FontPreset.CUSTOM;
                workspaceConfig.saveSettings();
                applyPaletteVisuals(currentPalette);
                if (statusLineView != null) statusLineView.setText("Шрифт загружен: " + name);
            }
        } else if (requestCode == REQ_PICK_MEDIA_IMG_GIF || requestCode == REQ_PICK_MEDIA_VIDEO) {
            String mime = getContentResolver().getType(uri);
            if (ScanMediaBackdropView.importMediaUri(this, prefs, uri, mime)) {
                if (scanMediaBackdrop != null) scanMediaBackdrop.reloadFromConfig(prefs);
                syncToggleLabels();
                if (statusLineView != null) statusLineView.setText("Медиа для скана обновлено: " + name);
            }
        }
    }

    private String resolveDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        String s = uri.getLastPathSegment();
        return s == null ? "file" : s;
    }

    private void applyPowerModeVisualsAndSystem(boolean restartCamera) {
        ExpressiveViews.AnimatedDigitView.setDisableAllClockAnimations(isUltraEco());
        if (workspacePager != null) workspacePager.setAnimationsDisabled(isUltraEco());
        if (overlayVoiceOrb != null) overlayVoiceOrb.configureMotion(workspaceConfig.orbAnimStyle, isUltraEco());
        if (isUltraEco() && ledController != null) {
            ledController.turnOff();
        }
        SystemPowerManager.applyWindowBrightness(getWindow(), getEffectiveBrightness());
        SystemPowerManager.applyRootPowerProfile(powerMode);
        restartSnowTicker();
        syncToggleLabels();
        if (restartCamera && !isScanningBlocked()) {
            mainHandler.removeCallbacks(ultraWakeRunnable);
            stopCameraPipeline(true);
            lastScanElapsedMs = 0L;
            burstFrameCount = 0;
            ultraSingleShotPending = powerMode.cameraSleepBetweenScans;
            startCameraPipeline();
        }
    }

    private void runManualCleanup(boolean notifyImmediate) {
        if (notifyImmediate && statusLineView != null) statusLineView.setText("Изоляция системы и очистка ОЗУ...");
        boolean kiosk = bootPrefs.getBoolean("kiosk_isolation_enabled", true);
        SystemPowerManager.enterKioskIsolationAsync(this, powerMode.cpuMaxFreqKhz, kiosk, (stoppedCount, usedRoot) -> mainHandler.post(() -> {
            if (!usedRoot) {
                cleanupInfoBanner = "Нужен Root в Magisk (тап сюда)";
            } else {
                cleanupInfoBanner = (kiosk ? "Киоск-изоляция ON • очищено: " : "Очищено фоновых: ") + stoppedCount;
            }
            cleanupInfoUntilMs = SystemClock.elapsedRealtime() + 5000L;
            if (statusLineView != null) statusLineView.setText(cleanupInfoBanner);
        }));
    }

    private void exitAppCleanly() {
        exiting = true;
        mainHandler.removeCallbacksAndMessages(null);
        if (nightModeController != null) nightModeController.stopSensorListening();
        if (alarmTimerManager != null) alarmTimerManager.stopRinging();
        if (audioPlayer != null) audioPlayer.stopStreaming();
        if (voiceAssistant != null) voiceAssistant.shutdown();
        stopCameraPipeline(true);
        if (ledController != null) ledController.turnOff();
        if (bleStripController != null) bleStripController.shutdown();
        if (pcSyncClient != null) pcSyncClient.shutdown();
        SystemPowerManager.applyWindowBrightness(getWindow(), -1f);
        SystemPowerManager.restoreSystemOnExitSync(this);
        finishAndRemoveTask();
    }

    private void openBrightnessDialog() {
        FeatureDialogs.showBrightnessDialog(this, new FeatureDialogs.BrightnessHost() {
            @Override public boolean isCustomBrightnessEnabled() { return customBrightnessEnabled; }
            @Override public float getCustomBrightness() { return customBrightnessValue; }
            @Override public float getProfileDefaultBrightness() { return powerMode.screenBrightness; }
            @Override public boolean isNightModeActive() { return nightModeController != null && nightModeController.isNightActive(); }
            @Override public void onBrightnessUpdated(boolean customEnabled, float customBrightness) {
                customBrightnessEnabled = customEnabled;
                customBrightnessValue = customBrightness;
                prefs.edit().putBoolean("custom_brightness_on", customEnabled)
                        .putFloat("custom_brightness_val", customBrightness).apply();
                SystemPowerManager.applyWindowBrightness(getWindow(), getEffectiveBrightness());
                syncToggleLabels();
            }
        });
    }

    private void openBluetoothPickerDialog() {
        requestNeededPermissions();
        FeatureDialogs.showBluetoothPickerDialog(this, bleStripController);
    }

    private void openAlarmsDialog() {
        FeatureDialogs.showAlarmsDialog(this, alarmTimerManager, new FeatureDialogs.AlarmHost() {
            @Override public void onAlarmsChanged() { syncToggleLabels(); }
            @Override public void onTestRing() { alarmTimerManager.triggerExternalAlarmById(-999L, "Проверка звука будильника"); }
        });
    }

    private void openTimersDialog() {
        FeatureDialogs.showTimersDialog(this, alarmTimerManager, this::syncToggleLabels);
    }

    private void openNightModeDialog() {
        FeatureDialogs.showNightModeDialog(this, nightModeController, this::applyNightModeTransition);
    }

    private void showAnimStyleDialog() {
        final ExpressiveViews.ClockAnimStyle[] styles = ExpressiveViews.ClockAnimStyle.values();
        String[] items = new String[styles.length];
        int checked = 0;
        for (int i = 0; i < styles.length; i++) {
            items[i] = styles[i].label;
            if (styles[i] == animStyle) checked = i;
        }
        new AlertDialog.Builder(this).setTitle("Анимация смены времени")
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    animStyle = styles[which];
                    prefs.edit().putString("clock_anim", animStyle.name()).apply();
                    syncToggleLabels();
                    dialog.dismiss();
                }).setNegativeButton("Отмена", null).show();
    }

    private void showPowerDialog() {
        final SystemPowerManager.PowerMode[] modes = SystemPowerManager.PowerMode.values();
        String[] items = new String[]{
                "Обычный — 1401MHz, скан 3с",
                "Эко — AMOLED #000, яркость 14%, скан 3с",
                "Самый оптимальный — 902MHz, скан 15с, без превью",
                "Ультра-Эконом — 333MHz, скан 20с, без анимаций, без LED и обводок"
        };
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(18), dp(8), dp(18), 0);
        final CheckBox bootChk = new CheckBox(this);
        bootChk.setText("Автозапуск при старте телефона");
        bootChk.setChecked(bootPrefs.getBoolean("boot_autostart", true));
        wrap.addView(bootChk);
        new AlertDialog.Builder(this).setTitle("Энергосбережение")
                .setSingleChoiceItems(items, powerMode.ordinal(), (dialog, which) -> {
                    powerMode = modes[which];
                    prefs.edit().putString("power_mode", powerMode.name()).apply();
                    bootPrefs.edit().putBoolean("boot_autostart", bootChk.isChecked()).apply();
                    applyPowerModeVisualsAndSystem(true);
                    dialog.dismiss();
                }).setView(wrap)
                .setPositiveButton("Сохранить", (d, w) -> bootPrefs.edit().putBoolean("boot_autostart", bootChk.isChecked()).apply())
                .show();
    }

    private void showPcIpDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("Напр. 192.168.0.44 (пусто = авто USB/Wi-Fi)");
        input.setText(!pcSyncClient.getCustomIp().isEmpty() ? pcSyncClient.getCustomIp() : pcSyncClient.getDiscoveredIp());
        new AlertDialog.Builder(this).setTitle("Адрес ПК для Wi-Fi")
                .setMessage("По USB через ADB работает автоматически. Для Wi-Fi введите IP ПК:")
                .setView(input)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String ip = input.getText().toString().trim();
                    prefs.edit().putString("pc_ip", ip).apply();
                    pcSyncClient.setCustomIp(ip);
                    pcSyncClient.checkConnectionOnce();
                    syncToggleLabels();
                }).setNegativeButton("Отмена", null).show();
    }

    // ==================== Camera2 Pipeline ====================

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNeededPermissions() {
        if (permissionsRequestedOnce) return;
        List<String> needed = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.CAMERA);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            needed.add("android.permission.POST_NOTIFICATIONS");
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission("android.permission.BLUETOOTH_SCAN") != PackageManager.PERMISSION_GRANTED) needed.add("android.permission.BLUETOOTH_SCAN");
            if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) needed.add("android.permission.BLUETOOTH_CONNECT");
        }
        if (needed.isEmpty()) return;
        permissionsRequestedOnce = true;
        requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
    }

    private void startCameraPipeline() {
        if (exiting || !activityResumed || isScanningBlocked()) return;
        if (powerMode.cameraSleepBetweenScans && !ultraSingleShotPending && lastScanElapsedMs > 0L
                && (SystemClock.elapsedRealtime() - lastScanElapsedMs) < powerMode.scanIntervalMs) {
            return;
        }
        if (!hasCameraPermission()) { requestNeededPermissions(); return; }
        requestNeededPermissions();
        if (powerMode.previewVisible && (previewTexture == null || !previewTexture.isAvailable())) return;
        if (camHandler == null) return;
        camHandler.post(this::openCameraOnCamThread);
    }

    private void openCameraOnCamThread() {
        synchronized (camLock) {
            if (exiting || !activityResumed || isScanningBlocked() || cameraOpening || cameraDevice != null) return;
            if (!hasCameraPermission()) return;
            if (powerMode.cameraSleepBetweenScans) {
                ultraSingleShotPending = true;
                burstFrameCount = 0;
            }
            try {
                cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                if (cameraManager == null) return;
                String camId = pickCameraId();
                if (camId == null) return;
                cameraOpening = true;
                cameraManager.openCamera(camId, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice camera) {
                        boolean abort;
                        synchronized (camLock) {
                            cameraOpening = false;
                            cameraErrorRetries = 0;
                            abort = (exiting || !activityResumed || isScanningBlocked());
                            if (!abort) {
                                cameraDevice = camera;
                                createPreviewAndAnalysisSession();
                            }
                        }
                        if (abort) {
                            try { camera.close(); } catch (Exception ignored) {}
                        }
                    }
                    @Override public void onDisconnected(CameraDevice camera) {
                        synchronized (camLock) {
                            cameraOpening = false;
                            if (cameraDevice == camera) cameraDevice = null;
                        }
                        try { camera.close(); } catch (Exception ignored) {}
                    }
                    @Override public void onError(CameraDevice camera, int error) {
                        synchronized (camLock) {
                            cameraOpening = false;
                            if (cameraDevice == camera) cameraDevice = null;
                        }
                        try { camera.close(); } catch (Exception ignored) {}
                        if (!exiting && activityResumed && !isScanningBlocked() && cameraErrorRetries < 3) {
                            cameraErrorRetries++;
                            mainHandler.postDelayed(() -> startCameraPipeline(), 1400L);
                        }
                    }
                }, camHandler);
            } catch (SecurityException | CameraAccessException | IllegalStateException e) {
                cameraOpening = false;
            }
        }
    }

    private String pickCameraId() throws CameraAccessException {
        int desired = useFrontCamera ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
        String fallback = null;
        for (String id : cameraManager.getCameraIdList()) {
            CameraCharacteristics cc = cameraManager.getCameraCharacteristics(id);
            Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
            if (fallback == null) fallback = id;
            if (facing != null && facing == desired) { loadCameraGeometry(cc); return id; }
        }
        if (fallback != null) loadCameraGeometry(cameraManager.getCameraCharacteristics(fallback));
        return fallback;
    }

    @SuppressWarnings("unchecked")
    private void loadCameraGeometry(CameraCharacteristics cc) {
        StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map != null) {
            Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
            if (sizes != null && sizes.length > 0) {
                Size best = sizes[sizes.length - 1];
                int bestArea = Integer.MAX_VALUE;
                for (Size s : sizes) {
                    int area = s.getWidth() * s.getHeight();
                    if (s.getWidth() >= 320 && s.getWidth() <= 640 && area < bestArea) {
                        bestArea = area; best = s;
                    }
                }
                previewSize = best;
            }
        }
        Range<Integer>[] ranges = cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Range<Integer> lowest = null;
        if (ranges != null) {
            for (Range<Integer> r : ranges) {
                if (lowest == null || r.getUpper() < lowest.getUpper()) lowest = r;
            }
        }
        lowestFpsRange = lowest;
        mainHandler.post(this::configurePreviewTransform);
    }

    @SuppressWarnings("deprecation")
    private void createPreviewAndAnalysisSession() {
        if (cameraDevice == null) return;
        boolean attachUiPreview = powerMode.previewVisible && previewTexture != null && previewTexture.isAvailable();
        try {
            List<Surface> targets = new ArrayList<>();
            if (attachUiPreview) {
                SurfaceTexture st = previewTexture.getSurfaceTexture();
                if (st != null) {
                    st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                    if (previewSurface != null) try { previewSurface.release(); } catch (Exception ignored) {}
                    previewSurface = new Surface(st);
                    targets.add(previewSurface);
                }
            } else {
                if (dummyPreviewSurface != null) try { dummyPreviewSurface.release(); } catch (Exception ignored) {}
                if (dummyPreviewTex != null) try { dummyPreviewTex.release(); } catch (Exception ignored) {}
                dummyPreviewTex = new SurfaceTexture(0);
                dummyPreviewTex.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                dummyPreviewSurface = new Surface(dummyPreviewTex);
                targets.add(dummyPreviewSurface);
            }

            if (imageReader != null) try { imageReader.close(); } catch (Exception ignored) {}
            imageReader = ImageReader.newInstance(previewSize.getWidth(), previewSize.getHeight(), android.graphics.ImageFormat.YUV_420_888, 2);
            targets.add(imageReader.getSurface());

            imageReader.setOnImageAvailableListener(reader -> {
                Image img = null;
                boolean sleepAfterSample = false;
                try {
                    img = reader.acquireLatestImage();
                    if (img != null && !isScanningBlocked() && !exiting) {
                        long now = SystemClock.elapsedRealtime();
                        if (powerMode.cameraSleepBetweenScans) {
                            if (ultraSingleShotPending) {
                                burstFrameCount++;
                                if (burstFrameCount >= 3) {
                                    ultraSingleShotPending = false;
                                    lastScanElapsedMs = now;
                                    analyzer.sampleInstant(img, (r, g, b, stable, committed) -> onColorDetermined(r, g, b, false));
                                    sleepAfterSample = true;
                                }
                            }
                        } else if (lastScanElapsedMs == 0L || (now - lastScanElapsedMs) >= powerMode.scanIntervalMs) {
                            lastScanElapsedMs = now;
                            analyzer.sampleInstant(img, (r, g, b, stable, committed) -> onColorDetermined(r, g, b, false));
                        }
                    }
                } finally {
                    if (img != null) img.close();
                }
                if (sleepAfterSample) {
                    stopCameraPipeline(false);
                    mainHandler.post(() -> {
                        mainHandler.removeCallbacks(ultraWakeRunnable);
                        if (!isScanningBlocked()) mainHandler.postDelayed(ultraWakeRunnable, powerMode.scanIntervalMs);
                    });
                }
            }, camHandler);

            final CameraDevice expectedDevice = cameraDevice;
            expectedDevice.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession session) {
                    synchronized (camLock) {
                        if (exiting || cameraDevice == null || cameraDevice != expectedDevice || !activityResumed || isScanningBlocked()) {
                            try { session.close(); } catch (Exception ignored) {}
                            return;
                        }
                        captureSession = session;
                        applyCameraSessionSettings();
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession session) {}
            }, camHandler);
        } catch (CameraAccessException | IllegalStateException | IllegalArgumentException ignored) {}
    }

    private void applyCameraSessionSettings() {
        synchronized (camLock) {
            if (cameraDevice == null || captureSession == null || imageReader == null) return;
            try {
                CaptureRequest.Builder req = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                if (powerMode.previewVisible && previewSurface != null) req.addTarget(previewSurface);
                else if (dummyPreviewSurface != null) req.addTarget(dummyPreviewSurface);
                req.addTarget(imageReader.getSurface());
                req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                req.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                req.set(CaptureRequest.CONTROL_AWB_MODE, fixedDaylightWb ? CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT : CaptureRequest.CONTROL_AWB_MODE_AUTO);
                if (powerMode != SystemPowerManager.PowerMode.NORMAL && lowestFpsRange != null) {
                    req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, lowestFpsRange);
                }
                captureSession.setRepeatingRequest(req.build(), null, camHandler);
            } catch (CameraAccessException | IllegalStateException | IllegalArgumentException ignored) {}
        }
    }

    private static double calcColorDiffPercent(int r1, int g1, int b1, int r2, int g2, int b2) {
        int dr = r1 - r2, dg = g1 - g2, db = b1 - b2;
        return (Math.sqrt(dr * dr + dg * dg + db * db) / 441.6729559) * 100.0;
    }

    private void onColorDetermined(final int r, final int g, final int b, final boolean manual) {
        if (!manual && isScanningBlocked()) return;
        if (powerMode == SystemPowerManager.PowerMode.OPTIMAL) {
            double localDiffPct = hasDetectedSample
                    ? calcColorDiffPercent(r, g, b, lastDetectedR, lastDetectedG, lastDetectedB) : 100.0;
            if (!manual && hasDetectedSample && localDiffPct <= 10.0) return;

            hasDetectedSample = true;
            if (!isUltraEco() && !isNightMutingCamera()) ledController.applyColor(r, g, b, manual);
            else if (isUltraEco()) ledController.turnOff();
            bleStripController.setColor(r, g, b);

            double pcDiffPct = (lastPcSentR >= 0) ? calcColorDiffPercent(r, g, b, lastPcSentR, lastPcSentG, lastPcSentB) : 100.0;
            if (manual || lastPcSentR < 0 || pcDiffPct > 15.0) {
                lastPcSentR = r; lastPcSentG = g; lastPcSentB = b;
                pcSyncClient.sendColor(r, g, b, manual);
                lastOptimalStatusText = String.format(Locale.US, "ПК обновлён (Δ%.0f%%)", pcDiffPct);
            } else {
                lastOptimalStatusText = String.format(Locale.US, "До ПК Δ%.0f%% (≤15%%)", pcDiffPct);
            }
        } else {
            double dist = lastSyncedR >= 0 ? Math.sqrt((r - lastSyncedR) * (r - lastSyncedR) + (g - lastSyncedG) * (g - lastSyncedG) + (b - lastSyncedB) * (b - lastSyncedB)) : 999.0;
            if (!manual && lastSyncedR >= 0 && dist < stopThresholdRgb) {
                lastSampleStopped = true; lastSampleDelta = dist;
                return;
            }
            lastSyncedR = r; lastSyncedG = g; lastSyncedB = b;
            lastPcSentR = r; lastPcSentG = g; lastPcSentB = b;
            hasDetectedSample = true; lastSampleStopped = false; lastSampleDelta = dist;
            if (!isUltraEco() && !isNightMutingCamera()) ledController.applyColor(r, g, b, manual);
            else if (isUltraEco()) ledController.turnOff();
            bleStripController.setColor(r, g, b);
            pcSyncClient.sendColor(r, g, b, manual);
        }

        mainHandler.post(() -> {
            lastDetectedR = r; lastDetectedG = g; lastDetectedB = b;
            int argb = Color.rgb(r, g, b);
            String hex = formatHex(r, g, b);
            if (hexBadgeView != null) hexBadgeView.setText(hex);
            if (ledView != null) ledView.setLedState(argb, true);
            if (ledTitleView != null) ledTitleView.setText("LED " + hex);
            if (statusLineView != null) statusLineView.setText((lastOptimalStatusText.isEmpty() ? hex : lastOptimalStatusText));
            animateToColor(r, g, b);
        });
    }

    private static String formatHex(int r, int g, int b) {
        return String.format(Locale.US, "#%02X%02X%02X", r, g, b);
    }

    private void configurePreviewTransform() {
        if (previewTexture == null || !previewTexture.isAvailable()) return;
        int vw = previewTexture.getWidth(), vh = previewTexture.getHeight();
        if (vw == 0 || vh == 0) return;
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        Matrix matrix = new Matrix();
        float cx = vw / 2f, cy = vh / 2f;
        if (Surface.ROTATION_90 == rotation || Surface.ROTATION_270 == rotation) {
            float scale = Math.max((float) vw / previewSize.getHeight(), (float) vh / previewSize.getWidth());
            matrix.postScale(scale, scale, cx, cy);
            matrix.postRotate(90f * (rotation - 2), cx, cy);
        } else if (Surface.ROTATION_180 == rotation) {
            matrix.postRotate(180f, cx, cy);
        }
        previewTexture.setTransform(matrix);
    }

    private void stopCameraPipeline(final boolean waitForClose) {
        if (camHandler == null || Thread.currentThread() == camThread) {
            closeCameraResourcesLocked();
            return;
        }
        final java.util.concurrent.CountDownLatch latch = waitForClose ? new java.util.concurrent.CountDownLatch(1) : null;
        camHandler.post(() -> {
            closeCameraResourcesLocked();
            if (latch != null) latch.countDown();
        });
        if (latch != null) try { latch.await(450, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
    }

    private void closeCameraResourcesLocked() {
        CameraCaptureSession sessToClose;
        CameraDevice devToClose;
        ImageReader readerToClose;
        Surface surfToRel, dummySurfToRel;
        SurfaceTexture dummyTexToRel;
        synchronized (camLock) {
            cameraOpening = false;
            sessToClose = captureSession; captureSession = null;
            devToClose = cameraDevice; cameraDevice = null;
            readerToClose = imageReader; imageReader = null;
            surfToRel = previewSurface; previewSurface = null;
            dummySurfToRel = dummyPreviewSurface; dummyPreviewSurface = null;
            dummyTexToRel = dummyPreviewTex; dummyPreviewTex = null;
        }
        if (sessToClose != null) try { sessToClose.close(); } catch (Exception ignored) {}
        if (devToClose != null) try { devToClose.close(); } catch (Exception ignored) {}
        if (readerToClose != null) try { readerToClose.close(); } catch (Exception ignored) {}
        if (surfToRel != null) try { surfToRel.release(); } catch (Exception ignored) {}
        if (dummySurfToRel != null) try { dummySurfToRel.release(); } catch (Exception ignored) {}
        if (dummyTexToRel != null) try { dummyTexToRel.release(); } catch (Exception ignored) {}
    }

    private int dp(float dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()));
    }
}
