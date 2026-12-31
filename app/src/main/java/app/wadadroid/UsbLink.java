// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.os.Build;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.hoho.android.usbserial.util.SerialInputOutputManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One USB serial link to a MeshCore companion on an OTG cable. */
class UsbLink {
    private static final String ACTION_PERMISSION = "app.wadadroid.USB_PERMISSION";
    private static final int WRITE_MS = 3000;

    private final MainActivity activity;
    private final Bridge bridge;
    private final UsbManager usb;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private volatile UsbSerialPort port;
    private SerialInputOutputManager io;
    private BroadcastReceiver permission;

    UsbLink(MainActivity activity, Bridge bridge) {
        this.activity = activity;
        this.bridge = bridge;
        usb = activity.getSystemService(UsbManager.class);
    }

    private List<UsbSerialDriver> drivers() { return UsbSerialProber.getDefaultProber().findAllDrivers(usb); }

    private static String json(UsbDevice d) {
        try {
            return new JSONObject().put("name", d.getDeviceName())
                    .put("vid", d.getVendorId()).put("pid", d.getProductId()).toString();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /** Attached devices the user has already allowed. */
    String known() throws JSONException {
        JSONArray a = new JSONArray();
        for (UsbSerialDriver d : drivers())
            if (usb.hasPermission(d.getDevice())) a.put(new JSONObject(json(d.getDevice())));
        return a.toString();
    }

    void pick(Bridge.Reply r) {
        List<UsbSerialDriver> all = drivers();
        if (all.isEmpty()) {
            new AlertDialog.Builder(activity).setTitle("No USB radio found")
                    .setMessage("Plug the node into this phone with a USB-C or OTG cable that carries data, then try again.")
                    .setPositiveButton(android.R.string.ok, null)
                    .setOnDismissListener(d -> r.fail("no USB radio found")).show();
            return;
        }
        if (all.size() == 1) { allow(all.get(0).getDevice(), r); return; }
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) {
            UsbDevice d = all.get(i).getDevice();
            names[i] = d.getProductName() != null ? d.getProductName() : d.getDeviceName();
        }
        boolean[] picked = {false};
        new AlertDialog.Builder(activity).setTitle("Choose the radio")
                .setItems(names, (dlg, i) -> { picked[0] = true; allow(all.get(i).getDevice(), r); })
                .setOnDismissListener(dlg -> { if (!picked[0]) r.fail("cancelled"); }).show();
    }

    private void allow(UsbDevice d, Bridge.Reply r) {
        if (usb.hasPermission(d)) { r.ok(json(d)); return; }
        forget();
        permission = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                forget();
                if (usb.hasPermission(d)) r.ok(json(d)); else r.fail("USB permission was not given");
            }
        };
        IntentFilter f = new IntentFilter(ACTION_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(permission, f, Context.RECEIVER_NOT_EXPORTED);
        else activity.registerReceiver(permission, f);
        // Mutable: the system adds the device and the answer to this intent.
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        usb.requestPermission(d, PendingIntent.getBroadcast(activity, 0,
                new Intent(ACTION_PERMISSION).setPackage(activity.getPackageName()), flags));
    }

    private void forget() {
        if (permission != null) activity.unregisterReceiver(permission);
        permission = null;
    }

    void open(String name, int baud, Bridge.Reply r) {
        close();
        for (UsbSerialDriver d : drivers()) {
            if (!d.getDevice().getDeviceName().equals(name)) continue;
            UsbDeviceConnection c = usb.openDevice(d.getDevice());
            if (c == null) { r.fail("the USB device could not be opened"); return; }
            UsbSerialPort p = d.getPorts().get(0);
            try {
                p.open(c);
                p.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
                boolean on = needsDtr(d.getDevice());
                try { p.setDTR(on); p.setRTS(on); } catch (UnsupportedOperationException ignored) { }
                port = p;
                r.ok("");
            } catch (IOException e) {
                try { p.close(); } catch (IOException ignored) { }
                r.fail("USB: " + e.getMessage());
            }
            return;
        }
        r.fail("the USB device is not plugged in");
    }

    /**
     * nRF52 boards (TinyUSB) send nothing until DTR says a terminal is there. ESP32 boards must
     * not get it: DTR/RTS changes can reset them or start their bootloader.
     */
    private static boolean needsDtr(UsbDevice d) {
        int vid = d.getVendorId(), pid = d.getProductId();
        boolean xiaoEsp32s3 = vid == 0x2886 && (pid & 0x7fff) == 0x0056;
        return !xiaoEsp32s3 && (vid == 0x239A || vid == 0x2886 || vid == 0x1915);
    }

    void start() {
        UsbSerialPort p = port;
        if (p == null) return;
        io = new SerialInputOutputManager(p, new SerialInputOutputManager.Listener() {
            @Override public void onNewData(byte[] b) { if (port == p) bridge.serialData(b); }
            @Override public void onRunError(Exception e) {
                if (port != p) return;   // closed by us
                activity.runOnUiThread(() -> {
                    if (port != p) return;
                    close();
                    bridge.serialLost("the USB device went away");
                });
            }
        });
        io.start();
    }

    void write(byte[] b, Bridge.Reply r) {
        UsbSerialPort p = port;
        if (p == null) { r.fail("not connected"); return; }
        writer.execute(() -> {
            try { p.write(b, WRITE_MS); r.ok(""); }
            catch (IOException e) { r.fail("USB write: " + e.getMessage()); }
        });
    }

    void close() {
        UsbSerialPort p = port;
        port = null;
        if (io != null) io.stop();
        io = null;
        if (p != null) { try { p.close(); } catch (IOException ignored) { } }
    }

    void destroy() {
        forget();
        writer.shutdown();
    }
}
