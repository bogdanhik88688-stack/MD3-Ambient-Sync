package com.md3.ambientsync;

import android.os.Handler;
import android.os.HandlerThread;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Bidirectional USB ADB (127.0.0.1:18493) + Wi-Fi LAN client connecting Android to AmbientSyncPC v2.1.8:
 * - Sends backlight RGB colors
 * - Polls live PC music/spectrum, Now Playing metadata, OpenRGB status, Gemini key, DNS & Code Workspaces
 * - Proxies Russian TTS WAV, PC Master Volume (+/-10%), and installed phone app inventory
 */
public final class PcSyncClient {
    public interface StatusListener {
        void onConnectionChanged(boolean connected, String label);
    }

    public interface BridgeSyncListener {
        void onStateSynced(SyncStateSnapshot state);
    }

    public static final class RemoteCommand {
        public final long id;
        public final String action;
        public final String target;
        public final String extra;

        public RemoteCommand(long id, String action, String target, String extra) {
            this.id = id;
            this.action = action;
            this.target = target;
            this.extra = extra;
        }
    }

    public static final class SyncStateSnapshot {
        public int configVersion;
        public String designStyle = "";
        public String syncSourceMode = "";
        public String iconStyle = "";
        public int iconWidthDp = 0;
        public int iconHeightDp = 0;
        public String fontPreset = "";
        public int fontSizeScalePct = 0;
        public String geminiApiKey = "";
        public String geminiModel = "";
        public String wakeWords = "";
        public String privateDnsHost = "";
        public boolean privateDnsEnabled;
        public int pcVolume = 50;
        public String playingTitle = "";
        public String playingArtist = "";
        public String playingApp = "";
        public boolean isPlaying;
        public int bass, mid, high;
        public int r, g, b;
        public String colorHex = "#00D4FF";
        public int openRgbCount;
        public String openRgbStatus = "";
        public final List<RemoteCommand> commands = new ArrayList<>();
        public JSONArray workspacesJson;
    }

    private static final int HTTP_PORT = 18493;
    private static final int UDP_PORT = 18494;

    private final HandlerThread thread;
    private final Handler handler;
    private final Object lock = new Object();

    private volatile boolean running = true;
    private volatile String customIp = "";
    private volatile String discoveredIp = "";
    private volatile String activeHost = "";
    private volatile boolean connectedNow = false;
    private volatile int knownConfigVersion = -1;
    private volatile SyncStateSnapshot latestState = new SyncStateSnapshot();

    private volatile boolean pendingSend = false;
    private int pendingR, pendingG, pendingB;
    private boolean pendingForce;
    private StatusListener statusListener;
    private BridgeSyncListener bridgeListener;
    private long lastDiscoveryMs = 0L;
    private boolean pollingActive = false;
    private volatile boolean fastPollMode = false;

    public PcSyncClient() {
        this.thread = new HandlerThread("PcSyncNetworkThread");
        this.thread.start();
        this.handler = new Handler(this.thread.getLooper());
    }

    public void setStatusListener(StatusListener listener) {
        this.statusListener = listener;
    }

    public void setBridgeSyncListener(BridgeSyncListener listener) {
        this.bridgeListener = listener;
    }

    public void setCustomIp(String ip) {
        this.customIp = ip == null ? "" : ip.trim();
    }

    public String getCustomIp() {
        return customIp;
    }

    public String getDiscoveredIp() {
        return discoveredIp;
    }

    public SyncStateSnapshot getLatestState() {
        return latestState;
    }

    public void setFastPollMode(boolean fast) {
        this.fastPollMode = fast;
    }

    public void startSyncPolling() {
        if (pollingActive) return;
        pollingActive = true;
        scheduleNextPoll(350L);
    }

    public void stopSyncPolling() {
        pollingActive = false;
        handler.removeCallbacksAndMessages(null);
    }

    public void checkConnectionOnce() {
        handler.post(this::pollSyncStateOnce);
    }

    public String resolveActiveHost() {
        if (!activeHost.isEmpty()) return activeHost;
        if (pingHost("127.0.0.1")) {
            activeHost = "127.0.0.1";
            return activeHost;
        }
        String lan = resolveLanTarget();
        if (lan != null && !lan.isEmpty() && pingHost(lan)) {
            activeHost = lan;
            return activeHost;
        }
        discoverLanPcIfNeeded();
        if (!discoveredIp.isEmpty() && pingHost(discoveredIp)) {
            activeHost = discoveredIp;
            return activeHost;
        }
        return "";
    }

