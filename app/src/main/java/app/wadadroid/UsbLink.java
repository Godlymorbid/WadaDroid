// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.hoho.android.usbserial.driver.CdcAcmSerialDriver;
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

/**
 * One USB serial link to a MeshCore companion on an OTG cable. Public methods run on the main
 * thread; opening, writing and closing can take seconds on a bad cable, so they have their own.
 */
class UsbLink {
    private static final String ACTION_PERMISSION = "app.wadadroid.USB_PERMISSION";
    private static final int WRITE_MS = 3000;

    private final Context c;
    private final Radio radio;
    private final UsbManager usb;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService usbThread = Executors.newSingleThreadExecutor();
    private UsbSerialPort opened;                // only for usbThread: what is really open
    private volatile UsbSerialPort port;         // what the page uses
    private volatile int generation;             // goes up on every close, so a slow open knows it is too late
    private SerialInputOutputManager io;
    private BroadcastReceiver permission;
    private AlertDialog dialog;
    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { check(); }
    };

    UsbLink(Context c, Radio radio) {
        this.c = c;
        this.radio = radio;
        usb = c.getSystemService(UsbManager.class);
        IntentFilter f = new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(unplugged, f, Context.RECEIVER_NOT_EXPORTED);
        else c.registerReceiver(unplugged, f);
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
        if (radio.screen == null) { r.fail("cancelled"); return; }
        List<UsbSerialDriver> all = drivers();
        if (all.isEmpty()) {
            explain("No USB radio found",
                    "Plug the node into this phone with a USB-C or OTG cable that carries data, then try again.", r);
            return;
        }
        if (all.size() == 1) { allow(all.get(0).getDevice(), r); return; }
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) {
            UsbDevice d = all.get(i).getDevice();
            names[i] = d.getProductName() != null ? d.getProductName() : d.getDeviceName();
        }
        boolean[] picked = {false};
        show(new AlertDialog.Builder(radio.screen).setTitle("Choose the radio")
                .setItems(names, (dlg, i) -> { picked[0] = true; allow(all.get(i).getDevice(), r); })
                .setOnDismissListener(dlg -> { if (!picked[0]) r.fail("cancelled"); }));
    }

    private void show(AlertDialog.Builder b) {
        if (dialog != null) dialog.dismiss();
        dialog = b.show();
    }

    /** The page says nothing when picking fails, so this does. */
    private void explain(String title, String text, Bridge.Reply r) {
        if (radio.screen == null) { r.fail(title); return; }
        show(new AlertDialog.Builder(radio.screen).setTitle(title).setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener(d -> r.fail(title)));
    }

    private void allow(UsbDevice d, Bridge.Reply r) {
        if (usb.hasPermission(d)) { r.ok(json(d)); return; }
        forget();
        permission = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                forget();
                if (usb.hasPermission(d)) r.ok(json(d));
                else explain("USB permission was not given",
                        "WadaDroid can use the radio only if you allow it. Try again and tap OK when Android asks.", r);
            }
        };
        IntentFilter f = new IntentFilter(ACTION_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(permission, f, Context.RECEIVER_NOT_EXPORTED);
        else c.registerReceiver(permission, f);
        // Mutable: the system adds the device and the answer to this intent.
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        usb.requestPermission(d, PendingIntent.getBroadcast(c, 0,
                new Intent(ACTION_PERMISSION).setPackage(c.getPackageName()), flags));
    }

    private void forget() {
        if (permission != null) c.unregisterReceiver(permission);
        permission = null;
    }

    void open(String name, int baud, Bridge.Reply r) {
        UsbSerialPort now = port;
        if (now != null && now.getDriver().getDevice().getDeviceName().equals(name)) { r.ok(""); return; }   // it stayed while the page was away
        close();
        if (now != null) radio.lost(MeshStore.SERIAL);
        int mine = generation;
        usbThread.execute(() -> {
            if (mine != generation) { r.fail("closed"); return; }
            try {
                UsbSerialPort p = openPort(name, baud);
                // If it was closed meanwhile, that close is queued behind this and takes care of p.
                main.post(() -> {
                    if (mine != generation) { r.fail("closed"); return; }
                    port = p;
                    read(p);
                    radio.up(MeshStore.SERIAL, name, true);
                    r.ok("");
                });
            } catch (IOException | RuntimeException e) {
                shut();
                r.fail("USB: " + e.getMessage());
            }
        });
    }

    private UsbSerialPort openPort(String name, int baud) throws IOException {
        for (UsbSerialDriver d : drivers()) {
            if (!d.getDevice().getDeviceName().equals(name)) continue;
            UsbDeviceConnection c = usb.openDevice(d.getDevice());
            if (c == null) throw new IOException("the device could not be opened");
            UsbSerialPort p = d.getPorts().get(0);
            p.open(c);
            opened = p;
            p.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
            boolean on = needsDtr(d);
            // DTR first: RTS on with DTR off is what resets an ESP32.
            try { p.setDTR(on); p.setRTS(on); } catch (UnsupportedOperationException ignored) { }
            return p;
        }
        throw new IOException("the device is not plugged in");
    }

    private void shut() {
        UsbSerialPort p = opened;
        opened = null;
        if (p != null) { try { p.close(); } catch (IOException | RuntimeException ignored) { } }
    }

    /**
     * Boards that do USB themselves (nRF52, RP2040, some ESP32-S3) send nothing until DTR says a
     * terminal is there. Behind a USB-to-UART chip (CP210x, CH34x...) and in the ESP32's built-in
     * USB-Serial/JTAG, DTR and RTS are wired to reset and the bootloader: leave them off.
     */
    private static boolean needsDtr(UsbSerialDriver driver) {
        UsbDevice d = driver.getDevice();
        // 1A86: CH343 and CH9102 are such chips too, though they use the standard driver.
        if (!(driver instanceof CdcAcmSerialDriver) || d.getVendorId() == 0x1A86) return false;
        if (d.getVendorId() == 0x303A)
            for (int i = 0; i < d.getInterfaceCount(); i++)
                if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_VENDOR_SPEC) return false;   // JTAG
        return true;
    }

    private void read(UsbSerialPort p) {
        Deframer frames = new Deframer(Deframer.FROM_NODE, f -> main.post(() -> { if (port == p) radio.got(MeshStore.SERIAL, f); }));
        io = new SerialInputOutputManager(p, new SerialInputOutputManager.Listener() {
            @Override public void onNewData(byte[] b) { if (port == p) frames.add(b); }
            @Override public void onRunError(Exception e) {
                if (port != p) return;   // closed by us
                main.post(() -> { if (port == p) lost(); });
            }
        });
        io.start();
    }

    private void lost() {
        close();
        radio.lost(MeshStore.SERIAL);
    }

    /** Also for when the app comes back into sight: it may have slept through the unplugging. */
    void check() {
        UsbSerialPort p = port;
        if (p != null && !usb.getDeviceList().containsKey(p.getDriver().getDevice().getDeviceName())) lost();
    }

    void write(byte[] b, Bridge.Reply r) {
        UsbSerialPort p = port;
        if (p == null) { r.fail("not connected"); return; }
        usbThread.execute(() -> {
            String why = null;
            try { p.write(b, WRITE_MS); } catch (IOException | RuntimeException e) { why = "USB write: " + e.getMessage(); }
            String failed = why;
            main.post(() -> { if (failed == null) r.ok(""); else r.fail(failed); });   // Relay lives there
        });
    }

    void close() {
        generation++;
        port = null;
        if (io != null) io.stop();
        io = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        usbThread.execute(this::shut);
    }
}
