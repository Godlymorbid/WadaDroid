// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Stands between the radio and wadamesh. While wadamesh is in sight everything passes straight
 * through. Out of sight its page sleeps, and a radio only says "a message is waiting": then this
 * fetches the messages itself, for the widgets, and keeps them ({@link Mail}) until wadamesh asks.
 *
 * The protocol has one rule that matters here: one command at a time, and answers come in order. So a
 * command of ours waits for wadamesh's answer, and the other way round.
 *
 * It also catches what would be lost in between. A busy radio drops the "a message is waiting" when its few
 * places for Bluetooth are taken, so now and then this asks without it. And wadamesh throws away a direct message
 * from somebody it has not heard of: then it first has to read the radio's contacts again.
 *
 * Main thread only. No Android here, so src/test can run it.
 */
final class Relay {
    interface Out {
        void toRadio(byte[] frame, Bridge.Reply r);
        void toPage(byte[] frame);
        /** The page believes in a link that is gone. */
        void pageLost();
        void later(Runnable r, int ms);
        long now();   // ms, never set back
    }

    private static final int NONE = -1;
    private static final int APP_START = 1, CONTACTS = 4, CLOCK = 5, ADD_CONTACT = 9, NEXT_MESSAGE = 10, BATTERY = 20, DEVICE_QUERY = 22, CHANNEL = 31;   // commands
    private static final int ADVERT = 0x80, MOVED = 0x81, WAITING = 0x83, RAW = 0x88;             // news from the radio
    static final int ANSWER_MS = 6000;       // as long as wadamesh itself waits
    static final long BATTERY_MS = 1800000;
    static final long LOOK_MS = 30000, LOOK_AWAY_MS = 60000;   // how often to ask for messages nobody told us of
    static final int DATA = 27;              // from some tool on a channel. wadamesh does not know it, waits, and stops fetching
    private static final int CONTACT = 3, SELF = 5;
    private static final int MAX_KEPT = 400;
    private static final int SAVED_MS = 10000;   // by then wadamesh has saved what it was given
    static final int REACH_MS = 8000;        // so long a text waits for a link
    static final long SYNC_MS = 600000;

    interface Sent { void done(boolean ok); }

    /** What the user wrote in one of the app's own screens, or in a notification. */
    private static final class Text {
        final byte[] frame;
        final String channel;   // its name, or null
        final Sent sent;
        boolean begun, named;   // named: the radio still has that channel under this number
        Text(byte[] frame, String channel, Sent sent) { this.frame = frame; this.channel = channel; this.sent = sent; }
    }

    private static final class Held {
        final byte[] frame;
        final Bridge.Reply reply;
        Held(byte[] frame, Bridge.Reply reply) { this.frame = frame; this.reply = reply; }
    }

    private final Out out;
    private final Mail mail;
    private boolean up, claimed, inSight;      // the link; the page uses it; the page is on the screen
    private boolean writing;                   // the radio has not confirmed the last write
    private int ours = NONE, theirs = NONE;    // the command that waits for an answer
    private long theirsAt, oursAt, batteryAt = Long.MIN_VALUE;
    private boolean orphan;                    // the page that asked "theirs" is gone
    private boolean owed;                      // the page asked for the next message; the mail has it
    private boolean waking;                    // next() is already planned
    private int given;                         // messages handed to the page
    private int turn;                          // goes up with every command of ours, for its time limit
    private final ArrayDeque<byte[]> todo = new ArrayDeque<>();
    private final ArrayDeque<Text> texts = new ArrayDeque<>();
    private Text speaking;                     // "ours" is for this one
    private int slots = 8;                     // for channels, on this radio
    private long syncedAt = Long.MIN_VALUE;
    private final ArrayDeque<Held> held = new ArrayDeque<>();
    private final List<byte[]> kept = new ArrayList<>();   // for the page, when it is back
    private final Set<String> contacts = new HashSet<>();  // that the page has heard of
    private final Set<String> strangers = new HashSet<>(); // for these it has read the contacts again
    private long lookedAt;                     // when the radio was last asked for a message
    private int watch;
    /** How wadamesh introduces itself; repeated when the link comes back without it. */
    byte[] query = {DEVICE_QUERY, 3}, start = {APP_START, 3, 0, 0, 0, 0, 0, 0, 'W', 'a', 'd', 'a'};

    Relay(Out out, Mail mail) { this.out = out; this.mail = mail; }

    boolean present() { return claimed && inSight; }
    boolean isClaimed() { return claimed; }

