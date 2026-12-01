package com.md3.ambientsync;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Google AI Studio Gemini API REST client with dynamic model discovery from `/v1beta/models`.
 * Supports BOTH direct text queries and inline 16kHz WAV speech audio,
 * automatically falling back to the USB ADB / LAN PC `/gemini_proxy` when offline.
 */
public final class GeminiVoiceClient {
    public static final String DEFAULT_MODEL_ID = "gemini-2.5-flash";
    public static final String[] FALLBACK_MODELS = new String[]{
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-pro",
            "gemini-2.0-flash"
    };

    public static final class GeminiResponse {
        public final boolean ok;
        public final String error;
        public final String transcript;
        public final boolean wakeMatched;
        public final String action;
        public final String param;
        public final String reply;

        public GeminiResponse(boolean ok, String error, String transcript, boolean wakeMatched, String action, String param, String reply) {
            this.ok = ok;
            this.error = error;
            this.transcript = transcript;
            this.wakeMatched = wakeMatched;
            this.action = action;
            this.param = param;
            this.reply = reply;
        }
    }

    private GeminiVoiceClient() {}

    public static String sanitizeModelId(String modelId) {
        if (modelId == null) return DEFAULT_MODEL_ID;
        String clean = modelId.trim();
        if (clean.startsWith("models/")) {
            clean = clean.substring("models/".length()).trim();
        }
        if (clean.isEmpty() || "gemini-3.5-flash".equalsIgnoreCase(clean)) {
            return DEFAULT_MODEL_ID;
        }
        return clean;
    }

    public static List<String> getFallbackModelList() {
        return new ArrayList<>(Arrays.asList(FALLBACK_MODELS));
    }

