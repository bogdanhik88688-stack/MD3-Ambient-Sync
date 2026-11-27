package com.md3.ambientsync;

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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Controls any user-selected Bluetooth Low Energy RGB LED strip/lamp controller.
 * Defaults to MELK-OA10 auto-discovery, and allows scanning and picking any BLE device in UI.
 * Supports:
 * - MELK / ELK-BLEDOM protocol (fff0/fff3, ffe0/ffe1): [7e 07 83], [7e 04 04], [7e 00 05 03 RR GG BB 00 ef]
 * - Triones / MagicHome / LEDBLE protocol (ffd5/ffd9, ffe5/ffe9): [cc 23 33], [56 RR GG BB 00 f0 aa]
 */
public final class BleStripController {
    public interface StatusListener {
        void onBleStatusChanged(boolean connected, String statusLabel);
    }

    public interface PickerListener {
        void onDevicesUpdated(List<BleDeviceCandidate> devices, boolean scanning);
    }

    public static final class BleDeviceCandidate {
        public final String mac;
        public final String name;
        public final int rssi;
        public final boolean selected;
        public final boolean connected;

        BleDeviceCandidate(String mac, String name, int rssi, boolean selected, boolean connected) {
            this.mac = mac;
            this.name = name;
            this.rssi = rssi;
            this.selected = selected;
            this.connected = connected;
        }
    }

    private enum Protocol {
        MELK_7E,
        TRIONES_56
    }

    private static final String DEFAULT_TARGET_NAME = "MELK-OA10";
    private static final String PREF_LEGACY_MAC = "melk_oa10_mac";
    private static final String PREF_SELECTED_MAC = "ble_selected_mac";
    private static final String PREF_SELECTED_NAME = "ble_selected_name";

