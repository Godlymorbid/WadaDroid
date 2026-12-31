// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.widget.ArrayAdapter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One Bluetooth LE link to a MeshCore companion (Nordic UART service).
 * Public methods run on the main thread; GATT callbacks are moved there.
 */
@SuppressLint("MissingPermission")   // checked in withPermission(); a revoked one throws and is reported
class BleLink {
    private static final UUID SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID RX = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID TX = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int CONNECT_MS = 25000, PAIR_MS = 60000, WRITE_MS = 15000;

    private final MainActivity activity;
    private final Bridge bridge;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;

    private BluetoothGatt gatt;
    private boolean up;                       // connect() has answered ok
    private Bridge.Reply connecting, notifying, writing;
    private final Runnable connectTimeout = () -> drop("the node did not answer over Bluetooth");
    private final Runnable writeTimeout = () -> drop("a Bluetooth write got no answer");
    private long pairDeadline;

    BleLink(MainActivity activity, Bridge bridge) {
        this.activity = activity;
        this.bridge = bridge;
        prefs = activity.getSharedPreferences("ble", Context.MODE_PRIVATE);
    }

    private BluetoothAdapter adapter() {
        BluetoothManager m = activity.getSystemService(BluetoothManager.class);
        return m == null ? null : m.getAdapter();
    }

