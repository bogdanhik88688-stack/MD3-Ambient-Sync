package com.md3.ambientsync;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import java.io.ByteArrayOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Full-featured Voice Assistant for MD3 Ambient Sync v2.1.8.5:
 * - Customizable wake words (defaults: гемини, джемини, гугл, окей гугл, эй гугл, ассистент, нолли)
 * - Strict wake-word filter OR manual push-to-talk trigger
 * - Works 100% offline for core commands (temp, time, volume -10%/+10% + confirmation tone, now playing, PC audio->phone, timers, alarms, OpenRGB)
 * - Uses dynamic Gemini API models from Google AI Studio `/v1beta/models` (synced from PC) for natural voice/text conversation
 * - Speaks answers via PC Irina ru-RU TTS -> Phone Speaker (plus Android TTS fallback if installed)
 */
public final class VoiceAssistantController {
    public enum State {
        IDLE("Ожидание слова активации"),
        WAKING("Пробуждение!"),
        LISTENING("Слушаю команду..."),
        THINKING("Обработка Gemini AI..."),
        SPEAKING("Отвечаю...");

        public final String label;

        State(String label) {
            this.label = label;
        }
    }

    public interface AssistantHost {
        WeatherController getWeatherController();
        PcSyncClient getPcSyncClient();
        PcAudioStreamPlayer getAudioPlayer();
        AlarmTimerManager getAlarmTimerManager();
        NightModeController getNightModeController();
        void onAssistantSetColor(int r, int g, int b);
        void onAssistantSetSyncMode(WorkspaceConfig.SyncSourceMode mode);
        void onAssistantSetDesignStyle(WorkspaceConfig.UiDesignStyle style);
        void onAssistantOpenTarget(String action, String target);
        void onAssistantStateChanged(State state, float level01, String transcript, String reply);
    }

    public static final String DEFAULT_WAKE_WORDS = "гемини, джемини, гугл, окей гугл, эй гугл, ассистент, нолли";

    private final Context context;
    private final SharedPreferences prefs;
    private final AudioManager audioManager;
    private final OfflineVoiceMatcher offlineMatcher;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private AssistantHost host;
    private TextToSpeech androidTts;
    private boolean androidTtsReady = false;

    private volatile State currentState = State.IDLE;
    private volatile boolean passiveListeningEnabled = false;
    private volatile boolean wakeWordOnly = true;
    private volatile boolean runningMic = false;
    private volatile boolean activeTurnInProgress = false;
    private volatile boolean capturingOneShot = false;
    private Thread micThread;

    private String lastTranscript = "";
    private String lastReply = "Скажите: «Окей Гугл» или «Джемини»";
    private long followUpWindowUntilMs = 0L;
    private volatile List<String> cachedModels = GeminiVoiceClient.getFallbackModelList();

    public interface ModelListCallback {
        void onModelsLoaded(List<String> models);
    }

