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
import android.widget.Toast;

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
    private final MeshStore mesh;
    private boolean gone;   // destroyed: a call already on its way must not open a link again
    private int page = 0;   // bumped on reload, so late answers never reach a new page

    Bridge(MainActivity activity, WebView web) {
        this.activity = activity;
        this.web = web;
        ble = new BleLink(activity, this);
        ble.onProblem = p -> event("WadaBridge.linkProblem(" + (p == null ? "null" : p.json()) + ")");
        usb = new UsbLink(activity, this);
        mesh = MeshStore.get(activity);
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

    /** How far from the left and right a touch may be a Back swipe: "30,30" in CSS pixels. */
    @JavascriptInterface
    public String backEdges() { return activity.backEdges; }

    // ---- offline: these answer at once, on the page's own thread ----

    @JavascriptInterface
    public boolean internet() { return activity.net.usable() != null; }

    /** A map tile that is on this phone, or "". */
    @JavascriptInterface
    public String tile(String name) {
        byte[] b = LocalSite.isTileName(name) ? activity.site.tile(name) : null;
        return b == null ? "" : Base64.encodeToString(b, Base64.NO_WRAP);
    }

    @JavascriptInterface
    public boolean keepTile(String name, String data) {
        if (!LocalSite.isTileName(name)) return false;
        byte[] b = Base64.decode(data, Base64.DEFAULT);
        return !Jpeg.isTile(b) || activity.saved.put("tiles/" + name, b);   // a broken one is not worth moving
    }

    /** Before a socket to a radio opens, and "" when it has closed. */
    @JavascriptInterface
    public void wifiFor(String host) { WifiRoute.to(activity, host); }

    /** "on" or "off"; "" on a tablet, which always turns. */
    @JavascriptInterface
    public String rotates() {
        return activity.getResources().getConfiguration().smallestScreenWidthDp >= 600 ? "" : activity.rotates() ? "on" : "off";
    }

    @JavascriptInterface
    public void dropTile(String name) { if (LocalSite.isTileName(name)) activity.saved.drop("tiles/" + name); }

    // ---- for the widgets: a Wi-Fi link lives in the page, so the page says what passes ----

    @JavascriptInterface
    public void wsLink(boolean up) { if (up) mesh.up(MeshStore.WS); else mesh.down(MeshStore.WS); }

    @JavascriptInterface
    public void wsData(boolean toRadio, String data) {
        byte[] b = Base64.decode(data, Base64.DEFAULT);
        if (toRadio) mesh.toRadio(MeshStore.WS, b); else mesh.fromRadio(MeshStore.WS, b);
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

    /** The widgets hear of a link before the page does, so nothing that passes is missed. */
    private Reply linking(int kind, Reply r) {
        return new Reply() {
            @Override public void ok(String v) { mesh.up(kind); r.ok(v); }
            @Override public void fail(String why) { mesh.down(kind); r.fail(why); }
        };
    }

    private void write(int kind, String arg, Reply r) {
        byte[] b = Base64.decode(arg, Base64.DEFAULT);
        mesh.toRadio(kind, b);
        if (kind == MeshStore.BLE) ble.write(b, r); else usb.write(b, r);
    }

    private void run(String op, String arg, Reply r) {
        if (gone) return;
        try {
            switch (op) {
                case "blePick": ble.pick(r); break;
                case "bleKnown": r.ok(ble.known()); break;
                case "bleConnect": {
                    JSONObject o = new JSONObject(arg);
                    ble.connect(o.getString("id"), o.optBoolean("asked"), linking(MeshStore.BLE, r));
                    break;
                }
                case "bleFix": ble.fix(arg, r); break;
                case "bleNotify": ble.startNotifications(r); break;
                case "bleWrite": write(MeshStore.BLE, arg, r); break;
                case "bleClose": ble.close(); mesh.down(MeshStore.BLE); r.ok(""); break;
                case "serialPick": usb.pick(r); break;
                case "serialKnown": r.ok(usb.known()); break;
                case "serialOpen": {
                    JSONObject o = new JSONObject(arg);
                    usb.open(o.getString("name"), o.getInt("baud"), linking(MeshStore.SERIAL, r));
                    break;
                }
                case "serialStart": usb.start(); r.ok(""); break;
                case "serialWrite": write(MeshStore.SERIAL, arg, r); break;
                case "serialClose": usb.close(); mesh.down(MeshStore.SERIAL); r.ok(""); break;
                case "widgets": WidgetPins.show(activity); break;
                case "idleBack": activity.nothingToGoBackTo(); break;
                case "rotate": activity.setRotates(arg.equals("on")); break;
                case "maps": new MapsScreen(activity).show(); break;
                case "about": activity.about(); break;
                case "save": save(new JSONObject(arg), r); break;
                default: r.fail("unknown call " + op);
            }
        } catch (JSONException | IllegalArgumentException | SecurityException e) {
            r.fail(String.valueOf(e.getMessage()));
        }
    }

    // ---- events from the links (any thread) ----

    void bleData(byte[] b) { mesh.fromRadio(MeshStore.BLE, b); event("WadaBridge.bleData('" + Base64.encodeToString(b, Base64.NO_WRAP) + "')"); }
    void bleLost() { mesh.down(MeshStore.BLE); event("WadaBridge.bleLost()"); }
    void serialData(byte[] b) { mesh.fromRadio(MeshStore.SERIAL, b); event("WadaBridge.serialData('" + Base64.encodeToString(b, Base64.NO_WRAP) + "')"); }
    void serialLost(String why) { mesh.down(MeshStore.SERIAL); event("WadaBridge.serialLost(" + JSONObject.quote(why) + ")"); }
    void keyboard(int height, long ms) { event("WadaBridge.keyboard(" + height + "," + ms + ")"); }
    void internet(boolean there) { event("WadaBridge.internet(" + there + ")"); }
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
        for (int kind : new int[]{MeshStore.BLE, MeshStore.SERIAL, MeshStore.WS}) mesh.down(kind);
    }

    /** The app came into sight, or left it. */
    void visible(boolean now) {
        ble.visible(now);
        if (now) usb.check();
    }

    void destroy() {
        gone = true;
        reset();
        ble.destroy();
        usb.destroy();
        main.removeCallbacksAndMessages(null);
    }

    private void save(JSONObject o, Reply r) throws JSONException {
        byte[] data = Base64.decode(o.getString("data"), Base64.DEFAULT);
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, o.getString("name"));
        activity.launch(i, MainActivity.SAVE, (code, res) -> {
            if (code != Activity.RESULT_OK || res == null || res.getData() == null) { say("Not saved"); r.fail("cancelled"); return; }
            try (OutputStream out = activity.getContentResolver().openOutputStream(res.getData(), "wt")) {   // t: an older, longer file is cut off
                if (out == null) throw new IOException("no stream");
                out.write(data);
                say("Saved");
                r.ok("");
            } catch (IOException | RuntimeException e) {   // the place may belong to any other app
                say("It could not be saved there");
                r.fail("could not save: " + e.getMessage());
            }
        });
    }

    private void say(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