    static boolean isMessage(int code) { return code == 7 || code == 8 || code == 16 || code == 17; }

    // ---- the link ----

    /** introduced: the page does that itself, now. */
    void up(boolean introduced) {
        forget();
        up = true;
        batteryAt = syncedAt = Long.MIN_VALUE;
        lookedAt = out.now();
        strangers.clear();
        if (introduced) return;
        todo.add(query);
        todo.add(start);
        want(NEXT_MESSAGE);
        checkBattery();
        next();
    }

    void lost() {
        if (!up) return;
        up = false;
        forget();
        if (present()) { claimed = false; out.pageLost(); }   // else it is told when it is back, if it is still true then
    }

    private void forget() {
        writing = orphan = false;
        ours = theirs = NONE;
        turn++;
        todo.clear();
        List<Held> all = new ArrayList<>(held);
        held.clear();
        for (Held h : all) h.reply.fail("not connected");
        if (speaking != null) spoken(false);
    }

    // ---- the app's own screens ----

    /** channel: the name of the one it is for, or null. Its number may belong to another one by now, so the radio is asked first. */
    void text(byte[] f, String channel, Sent sent) {
        Text t = new Text(f.clone(), channel, sent);
        texts.add(t);
        reach(t);
        next();
    }

    private void reach(Text t) {
        out.later(() -> {
            if (t.begun || !texts.contains(t)) return;
            if (up) { reach(t); return; }   // it waits for its turn
            texts.remove(t);
            t.sent.done(false);
        }, REACH_MS);
    }

    private void spoken(boolean ok) {
        Text t = speaking;
        speaking = null;
        texts.remove(t);
        t.sent.done(ok);
    }

    /** What the page would read at its start, for screens that do without it. since: the radio leaves out contacts that are older. */
    void sync(long since) {
        if (!up || present() || syncedAt != Long.MIN_VALUE && out.now() - syncedAt < SYNC_MS) return;
        syncedAt = out.now();
        want(CLOCK);
        for (int i = 0; i < slots; i++) todo.add(new byte[]{CHANNEL, (byte) i});
        todo.add(new byte[]{CONTACTS, (byte) since, (byte) (since >> 8), (byte) (since >> 16), (byte) (since >> 24)});
        next();
    }

    // ---- the page ----

    /** The page has opened the link and listens. */
    void claim() {
        claimed = true;
        owed = false;
        kept.clear();
        contacts.clear();
        if (inSight) { todo.clear(); watch(); }   // it introduces itself and fetches everything
    }

    /** The page was closed or loads anew. */
    void pageGone() {
        if (!claimed) return;
        claimed = owed = false;
        kept.clear();
        held.clear();
        if (theirs != NONE) orphan = true;
        if (up) { want(NEXT_MESSAGE); next(); }
    }

    void inSight(boolean now) {
        if (now == inSight) return;
        inSight = now;
        if (!now) {
            if (up) { want(NEXT_MESSAGE); checkBattery(); next(); }
            return;
        }
        if (!claimed) return;
        List<byte[]> all = new ArrayList<>(kept);
        kept.clear();
        for (byte[] f : all) give(f);
        if (!up) {
            while (!mail.isEmpty() && !unknown(mail.peek())) hand();   // these it can show without the radio
            claimed = owed = false;
            out.pageLost();
            return;
        }
        todo.clear();
        boolean waits = owed;
        owed = false;
        watch();
        if (waits && !mail.isEmpty()) deliver();
        else nudge();
    }

    private void give(byte[] f) {
        if (f[0] == CONTACT && f.length >= 33) contacts.add(key(f, 1));
        out.toPage(f);
    }

    /** As long as somebody looks. */
    private void watch() {
        int mine = ++watch;
        long since = out.now() - lookedAt;
        out.later(() -> {
            if (mine != watch || !present()) return;
            if (mail.isEmpty()) look(LOOK_MS); else nudge();   // it stopped asking
            watch();
        }, (int) (since < LOOK_MS ? LOOK_MS - since : LOOK_MS));
    }

    private void look(long ms) {
        if (!up || out.now() - lookedAt < ms) return;
        want(NEXT_MESSAGE);
        next();
    }

    private static String hex(byte[] f, int at, int n) {
        StringBuilder s = new StringBuilder();
        for (int i = at; i < at + n; i++) s.append(String.format("%02x", f[i]));
        return s.toString();
    }

    private static String key(byte[] f, int at) {
        StringBuilder s = new StringBuilder();
        for (int i = at; i < at + 6; i++) s.append((char) (f[i] & 0xff));
        return s.toString();
    }

