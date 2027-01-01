// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** A radio of a few lines: it answers in order, and hands over each message once. */
public class RelayTest implements Relay.Out {
    @Rule public TemporaryFolder dir = new TemporaryFolder();
    private Relay relay;
    private Mail mail;
    private long now = 1000000;
    private boolean deaf;              // it does not answer
    private final List<Integer> asked = new ArrayList<>();      // commands that reached the radio
    private final ArrayDeque<byte[]> waiting = new ArrayDeque<>();
    private final ArrayDeque<byte[]> answers = new ArrayDeque<>();
    private final List<String> page = new ArrayList<>();        // what the page saw
    private final List<Object[]> timers = new ArrayList<>();
    private int replies, failures;
    private final Bridge.Reply reply = new Bridge.Reply() {
        @Override public void ok(String v) { replies++; }
        @Override public void fail(String why) { failures++; }
    };

    @Before public void start() {
        mail = new Mail(dir.getRoot());
        mail.open("ble A");
        relay = new Relay(this, mail);
    }

    @Override public void toRadio(byte[] f, Bridge.Reply r) {
        asked.add((int) f[0]);
        r.ok("");
        if (deaf) return;
        switch (f[0]) {
            case 1: answers.add(new byte[]{5}); break;
            case 10: answers.add(waiting.isEmpty() ? new byte[]{10} : waiting.remove()); break;
            case 20: answers.add(new byte[]{12, 0, 15}); break;
            case 22: answers.add(new byte[]{13}); break;
            default: answers.add(new byte[]{0});
        }
    }
    @Override public void toPage(byte[] f) { page.add((f[0] & 0xff) + (f.length > 1 ? ":" + f[1] : "")); }
    @Override public void pageLost() { page.add("lost"); }
    @Override public void later(Runnable r, int ms) { timers.add(new Object[]{now + ms, r}); }
    @Override public long now() { return now; }

    private void settle() { while (!answers.isEmpty()) relay.received(answers.remove()); }
    private void pass(long ms) {
        now += ms;
        for (Object[] t : new ArrayList<>(timers)) if ((long) t[0] <= now && timers.remove(t)) ((Runnable) t[1]).run();
    }
    private void message(int n) { waiting.add(new byte[]{17, (byte) n}); relay.received(new byte[]{(byte) 0x83}); }
    private void pageSends(int... b) {
        byte[] f = new byte[b.length];
        for (int i = 0; i < b.length; i++) f[i] = (byte) b[i];
        relay.send(f, reply);
    }
    private void connected() {
        relay.inSight(true);
        relay.up(true);
        relay.claim();
    }

    @Test public void inSightEverythingPassesThrough() {
        connected();
        pageSends(22, 9); settle();
        message(1);
        pageSends(10); settle();
        pageSends(10); settle();
        assertEquals("[13, 131, 17:1, 10]", page.toString());
        assertEquals("[22, 10, 10]", asked.toString());
        assertTrue(mail.isEmpty());
    }

    @Test public void outOfSightItFetchesAndThePageGetsThemLater() {
        connected();
        relay.inSight(false); settle();
        asked.clear();
        message(1); message(2); settle();
        assertEquals("[10, 10, 10]", asked.toString());
        assertEquals(2, mail.size());
        assertEquals("[]", page.toString());
        relay.inSight(true);
        assertEquals("[131]", page.toString());       // "there is mail": wadamesh then asks by itself
        asked.clear();
        pageSends(10); pageSends(10);
        assertEquals("[131, 17:1, 17:2]", page.toString());
        assertEquals("[]", asked.toString());         // from the mail, not from the radio
        pageSends(10); settle();
        assertEquals("[131, 17:1, 17:2, 10]", page.toString());
        assertEquals("[10]", asked.toString());
    }

    @Test public void oneCommandAtATime() {
        connected();
        pageSends(4);                                 // the page waits for this answer...
        relay.inSight(false);
        message(1);
        assertEquals("[4]", asked.toString());        // ...so nothing of ours is sent yet
        settle();
        assertEquals("[4, 10, 20]", asked.subList(0, 3).toString());
        relay.inSight(true);
        assertEquals("0", page.get(0));               // and it still gets it
        assertEquals("131", page.get(1));
    }

    @Test public void thePagesCommandWaitsForOurs() {
        connected();
        relay.inSight(false);                         // ours is on its way
        relay.inSight(true);
        pageSends(4);
        assertEquals("[10]", asked.toString());
        settle();
        assertEquals("[10, 4]", asked.toString());
        assertEquals("[0]", page.toString());         // our answer is not the page's business
        assertEquals(1, replies);
    }

    @Test public void aMessageItAskedForJustBeforeItLeftIsNotLost() {
        connected();
        message(7);
        pageSends(10);
        relay.inSight(false);
        settle();
        assertEquals(1, mail.size());
        relay.inSight(true);
        assertEquals("[131, 17:7]", page.toString());   // as the answer it still waits for
        assertTrue(mail.isEmpty());
    }

    @Test public void survivesTheEndOfThePage() {
        connected();
        pageSends(4);
        relay.inSight(false);
        relay.pageGone();
        settle();
        message(1); settle();
        assertEquals("[]", page.toString());
        relay.inSight(true);                          // a new page
        relay.claim();
        pageSends(22, 9); settle();
        pageSends(10);
        assertEquals("[13, 17:1]", page.toString());
    }

