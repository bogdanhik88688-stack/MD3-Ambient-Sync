package com.md3.ambientsync;

import android.os.Handler;
import android.os.HandlerThread;

import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Streams determined RGB colors to the Windows PC companion over:
 * 1) USB ADB reverse tunnel (http://127.0.0.1:18493/color)
 * 2) Auto-discovered or user-entered LAN Wi-Fi IP (UDP discovery on 18494 -> HTTP 18493)
 */
public final class PcSyncClient {
    public interface StatusListener {
        void onConnectionChanged(boolean connected, String label);
    }

    private static final int HTTP_PORT = 18493;
    private static final int UDP_PORT = 18494;

    private final HandlerThread thread;
    private final Handler handler;
    private final Object lock = new Object();

    private volatile boolean running = true;
    private volatile String customIp = "";
    private volatile String discoveredIp = "";
    private volatile boolean pendingSend = false;
    private int pendingR, pendingG, pendingB;
    private boolean pendingForce;
    private StatusListener statusListener;
    private long lastDiscoveryMs = 0L;

    public PcSyncClient() {
        this.thread = new HandlerThread("PcSyncNetworkThread");
        this.thread.start();
        this.handler = new Handler(this.thread.getLooper());
    }

    public void setStatusListener(StatusListener listener) {
        this.statusListener = listener;
    }

    public void setCustomIp(String ip) {
        this.customIp = ip == null ? "" : ip.trim();
    }

    public void checkConnectionOnce() {
        handler.post(this::checkHealth);
    }

    public String getCustomIp() {
        return customIp;
    }

    public String getDiscoveredIp() {
        return discoveredIp;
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

    public void shutdown() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        thread.quitSafely();
    }

    private void scheduleHeartbeat() {
        handler.postDelayed(() -> {
            if (!running) return;
            checkHealth();
            scheduleHeartbeat();
        }, 4000);
    }

    private void checkHealth() {
        if (pingHost("127.0.0.1")) {
            notifyStatus(true, "USB кабель (ADB подключён)");
            return;
        }
        String lan = resolveLanTarget();
        if (lan != null && !lan.isEmpty() && pingHost(lan)) {
            notifyStatus(true, "Wi-Fi ПК (" + lan + ")");
            return;
        }
        discoverLanPcIfNeeded();
        if (!discoveredIp.isEmpty() && pingHost(discoveredIp)) {
            notifyStatus(true, "Wi-Fi ПК (" + discoveredIp + ")");
        } else {
            notifyStatus(false, "Ожидание ПК (USB ADB или Wi-Fi)");
        }
    }

    private void deliverColor(int r, int g, int b, boolean manual) {
        String hex = String.format("#%02X%02X%02X", r, g, b);
        String json = String.format(
                "{\"r\":%d,\"g\":%d,\"b\":%d,\"hex\":\"%s\",\"manual\":%s}",
                r, g, b, hex, manual ? "true" : "false"
        );

        if (postJson("127.0.0.1", json)) {
            notifyStatus(true, "USB кабель (ADB подключён)");
            return;
        }

        String lan = resolveLanTarget();
        if (lan != null && !lan.isEmpty() && postJson(lan, json)) {
            notifyStatus(true, "Wi-Fi ПК (" + lan + ")");
            return;
        }

        discoverLanPcIfNeeded();
        if (!discoveredIp.isEmpty() && postJson(discoveredIp, json)) {
            notifyStatus(true, "Wi-Fi ПК (" + discoveredIp + ")");
        } else {
            notifyStatus(false, "Нет связи с ПК (" + hex + ")");
        }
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
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + host + ":" + HTTP_PORT + "/ping");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(450);
            conn.setReadTimeout(450);
            return conn.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private boolean postJson(String host, String json) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + host + ":" + HTTP_PORT + "/color");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(600);
            conn.setReadTimeout(700);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
                os.flush();
            }
            return conn.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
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