    /** A direct message whose sender the page does not know. */
    private boolean unknown(byte[] f) {
        int at = sender(f);
        return at > 0 && !contacts.contains(key(f, at));
    }

    private static int sender(byte[] f) {
        int at = f[0] == 7 ? 1 : f[0] == 16 ? 4 : 0;
        return f.length >= at + 6 ? at : 0;
    }

    /** The same, once for each sender: reading the contacts must help, or nothing does. */
    private boolean fromStranger(byte[] f) { return unknown(f) && strangers.add(key(f, sender(f))); }

    /** As after a lost link the page connects again, and reads the contacts before the messages. The link itself stays. */
    private void readAgain() {
        claimed = owed = false;
        kept.clear();
        List<Held> all = new ArrayList<>(held);
        held.clear();
        for (Held h : all) h.reply.fail("not connected");
        if (theirs != NONE) orphan = true;
        out.pageLost();
    }

    /** Let the page ask for what is in the mail, as if the radio had news. */
    private void nudge() { if (!mail.isEmpty()) out.toPage(new byte[]{(byte) WAITING}); }

    private void deliver() {
        if (fromStranger(mail.peek())) readAgain(); else hand();
    }

    private void hand() {
        give(mail.take());
        int mine = ++given;
        out.later(() -> { if (mine == given) mail.tidy(); }, SAVED_MS);
    }

    /** A command of the page. */
    void send(byte[] f, Bridge.Reply r) {
        if (!up || !claimed) { r.fail("not connected"); return; }   // not claimed: a page that is leaving
        if (f.length == 0) { r.ok(""); return; }
        if (f[0] == DEVICE_QUERY) query = f.clone();
        if (f[0] == APP_START) start = f.clone();
        if (f[0] == ADD_CONTACT && f.length >= 33) contacts.add(key(f, 1));
        if (f[0] == NEXT_MESSAGE && f.length == 1 && !mail.isEmpty()) {
            r.ok("");
            if (inSight) deliver(); else owed = true;
            return;
        }
        if (ours != NONE || writing || !held.isEmpty() || orphan()) { held.add(new Held(f, r)); return; }
        write(f, r);
    }

    private void write(byte[] f, Bridge.Reply r) {
        theirs = f[0] & 0xff;
        if (theirs == NEXT_MESSAGE) lookedAt = out.now();
        theirsAt = out.now();
        put(f, r);
    }

    private void put(byte[] f, Bridge.Reply r) {
        writing = true;
        int mine = turn;
        out.toRadio(f, new Bridge.Reply() {
            private void done() { if (mine == turn && up) { writing = false; next(); } }
            @Override public void ok(String v) { if (r != null) r.ok(v); done(); }
            @Override public void fail(String why) { if (r != null) r.fail(why); done(); }
        });
    }

    // ---- our own commands ----

    private void want(int command) {
        for (byte[] f : todo) if (f[0] == command) return;
        todo.add(new byte[]{(byte) command});
    }

    void tick() {
        if (!up || present()) return;
        want(NEXT_MESSAGE);
        checkBattery();
        next();
    }

    private void checkBattery() {
        if (batteryAt != Long.MIN_VALUE && out.now() - batteryAt < BATTERY_MS) return;
        batteryAt = out.now();
        want(BATTERY);
    }

    /** A question without an answer stops counting after a while: some commands have none. */
    private boolean waitsForTheirs() {
        if (theirs == NONE) return false;
        if (out.now() - theirsAt < ANSWER_MS) return true;
        theirs = NONE;
        orphan = false;
        return false;
    }

    private boolean orphan() { return orphan && waitsForTheirs(); }

    private void next() {
        if (!up || writing || ours != NONE) return;
        if (!held.isEmpty()) {
            if (orphan()) { retry(); return; }
            Held h = held.remove();
            write(h.frame, h.reply);
            return;
        }
        boolean first = !todo.isEmpty() && (todo.peek()[0] == DEVICE_QUERY || todo.peek()[0] == APP_START);
        if (todo.isEmpty() && texts.isEmpty()) return;
        if (waitsForTheirs()) { retry(); return; }
        if (!texts.isEmpty() && !first) {   // somebody waits for it
            speaking = texts.peek();
            speaking.begun = true;
            ask(speaking.channel == null || speaking.named ? speaking.frame : new byte[]{CHANNEL, speaking.frame[2]});
        } else ask(todo.remove());
    }

    private void ask(byte[] f) {
        ours = f[0] & 0xff;
        oursAt = out.now();
        if (ours == NEXT_MESSAGE) lookedAt = oursAt;
        limit(++turn, ANSWER_MS);
        put(f, null);
    }