    @Test public void aNewPageNeverGetsTheAnswerOfTheOldOne() {
        connected();
        pageSends(4);
        relay.pageGone();
        relay.claim();
        pageSends(22, 9);
        assertEquals("[4]", asked.toString());
        settle();
        assertEquals("[13]", page.toString());
    }

    @Test public void comesBackByItself() {
        connected();
        pageSends(22, 9); settle();
        pageSends(1, 9, 9); settle();
        relay.inSight(false); settle();
        page.clear();
        relay.lost();
        assertEquals("[]", page.toString());
        asked.clear();
        waiting.add(new byte[]{17, 3});
        relay.up(false); settle();
        assertEquals("[22, 1, 10, 20, 10]", asked.toString());   // introduces itself as wadamesh did
        assertEquals(9, relay.query[1]);
        relay.inSight(true);
        assertEquals("[131]", page.toString());       // and the page never knew
    }

    @Test public void aLinkThatIsStillGoneIsToldOnReturn() {
        connected();
        relay.inSight(false); settle();
        relay.lost();
        relay.inSight(true);
        assertEquals("[lost]", page.toString());
        assertFalse(relay.isClaimed());
        pageSends(4);
        assertEquals(1, failures);
    }

    @Test public void inSightALossIsToldAtOnce() {
        connected();
        relay.lost();
        assertEquals("[lost]", page.toString());
    }

    @Test public void aRadioThatDoesNotAnswerBlocksNothing() {
        connected();
        deaf = true;
        pageSends(19);                                // a restart: it has no answer
        relay.inSight(false);
        assertEquals("[19]", asked.toString());
        deaf = false;
        pass(Relay.ANSWER_MS + 100);
        settle();
        assertEquals("[19, 10, 20]", asked.toString());
        deaf = true;
        message(1);
        relay.inSight(true);
        pageSends(4);
        assertEquals(4, asked.size());                // held behind ours
        pass(Relay.ANSWER_MS + 100);
        assertEquals(4, (int) asked.get(4));
    }

    @Test public void newsWaitsForThePageButRawPacketsDoNot() {
        connected();
        relay.inSight(false); settle();
        relay.received(new byte[]{(byte) 0x80, 1});
        relay.received(new byte[]{(byte) 0x88, 1});
        relay.inSight(true);
        assertEquals("[128:1]", page.toString());
    }

    @Test public void aMessagePushedUnaskedIsKeptToo() {
        connected();
        relay.inSight(false); settle();
        relay.received(new byte[]{17, 5});
        assertEquals(1, mail.size());
    }

    @Test public void theBatteryIsAskedNowAndThen() {
        connected();
        relay.inSight(false); settle();
        asked.clear();
        relay.received(new byte[]{(byte) 0x88, 1}); settle();
        assertEquals("[]", asked.toString());
        now += Relay.BATTERY_MS + 1;
        relay.received(new byte[]{(byte) 0x88, 1}); settle();
        assertEquals("[20]", asked.toString());
    }

    @Test public void theLastMessageStaysOnTheDiskUntilThePageHasSavedIt() {
        connected();
        relay.inSight(false); settle();
        message(3); settle();
        relay.inSight(true);
        pageSends(10);
        assertTrue(mail.isEmpty());
        pass(5000);
        assertEquals(1, reopened().size());
        pass(5001);
        assertEquals(0, reopened().size());
    }

    private Mail reopened() {
        Mail m = new Mail(dir.getRoot());
        m.open("ble A");
        return m;
    }

    @Test public void halfAMessageAtTheEndHurtsNoOther() throws java.io.IOException {
        mail.add(new byte[]{17, 1});
        java.io.File f = dir.getRoot().listFiles()[0];
        java.nio.file.Files.write(f.toPath(), new byte[]{9, 0, 17}, java.nio.file.StandardOpenOption.APPEND);
        Mail again = reopened();
        assertEquals(1, again.size());
        again.add(new byte[]{17, 2});
        again = reopened();
        assertEquals(2, again.size());
        again.take();
        assertEquals(2, again.take()[1]);
    }

    @Test public void onAQuietMeshTheHourlyTickAsksForTheBattery() {
        connected();
        relay.inSight(false); settle();
        asked.clear();
        relay.tick(); settle();
        assertEquals("[]", asked.toString());
        now += Relay.BATTERY_MS + 1;
        relay.tick(); settle();
        assertEquals("[20]", asked.toString());
    }

    @Test public void theMailSurvivesARestart() {
        for (int i = 0; i < 60; i++) mail.add(new byte[]{17, (byte) i});
        for (int i = 0; i < 30; i++) assertEquals(i, mail.take()[1]);
        Mail again = new Mail(dir.getRoot());
        again.open("ble A");
        assertTrue(again.size() >= 30 && again.size() <= 60);   // one too many is known to wadamesh; one too few is lost
        byte[] last = null;
        while (!again.isEmpty()) last = again.take();
        assertEquals(59, last[1]);
        again.tidy();
        again.open("ble B");
        assertTrue(again.isEmpty());
        again.open("ble A");
        assertTrue(again.isEmpty());
        for (int i = 0; i < 510; i++) again.add(new byte[]{17, (byte) i});
        assertEquals(500, again.size());
    }
}