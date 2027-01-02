// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.ApplicationExitInfo;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The one link to a radio over Bluetooth or USB. It belongs to the app, not to its screen: with
 * {@link RadioService} it stays when the app is left or swiped away, so that the widgets stay true.
 * (A Wi-Fi link lives in the page and ends with it.) Main thread only.
 */
final class Radio implements Relay.Out {
    static final int NONE = -1;
    private static final String KEEP = "keep", PAUSED = "paused", KIND = "kind", ID = "id", ASKED = "asked notifications";
    private static final int FIRST_MS = 1000, LAST_MS = 64000;
    private static final int LET_GO_MS = 30000;   // Android freezes an app about a minute after it was left
    private static final int STEADY_MS = 60000;   // a link that held this long was a good one

    @SuppressLint("StaticFieldLeak")   // the application's own context
    private static Radio one;

    final Context c;
    MainActivity screen;              // null while the app has no window
    final Link air;
    final UsbLink usb;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MeshStore mesh;
    private final Mail mail;
    private final Relay relay;
    private final PowerManager.WakeLock awake;
    private final Runnable again = this::await, letGo = this::letGo;
    private Bridge page;
    private RadioService service;
    private boolean starting;         // asked Android for the service; it is not there yet
    private boolean visible, blocked; // blocked: it needs the user, so trying again is no use
    private int near;                 // so many of the app's own screens are in sight
    private int kind = NONE;          // of the open link
    private LinkProblem problem;
    private int tries;
    private long upAt;
    private Deframer fromPage;        // USB: the page writes bytes, not frames
    private final List<byte[]> framed = new ArrayList<>();

    static Radio get(Context c) {
        if (one == null) one = new Radio(c.getApplicationContext());
        return one;
    }

    private Radio(Context c) {
        this.c = c;
        prefs = c.getSharedPreferences("radio", Context.MODE_PRIVATE);
        mesh = MeshStore.get(c);
        mail = new Mail(new File(c.getFilesDir(), "mail"));
        relay = new Relay(this, mail);
        awake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WadaDroid:radio");
        awake.setReferenceCounted(false);
        Link test = TestLink.of(this);
        air = test != null ? test : new BleLink(c, this);
        usb = new UsbLink(c, this);
        sayWhyItEnded();
    }

