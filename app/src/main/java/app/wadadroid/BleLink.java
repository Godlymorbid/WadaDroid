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
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.provider.Settings;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One Bluetooth LE link to a MeshCore companion (Nordic UART service).
 * Public methods run on the main thread; GATT callbacks are moved there.
 */
@SuppressLint("MissingPermission")   // checked in ready(); a revoked one throws and is reported
class BleLink implements Link {
    private static final UUID SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID RX = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID TX = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int CONNECT_MS = 40000, PAIRED_MS = 15000, BONDING_MS = 5000, WRITE_MS = 15000, EMPTY_MS = 8000;
    // What is known about a node's PIN, kept per address.
    private static final String OPEN = "open", ASKS = "asks", REFUSED = "refused", REFUSED_BOND = "refused-bond";

    /** On the way up: radio link, list of services, PIN, a try of both characteristics, in use. */
    private enum Step { OFF, LINK, SERVICES, PAIRING, CHECK, UP }

    private final Context c;
    private final Radio radio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs, pins, types;

    private Step step = Step.OFF;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx, tx;
    private boolean refreshed, changed;       // the services: read afresh once; changed since they were read
    private Bridge.Reply picking, connecting, writing;
    private String wanted = "";               // the node of the last connect()
    private String pairing;                   // the node Android is asking the PIN for
    private boolean pushed;                   // that pairing was started by pair(), not by the node
    private String keyLost;                   // a node that no longer accepts this phone's key
    private boolean visible;
    private boolean auto;                     // waits for the node by itself: nobody is looking
    private Runnable held;                    // a connect() that waits until the app is in sight
    private AlertDialog dialog;
    private Runnable searchFailed;            // says so in the search window, while that is open
    private final Runnable connectTimeout = this::connectLate, writeTimeout = this::writeLate;

