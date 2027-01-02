// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Frames built from MeshCore's own layouts; keys are made up and signatures are zero. */
public class MeshDataTest {
    static final long T = 1780000000L;                 // the radio's and the senders' clock in these frames
    static final long NOW = 1790000000000L;            // the phone's clock, ms: far from T on purpose
    static final String SELF = "050116166dc86565e0c372fb9069a1fb881496ae772754bc453937ccb96a79a2a0b29404501a1f03909d4a0000010000f2440d0024f4000008054d6f636b204e6f6465";
    static final String DEVICE = "0d0ac8080000000037204a756e203230323600004d6f636b20426f617264000000000000000000000000000000000000000000000000000000000000762d6d6f636b00000000000000000000000000000000";
    static final String REPEATER_KEY = "8b06d599e4a448078e877cb5f0633f4a0adebce499d9846b8a5ac81af97c72fa";
    static final String CONTACT = "03" + REPEATER_KEY + "020000" + zeros(64) + "4d6f636b205265706561746572" + zeros(19) + "9ca4186a808f1f03f0874b0000a5186a";
    static final String FAR = "8a56b1cee380411774742203ade4f5ce3cfc131185f1cad52d54bc94a26e6c3db50200ff" + zeros(64) + "46617220536f757468" + zeros(23) + "e088186ae062fbfd7c99d0fb00a5186a";
    static final String ADVERT_LOG = "88eca1103412000042ab01cd02" + REPEATER_KEY + "9ca4186a" + zeros(64) + "92808f1f03f0874b004d6f636b205265706561746572";

