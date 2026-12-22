package com.md3.ambientsync;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Prioritized Multi-Device Bluetooth LE Controller (up to 6 devices, v2.2.0):
 * - Manages up to MAX_CONFIGURED_DEVICES = 6 RGB LED / Nollie BLE targets sorted by user Priority (1..6)
 * - Supports both MELK/ELK (`0x7e ...`) and TRIONES/MAGIC (`0x56 ...`) GATT protocols
 * - Multi-pass round-robin wave scheduler ("в несколько подходов") handles 1..6 devices cleanly even on
 *   older BT controllers (S3 Neo) that cap simultaneous active LE links by rotating batches in priority order
 */
public final class BleStripController {
    public static final int MAX_CONFIGURED_DEVICES = 6;
    private static final int PASS_BATCH_SIZE = 2; // connects 2 prioritized devices per multi-pass wave
    private static final long MULTI_PASS_SETTLE_MS = 1650L;

    public static final String DEFAULT_TARGET_NAME = "MELK-OA10";
    private static final String PREF_SELECTED_MAC = "ble_selected_mac";
    private static final String PREF_SELECTED_NAME = "ble_selected_name";
    private static final String PREF_TARGETS_JSON = "ble_targets_v22_json";

    private static final UUID SERVICE_FFF0 = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_FFF3 = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb");
    private static final UUID SERVICE_FFE0 = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_FFE1 = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    private static final UUID SERVICE_FFD5 = UUID.fromString("0000ffd5-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_FFD9 = UUID.fromString("0000ffd9-0000-1000-8000-00805f9b34fb");
    private static final UUID SERVICE_FFE5 = UUID.fromString("0000ffe5-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_FFE9 = UUID.fromString("0000ffe9-0000-1000-8000-00805f9b34fb");

    public interface StatusListener {
        void onBleStatusChanged(boolean connected, String label);
    }

    public interface DevicePickerListener {
        void onDevicesUpdated(List<BleDeviceCandidate> devices, boolean scanning);
    }

    public enum Protocol {
        MELK_7E,
        TRIONES_56
    }

    public static final class ConfiguredBleDevice {
        public final String mac;
        public String name;
        public int priority; // 0 = highest
        public boolean enabled;
        public boolean connected;
        public boolean ready;
        public long lastColorSentMs;

        public ConfiguredBleDevice(String mac, String name, int priority, boolean enabled) {
            this.mac = mac;
            this.name = name == null ? "" : name;
            this.priority = priority;
            this.enabled = enabled;
        }
    }

    public static final class BleDeviceCandidate {
        public final String mac;
        public final String name;
        public final int rssi;
        public final boolean selected;
        public final boolean connected;

        BleDeviceCandidate(String mac, String name, int rssi, boolean selected, boolean connected) {
            this.mac = mac;
            this.name = name == null ? "" : name;
            this.rssi = rssi;
            this.selected = selected;
            this.connected = connected;
        }
    }

    private static final class WriteItem {
        final byte[] payload;
        final long delayAfterMs;
        final boolean markReadyAfter;

        WriteItem(byte[] payload, long delayAfterMs, boolean markReadyAfter) {
            this.payload = payload;
            this.delayAfterMs = delayAfterMs;
            this.markReadyAfter = markReadyAfter;
        }
    }

    private final class GattSession {
        final ConfiguredBleDevice target;
        BluetoothGatt gatt;
        BluetoothGattCharacteristic writeChar;
        Protocol protocol = Protocol.MELK_7E;
        final ArrayDeque<WriteItem> writeQueue = new ArrayDeque<>();
        volatile boolean writingInFlight = false;
        volatile boolean connected = false;
        volatile boolean ready = false;
        volatile long currentStepDelayMs = 40L;
        int failCount = 0;

        GattSession(ConfiguredBleDevice target) {
            this.target = target;
        }

        final BluetoothGattCallback callback = new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
                bleHandler.post(() -> {
                    if (destroyed) return;
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        connected = true;
                        ready = false;
                        failCount = 0;
                        target.connected = true;
                        updateCompositeStatus();
                        try { g.discoverServices(); } catch (SecurityException ignored) {}
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        connected = false;
                        ready = false;
                        target.connected = false;
                        target.ready = false;
                        writeChar = null;
                        writeQueue.clear();
                        writingInFlight = false;
                        closeSessionInternal(GattSession.this);
                        updateCompositeStatus();
                        if (enabledTargetsCount() <= PASS_BATCH_SIZE && !destroyed && !pickerActive) {
                            bleHandler.postDelayed(() -> openSessionForTarget(target), 3500L);
                        }
                    }
                });
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt g, int status) {
                bleHandler.post(() -> {
                    if (destroyed || status != BluetoothGatt.GATT_SUCCESS) return;
                    BluetoothGattCharacteristic found = findWriteChar(g, target.name, GattSession.this);
                    if (found == null) {
                        target.ready = false;
                        updateCompositeStatus();
                        return;
                    }
                    writeChar = found;
                    writeQueue.clear();
                    writingInFlight = false;

                    if (protocol == Protocol.TRIONES_56) {
                        enqueue(new byte[]{(byte) 0xcc, 0x23, 0x33}, 140L, true);
                        enqueue(buildColorPacket(Protocol.TRIONES_56, lastR, lastG, lastB), 40L, false);
                    } else {
                        enqueue(new byte[]{0x7e, 0x07, (byte) 0x83}, 380L, false);
                        enqueue(new byte[]{0x7e, 0x04, 0x04}, 380L, false);
                        enqueue(new byte[]{0x7e, 0x04, 0x04, (byte) 0xf0, 0x00, 0x01, (byte) 0xff, 0x00, (byte) 0xef}, 150L, true);
                        enqueue(buildColorPacket(Protocol.MELK_7E, lastR, lastG, lastB), 40L, false);
                    }
                });
            }

            @Override
            public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
                bleHandler.post(() -> {
                    if (currentStepDelayMs <= 80L) {
                        writingInFlight = false;
                        pump();
                    }
                });
            }
        };

        void enqueue(byte[] payload, long delayAfterMs, boolean markReadyAfter) {
            writeQueue.addLast(new WriteItem(payload, delayAfterMs, markReadyAfter));
            if (!writingInFlight) pump();
        }

        @SuppressWarnings("deprecation")
        void pump() {
            if (destroyed || writingInFlight || gatt == null || writeChar == null) return;
            final WriteItem next = writeQueue.pollFirst();
            if (next == null) return;
            writingInFlight = true;
            currentStepDelayMs = next.delayAfterMs;
            try {
                int props = writeChar.getProperties();
                int writeType = (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                        ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                boolean ok;
                if (Build.VERSION.SDK_INT >= 33) {
                    ok = (gatt.writeCharacteristic(writeChar, next.payload, writeType) == 0);
                } else {
                    writeChar.setWriteType(writeType);
                    writeChar.setValue(next.payload);
                    ok = gatt.writeCharacteristic(writeChar);
                }
                if (next.markReadyAfter && ok) {
                    ready = true;
                    target.ready = true;
                    target.lastColorSentMs = System.currentTimeMillis();
                    updateCompositeStatus();
                    if (pickerActive) dispatchPickerSnapshot(scanning);
                } else if (ok && ready) {
                    target.lastColorSentMs = System.currentTimeMillis();
                }
                bleHandler.postDelayed(() -> {
                    if (writingInFlight) {
                        writingInFlight = false;
                        pump();
                    }
                }, Math.max(85L, next.delayAfterMs));
            } catch (SecurityException e) {
                writingInFlight = false;
            }
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final BluetoothAdapter btAdapter;
    private final HandlerThread bleThread;
    private final Handler bleHandler;

    private final List<ConfiguredBleDevice> configuredDevices = new ArrayList<>();
    private final Map<String, GattSession> activeSessions = new LinkedHashMap<>();
    private final Map<String, BleDeviceCandidate> discoveredMap = new LinkedHashMap<>();

    private BluetoothLeScanner leScanner;
    private volatile boolean scanning = false;
    private volatile boolean pickerActive = false;
    private volatile boolean destroyed = false;
    private volatile int lastR = 0, lastG = 212, lastB = 255;
    private int currentPassStartIdx = 0;
    private boolean multiPassScheduled = false;
    private long lastPickerNotifyMs = 0L;

    private StatusListener listener;
    private DevicePickerListener pickerListener;

    public BleStripController(Context ctx, SharedPreferences prefs) {
        this.context = ctx.getApplicationContext();
        this.prefs = prefs;
        BluetoothManager bm = (BluetoothManager) this.context.getSystemService(Context.BLUETOOTH_SERVICE);
        this.btAdapter = bm != null ? bm.getAdapter() : null;
        this.bleThread = new HandlerThread("BleMultiPassThread");
        this.bleThread.start();
        this.bleHandler = new Handler(this.bleThread.getLooper());
        loadConfiguredDevices();
    }

    private void loadConfiguredDevices() {
        configuredDevices.clear();
        String json = prefs.getString(PREF_TARGETS_JSON, "");
        if (!json.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length() && configuredDevices.size() < MAX_CONFIGURED_DEVICES; i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String mac = o.optString("mac", "").trim();
                    if (mac.isEmpty()) continue;
                    ConfiguredBleDevice dev = new ConfiguredBleDevice(
                            mac,
                            o.optString("name", mac),
                            o.optInt("priority", i),
                            o.optBoolean("enabled", true));
                    configuredDevices.add(dev);
                }
            } catch (Exception ignored) { configuredDevices.clear(); }
        }
        if (configuredDevices.isEmpty()) {
            String legacyMac = prefs.getString(PREF_SELECTED_MAC, "").trim();
            String legacyName = prefs.getString(PREF_SELECTED_NAME, DEFAULT_TARGET_NAME).trim();
            if (!legacyMac.isEmpty()) {
                configuredDevices.add(new ConfiguredBleDevice(legacyMac, legacyName, 0, true));
                saveConfiguredDevices();
            }
        }
        normalizePrioritiesLocked();
    }

    private void normalizePrioritiesLocked() {
        Collections.sort(configuredDevices, (a, b) -> Integer.compare(a.priority, b.priority));
        for (int i = 0; i < configuredDevices.size(); i++) {
            configuredDevices.get(i).priority = i;
        }
    }

    private void saveConfiguredDevices() {
        normalizePrioritiesLocked();
        JSONArray arr = new JSONArray();
        for (ConfiguredBleDevice d : configuredDevices) {
            try {
                JSONObject o = new JSONObject();
                o.put("mac", d.mac);
                o.put("name", d.name);
                o.put("priority", d.priority);
                o.put("enabled", d.enabled);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        String firstMac = configuredDevices.isEmpty() ? "" : configuredDevices.get(0).mac;
        String firstName = configuredDevices.isEmpty() ? DEFAULT_TARGET_NAME : configuredDevices.get(0).name;
        prefs.edit()
                .putString(PREF_TARGETS_JSON, arr.toString())
                .putString(PREF_SELECTED_MAC, firstMac)
                .putString(PREF_SELECTED_NAME, firstName)
                .apply();
    }

    public List<ConfiguredBleDevice> getConfiguredDevices() {
        List<ConfiguredBleDevice> copy = new ArrayList<>();
        for (ConfiguredBleDevice d : configuredDevices) {
            ConfiguredBleDevice c = new ConfiguredBleDevice(d.mac, d.name, d.priority, d.enabled);
            GattSession gs = activeSessions.get(d.mac.toUpperCase(Locale.US));
            c.connected = gs != null && gs.connected;
            c.ready = gs != null && gs.ready;
            c.lastColorSentMs = d.lastColorSentMs;
            copy.add(c);
        }
        return copy;
    }

    public void setStatusListener(StatusListener listener) { this.listener = listener; }

    public String getSelectedName() {
        List<ConfiguredBleDevice> enabled = getEnabledDevicesSorted();
        if (enabled.isEmpty()) return DEFAULT_TARGET_NAME;
        if (enabled.size() == 1) return enabled.get(0).name.isEmpty() ? enabled.get(0).mac : enabled.get(0).name;
        return enabled.get(0).name + " (+" + (enabled.size() - 1) + ")";
    }

    public String getSelectedMac() {
        List<ConfiguredBleDevice> enabled = getEnabledDevicesSorted();
        return enabled.isEmpty() ? "" : enabled.get(0).mac;
    }

    private List<ConfiguredBleDevice> getEnabledDevicesSorted() {
        List<ConfiguredBleDevice> list = new ArrayList<>();
        for (ConfiguredBleDevice d : configuredDevices) if (d.enabled) list.add(d);
        Collections.sort(list, (a, b) -> Integer.compare(a.priority, b.priority));
        return list;
    }

    private int enabledTargetsCount() {
        int c = 0;
        for (ConfiguredBleDevice d : configuredDevices) if (d.enabled) c++;
        return c;
    }

    public void startOrReconnect() {
        if (destroyed) return;
        bleHandler.post(this::connectInternal);
    }

    public void shutdown() {
        destroyed = true;
        bleHandler.post(() -> {
            stopScanInternal();
            closeAllSessions();
            bleThread.quitSafely();
        });
    }

    public void setColor(final int r, final int g, final int b) {
        this.lastR = clamp(r);
        this.lastG = clamp(g);
        this.lastB = clamp(b);
        if (destroyed) return;
        bleHandler.post(() -> {
            if (activeSessions.isEmpty()) {
                connectInternal();
                return;
            }
            for (GattSession s : new ArrayList<>(activeSessions.values())) {
                if (s.connected && s.ready && s.writeChar != null) {
                    s.enqueue(buildColorPacket(s.protocol, lastR, lastG, lastB), 38L, false);
                }
            }
            if (enabledTargetsCount() > PASS_BATCH_SIZE) {
                scheduleMultiPassStep(180L);
            }
        });
    }

    public void turnOffAllStrips() {
        setColor(0, 0, 0);
    }

    public void startDevicePickerScan(final DevicePickerListener listener) {
        this.pickerListener = listener;
        this.pickerActive = true;
        bleHandler.post(() -> {
            discoveredMap.clear();
            for (ConfiguredBleDevice dev : configuredDevices) {
                GattSession gs = activeSessions.get(dev.mac.toUpperCase(Locale.US));
                discoveredMap.put(dev.mac, new BleDeviceCandidate(
                        dev.mac, dev.name, -48, true, gs != null && gs.ready));
            }
            dispatchPickerSnapshot(true);
            stopScanInternal();
            startScanInternal(true);
        });
    }

    public void stopDevicePickerScan() {
        this.pickerActive = false;
        this.pickerListener = null;
        bleHandler.post(this::stopScanInternal);
    }

    /** Adds or selects up to 6 BLE devices with Priority preservation! */
    public void selectTargetDevice(final String mac, final String name) {
        addOrEnableDevice(mac, name);
    }

    public boolean addOrEnableDevice(final String mac, final String name) {
        if (mac == null || mac.trim().isEmpty()) return false;
        String cleanMac = mac.trim();
        String cleanName = (name == null || name.trim().isEmpty()) ? cleanMac : name.trim();
        ConfiguredBleDevice found = findConfigured(cleanMac);
        if (found != null) {
            found.name = cleanName;
            found.enabled = true;
        } else {
            if (configuredDevices.size() >= MAX_CONFIGURED_DEVICES) {
                return false;
            }
            configuredDevices.add(new ConfiguredBleDevice(cleanMac, cleanName, configuredDevices.size(), true));
        }
        saveConfiguredDevices();
        bleHandler.post(() -> {
            closeAllSessions();
            connectInternal();
        });
        return true;
    }

    public void removeDevice(final String mac) {
        if (mac == null) return;
        for (int i = 0; i < configuredDevices.size(); i++) {
            if (configuredDevices.get(i).mac.equalsIgnoreCase(mac)) {
                configuredDevices.remove(i);
                break;
            }
        }
        saveConfiguredDevices();
        bleHandler.post(() -> {
            closeAllSessions();
            connectInternal();
        });
    }

    public void setDeviceEnabled(final String mac, final boolean enabled) {
        ConfiguredBleDevice d = findConfigured(mac);
        if (d != null) {
            d.enabled = enabled;
            saveConfiguredDevices();
            bleHandler.post(() -> {
                closeAllSessions();
                connectInternal();
            });
        }
    }

    public void moveDevicePriority(final String mac, final int delta) {
        normalizePrioritiesLocked();
        int idx = -1;
        for (int i = 0; i < configuredDevices.size(); i++) {
            if (configuredDevices.get(i).mac.equalsIgnoreCase(mac)) {
                idx = i;
                break;
            }
        }
        int next = idx + delta;
        if (idx < 0 || next < 0 || next >= configuredDevices.size()) return;
        ConfiguredBleDevice item = configuredDevices.remove(idx);
        configuredDevices.add(next, item);
        for (int i = 0; i < configuredDevices.size(); i++) configuredDevices.get(i).priority = i;
        saveConfiguredDevices();
        updateCompositeStatus();
    }

    public void resetToDefaultAutoSearch() {
        configuredDevices.clear();
        saveConfiguredDevices();
        bleHandler.post(() -> {
            closeAllSessions();
            notifyStatus(false, "Поиск " + DEFAULT_TARGET_NAME + "...");
            startScanInternal(false);
        });
    }

    private ConfiguredBleDevice findConfigured(String mac) {
        if (mac == null) return null;
        for (ConfiguredBleDevice d : configuredDevices) {
            if (d.mac.equalsIgnoreCase(mac)) return d;
        }
        return null;
    }

    private boolean hasBlePermissions() {
        if (btAdapter == null || !btAdapter.isEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 31) {
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return false;
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) return false;
        } else {
            if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                    && context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    private void connectInternal() {
        if (destroyed || btAdapter == null) return;
        if (!btAdapter.isEnabled()) {
            notifyStatus(false, "Bluetooth выкл");
            return;
        }
        if (!hasBlePermissions()) {
            notifyStatus(false, "BLE: нужны права");
            return;
        }
        List<ConfiguredBleDevice> enabled = getEnabledDevicesSorted();
        if (enabled.isEmpty()) {
            startScanInternal(false);
            return;
        }
        currentPassStartIdx = 0;
        runMultiPassWave();
    }

    /** Connects PASS_BATCH_SIZE devices sorted by priority and cycles waves for up to 6 devices! */
    private void runMultiPassWave() {
        if (destroyed || pickerActive) return;
        List<ConfiguredBleDevice> enabled = getEnabledDevicesSorted();
        if (enabled.isEmpty()) return;

        int n = enabled.size();
        if (n <= PASS_BATCH_SIZE) {
            for (ConfiguredBleDevice d : enabled) {
                openSessionForTarget(d);
            }
            return;
        }

        // Rotate batch while closing older sessions so hardware handles up to 6 devices cleanly in passes
        int start = currentPassStartIdx % n;
        List<ConfiguredBleDevice> batch = new ArrayList<>();
        for (int k = 0; k < PASS_BATCH_SIZE; k++) {
            batch.add(enabled.get((start + k) % n));
        }

        for (String macKey : new ArrayList<>(activeSessions.keySet())) {
            boolean keep = false;
            for (ConfiguredBleDevice bd : batch) {
                if (bd.mac.equalsIgnoreCase(macKey)) keep = true;
            }
            if (!keep) {
                GattSession old = activeSessions.remove(macKey);
                closeSessionInternal(old);
            }
        }

        for (ConfiguredBleDevice bd : batch) {
            openSessionForTarget(bd);
        }

        currentPassStartIdx = (start + PASS_BATCH_SIZE) % n;
        scheduleMultiPassStep(MULTI_PASS_SETTLE_MS);
    }

    private void scheduleMultiPassStep(long delayMs) {
        if (multiPassScheduled || destroyed) return;
        multiPassScheduled = true;
        bleHandler.postDelayed(() -> {
            multiPassScheduled = false;
            if (!destroyed && !pickerActive && enabledTargetsCount() > PASS_BATCH_SIZE) {
                runMultiPassWave();
            }
        }, delayMs);
    }

    private void openSessionForTarget(ConfiguredBleDevice target) {
        if (destroyed || target == null) return;
        String key = target.mac.toUpperCase(Locale.US);
        GattSession existing = activeSessions.get(key);
        if (existing != null && existing.connected) {
            if (existing.ready && existing.writeChar != null) {
                existing.enqueue(buildColorPacket(existing.protocol, lastR, lastG, lastB), 38L, false);
            }
            return;
        }
        try {
            BluetoothDevice dev = btAdapter.getRemoteDevice(target.mac);
            GattSession session = new GattSession(target);
            activeSessions.put(key, session);
            session.gatt = dev.connectGatt(context, false, session.callback, BluetoothDevice.TRANSPORT_LE);
            updateCompositeStatus();
        } catch (Exception e) {
            notifyStatus(false, target.name + ": ошибка подключения");
        }
    }

    private void updateCompositeStatus() {
        List<ConfiguredBleDevice> enabled = getEnabledDevicesSorted();
        int readyCount = 0;
        for (GattSession s : activeSessions.values()) if (s.ready) readyCount++;
        if (enabled.isEmpty()) {
            notifyStatus(false, "BLE: " + DEFAULT_TARGET_NAME);
        } else if (enabled.size() == 1) {
            ConfiguredBleDevice first = enabled.get(0);
            notifyStatus(readyCount > 0, (readyCount > 0 ? first.name + " подкл." : first.name + "..."));
        } else {
            notifyStatus(readyCount > 0, "BLE " + readyCount + "/" + enabled.size() + " (№1 " + enabled.get(0).name + ")");
        }
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            handleScanResult(result);
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            for (ScanResult r : results) handleScanResult(r);
        }
    };

    private void handleScanResult(ScanResult result) {
        if (result == null || result.getDevice() == null || destroyed) return;
        try {
            BluetoothDevice dev = result.getDevice();
            String mac = dev.getAddress();
            String name = dev.getName();
            if ((name == null || name.isEmpty()) && result.getScanRecord() != null) {
                name = result.getScanRecord().getDeviceName();
            }
            String cleanName = name == null ? "" : name.trim();
            int rssi = result.getRssi();

            if (pickerActive) {
                BleDeviceCandidate prev = discoveredMap.get(mac);
                String keepName = !cleanName.isEmpty() ? cleanName : (prev != null ? prev.name : "");
                ConfiguredBleDevice cfg = findConfigured(mac);
                boolean isSel = cfg != null && cfg.enabled;
                GattSession gs = activeSessions.get(mac.toUpperCase(Locale.US));
                discoveredMap.put(mac, new BleDeviceCandidate(mac, keepName, rssi, isSel, gs != null && gs.ready));
                long now = SystemClock.elapsedRealtime();
                if (prev == null || Math.abs(prev.rssi - rssi) >= 6 || (now - lastPickerNotifyMs) > 450L) {
                    lastPickerNotifyMs = now;
                    dispatchPickerSnapshot(scanning);
                }
                return;
            }

            if (cleanName.isEmpty()) return;
            String upper = cleanName.toUpperCase(Locale.US);
            if (configuredDevices.isEmpty() && (upper.equals(DEFAULT_TARGET_NAME) || upper.startsWith("MELK"))) {
                stopScanInternal();
                ConfiguredBleDevice auto = new ConfiguredBleDevice(mac, cleanName, 0, true);
                configuredDevices.add(auto);
                saveConfiguredDevices();
                openSessionForTarget(auto);
            }
        } catch (SecurityException ignored) {}
    }

    private void dispatchPickerSnapshot(boolean stillScanning) {
        if (pickerListener == null) return;
        List<BleDeviceCandidate> list = new ArrayList<>(discoveredMap.values());
        Collections.sort(list, (a, b) -> {
            if (a.selected != b.selected) return a.selected ? -1 : 1;
            int sa = scoreDeviceName(a.name);
            int sb = scoreDeviceName(b.name);
            if (sa != sb) return Integer.compare(sb, sa);
            return Integer.compare(b.rssi, a.rssi);
        });
        pickerListener.onDevicesUpdated(list, stillScanning);
    }

    private static int scoreDeviceName(String name) {
        if (name == null || name.isEmpty()) return 0;
        String u = name.toUpperCase(Locale.US);
        return (u.contains("MELK") || u.contains("ELK") || u.contains("NOLLIE") || u.contains("TRIONES") || u.contains("LED")) ? 3 : 2;
    }

    private void startScanInternal(final boolean forPicker) {
        if (scanning || destroyed || !hasBlePermissions()) return;
        try {
            leScanner = btAdapter.getBluetoothLeScanner();
            if (leScanner == null) {
                if (forPicker) dispatchPickerSnapshot(false);
                else notifyStatus(false, "BLE сканнер недоступен");
                return;
            }
            scanning = true;
            if (forPicker) dispatchPickerSnapshot(true);
            else notifyStatus(false, "Поиск " + getSelectedName() + "...");

            leScanner.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback);
            bleHandler.postDelayed(() -> {
                if (scanning && pickerActive == forPicker) {
                    stopScanInternal();
                    if (forPicker) dispatchPickerSnapshot(false);
                    else if (activeSessions.isEmpty()) notifyStatus(false, getSelectedName() + " (тап=выбор)");
                }
            }, forPicker ? 11000L : 8500L);
        } catch (SecurityException e) {
            scanning = false;
            if (forPicker) dispatchPickerSnapshot(false);
        }
    }

    private void stopScanInternal() {
        if (!scanning || leScanner == null) return;
        scanning = false;
        try { leScanner.stopScan(scanCallback); } catch (Exception ignored) {}
    }

    private static BluetoothGattCharacteristic findWriteChar(BluetoothGatt g, String name, GattSession session) {
        String u = (name == null ? "" : name).toUpperCase(Locale.US);
        boolean triones = u.contains("TRIONES") || u.contains("MAGIC");
        UUID[][] pairs = new UUID[][]{
                {SERVICE_FFF0, CHAR_FFF3},
                {SERVICE_FFE0, CHAR_FFE1},
                {SERVICE_FFD5, CHAR_FFD9},
                {SERVICE_FFE5, CHAR_FFE9}
        };
        for (int i = 0; i < pairs.length; i++) {
            BluetoothGattService svc = g.getService(pairs[i][0]);
            if (svc != null) {
                BluetoothGattCharacteristic ch = svc.getCharacteristic(pairs[i][1]);
                if (ch != null) {
                    session.protocol = (i >= 2 || triones) ? Protocol.TRIONES_56 : Protocol.MELK_7E;
                    return ch;
                }
            }
        }
        for (BluetoothGattService s : g.getServices()) {
            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                int p = c.getProperties();
                if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                        || (p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
                    session.protocol = triones ? Protocol.TRIONES_56 : Protocol.MELK_7E;
                    return c;
                }
            }
        }
        return null;
    }

    private static byte[] buildColorPacket(Protocol proto, int r, int g, int b) {
        if (proto == Protocol.TRIONES_56) {
            return new byte[]{0x56, (byte) clamp(r), (byte) clamp(g), (byte) clamp(b), 0x00, (byte) 0xf0, (byte) 0xaa};
        }
        return new byte[]{0x7e, 0x00, 0x05, 0x03, (byte) clamp(r), (byte) clamp(g), (byte) clamp(b), 0x00, (byte) 0xef};
    }

    private static int clamp(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    private void closeSessionInternal(GattSession s) {
        if (s != null && s.gatt != null) {
            try { s.gatt.disconnect(); } catch (Exception ignored) {}
            try { s.gatt.close(); } catch (Exception ignored) {}
            s.gatt = null;
        }
    }

    private void closeAllSessions() {
        for (GattSession s : activeSessions.values()) closeSessionInternal(s);
        activeSessions.clear();
    }

    private void notifyStatus(boolean isConn, String label) {
        if (listener != null) listener.onBleStatusChanged(isConn, label);
    }
}