    private static final UUID SERVICE_FFF0 = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_FFF3 = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb");
    private static final UUID SERVICE_FFE0 = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_FFE1 = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    private static final UUID SERVICE_FFD5 = UUID.fromString("0000ffd5-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_FFD9 = UUID.fromString("0000ffd9-0000-1000-8000-00805f9b34fb");
    private static final UUID SERVICE_FFE5 = UUID.fromString("0000ffe5-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_FFE9 = UUID.fromString("0000ffe9-0000-1000-8000-00805f9b34fb");

    private final Context context;
    private final SharedPreferences prefs;
    private final HandlerThread bleThread;
    private final Handler bleHandler;
    private final ArrayDeque<WriteItem> writeQueue = new ArrayDeque<>();
    private final Map<String, BleDeviceCandidate> discoveredMap = new LinkedHashMap<>();

    private BluetoothManager btManager;
    private BluetoothAdapter btAdapter;
    private BluetoothLeScanner leScanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar;
    private Protocol activeProtocol = Protocol.MELK_7E;

    private volatile boolean connected = false;
    private volatile boolean ready = false;
    private volatile boolean scanning = false;
    private volatile boolean pickerActive = false;
    private volatile boolean destroyed = false;
    private boolean writingInFlight = false;
    private long currentStepDelayMs = 0L;
    private long lastPickerNotifyMs = 0L;
    private int manualFailRetries = 0;

    private int lastR = 103, lastG = 80, lastB = 164;
    private StatusListener listener;
    private PickerListener pickerListener;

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

    public BleStripController(Context ctx, SharedPreferences prefs) {
        this.context = ctx.getApplicationContext();
        this.prefs = prefs;
        migrateLegacyPrefsIfNeeded();
        this.bleThread = new HandlerThread("MelkBleThread");
        this.bleThread.start();
        this.bleHandler = new Handler(this.bleThread.getLooper());
        this.btManager = (BluetoothManager) this.context.getSystemService(Context.BLUETOOTH_SERVICE);
        if (this.btManager != null) {
            this.btAdapter = this.btManager.getAdapter();
        }
    }

    private void migrateLegacyPrefsIfNeeded() {
        String selMac = prefs.getString(PREF_SELECTED_MAC, "");
        String oldMac = prefs.getString(PREF_LEGACY_MAC, "");
        if (selMac.isEmpty() && !oldMac.isEmpty()) {
            prefs.edit()
                    .putString(PREF_SELECTED_MAC, oldMac)
                    .putString(PREF_SELECTED_NAME, DEFAULT_TARGET_NAME)
                    .apply();
        }
    }

    public void setStatusListener(StatusListener listener) {
        this.listener = listener;
    }

    public boolean isConnectedAndReady() {
        return connected && ready;
    }

    public String getSelectedMac() {
        return prefs.getString(PREF_SELECTED_MAC, "");
    }

    public String getSelectedName() {
        String name = prefs.getString(PREF_SELECTED_NAME, DEFAULT_TARGET_NAME);
        if (name == null || name.trim().isEmpty()) {
            String mac = getSelectedMac();
            return mac.isEmpty() ? DEFAULT_TARGET_NAME : mac;
        }
        return name.trim();
    }

    public boolean hasExplicitSelection() {
        return !getSelectedMac().isEmpty();
    }

    public void startOrReconnect() {
        bleHandler.post(this::connectInternal);
    }

    public void selectTargetDevice(final String mac, final String displayName) {
        bleHandler.post(() -> {
            if (destroyed) return;
            pickerActive = false;
            pickerListener = null;
            stopScanInternal();
            connected = false;
            ready = false;
            writeChar = null;
            writeQueue.clear();
            writingInFlight = false;
            manualFailRetries = 0;
            closeGattInternal();

            String safeName = (displayName == null || displayName.trim().isEmpty()) ? mac : displayName.trim();
            prefs.edit()
                    .putString(PREF_SELECTED_MAC, mac)
                    .putString(PREF_SELECTED_NAME, safeName)
                    .apply();
            notifyStatus(false, "BLE: подключение к " + safeName + "...");
            connectInternal();
        });
    }

    public void resetToDefaultAutoSearch() {
        bleHandler.post(() -> {
            if (destroyed) return;
            pickerActive = false;
            pickerListener = null;
            stopScanInternal();
            connected = false;
            ready = false;
            writeChar = null;
            writeQueue.clear();
            writingInFlight = false;
            manualFailRetries = 0;
            closeGattInternal();

            prefs.edit()
                    .remove(PREF_SELECTED_MAC)
                    .remove(PREF_LEGACY_MAC)
                    .putString(PREF_SELECTED_NAME, DEFAULT_TARGET_NAME)
                    .apply();
            startScanInternal(false);
        });
    }

    public void startDevicePickerScan(final PickerListener listener) {
        bleHandler.post(() -> {
            if (destroyed) return;
            this.pickerListener = listener;
            this.pickerActive = true;
            this.discoveredMap.clear();
            String selMac = getSelectedMac();
            if (!selMac.isEmpty()) {
                discoveredMap.put(selMac, new BleDeviceCandidate(
                        selMac, getSelectedName(), -40, true, connected && ready));
            }
            if (btAdapter == null || !btAdapter.isEnabled() || !hasBlePermissions()) {
                dispatchPickerSnapshot(false);
                return;
            }
            stopScanInternal();
            startScanInternal(true);
        });
    }

    public void stopDevicePickerScan() {
        bleHandler.post(() -> {
            pickerActive = false;
            pickerListener = null;
            if (scanning) {
                stopScanInternal();
            }
        });
    }

    public void setColor(final int r, final int g, final int b) {
        lastR = r;
        lastG = g;
        lastB = b;

        bleHandler.post(() -> {
            if (destroyed) return;
            if (!connected || !ready || gatt == null || writeChar == null) {
                if (!scanning && gatt == null) {
                    connectInternal();
                }
                return;
            }
            // Drop stale queued RGB frames so newest color is written immediately
            writeQueue.clear();
            enqueuePacket(buildColorPacket(activeProtocol, r, g, b), 40L, false);
        });
    }

    public void shutdown() {
        destroyed = true;
        pickerActive = false;
        pickerListener = null;
        bleHandler.removeCallbacksAndMessages(null);
        bleHandler.post(() -> {
            stopScanInternal();
            closeGattInternal();
            bleThread.quitSafely();
        });
    }

    private boolean hasBlePermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return context.checkSelfPermission("android.permission.BLUETOOTH_SCAN") == PackageManager.PERMISSION_GRANTED
                    && context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED;
        }
        return context.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED;
    }