    public void sendColor(int r, int g, int b, boolean force) {
        synchronized (lock) {
            pendingR = r;
            pendingG = g;
            pendingB = b;
            pendingForce = force;
            if (pendingSend) return;
            pendingSend = true;
        }

        handler.post(() -> {
            int rCopy, gCopy, bCopy;
            boolean forceCopy;
            synchronized (lock) {
                pendingSend = false;
                rCopy = pendingR;
                gCopy = pendingG;
                bCopy = pendingB;
                forceCopy = pendingForce;
            }
            deliverColor(rCopy, gCopy, bCopy, forceCopy);
        });
    }

    public int adjustPcVolumeBlocking(int deltaOrSet, boolean isDelta) {
        String host = resolveActiveHost();
        if (host.isEmpty()) return -1;
        String json = isDelta
                ? ("{\"delta\":" + deltaOrSet + "}")
                : ("{\"set\":" + deltaOrSet + "}");
        String resp = httpRequest("POST", "http://" + host + ":" + HTTP_PORT + "/volume", json, 1200);
        if (resp != null && resp.contains("volumePct")) {
            try {
                int v = new JSONObject(resp).optInt("volumePct", -1);
                if (v >= 0) latestState.pcVolume = v;
                return v;
            } catch (Exception ignored) {}
        }
        return -1;
    }

    public SyncStateSnapshot fetchNowPlayingBlocking() {
        String host = resolveActiveHost();
        if (host.isEmpty()) return latestState;
        String resp = httpRequest("GET", "http://" + host + ":" + HTTP_PORT + "/nowplaying", null, 900);
        if (resp != null && resp.contains("{")) {
            try {
                JSONObject o = new JSONObject(resp);
                SyncStateSnapshot s = latestState;
                s.playingTitle = o.optString("title", "");
                s.playingArtist = o.optString("artist", "");
                s.playingApp = o.optString("app", "ПК");
                s.isPlaying = o.optBoolean("isPlaying", false);
                s.pcVolume = o.optInt("volumePct", s.pcVolume);
                s.bass = o.optInt("bass", 0);
                s.mid = o.optInt("mid", 0);
                s.high = o.optInt("high", 0);
            } catch (Exception ignored) {}
        }
        return latestState;
    }

