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
    private final Radio radio;
    private final MeshStore mesh;
    private boolean gone;   // destroyed: a call already on its way must not open a link again
    volatile boolean wifi;  // a radio is connected over Wi-Fi
    private int page = 0;   // bumped on reload, so late answers never reach a new page

    Bridge(MainActivity activity, WebView web) {
        this.activity = activity;
        this.web = web;
        radio = Radio.get(activity);
        radio.attach(activity, this);
        mesh = MeshStore.get(activity);
    }

    @JavascriptInterface
    public boolean hasBle() {
        return activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) || !(radio.air instanceof BleLink);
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
    public boolean hasWallpaper() { return activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LIVE_WALLPAPER); }

    /** Does the app stay connected when it is left? "on" or "off". */
    @JavascriptInterface
    public String keeps() { return radio.keepsNow() ? "on" : "off"; }

    /** Notifications for new messages: see {@link Radio#alerts}. */
    @JavascriptInterface
    public String alerts() { return radio.alerts(); }

    /** The map widget was tapped. */
    @JavascriptInterface
    public boolean wantsMap() { return activity.wantsMap(); }

    /** Once for each radio: what wadamesh has saved of its chats, for {@link Chats}. */
    @JavascriptInterface
    public boolean wantsHistory() { return mesh.wantsHistory(); }

    @JavascriptInterface
    public void dropTile(String name) { if (LocalSite.isTileName(name)) activity.saved.drop("tiles/" + name); }

    // ---- for the widgets: a Wi-Fi link lives in the page, so the page says what passes ----

    @JavascriptInterface
    public void wsLink(boolean up) { wifi = up; if (up) mesh.up(MeshStore.WS); else mesh.down(MeshStore.WS); }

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

    private void run(String op, String arg, Reply r) {
        if (gone) return;
        try {
            switch (op) {
                case "backend": radio.chosen(arg); break;
                case "blePick": radio.air.pick(r); break;
                case "bleKnown": r.ok(radio.air.known()); break;
                case "bleConnect": {
                    JSONObject o = new JSONObject(arg);
                    radio.air.connect(o.getString("id"), o.optBoolean("asked"), r);
                    break;
                }
                case "bleFix": radio.air.fix(arg, r); break;
                case "bleNotify": radio.claim(r); break;
                case "bleWrite": radio.send(Base64.decode(arg, Base64.DEFAULT), r); break;
                case "bleClose": radio.closedByPage(); r.ok(""); break;
                case "serialPick": radio.usb.pick(r); break;
                case "serialKnown": r.ok(radio.usb.known()); break;
                case "serialOpen": {
                    JSONObject o = new JSONObject(arg);
                    radio.usb.open(o.getString("name"), o.getInt("baud"), r);
                    break;
                }
                case "serialStart": radio.claim(r); break;
                case "serialWrite": radio.sendBytes(Base64.decode(arg, Base64.DEFAULT), r); break;
                case "serialClose": radio.closedByPage(); r.ok(""); break;
                case "leaving": radio.pageGone(this); break;
                case "mapDone": activity.mapDone(); break;
                case "history": mesh.history(Base64.decode(arg, Base64.DEFAULT)); break;
                case "historyDone": mesh.historyDone(); break;
                case "chats": activity.startActivity(new Intent(activity, ChatsScreen.class)); break;
                case "keep": radio.setKeeps(arg.equals("on")); break;
                case "alerts": radio.turnAlerts(); break;
                case "widgets": WidgetPins.show(activity); break;
                case "wallpaper": activity.startActivity(new Intent(activity, RadarSetup.class)); break;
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

    // ---- events for the page ----

    void data(int kind, byte[] frame) {
        boolean usb = kind == MeshStore.SERIAL;
        byte[] b = usb ? Radio.marked(Deframer.FROM_NODE, frame) : frame;
        event("WadaBridge." + (usb ? "serialData('" : "bleData('") + Base64.encodeToString(b, Base64.NO_WRAP) + "')");
    }
    void lost(int kind) { event(kind == MeshStore.SERIAL ? "WadaBridge.serialLost('the USB device went away')" : "WadaBridge.bleLost()"); }
    void linkProblem(LinkProblem p) { event("WadaBridge.linkProblem(" + (p == null ? "null" : p.json()) + ")"); }
    void keyboard(int height, long ms) { event("WadaBridge.keyboard(" + height + "," + ms + ")"); }
    void internet(boolean there) { event("WadaBridge.internet(" + there + ")"); }
    void usbAttached() { event("WadaBridge.serialAttached()"); }
    void mapWanted() { event("WadaBridge.toMap()"); }

    private void event(String code) {
        main.post(() -> js("window.WadaBridge&&" + code));
    }

    private void js(String code) { web.evaluateJavascript(code, null); }

    /** The page (re)loads. Its link over Bluetooth or USB waits for the new one. */
    void reset() {
        page++;
        wifi = false;
        radio.pageGone(this);
        mesh.down(MeshStore.WS);
    }

    void destroy() {
        gone = true;
        reset();
        radio.detach(this);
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
