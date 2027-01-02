// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The widgets' one door to the app: it hears the bytes that pass between wadamesh and the radio and
 * keeps what the widgets show, one file per radio. Any thread may call; the work is done on a thread of
 * its own and can never hurt the link.
 */
final class MeshStore {
    static final int BLE = 0, SERIAL = 1, WS = 2;
    private static final int NONE = -1, EVERYTHING = -1;
    private static final long GAP = 30000, GAP_UNSEEN = 300000;   // between two updates; without any widget, with the screen off, or only traffic
    private static final long SOON = 3000;    // contacts and waiting messages come in a burst
    private static final int ALERT_MS = 1000; // several waiting messages make one sound
    private static final int MAX_EARLY = 64;
    private static final String RADIO = "radio";   // the file of the radio that the widgets show

    private static MeshStore one;
    static volatile boolean dark;             // the app runs for the widgets alone, and the screen is off: no drawing
    private static volatile boolean linked;   // false in a new process, which has no link

    private final Context c;
    private final Saved files;
    private final Handler work;
    private int link = NONE;
    private Deframer in, out;
    private MeshData data;                                  // null until the radio has said which one it is
    private final List<byte[]> early = new ArrayList<>();   // what passed before that; byte 0 is 1 for "to the radio"
    private int changed;
    private int undrawn;                                    // came in while the screen was dark
    private long shown;
    private boolean unsaved;
    private long due;                                       // when the next update is planned; 0 = none
    private Chats chats;                                    // opened when it is first needed
    private volatile String importing = "";                 // the radio whose older chats wadamesh may still have
    private long importBefore;
    private final Runnable later = () -> guarded(this::show);
    private final Runnable alert = () -> guarded(() -> Alerts.show(MeshStore.this.c, latest()));

    static synchronized MeshStore get(Context c) {
        if (one == null) one = new MeshStore(c.getApplicationContext());
        return one;
    }