    public byte[] requestTtsWavBlocking(String text, int volPct) {
        String host = resolveActiveHost();
        if (host.isEmpty() || text == null || text.trim().isEmpty()) return null;
        HttpURLConnection conn = null;
        try {
            JSONObject obj = new JSONObject();
            obj.put("text", text.trim());
            obj.put("volume", Math.max(15, Math.min(100, volPct)));
            URL url = new URL("http://" + host + ":" + HTTP_PORT + "/tts");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(4500);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] reqBytes = obj.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(reqBytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(reqBytes);
                os.flush();
            }
            if (conn.getResponseCode() != 200) return null;
            try (InputStream is = conn.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                return bos.toByteArray();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public void pushPhoneAppsAsync(final String appsLines) {
        handler.post(() -> {
            String host = resolveActiveHost();
            if (!host.isEmpty() && appsLines != null && !appsLines.isEmpty()) {
                httpRequest("POST", "http://" + host + ":" + HTTP_PORT + "/phone_apps", appsLines, 2000);
            }
        });
    }

    public void pushConfigToPcAsync(final JSONObject cfgObj) {
        handler.post(() -> {
            String host = resolveActiveHost();
            if (!host.isEmpty() && cfgObj != null) {
                httpRequest("POST", "http://" + host + ":" + HTTP_PORT + "/config_from_phone", cfgObj.toString(), 1500);
            }
        });
    }

    public void shutdown() {
        running = false;
        pollingActive = false;
        handler.removeCallbacksAndMessages(null);
        thread.quitSafely();
    }

    private void scheduleNextPoll(long delayMs) {
        if (!running || !pollingActive) return;
        handler.postDelayed(() -> {
            if (!running || !pollingActive) return;
            pollSyncStateOnce();
            long interval = !connectedNow ? 2800L : (fastPollMode ? 450L : 1700L);
            scheduleNextPoll(interval);
        }, delayMs);
    }

    private void pollSyncStateOnce() {
        String host = resolveActiveHost();
        if (host.isEmpty()) {
            connectedNow = false;
            notifyStatus(false, "Ожидание ПК (USB ADB или Wi-Fi)");
            return;
        }
        String url = "http://" + host + ":" + HTTP_PORT + "/sync_state?cv=" + knownConfigVersion;
        String resp = httpRequest("GET", url, null, 950);
        if (resp == null || !resp.contains("\"ok\"")) {
            activeHost = "";
            connectedNow = false;
            notifyStatus(false, "Ожидание ПК (USB ADB или Wi-Fi)");
            return;
        }
        connectedNow = true;
        notifyStatus(true, "127.0.0.1".equals(host) ? "USB кабель (ADB подключён)" : ("Wi-Fi ПК (" + host + ")"));

        try {
            JSONObject o = new JSONObject(resp);
            SyncStateSnapshot s = new SyncStateSnapshot();
            s.configVersion = o.optInt("configVersion", knownConfigVersion);
            knownConfigVersion = s.configVersion;
            s.designStyle = o.optString("designStyle", "");
            s.syncSourceMode = o.optString("syncSourceMode", "");
            s.iconStyle = o.optString("iconStyle", "");
            s.iconWidthDp = o.optInt("iconWidthDp", 0);
            s.iconHeightDp = o.optInt("iconHeightDp", 0);
            s.fontPreset = o.optString("fontPreset", "");
            s.fontSizeScalePct = o.optInt("fontSizeScalePct", 0);
            s.geminiApiKey = o.optString("geminiApiKey", "");
            s.geminiModel = o.optString("geminiModel", "");
            s.wakeWords = o.optString("wakeWords", "");
            s.privateDnsHost = o.optString("privateDnsHost", "");
            s.privateDnsEnabled = o.optBoolean("privateDnsEnabled", false);
            s.pcVolume = o.optInt("pcVolume", 50);
            s.playingTitle = o.optString("playingTitle", "");
            s.playingArtist = o.optString("playingArtist", "");
            s.playingApp = o.optString("playingApp", "ПК");
            s.isPlaying = o.optBoolean("isPlaying", false);
            s.bass = o.optInt("bass", 0);
            s.mid = o.optInt("mid", 0);
            s.high = o.optInt("high", 0);
            s.r = o.optInt("r", 0);
            s.g = o.optInt("g", 212);
            s.b = o.optInt("b", 255);
            s.colorHex = o.optString("colorHex", "#00D4FF");
            s.openRgbCount = o.optInt("openRgbCount", 0);
            s.openRgbStatus = o.optString("openRgbStatus", "");
            s.workspacesJson = o.optJSONArray("workspaces");

            JSONArray cmds = o.optJSONArray("commands");
            if (cmds != null) {
                for (int i = 0; i < cmds.length(); i++) {
                    JSONObject c = cmds.optJSONObject(i);
                    if (c != null) {
                        s.commands.add(new RemoteCommand(
                                c.optLong("id", i),
                                c.optString("action", ""),
                                c.optString("target", ""),
                                c.optString("extra", "")));
                    }
                }
            }
            latestState = s;
            if (bridgeListener != null) bridgeListener.onStateSynced(s);
        } catch (Exception ignored) {}
    }

    private void deliverColor(int r, int g, int b, boolean manual) {
        String hex = String.format("#%02X%02X%02X", r, g, b);
        String json = String.format(
                "{\"r\":%d,\"g\":%d,\"b\":%d,\"hex\":\"%s\",\"manual\":%s}",
                r, g, b, hex, manual ? "true" : "false"
        );

        String host = resolveActiveHost();
        if (!host.isEmpty() && httpRequest("POST", "http://" + host + ":" + HTTP_PORT + "/color", json, 750) != null) {
            connectedNow = true;
            notifyStatus(true, "127.0.0.1".equals(host) ? "USB кабель (ADB подключён)" : ("Wi-Fi ПК (" + host + ")"));
            return;
        }
        activeHost = "";
        connectedNow = false;
        notifyStatus(false, "Нет связи с ПК (" + hex + ")");
    }

    private String resolveLanTarget() {
        if (!customIp.isEmpty()) return customIp;
        return discoveredIp;
    }

    private void discoverLanPcIfNeeded() {
        long now = System.currentTimeMillis();
        if (now - lastDiscoveryMs < 6000) return;
        lastDiscoveryMs = now;

        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(450);

            byte[] msg = "MDSYNC_DISCOVER".getBytes(StandardCharsets.UTF_8);
            DatagramPacket req = new DatagramPacket(
                    msg, msg.length, InetAddress.getByName("255.255.255.255"), UDP_PORT
            );
            socket.send(req);

            byte[] buf = new byte[256];
            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            socket.receive(resp);
            String reply = new String(resp.getData(), 0, resp.getLength(), StandardCharsets.UTF_8);
            if (reply.startsWith("MDSYNC_HERE:")) {
                discoveredIp = resp.getAddress().getHostAddress();
            }
        } catch (Exception ignored) {
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (Exception ignored) {}
            }
        }
    }

    private boolean pingHost(String host) {
        String r = httpRequest("GET", "http://" + host + ":" + HTTP_PORT + "/ping", null, 420);
        return r != null && r.contains("\"ok\"");
    }

    private static String httpRequest(String method, String urlStr, String jsonBody, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                    os.flush();
                }
            }
            if (conn.getResponseCode() != 200) return null;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                return sb.toString();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void notifyStatus(boolean connected, String label) {
        if (statusListener != null) {
            statusListener.onConnectionChanged(connected, label);
        }
    }
}
