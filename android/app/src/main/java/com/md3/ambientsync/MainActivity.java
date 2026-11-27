package com.md3.ambientsync;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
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
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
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
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Always-on Material Design 3 Expressive Desk Clock + Power-Saved Backlight Sync.
 * - Shows HH:mm:ss with selectable digit transition animations (Blur by default), date, Russian weekday
 * - Scans backlight color every 3s (10s camera-sleep burst in Ultra Eco mode) + anti-jitter stop-filter
 * - Simultaneously lights up GT-I9300I RGB LED (sysfs/notification), updates MELK-OA10 BLE strip,
 *   and syncs dual-monitor Windows PC wallpapers
 * - Supports boot autostart + safe background app cleanup + explicit Exit button restoring power state
 */
public final class MainActivity extends Activity {
    private static final int REQ_PERMISSIONS = 1001;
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

    // UI references
    private ExpressiveViews.AmbientBackdropView backdropView;
    private ExpressiveViews.LedIndicatorView ledView;
    private ExpressiveViews.ReticleOverlayView reticleView;
    private ExpressiveViews.ExpressiveClockView clockView;
    private LinearLayout clockHeroCard;
    private LinearLayout dateDayPill;
    private TextView heroToolsBadge;
    private LinearLayout sensorCard;
    private LinearLayout alertOverlay;
    private TextView alertTitleView;
    private TextView alertSubView;
    private TextView btnAlertStop;
    private TextView btnAlertSnooze;
    private View colorSwatchCircle;
    private TextView dateView;
    private TextView dayView;
    private TextView ledTitleView;
    private TextView batteryPillView;
    private TextView btnExit;
    private TextView hexBadgeView;
    private TextView statusLineView;
    private TextView pcStatusBadge;
    private TextView bleStatusBadge;
    private TextureView previewTexture;
    private TextView sleepPlaceholderView;
    private FrameLayout previewWrap;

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
    private TextView btnPcIp;

    // Dynamic MD3 palette state
    private Md3Palette currentPalette = Md3Palette.fromSeed(103, 80, 164);
    private ValueAnimator paletteAnimator;

    // Clock formatting & OLED burn-in drift
    private final Locale ruLocale = new Locale("ru", "RU");
    private final SimpleDateFormat fmtDate = new SimpleDateFormat("d MMMM yyyy", ruLocale);
    private final SimpleDateFormat fmtDay = new SimpleDateFormat("EEEE", ruLocale);
    private int burnInStep = 0;

    // Settings
    private ExpressiveViews.ClockAnimStyle animStyle = ExpressiveViews.ClockAnimStyle.BLUR;
    private SystemPowerManager.PowerMode powerMode = SystemPowerManager.PowerMode.OPTIMAL;
    private boolean useFrontCamera = false;
    private boolean fixedDaylightWb = false;
    private boolean cameraPaused = false;
    private boolean customBrightnessEnabled = false;
    private float customBrightnessValue = 0.72f;
    private boolean permissionsRequestedOnce = false;
    private boolean exiting = false;