    private void withPermission(Bridge.Reply r, Runnable then) {
        String[] need = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        activity.ask(need, ok -> {
            if (!ok) { r.fail("Bluetooth permission was not given"); return; }
            BluetoothAdapter a = adapter();
            if (a == null) { r.fail("this phone has no Bluetooth"); return; }
            if (a.isEnabled()) { then.run(); return; }
            activity.launch(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), (code, data) -> {
                if (a.isEnabled()) then.run(); else r.fail("Bluetooth is off");
            });
        });
    }

    // ---- picking a node ----

    void pick(Bridge.Reply r) { withPermission(r, () -> scan(r)); }

    private void scan(Bridge.Reply r) {
        BluetoothLeScanner scanner = adapter().getBluetoothLeScanner();
        if (scanner == null) { r.fail("Bluetooth is off"); return; }
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        ArrayAdapter<String> rows = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int type, ScanResult s) {
                String name = s.getScanRecord() == null ? null : s.getScanRecord().getDeviceName();
                if (name == null) name = s.getDevice().getName();
                List<ParcelUuid> u = s.getScanRecord() == null ? null : s.getScanRecord().getServiceUuids();
                boolean ours = (u != null && u.contains(new ParcelUuid(SERVICE)))
                        || (name != null && name.startsWith("MeshCore"));
                if (!ours) return;
                String id = s.getDevice().getAddress();
                String shown = name == null ? "Unnamed node (" + id + ")" : name;
                int at = ids.indexOf(id);
                if (at < 0) {
                    ids.add(id); names.add(shown);
                    rows.add(shown + "   " + s.getRssi() + " dBm");
                } else if (name != null && !names.get(at).equals(name)) {   // the name came in a later packet
                    names.set(at, name);
                    rows.remove(rows.getItem(at));
                    rows.insert(name + "   " + s.getRssi() + " dBm", at);
                }
            }
            @Override
            public void onScanFailed(int code) { r.fail("Bluetooth scan failed (" + code + ")"); }
        };
        Runnable stop = () -> { try { scanner.stopScan(cb); } catch (RuntimeException ignored) { } };
        new AlertDialog.Builder(activity)
                .setTitle(Build.VERSION.SDK_INT >= 31 ? "Looking for MeshCore nodes…"
                        : "Looking for MeshCore nodes… (Location must be on)")
                .setAdapter(rows, (d, i) -> {
                    prefs.edit().putString(ids.get(i), names.get(i)).apply();
                    r.ok(json(ids.get(i), names.get(i)).toString());
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> { stop.run(); r.fail("cancelled"); })   // ignored if one was picked
                .show();
        // No scan filter: some boards put the service only in the scan response.
        scanner.startScan(null, new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
    }

    private static JSONObject json(String id, String name) {
        try { return new JSONObject().put("id", id).put("name", name); }
        catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /** The nodes picked before: the page may reconnect to these by itself. */
    String known() {
        JSONArray a = new JSONArray();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) a.put(json(e.getKey(), String.valueOf(e.getValue())));
        return a.toString();
    }

    // ---- the link ----

    void connect(String id, Bridge.Reply r) {
        withPermission(r, () -> {
            close();
            connecting = r;
            main.postDelayed(connectTimeout, CONNECT_MS);
            gatt = adapter().getRemoteDevice(id).connectGatt(activity, false, callback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) drop("Bluetooth could not start the connection");
        });
    }

    void startNotifications(Bridge.Reply r) {
        if (gatt == null || !up) { r.fail("not connected"); return; }
        BluetoothGattCharacteristic tx = gatt.getService(SERVICE).getCharacteristic(TX);
        if (tx == null || !gatt.setCharacteristicNotification(tx, true)) { r.fail("the node refused notifications"); return; }
        notifying = r;
        pairDeadline = System.currentTimeMillis() + PAIR_MS;
        writeCccd();
    }

    /** The node may ask for its PIN here: Android then pairs, and the write is tried again. */
    @SuppressWarnings("deprecation")
    private void writeCccd() {
        if (gatt == null || notifying == null) return;
        BluetoothGattDescriptor d = gatt.getService(SERVICE).getCharacteristic(TX).getDescriptor(CCCD);
        if (d == null) { drop("the node has no notifications"); return; }
        d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        if (!gatt.writeDescriptor(d)) retryCccd();
    }

    private void retryCccd() {
        if (gatt == null || notifying == null) return;
        if (System.currentTimeMillis() > pairDeadline) { drop("pairing did not finish"); return; }
        main.postDelayed(() -> {
            if (gatt == null || notifying == null) return;
            int bond = gatt.getDevice().getBondState();
            if (bond == BluetoothDevice.BOND_BONDING) retryCccd();   // the PIN dialog is up
            else writeCccd();
        }, 700);
    }

    @SuppressWarnings("deprecation")
    void write(byte[] b, Bridge.Reply r) {
        if (gatt == null || !up) { r.fail("not connected"); return; }
        if (writing != null) { r.fail("busy"); return; }   // the page sends one at a time
        BluetoothGattCharacteristic rx = gatt.getService(SERVICE).getCharacteristic(RX);
        if (rx == null) { r.fail("the node cannot be written to"); return; }
        rx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        rx.setValue(b);
        writing = r;
        if (!gatt.writeCharacteristic(rx)) { writing = null; r.fail("the Bluetooth write did not start"); return; }
        main.postDelayed(writeTimeout, WRITE_MS);
    }

    /** Closed by us: the page is not told. */
    void close() {
        main.removeCallbacks(connectTimeout);
        main.removeCallbacks(writeTimeout);
        BluetoothGatt g = gatt;
        gatt = null;
        up = false;
        failAll("closed");
        if (g != null) {
            try { g.disconnect(); g.close(); } catch (SecurityException ignored) { }
        }
    }

    /** Lost: whoever waits is told, and the page if the link had been up. */
    private void drop(String why) {
        boolean was = up;
        Bridge.Reply c = connecting, n = notifying, w = writing;
        connecting = notifying = writing = null;
        close();
        if (c != null) c.fail(why);
        if (n != null) n.fail(why);
        if (w != null) w.fail(why);
        if (was) bridge.bleLost();
    }

    private void failAll(String why) {
        Bridge.Reply[] all = {connecting, notifying, writing};
        connecting = notifying = writing = null;
        for (Bridge.Reply r : all) if (r != null) r.fail(why);
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        /** Runs on the main thread, and only for the link that is still current. */
        private void on(BluetoothGatt g, Runnable r) { main.post(() -> { if (g == gatt) r.run(); }); }

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            on(g, () -> {
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    // Frames are up to ~180 bytes and must fit one packet each.
                    if (!g.requestMtu(517)) g.discoverServices();
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    drop("Bluetooth disconnected (" + status + ")");
                }
            });
        }
        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            on(g, () -> { if (connecting != null) g.discoverServices(); });
        }
        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            on(g, () -> {
                if (connecting == null) return;
                BluetoothGattService s = g.getService(SERVICE);
                if (s == null) { drop("this device is not a MeshCore companion"); return; }
                main.removeCallbacks(connectTimeout);
                Bridge.Reply r = connecting;
                connecting = null;
                up = true;
                r.ok("");
            });
        }
        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            on(g, () -> {
                if (notifying == null) return;
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    if (g.getDevice().getBondState() == BluetoothDevice.BOND_NONE) g.getDevice().createBond();
                    retryCccd();
                    return;
                }
                Bridge.Reply r = notifying;
                notifying = null;
                r.ok("");
            });
        }
        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            on(g, () -> {
                main.removeCallbacks(writeTimeout);
                Bridge.Reply r = writing;
                writing = null;
                if (r == null) return;
                if (status == BluetoothGatt.GATT_SUCCESS) r.ok(""); else r.fail("Bluetooth write error " + status);
            });
        }
        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < 33) got(g, c.getValue().clone());
        }
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) { got(g, v); }

        private void got(BluetoothGatt g, byte[] v) { on(g, () -> bridge.bleData(v)); }
    };
}
