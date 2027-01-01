// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Stands between the radio and wadamesh. While wadamesh is in sight everything passes straight
 * through. Out of sight its page sleeps, and a radio only says "a message is waiting": then this
 * fetches the messages itself, for the widgets, and keeps them ({@link Mail}) until wadamesh asks.
 *
 * The protocol has one rule that matters here: one command at a time, and answers come in order. So a
 * command of ours waits for wadamesh's answer, and the other way round.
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
    private static final int APP_START = 1, NEXT_MESSAGE = 10, BATTERY = 20, DEVICE_QUERY = 22;   // commands
    private static final int WAITING = 0x83, RAW = 0x88;                                          // news from the radio
    static final int ANSWER_MS = 6000;       // as long as wadamesh itself waits
    static final long BATTERY_MS = 1800000;
    private static final int MAX_KEPT = 400;
    private static final int SAVED_MS = 10000;   // by then wadamesh has saved what it was given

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
    private long theirsAt, batteryAt = Long.MIN_VALUE;
    private boolean orphan;                    // the page that asked "theirs" is gone
    private boolean owed;                      // the page asked for the next message; the mail has it
    private boolean waking;                    // next() is already planned
    private int given;                         // messages handed to the page
    private int turn;                          // goes up with every command of ours, for its time limit
    private final ArrayDeque<byte[]> todo = new ArrayDeque<>();
    private final ArrayDeque<Held> held = new ArrayDeque<>();
    private final List<byte[]> kept = new ArrayList<>();   // for the page, when it is back
    /** How wadamesh introduces itself; repeated when the link comes back without it. */
    byte[] query = {DEVICE_QUERY, 3}, start = {APP_START, 3, 0, 0, 0, 0, 0, 0, 'W', 'a', 'd', 'a'};

    Relay(Out out, Mail mail) { this.out = out; this.mail = mail; }

    boolean present() { return claimed && inSight; }
    boolean isClaimed() { return claimed; }

    static boolean isMessage(int code) { return code == 7 || code == 8 || code == 16 || code == 17 || code == 27; }

    // ---- the link ----

    /** introduced: the page does that itself, now. */
    void up(boolean introduced) {
        forget();
        up = true;
        batteryAt = Long.MIN_VALUE;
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
    }

    // ---- the page ----

    /** The page has opened the link and listens. */
    void claim() {
        claimed = true;
        owed = false;
        kept.clear();
        if (inSight) todo.clear();   // it introduces itself and fetches everything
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
        for (byte[] f : all) out.toPage(f);
        if (!up) { claimed = owed = false; out.pageLost(); return; }
        todo.clear();
        if (owed && !mail.isEmpty()) deliver();
        else nudge();
        owed = false;
    }

    /** Let the page ask for what is in the mail, as if the radio had news. */
    private void nudge() { if (!mail.isEmpty()) out.toPage(new byte[]{(byte) WAITING}); }

    private void deliver() {
        out.toPage(mail.take());
        int mine = ++given;
        out.later(() -> { if (mine == given) mail.tidy(); }, SAVED_MS);
    }

    /** A command of the page. */
    void send(byte[] f, Bridge.Reply r) {
        if (!up) { r.fail("not connected"); return; }
        if (f.length == 0) { r.ok(""); return; }
        if (f[0] == DEVICE_QUERY) query = f.clone();
        if (f[0] == APP_START) start = f.clone();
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
        if (todo.isEmpty()) return;
        if (waitsForTheirs()) { retry(); return; }
        byte[] f = todo.remove();
        ours = f[0] & 0xff;
        int mine = ++turn;
        out.later(() -> { if (mine == turn && ours != NONE) { ours = NONE; next(); } }, ANSWER_MS);
        put(f, null);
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
            default: return false;
        }
    }

    // ---- from the radio ----

    void received(byte[] f) {
        if (!up || f.length == 0) return;
        int code = f[0] & 0xff;
        if (ours != NONE && answers(ours, code)) {
            int was = ours;
            ours = NONE;
            if (isMessage(code)) {
                mail.add(f);
                if (present()) nudge();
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
        } else if (present()) out.toPage(f);
        else if (code == WAITING) want(NEXT_MESSAGE);
        else if (claimed && code != RAW) {
            if (kept.size() == MAX_KEPT) kept.remove(0);
            kept.add(f.clone());
        }
        if (!present()) checkBattery();
        next();
    }
}