    private MeshStore(Context c) {
        this.c = c;
        files = files(c);
        HandlerThread t = new HandlerThread("mesh", Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        work = new Handler(t.getLooper());
    }

    private static Saved files(Context c) { return new Saved(new File(c.getFilesDir(), "mesh"), 4L << 20); }

    /** The link is open and the radio has answered. */
    static boolean linked() { return linked; }

    // ---- from the app ----

    void up(int kind) { run(() -> { stop(); start(kind); }); }

    /** This link is gone; nothing happens if another one is open. */
    void down(int kind) { run(() -> { if (link == kind) stop(); }); }

    void fromRadio(int kind, byte[] b) { pass(kind, b, false); }
    void toRadio(int kind, byte[] b) { pass(kind, b, true); }

    /** The app was opened or left: save, and show everything now. */
    void flush() {
        run(() -> {
            changed = EVERYTHING;
            show();
            WeatherWidget.refreshIfOld(c);
        });
    }

    /** The screen went on: show what came in meanwhile. */
    void lit() {
        dark = false;
        run(() -> { if ((changed | undrawn) != 0) show(); });
    }

    /** Forget the messages that the widgets keep, of every radio: wadamesh does not say when the user deletes a chat. */
    void clear() {
        run(() -> {
            for (String name : files.names()) {
                MeshData d = name.endsWith(".json") ? load(files, name) : new MeshData();
                d.messages.clear();
                d.weather.clear();
                if (d.key.isEmpty() || !write(name, d)) files.drop(name);
            }
            Alerts.clear(c);
            if (data != null) { data.messages.clear(); data.weather.clear(); unsaved = true; }
            changed = EVERYTHING;
            show();
        });
    }

    // ---- the chats ----

    interface Done { void done(int why); }   // 0, or a text that says why not
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Runnable> watchers = new ArrayList<>();   // main thread only

    /** Runs on the main thread after every change of a chat. */
    static void watch(Runnable r, boolean on) { if (on) watchers.add(r); else watchers.remove(r); }

    private static void tell() { main.post(() -> { for (Runnable r : new ArrayList<>(watchers)) r.run(); }); }

    /** Only inside {@link #work}. */
    Chats chats() {
        if (chats != null) return chats;
        Chats all = new Chats(c);
        if (all.begin()) all.together(() -> {   // what the widgets kept until now
            for (String name : files.names()) if (name.endsWith(".json")) keep(all, load(files, name));
            if (data != null) keep(all, data);
        });
        all.tidy();
        return chats = all;
    }

    private static void keep(Chats all, MeshData d) {
        for (MeshData.Message m : d.messages) all.add(d.key, d.chatOf(m), m, m.mine ? Chats.SENT : Chats.GOT, 0);
        all.readAll(d.key);
    }

    /** Sends it, or says why not. done: on this store's thread. */
    void send(String chat, String words, Done done) {
        run(() -> {
            MeshData d = latest();
            String text = Frame.clean(words), radio = d.key;
            long now = System.currentTimeMillis();
            MeshData.Message m = d.write(chat, text, Math.max(now / 1000, chats().lastSent(radio) / 1000 + 1));
            int why = radio.isEmpty() ? R.string.c_no_radio : link == WS ? R.string.c_wifi : m == null ? (chat.startsWith("c:") ? R.string.c_no_channel : R.string.c_no_contact)
                    : text.isEmpty() ? R.string.c_empty : text.getBytes(StandardCharsets.UTF_8).length > d.room(chat) ? R.string.c_too_long : 0;
            if (why != 0) { done.done(why); return; }
            m.at = now;
            chats().add(radio, chat, m, Chats.SENDING, 0);
            tell();
            main.post(() -> Radio.get(c).text(MeshData.command(m), m.channel >= 0 ? m.title : null, ok -> run(() -> {
                chats().set(radio, m, ok ? Chats.SENT : Chats.FAILED, 0);
                tell();
                done.done(ok ? 0 : R.string.c_not_sent);
            })));
        });
    }

    void deleteChat(String chat) {
        run(() -> {
            MeshData d = latest();
            chats().drop(d.key, chat);
            gone(d, d.forget(chat));
        });
    }

    void deleteMessage(long id) {
        run(() -> {
            MeshData d = latest();
            Chats.Row r = chats().get(id);
            chats().drop(id);
            gone(d, r != null && d.messages.removeIf(m -> m.mine == r.mine && m.sent == r.sent && m.text.equals(r.text) && d.chatOf(m).equals(r.chat)));
        });
    }

    /** The widgets must not show it any longer either. */
    private void gone(MeshData d, boolean kept) {
        if (kept && !d.key.isEmpty()) {
            if (data == d) unsaved = true; else write(file(d.key), d);
            changed |= MeshData.MESSAGES;
            show();
        }
        tell();
    }

    /** When the contacts of the connected radio last changed, or -1. */
    long contactsAt() { return data == null ? -1 : data.contactsAt; }

    // ---- once per radio: what wadamesh saved before the app had chats of its own ----

    private static String imported(String key) { return "history " + key.substring(0, 16); }

    boolean wantsHistory() { return !importing.isEmpty(); }

    void history(byte[] file) {
        run(() -> {
            if (importing.isEmpty() || data == null) return;
            MeshData d = data;
            chats().together(() -> {
                int lost = 0;
                for (OldChats.One o : OldChats.read(file)) {
                    String chat = o.channel ? "c:" + o.chat : person(d, o.chat);
                    if (chat.isEmpty()) lost++; else chats().addOld(d.key, chat, o, importBefore);
                }
                if (lost > 0) Log.i(WidgetKit.TAG, "history: " + lost + " of people who are no longer contacts");
            });
        });
    }

    /** wadamesh files them under a name. Two contacts with the same one: then nobody can tell. */
    private static String person(MeshData d, String name) {
        String one = "";
        for (MeshData.Node n : d.nodes.values()) {
            if (!n.name.equals(name) || !n.contact) continue;
            if (!one.isEmpty()) return "";
            one = "p:" + n.key.substring(0, 12);
        }
        return one;
    }

    void historyDone() {
        run(() -> {
            if (importing.isEmpty() || data == null) return;
            WidgetKit.prefs(c).edit().putBoolean(imported(importing), true).apply();
            importing = "";
            chats().readAll(data.key);
            tell();
        });
    }

    // ---- on the store's own thread ----

    void work(Runnable r) { run(r); }

    void draw(WidgetBase w) { run(() -> WidgetBase.drawAll(c, w, latest())); }

    /** What is known now, also what is not saved yet. Only inside {@link #work}. */
    MeshData latest() { return data != null ? data : read(c); }

    private void run(Runnable r) { work.post(() -> guarded(r)); }

    private static void guarded(Runnable r) {
        try { r.run(); } catch (RuntimeException e) { Log.w(WidgetKit.TAG, "mesh", e); }
    }

    private void start(int kind) {
        link = kind;
        early.clear();
        in = new Deframer(Deframer.FROM_NODE, b -> frame(b, false));
        out = new Deframer(Deframer.TO_NODE, b -> frame(b, true));
    }

    private void stop() {
        link = NONE;
        linked = false;
        importing = "";
        tell();
        if (data == null) return;
        changed |= MeshData.STATUS;
        show();
        data = null;
    }

    private void pass(int kind, byte[] bytes, boolean toRadio) {
        byte[] b = bytes.clone();
        run(() -> {
            if (kind != link || b.length == 0) return;
            // Over Wi-Fi a node answers without the mark and length that the page sends. The others are frames already.
            if (kind != WS || !toRadio && !marked(b)) frame(b, toRadio);
            else (toRadio ? out : in).add(b);
        });
    }

    private static boolean marked(byte[] b) {
        return b.length > 3 && b[0] == Deframer.FROM_NODE && ((b[1] & 0xff) | (b[2] & 0xff) << 8) == b.length - 3;
    }

    private void frame(byte[] b, boolean toRadio) {
        Frame f = new Frame(b);
        if (!toRadio && f.size() >= 58 && f.code() == 5) {   // which radio this is
            String key = f.hex(4, 32);
            if (data == null || !data.key.equals(key)) open(key);
        }
        if (data != null) { take(b, toRadio); return; }
        byte[] e = new byte[b.length + 1];
        e[0] = (byte) (toRadio ? 1 : 0);
        System.arraycopy(b, 0, e, 1, b.length);
        if (early.size() == MAX_EARLY) early.remove(0);
        early.add(e);
    }

    private void open(String key) {
        if (data != null && unsaved) save();   // another radio on the same link
        MeshData was = load(files, file(key));
        data = was.key.equals(key) ? was : new MeshData();   // a new radio starts empty
        linked = true;
        changed |= EVERYTHING;
        for (byte[] e : early) take(Arrays.copyOfRange(e, 1, e.length), e[0] == 1);
        early.clear();
        if (!WidgetKit.prefs(c).getBoolean(imported(key), false)) { importBefore = chats().oldest(key); importing = key; }
        tell();
    }

    private void take(byte[] b, boolean toRadio) {
        if (toRadio) { data.out(b); return; }
        changed |= data.in(b, System.currentTimeMillis());
        unsaved = true;
        int code = b.length == 0 ? 0 : b[0] & 0xff;
        if (code == 0x88 && (RadarWallpaper.listens() || PageScreen.listens())) { RadarWallpaper.heard(data.trail()); PageScreen.heard(data.trail()); }
        if (data.fresh != null) {
            MeshData.Message m = data.fresh;
            chats().add(data.key, data.chatOf(m), m, m.mine ? Chats.SENT : Chats.GOT, code == 6 && b.length >= 6 ? new Frame(b).u32(2) : 0);
            tell();
        } else if (code == 0x82 && b.length >= 5 && chats().delivered(data.key, new Frame(b).u32(1))) tell();
        if (data.fresh != null && Alerts.got(c, data.fresh)) {
            work.removeCallbacks(alert);
            work.postDelayed(alert, ALERT_MS);
        }
        if (changed == 0) return;
        boolean seen = WidgetKit.any(c) || (changed & MeshData.MESSAGES) != 0 && Alerts.on(c) || (changed & MeshData.NODES) != 0 && RadarWallpaper.isRunning(), now = seen && (changed & (MeshData.MESSAGES | MeshData.WEATHER)) != 0;   // these are rare
        long t = SystemClock.elapsedRealtime(), at = Math.max(t + SOON, now || shown == 0 ? 0 : shown + (seen && !dark && changed != MeshData.TRAFFIC ? GAP : GAP_UNSEEN));
        if (due != 0 && due <= at) return;
        due = at;
        work.removeCallbacks(later);
        work.postDelayed(later, at - t);
    }

    private void show() {
        work.removeCallbacks(later);
        due = 0;
        shown = SystemClock.elapsedRealtime();
        int what = changed | undrawn;
        boolean nodes = (changed & (MeshData.NODES | MeshData.STATUS)) != 0;   // or the link
        changed = undrawn = 0;
        if (data != null && unsaved && !data.key.isEmpty()) save();
        if (nodes) RadarWallpaper.changed(c, data);
        if (what == 0 || !WidgetKit.any(c)) return;
        if (dark) { undrawn = what; return; }   // see lit()
        MeshData d = data != null ? data : read(c);
        for (WidgetBase w : WidgetKit.ALL) if (w.wants(c, what)) WidgetBase.drawAll(c, w, d);
        Log.i(WidgetKit.TAG, "drawn for " + what + ": " + d.nodes.size() + " nodes, " + d.messages.size() + " messages" + (linked ? "" : ", no link"));
    }

    private void save() {
        String name = file(data.key);
        if (!write(name, data)) return;
        unsaved = false;
        if (!name.equals(WidgetKit.prefs(c).getString(RADIO, ""))) WidgetKit.prefs(c).edit().putString(RADIO, name).apply();
    }

    private boolean write(String name, MeshData d) {
        try { return files.put(name, d.toJson().toString().getBytes(StandardCharsets.UTF_8)); }
        catch (JSONException e) { Log.w(WidgetKit.TAG, "save", e); return false; }
    }

    // ---- for the widgets ----

    /** What was saved last. Any thread. Never null; its key is empty if there was no radio yet. */
    static MeshData read(Context c) { return load(files(c), WidgetKit.prefs(c).getString(RADIO, "")); }

    private static String file(String key) { return key.substring(0, 16) + ".json"; }

    private static MeshData load(Saved files, String name) {
        byte[] b = name.isEmpty() ? null : files.get(name);
        try {
            if (b != null) return MeshData.fromJson(new JSONObject(new String(b, StandardCharsets.UTF_8)));
        } catch (JSONException | RuntimeException e) { Log.w(WidgetKit.TAG, "read", e); }
        return new MeshData();
    }
}