    private void connectInternal() {
        if (destroyed) return;
        if (btAdapter == null || !btAdapter.isEnabled()) {
            notifyStatus(false, "BLE: Bluetooth выкл (выбор)");
            return;
        }
        if (!hasBlePermissions()) {
            notifyStatus(false, "BLE: нужны права BT");
            return;
        }
        if (connected && gatt != null) {
            return;
        }

        String savedMac = getSelectedMac();
        if (!savedMac.isEmpty() && BluetoothAdapter.checkBluetoothAddress(savedMac)) {
            try {
                BluetoothDevice dev = btAdapter.getRemoteDevice(savedMac);
                if (dev != null) {
                    notifyStatus(false, "BLE: " + getSelectedName() + "...");
                    openGatt(dev);
                    return;
                }
            } catch (SecurityException ignored) {}
        }

        startScanInternal(false);
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, final ScanResult result) {
            if (destroyed || result == null || result.getDevice() == null) return;
            bleHandler.post(() -> handleScanResult(result));
        }

        @Override
        public void onScanFailed(final int errorCode) {
            bleHandler.post(() -> {
                scanning = false;
                if (pickerActive) {
                    dispatchPickerSnapshot(false);
                } else {
                    notifyStatus(false, "BLE скан ошибка (" + errorCode + ")");
                }
            });
        }
    };

    private void handleScanResult(ScanResult result) {
        if (destroyed || result == null || result.getDevice() == null) return;
        try {
            BluetoothDevice dev = result.getDevice();
            String mac = dev.getAddress();
            if (mac == null) return;
            String name = dev.getName();
            if ((name == null || name.trim().isEmpty()) && result.getScanRecord() != null) {
                name = result.getScanRecord().getDeviceName();
            }
            String cleanName = (name == null) ? "" : name.trim();
            int rssi = result.getRssi();

            if (pickerActive) {
                BleDeviceCandidate prev = discoveredMap.get(mac);
                String keepName = !cleanName.isEmpty() ? cleanName : (prev != null ? prev.name : "");
                boolean isSel = mac.equalsIgnoreCase(getSelectedMac());
                boolean isConn = isSel && connected && ready;
                discoveredMap.put(mac, new BleDeviceCandidate(mac, keepName, rssi, isSel, isConn));
                long now = SystemClock.elapsedRealtime();
                if (prev == null || Math.abs(prev.rssi - rssi) >= 6 || (now - lastPickerNotifyMs) > 450L) {
                    lastPickerNotifyMs = now;
                    dispatchPickerSnapshot(scanning);
                }
                return;
            }

            if (cleanName.isEmpty()) return;
            String upper = cleanName.toUpperCase(Locale.US);
            String wantedName = getSelectedName().toUpperCase(Locale.US);
            boolean matchWanted = !wantedName.isEmpty() && upper.equals(wantedName);
            boolean matchDefault = upper.equals(DEFAULT_TARGET_NAME) || upper.startsWith("MELK-OA10") || upper.startsWith("MELK");
            if (matchWanted || (getSelectedMac().isEmpty() && matchDefault)) {
                stopScanInternal();
                prefs.edit()
                        .putString(PREF_SELECTED_MAC, mac)
                        .putString(PREF_SELECTED_NAME, cleanName)
                        .apply();
                notifyStatus(false, "BLE: найдена " + cleanName);
                openGatt(dev);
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
        if (u.contains("MELK") || u.contains("ELK") || u.contains("LED") || u.contains("TRIONES") || u.contains("MAGIC")) {
            return 3;
        }
        return 2;
    }

    private void startScanInternal(final boolean forPicker) {
        if (scanning || destroyed || !hasBlePermissions()) return;
        try {
            leScanner = btAdapter.getBluetoothLeScanner();
            if (leScanner == null) {
                if (forPicker) dispatchPickerSnapshot(false);
                else notifyStatus(false, "BLE: сканнер недоступен");
                return;
            }
            scanning = true;
            if (forPicker) {
                dispatchPickerSnapshot(true);
            } else {
                notifyStatus(false, "Поиск " + getSelectedName() + " (тап=выбор)...");
            }
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            leScanner.startScan(null, settings, scanCallback);

            long timeoutMs = forPicker ? 12000L : 9000L;
            bleHandler.postDelayed(() -> {
                if (scanning && pickerActive == forPicker) {
                    stopScanInternal();
                    if (forPicker) {
                        dispatchPickerSnapshot(false);
                    } else if (!connected) {
                        notifyStatus(false, getSelectedName() + " не найдена (тап=выбор)");
                    }
                }
            }, timeoutMs);
        } catch (SecurityException e) {
            scanning = false;
            if (forPicker) dispatchPickerSnapshot(false);
            else notifyStatus(false, "BLE: нет прав");
        }
    }

    private void stopScanInternal() {
        if (!scanning || leScanner == null) return;
        scanning = false;
        try {
            leScanner.stopScan(scanCallback);
        } catch (Exception ignored) {}
    }

    private void openGatt(BluetoothDevice device) {
        closeGattInternal();
        try {
            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            notifyStatus(false, "BLE: отказ доступа");
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            bleHandler.post(() -> {
                if (destroyed) return;
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connected = true;
                    ready = false;
                    manualFailRetries = 0;
                    notifyStatus(false, getSelectedName() + ": настройка...");
                    try {
                        g.discoverServices();
                    } catch (SecurityException ignored) {}
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    connected = false;
                    ready = false;
                    writeChar = null;
                    writeQueue.clear();
                    writingInFlight = false;
                    closeGattInternal();
                    notifyStatus(false, getSelectedName() + " отключена (тап=выбор)");
                    if ((status == 133 || status == 8 || status == 19) && DEFAULT_TARGET_NAME.equalsIgnoreCase(getSelectedName())) {
                        manualFailRetries++;
                        if (manualFailRetries >= 2) {
                            prefs.edit().remove(PREF_SELECTED_MAC).apply();
                        }
                    }
                    bleHandler.postDelayed(() -> {
                        if (!destroyed && !connected && !pickerActive) connectInternal();
                    }, 3500L);
                }
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            bleHandler.post(() -> {
                if (destroyed || status != BluetoothGatt.GATT_SUCCESS) return;
                BluetoothGattCharacteristic found = findWriteCharacteristic(g);
                if (found == null) {
                    notifyStatus(false, getSelectedName() + ": нет RGB-сервиса");
                    return;
                }
                writeChar = found;
                writeQueue.clear();
                writingInFlight = false;

                if (activeProtocol == Protocol.TRIONES_56) {
                    enqueuePacket(new byte[]{(byte) 0xcc, 0x23, 0x33}, 160L, true);
                    enqueuePacket(buildColorPacket(Protocol.TRIONES_56, lastR, lastG, lastB), 40L, false);
                } else {
                    // Required MELK/ELK login + TurnOn sequence
                    enqueuePacket(new byte[]{0x7e, 0x07, (byte) 0x83}, 500L, false);
                    enqueuePacket(new byte[]{0x7e, 0x04, 0x04}, 500L, false);
                    enqueuePacket(new byte[]{
                            0x7e, 0x04, 0x04, (byte) 0xf0, 0x00, 0x01, (byte) 0xff, 0x00, (byte) 0xef
                    }, 180L, true);
                    enqueuePacket(buildColorPacket(Protocol.MELK_7E, lastR, lastG, lastB), 40L, false);
                }
            });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            bleHandler.post(() -> {
                if (currentStepDelayMs <= 80L) {
                    writingInFlight = false;
                    pumpQueue();
                }
            });
        }
    };

    private BluetoothGattCharacteristic findWriteCharacteristic(BluetoothGatt g) {
        String upperName = getSelectedName().toUpperCase(Locale.US);
        BluetoothGattService sFff0 = g.getService(SERVICE_FFF0);
        if (sFff0 != null) {
            BluetoothGattCharacteristic c = sFff0.getCharacteristic(CHAR_FFF3);
            if (c != null) {
                activeProtocol = (upperName.contains("TRIONES") || upperName.contains("MAGIC"))
                        ? Protocol.TRIONES_56 : Protocol.MELK_7E;
                return c;
            }
        }
        BluetoothGattService sFfe0 = g.getService(SERVICE_FFE0);
        if (sFfe0 != null) {
            BluetoothGattCharacteristic c = sFfe0.getCharacteristic(CHAR_FFE1);
            if (c != null) {
                activeProtocol = (upperName.contains("TRIONES") || upperName.contains("MAGIC"))
                        ? Protocol.TRIONES_56 : Protocol.MELK_7E;
                return c;
            }
        }
        BluetoothGattService sFfd5 = g.getService(SERVICE_FFD5);
        if (sFfd5 != null) {
            BluetoothGattCharacteristic c = sFfd5.getCharacteristic(CHAR_FFD9);
            if (c != null) {
                activeProtocol = Protocol.TRIONES_56;
                return c;
            }
        }
        BluetoothGattService sFfe5 = g.getService(SERVICE_FFE5);
        if (sFfe5 != null) {
            BluetoothGattCharacteristic c = sFfe5.getCharacteristic(CHAR_FFE9);
            if (c != null) {
                activeProtocol = Protocol.TRIONES_56;
                return c;
            }
        }
        List<BluetoothGattService> services = g.getServices();
        for (BluetoothGattService s : services) {
            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                int props = c.getProperties();
                if ((props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                        || (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
                    activeProtocol = (upperName.contains("TRIONES") || upperName.contains("MAGIC"))
                            ? Protocol.TRIONES_56 : Protocol.MELK_7E;
                    return c;
                }
            }
        }
        return null;
    }

    private void enqueuePacket(byte[] payload, long delayAfterMs, boolean markReadyAfter) {
        writeQueue.addLast(new WriteItem(payload, delayAfterMs, markReadyAfter));
        if (!writingInFlight) {
            pumpQueue();
        }
    }

    @SuppressWarnings("deprecation")
    private void pumpQueue() {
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
                int res = gatt.writeCharacteristic(writeChar, next.payload, writeType);
                ok = (res == 0);
            } else {
                writeChar.setWriteType(writeType);
                writeChar.setValue(next.payload);
                ok = gatt.writeCharacteristic(writeChar);
            }

            if (next.markReadyAfter && ok) {
                ready = true;
                notifyStatus(true, getSelectedName() + " подключена");
                if (pickerActive) {
                    dispatchPickerSnapshot(scanning);
                }
            }

            bleHandler.postDelayed(() -> {
                if (writingInFlight) {
                    writingInFlight = false;
                    pumpQueue();
                }
            }, Math.max(90L, next.delayAfterMs));
        } catch (SecurityException e) {
            writingInFlight = false;
            notifyStatus(false, "BLE: ошибка записи");
        }
    }

    private static byte[] buildColorPacket(Protocol proto, int r, int g, int b) {
        if (proto == Protocol.TRIONES_56) {
            return new byte[]{
                    0x56,
                    (byte) clamp(r), (byte) clamp(g), (byte) clamp(b),
                    0x00, (byte) 0xf0, (byte) 0xaa
            };
        }
        return new byte[]{
                0x7e, 0x00, 0x05, 0x03,
                (byte) clamp(r), (byte) clamp(g), (byte) clamp(b),
                0x00, (byte) 0xef
        };
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private void closeGattInternal() {
        if (gatt != null) {
            try { gatt.disconnect(); } catch (Exception ignored) {}
            try { gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
    }

    private void notifyStatus(boolean isConn, String label) {
        if (listener != null) {
            listener.onBleStatusChanged(isConn, label);
        }
    }
}
