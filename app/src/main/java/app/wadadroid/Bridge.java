// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;

/** The Java side of assets/web/android-bridge.js. Everything runs on the main thread. */
class Bridge {
    /** Answers one page call, once. */
    interface Reply {
        void ok(String value);
        void fail(String why);
    }

    private final MainActivity activity;
    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BleLink ble;
    private final UsbLink usb;
    private int page = 0;   // bumped on reload, so late answers never reach a new page

    Bridge(MainActivity activity, WebView web) {
        this.activity = activity;
        this.web = web;
        ble = new BleLink(activity, this);
        usb = new UsbLink(activity, this);
    }

    @JavascriptInterface
    public boolean hasBle() {
        return activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
    }

    @JavascriptInterface
    public boolean hasUsb() {
        return activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST);
    }

    @JavascriptInterface
    public boolean hasTouch() {
        return activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
    }

    @JavascriptInterface
    public void call(int id, String op, String arg) {
        main.post(() -> run(op, arg, reply(id)));
    }

    private Reply reply(int id) {
        final int mine = page;
        return new Reply() {
            private boolean answered;
            private void send(boolean ok, String v) {
                main.post(() -> {
                    if (answered || id == 0 || mine != page) return;
                    answered = true;
                    js("WadaBridge.done(" + id + "," + ok + "," + JSONObject.quote(v == null ? "" : v) + ")");
                });
            }
            @Override public void ok(String v) { send(true, v); }
            @Override public void fail(String why) { send(false, why); }
        };
    }

    private void run(String op, String arg, Reply r) {
        try {
            switch (op) {
                case "blePick": ble.pick(r); break;
                case "bleKnown": r.ok(ble.known()); break;
                case "bleConnect": ble.connect(arg, r); break;
                case "bleNotify": ble.startNotifications(r); break;
                case "bleWrite": ble.write(Base64.decode(arg, Base64.DEFAULT), r); break;
                case "bleClose": ble.close(); r.ok(""); break;
                case "serialPick": usb.pick(r); break;
                case "serialKnown": r.ok(usb.known()); break;
                case "serialOpen": {
                    JSONObject o = new JSONObject(arg);
                    usb.open(o.getString("name"), o.getInt("baud"), r);
                    break;
                }
                case "serialStart": usb.start(); r.ok(""); break;
                case "serialWrite": usb.write(Base64.decode(arg, Base64.DEFAULT), r); break;
                case "serialClose": usb.close(); r.ok(""); break;
                case "save": save(new JSONObject(arg), r); break;
                default: r.fail("unknown call " + op);
            }
        } catch (JSONException | IllegalArgumentException | SecurityException e) {
            r.fail(String.valueOf(e.getMessage()));
        }
    }

    // ---- events from the links (any thread) ----

    void bleData(byte[] b) { event("WadaBridge.bleData('" + Base64.encodeToString(b, Base64.NO_WRAP) + "')"); }
    void bleLost() { event("WadaBridge.bleLost()"); }
    void serialData(byte[] b) { event("WadaBridge.serialData('" + Base64.encodeToString(b, Base64.NO_WRAP) + "')"); }
    void serialLost(String why) { event("WadaBridge.serialLost(" + JSONObject.quote(why) + ")"); }
    void usbAttached() { event("WadaBridge.serialAttached()"); }

    private void event(String code) {
        main.post(() -> js("window.WadaBridge&&" + code));
    }

    private void js(String code) { web.evaluateJavascript(code, null); }

    /** Drop the radio link; called when the page (re)loads. */
    void reset() {
        page++;
        ble.close();
        usb.close();
    }

    void destroy() {
        reset();
        usb.destroy();
        main.removeCallbacksAndMessages(null);
    }

    private void save(JSONObject o, Reply r) throws JSONException {
        byte[] data = Base64.decode(o.getString("data"), Base64.DEFAULT);
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, o.getString("name"));
        activity.launch(i, (code, res) -> {
            if (code != Activity.RESULT_OK || res == null || res.getData() == null) { r.fail("cancelled"); return; }
            try (OutputStream out = activity.getContentResolver().openOutputStream(res.getData())) {
                if (out == null) throw new IOException("no stream");
                out.write(data);
                r.ok("");
            } catch (IOException e) {
                r.fail("could not save: " + e.getMessage());
            }
        });
    }
}