    private void limit(int mine, int ms) {
        out.later(() -> {
            if (mine != turn || ours == NONE) return;
            long left = oursAt + ANSWER_MS - out.now();
            if (left > 0) { limit(mine, (int) left); return; }   // a long list is still coming
            ours = NONE;
            if (speaking != null) spoken(false);
            next();
        }, ms);
    }

    private void retry() {
        if (waking) return;
        waking = true;
        out.later(() -> { waking = false; next(); }, (int) Math.max(50, theirsAt + ANSWER_MS - out.now() + 50));
    }

    private static boolean answers(int command, int code) {
        if (code == 1) return true;   // an error
        switch (command) {
            case NEXT_MESSAGE: return isMessage(code) || code == 10;
            case BATTERY: return code == 12;
            case DEVICE_QUERY: return code == 13;
            case APP_START: return code == 5;
            case CONTACTS: return code == 4;
            case CLOCK: return code == 9;
            case CHANNEL: return code == 18;
            case 2: return code == 6;    // a text to somebody
            case 3: return code == 0;    // and to a channel
            default: return false;
        }
    }

    // ---- from the radio ----

    void received(byte[] f) {
        if (!up || f.length == 0) return;
        int code = f[0] & 0xff;
        if (code == DATA) { skip(); return; }
        if (code == SELF && f.length >= 36) mail.belongsTo(hex(f, 4, 12));
        if (code == 13 && f.length > 3 && f[3] > 0) slots = f[3];
        if (ours == CONTACTS && (code == 2 || code == 3)) { oursAt = out.now(); return; }   // the page did not ask for it
        if (ours != NONE && answers(ours, code)) {
            int was = ours;
            ours = NONE;
            if (speaking != null) {
                if (was != CHANNEL) spoken(code != 1);
                else if (code == 18 && new Frame(f).name(2, 32).equals(speaking.channel)) { speaking.named = true; speaking = null; }
                else spoken(false);
            } else if (isMessage(code)) {
                mail.add(f);
                if (present()) nudge();   // and the page asks for the others
                else if (was == NEXT_MESSAGE) want(NEXT_MESSAGE);   // until there are none left
            }
            next();
            return;
        }
        boolean listed = code == 2 || code == 3;   // the contacts, before the answer that ends them
        boolean answer = code < 0x80 && !listed && theirs != NONE && (!isMessage(code) || theirs == NEXT_MESSAGE);
        boolean dropped = orphan && (answer || listed), asked = answer && theirs == NEXT_MESSAGE;
        if (answer) { theirs = NONE; orphan = false; }
        if (listed) theirsAt = out.now();   // a long list is still an answer
        if (isMessage(code) && (dropped || !present())) {
            mail.add(f);
            if (asked && !dropped && claimed) owed = true;
            if (asked && !present()) want(NEXT_MESSAGE);
        } else if (dropped) {
            // nobody waits for it any more
        } else if (present()) {
            if (fromStranger(f)) { mail.add(f); readAgain(); } else give(f);
        }
        else if (code == WAITING) want(NEXT_MESSAGE);
        else if (claimed && code != RAW) {
            if (code == ADVERT || code == MOVED) kept.removeIf(k -> Arrays.equals(k, f));   // wadamesh asks the radio again for each
            if (kept.size() == MAX_KEPT) kept.remove(0);
            kept.add(f.clone());
        }
        if (!present()) {
            checkBattery();
            if (code == RAW && mayBeMessage(f)) look(LOOK_AWAY_MS);   // the radio hears people talk: was it for us?
        }
        next();
    }

    /** A packet off the air: after the code and two bytes about the signal its header, with the kind in the middle. */
    private static boolean mayBeMessage(byte[] f) {
        int kind = f.length > 3 ? f[3] >> 2 & 15 : 0;
        return kind == 2 || kind == 5;   // a direct text, a channel text
    }

    /** Whoever asked for the next message got this instead: ask again. */
    private void skip() {
        if (ours == NEXT_MESSAGE) { ours = NONE; want(NEXT_MESSAGE); }
        else if (theirs == NEXT_MESSAGE) {
            theirs = NONE;
            if (orphan || !claimed) { orphan = false; want(NEXT_MESSAGE); }
            else held.addFirst(new Held(new byte[]{NEXT_MESSAGE}, new Bridge.Reply() {
                @Override public void ok(String v) { }
                @Override public void fail(String why) { }
            }));
        }
        next();
    }
}