    // Periodic scan & anti-jitter / percentage threshold state
    private volatile long lastScanElapsedMs = 0L;
    private int lastDetectedR = 103, lastDetectedG = 80, lastDetectedB = 164;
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

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            updateClockAndCountdown();
            mainHandler.postDelayed(this, 1000L - (System.currentTimeMillis() % 1000L));
        }
    };

    private final Runnable ultraWakeRunnable = () -> {
        if (exiting || !activityResumed || cameraPaused || isNightMutingCamera()) return;
        if (powerMode.cameraSleepBetweenScans) {
            burstFrameCount = 0;
            ultraSingleShotPending = true;
            if (sleepPlaceholderView != null && !powerMode.previewVisible) {
                sleepPlaceholderView.setText("СКАН...");
            }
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

        ledController = new NotificationLedController(this);
        ledController.setRootSysfsEnabled(prefs.getBoolean("root_led", true));

        pcSyncClient = new PcSyncClient();
        pcSyncClient.setCustomIp(prefs.getString("pc_ip", ""));
        pcSyncClient.setStatusListener((connected, label) -> mainHandler.post(() -> {
            pcConnectedFlag = connected;
            if (pcStatusBadge != null) {
                pcStatusBadge.setText((connected ? "● " : "○ ") + label);
                styleStatusBadge(pcStatusBadge, connected);
            }
        }));

        bleStripController = new BleStripController(this, prefs);
        bleStripController.setStatusListener((connected, label) -> mainHandler.post(() -> {
            bleConnectedFlag = connected;
            if (bleStatusBadge != null) {
                bleStatusBadge.setText((connected ? "● " : "○ ") + label);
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
            public void onLuxUpdated(float lux, boolean sensorPresent) {
                // UI badge updates on second tick / transition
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

        handleIncomingIntent(getIntent());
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
        lastScanElapsedMs = 0L;
        if (powerMode.cameraSleepBetweenScans) {
            burstFrameCount = 0;
            ultraSingleShotPending = true;
        }
        if (!isNightMutingCamera()) {
            startCameraPipeline();
        }
        bleStripController.startOrReconnect();
        syncToggleLabels();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        super.onPause();
        if (nightModeController != null) nightModeController.stopSensorListening();
        mainHandler.removeCallbacks(clockTick);
        mainHandler.removeCallbacks(ultraWakeRunnable);
        stopCameraPipeline(true);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (paletteAnimator != null) paletteAnimator.cancel();
        mainHandler.removeCallbacksAndMessages(null);
        if (nightModeController != null) nightModeController.stopSensorListening();
        if (alarmTimerManager != null) alarmTimerManager.stopRinging();
        stopCameraPipeline(true);
        if (camThread != null) {
            camThread.quitSafely();
            try { camThread.join(350); } catch (InterruptedException ignored) {}
            camThread = null;
            camHandler = null;
        }
        if (ledController != null) ledController.turnOff();
        if (pcSyncClient != null) pcSyncClient.shutdown();
        if (bleStripController != null) bleStripController.shutdown();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        buildExpressiveUi();
        applyPaletteVisuals(currentPalette);
        updateClockAndCountdown();
        syncToggleLabels();
        configurePreviewTransform();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            if (hasCameraPermission()) {
                startCameraPipeline();
            } else if (statusLineView != null) {
                statusLineView.setText("Нужен доступ к камере для скана цвета");
            }
            bleStripController.startOrReconnect();
        }
    }

    @SuppressWarnings("deprecation")
    private void configureWindow() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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

    @SuppressWarnings("deprecation")
    private void applyImmersiveMode() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            );
        }
    }

    private void buildExpressiveUi() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        FrameLayout frame = new FrameLayout(this);
        frame.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        backdropView = new ExpressiveViews.AmbientBackdropView(this);
        backdropView.setAmoledBlack(powerMode.amoledBlack);
        frame.addView(backdropView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout rootContent = new LinearLayout(this);
        rootContent.setOrientation(LinearLayout.VERTICAL);
        rootContent.setGravity(Gravity.CENTER_HORIZONTAL);
        rootContent.setPadding(dp(12), dp(10), dp(12), dp(10));
        frame.addView(rootContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 1. Top bezel LED indicator + Battery pill + Exit button
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = dp(4);
        rootContent.addView(topBar, topLp);

        ledView = new ExpressiveViews.LedIndicatorView(this);
        LinearLayout.LayoutParams ledLp = new LinearLayout.LayoutParams(dp(30), dp(30));
        ledLp.rightMargin = dp(6);
        topBar.addView(ledView, ledLp);

        ledTitleView = new TextView(this);
        ledTitleView.setText("LED готов");
        ledTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        ledTitleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        topBar.addView(ledTitleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        batteryPillView = makePillTextView("⚡--%", 10.5f, true);
        LinearLayout.LayoutParams batLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        batLp.rightMargin = dp(6);
        topBar.addView(batteryPillView, batLp);
        batteryPillView.setOnClickListener(v -> showPowerDialog());

        btnExit = makePillTextView("✕ Выход", 10.5f, true);
        topBar.addView(btnExit);
        btnExit.setOnClickListener(v -> exitAppCleanly());

        // 1B. Link status bar (BLE MELK-OA10 & PC)
        LinearLayout linkBar = new LinearLayout(this);
        linkBar.setOrientation(LinearLayout.HORIZONTAL);
        linkBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lbLp.bottomMargin = dp(landscape ? 6 : 8);
        rootContent.addView(linkBar, lbLp);

        bleStatusBadge = makePillTextView("○ " + bleStripController.getSelectedName(), 10f, true);
        LinearLayout.LayoutParams bleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bleLp.rightMargin = dp(6);
        linkBar.addView(bleStatusBadge, bleLp);
        bleStatusBadge.setOnClickListener(v -> openBluetoothPickerDialog());

        pcStatusBadge = makePillTextView("○ ПК...", 10f, true);
        linkBar.addView(pcStatusBadge, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pcStatusBadge.setOnClickListener(v -> showPcIpDialog());

        // 2. Main columns
        LinearLayout mainColumns = new LinearLayout(this);
        mainColumns.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        mainColumns.setGravity(Gravity.CENTER);
        rootContent.addView(mainColumns, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 2A. Expressive Clock Hero Card
        clockHeroCard = new LinearLayout(this);
        clockHeroCard.setOrientation(LinearLayout.VERTICAL);
        clockHeroCard.setGravity(Gravity.CENTER);
        clockHeroCard.setClipChildren(false);
        clockHeroCard.setClipToPadding(false);
        clockHeroCard.setPadding(dp(10), dp(landscape ? 10 : 14), dp(10), dp(landscape ? 10 : 12));
        LinearLayout.LayoutParams clockLp = landscape
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.05f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        if (landscape) clockLp.rightMargin = dp(10); else clockLp.bottomMargin = dp(8);
        mainColumns.addView(clockHeroCard, clockLp);

        clockView = new ExpressiveViews.ExpressiveClockView(this);
        clockHeroCard.addView(clockView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dateDayPill = new LinearLayout(this);
        dateDayPill.setOrientation(LinearLayout.VERTICAL);
        dateDayPill.setGravity(Gravity.CENTER);
        dateDayPill.setPadding(dp(16), dp(7), dp(16), dp(7));
        LinearLayout.LayoutParams ddLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ddLp.topMargin = dp(landscape ? 8 : 12);
        clockHeroCard.addView(dateDayPill, ddLp);

        dayView = new TextView(this);
        dayView.setText("Пятница");
        dayView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        dayView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        dayView.setGravity(Gravity.CENTER);
        dateDayPill.addView(dayView);

        dateView = new TextView(this);
        dateView.setText("27 ноября 2026");
        dateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        dateView.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        dateView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(2);
        dateDayPill.addView(dateView, dLp);

        heroToolsBadge = makePillTextView("", 11f, true);
        heroToolsBadge.setPadding(dp(12), dp(5), dp(12), dp(5));
        heroToolsBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams htbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        htbLp.topMargin = dp(8);
        clockHeroCard.addView(heroToolsBadge, htbLp);
        heroToolsBadge.setOnClickListener(v -> {
            if (alarmTimerManager != null && alarmTimerManager.countRunningTimers() > 0) {
                openTimersDialog();
            } else if (alarmTimerManager != null && alarmTimerManager.countEnabledAlarms() > 0) {
                openAlarmsDialog();
            } else {
                openNightModeDialog();
            }
        });

        // 2B. Live Backlight Sensor & Controls Card
        sensorCard = new LinearLayout(this);
        sensorCard.setOrientation(LinearLayout.VERTICAL);
        sensorCard.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams sensorLp = landscape
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.95f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mainColumns.addView(sensorCard, sensorLp);

        LinearLayout previewAndStats = new LinearLayout(this);
        previewAndStats.setOrientation(LinearLayout.HORIZONTAL);
        previewAndStats.setGravity(Gravity.CENTER_VERTICAL);
        sensorCard.addView(previewAndStats);

        previewWrap = new FrameLayout(this);
        int previewBox = dp(landscape ? 74 : 76);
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
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                configurePreviewTransform();
                startCameraPipeline();
            }
            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                configurePreviewTransform();
            }
            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                stopCameraPipeline(true);
                return true;
            }
            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        });
        previewWrap.addView(previewTexture, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        reticleView = new ExpressiveViews.ReticleOverlayView(this);
        reticleView.setFullFrame(analyzer.isFullFrameMode());
        previewWrap.addView(reticleView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sleepPlaceholderView = new TextView(this);
        sleepPlaceholderView.setText("КАМЕРА\nВЫКЛ");
        sleepPlaceholderView.setGravity(Gravity.CENTER);
        sleepPlaceholderView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        sleepPlaceholderView.setBackgroundColor(0xEE000000);
        sleepPlaceholderView.setVisibility(View.GONE);
        previewWrap.addView(sleepPlaceholderView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout statsCol = new LinearLayout(this);
        statsCol.setOrientation(LinearLayout.VERTICAL);
        previewAndStats.addView(statsCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout hexRow = new LinearLayout(this);
        hexRow.setOrientation(LinearLayout.HORIZONTAL);
        hexRow.setGravity(Gravity.CENTER_VERTICAL);
        statsCol.addView(hexRow);

        colorSwatchCircle = new View(this);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        swLp.rightMargin = dp(8);
        hexRow.addView(colorSwatchCircle, swLp);

        hexBadgeView = new TextView(this);
        hexBadgeView.setText("#6750A4");
        hexBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        hexBadgeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hexRow.addView(hexBadgeView);

        final int[][] demoPalette = new int[][]{
                {255, 42, 133}, {0, 229, 255}, {124, 77, 255}, {0, 230, 118}, {255, 145, 0}
        };
        final int[] demoIdx = new int[]{0};
        hexRow.setOnClickListener(v -> {
            lastScanElapsedMs = SystemClock.elapsedRealtime();
            onColorDetermined(lastDetectedR, lastDetectedG, lastDetectedB, true);
        });
        hexRow.setOnLongClickListener(v -> {
            int[] c = demoPalette[demoIdx[0] % demoPalette.length];
            demoIdx[0]++;
            lastScanElapsedMs = SystemClock.elapsedRealtime();
            onColorDetermined(c[0], c[1], c[2], true);
            return true;
        });

        statusLineView = new TextView(this);
        statusLineView.setText("Ожидание кадра...");
        statusLineView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(3);
        statsCol.addView(statusLineView, stLp);

        // Controls Row 1: Animation, Camera, WB, Zone
        LinearLayout chipsRow1 = new LinearLayout(this);
        chipsRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cr1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cr1Lp.topMargin = dp(8);
        sensorCard.addView(chipsRow1, cr1Lp);

        btnAnimStyle = makeActionChip("Размытие");
        btnCameraLens = makeActionChip("Тыл");
        btnWbLock = makeActionChip("ББ:Авто");
        btnZone = makeActionChip("Центр");
        addWeightedChip(chipsRow1, btnAnimStyle, true);
        addWeightedChip(chipsRow1, btnCameraLens, true);
        addWeightedChip(chipsRow1, btnWbLock, true);
        addWeightedChip(chipsRow1, btnZone, false);

        // Controls Row 2: Power Mode, Clean Background, Root LED, Pause
        LinearLayout chipsRow2 = new LinearLayout(this);
        chipsRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cr2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cr2Lp.topMargin = dp(6);
        sensorCard.addView(chipsRow2, cr2Lp);

        btnPowerMode = makeActionChip("Оптим.");
        btnCleanBg = makeActionChip("Очистка");
        btnRootLed = makeActionChip("LED");
        btnPauseCam = makeActionChip("Пауза");
        addWeightedChip(chipsRow2, btnPowerMode, true);
        addWeightedChip(chipsRow2, btnCleanBg, true);
        addWeightedChip(chipsRow2, btnRootLed, true);
        addWeightedChip(chipsRow2, btnPauseCam, false);

        // Controls Row 3: Alarms, Timers, Night Mode, Brightness
        LinearLayout chipsRow3 = new LinearLayout(this);
        chipsRow3.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cr3Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cr3Lp.topMargin = dp(6);
        sensorCard.addView(chipsRow3, cr3Lp);

        btnAlarms = makeActionChip("⏰ Буд.");
        btnTimers = makeActionChip("⏱ Таймер");
        btnNightMode = makeActionChip("🌙 Ночь");
        btnBrightness = makeActionChip("☀ 72%");
        addWeightedChip(chipsRow3, btnAlarms, true);
        addWeightedChip(chipsRow3, btnTimers, true);
        addWeightedChip(chipsRow3, btnNightMode, true);
        addWeightedChip(chipsRow3, btnBrightness, false);

        btnAnimStyle.setOnClickListener(v -> showAnimStyleDialog());
        btnPowerMode.setOnClickListener(v -> showPowerDialog());
        btnCleanBg.setOnClickListener(v -> runManualCleanup(true));

        btnAlarms.setOnClickListener(v -> openAlarmsDialog());
        btnTimers.setOnClickListener(v -> openTimersDialog());
        btnNightMode.setOnClickListener(v -> openNightModeDialog());
        btnBrightness.setOnClickListener(v -> openBrightnessDialog());

        btnCameraLens.setOnClickListener(v -> {
            useFrontCamera = !useFrontCamera;
            prefs.edit().putBoolean("front_cam", useFrontCamera).apply();
            syncToggleLabels();
            stopCameraPipeline(true);
            if (!isNightMutingCamera()) startCameraPipeline();
        });

        btnWbLock.setOnClickListener(v -> {
            fixedDaylightWb = !fixedDaylightWb;
            prefs.edit().putBoolean("fixed_wb", fixedDaylightWb).apply();
            syncToggleLabels();
            applyCameraSessionSettings();
        });

        btnPauseCam.setOnClickListener(v -> {
            cameraPaused = !cameraPaused;
            syncToggleLabels();
            mainHandler.removeCallbacks(ultraWakeRunnable);
            if (cameraPaused) {
                stopCameraPipeline(false);
                if (statusLineView != null) statusLineView.setText("Пауза • " + formatHex(lastDetectedR, lastDetectedG, lastDetectedB));
            } else {
                lastScanElapsedMs = 0L;
                burstFrameCount = 0;
                ultraSingleShotPending = powerMode.cameraSleepBetweenScans;
                if (!isNightMutingCamera()) startCameraPipeline();
            }
        });

        btnZone.setOnClickListener(v -> {
            boolean next = !analyzer.isFullFrameMode();
            analyzer.setFullFrameMode(next);
            reticleView.setFullFrame(next);
            syncToggleLabels();
        });

        btnRootLed.setOnClickListener(v -> {
            boolean next = !ledController.isRootSysfsEnabled();
            ledController.setRootSysfsEnabled(next);
            prefs.edit().putBoolean("root_led", next).apply();
            syncToggleLabels();
            if (!isNightMutingCamera()) {
                ledController.applyColor(lastDetectedR, lastDetectedG, lastDetectedB, true);
            }
        });

        // Full-screen MD3 Alert Overlay when an alarm or timer rings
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

    private TextView makePillTextView(String text, float sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.create("sans-serif-medium", bold ? Typeface.BOLD : Typeface.NORMAL));
        tv.setPadding(dp(8), dp(4), dp(8), dp(4));
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        return tv;
    }

    private TextView makeActionChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setPadding(dp(4), dp(7), dp(4), dp(7));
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

    private void styleCard(View v, int fill, int stroke, float radiusDp) {
        if (v == null) return;
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        gd.setStroke(dp(1), stroke);
        v.setBackground(gd);
    }

    private void styleChip(TextView tv, int fill, int textColor, int stroke) {
        if (tv == null) return;
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(18));
        gd.setStroke(dp(1), stroke);
        tv.setBackground(gd);
        tv.setTextColor(textColor);
    }

    private Md3Palette getEffectivePalette(Md3Palette base) {
        if (nightModeController != null && nightModeController.isNightActive() && nightModeController.warmPalette) {
            return Md3Palette.nightWarmPalette();
        }
        return base;
    }

    private float getEffectiveBrightness() {
        if (nightModeController != null && nightModeController.isNightActive()) {
            return nightModeController.nightBrightness;
        }
        if (customBrightnessEnabled) {
            return customBrightnessValue;
        }
        return powerMode.screenBrightness;
    }

    private boolean isNightMutingCamera() {
        return nightModeController != null
                && nightModeController.isNightActive()
                && nightModeController.muteLightsAndCam;
    }

    private void applyNightModeTransition() {
        SystemPowerManager.applyWindowBrightness(getWindow(), getEffectiveBrightness());
        boolean muteNow = isNightMutingCamera();
        if (muteNow) {
            mainHandler.removeCallbacks(ultraWakeRunnable);
            stopCameraPipeline(false);
            if (ledController != null) ledController.muteTemporarily();
            if (sleepPlaceholderView != null) {
                sleepPlaceholderView.setVisibility(View.VISIBLE);
                sleepPlaceholderView.setText("НОЧЬ\nВЫКЛ");
            }
            if (previewTexture != null) previewTexture.setVisibility(View.GONE);
            if (reticleView != null) reticleView.setVisibility(View.GONE);
            if (statusLineView != null) {
                statusLineView.setText("🌙 " + nightModeController.getActiveReason());
            }
        } else {
            if (!cameraPaused && activityResumed) {
                lastScanElapsedMs = 0L;
                burstFrameCount = 0;
                ultraSingleShotPending = powerMode.cameraSleepBetweenScans;
                startCameraPipeline();
            }
            if (ledController != null && hasDetectedSample) {
                ledController.applyColor(lastDetectedR, lastDetectedG, lastDetectedB, true);
            }
        }
        syncToggleLabels();
    }

    private void showAlertOverlay(boolean isAlarm, String title, String subtitle) {
        if (alertOverlay == null) return;
        alertTitleView.setText((isAlarm ? "⏰ " : "⏱ ") + title);
        alertSubView.setText(subtitle == null ? "" : subtitle);
        btnAlertSnooze.setText(isAlarm ? "+5 мин" : "+1 мин");
        alertOverlay.setVisibility(View.VISIBLE);
        applyPaletteVisuals(currentPalette);
    }

    private void hideAlertOverlay() {
        if (alertOverlay != null) {
            alertOverlay.setVisibility(View.GONE);
        }
    }

    private void styleStatusBadge(TextView badge, boolean connected) {
        if (badge == null) return;
        Md3Palette p = getEffectivePalette(currentPalette);
        boolean amoled = powerMode.amoledBlack || (nightModeController != null && nightModeController.isNightActive());
        int bg = amoled
                ? (connected ? 0xFF101814 : 0xFF000000)
                : (connected ? p.primaryContainer : p.surfaceContainerHigh);
        styleChip(badge,
                bg,
                connected ? p.primary : p.onSurfaceVariant,
                connected ? p.primary : p.outlineVariant);
    }

    private void applyPaletteVisuals(Md3Palette pBase) {
        Md3Palette p = getEffectivePalette(pBase);
        boolean nightOn = nightModeController != null && nightModeController.isNightActive();
        boolean amoled = powerMode.amoledBlack || nightOn;
        if (backdropView != null) {
            backdropView.setAmoledBlack(amoled);
            backdropView.setColors(p.background, p.seed);
        }

        int cardLow = amoled ? 0xFF000000 : p.surfaceContainerLow;
        int cardMid = amoled ? 0xFF000000 : p.surfaceContainer;
        int pillFill = amoled ? 0xFF0B0A0F : p.secondaryContainer;
        int chipBase = amoled ? 0xFF0A0A0D : p.surfaceContainerHigh;

        styleCard(clockHeroCard, cardLow, p.outlineVariant, 28f);
        styleCard(dateDayPill, pillFill, p.outlineVariant, 20f);
        styleCard(sensorCard, cardMid, p.outlineVariant, 24f);

        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (clockView != null) {
            float mainSp = landscape ? 56f : 56f;
            float secSp = landscape ? 48f : 46f;
            clockView.setAppearance(mainSp, secSp, p.onSurface, p.primary, p.onSurfaceVariant);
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
            circle.setStroke(dp(2), p.onSurface);
            colorSwatchCircle.setBackground(circle);
        }

        styleChip(batteryPillView,
                amoled ? 0xFF0A0A0D : p.surfaceContainerHigh,
                powerMode != SystemPowerManager.PowerMode.NORMAL ? p.primary : p.onSurface,
                p.outlineVariant);
        styleChip(btnExit, 0xFF4A1822, 0xFFFFB4AB, 0xFF93002A);
        styleChip(heroToolsBadge, amoled ? 0xFF100E16 : p.secondaryContainer, p.primary, p.outlineVariant);

        styleStatusBadge(bleStatusBadge, bleConnectedFlag);
        styleStatusBadge(pcStatusBadge, pcConnectedFlag);

        styleChip(btnAnimStyle, amoled ? chipBase : p.primaryContainer, p.primary, p.primary);
        styleChip(btnCameraLens, chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnWbLock, fixedDaylightWb ? p.primaryContainer : chipBase,
                fixedDaylightWb ? p.onPrimaryContainer : p.onSurface, p.outlineVariant);
        styleChip(btnZone, analyzer.isFullFrameMode() ? p.primaryContainer : chipBase,
                analyzer.isFullFrameMode() ? p.onPrimaryContainer : p.onSurface, p.outlineVariant);

        styleChip(btnPowerMode,
                powerMode != SystemPowerManager.PowerMode.NORMAL ? p.primaryContainer : chipBase,
                powerMode != SystemPowerManager.PowerMode.NORMAL ? p.onPrimaryContainer : p.onSurface,
                powerMode != SystemPowerManager.PowerMode.NORMAL ? p.primary : p.outlineVariant);
        styleChip(btnCleanBg, chipBase, p.onSurface, p.outlineVariant);
        styleChip(btnRootLed, ledController.isRootSysfsEnabled() ? p.primaryContainer : chipBase,
                ledController.isRootSysfsEnabled() ? p.onPrimaryContainer : p.onSurface, p.outlineVariant);
        styleChip(btnPauseCam, cameraPaused ? p.primaryContainer : chipBase,
                cameraPaused ? p.onPrimaryContainer : p.onSurface, p.outlineVariant);

        boolean hasAlarms = alarmTimerManager != null && alarmTimerManager.countEnabledAlarms() > 0;
        boolean hasTimers = alarmTimerManager != null && alarmTimerManager.countRunningTimers() > 0;
        styleChip(btnAlarms, hasAlarms ? p.primaryContainer : chipBase,
                hasAlarms ? p.onPrimaryContainer : p.onSurface,
                hasAlarms ? p.primary : p.outlineVariant);
        styleChip(btnTimers, hasTimers ? p.primaryContainer : chipBase,
                hasTimers ? p.onPrimaryContainer : p.onSurface,
                hasTimers ? p.primary : p.outlineVariant);
        styleChip(btnNightMode, nightOn ? p.primaryContainer : chipBase,
                nightOn ? p.primary : p.onSurface,
                nightOn ? p.primary : p.outlineVariant);
        styleChip(btnBrightness, customBrightnessEnabled ? p.primaryContainer : chipBase,
                customBrightnessEnabled ? p.onPrimaryContainer : p.onSurface, p.outlineVariant);

        styleChip(btnAlertSnooze, p.secondaryContainer, p.onSecondaryContainer, p.outlineVariant);
        styleChip(btnAlertStop, 0xFF93002A, 0xFFFFFFFF, 0xFFFFB4AB);
    }

    private void animateToColor(int r, int g, int b) {
        final Md3Palette start = currentPalette;
        final Md3Palette end = Md3Palette.fromSeed(r, g, b);
        if (powerMode == SystemPowerManager.PowerMode.ULTRA
                || (nightModeController != null && nightModeController.isNightActive())) {
            currentPalette = end;
            applyPaletteVisuals(currentPalette);
            return;
        }
        if (paletteAnimator != null) paletteAnimator.cancel();

        paletteAnimator = ValueAnimator.ofFloat(0f, 1f);
        paletteAnimator.setDuration(420L);
        paletteAnimator.setInterpolator(new DecelerateInterpolator());
        paletteAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            currentPalette = Md3Palette.lerp(start, end, t);
            applyPaletteVisuals(currentPalette);
        });
        paletteAnimator.start();
    }

    private void updateClockAndCountdown() {
        Calendar cal = Calendar.getInstance();
        int h = cal.get(Calendar.HOUR_OF_DAY);
        int m = cal.get(Calendar.MINUTE);
        int s = cal.get(Calendar.SECOND);

        if (clockView != null) {
            clockView.updateTime(h, m, s);
        }

        if (alarmTimerManager != null) {
            alarmTimerManager.evaluateSecondTick(cal);
        }
        if (nightModeController != null) {
            nightModeController.evaluate(cal, true);
        }

        Date now = cal.getTime();
        if (dateView != null) dateView.setText(fmtDate.format(now));
        if (dayView != null) {
            String d = fmtDay.format(now);
            if (d.length() > 0) {
                d = d.substring(0, 1).toUpperCase(ruLocale) + d.substring(1);
            }
            dayView.setText(d);
        }

        if (batteryPillView != null) {
            SystemPowerManager.BatterySnapshot bat = SystemPowerManager.readBattery(this);
            batteryPillView.setText(bat.formatCompact() + " • " + powerMode.label);
        }

        updateLiveToolsBadges(cal);

        long nowMs = SystemClock.elapsedRealtime();
        if (statusLineView != null && !cameraPaused && !isNightMutingCamera()) {
            if (!cleanupInfoBanner.isEmpty() && nowMs < cleanupInfoUntilMs) {
                statusLineView.setText(cleanupInfoBanner);
            } else if (lastScanElapsedMs > 0L) {
                long elapsed = nowMs - lastScanElapsedMs;
                int remSec = Math.max(0, (int) Math.ceil((powerMode.scanIntervalMs - elapsed) / 1000.0));
                if (powerMode == SystemPowerManager.PowerMode.OPTIMAL && !lastOptimalStatusText.isEmpty()) {
                    statusLineView.setText(lastOptimalStatusText + " • " + remSec + "с");
                } else {
                    String rgbText = "RGB(" + lastDetectedR + ", " + lastDetectedG + ", " + lastDetectedB + ")";
                    if (lastSampleStopped) {
                        statusLineView.setText(rgbText + " • стоп Δ" + Math.round(lastSampleDelta) + " • " + remSec + "с");
                    } else {
                        statusLineView.setText(rgbText + " • скан через " + remSec + "с");
                    }
                }
            }
        }

        // Gentle OLED pixel shift every 60s
        burnInStep++;
        if (clockHeroCard != null && (burnInStep % 60) == 0) {
            int phase = (burnInStep / 60) % 4;
            float dx = (phase == 1) ? 2f : (phase == 3 ? -2f : 0f);
            float dy = (phase == 2) ? 2f : 0f;
            clockHeroCard.setTranslationX(dx);
            clockHeroCard.setTranslationY(dy);
        }
    }

    private void updateLiveToolsBadges(Calendar cal) {
        String timerText = alarmTimerManager != null ? alarmTimerManager.formatActiveTimerBadge() : "";
        String alarmText = alarmTimerManager != null ? alarmTimerManager.formatNextAlarmBadge(cal) : "";
        boolean nightOn = nightModeController != null && nightModeController.isNightActive();

        if (btnTimers != null) {
            btnTimers.setText(timerText.isEmpty() ? "⏱ Таймер" : timerText);
        }
        if (btnAlarms != null) {
            btnAlarms.setText(alarmText.isEmpty() ? "⏰ Буд." : alarmText);
        }
        if (btnNightMode != null) {
            if (nightOn) {
                btnNightMode.setText("🌙 Ночь");
            } else if (nightModeController != null && (nightModeController.autoLightEnabled
                    || nightModeController.slot1.enabled || nightModeController.slot2.enabled)) {
                btnNightMode.setText("🌙 Авто");
            } else {
                btnNightMode.setText("☀ День");
            }
        }
        if (btnBrightness != null) {
            float effBr = getEffectiveBrightness();
            int pct = effBr < 0f ? 100 : Math.round(effBr * 100f);
            btnBrightness.setText("☀ " + pct + "%" + (nightOn ? "🌙" : ""));
        }

        if (heroToolsBadge != null) {
            List<String> parts = new ArrayList<>();
            if (!timerText.isEmpty()) parts.add(timerText);
            if (!alarmText.isEmpty()) parts.add(alarmText);
            if (nightOn && nightModeController != null) parts.add("🌙 " + nightModeController.getActiveReason());
            if (parts.isEmpty()) {
                heroToolsBadge.setVisibility(View.GONE);
            } else {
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
        ExpressiveViews.ClockAnimStyle effectiveAnim =
                (powerMode == SystemPowerManager.PowerMode.ULTRA)
                        ? ExpressiveViews.ClockAnimStyle.FADE
                        : animStyle;
        if (btnAnimStyle != null) btnAnimStyle.setText(animStyle.label);
        if (btnCameraLens != null) btnCameraLens.setText(useFrontCamera ? "Фронт" : "Тыл");
        if (btnWbLock != null) btnWbLock.setText(fixedDaylightWb ? "ББ:Фикс" : "ББ:Авто");
        if (btnZone != null) btnZone.setText(analyzer.isFullFrameMode() ? "Вся" : "Центр");
        if (btnPowerMode != null) btnPowerMode.setText(powerMode.shortLabel);
        if (btnRootLed != null) btnRootLed.setText(ledController.isRootSysfsEnabled() ? "LED:Root" : "LED:Ув");
        if (btnPauseCam != null) btnPauseCam.setText(cameraPaused ? "Пуск" : "Пауза");
        if (clockView != null) clockView.setAnimationStyle(effectiveAnim);

        boolean nightMuted = isNightMutingCamera();
        boolean showPreview = powerMode.previewVisible && !nightMuted;
        if (previewTexture != null) previewTexture.setVisibility(showPreview ? View.VISIBLE : View.GONE);
        if (reticleView != null) reticleView.setVisibility(showPreview ? View.VISIBLE : View.GONE);
        if (sleepPlaceholderView != null) {
            sleepPlaceholderView.setVisibility(showPreview ? View.GONE : View.VISIBLE);
            if (nightMuted) {
                sleepPlaceholderView.setText("НОЧЬ\nВЫКЛ");
            } else {
                sleepPlaceholderView.setText(powerMode == SystemPowerManager.PowerMode.OPTIMAL ? "КАМЕРА\nВЫКЛ" : "СОН\n10с");
            }
        }
        updateLiveToolsBadges(Calendar.getInstance());
        applyPaletteVisuals(currentPalette);
    }

    private void applyPowerModeVisualsAndSystem(boolean restartCamera) {
        SystemPowerManager.applyWindowBrightness(getWindow(), getEffectiveBrightness());
        SystemPowerManager.applyRootPowerProfile(powerMode);
        syncToggleLabels();
        if (restartCamera && !cameraPaused && !isNightMutingCamera()) {
            mainHandler.removeCallbacks(ultraWakeRunnable);
            stopCameraPipeline(true);
            lastScanElapsedMs = 0L;
            burstFrameCount = 0;
            ultraSingleShotPending = powerMode.cameraSleepBetweenScans;
            startCameraPipeline();
        }
    }

    private void runManualCleanup(boolean notifyImmediate) {
        if (notifyImmediate && statusLineView != null) {
            statusLineView.setText("Завершаем фоновые процессы...");
        }
        SystemPowerManager.killBackgroundAppsAsync(this, (stoppedCount, usedRoot) -> mainHandler.post(() -> {
            cleanupInfoBanner = (usedRoot ? "Очищено фоновых: " : "Сброшен фон: ") + stoppedCount;
            cleanupInfoUntilMs = SystemClock.elapsedRealtime() + 5000L;
            if (statusLineView != null) statusLineView.setText(cleanupInfoBanner);
        }));
    }

    private void exitAppCleanly() {
        exiting = true;
        mainHandler.removeCallbacksAndMessages(null);
        if (nightModeController != null) nightModeController.stopSensorListening();
        if (alarmTimerManager != null) alarmTimerManager.stopRinging();
        stopCameraPipeline(true);
        if (ledController != null) ledController.turnOff();
        if (bleStripController != null) bleStripController.shutdown();
        if (pcSyncClient != null) pcSyncClient.shutdown();
        SystemPowerManager.applyWindowBrightness(getWindow(), -1f);
        SystemPowerManager.applyRootPowerProfile(SystemPowerManager.PowerMode.NORMAL);
        finishAndRemoveTask();
    }

    private void openBrightnessDialog() {
        FeatureDialogs.showBrightnessDialog(this, new FeatureDialogs.BrightnessHost() {
            @Override
            public boolean isCustomBrightnessEnabled() {
                return customBrightnessEnabled;
            }
            @Override
            public float getCustomBrightness() {
                return customBrightnessValue;
            }
            @Override
            public float getProfileDefaultBrightness() {
                return powerMode.screenBrightness;
            }
            @Override
            public boolean isNightModeActive() {
                return nightModeController != null && nightModeController.isNightActive();
            }
            @Override
            public void onBrightnessUpdated(boolean customEnabled, float customBrightness) {
                customBrightnessEnabled = customEnabled;
                customBrightnessValue = customBrightness;
                prefs.edit()
                        .putBoolean("custom_brightness_on", customBrightnessEnabled)
                        .putFloat("custom_brightness_val", customBrightnessValue)
                        .apply();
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
            @Override
            public void onAlarmsChanged() {
                syncToggleLabels();
            }
            @Override
            public void onTestRing() {
                alarmTimerManager.triggerExternalAlarmById(-999L, "Проверка звука будильника");
            }
        });
    }

    private void openTimersDialog() {
        FeatureDialogs.showTimersDialog(this, alarmTimerManager, () -> syncToggleLabels());
    }

    private void openNightModeDialog() {
        FeatureDialogs.showNightModeDialog(this, nightModeController, () -> applyNightModeTransition());
    }

    private void showAnimStyleDialog() {
        final ExpressiveViews.ClockAnimStyle[] styles = ExpressiveViews.ClockAnimStyle.values();
        String[] items = new String[styles.length];
        int checked = 0;
        for (int i = 0; i < styles.length; i++) {
            items[i] = styles[i].label + (styles[i] == ExpressiveViews.ClockAnimStyle.BLUR ? " (по умолч.)" : "");
            if (styles[i] == animStyle) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Анимация смены времени")
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    animStyle = styles[which];
                    prefs.edit().putString("clock_anim", animStyle.name()).apply();
                    syncToggleLabels();
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showPowerDialog() {
        final SystemPowerManager.PowerMode[] modes = SystemPowerManager.PowerMode.values();
        String[] items = new String[]{
                "Обычный — полный MD3, живое превью, 1401MHz, скан 3с",
                "Эко — AMOLED #000, яркость 14%, превью низк.FPS, 787MHz, скан 3с",
                "Самый оптимальный — без превью, камера выкл между сканами (15с), яркость 72%, 787MHz, ±10% / на ПК >15%",
                "Супер-Эко — AMOLED #000, яркость 6%, без превью (сон 10с), 600MHz"
        };
        int checked = powerMode.ordinal();

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        wrap.setPadding(pad, dp(8), pad, 0);

        final CheckBox bootChk = new CheckBox(this);
        bootChk.setText("Автозапуск часов и очистка процессов при старте телефона");
        bootChk.setChecked(bootPrefs.getBoolean("boot_autostart", true));
        wrap.addView(bootChk);

        new AlertDialog.Builder(this)
                .setTitle("Энергосбережение и автозапуск")
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    powerMode = modes[which];
                    prefs.edit().putString("power_mode", powerMode.name()).apply();
                    bootPrefs.edit().putBoolean("boot_autostart", bootChk.isChecked()).apply();
                    applyPowerModeVisualsAndSystem(true);
                    dialog.dismiss();
                })
                .setView(wrap)
                .setPositiveButton("Сохранить", (d, w) ->
                        bootPrefs.edit().putBoolean("boot_autostart", bootChk.isChecked()).apply()
                )
                .show();
    }

    private void showPcIpDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("Например 192.168.0.44 (пусто = авто USB/Wi-Fi)");
        String existing = !pcSyncClient.getCustomIp().isEmpty()
                ? pcSyncClient.getCustomIp()
                : pcSyncClient.getDiscoveredIp();
        input.setText(existing);

        new AlertDialog.Builder(this)
                .setTitle("Адрес ПК для Wi-Fi")
                .setMessage("По USB через ADB работает автоматически. Для Wi-Fi укажите IP ПК или оставьте пустым:")
                .setView(input)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String ip = input.getText().toString().trim();
                    prefs.edit().putString("pc_ip", ip).apply();
                    pcSyncClient.setCustomIp(ip);
                    pcSyncClient.checkConnectionOnce();
                    syncToggleLabels();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ==================== Camera2 Continuous / Eco Burst Pipeline ====================

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNeededPermissions() {
        if (permissionsRequestedOnce) return;

        List<String> needed = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            needed.add("android.permission.POST_NOTIFICATIONS");
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission("android.permission.BLUETOOTH_SCAN") != PackageManager.PERMISSION_GRANTED) {
                needed.add("android.permission.BLUETOOTH_SCAN");
            }
            if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
                needed.add("android.permission.BLUETOOTH_CONNECT");
            }
        }
        if (needed.isEmpty()) return;
        permissionsRequestedOnce = true;
        requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
    }

    private void startCameraPipeline() {
        if (exiting || !activityResumed || cameraPaused || isNightMutingCamera()) return;
        if (!hasCameraPermission()) {
            requestNeededPermissions();
            return;
        }
        requestNeededPermissions();
        if (powerMode.previewVisible) {
            if (previewTexture == null || !previewTexture.isAvailable()) return;
        }
        if (camHandler == null) return;
        camHandler.post(this::openCameraOnCamThread);
    }

    private void openCameraOnCamThread() {
        synchronized (camLock) {
            if (exiting || !activityResumed || cameraPaused || isNightMutingCamera()
                    || cameraOpening || cameraDevice != null) {
                return;
            }
            if (!hasCameraPermission()) return;
            if (powerMode.previewVisible && (previewTexture == null || !previewTexture.isAvailable())) {
                return;
            }
            try {
                cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                if (cameraManager == null) return;
                String camId = pickCameraId();
                if (camId == null) {
                    mainHandler.post(() -> {
                        if (statusLineView != null) statusLineView.setText("Камера не найдена");
                    });
                    return;
                }
                cameraOpening = true;
                cameraManager.openCamera(camId, new CameraDevice.StateCallback() {
                    @Override
                    public void onOpened(CameraDevice camera) {
                        synchronized (camLock) {
                            cameraOpening = false;
                            if (exiting || !activityResumed || cameraPaused || isNightMutingCamera()) {
                                try { camera.close(); } catch (Exception ignored) {}
                                return;
                            }
                            cameraDevice = camera;
                            createPreviewAndAnalysisSession();
                        }
                    }

                    @Override
                    public void onDisconnected(CameraDevice camera) {
                        synchronized (camLock) {
                            cameraOpening = false;
                            try { camera.close(); } catch (Exception ignored) {}
                            if (cameraDevice == camera) cameraDevice = null;
                        }
                    }

                    @Override
                    public void onError(CameraDevice camera, int error) {
                        synchronized (camLock) {
                            cameraOpening = false;
                            try { camera.close(); } catch (Exception ignored) {}
                            if (cameraDevice == camera) cameraDevice = null;
                        }
                        mainHandler.post(() -> {
                            if (statusLineView != null) statusLineView.setText("Ошибка камеры (" + error + ")");
                        });
                    }
                }, camHandler);
            } catch (SecurityException | CameraAccessException | IllegalStateException e) {
                cameraOpening = false;
                mainHandler.post(() -> {
                    if (statusLineView != null) statusLineView.setText("Камера недоступна: " + e.getMessage());
                });
            }
        }
    }

    private String pickCameraId() throws CameraAccessException {
        int desired = useFrontCamera
                ? CameraCharacteristics.LENS_FACING_FRONT
                : CameraCharacteristics.LENS_FACING_BACK;

        String fallback = null;
        for (String id : cameraManager.getCameraIdList()) {
            CameraCharacteristics cc = cameraManager.getCameraCharacteristics(id);
            Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
            if (fallback == null) fallback = id;
            if (facing != null && facing == desired) {
                loadCameraGeometry(cc);
                return id;
            }
        }
        if (fallback != null) {
            loadCameraGeometry(cameraManager.getCameraCharacteristics(fallback));
        }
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
                        bestArea = area;
                        best = s;
                    }
                }
                previewSize = best;
            }
        }

        Range<Integer>[] ranges = cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Range<Integer> lowest = null;
        if (ranges != null) {
            for (Range<Integer> r : ranges) {
                if (lowest == null || r.getUpper() < lowest.getUpper()
                        || (r.getUpper().equals(lowest.getUpper()) && r.getLower() < lowest.getLower())) {
                    lowest = r;
                }
            }
        }
        lowestFpsRange = lowest;
        mainHandler.post(this::configurePreviewTransform);
    }

    @SuppressWarnings("deprecation")
    private void createPreviewAndAnalysisSession() {
        if (cameraDevice == null) return;
        boolean attachUiPreview = powerMode.previewVisible
                && previewTexture != null && previewTexture.isAvailable();

        try {
            List<Surface> targets = new ArrayList<>();
            if (attachUiPreview) {
                SurfaceTexture st = previewTexture.getSurfaceTexture();
                if (st != null) {
                    st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                    if (previewSurface != null) {
                        try { previewSurface.release(); } catch (Exception ignored) {}
                    }
                    previewSurface = new Surface(st);
                    targets.add(previewSurface);
                }
            } else {
                // Legacy Qualcomm Camera2 HAL works reliably when paired with a silent offscreen SurfaceTexture
                if (dummyPreviewSurface != null) {
                    try { dummyPreviewSurface.release(); } catch (Exception ignored) {}
                }
                if (dummyPreviewTex != null) {
                    try { dummyPreviewTex.release(); } catch (Exception ignored) {}
                }
                dummyPreviewTex = new SurfaceTexture(0);
                dummyPreviewTex.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                dummyPreviewSurface = new Surface(dummyPreviewTex);
                targets.add(dummyPreviewSurface);
            }

            if (imageReader != null) {
                try { imageReader.close(); } catch (Exception ignored) {}
            }
            imageReader = ImageReader.newInstance(
                    previewSize.getWidth(),
                    previewSize.getHeight(),
                    android.graphics.ImageFormat.YUV_420_888,
                    2
            );
            targets.add(imageReader.getSurface());

            imageReader.setOnImageAvailableListener(reader -> {
                Image img = null;
                boolean sleepAfterSample = false;
                try {
                    img = reader.acquireLatestImage();
                    if (img != null && !cameraPaused && !exiting) {
                        long now = SystemClock.elapsedRealtime();
                        if (powerMode.cameraSleepBetweenScans) {
                            if (ultraSingleShotPending) {
                                burstFrameCount++;
                                // Let camera AE settle across first 2 frames (~250ms) then take frame 3 and sleep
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
                        if (sleepPlaceholderView != null && !powerMode.previewVisible) {
                            sleepPlaceholderView.setText(isNightMutingCamera()
                                    ? "НОЧЬ\nВЫКЛ"
                                    : (powerMode == SystemPowerManager.PowerMode.OPTIMAL ? "КАМЕРА\nВЫКЛ" : "СОН\n10с"));
                        }
                        mainHandler.removeCallbacks(ultraWakeRunnable);
                        if (!isNightMutingCamera()) {
                            mainHandler.postDelayed(ultraWakeRunnable, powerMode.scanIntervalMs);
                        }
                    });
                }
            }, camHandler);

            final CameraDevice expectedDevice = cameraDevice;
            expectedDevice.createCaptureSession(
                    targets,
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            synchronized (camLock) {
                                if (exiting || cameraDevice == null || cameraDevice != expectedDevice || !activityResumed || cameraPaused) {
                                    try { session.close(); } catch (Exception ignored) {}
                                    return;
                                }
                                captureSession = session;
                                applyCameraSessionSettings();
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            mainHandler.post(() -> {
                                if (statusLineView != null) statusLineView.setText("Сбой настройки сессии камеры");
                            });
                        }
                    },
                    camHandler
            );
        } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
            mainHandler.post(() -> {
                if (statusLineView != null) statusLineView.setText("Сбой камеры: " + e.getMessage());
            });
        }
    }

    private void applyCameraSessionSettings() {
        synchronized (camLock) {
            if (cameraDevice == null || captureSession == null || imageReader == null) return;
            try {
                CaptureRequest.Builder req = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                if (powerMode.previewVisible && previewSurface != null) {
                    req.addTarget(previewSurface);
                } else if (dummyPreviewSurface != null) {
                    req.addTarget(dummyPreviewSurface);
                }
                req.addTarget(imageReader.getSurface());
                req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                req.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                req.set(CaptureRequest.CONTROL_AWB_MODE, fixedDaylightWb
                        ? CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
                        : CaptureRequest.CONTROL_AWB_MODE_AUTO);
                if (powerMode != SystemPowerManager.PowerMode.NORMAL && lowestFpsRange != null) {
                    req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, lowestFpsRange);
                }
                captureSession.setRepeatingRequest(req.build(), null, camHandler);
            } catch (CameraAccessException | IllegalStateException | IllegalArgumentException ignored) {}
        }
    }

    private static double calcColorDiffPercent(int r1, int g1, int b1, int r2, int g2, int b2) {
        int dr = r1 - r2;
        int dg = g1 - g2;
        int db = b1 - b2;
        return (Math.sqrt(dr * dr + dg * dg + db * db) / 441.6729559) * 100.0;
    }

    private void onColorDetermined(final int r, final int g, final int b, final boolean manual) {
        if (!manual && isNightMutingCamera()) return;
        if (powerMode == SystemPowerManager.PowerMode.OPTIMAL) {
            double localDiffPct = hasDetectedSample
                    ? calcColorDiffPercent(r, g, b, lastDetectedR, lastDetectedG, lastDetectedB)
                    : 100.0;

            // Step 1: 10% sensor noise tolerance on the phone itself
            if (!manual && hasDetectedSample && localDiffPct <= 10.0) {
                lastOptimalStatusText = String.format(Locale.US, "Погр. %.0f%% (≤10%%)", localDiffPct);
                mainHandler.post(() -> {
                    if (statusLineView != null) {
                        statusLineView.setText(lastOptimalStatusText + " • " + (powerMode.scanIntervalMs / 1000L) + "с");
                    }
                });
                return;
            }

            hasDetectedSample = true;
            ledController.applyColor(r, g, b, manual);
            bleStripController.setColor(r, g, b);

            // Step 2: App asks itself how different this is from the last color sent to PC (>15% rule)
            double pcDiffPct = (lastPcSentR >= 0)
                    ? calcColorDiffPercent(r, g, b, lastPcSentR, lastPcSentG, lastPcSentB)
                    : 100.0;
            boolean sendToPc = manual || lastPcSentR < 0 || pcDiffPct > 15.0;

            if (sendToPc) {
                lastPcSentR = r;
                lastPcSentG = g;
                lastPcSentB = b;
                pcSyncClient.sendColor(r, g, b, manual);
                lastOptimalStatusText = String.format(Locale.US, "ПК обновлён (Δ%.0f%%)", pcDiffPct);
            } else {
                lastOptimalStatusText = String.format(Locale.US, "До ПК Δ%.0f%% (≤15%%)", pcDiffPct);
            }

            final String uiStatus = lastOptimalStatusText;
            mainHandler.post(() -> {
                lastDetectedR = r;
                lastDetectedG = g;
                lastDetectedB = b;

                int argb = Color.rgb(r, g, b);
                String hex = formatHex(r, g, b);
                if (hexBadgeView != null) hexBadgeView.setText(hex);
                if (ledView != null) ledView.setLedState(argb, true);
                if (ledTitleView != null) ledTitleView.setText("LED " + hex);
                if (statusLineView != null) {
                    statusLineView.setText(uiStatus + " • " + (powerMode.scanIntervalMs / 1000L) + "с");
                }
                animateToColor(r, g, b);
            });
            return;
        }

        // Standard stop behavior for NORMAL / ECO / ULTRA
        lastOptimalStatusText = "";
        double dist = 999.0;
        if (lastSyncedR >= 0) {
            int dr = r - lastSyncedR;
            int dg = g - lastSyncedG;
            int db = b - lastSyncedB;
            dist = Math.sqrt(dr * dr + dg * dg + db * db);
        }

        if (!manual && lastSyncedR >= 0 && dist < stopThresholdRgb) {
            lastSampleStopped = true;
            lastSampleDelta = dist;
            final double distFinal = dist;
            mainHandler.post(() -> {
                if (statusLineView != null) {
                    statusLineView.setText("RGB(" + r + ", " + g + ", " + b + ") • стоп Δ" + Math.round(distFinal)
                            + " • " + (powerMode.scanIntervalMs / 1000L) + "с");
                }
            });
            return;
        }

        lastSyncedR = r;
        lastSyncedG = g;
        lastSyncedB = b;
        lastPcSentR = r;
        lastPcSentG = g;
        lastPcSentB = b;
        hasDetectedSample = true;
        lastSampleStopped = false;
        lastSampleDelta = dist;
        ledController.applyColor(r, g, b, manual);
        bleStripController.setColor(r, g, b);
        pcSyncClient.sendColor(r, g, b, manual);

        mainHandler.post(() -> {
            lastDetectedR = r;
            lastDetectedG = g;
            lastDetectedB = b;

            int argb = Color.rgb(r, g, b);
            String hex = formatHex(r, g, b);

            if (hexBadgeView != null) hexBadgeView.setText(hex);
            if (ledView != null) ledView.setLedState(argb, true);
            if (ledTitleView != null) ledTitleView.setText("LED " + hex);
            if (statusLineView != null) {
                statusLineView.setText("RGB(" + r + ", " + g + ", " + b + ") • скан через "
                        + (powerMode.scanIntervalMs / 1000L) + "с");
            }
            animateToColor(r, g, b);
        });
    }

    private static String formatHex(int r, int g, int b) {
        return String.format(Locale.US, "#%02X%02X%02X", r, g, b);
    }

    private void configurePreviewTransform() {
        if (previewTexture == null || !previewTexture.isAvailable()) return;
        int vw = previewTexture.getWidth();
        int vh = previewTexture.getHeight();
        if (vw == 0 || vh == 0) return;

        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        Matrix matrix = new Matrix();
        float cx = vw / 2f;
        float cy = vh / 2f;

        if (Surface.ROTATION_90 == rotation || Surface.ROTATION_270 == rotation) {
            float sx = (float) vw / previewSize.getHeight();
            float sy = (float) vh / previewSize.getWidth();
            float scale = Math.max(sx, sy);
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
        final java.util.concurrent.CountDownLatch latch = waitForClose
                ? new java.util.concurrent.CountDownLatch(1)
                : null;
        camHandler.post(() -> {
            closeCameraResourcesLocked();
            if (latch != null) latch.countDown();
        });
        if (latch != null) {
            try { latch.await(450, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        }
    }

    private void closeCameraResourcesLocked() {
        synchronized (camLock) {
            cameraOpening = false;
            if (captureSession != null) {
                try { captureSession.close(); } catch (Exception ignored) {}
                captureSession = null;
            }
            if (cameraDevice != null) {
                try { cameraDevice.close(); } catch (Exception ignored) {}
                cameraDevice = null;
            }
            if (imageReader != null) {
                try { imageReader.close(); } catch (Exception ignored) {}
                imageReader = null;
            }
            if (previewSurface != null) {
                try { previewSurface.release(); } catch (Exception ignored) {}
                previewSurface = null;
            }
            if (dummyPreviewSurface != null) {
                try { dummyPreviewSurface.release(); } catch (Exception ignored) {}
                dummyPreviewSurface = null;
            }
            if (dummyPreviewTex != null) {
                try { dummyPreviewTex.release(); } catch (Exception ignored) {}
                dummyPreviewTex = null;
            }
        }
    }

    private int dp(float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()));
    }
}