    /**
     * Fetches live Gemini models supporting `generateContent` from Google AI Studio API,
     * falling back to the PC HTTP bridge `/gemini_models` over USB ADB/LAN if needed.
     */
    public static List<String> fetchAvailableModels(String apiKey, PcSyncClient pcSyncClient) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return getFallbackModelList();
        }
        try {
            String keyEnc = URLEncoder.encode(apiKey.trim(), "UTF-8");
            String directUrl = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100&key=" + keyEnc;
            String raw = httpRequestJson("GET", directUrl, null, 7000);
            if (raw == null || raw.isEmpty()) {
                String pcHost = pcSyncClient != null ? pcSyncClient.resolveActiveHost() : "";
                if (pcHost != null && !pcHost.isEmpty()) {
                    raw = httpRequestJson("GET", "http://" + pcHost + ":18493/gemini_models?key=" + keyEnc, null, 8000);
                }
            }
            List<String> parsed = parseModelsJson(raw);
            if (!parsed.isEmpty()) return parsed;
        } catch (Exception ignored) {}
        return getFallbackModelList();
    }

    public static List<String> parseModelsJson(String rawJson) {
        Set<String> out = new LinkedHashSet<>();
        if (rawJson == null || rawJson.isEmpty()) return new ArrayList<>();
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray arr = root.optJSONArray("models");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    Object item = arr.opt(i);
                    if (item instanceof String) {
                        String id = extractUsefulGeminiId((String) item);
                        if (id != null) out.add(id);
                    } else if (item instanceof JSONObject) {
                        JSONObject m = (JSONObject) item;
                        JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                        boolean supportsGen = (methods == null);
                        if (methods != null) {
                            for (int j = 0; j < methods.length(); j++) {
                                if ("generateContent".equalsIgnoreCase(methods.optString(j))) {
                                    supportsGen = true;
                                    break;
                                }
                            }
                        }
                        if (supportsGen) {
                            String id = extractUsefulGeminiId(m.optString("name", ""));
                            if (id != null) out.add(id);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return new ArrayList<>(out);
    }

    private static String extractUsefulGeminiId(String rawName) {
        if (rawName == null) return null;
        String id = rawName.trim();
        if (id.startsWith("models/")) id = id.substring("models/".length()).trim();
        String lower = id.toLowerCase(Locale.US);
        if (!lower.startsWith("gemini-")) return null;
        if (lower.contains("embedding") || lower.contains("imagen") || lower.contains("veo")
                || lower.contains("robotics") || lower.contains("-tts")) {
            return null;
        }
        return id;
    }

    public static GeminiResponse sendQuery(
            String apiKey,
            String textPromptOrNull,
            byte[] wavAudioOrNull,
            String wakeWordsCsv,
            boolean requireWakeWord,
            String liveContextSummary,
            PcSyncClient pcSyncClient) {
        return sendQuery(apiKey, DEFAULT_MODEL_ID, textPromptOrNull, wavAudioOrNull,
                wakeWordsCsv, requireWakeWord, liveContextSummary, pcSyncClient);
    }

    public static GeminiResponse sendQuery(
            String apiKey,
            String modelId,
            String textPromptOrNull,
            byte[] wavAudioOrNull,
            String wakeWordsCsv,
            boolean requireWakeWord,
            String liveContextSummary,
            PcSyncClient pcSyncClient) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new GeminiResponse(false, "Токен Gemini API не введён. Впишите его на ПК или в настройках.", "", false, "none", "", "");
        }

        String activeModel = sanitizeModelId(modelId);
        try {
            String sysInstruction = "Ты голосовой ассистент «Gemini (" + activeModel + ")» внутри настольных часов MD3 Ambient Sync v2.1.8.5 на Android.\n"
                    + "Текущий контекст: " + liveContextSummary + "\n"
                    + "Слова активации пользователя: [" + wakeWordsCsv + "].\n"
                    + (requireWakeWord
                    ? "Пользователь обращается к тебе ТОЛЬКО если произнёс или написал одно из этих слов активации (или фонетически близкое вроде «гемини», «джемини», «гугл», «окей гугл»). Если слова активации НЕТ, верни wake_matched=false.\n"
                    : "Режим прямой активации кнопкой: wake_matched=true всегда.\n")
                    + "Отвечай СТРОГО одним JSON объектом без Markdown-блоков: "
                    + "{\"transcript\":\"...\",\"wake_matched\":true,\"action\":\"temp|time|vol_down|vol_up|now_playing|stream_pc_on|stream_pc_off|open_settings|open_app|timer|night_on|night_off|set_color|openrgb_mode|music_mode|camera_mode|liquid_glass|md3_style|chat\",\"param\":\"...\",\"reply\":\"краткий живой ответ на русском (1-2 предложения)\"}."
                    + " При команде таймера укажи в param минуты числом, при цвете HEX (#00E5FF), при открытии приложения имя/пакет.";

            JSONObject body = new JSONObject();
            JSONObject sysObj = new JSONObject();
            JSONArray sysParts = new JSONArray();
            sysParts.put(new JSONObject().put("text", sysInstruction));
            sysObj.put("parts", sysParts);
            body.put("systemInstruction", sysObj);

            JSONArray parts = new JSONArray();
            if (wavAudioOrNull != null && wavAudioOrNull.length > 100) {
                String b64 = Base64.encodeToString(wavAudioOrNull, Base64.NO_WRAP);
                parts.put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "audio/wav")
                        .put("data", b64)));
                parts.put(new JSONObject().put("text", "Распознай русскую речь из аудио, проверь слово активации и верни JSON."));
            } else {
                parts.put(new JSONObject().put("text", textPromptOrNull == null ? "Привет" : textPromptOrNull));
            }

            JSONArray contents = new JSONArray();
            contents.put(new JSONObject().put("role", "user").put("parts", parts));
            body.put("contents", contents);

            JSONObject genCfg = new JSONObject();
            genCfg.put("temperature", 0.35);
            genCfg.put("maxOutputTokens", 300);
            body.put("generationConfig", genCfg);

            String payload = body.toString();
            String modelEnc = URLEncoder.encode(activeModel, "UTF-8");
            String keyEnc = URLEncoder.encode(apiKey.trim(), "UTF-8");
            String directUrl = "https://generativelanguage.googleapis.com/v1beta/models/"
                    + modelEnc + ":generateContent?key=" + keyEnc;

            String rawJson = httpRequestJson("POST", directUrl, payload, 12000);
            if (rawJson == null || rawJson.isEmpty()) {
                // Relay through PC if phone Wi-Fi is disconnected (USB ADB tunnel)
                String pcHost = pcSyncClient != null ? pcSyncClient.resolveActiveHost() : "";
                if (pcHost != null && !pcHost.isEmpty()) {
                    String proxyUrl = "http://" + pcHost + ":18493/gemini_proxy?model=" + modelEnc
                            + "&key=" + keyEnc;
                    rawJson = httpRequestJson("POST", proxyUrl, payload, 14000);
                }
            }

            if (rawJson == null || rawJson.isEmpty()) {
                return new GeminiResponse(false, "Нет ответа от Gemini API (проверьте интернет или DNS)", "", false, "none", "", "");
            }

            JSONObject root = new JSONObject(rawJson);
            if (root.has("error")) {
                String msg = root.getJSONObject("error").optString("message", "Ошибка Gemini API");
                return new GeminiResponse(false, msg, "", false, "none", "", "");
            }

            String textOut = root.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .optString("text", "")
                    .trim();

            return parseStructuredReply(textOut, requireWakeWord);
        } catch (Exception e) {
            return new GeminiResponse(false, "Gemini сбой: " + e.getMessage(), "", false, "none", "", "");
        }
    }

    private static GeminiResponse parseStructuredReply(String rawText, boolean requireWakeWord) {
        String clean = rawText;
        int jStart = clean.indexOf('{');
        int jEnd = clean.lastIndexOf('}');
        if (jStart >= 0 && jEnd > jStart) {
            clean = clean.substring(jStart, jEnd + 1);
            try {
                JSONObject o = new JSONObject(clean);
                return new GeminiResponse(
                        true,
                        null,
                        o.optString("transcript", ""),
                        o.optBoolean("wake_matched", !requireWakeWord),
                        o.optString("action", "chat"),
                        o.optString("param", ""),
                        o.optString("reply", rawText)
                );
            } catch (Exception ignored) {}
        }
        return new GeminiResponse(true, null, "", true, "chat", "", rawText);
    }

    private static String httpRequestJson(String method, String urlStr, String jsonBody, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            if (jsonBody != null && !"GET".equalsIgnoreCase(method)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                    os.flush();
                }
            }
            int code = conn.getResponseCode();
            BufferedReader br = new BufferedReader(new InputStreamReader(
                    code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream(),
                    StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
