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
    private boolean refuses;           // it takes no direct messages
    private final List<Boolean> sent = new ArrayList<>();
    private byte[] self = {5};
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
            case 1: answers.add(self); break;
            case 10: answers.add(waiting.isEmpty() ? new byte[]{10} : waiting.remove()); break;
            case 20: answers.add(new byte[]{12, 0, 15}); break;
            case 22: answers.add(new byte[]{13}); break;
            case 2: answers.add(refuses ? new byte[]{1, 2} : new byte[]{6, 0, 1, 2, 3, 4, 0, 0, 0, 0}); break;
            case 4: answers.add(new byte[]{2, 1, 0, 0, 0}); answers.add(new byte[40]); answers.getLast()[0] = 3; answers.add(new byte[]{4, 9, 0, 0, 0}); break;
            case 5: answers.add(new byte[]{9, 0, 0, 0, 0}); break;
            case 31: answers.add(channel(f[1], f[1] == 2 ? "#hiking" : "")); break;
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

    private static byte[] channel(int index, String name) {
        byte[] f = new byte[50];
        f[0] = 18;
        f[1] = (byte) index;
        for (int i = 0; i < name.length(); i++) f[2 + i] = (byte) name.charAt(i);
        return f;
    }

    private void text(String channel, int... b) {
        byte[] f = new byte[20];
        for (int i = 0; i < b.length; i++) f[i] = (byte) b[i];
        relay.text(f, channel, sent::add);
    }

    @Test public void aTextOfOurOwnGoesOutWithoutThePage() {
        relay.up(false); settle();
        asked.clear();
        text(null, 2); settle();
        assertEquals("[2]", asked.toString());
        assertEquals("[true]", sent.toString());
        refuses = true;
        text(null, 2); settle();
        assertEquals("[true, false]", sent.toString());
        assertEquals("[]", page.toString());
    }

    @Test public void aChannelIsAskedForItsNameFirst() {
        relay.up(false); settle();
        asked.clear();
        text("#hiking", 3, 0, 2); settle();
        assertEquals("[31, 3]", asked.toString());
        text("#hiking", 3, 0, 1); settle();            // that number belongs to another one now
        assertEquals("[31, 3, 31]", asked.toString());
        assertEquals("[true, false]", sent.toString());
    }

    @Test public void aTextWaitsForTheLinkButNotForever() {
        text(null, 2);
        pass(Relay.REACH_MS - 1000);
        assertEquals("[]", sent.toString());
        relay.up(false); settle();
        assertEquals("[true]", sent.toString());
        assertEquals(22, (int) asked.get(0));          // after the radio was greeted
        relay.lost();
        text(null, 2);
        pass(Relay.REACH_MS);
        assertEquals("[true, false]", sent.toString());
    }

    @Test public void aTextWithoutAnAnswerOrALinkFails() {
        relay.up(false); settle();
        deaf = true;
        text(null, 2);
        pass(Relay.ANSWER_MS);
        assertEquals("[false]", sent.toString());
        text(null, 2);
        relay.lost();
        assertEquals("[false, false]", sent.toString());
    }

    @Test public void aTextAndThePageTakeTurns() {
        connected();
        pageSends(22, 9); settle();
        text(null, 2);
        pageSends(10);                                 // waits for ours
        settle();
        assertEquals("[22, 2, 10]", asked.toString());
        assertEquals("[13, 10]", page.toString());     // the answer to ours is not the page's
        assertEquals("[true]", sent.toString());
    }

    @Test public void contactsForOurOwnScreensStayOffThePage() {
        connected();
        pageSends(22, 9); settle();
        relay.inSight(false); settle();
        page.clear(); asked.clear();
        relay.sync(7); settle();
        assertEquals("[5, 31, 31, 31, 31, 31, 31, 31, 31, 4]", asked.toString());
        relay.sync(7); settle();                       // once is enough for a while
        assertEquals(10, asked.size());
        relay.inSight(true); settle();
        assertFalse(page.toString(), page.contains("3:0"));
    }

    private static byte[] selfOf(int key) {
        byte[] f = new byte[60];
        f[0] = 5;
        for (int i = 4; i < 36; i++) f[i] = (byte) key;
        return f;
    }
    /** Plugged in, or in range, while nobody looks. */
    private void link(String address, int key) {
        relay.lost();
        self = selfOf(key);
        mail.open(address);
        relay.up(false); settle();
    }

    @Test public void aRadioFindsItsMailAtAnotherUsbAddress() {
        link("usb 1", 1);
        message(1); message(2); settle();
        link("usb 2", 1);
        assertEquals(2, mail.size());
        link("usb 1", 2);                             // another radio at the old address
        assertEquals(0, mail.size());
        message(3); settle();
        link("ble A", 1);                             // and the first one without its cable
        assertEquals(2, mail.size());
        assertEquals(1, mail.peek()[1]);
        link("usb 1", 2);
        assertEquals(1, mail.size());
        assertEquals(3, mail.peek()[1]);
    }

    @Test public void mailKeptUnderAnAddressMovesToItsRadio() {
        mail.add(new byte[]{17, 7});                  // 0.7.0 had only "ble A"
        link("ble A", 1);
        assertEquals(1, mail.size());
        mail = new Mail(dir.getRoot());
        mail.open("ble A");
        assertEquals(0, mail.size());
        mail.belongsTo("010101010101010101010101");
        assertEquals(1, mail.size());
        assertEquals(1, dir.getRoot().list().length);
    }

    @Test public void aBluetoothRadioKeepsItsMailboxWhileItComesAndGoes() {
        link("ble A", 1);
        message(1); message(2); settle();
        relay.lost();
        mail.open("ble A");                           // it has not said yet who it is
        assertEquals(2, mail.size());
        mail.take();
        link("ble A", 1);
        assertEquals(1, mail.size());                 // what the page has is not handed out again
    }

    @Test public void oneCommandAtATime() {
        connected();
        pageSends(7);                                 // the page waits for this answer...
        relay.inSight(false);
        message(1);
        assertEquals("[7]", asked.toString());        // ...so nothing of ours is sent yet
        settle();
        assertEquals("[7, 10, 20]", asked.subList(0, 3).toString());
        relay.inSight(true);
        assertEquals("0", page.get(0));               // and it still gets it
        assertEquals("131", page.get(1));
    }

    @Test public void thePagesCommandWaitsForOurs() {
        connected();
        relay.inSight(false);                         // ours is on its way
        relay.inSight(true);
        pageSends(7);
        assertEquals("[10]", asked.toString());
        settle();
        assertEquals("[10, 7]", asked.toString());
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

    private static byte[] direct(int from) { byte[] f = new byte[20]; f[0] = 16; f[4] = (byte) from; return f; }
    private static byte[] contact(int who) { byte[] f = new byte[40]; f[0] = 3; f[1] = (byte) who; return f; }
    private static byte[] heard(int header) { return new byte[]{(byte) 0x88, 0, 0, (byte) header}; }

    @Test public void aMessageNobodyToldOfIsFound() {
        connected();
        waiting.add(new byte[]{17, 1});               // the radio was too busy to say so
        pass(Relay.LOOK_MS / 2); settle();
        assertEquals("[]", page.toString());
        pass(Relay.LOOK_MS / 2); settle();
        assertEquals("[131]", page.toString());
        pageSends(10);
        assertEquals("[131, 17:1]", page.toString());
        waiting.add(new byte[]{17, 2});
        pass(Relay.LOOK_MS); settle();                // and it goes on looking
        pageSends(10);
        assertEquals("[131, 17:1, 131, 17:2]", page.toString());
    }

    @Test public void itIsFoundHalfAMinuteAfterTheLastQuestion() {
        connected();
        pass(Relay.LOOK_MS / 3); pageSends(10); settle();
        page.clear();
        waiting.add(new byte[]{17, 1});
        pass(Relay.LOOK_MS * 2 / 3); settle();
        assertEquals("[]", page.toString());
        pass(Relay.LOOK_MS / 3); settle();
        assertEquals("[131]", page.toString());
    }

    @Test public void outOfSightItLooksWhenPeopleTalkOnceAMinute() {
        connected();
        relay.inSight(false); settle();
        asked.clear();
        waiting.add(new byte[]{17, 1});
        relay.received(heard(0x15)); settle();
        assertEquals("[]", asked.toString());         // just looked
        now += Relay.LOOK_AWAY_MS;
        relay.received(heard(0x11)); settle();
        assertEquals("[]", asked.toString());         // an advert
        relay.received(heard(0x15)); settle();
        assertEquals("[10, 10]", asked.toString());
        assertEquals(1, mail.size());
        relay.received(heard(0x09)); settle();
        assertEquals(2, asked.size());
    }

    @Test public void aPageThatStoppedAskingIsToldAgain() {
        connected();
        relay.inSight(false); settle();
        message(1); message(2); settle();
        relay.inSight(true);
        pageSends(10);
        assertEquals("[131, 17:1]", page.toString());
        pass(Relay.LOOK_MS);
        assertEquals("[131, 17:1, 131]", page.toString());
    }

    @Test public void whatWadameshDoesNotKnowHoldsNothingUp() {
        connected();
        waiting.add(new byte[]{27, 1}); waiting.add(new byte[]{27, 2}); waiting.add(new byte[]{17, 3});
        pageSends(10); settle();
        assertEquals("[17:3]", page.toString());
        assertEquals(1, replies);
        relay.inSight(false); settle();
        waiting.add(new byte[]{27, 4}); message(5); settle();
        assertEquals(1, mail.size());
        assertEquals(5, mail.peek()[1]);
    }

    @Test public void aMessageFromAStrangerWaitsUntilThePageHasReadTheContacts() {
        connected();
        relay.received(contact(1));
        waiting.add(direct(1)); pageSends(10); settle();
        assertEquals("[3:1, 16:0]", page.toString());
        page.clear();
        waiting.add(direct(2)); pageSends(10); settle();
        assertEquals("[lost]", page.toString());      // the page connects again
        assertEquals(1, mail.size());
        relay.claim();
        relay.received(contact(1)); relay.received(contact(2));
        pageSends(10);
        assertEquals("[lost, 3:1, 3:2, 16:0]", page.toString());
        page.clear();
        waiting.add(direct(3)); pageSends(10); settle();
        relay.claim();
        pageSends(10);                                // not among them even now: once is enough
        assertEquals("[lost, 16:0]", page.toString());
    }

    @Test public void soDoesOneThatCameWhileThePageWasAway() {
        connected();
        relay.inSight(false); settle();
        waiting.add(direct(4)); relay.received(new byte[]{(byte) 0x83}); settle();
        relay.inSight(true);
        pageSends(10);
        assertEquals("[131, lost]", page.toString());
        relay.claim();
        relay.received(contact(4));
        pageSends(10);
        assertEquals("[131, lost, 3:4, 16:0]", page.toString());
        assertTrue(mail.isEmpty());
    }

    @Test public void whatIsOnThePhoneShowsWithoutTheRadio() {
        connected();
        relay.received(contact(1));
        relay.inSight(false); settle();
        page.clear();
        waiting.add(direct(1)); waiting.add(direct(2)); message(3); settle();
        relay.lost();
        relay.inSight(true);
        assertEquals("[16:0, lost]", page.toString());   // the next one is from somebody new
        assertEquals(2, mail.size());
        assertFalse(relay.isClaimed());
    }

    @Test public void aContactThePageAddedItselfIsNoStranger() {
        connected();
        byte[] add = contact(6); add[0] = 9;
        relay.send(add, reply); settle();
        waiting.add(direct(6)); pageSends(10); settle();
        assertEquals("[0, 16:0]", page.toString());
    }

    @Test public void whatComesWhileThePageLeavesIsForTheNextOne() {
        connected();
        message(1);
        pageSends(10);                                // the page starts over before the answer is there
        relay.pageGone(); settle();
        message(2); settle();
        pageSends(10);                                // it still runs for a moment
        assertEquals("[131]", page.toString());
        assertEquals(2, mail.size());
        relay.claim();
        pageSends(10); pageSends(10);
        assertEquals("[131, 17:1, 17:2]", page.toString());
    }

    @Test public void theSameNewsIsKeptOnce() {
        connected();
        relay.inSight(false); settle();
        for (int i = 0; i < 500; i++) relay.received(new byte[]{(byte) 0x80, (byte) (i % 5)});
        relay.received(new byte[]{(byte) 0x81, 9});
        relay.received(new byte[]{(byte) 0x82, 1});   // a receipt: two of them are two
        relay.received(new byte[]{(byte) 0x82, 1});
        relay.inSight(true);
        assertEquals("[128:0, 128:1, 128:2, 128:3, 128:4, 129:9, 130:1, 130:1]", page.toString());
    }

    @Test public void waitsLongerForARadioThatComesAndGoes() {
        assertEquals(0, Radio.triesAfter(60000, 6));   // it was a good link: try again at once
        assertEquals(2, Radio.triesAfter(3000, 2));
        assertEquals(3, Radio.triesAfter(3000, 9));    // 8 s and no more
    }

    @Test public void looksForTheInternetLessAndLessOften() {
        assertEquals(5000, Net.waitMs(1, true));
        assertEquals(15000, Net.waitMs(2, true));
        assertEquals(60000, Net.waitMs(50, true));
        assertEquals(60000, Net.waitMs(1, false));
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
        assertEquals("[10]", asked.toString());       // and for messages that nobody told it of
        now += Relay.BATTERY_MS + 1;
        relay.tick(); settle();
        assertEquals("[10, 10, 20]", asked.toString());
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