    /** For a log that a user sends: did Android stop the app, and why? */
    private void sayWhyItEnded() {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            List<ApplicationExitInfo> last = c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 1);
            if (!last.isEmpty()) say("the app ended last time for reason " + last.get(0).getReason() + ", importance " + last.get(0).getImportance());
        } catch (RuntimeException ignored) { }
    }

    private static void say(String s) { Log.i(MainActivity.TAG, "radio: " + s); }

    // ---- staying connected ----

    /** Unless the user turned it off: a radio has room for few messages, and what does not fit is gone. */
    boolean keepsNow() { return !prefs.getString(KEEP, "").equals("off"); }

    void setKeeps(boolean on) {
        prefs.edit().putString(KEEP, on ? "on" : "off").apply();
        hold();
    }

    /** "on"; "off"; "blocked": Android does not let the app notify; or "alone": the user does not want it to stay connected. */
    String alerts() { return !Alerts.on(c) ? "off" : !Alerts.allowed(c) ? "blocked" : keepsNow() ? "on" : "alone"; }

    /** In the menu: off if they work, else whatever it takes to make them work. */
    void turnAlerts() {
        String now = alerts();
        if (now.equals("blocked")) { if (screen != null) screen.openNotificationSettings(); return; }
        Alerts.set(c, !now.equals("on"));
        if (now.equals("on")) { hold(); return; }
        if (!keepsNow()) prefs.edit().remove(KEEP).apply();
        prefs.edit().putBoolean(ASKED, true).apply();   // once is enough
        if (Alerts.allowed(c) || screen == null) hold();
        else screen.askNotifications(ok -> { hold(); if (!ok) screen.cannotNotify(); });
    }

    private String wantedId() { return prefs.getInt(KIND, NONE) == MeshStore.BLE ? prefs.getString(ID, "") : ""; }
    String wantedName() { return c.getSharedPreferences("ble", Context.MODE_PRIVATE).getString(wantedId(), ""); }
    boolean isUp() { return kind != NONE; }
    LinkProblem problem() { return problem; }

    private boolean shouldHold() {
        return keepsNow() && !prefs.getBoolean(PAUSED, false) && (kind == MeshStore.SERIAL || !wantedId().isEmpty());
    }

    /** Starts or stops the service, as things are now. Android allows the start only while the app is in sight. */
    void hold() {
        boolean should = shouldHold();
        if (should && service == null && !starting) {
            starting = RadioService.start(c);
            if (starting && visible && screen != null && !prefs.getBoolean(ASKED, false)) {
                prefs.edit().putBoolean(ASKED, true).apply();
                screen.askNotifications(ok -> { });
            }
        } else if (!should && service != null) {
            say("no longer kept");
            service.leave();
            service = null;
            if (page == null) close(); else letGoSoon();
        }
        if (service != null) service.show();
    }

    /**
     * The app was left and the user does not want it to stay connected, or Android does not allow it: then the radio is free for other apps, and the phone can rest.
     * Not at once, for the user may be back in a moment. A cable is left alone: it is in this phone anyway.
     */
    private void letGoSoon() {
        main.removeCallbacks(letGo);
        if (visible || near > 0 || held() || kind != MeshStore.BLE) return;
        main.postDelayed(letGo, LET_GO_MS);
        alarm(LET_GO_MS);   // with the screen off the phone may sleep through it
    }

    private void letGo() {
        if (visible || near > 0 || held() || kind != MeshStore.BLE) return;
        say("let go: nothing needs it");
        close();
    }

    boolean held() { return service != null || starting; }

    void serviceUp(RadioService s) {
        starting = false;
        service = s;
        if (!shouldHold()) { s.leave(); service = null; return; }
        say("kept");
        s.show();
        mesh.flush();   // a new process: what the home screen says may no longer be true
        retry();
    }

    void serviceGone(RadioService s) { if (service == s) service = null; }

    /** "Stop" in the notification: until the app is opened again. */
    void pause() {
        prefs.edit().putBoolean(PAUSED, true).apply();
        hold();
        if (!visible) close();
    }

    /** Let go of the link, but remember which radio it was. */
    private void close() {
        main.removeCallbacks(again);
        main.removeCallbacks(letGo);
        alarm(0);
        air.close();
        usb.close();
        if (kind != NONE) lost(kind);
    }

    private void forget() {
        prefs.edit().remove(KIND).remove(ID).apply();
        problem = null;
        close();
        hold();
    }

    // ---- trying again while the page cannot ----

    private void retry() {
        main.removeCallbacks(again);
        alarm(0);
        if (!held() && near == 0 || kind != NONE || blocked || problem == LinkProblem.BT_OFF || wantedId().isEmpty() || visible && page != null) return;
        int ms = Math.min(LAST_MS, FIRST_MS << Math.min(tries, 6));
        tries++;
        if (ms <= 8000) awake.acquire(ms + 3000); else alarm(ms);
        main.postDelayed(again, ms);
    }

    /** A Handler stands still while the phone sleeps. This wakes it; 0: not needed any more. */
    private void alarm(int ms) {
        AlarmManager m = c.getSystemService(AlarmManager.class);
        PendingIntent i = PendingIntent.getBroadcast(c, 0, new Intent(c, RadioService.Restart.class).setAction(RadioService.AGAIN), PendingIntent.FLAG_IMMUTABLE);
        if (ms == 0) m.cancel(i); else m.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + ms, i);
    }

    /** From that alarm. */
    void again() {
        main.removeCallbacks(again);
        if (held() && kind == NONE) awake.acquire(10000);
        await();
        letGo();
    }

    /** Once an hour, from the widgets: on a quiet mesh nothing else asks for the battery. */
    static void tick() {
        if (one == null || one.kind == NONE || one.relay.present()) return;
        one.awake.acquire(6000);
        one.relay.tick();
    }

    private void await() { if ((held() || near > 0) && kind == NONE && !(visible && page != null) && !wantedId().isEmpty()) air.await(wantedId()); }

    // ---- from the links ----

    /** asked: the page waits for this link, and introduces itself. */
    void up(int newKind, String id, boolean asked) {
        main.removeCallbacks(again);
        alarm(0);
        say("up, " + (newKind == MeshStore.BLE ? "Bluetooth" : "USB") + (asked ? "" : ", by itself"));
        kind = newKind;
        problem = null;
        blocked = false;
        upAt = now();
        prefs.edit().putInt(KIND, kind).putString(ID, id).apply();
        mail.open((kind == MeshStore.BLE ? "ble " : "usb ") + id);
        mesh.up(kind);
        relay.up(asked && visible);
        hold();
        letGoSoon();
    }

    /**
     * At the edge of its range a radio can come and go every few seconds, and each time costs a full start. After
     * a short link the waits go on growing, but to 8 s at most: longer ones Android may stretch to many minutes.
     */
    static int triesAfter(long heldMs, int tries) { return heldMs >= STEADY_MS ? 0 : Math.min(tries, 3); }

    void lost(int oldKind) {
        if (kind != oldKind) return;
        say("lost");
        kind = NONE;
        tries = triesAfter(now() - upAt, tries);
        mesh.down(oldKind);
        lastKind = oldKind;
        relay.lost();
        hold();
        retry();
    }
    private int lastKind = NONE;   // for the page, which hears of it later

    /** An attempt ended without a link. */
    void failed() { retry(); }

    /** null: it is over. */
    void problem(LinkProblem p) {
        problem = p;
        blocked = p != null && p != LinkProblem.BT_OFF && p != LinkProblem.PIN_WAIT;
        if (p != null) say("problem " + p);
        if (page != null) page.linkProblem(p);
        if (service != null) service.show();
        if (p == null) { tries = 0; retry(); }
    }

    void got(int fromKind, byte[] frame) {
        if (fromKind != kind || frame.length == 0) return;
        int code = frame[0] & 0xff;
        if (!relay.present() && (code == 0x83 || code == Relay.DATA || Relay.isMessage(code))) awake.acquire(6000);   // long enough to fetch and save
        mesh.fromRadio(kind, frame);
        relay.received(frame);
        if (code == 5 && near > 0) sync();
    }

    // ---- the app's own screens, which do without the page ----

    /** One of them came into sight, or left it. */
    void near(boolean now) {
        near += now ? 1 : -1;
        if (near > 1 || now && near != 1) return;
        if (now) {
            blocked = false;
            if (prefs.getBoolean(PAUSED, false)) prefs.edit().remove(PAUSED).apply();
            usb.check();
            hold();
            reach();
            sync();
        } else { hold(); letGoSoon(); }
    }

    /** Try now, not when the next try is due. */
    private void reach() {
        if (kind != NONE || visible && page != null) return;
        tries = 0;
        main.removeCallbacks(again);
        await();
    }

    private void sync() {
        if (kind == NONE) return;
        mesh.work(() -> {
            long since = mesh.contactsAt();
            if (since >= 0) main.post(() -> relay.sync(since));
        });
    }

    /** A message that the user wrote outside the page. See {@link Relay#text}. */
    void text(byte[] frame, String channel, Relay.Sent sent) {
        awake.acquire(10000);
        hold();
        reach();
        relay.text(frame, channel, sent);
    }

    // ---- from the page ----

    void attach(MainActivity a, Bridge b) {
        screen = a;
        page = b;
    }

    /** The app's window is gone. */
    void detach(Bridge b) {
        if (page != b) return;
        relay.pageGone();
        page = null;
        screen = null;
        if (held()) retry(); else close();
    }

    /** The page loads anew, or is about to: what comes in from now on is for the next one. */
    void pageGone(Bridge b) { if (page == b) relay.pageGone(); }

    /** What this page is set to use; "" for none. A link for anything else has had its day. */
    void chosen(String backend) {
        int k = backend.equals("ble") ? MeshStore.BLE : backend.equals("web-serial") ? MeshStore.SERIAL : NONE;
        if (k != prefs.getInt(KIND, NONE)) forget();
    }

    void closedByPage() { forget(); }

    void claim(Bridge.Reply r) {
        if (kind == NONE) { r.fail("not connected"); return; }
        framed.clear();
        fromPage = new Deframer(Deframer.TO_NODE, framed::add);
        relay.claim();
        r.ok("");
    }

    void send(byte[] frame, Bridge.Reply r) { relay.send(frame, r); }

    void sendBytes(byte[] b, Bridge.Reply r) {
        if (fromPage == null) { r.fail("not connected"); return; }
        fromPage.add(b);
        if (framed.isEmpty()) { r.ok(""); return; }   // the rest is still to come
        List<byte[]> all = new ArrayList<>(framed);
        framed.clear();
        for (int i = 0; i < all.size(); i++) relay.send(all.get(i), i == all.size() - 1 ? r : NOBODY);
    }
    private static final Bridge.Reply NOBODY = new Bridge.Reply() {
        @Override public void ok(String v) { }
        @Override public void fail(String why) { }
    };

    void visible(boolean now) {
        if (visible == now) return;
        visible = now;
        air.visible(now);
        if (now) {
            blocked = false;
            if (prefs.getBoolean(PAUSED, false)) prefs.edit().remove(PAUSED).apply();
            usb.check();
        }
        relay.inSight(now);
        hold();
        if (now) return;
        if (prefs.getBoolean(PAUSED, false)) { close(); return; }   // "Stop" was pressed while the app was in sight
        tries = 0;
        retry();
        letGoSoon();
    }

    // ---- Relay.Out ----

    @Override
    public void toRadio(byte[] f, Bridge.Reply r) {
        mesh.toRadio(kind, f);
        if (kind == MeshStore.BLE) air.write(f, r);
        else if (kind == MeshStore.SERIAL) usb.write(marked(Deframer.TO_NODE, f), r);
        else r.fail("not connected");
    }

    @Override public void toPage(byte[] f) { if (page != null) page.data(kind, f); }
    @Override public void pageLost() { if (page != null) page.lost(kind != NONE ? kind : lastKind); }
    @Override public void later(Runnable r, int ms) { main.postDelayed(r, ms); }
    @Override public long now() { return SystemClock.elapsedRealtime(); }

    /** A frame as it travels over USB. */
    static byte[] marked(int mark, byte[] f) {
        byte[] b = new byte[f.length + 3];
        b[0] = (byte) mark;
        b[1] = (byte) f.length;
        b[2] = (byte) (f.length >> 8);
        System.arraycopy(f, 0, b, 3, f.length);
        return b;
    }
}