    static String zeros(int bytes) { return new String(new char[bytes]).replace("\0", "00"); }
    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return b;
    }
    static String hex(byte[] b) { return new Frame(b).hex(0, b.length); }
    static String le32(long v) { return String.format("%02x%02x%02x%02x", v & 255, v >> 8 & 255, v >> 16 & 255, v >> 24 & 255); }
    static String utf8(String s) { return hex(s.getBytes(StandardCharsets.UTF_8)); }

    private final MeshData d = new MeshData();
    private int in(String frame) { return d.in(hex(frame), NOW); }
    private int in(String frame, long now) { return d.in(hex(frame), now); }
    private void out(String frame) { d.out(hex(frame)); }

    @Test public void readsTheRadioItself() {
        assertEquals(MeshData.STATUS | MeshData.NODES, in(SELF));
        assertTrue(d.key.startsWith("6dc86565e0c3"));
        assertEquals("Mock Node", d.name);
        assertEquals(52370000, d.lat);
        assertEquals(4890000, d.lon);
        assertEquals(22, d.power);
        assertEquals(869618, d.freqKhz);
        assertEquals(62500, d.bandwidthHz);
        assertEquals(8, d.sf);
        assertEquals(5, d.cr);
        assertEquals(MeshData.STATUS, in(DEVICE));
        assertEquals("Mock Board", d.board);
        assertEquals("v-mock", d.firmware);
        assertEquals(MeshData.STATUS, in("0c04100a00000064000000"));
        assertEquals(4100, d.millivolts);
        assertEquals(91, d.batteryPercent());
        assertEquals(NOW, d.batteryAt);
    }

    @Test public void noBatteryIsNotZeroPercent() {
        in("0c0000");
        assertEquals(MeshData.UNKNOWN, d.batteryPercent());
    }

    @Test public void readsContactsAndWhenTheRadioHeardThem() {
        in("09" + le32(T + 3600));   // the radio's clock: an hour after the contact's last sign of life
        assertEquals(MeshData.NODES, in(CONTACT));
        MeshData.Node n = d.nodes.get(REPEATER_KEY);
        assertEquals("Mock Repeater", n.name);
        assertEquals(MeshData.REPEATER, n.type);
        assertEquals(52400000, n.lat);
        assertEquals(4950000, n.lon);
        assertEquals(0, n.hops);
        assertTrue(n.contact);
        assertEquals(NOW - 3600000, n.heard);
    }

    @Test public void anUnsetClockGivesNoAge() {
        in("09" + le32(1715770351L - 100000000L));
        in(CONTACT);
        assertEquals(0, d.nodes.get(REPEATER_KEY).heard);
        in("80" + REPEATER_KEY);
        assertEquals(NOW, d.nodes.get(REPEATER_KEY).heard);
    }

    @Test public void aClockThatStartedOverGivesNoAge() {   // MeshCore starts at 1715770351, long before this contact
        in("09" + le32(1715770351L));
        in(CONTACT);
        assertEquals(0, d.nodes.get(REPEATER_KEY).heard);
    }

    @Test public void countsPacketsByTheHour() throws Exception {
        long hour = NOW / 3600000;
        in("80" + REPEATER_KEY);                       // heard, but no packet of its own
        assertEquals(0, (int) d.traffic.get(hour));
        assertEquals(MeshData.TRAFFIC | MeshData.NODES, in(ADVERT_LOG));
        assertEquals(MeshData.TRAFFIC, in("8818b01501ab11dead" + zeros(16)));
        in("8818b01501ab11dead" + zeros(16), NOW + 2 * 3600000);
        assertEquals(2, (int) d.traffic.get(hour));
        assertFalse(d.traffic.containsKey(hour + 1));   // nobody listened
        for (int i = 3; i < 90; i++) in("0c0410", NOW + i * 3600000L);
        assertEquals(48, d.traffic.size());
        MeshData back = MeshData.fromJson(new JSONObject(d.toJson().toString()));
        assertEquals(d.traffic, back.traffic);
        assertEquals(87, back.battery.size());
        assertEquals(4100, back.battery.get(0)[1]);
    }

    @Test public void readingsCloseTogetherAreOne() {
        in("0c0410");
        in("0c0310", NOW + 60000);
        assertEquals(1, d.battery.size());
        assertEquals(4099, d.battery.get(0)[1]);
    }

    @Test public void readingsInStepsAddUp() {
        for (int i = 0; i < 20; i++) in("0c0410", NOW + i * 600000L);
        assertEquals(10, d.battery.size());
    }

    @Test public void aRepeatersCopyDoesNotHideANeighbor() {
        in(CONTACT);
        in("8818b01100" + ADVERT_LOG.substring(26), NOW);
        in(ADVERT_LOG, NOW + 1500);      // the same advert, with hops
        assertEquals(1, d.bySignal(NOW).size());
        in(ADVERT_LOG.replace(REPEATER_KEY + "9c", REPEATER_KEY + "9d"), NOW + 3600000);   // a later one, only through repeaters
        assertEquals(0, d.bySignal(NOW).size());
    }

    @Test public void listsWhoWasHeardAndHowWell() {
        in(CONTACT);
        in("8a" + CONTACT.substring(2), NOW);
        assertEquals(0, d.bySignal(0).size());          // heard, but how well is not known
        in("8818b01100" + ADVERT_LOG.substring(26), NOW + 1000);
        in(FAR, NOW + 2000);
        assertEquals("Far South", d.byTime().get(0).name);
        assertEquals(2, d.byTime().size());
        assertEquals("Mock Repeater", d.bySignal(NOW).get(0).name);
        assertEquals(0, d.bySignal(NOW + 1001).size());
    }

    @Test public void knowsWhichChatAMessageBelongsTo() {
        MeshData.Message m = new MeshData.Message();
        m.channel = 3;
        m.title = "Hiking";
        assertEquals("c:Hiking", d.chatOf(m));
        m.channel = -1;
        m.peer = "aabbccddeeff";
        assertEquals("p:aabbccddeeff", d.chatOf(m));
        m.room = "112233445566";
        assertEquals("p:112233445566", d.chatOf(m));
        assertEquals("Hiking", d.chatName("c:Hiking"));
    }

    @Test public void remembersForADayBetweenWhomPacketsWent() throws Exception {
        String a = "aa" + zeros(31), b = "bb" + zeros(31), ab = MeshData.line(a, b), bMe = MeshData.line(b, MeshData.ME);
        knows(a, "A", MeshData.REPEATER);
        knows(b, "B", MeshData.REPEATER);
        in("8814b01502aabb11dead", NOW);                       // A, B, this radio
        assertEquals(2, d.lines.size());
        assertEquals(NOW, (long) d.lines.get(ab));
        in("8814b01502bbaa11dead", NOW + 1000);                // the other way round: the same line
        assertEquals(NOW + 1000, (long) d.lines.get(ab));
        assertEquals(NOW, (long) d.lines.get(bMe));
        in("8814b01502abbb11dead", NOW + 2000);                // from one it does not know
        assertEquals(3, d.lines.size());
        assertEquals(d.lines, MeshData.fromJson(new JSONObject(json())).lines);
        in("8814b0150011dead", NOW + 86400000L + 1500);
        assertEquals("[" + bMe + "]", d.lines.keySet().toString());
    }

    private void knows(String key, String name, int type) {
        MeshData.Node n = new MeshData.Node(key);
        n.name = name;
        n.type = type;
        n.contact = true;
        d.nodes.put(key, n);
    }

    @Test public void whatIsWrittenHereIsTheMessageThatTheRadioTakes() {
        knows("aa11aa11aa11ff", "Ben", 1);
        knows("bb11aa11aa11ff", "Hilltop", 2);          // a repeater has no chat
        knows("dd11aa11aa11ff", "Ana", 1);
        d.channels.put(0, "Public");
        d.channels.put(3, "#hiking");
        d.name = "Zoë";
        assertEquals("[c:Public, c:#hiking, p:dd11aa11aa11, p:aa11aa11aa11]", d.chats().toString());
        MeshData.Message m = d.write("c:#hiking", "hi", T);
        assertEquals("030003" + le32(T) + "6869", hex(MeshData.command(m)));
        out(hex(MeshData.command(m)));
        assertEquals(MeshData.MESSAGES, in("00"));
        assertEquals(m.id(), d.fresh.id());             // so it is not there twice
        m = d.write("p:aa11aa11aa11", "hé", T);
        assertEquals("020000" + le32(T) + "aa11aa11aa11" + "68c3a9", hex(MeshData.command(m)));
        out(hex(MeshData.command(m)));
        in("0600" + le32(7) + le32(5000));
        assertEquals(m.id(), d.fresh.id());
        assertEquals("p:aa11aa11aa11", d.chatOf(d.fresh));
        assertNull(d.write("c:#gone", "hi", T));
        assertNull(d.write("p:ee11aa11aa11", "hi", T));
        assertEquals(160, d.room("p:aa11aa11aa11"));
        assertEquals(160 - 4 - 2, d.room("c:Public"));   // "Zoë: " goes with it
        assertTrue(d.forget("c:#hiking"));
        assertEquals(1, d.messages.size());
    }

    @Test public void onlyNewerContactsAreAskedFor() {
        out("04");
        in("02" + le32(0)); in("04" + le32(500));
        assertEquals(500, d.contactsAt);
        out("04" + le32(500));
        in("02" + le32(0)); in("04" + le32(0));          // none
        assertEquals(500, d.contactsAt);
    }

    @Test public void anOlderListNeverMakesANodeOlder() {
        in("80" + REPEATER_KEY);
        in("09" + le32(T + 3600));
        in(CONTACT);
        assertEquals(NOW, d.nodes.get(REPEATER_KEY).heard);
    }

    @Test public void southAndWestAreNegative() {
        assertEquals(MeshData.NODES, in(FAR));
        MeshData.Node n = d.nodes.values().iterator().next();
        assertEquals("Far South", n.name);
        assertEquals(-33856800, n.lat);
        assertEquals(-70215300, n.lon);
        assertEquals(MeshData.UNKNOWN, n.hops);
        assertFalse(n.contact);
        assertEquals(NOW, n.heard);
    }

    @Test public void noPositionIsNotTheGulfOfGuinea() {
        in(CONTACT.replace("808f1f03f0874b00", "0000000000000000"));
        assertFalse(d.nodes.get(REPEATER_KEY).placed());
        in(CONTACT.replace("808f1f03f0874b00", "ffffff7fffffff7f"));   // outside the globe
        assertFalse(d.nodes.get(REPEATER_KEY).placed());
    }

    @Test public void rawAdvertsOnlyRefreshKnownNodes() {
        assertEquals(MeshData.TRAFFIC, in(ADVERT_LOG));
        assertTrue(d.nodes.isEmpty());
        // ...but tell how far the node is when the radio's own notice follows at once
        in("8a" + CONTACT.substring(2), NOW + 100);
        assertEquals(2, d.nodes.get(REPEATER_KEY).hops);
        assertTrue(Float.isNaN(d.nodes.get(REPEATER_KEY).snr));   // -5 dB is the last repeater's, not this node's
        // straight from the node: header 11 = advert, flood; path length 0
        assertEquals(MeshData.NODES | MeshData.TRAFFIC, in("8818b01100" + ADVERT_LOG.substring(26), NOW + 60000));
        assertEquals(0, d.nodes.get(REPEATER_KEY).hops);
        assertEquals(6f, d.nodes.get(REPEATER_KEY).snr, 0);
        assertEquals(NOW + 60000, d.nodes.get(REPEATER_KEY).heard);
        // a group text and a cut-off advert change nothing
        assertEquals(MeshData.TRAFFIC, in("8818b01501ab11dead" + zeros(16)));
        assertEquals(MeshData.TRAFFIC, in(ADVERT_LOG.substring(0, 120)));
    }

    /** R: the repeater, ?: not known. */
    private String way() { return String.join(">", d.trail()).replace(REPEATER_KEY, "R").replaceAll("^$|^(?=>)|(?<=>)(?=>|$)", "?"); }

    @Test public void knowsTheWayAPacketTook() {
        in(ADVERT_LOG);
        assertEquals("?>?", way());                   // two repeaters it does not know, nor the sender
        in(CONTACT);
        in(ADVERT_LOG);
        assertEquals("R>?>?", way());
        in("8818b01100" + ADVERT_LOG.substring(26));
        assertEquals("R", way());                     // straight from it
        // a group text to all: it does not say who wrote it
        in("8818b01502ab8b11dead" + zeros(16));
        assertEquals("?>R", way());
        in("8818b015028bab11dead" + zeros(16));
        assertEquals("R>?", way());
        in("8818b015418b0611dead" + zeros(16));       // two bytes for each
        assertEquals("R", way());
        in("8818b016018b11dead" + zeros(16));         // along a route: what is listed is still to come
        assertEquals("?", way());
        in("8818b0150011dead" + zeros(16));           // straight from somebody
        assertEquals("?", way());
        MeshData.Node twin = new MeshData.Node("8b" + zeros(31));
        twin.type = MeshData.REPEATER;
        d.nodes.put(twin.key, twin);
        in("8818b015018b11dead" + zeros(16));
        assertEquals("?", way());                     // it may be either
        in("8818b015");                               // cut off
        assertEquals("?", way());
    }

    @Test public void theRadioItselfAndTheConsoleAreNotNodes() {
        in(SELF);
        in("80" + d.key);
        in("80" + "4d455348434d" + zeros(26));
        in("03" + "4d455348434d" + zeros(26) + CONTACT.substring(66));
        assertTrue(d.nodes.isEmpty());
        assertEquals(0, in("10180000" + "4d455348434d" + "0000" + le32(T) + utf8("wifi password is hunter2")));
        out("020000" + le32(T) + "4d455348434d" + utf8("set wifi.password hunter2"));
        assertEquals(0, in("0601" + zeros(8)));
        assertTrue(d.messages.isEmpty());
    }

    @Test public void onlyAWholeListRemovesContacts() {
        in(CONTACT);
        in(FAR);
        out("04" + le32(T));   // changes since T
        in("02" + le32(1)); in("04" + le32(0));
        assertEquals(2, d.nodes.size());
        out("04");             // everything, but one contact went missing on the way
        in("02" + le32(1)); in("04" + le32(0));
        assertEquals(2, d.nodes.size());
        out("04");             // everything, and there is nothing
        in("02" + le32(0)); in("04" + le32(0));
        assertNull(d.nodes.get(REPEATER_KEY));
        assertEquals(1, d.nodes.size());   // overheard, never a contact
    }

    @Test public void deletedContactsGo() {
        in(CONTACT);
        in("8f" + REPEATER_KEY);
        assertTrue(d.nodes.isEmpty());
        in(CONTACT);
        out("0f" + REPEATER_KEY);
        in("01");              // refused
        assertEquals(1, d.nodes.size());
        out("0f" + REPEATER_KEY);
        in("00");
        assertTrue(d.nodes.isEmpty());
    }

    @Test public void readsDirectMessagesOldAndNew() {
        assertEquals(MeshData.MESSAGES, in("101c00003bc51062973c020000a5186a" + utf8("hello from the mock (waiting)")));
        assertEquals(MeshData.MESSAGES, in("073bc51062973c010000a5186a6f6c6420666f726d6174"));
        assertEquals("hello from the mock (waiting)", d.messages.get(0).text);
        assertEquals("3bc51062973c", d.messages.get(0).peer);
        assertEquals(T * 1000, d.messages.get(0).sent);
        assertEquals("old format", d.messages.get(1).text);
        assertEquals("3bc51062", d.nameOf("3bc51062973c"));
        in("80" + "3bc51062973c" + zeros(26));
        assertEquals("3bc51062", d.nameOf("3bc51062973c"));   // known, but still without a name
        assertEquals(0, in("101c00003bc51062973c020100a5186a" + utf8("admin reply")));
        assertEquals(0, in("101c00003bc51062973c020300a5186a" + utf8("admin command")));
    }

    @Test public void readsRoomPosts() {
        in("10f60000323c6027f7f3ff0200a5186acd9fb1e1636166c3a92061742038");
        MeshData.Message m = d.messages.get(0);
        assertEquals("caf\u00e9 at 8", m.text);
        assertEquals("323c6027f7f3", m.room);
        assertEquals("cd9fb1e1", m.peer);
    }

    @Test public void readsChannelMessages() {
        in("1201237761646174657374004a554e4b555555555555555555555555555555555555000102030405060708090a0b0c0d0e0f");
        assertEquals("#wadatest", d.channelTitle(1));
        in("1114000001420000a5186a426f623a207365653a20687474703a2f2f78");
        in("0800000000a5186a426f623a206869");
        assertEquals("Bob", d.messages.get(0).who);
        assertEquals("see: http://x", d.messages.get(0).text);
        assertEquals(1, d.messages.get(0).channel);
        assertEquals("hi", d.messages.get(1).text);
        assertEquals("Channel 0", d.channelTitle(0));
        assertFalse(json().contains("000102030405"));   // the channel's key is not kept
    }

    @Test public void oldMessagesKeepTheNameOfTheirChannel() throws Exception {
        in("1201" + utf8("Family") + zeros(26) + zeros(16));
        in("1114000001420000a5186a426f623a206869");
        out("2001" + utf8("Public") + zeros(26) + zeros(16)); in("00");   // the slot goes to another channel
        assertEquals("Family", d.where(d.messages.get(0)));
        assertEquals("Family", MeshData.fromJson(new JSONObject(json())).where(d.messages.get(0)));
        in("1114000002420000a5186a426f623a206869");
        assertEquals("Channel 2", d.where(d.messages.get(1)));
    }

    @Test public void endlessNewNodesDoNotFillThePhone() {
        for (int i = 0; i < 3000; i++) in("80" + le32(i) + "01" + zeros(27), NOW + i);
        assertTrue(d.nodes.size() <= 1000);
        assertTrue(d.nodes.containsKey(le32(2999) + "01" + zeros(27)));
    }

    @Test public void saysWhichMessageIsNew() {
        in("1114000001420001a5186a426f623a206869");
        assertEquals("hi", d.fresh.text);
        in("1114000001420001a5186a426f623a206869");   // the same one again
        assertNull(d.fresh);
        in("101c00003bc51062973c020000a5186a" + utf8("hello"));
        assertEquals("hello", d.fresh.text);
        in("80" + REPEATER_KEY);                       // something else
        assertNull(d.fresh);
    }

    @Test public void findsTheNewOnesOfAChat() {
        in("1114000001420001a5186a426f623a206869", NOW);
        in("1114000001420002a5186a426f623a206869", NOW + 1000);
        in("101c00003bc51062973c020000a5186a" + utf8("hello"), NOW + 1500);
        in("1114000001420003a5186a426f623a206869", NOW + 2000);
        String chat = d.chatOf(d.messages.get(0));
        assertEquals(3, d.since(chat, NOW, 8).size());
        assertEquals(NOW + 1000, d.since(chat, NOW + 1, 8).get(0).at);
        assertEquals(NOW + 2000, d.since(chat, NOW, 1).get(0).at);   // the last ones
        d.messages.get(3).mine = true;                 // an answer belongs to it
        assertEquals(3, d.since(chat, NOW, 8).size());
        assertTrue(d.since("c:nothing", NOW, 8).isEmpty());
    }

    @Test public void theSameMessageTwiceIsOneMessage() {
        in("1114000001420000a5186a426f623a206869");
        assertEquals(0, in("11ec000001430000a5186a426f623a206869"));   // another path and signal
        assertEquals(0, in("0801420000a5186a426f623a206869"));         // the old format
        assertEquals(1, d.messages.size());
        assertEquals(MeshData.MESSAGES, in("1114000001420001a5186a426f623a206869"));
        assertEquals(2, d.messages.size());
    }

    @Test public void ownMessagesCountOnceTheRadioTookThem() {
        out("02000000a5186acd9fb1e148cc6f6e206d7920776179");
        assertTrue(d.messages.isEmpty());
        assertEquals(MeshData.MESSAGES, in("0601d4c3b2a188130000"));
        assertTrue(d.messages.get(0).mine);
        assertEquals("on my way", d.messages.get(0).text);
        assertEquals("cd9fb1e148cc", d.messages.get(0).peer);
        out("02000100a5186acd9fb1e148cc6f6e206d7920776179");            // sent again: attempt 1
        assertEquals(0, in("0601d4c3b2a188130000"));
        out("03000100a5186a68656c6c6f20616c6c");
        assertEquals(MeshData.MESSAGES, in("00"));
        assertEquals("hello all", d.messages.get(1).text);
        out("03000100a5186a68656c6c6f20616c6d");
        assertEquals(0, in("01"));                                      // refused
        assertEquals(2, d.messages.size());
    }

    @Test public void contactsInBetweenDoNotAnswerACommand() {
        out("03000100a5186a68656c6c6f20616c6c");
        in(CONTACT);
        in("83");
        assertEquals(MeshData.MESSAGES, in("00"));
    }

    @Test public void settingsFollowWhatTheUserChanges() {
        in(SELF);
        out("08" + utf8("New name")); in("00");
        assertEquals("New name", d.name);
        out("0b" + le32(910525) + le32(250000) + "0a05"); in("00");
        assertEquals(910525, d.freqKhz);
        assertEquals(250000, d.bandwidthHz);
        assertEquals(10, d.sf);
        out("0e" + le32(-1000000) + le32(2000000)); in("00");
        assertEquals(-1000000, d.lat);
        out("2001" + utf8("weather") + zeros(25) + zeros(16)); in("00");
        assertEquals("weather", d.channelTitle(1));
    }

    @Test public void survivesAnythingFromTheRadio() {
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < 200000; i++) {
            byte[] b = new byte[r.nextInt(180)];
            r.nextBytes(b);
            if (b.length > 0 && r.nextBoolean()) b[0] = (byte) (r.nextBoolean() ? r.nextInt(30) : 0x80 + r.nextInt(17));
            if (r.nextInt(4) == 0) d.out(b); else d.in(b, NOW + i);
        }
        assertTrue(d.messages.size() <= 40);
        assertTrue(d.nodes.size() <= 1000);
        json();
    }

    @Test public void saysWhenAMessageWasWritten() {
        assertEquals(NOW - 3600000, MeshData.shownTime(NOW, NOW - 3600000));
        assertEquals(NOW, MeshData.shownTime(NOW, NOW + 60000));             // a clock a little fast
        assertEquals(NOW, MeshData.shownTime(NOW, NOW + 86400000L));         // a clock that is wrong
        assertEquals(NOW, MeshData.shownTime(NOW, 0));
    }

    @Test public void comesBackFromItsFile() throws Exception {
        in(SELF); in(DEVICE); in("0c04100a00000064000000"); in("09" + le32(T)); in(CONTACT); in(FAR);
        in("1201237761646174657374004a554e4b555555555555555555555555555555555555000102030405060708090a0b0c0d0e0f");
        in("8818b01100" + ADVERT_LOG.substring(26));
        in("1114000001420000a5186a" + utf8("Bot: 34\u00b0F, dry\nWind: N 5 mph, gusts 7"));
        String s = json();
        MeshData e = MeshData.fromJson(new JSONObject(s));
        assertEquals(new JSONObject(s).toString(), new JSONObject(e.toJson().toString()).toString());
        assertEquals(6f, e.nodes.get(REPEATER_KEY).snr, 0);
        assertEquals(1, e.weather.size());
        MeshData.fromJson(new JSONObject());   // a damaged or older file is not fatal
    }

    private String json() {
        try { return d.toJson().toString(); } catch (org.json.JSONException e) { throw new AssertionError(e); }
    }

    // ---- names and messages come from strangers ----

    @Test public void textCannotPlayTricks() {
        assertEquals("abc txt", new Frame(hex(utf8("abc\u202etxt"))).text(0));
        assertEquals("a b", new Frame(hex("61076200" + "6363")).text(0));
        assertEquals("cut \ufffd", new Frame(hex("63757420c3")).text(0));   // cut inside a letter
    }

    @Test public void anOlderWeatherPostDoesNotReplaceANewerOne() {
        long sent = NOW / 1000;
        String now = "Bot: 34\u00b0F, dry", other = "Bot: 50\u00b0F, dry";
        assertEquals(MeshData.MESSAGES | MeshData.WEATHER, in("08014200" + le32(sent - 600) + utf8(now)));
        assertEquals(MeshData.MESSAGES, in("08014200" + le32(sent - 7200) + utf8(other), NOW + 1000));
        assertEquals("34\u00b0F, dry", d.weather.get("Channel 1").text);
        in("08014200" + le32(sent + 60) + utf8(other), NOW + 90000);
        assertEquals("50\u00b0F, dry", d.weather.get("Channel 1").text);
    }

    @Test public void namesAreOneLine() {
        in(CONTACT.replace("4d6f636b20526570", "4d6f636b0a526570"));
        assertEquals("Mock Repeater", d.nodes.get(REPEATER_KEY).name);
    }

    // ---- the USB stream ----

    private static final String STREAM = "7278203e206f6b0d0a3e01008349202831322920780a3e0b000c04100a00000064000000";

    @Test public void findsFramesInAUsbStream() {
        for (int step = 1; step <= STREAM.length() / 2; step++) {
            List<String> got = new ArrayList<>();
            Deframer f = new Deframer(Deframer.FROM_NODE, b -> got.add(hex(b)));
            byte[] all = hex(STREAM);
            for (int i = 0; i < all.length; i += step) f.add(java.util.Arrays.copyOfRange(all, i, Math.min(all.length, i + step)));
            assertEquals("in pieces of " + step, java.util.Arrays.asList("83", "0c04100a00000064000000"), got);
        }
    }

    @Test public void aStreamOfNoiseIsNotKept() {
        ByteArrayOutputStream n = new ByteArrayOutputStream();
        Deframer f = new Deframer(Deframer.FROM_NODE, b -> n.write(1));
        for (int i = 0; i < 100; i++) f.add(new byte[1000]);
        assertEquals(0, n.size());
        f.add(hex("3e010083"));
        assertEquals(1, n.size());
    }
}