    BleLink(Context c, Radio radio) {
        this.c = c;
        this.radio = radio;
        prefs = c.getSharedPreferences("ble", Context.MODE_PRIVATE);
        pins = c.getSharedPreferences("ble-pin", Context.MODE_PRIVATE);
        types = c.getSharedPreferences("ble-type", Context.MODE_PRIVATE);
        IntentFilter f = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 36) f.addAction(BluetoothDevice.ACTION_KEY_MISSING);
        // Exported: Bluetooth is an app of its own to Android. Only the system may send these.
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
        else c.registerReceiver(receiver, f);
    }

    private BluetoothAdapter adapter() {
        BluetoothManager m = c.getSystemService(BluetoothManager.class);
        return m == null ? null : m.getAdapter();
    }

    private boolean isOn() {
        BluetoothAdapter a = adapter();
        return a != null && a.isEnabled();
    }

    // ---- what Bluetooth needs from the user ----

    /** A node whose address is known can be reached without the right to search. */
    private static String[] need(boolean scan) {
        if (Build.VERSION.SDK_INT >= 31) return scan
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.BLUETOOTH_CONNECT};
        return scan ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION} : new String[0];
    }

    private boolean has(String... permissions) {
        for (String p : permissions) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    /** Android shows its question again only while this is true, or before the first answer. */
    private boolean mayAskAgain(String[] permissions) {
        for (String p : permissions) if (radio.screen.shouldShowRequestPermissionRationale(p)) return true;
        return false;
    }

    /** Opens Android's windows only if the user asked for this; else it just says what is missing. */
    private void ready(boolean scan, boolean asked, Consumer<LinkProblem> no, Runnable then) {
        String[] need = need(scan);
        if (has(need)) { turnedOn(asked, no, then); return; }
        if (!asked || radio.screen == null) { no.accept(LinkProblem.NEED_PERMISSION); return; }
        radio.screen.ask(need, ok -> { if (ok) turnedOn(true, no, then); else no.accept(LinkProblem.NEED_PERMISSION); });
    }

    private void turnedOn(boolean asked, Consumer<LinkProblem> no, Runnable then) {
        BluetoothAdapter a = adapter();
        if (a != null && a.isEnabled()) { then.run(); return; }
        if (a == null || !asked || radio.screen == null) { no.accept(LinkProblem.BT_OFF); return; }
        radio.screen.launch(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), (code, data) -> {
            if (a.isEnabled()) then.run(); else no.accept(LinkProblem.BT_OFF);
        });
    }

    /** The button next to a problem. The page tries again by itself afterwards. */
    @Override
    public void fix(String code, Bridge.Reply r) {
        fix(LinkProblem.valueOf(code), false, p -> r.fail(p.json()), () -> r.ok(""));
    }

    private void fix(LinkProblem p, boolean scan, Consumer<LinkProblem> no, Runnable then) {
        MainActivity activity = radio.screen;
        if (activity == null) { no.accept(p); return; }
        switch (p) {
            case BT_OFF: ready(scan, true, no, then); break;
            case NEED_PERMISSION: {
                String[] need = need(scan);
                boolean before = mayAskAgain(need);
                activity.ask(need, ok -> {
                    if (ok) { ready(scan, true, no, then); return; }
                    if (before || mayAskAgain(need)) { no.accept(p); return; }
                    // Refused for good: only the app's page in Settings can change it.
                    activity.launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", activity.getPackageName(), null)), (code, data) -> {
                        if (has(need)) ready(scan, true, no, then); else no.accept(p);
                    });
                });
                break;
            }
            case KEY_LOST:
                activity.launch(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS), (code, data) -> {
                    keyLost = null;
                    then.run();
                });
                break;
            case LOCATION_OFF:
                activity.launch(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), (code, data) -> {
                    if (locationOn()) then.run(); else no.accept(p);
                });
                break;
            default:
                forgive(wanted);
                then.run();
        }
    }

    private boolean locationOn() {
        LocationManager m = c.getSystemService(LocationManager.class);
        if (m == null) return false;
        return Build.VERSION.SDK_INT >= 28 ? m.isLocationEnabled()
                : m.isProviderEnabled(LocationManager.GPS_PROVIDER) || m.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    /**
     * The user tries again: the node may ask for its PIN once more. If it was pair() that failed,
     * the node is just used next time: it may have no PIN any more, and refuse to pair at all.
     */
    private void forgive(String id) {
        if (id.equals(keyLost)) keyLost = null;
        String pin = pins.getString(id, "");
        if (REFUSED.equals(pin)) pins.edit().putString(id, ASKS).apply();
        else if (REFUSED_BOND.equals(pin)) pins.edit().remove(id).apply();
    }

    // ---- picking a node ----

    @Override
    public void pick(Bridge.Reply r) {
        picking = r;
        ready(true, true, p -> explain(p, r), () -> scan(r));
    }

    private void show(AlertDialog.Builder b) {
        if (dialog != null) dialog.dismiss();
        dialog = b.show();
    }

    /** The page says nothing when picking fails, so this does. */
    private void explain(LinkProblem p, Bridge.Reply r) {
        if (picking != r || radio.screen == null) return;
        boolean[] fixing = {false};
        show(new AlertDialog.Builder(radio.screen).setMessage(p.text)
                .setPositiveButton(p.button, (d, i) -> {
                    fixing[0] = true;
                    fix(p, true, still -> r.fail("cancelled"), () -> scan(r));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> { if (!fixing[0]) r.fail("cancelled"); }));
    }

    private void scan(Bridge.Reply r) {
        MainActivity activity = radio.screen;
        if (picking != r || activity == null) return;   // the page was reloaded meanwhile
        if (Build.VERSION.SDK_INT <= 30 && !locationOn()) { explain(LinkProblem.LOCATION_OFF, r); return; }
        BluetoothLeScanner scanner = adapter().getBluetoothLeScanner();
        if (scanner == null) { explain(LinkProblem.BT_OFF, r); return; }
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        Map<String, Integer> kinds = new HashMap<>();   // of address: needed to find a node again that is not paired
        ArrayAdapter<String> rows = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        TextView hint = new TextView(activity);
        int pad = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        hint.setPadding(pad, pad / 2, pad, 0);
        Runnable empty = () -> hint.setText("Nothing found yet. Is the node on and in range, and not connected to another phone or app?");
        Runnable failed = () -> {
            main.removeCallbacks(empty);
            hint.setText(isOn() ? "The search did not start. Close this and try again in half a minute."
                    : "Bluetooth went off. Close this and try again.");
        };
        searchFailed = failed;
        ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int type, ScanResult s) {
                String name = s.getScanRecord() == null ? null : s.getScanRecord().getDeviceName();
                if (name == null) name = s.getDevice().getName();
                List<ParcelUuid> u = s.getScanRecord() == null ? null : s.getScanRecord().getServiceUuids();
                boolean ours = (u != null && u.contains(new ParcelUuid(SERVICE)))
                        || (name != null && name.startsWith("MeshCore"));
                if (!ours) return;
                main.removeCallbacks(empty);
                hint.setText("");
                String id = s.getDevice().getAddress();
                if (Build.VERSION.SDK_INT >= 35) kinds.put(id, s.getDevice().getAddressType());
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
            public void onScanFailed(int code) { failed.run(); }
        };
        show(new AlertDialog.Builder(activity)
                .setTitle("Looking for MeshCore nodes…")
                .setAdapter(rows, (d, i) -> {
                    String id = ids.get(i);
                    forgive(id);
                    prefs.edit().putString(id, names.get(i)).apply();
                    if (kinds.containsKey(id)) types.edit().putInt(id, kinds.get(id)).apply();
                    r.ok(json(id, names.get(i)).toString());
                })
                .setView(hint)
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> {
                    main.removeCallbacks(empty);
                    if (searchFailed == failed) searchFailed = null;
                    try { scanner.stopScan(cb); } catch (RuntimeException ignored) { }
                    r.fail("cancelled");   // ignored if one was picked
                }));
        main.postDelayed(empty, EMPTY_MS);
        // No scan filter: some boards put the service only in the scan response.
        try {
            scanner.startScan(null, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
        } catch (RuntimeException e) { failed.run(); }   // Bluetooth just went off
    }

    private static JSONObject json(String id, String name) {
        try { return new JSONObject().put("id", id).put("name", name); }
        catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /** The nodes picked before: the page may reconnect to these by itself. */
    @Override
    public String known() {
        JSONArray a = new JSONArray();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) a.put(json(e.getKey(), String.valueOf(e.getValue())));
        return a.toString();
    }

    // ---- the link ----

    /** Answers ok when the node takes data, so after its PIN. */
    @Override
    public void connect(String id, boolean asked, Bridge.Reply r) {
        boolean same = id.equals(wanted);
        if (same && step == Step.UP) { r.ok(""); return; }   // it stayed while the page was away
        if (same && auto && step != Step.OFF && (step != Step.LINK || !visible)) {   // on its way already
            Bridge.Reply old = connecting;
            connecting = r;
            if (old != null) old.fail("closed");
            return;
        }
        boolean was = step == Step.UP;
        end("closed");
        if (was) radio.lost(MeshStore.BLE);
        connecting = r;
        wanted = id;
        auto = false;
        if (!visible) {
            if (radio.held() && quiet(id)) start(id, false, true); else held = () -> connect(id, asked, r);
            return;
        }
        start(id, asked, false);
    }

    private void start(String id, boolean asked, boolean byItself) {
        Bridge.Reply r = connecting;
        ready(false, asked, p -> { if (connecting == r) drop(p); }, () -> { if (connecting == r) open(id, asked, byItself); });
    }

    /** Android finds the node whenever it is there: cheaper than trying, and it never gives up. */
    @Override
    public void await(String id) {
        if (step != Step.OFF || connecting != null || held != null) return;
        wanted = id;
        if (!isOn()) { drop(LinkProblem.BT_OFF); return; }
        if (!has(need(false))) { drop(LinkProblem.NEED_PERMISSION); return; }
        if (!quiet(id)) { drop(id.equals(keyLost) ? LinkProblem.KEY_LOST : LinkProblem.PAIRING); return; }
        start(id, false, true);
    }

    /** It can be reached without Android showing a window. */
    private boolean quiet(String id) {
        try {
            return !id.equals(keyLost) && (OPEN.equals(pins.getString(id, ""))
                    || device(id).getBondState() == BluetoothDevice.BOND_BONDED);
        } catch (RuntimeException e) { return false; }
    }

    private BluetoothDevice device(String id) {
        int type = types.getInt(id, -1);
        if (Build.VERSION.SDK_INT >= 33 && (type == BluetoothDevice.ADDRESS_TYPE_PUBLIC || type == BluetoothDevice.ADDRESS_TYPE_RANDOM))
            return adapter().getRemoteLeDevice(id, type);
        return adapter().getRemoteDevice(id);
    }

    /** Out of sight only what needs no window is started. */
    @Override
    public void visible(boolean now) {
        visible = now;
        if (now && auto && step == Step.LINK && connecting != null) {   // somebody looks now: the quick way
            Bridge.Reply r = connecting;
            connecting = null;
            connect(wanted, false, r);
            return;
        }
        Runnable h = held;
        if (!now || h == null) return;
        held = null;
        connecting = null;   // or connect() would answer it
        h.run();
    }

    private void open(String id, boolean asked, boolean byItself) {
        auto = byItself;
        try {
            BluetoothDevice d = device(id);
            int bond = d.getBondState();
            if (asked) forgive(id);
            String pin = pins.getString(id, "");
            if (id.equals(keyLost)) {
                if (bond == BluetoothDevice.BOND_BONDED) { drop(LinkProblem.KEY_LOST); return; }
                keyLost = null;
            }
            if (bond == BluetoothDevice.BOND_NONE) {
                if (pin.startsWith(REFUSED)) { drop(LinkProblem.PAIRING); return; }
                if (!OPEN.equals(pin) && !auto) pinWindowInFront();
            }
            if (bond != BluetoothDevice.BOND_BONDING) { pairing = null; pushed = false; }
            step = Step.LINK;
            refreshed = changed = false;
            if (!auto) main.postDelayed(connectTimeout, CONNECT_MS);
            gatt = d.connectGatt(c, auto, callback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) drop("Bluetooth could not start the connection");
        } catch (IllegalArgumentException | SecurityException e) {
            drop(String.valueOf(e.getMessage()));
        }
    }

    /**
     * Android opens its PIN window at once, instead of leaving a notification, on a phone that
     * looked for devices in the last minute. So look, for a moment.
     */
    private void pinWindowInFront() {
        if (Build.VERSION.SDK_INT >= 31 && !has(Manifest.permission.BLUETOOTH_SCAN)) return;
        BluetoothAdapter a = adapter();
        try {
            if (a.startDiscovery()) main.postDelayed(() -> {
                try { a.cancelDiscovery(); } catch (SecurityException ignored) { }
            }, 300);
        } catch (SecurityException ignored) { }
    }

    /** Runs it later, unless the link is gone or further by then. */
    private void later(Runnable r, int ms) {
        BluetoothGatt g = gatt;
        Step s = step;
        main.postDelayed(() -> { if (g == gatt && s == step) r.run(); }, ms);
    }

    private void discover() {
        step = Step.SERVICES;
        changed = false;
        if (!gatt.discoverServices()) drop("Bluetooth could not read the node's services");
    }

    private void discovered(int status) {
        BluetoothGattService s = status == BluetoothGatt.GATT_SUCCESS ? gatt.getService(SERVICE) : null;
        rx = s == null ? null : s.getCharacteristic(RX);
        tx = s == null ? null : s.getCharacteristic(TX);
        if (rx != null && tx != null && tx.getDescriptor(CCCD) != null) { secure(); return; }
        if (refreshed) { drop("this device is not a MeshCore companion"); return; }
        // After new firmware the phone may still have the old list. Only a hidden call empties it.
        refreshed = true;
        try { BluetoothGatt.class.getMethod("refresh").invoke(gatt); }
        catch (ReflectiveOperationException | RuntimeException ignored) { }
        later(this::discover, 600);
    }

    /**
     * Pairs first with a node known to ask for a PIN. Any other is just used: Android itself
     * pairs if the node refuses, and a node without a PIN never sees a pairing request.
     */
    private void secure() {
        int bond = gatt.getDevice().getBondState();
        if (bond == BluetoothDevice.BOND_BONDING) { step = Step.PAIRING; asksPin(); }
        else if (bond == BluetoothDevice.BOND_NONE && ASKS.equals(pins.getString(wanted, ""))) pair();
        else check();
    }

    private void pair() {
        if (!visible) { drop(LinkProblem.PAIRING); return; }   // Android would ask for a PIN out of the blue
        step = Step.PAIRING;
        asksPin();
        pushed = true;
        if (!gatt.getDevice().createBond() && !bonding()) pairingFailed();
    }

    private void asksPin() {
        pairing = wanted;
        pins.edit().putString(wanted, ASKS).apply();
        radio.problem(LinkProblem.PIN_WAIT);
    }

    private boolean bonding() { return gatt != null && gatt.getDevice().getBondState() == BluetoothDevice.BOND_BONDING; }

    /** No new PIN request until the user tries again: the page alone would ask every 3 seconds. */
    private void pairingFailed() {
        String id = pairing;
        pairing = null;
        pins.edit().putString(id, pushed ? REFUSED_BOND : REFUSED).apply();
        if (gatt != null && id.equals(wanted)) drop(LinkProblem.PAIRING);
    }

    /**
     * nRF52 nodes guard the switch for notifications with the PIN, ESP32 nodes only the data:
     * both are tried here, so the PIN is dealt with before the page sends anything.
     */
    @SuppressWarnings("deprecation")
    private void check() {
        step = Step.CHECK;
        BluetoothGattDescriptor d = tx.getDescriptor(CCCD);
        if (!gatt.setCharacteristicNotification(tx, true)) { drop("the node refused notifications"); return; }
        d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        if (!gatt.writeDescriptor(d)) later(this::check, 700);   // busy
    }

    private void checked() {
        if (changed) { discover(); return; }
        main.removeCallbacks(connectTimeout);
        step = Step.UP;
        if (gatt.getDevice().getBondState() == BluetoothDevice.BOND_NONE) pins.edit().putString(wanted, OPEN).apply();
        Bridge.Reply r = connecting;
        connecting = null;
        radio.up(MeshStore.BLE, wanted, r != null);
        if (r != null) r.ok("");
    }

    private static boolean isAuth(int status) {
        return status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION
                || status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION || status == 137;   // GATT_AUTH_FAIL
    }

    private void refused() {
        int bond = gatt.getDevice().getBondState();
        if (bond == BluetoothDevice.BOND_BONDED) lostKey();
        else if (bond == BluetoothDevice.BOND_BONDING) step = Step.PAIRING;
        else if (pairing != null) pairingFailed();   // the news of it is still on its way
        else pair();
    }

    private void lostKey() {
        keyLost = wanted;
        drop(LinkProblem.KEY_LOST);
    }

    private void disconnected(int status) {
        if (!isOn()) { pairing = null; drop(LinkProblem.BT_OFF); return; }   // before the news of that
        boolean bonded = gatt.getDevice().getBondState() == BluetoothDevice.BOND_BONDED;
        if (pairing != null && !bonded) pairingFailed();
        // Bluetooth's own codes: authentication failure, key missing, wrong key
        else if (bonded && step != Step.UP && (status == 0x05 || status == 0x06 || status == 0x3D)) lostKey();
        else drop("Bluetooth disconnected (" + status + ")");
    }

    private void connectLate() {
        if (bonding()) main.postDelayed(connectTimeout, BONDING_MS);   // the PIN window is up
        else if (pairing != null) pairingFailed();
        else drop("the node did not answer over Bluetooth");
    }

    private void writeLate() {
        if (bonding()) main.postDelayed(writeTimeout, WRITE_MS);
        else drop("a Bluetooth write got no answer");
    }

    @Override
    @SuppressWarnings("deprecation")
    public void write(byte[] b, Bridge.Reply r) {
        if (step != Step.UP) { r.fail("not connected"); return; }
        if (writing != null) { r.fail("busy"); return; }   // Relay sends one at a time
        rx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        rx.setValue(b);
        writing = r;
        if (!gatt.writeCharacteristic(rx)) { writing = null; r.fail("the Bluetooth write did not start"); return; }
        main.postDelayed(writeTimeout, WRITE_MS);
    }

    @Override
    public void close() {
        picking = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        end("closed");
    }

    private void end(String why) {
        main.removeCallbacks(connectTimeout);
        main.removeCallbacks(writeTimeout);
        BluetoothGatt g = gatt;
        Bridge.Reply c = connecting, w = writing;
        gatt = null;
        rx = tx = null;
        step = Step.OFF;
        held = null;
        connecting = writing = null;
        if (g != null) {
            try { g.disconnect(); } catch (SecurityException ignored) { }
            try { g.close(); } catch (SecurityException ignored) { }
        }
        if (c != null) c.fail(why);
        if (w != null) w.fail(why);
    }

    /** Lost: whoever waits is told. */
    private void drop(String why) { drop(why, null); }
    private void drop(LinkProblem p) { drop(p.json(), p); }

    private void drop(String why, LinkProblem p) {
        boolean was = step == Step.UP;
        end(why);
        if (p != null) radio.problem(p);
        if (was) radio.lost(MeshStore.BLE); else radio.failed();
    }

    // ---- news from Android ----

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        @SuppressWarnings("deprecation")
        public void onReceive(Context c, Intent i) {
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(i.getAction())) {
                int s = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0);
                if (s == BluetoothAdapter.STATE_ON) radio.problem(null);
                else if (s != BluetoothAdapter.STATE_TURNING_ON) {
                    if (searchFailed != null) searchFailed.run();
                    if (gatt != null) drop(LinkProblem.BT_OFF);
                }
                return;
            }
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (d == null) return;
            if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(i.getAction())) {
                bond(d.getAddress(), i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0),
                        i.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, 0));
            } else if (prefs.contains(d.getAddress())) {   // ACTION_KEY_MISSING; the link may be gone already
                keyLost = d.getAddress();
                if (keyLost.equals(wanted) && (gatt != null || connecting != null)) drop(LinkProblem.KEY_LOST);
            }
        }
    };

    private void bond(String id, int now, int was) {
        boolean ours = gatt != null && id.equals(wanted);
        if (id.equals(keyLost)) keyLost = null;
        if (now == BluetoothDevice.BOND_BONDING) {
            // With a link that works, it is the user pairing in Settings: no matter how that ends.
            if (ours && (step != Step.UP || writing != null)) asksPin();
        } else if (now == BluetoothDevice.BOND_BONDED) {
            if (id.equals(pairing)) pairing = null;
            forgive(id);
            if (!ours) return;
            radio.problem(null);
            if (step == Step.UP) return;
            main.removeCallbacks(connectTimeout);
            main.postDelayed(connectTimeout, PAIRED_MS);
            if (step == Step.PAIRING) { if (changed) discover(); else check(); }
        } else if (was == BluetoothDevice.BOND_BONDING && id.equals(pairing)) {
            if (isOn()) pairingFailed(); else pairing = null;
        }
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        /** Runs on the main thread, and only for the link that is still current. */
        private void on(BluetoothGatt g, Runnable r) { main.post(() -> { if (g == gatt) r.run(); }); }

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            on(g, () -> {
                if (state == BluetoothProfile.STATE_DISCONNECTED) { disconnected(status); return; }
                if (auto && step == Step.LINK) main.postDelayed(connectTimeout, CONNECT_MS);   // found: from here on it must get on
                // Frames are up to ~180 bytes and must fit one packet each.
                if (state == BluetoothProfile.STATE_CONNECTED && step == Step.LINK && !g.requestMtu(517)) discover();
            });
        }
        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            on(g, () -> { if (step == Step.LINK) discover(); });
        }
        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            on(g, () -> { if (step == Step.SERVICES) discovered(status); });
        }
        @Override
        public void onServiceChanged(BluetoothGatt g) {   // Android 12+
            on(g, () -> { if (step == Step.UP) drop("the node's services changed"); else changed = true; });
        }
        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            on(g, () -> {
                if (step != Step.CHECK) return;
                if (isAuth(status)) refused();
                else if (status != BluetoothGatt.GATT_SUCCESS) drop("the node refused notifications (" + status + ")");
                else if ((tx.getProperties() & BluetoothGattCharacteristic.PROPERTY_READ) == 0
                        || !g.readCharacteristic(tx)) checked();
            });
        }
        @Override
        @SuppressWarnings("deprecation")   // newer Android calls this one too
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            on(g, () -> {
                if (step != Step.CHECK) return;
                if (isAuth(status)) refused(); else checked();   // the value itself does not matter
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

        private void got(BluetoothGatt g, byte[] v) { on(g, () -> { if (step == Step.UP) radio.got(MeshStore.BLE, v); }); }
    };
}