    public VoiceAssistantController(Context context, SharedPreferences prefs) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
        this.audioManager = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
        this.offlineMatcher = new OfflineVoiceMatcher(prefs);
        try {
            this.androidTts = new TextToSpeech(this.context, status -> {
                if (status == TextToSpeech.SUCCESS) {
                    int res = androidTts.setLanguage(new Locale("ru", "RU"));
                    androidTtsReady = (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED);
                }
            });
        } catch (Exception ignored) {}
    }

    public void setHost(AssistantHost host) {
        this.host = host;
    }

    public OfflineVoiceMatcher getOfflineMatcher() {
        return offlineMatcher;
    }

    public State getState() {
        return currentState;
    }

    public String getLastReply() {
        return lastReply;
    }

    public String getLastTranscript() {
        return lastTranscript;
    }

    public String getGeminiApiKey() {
        return prefs.getString("gemini_api_key", "");
    }

    public void setGeminiApiKey(String key) {
        prefs.edit().putString("gemini_api_key", key == null ? "" : key.trim()).apply();
    }

    public String getGeminiModel() {
        String raw = prefs.getString("gemini_model", GeminiVoiceClient.DEFAULT_MODEL_ID);
        String clean = GeminiVoiceClient.sanitizeModelId(raw);
        if (!clean.equals(raw)) {
            prefs.edit().putString("gemini_model", clean).apply();
        }
        return clean;
    }

    public void setGeminiModel(String model) {
        prefs.edit().putString("gemini_model", GeminiVoiceClient.sanitizeModelId(model)).apply();
    }

    public List<String> getCachedModels() {
        return new ArrayList<>(cachedModels);
    }

    public void fetchModelsAsync(final String apiKeyOverride, final ModelListCallback cb) {
        final String key = (apiKeyOverride != null && !apiKeyOverride.trim().isEmpty())
                ? apiKeyOverride.trim() : getGeminiApiKey();
        new Thread(() -> {
            List<String> list = GeminiVoiceClient.fetchAvailableModels(
                    key, host != null ? host.getPcSyncClient() : null);
            cachedModels = list;
            if (cb != null) mainHandler.post(() -> cb.onModelsLoaded(new ArrayList<>(list)));
        }, "GeminiModelsThread").start();
    }

    public String getWakeWordsCsv() {
        String w = prefs.getString("assistant_wake_words", DEFAULT_WAKE_WORDS);
        return (w == null || w.trim().isEmpty()) ? DEFAULT_WAKE_WORDS : w.trim();
    }

    public void setWakeWordsCsv(String csv) {
        String clean = (csv == null || csv.trim().isEmpty()) ? DEFAULT_WAKE_WORDS : csv.trim();
        prefs.edit().putString("assistant_wake_words", clean).apply();
    }

    public boolean isWakeWordOnly() {
        return prefs.getBoolean("assistant_wake_only", true);
    }

    public void setWakeWordOnly(boolean strict) {
        this.wakeWordOnly = strict;
        prefs.edit().putBoolean("assistant_wake_only", strict).apply();
    }

    public boolean isPassiveListening() {
        return passiveListeningEnabled;
    }

    public void setPassiveListening(boolean enable) {
        this.passiveListeningEnabled = enable;
        prefs.edit().putBoolean("assistant_passive_mic", enable).apply();
        if (enable) startMicLoopIfPermitted();
        else stopMicLoop();
    }

    public void restoreSavedListeningPreference() {
        this.wakeWordOnly = isWakeWordOnly();
        boolean passive = prefs.getBoolean("assistant_passive_mic", false);
        this.passiveListeningEnabled = passive;
        if (passive) startMicLoopIfPermitted();
    }

    public boolean hasMicPermission() {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void startMicLoopIfPermitted() {
        if (!hasMicPermission() || runningMic) return;
        runningMic = true;
        micThread = new Thread(this::micCaptureLoop, "AssistantMicThread");
        micThread.start();
    }

    public void stopMicLoop() {
        runningMic = false;
        if (micThread != null) {
            try { micThread.interrupt(); } catch (Exception ignored) {}
            micThread = null;
        }
    }

    /** Called when user taps Mic button: wakes immediately with chime + animation, captures speech/command. */
    public void triggerManualActivation() {
        if (activeTurnInProgress || capturingOneShot) return;
        notifyUi(State.WAKING, 0.85f, "", "Слушаю...");
        PcAudioStreamPlayer.playWakeChime();

        if (!hasMicPermission()) {
            notifyUi(State.LISTENING, 0.25f, "", "Разрешите микрофон или введите команду ниже");
            return;
        }
        capturingOneShot = true;
        new Thread(() -> {
            try {
                short[] pcm = recordSingleUtteranceBlocking(3800);
                capturingOneShot = false;
                if (pcm == null || pcm.length < 2400) {
                    notifyUi(State.IDLE, 0f, "", "Ничего не услышано — попробуйте снова");
                    return;
                }
                handleCapturedPcm(pcm, false);
            } catch (Exception e) {
                capturingOneShot = false;
                notifyUi(State.IDLE, 0f, "", "Микрофон занят");
            }
        }, "OneShotMicThread").start();
    }

    /** Records ~2.2 seconds to enroll a custom offline wake word or command template cleanly. */
    public void recordOfflineEnrollmentBlocking(final String tag, final String label, final Runnable onDone) {
        notifyUi(State.WAKING, 0.9f, "", "Запись образца «" + label + "»...");
        PcAudioStreamPlayer.playWakeChime();
        new Thread(() -> {
            short[] pcm = recordSingleUtteranceBlocking(2600);
            if (pcm != null && pcm.length >= 2400) {
                offlineMatcher.enrollSample(tag, label, pcm);
                lastReply = "Образец «" + label + "» сохранён для офлайна!";
            } else {
                lastReply = "Слишком тихо — запишите громче";
            }
            notifyUi(State.IDLE, 0f, "", lastReply);
            if (onDone != null) mainHandler.post(onDone);
        }, "EnrollVoiceThread").start();
    }

    /** Executes text command directly (offline matcher first, then Gemini API). */
    public void submitTextCommand(final String rawText, final boolean requireWake) {
        if (rawText == null || rawText.trim().isEmpty()) return;
        final String text = rawText.trim();
        new Thread(() -> processTextQuery(text, requireWake, true), "TextCmdThread").start();
    }

    private void processTextQuery(String text, boolean requireWake, boolean playWakeAnimOnMatch) {
        lastTranscript = text;
        String cleanQuery = text;
        if (requireWake && isWakeWordOnly() && System.currentTimeMillis() > followUpWindowUntilMs) {
            String stripped = stripMatchingWakeWord(text);
            if (stripped == null) {
                notifyUi(State.IDLE, 0f, text, lastReply);
                return;
            }
            cleanQuery = stripped;
            if (playWakeAnimOnMatch) {
                notifyUi(State.WAKING, 0.9f, text, "Слушаю!");
                PcAudioStreamPlayer.playWakeChime();
            }
            if (cleanQuery.isEmpty()) {
                followUpWindowUntilMs = System.currentTimeMillis() + 9000L;
                notifyUi(State.LISTENING, 0.5f, text, "Да, слушаю вас!");
                speakReply("Слушаю", true);
                return;
            }
        } else if (playWakeAnimOnMatch) {
            notifyUi(State.WAKING, 0.85f, text, "Выполняю...");
            PcAudioStreamPlayer.playWakeChime();
        }

        // 1. Always try 100% offline intent router first!
        String offlineReply = tryExecuteOfflineIntent(cleanQuery);
        if (offlineReply != null) {
            speakReply(offlineReply, true);
            return;
        }

        // 2. Ask selected Gemini API model online / via PC bridge
        String activeModel = getGeminiModel();
        notifyUi(State.THINKING, 0.55f, cleanQuery, "Спрашиваю " + activeModel + "...");
        GeminiVoiceClient.GeminiResponse resp = GeminiVoiceClient.sendQuery(
                getGeminiApiKey(),
                activeModel,
                text,
                null,
                getWakeWordsCsv(),
                false,
                buildLiveContextString(),
                host != null ? host.getPcSyncClient() : null);
        handleGeminiResponse(resp, true);
    }

    private void handleCapturedPcm(short[] pcm, boolean passiveTrigger) {
        activeTurnInProgress = true;
        try {
            // 1. Check enrolled offline DTW templates first (0 network needed!)
            OfflineVoiceMatcher.MatchResult dtw = offlineMatcher.matchBest(pcm, 0.42f);
            if (dtw != null) {
                if ("wake".equals(dtw.tag)) {
                    followUpWindowUntilMs = System.currentTimeMillis() + 10_000L;
                    notifyUi(State.WAKING, 0.95f, dtw.label, "Ассистент проснулся! Говорите команду...");
                    PcAudioStreamPlayer.playWakeChime();
                    speakReply("Слушаю", true);
                    short[] nextPcm = recordSingleUtteranceBlocking(3500);
                    if (nextPcm != null && nextPcm.length >= 2400) {
                        OfflineVoiceMatcher.MatchResult cmd2 = offlineMatcher.matchBest(nextPcm, 0.45f);
                        if (cmd2 != null && !"wake".equals(cmd2.tag)) {
                            String rep = executeActionTag(cmd2.tag, "");
                            speakReply(rep, true);
                            return;
                        }
                        byte[] wav2 = pcmToWavBytes(nextPcm, 16000);
                        sendAudioToGemini(wav2, false);
                        return;
                    }
                    notifyUi(State.IDLE, 0f, dtw.label, "Готов к новой команде");
                    return;
                } else {
                    notifyUi(State.WAKING, 0.9f, dtw.label, "Офлайн-команда: " + dtw.label);
                    PcAudioStreamPlayer.playWakeChime();
                    String rep = executeActionTag(dtw.tag, "");
                    speakReply(rep, true);
                    return;
                }
            }

            // 2. Otherwise send audio directly to selected Gemini API model Audio Understanding
            boolean requireWake = passiveTrigger && isWakeWordOnly() && System.currentTimeMillis() > followUpWindowUntilMs;
            byte[] wav = pcmToWavBytes(pcm, 16000);
            sendAudioToGemini(wav, requireWake);
        } finally {
            activeTurnInProgress = false;
        }
    }

    private void sendAudioToGemini(byte[] wav, boolean requireWake) {
        String activeModel = getGeminiModel();
        notifyUi(State.THINKING, 0.6f, "Голосовой запрос...", "Обработка " + activeModel + "...");
        GeminiVoiceClient.GeminiResponse resp = GeminiVoiceClient.sendQuery(
                getGeminiApiKey(),
                activeModel,
                null,
                wav,
                getWakeWordsCsv(),
                requireWake,
                buildLiveContextString(),
                host != null ? host.getPcSyncClient() : null);

        if (requireWake && (!resp.ok || !resp.wakeMatched)) {
            // Did not hear wake word: stay silently asleep!
            notifyUi(State.IDLE, 0f, resp.transcript, lastReply);
            return;
        }
        if (resp.wakeMatched && !capturingOneShot) {
            notifyUi(State.WAKING, 0.95f, resp.transcript, "Привет! Выполняю...");
            PcAudioStreamPlayer.playWakeChime();
        }
        handleGeminiResponse(resp, true);
    }

    private void handleGeminiResponse(GeminiVoiceClient.GeminiResponse resp, boolean speakOut) {
        if (!resp.ok) {
            String err = resp.error != null ? resp.error : "Ошибка ответа Gemini";
            notifyUi(State.IDLE, 0f, lastTranscript, err);
            return;
        }
        lastTranscript = !resp.transcript.isEmpty() ? resp.transcript : lastTranscript;

        String actionOut = null;
        if (resp.action != null && !"none".equals(resp.action) && !"chat".equals(resp.action)) {
            actionOut = executeActionTag(resp.action, resp.param);
        }

        String finalReply = (actionOut != null && !actionOut.isEmpty() && !"chat".equals(resp.action))
                ? actionOut
                : (!resp.reply.isEmpty() ? resp.reply : "Готово!");

        if ("vol_down".equals(resp.action) || "vol_up".equals(resp.action)) {
            notifyUi(State.SPEAKING, 0.6f, lastTranscript, finalReply);
            try { Thread.sleep(150L); } catch (InterruptedException ignored) {}
            notifyUi(State.IDLE, 0f, lastTranscript, finalReply);
            return;
        }
        if (speakOut) speakReply(finalReply, true);
        else notifyUi(State.IDLE, 0f, lastTranscript, finalReply);
    }

    public String tryExecuteOfflineIntent(String qRaw) {
        if (qRaw == null) return null;
        String q = qRaw.toLowerCase(new Locale("ru", "RU")).trim();
        if (q.isEmpty()) return null;

        if (q.contains("градус") || q.contains("погод") || q.contains("температур")) {
            if (q.contains("батар") || q.contains("телеф") || q.contains("устройств")) {
                SystemPowerManager.BatterySnapshot bat = SystemPowerManager.readBattery(context);
                return String.format(Locale.US, "Температура батареи %.0f градусов, заряд %d процентов.", bat.tempC, bat.level);
            }
            return executeActionTag("temp", "");
        }

        if (q.contains("времен") || q.contains("час") || q.contains("сколько время") || q.contains("какой день") || q.contains("дата")) {
            return executeActionTag("time", "");
        }

        if (q.contains("тише") || q.contains("убав") || q.contains("потише") || q.contains("минус 10") || q.contains("-10")) {
            return executeActionTag("vol_down", "");
        }

        if (q.contains("громче") || q.contains("прибав") || q.contains("погромче") || q.contains("плюс 10") || q.contains("+10")) {
            return executeActionTag("vol_up", "");
        }

        if (q.contains("что играет") || q.contains("что сейчас играет") || q.contains("какой трек")
                || q.contains("какая песня") || q.contains("каком приложен")) {
            return executeActionTag("now_playing", "");
        }

        if (q.contains("включи музыку") || q.contains("звук на телефон") || q.contains("динамик телефона")
                || (q.contains("музык") && q.contains("комп") && q.contains("телеф"))) {
            return executeActionTag("stream_pc_on", "");
        }

        if (q.contains("выключи музыку") || q.contains("останови музыку") || q.contains("стоп звук")) {
            return executeActionTag("stream_pc_off", "");
        }

        if (q.contains("таймер")) {
            Matcher m = Pattern.compile("(\\d+)").matcher(q);
            int mins = m.find() ? Math.max(1, Integer.parseInt(m.group(1))) : 5;
            return executeActionTag("timer", String.valueOf(mins));
        }

        if (q.contains("ноч")) {
            boolean off = q.contains("выкл") || q.contains("откл");
            return executeActionTag(off ? "night_off" : "night_on", "");
        }

        if (q.contains("настройк")) {
            return executeActionTag("open_settings", "");
        }

        if (q.contains("openrgb") || q.contains("нойли") || q.contains("без камер")) {
            return executeActionTag("openrgb_mode", "");
        }

        if (q.contains("синхронизируй музыку") || q.contains("режим музыки")) {
            return executeActionTag("music_mode", "");
        }

        if (q.contains("стекл") || q.contains("гласс")) {
            return executeActionTag("liquid_glass", "");
        }

        if (q.contains("цвет") || q.contains("подсвет")) {
            if (q.contains("красн")) return executeActionTag("set_color", "#FF2A55");
            if (q.contains("син") || q.contains("лед") || q.contains("лёд") || q.contains("голуб")) return executeActionTag("set_color", "#00E5FF");
            if (q.contains("зелен") || q.contains("зелён")) return executeActionTag("set_color", "#00E676");
            if (q.contains("фиолет")) return executeActionTag("set_color", "#7C4DFF");
            if (q.contains("зим") || q.contains("снег")) return executeActionTag("set_color", "#84D2FF");
        }

        return null;
    }

    public String executeActionTag(String action, String param) {
        if (host == null) return "Выполнено";
        switch (action) {
            case "temp": {
                WeatherController wc = host.getWeatherController();
                WeatherController.WeatherData d = wc != null ? wc.getLatestData() : null;
                if (d == null || d.weatherCode < 0) return "Погода пока не загружена. В городе " + (wc != null ? wc.getCityName() : "—") + " нет данных.";
                return String.format(Locale.US, "В городе %s сейчас %d градусов, %s, ощущается как %d.",
                        d.cityName, Math.round(d.tempC), WeatherController.describeWmoCode(d.weatherCode, d.isDay).toLowerCase(Locale.ROOT), Math.round(d.feelsLikeC));
            }
            case "time": {
                Locale ru = new Locale("ru", "RU");
                Date now = new Date();
                String tStr = new SimpleDateFormat("H часов mm минут", ru).format(now);
                String dStr = new SimpleDateFormat("EEEE, d MMMM", ru).format(now);
                return "Сейчас " + tStr + ", " + dStr + ".";
            }
            case "vol_down":
            case "vol_up": {
                int delta = "vol_up".equals(action) ? 10 : -10;
                PcAudioStreamPlayer.ensureAudioStreamVolume(audioManager, delta);
                int maxPhone = audioManager != null ? Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) : 15;
                int curPhone = audioManager != null ? audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) : 7;
                float normPhone = curPhone / (float) maxPhone;

                int pcVol = host.getPcSyncClient() != null ? host.getPcSyncClient().adjustPcVolumeBlocking(delta, true) : -1;
                float normSound = pcVol >= 0 ? (pcVol / 100f) : normPhone;
                PcAudioStreamPlayer.playVolumeConfirmationTone(normSound, delta > 0);
                if (pcVol >= 0) {
                    return String.format(Locale.US, "Громкость %s 10%%: на ПК %d%%, телефон %d%%.",
                            delta > 0 ? "увеличена на" : "уменьшена на", pcVol, Math.round(normPhone * 100f));
                }
                return String.format(Locale.US, "Громкость телефона %s 10%% (сейчас %d%%).",
                        delta > 0 ? "увеличена на" : "уменьшена на", Math.round(normPhone * 100f));
            }
            case "now_playing": {
                PcSyncClient pc = host.getPcSyncClient();
                PcSyncClient.SyncStateSnapshot st = pc != null ? pc.fetchNowPlayingBlocking() : null;
                if (st == null || st.playingTitle == null || st.playingTitle.isEmpty()) {
                    return "Сейчас на компьютере музыка не обнаружена.";
                }
                String fullTrack = st.playingArtist.isEmpty() ? st.playingTitle : (st.playingArtist + " — " + st.playingTitle);
                return "Сейчас в приложении «" + st.playingApp + "» играет трек " + fullTrack + ".";
            }
            case "stream_pc_on": {
                if (host.getAudioPlayer() != null) {
                    mainHandler.post(() -> host.getAudioPlayer().startStreaming());
                    return "Включаю звук с компьютера прямо на динамик телефона!";
                }
                return "Аудиоплеер недоступен.";
            }
            case "stream_pc_off": {
                if (host.getAudioPlayer() != null) {
                    mainHandler.post(() -> host.getAudioPlayer().stopStreaming());
                }
                return "Воспроизведение звука с компьютера остановлено.";
            }
            case "timer": {
                int mins = 5;
                try { mins = Math.max(1, Integer.parseInt(param.replaceAll("[^0-9]", ""))); } catch (Exception ignored) {}
                final int fm = mins;
                mainHandler.post(() -> {
                    if (host.getAlarmTimerManager() != null) {
                        host.getAlarmTimerManager().startNewTimer(fm * 60_000L, "Таймер " + fm + " мин");
                    }
                });
                return "Поставил таймер на " + mins + " минут.";
            }
            case "night_on":
            case "night_off": {
                final boolean on = "night_on".equals(action);
                mainHandler.post(() -> {
                    if (host.getNightModeController() != null) {
                        host.getNightModeController().overrideMode = on
                                ? NightModeController.OverrideMode.FORCE_NIGHT
                                : NightModeController.OverrideMode.AUTO;
                        host.getNightModeController().saveSettings();
                        host.getNightModeController().evaluate(java.util.Calendar.getInstance(), true);
                    }
                });
                return on ? "Ночной режим включён." : "Ночной режим переведён в авто.";
            }
            case "open_settings":
                mainHandler.post(() -> host.onAssistantOpenTarget("open_settings", "android.settings.SETTINGS"));
                return "Открываю настройки Android.";
            case "open_app":
                mainHandler.post(() -> host.onAssistantOpenTarget("open_app", param));
                return "Запускаю приложение.";
            case "openrgb_mode":
                mainHandler.post(() -> host.onAssistantSetSyncMode(WorkspaceConfig.SyncSourceMode.OPENRGB_BLE));
                return "Камера отключена — переключено на OpenRGB и Bluetooth для Nollie!";
            case "music_mode":
                mainHandler.post(() -> host.onAssistantSetSyncMode(WorkspaceConfig.SyncSourceMode.PC_MUSIC));
                return "Включена синхронизация подсветки под музыку с компьютера!";
            case "camera_mode":
                mainHandler.post(() -> host.onAssistantSetSyncMode(WorkspaceConfig.SyncSourceMode.CAMERA));
                return "Включено сканирование цвета через камеру.";
            case "liquid_glass":
                mainHandler.post(() -> host.onAssistantSetDesignStyle(WorkspaceConfig.UiDesignStyle.LIQUID_GLASS));
                return "Включён стиль Liquid Glass!";
            case "md3_style":
                mainHandler.post(() -> host.onAssistantSetDesignStyle(WorkspaceConfig.UiDesignStyle.MD3_EXPRESSIVE));
                return "Включён стиль Material Design 3 Expressive!";
            case "set_color": {
                try {
                    String hx = param.startsWith("#") ? param.substring(1) : param;
                    int rgb = Integer.parseInt(hx, 16);
                    int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                    mainHandler.post(() -> host.onAssistantSetColor(r, g, b));
                    return "Подсветка изменена на " + param + ".";
                } catch (Exception e) {
                    return "Цвет обновлён.";
                }
            }
            default:
                return null;
        }
    }

    private void speakReply(final String text, boolean showInUi) {
        if (text == null || text.isEmpty()) return;
        lastReply = text;
        if (showInUi) notifyUi(State.SPEAKING, 0.7f, lastTranscript, text);

        new Thread(() -> {
            boolean spoke = false;
            PcSyncClient pc = host != null ? host.getPcSyncClient() : null;
            if (pc != null) {
                byte[] wav = pc.requestTtsWavBlocking(text, 92);
                if (wav != null && wav.length > 48) {
                    PcAudioStreamPlayer.playWavBlocking(wav);
                    spoke = true;
                }
            }
            if (!spoke && androidTtsReady && androidTts != null) {
                try {
                    androidTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "md3_tts");
                    Thread.sleep(Math.min(4000L, Math.max(800L, text.length() * 65L)));
                } catch (Exception ignored) {}
            }
            notifyUi(State.IDLE, 0f, lastTranscript, lastReply);
        }, "SpeakReplyThread").start();
    }

    private String stripMatchingWakeWord(String raw) {
        String low = raw.toLowerCase(new Locale("ru", "RU")).trim();
        String[] wakes = getWakeWordsCsv().split(",");
        for (String w : wakes) {
            String cw = w.trim().toLowerCase(new Locale("ru", "RU"));
            if (cw.isEmpty()) continue;
            if (low.equals(cw)) return "";
            if (low.startsWith(cw + " ") || low.startsWith(cw + ",")) {
                return raw.substring(Math.min(raw.length(), cw.length() + 1)).replaceFirst("^[,:\\s]+", "").trim();
            }
            int idx = low.indexOf(cw);
            if (idx >= 0 && idx <= 6) {
                return raw.substring(Math.min(raw.length(), idx + cw.length())).replaceFirst("^[,:\\s]+", "").trim();
            }
        }
        return null;
    }

    private String buildLiveContextString() {
        StringBuilder sb = new StringBuilder();
        sb.append("Время=").append(new SimpleDateFormat("HH:mm", Locale.US).format(new Date()));
        if (host != null && host.getWeatherController() != null) {
            WeatherController.WeatherData wd = host.getWeatherController().getLatestData();
            if (wd != null && wd.weatherCode >= 0) {
                sb.append(", Погода(").append(wd.cityName).append(")=").append(Math.round(wd.tempC)).append("°C");
            }
        }
        if (host != null && host.getPcSyncClient() != null) {
            PcSyncClient.SyncStateSnapshot s = host.getPcSyncClient().getLatestState();
            sb.append(", ГромкостьПК=").append(s.pcVolume).append("%");
            if (s.playingTitle != null && !s.playingTitle.isEmpty()) {
                sb.append(", ИграетНаПК=").append(s.playingTitle).append(" [").append(s.playingApp).append("]");
            }
        }
        return sb.toString();
    }

    private void micCaptureLoop() {
        final int sr = 16000;
        final int bufMin = Math.max(AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 3200);
        AudioRecord rec = null;
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufMin * 2);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) return;
            rec.startRecording();

            short[] frame = new short[800]; // 50ms chunks
            ByteArrayOutputStream phraseBuf = new ByteArrayOutputStream();
            short[] preRoll = new short[sr / 3]; // ~330ms pre-roll
            int prePos = 0;
            boolean inSpeech = false;
            int quietCount = 0;
            int loudCount = 0;

            while (runningMic && passiveListeningEnabled) {
                if (activeTurnInProgress || capturingOneShot || currentState == State.SPEAKING) {
                    Thread.sleep(150);
                    continue;
                }
                int n = rec.read(frame, 0, frame.length);
                if (n <= 0) continue;

                double sum = 0;
                for (int i = 0; i < n; i++) {
                    sum += frame[i] * (double) frame[i];
                    preRoll[prePos % preRoll.length] = frame[i];
                    prePos++;
                }
                double rms = Math.sqrt(sum / n);

                if (!inSpeech) {
                    if (rms > 1100.0) {
                        loudCount++;
                        if (loudCount >= 2) {
                            inSpeech = true;
                            quietCount = 0;
                            phraseBuf.reset();
                            writeShortsToStream(preRoll, phraseBuf);
                        }
                    } else {
                        loudCount = 0;
                    }
                } else {
                    for (int i = 0; i < n; i++) {
                        phraseBuf.write(frame[i] & 0xFF);
                        phraseBuf.write((frame[i] >> 8) & 0xFF);
                    }
                    if (rms < 650.0) quietCount++;
                    else quietCount = 0;

                    if (quietCount >= 14 || phraseBuf.size() > sr * 2 * 4) { // 700ms silence or max 4s
                        inSpeech = false;
                        loudCount = 0;
                        byte[] raw = phraseBuf.toByteArray();
                        short[] captured = bytesToShorts(raw);
                        if (captured.length >= sr / 2) {
                            handleCapturedPcm(captured, true);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Exception ignored) {}
                try { rec.release(); } catch (Exception ignored) {}
            }
        }
    }

    private short[] recordSingleUtteranceBlocking(int maxMs) {
        final int sr = 16000;
        final int bufMin = Math.max(AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 3200);
        AudioRecord rec = null;
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufMin * 2);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) return null;
            rec.startRecording();

            short[] frame = new short[800]; // 50ms
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int steps = maxMs / 50;
            boolean heardSpeech = false;
            int silentAfter = 0;
            for (int k = 0; k < steps; k++) {
                int n = rec.read(frame, 0, frame.length);
                if (n <= 0) continue;
                double sum = 0;
                for (int i = 0; i < n; i++) {
                    sum += frame[i] * (double) frame[i];
                    out.write(frame[i] & 0xFF);
                    out.write((frame[i] >> 8) & 0xFF);
                }
                float rmsNorm = (float) Math.min(1.0, Math.sqrt(sum / n) / 4500.0);
                notifyUi(State.LISTENING, rmsNorm, "", "Слушаю...");
                if (Math.sqrt(sum / n) > 900.0) {
                    heardSpeech = true;
                    silentAfter = 0;
                } else if (heardSpeech) {
                    silentAfter++;
                    if (silentAfter >= 14 && out.size() > sr) break;
                }
            }
            return bytesToShorts(out.toByteArray());
        } catch (Exception e) {
            return null;
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Exception ignored) {}
                try { rec.release(); } catch (Exception ignored) {}
            }
        }
    }

    private static void writeShortsToStream(short[] arr, ByteArrayOutputStream out) {
        for (short s : arr) {
            out.write(s & 0xFF);
            out.write((s >> 8) & 0xFF);
        }
    }

    private static short[] bytesToShorts(byte[] b) {
        int n = b.length / 2;
        short[] s = new short[n];
        for (int i = 0; i < n; i++) {
            s[i] = (short) ((b[i * 2] & 0xFF) | (b[i * 2 + 1] << 8));
        }
        return s;
    }

    private static byte[] pcmToWavBytes(short[] pcm, int sampleRate) {
        int dataLen = pcm.length * 2;
        byte[] wav = new byte[44 + dataLen];
        wav[0] = 'R'; wav[1] = 'I'; wav[2] = 'F'; wav[3] = 'F';
        int totalMinus8 = 36 + dataLen;
        wav[4] = (byte) (totalMinus8); wav[5] = (byte) (totalMinus8 >> 8);
        wav[6] = (byte) (totalMinus8 >> 16); wav[7] = (byte) (totalMinus8 >> 24);
        wav[8] = 'W'; wav[9] = 'A'; wav[10] = 'V'; wav[11] = 'E';
        wav[12] = 'f'; wav[13] = 'm'; wav[14] = 't'; wav[15] = ' ';
        wav[16] = 16; wav[20] = 1; wav[22] = 1;
        wav[24] = (byte) sampleRate; wav[25] = (byte) (sampleRate >> 8);
        wav[26] = (byte) (sampleRate >> 16); wav[27] = (byte) (sampleRate >> 24);
        int byteRate = sampleRate * 2;
        wav[28] = (byte) byteRate; wav[29] = (byte) (byteRate >> 8);
        wav[30] = (byte) (byteRate >> 16); wav[31] = (byte) (byteRate >> 24);
        wav[32] = 2; wav[34] = 16;
        wav[36] = 'd'; wav[37] = 'a'; wav[38] = 't'; wav[39] = 'a';
        wav[40] = (byte) dataLen; wav[41] = (byte) (dataLen >> 8);
        wav[42] = (byte) (dataLen >> 16); wav[43] = (byte) (dataLen >> 24);
        int p = 44;
        for (short s : pcm) {
            wav[p++] = (byte) (s & 0xFF);
            wav[p++] = (byte) ((s >> 8) & 0xFF);
        }
        return wav;
    }

    private void notifyUi(final State s, final float level, final String trans, final String rep) {
        currentState = s;
        if (rep != null && !rep.isEmpty()) lastReply = rep;
        if (host != null) {
            mainHandler.post(() -> host.onAssistantStateChanged(s, level, trans, rep));
        }
    }

    public void shutdown() {
        stopMicLoop();
        if (androidTts != null) {
            try { androidTts.stop(); androidTts.shutdown(); } catch (Exception ignored) {}
        }
    }
}
