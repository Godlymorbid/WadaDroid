// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What the widgets know about one radio and its mesh, built only from the frames that pass between
 * wadamesh and the radio: no internet, and nothing is asked of the radio. Field offsets are those of
 * MeshCore's examples/companion_radio/MyMesh.cpp (1.10 to 1.19).
 *
 * Never kept: channel keys, the PIN, passwords, admin commands and raw frames. "Heard" times are the
 * phone's clock; other nodes' clocks are often wrong. No Android here, so src/test can run it.
 */
final class MeshData {
    /** What a frame changed. */
    static final int NODES = 1, MESSAGES = 2, STATUS = 4, WEATHER = 8, TRAFFIC = 16;
    static final int CHAT = 1, REPEATER = 2, ROOM = 3, SENSOR = 4;
    static final int UNKNOWN = -1;

    private static final String CONSOLE = "4d455348434d";   // wadamesh's local console, shown as a contact
    private static final int MAX_NODES = 1000, MAX_MESSAGES = 200, MAX_TEXT = 400, MAX_POSTS = 20;
    private static final int MAX_BYTES = 160;   // MeshCore's MAX_TEXT_LEN
    private static final long DAY = 86400000L, HOUR = 3600000L, RAW_MS = 5000;
    private static final int MAX_HOURS = 48, MAX_READINGS = 400, MAX_LINES = 300;
    static final String ME = "me";      // this radio, in a line
    private static final long READING_GAP = 1200000;

    static final class Node {
        final String key;
        String name = "";
        int type;
        int lat, lon;          // x 1e6; both 0 = no position
        boolean contact;       // stored on the radio, not only overheard
        long heard;            // 0 = not known
        int hops = UNKNOWN;    // of the last advert, or else of the route to it
        float snr = Float.NaN; // only when heard straight from the node
        long advert;           // the stamp of the advert that hops and snr are from; not saved
        Node(String key) { this.key = key; }
        boolean placed() { return lat != 0 || lon != 0; }
    }

    static final class Message {
        boolean mine;
        int channel = UNKNOWN;  // or a direct message
        String peer = "";       // key prefix: who it is from (direct, room post) or to (mine)
        String room = "";       // key prefix of the room, for a room post
        String title = "";      // the channel's name then: its number may be given to another one
        String who = "";        // channel messages carry the name as text; anyone can claim any name
        String text = "";
        long at, sent;          // phone's clock; the sender's clock
        String id() { return mine + "|" + channel + "|" + room + "|" + peer + "|" + sent + "|" + who + "|" + text; }
    }

    static final class Post {   // the last weather post of one channel
        String channel = "", who = "", text = "";
        long at, sent;
        long time() { return shownTime(at, sent); }
    }

    String key = "", name = "", board = "", firmware = "";
    int lat, lon, power;
    long freqKhz, bandwidthHz;
    int sf, cr;
    int millivolts;
    long batteryAt, lastData;
    long contactsAt;                 // when the radio's contact list last changed, by its own clock, as far as it was read
    final Map<String, Node> nodes = new HashMap<>();
    final Map<Integer, String> channels = new TreeMap<>();
    final List<Message> messages = new ArrayList<>();          // oldest first
    final Map<String, Post> weather = new LinkedHashMap<>();   // by channel name
    /** Packets the radio heard, by hour since 1970. An hour that is missing: nobody listened. */
    final TreeMap<Long, Integer> traffic = new TreeMap<>();
    final List<long[]> battery = new ArrayList<>();            // {time, millivolts}, oldest first
    /** Between which two nodes a packet went on its way to this radio, and when last. For a day. See {@link #line}. */
    final Map<String, Long> lines = new HashMap<>();

    // ---- this connection only ----
    private Frame asked;             // the command that has no answer yet (wadamesh sends one at a time)
    private Set<String> listing;     // contacts seen since the list started
    private boolean wholeList;
    private long listed;
    private long clockOffset = Long.MIN_VALUE;   // phone's clock minus the radio's, ms
    private long radioClock;         // the radio's own, seconds, when it was last read
    private String rawKey = "";      // the last raw advert, which comes just before its 0x80 or 0x8A
    private int rawHops;
    private long rawStamp;
    private float rawSnr;
    private long rawAt;
    private String spoke = "";       // whom the last raw packet is from: a key, or "" if it does not say
    private String[] path = {};      // and the repeaters that sent it on, in order: the starts of their keys

    Message fresh;                   // the message that the last frame brought, if it was not known yet

    /** A command to the radio. Only remembered: most count once the radio has said OK. */
    void out(byte[] frame) {
        if (frame.length == 0) return;
        asked = new Frame(frame);
        if (asked.code() == 4) wholeList = asked.size() < 5 || asked.u32(1) == 0;
    }

    /** A frame from the radio; returns what it changed. */
    int in(byte[] frame, long now) {
        if (frame.length == 0) return 0;
        Frame f = new Frame(frame);
        lastData = now;
        fresh = null;
        spoke = "";
        path = new String[0];
        if (traffic.putIfAbsent(now / HOUR, 0) == null) while (traffic.size() > MAX_HOURS) traffic.pollFirstEntry();
        try {
            int code = f.code();
            if (code == 2 || code == 3 || code >= 0x80) return push(f, code, now);
            Frame a = asked;
            asked = null;
            return answer(f, code, a, now);
        } catch (RuntimeException e) {
            return 0;   // shorter than its kind should be, or otherwise not what it says it is
        }
    }

    // ---- answers ----

    private int answer(Frame f, int code, Frame a, long now) {
        switch (code) {
            case 0: return a == null ? 0 : applied(a, now);
            case 4:
                if (listing != null && wholeList && listing.size() == listed) {   // nothing was missed
                    Set<String> still = listing;
                    nodes.values().removeIf(n -> n.contact && !still.contains(n.key));
                }
                if (f.size() >= 5) contactsAt = wholeList ? f.u32(1) : Math.max(contactsAt, f.u32(1));
                listing = null;
                return NODES;
            case 5:
                if (f.size() < 58) return 0;
                key = f.hex(4, 32);
                power = f.i8(2);
                place(f.i32(36), f.i32(40));
                freqKhz = f.u32(48);
                bandwidthHz = f.u32(52);
                sf = f.u8(56);
                cr = f.u8(57);
                name = f.name(58, 64);
                nodes.remove(key);
                return STATUS | NODES;
            case 6:   // sent: a direct message, unless it answers a login or a status request
                return a != null && a.code() == 2 && a.u8(1) == 0 ? mine(a, UNKNOWN, a.hex(7, 6), a.u32(3), a.text(13), now) : 0;
            case 7: return direct(f, 1, now);
            case 16: return direct(f, 4, now);
            case 8: return channel(f, 1, now);
            case 17: return channel(f, 4, now);
            case 9:
                // Before the clock is set it counts from an old default: ages would be nonsense.
                radioClock = f.u32(1);
                clockOffset = radioClock < 1700000000L ? Long.MIN_VALUE : now - radioClock * 1000;
                return 0;
            case 12:
                millivolts = f.u16(1);
                batteryAt = now;
                reading(now);
                return STATUS;
            case 13:
                board = f.name(20, 40);
                firmware = f.name(60, 20);
                return STATUS;
            case 18: return channelName(f.u8(1), f.name(2, 32));
            default: return 0;
        }
    }

    /** The radio said OK to a command that changes something. */
    private int applied(Frame a, long now) {
        switch (a.code()) {
            case 3: return a.u8(1) == 0 ? mine(a, a.u8(2), "", a.u32(3), a.text(7), now) : 0;
            case 8: name = a.name(1, 64); return STATUS;
            case 11:
                freqKhz = a.u32(1);
                bandwidthHz = a.u32(5);
                sf = a.u8(9);
                cr = a.u8(10);
                return STATUS;
            case 12: power = a.i8(1); return STATUS;
            case 14: place(a.i32(1), a.i32(5)); return NODES;
            case 15: return nodes.remove(a.hex(1, 32)) == null ? 0 : NODES;
            case 32: return channelName(a.u8(1), a.name(2, 32));
            default: return 0;
        }
    }

    private void reading(long now) {
        if (batteryPercent() == UNKNOWN) return;
        long[] last = battery.isEmpty() ? null : battery.get(battery.size() - 1);
        if (last != null && Math.abs(now - last[0]) < READING_GAP) { last[1] = millivolts; return; }   // its time stays, or it would only ever move on
        battery.add(new long[]{now, millivolts});
        if (battery.size() > MAX_READINGS) battery.remove(0);
    }

    private void place(int newLat, int newLon) {
        boolean ok = ok(newLat, newLon);
        lat = ok ? newLat : 0;
        lon = ok ? newLon : 0;
    }

    private static boolean ok(int lat, int lon) {
        return Math.abs((long) lat) <= 90000000L && Math.abs((long) lon) <= 180000000L;
    }

    private int channelName(int index, String s) {
        String was = s.isEmpty() ? channels.remove(index) : channels.put(index, s);
        return s.equals(was == null ? "" : was) ? 0 : MESSAGES;
    }

    // ---- contacts and what was heard ----

    private int push(Frame f, int code, long now) {
        switch (code) {
            case 2:
                listing = new HashSet<>();
                listed = f.u32(1);
                return 0;
            case 3: return node(f, now, false);
            case 0x8A: return node(f, now, true);
            case 0x80: {
                String k = f.hex(1, 32);
                if (hidden(k)) return 0;
                Node n = nodes.computeIfAbsent(k, Node::new);   // its name follows in a contact frame
                n.contact = true;
                heard(n, now);
                if (nodes.size() > MAX_NODES) prune(now);
                return NODES;
            }
            case 0x88: {
                traffic.merge(now / HOUR, 1, Integer::sum);
                int what = TRAFFIC | raw(f, now);
                follow(now);
                return what;
            }
            case 0x8F: return nodes.remove(f.hex(1, 32)) == null ? 0 : NODES;
            default: return 0;
        }
    }

    private boolean hidden(String k) { return k.startsWith(CONSOLE) || k.equals(key); }

    private int node(Frame f, long now, boolean justHeard) {
        String k = f.hex(1, 32);
        if (listing != null && !justHeard && listing.size() <= 2 * MAX_NODES) listing.add(k);
        int type = f.u8(33), newLat = f.i32(136), newLon = f.i32(140), path = f.u8(35);
        if (type == 0 || hidden(k)) return 0;
        Node n = nodes.computeIfAbsent(k, Node::new);
        n.type = type;
        n.name = f.name(100, 32);
        boolean ok = ok(newLat, newLon);
        n.lat = ok ? newLat : 0;
        n.lon = ok ? newLon : 0;
        if (n.hops == UNKNOWN && path != 0xFF) n.hops = path & 63;
        if (justHeard) heard(n, now);
        else {
            n.contact = true;
            // When the radio last heard it, also while the phone was away.
            // A stamp from the radio's future was made before its clock started over: it says nothing.
            if (f.size() >= 148 && f.u32(144) > 0 && clockOffset != Long.MIN_VALUE && f.u32(144) <= radioClock + 600)
                n.heard = Math.max(n.heard, Math.min(now, f.u32(144) * 1000 + clockOffset));
        }
        if (nodes.size() > MAX_NODES) prune(now);
        return NODES;
    }

    private void heard(Node n, long now) {
        n.heard = now;
        spoke = n.key;
        boolean mine = rawKey.equals(n.key) && now - rawAt <= RAW_MS;
        if (!mine || n.hops != UNKNOWN && n.advert == rawStamp && rawHops > n.hops) return;   // a repeater's copy of what came straight
        n.hops = rawHops;
        n.snr = rawSnr;
        n.advert = rawStamp;
    }

    /**
     * The way the last raw packet took to this radio, as keys, from who wrote it to who sent it just now; "" for
     * one that is not known. A packet names its repeaters only by the start of their keys. Two that are known
     * may look the same: then it is neither. Good enough for a picture, for nothing else.
     */
    String[] trail() {
        List<String> way = new ArrayList<>();
        if (!spoke.isEmpty() || path.length == 0) way.add(spoke);
        for (String start : path) {
            String one = "";
            for (Node n : nodes.values()) {
                if (n.type != REPEATER || !n.key.startsWith(start)) continue;
                if (!one.isEmpty()) { one = ""; break; }
                one = n.key;
            }
            way.add(one);
        }
        return way.toArray(new String[0]);
    }

    /** The line between two nodes, whichever way a packet went: the starts of their keys, or {@link #ME}. */
    static String line(String a, String b) {
        a = a.substring(0, Math.min(12, a.length()));
        b = b.substring(0, Math.min(12, b.length()));
        return a.compareTo(b) < 0 ? a + ">" + b : b + ">" + a;
    }

    private void follow(long now) {
        String[] way = trail();
        for (int i = 0; i < way.length; i++) {
            String to = i + 1 < way.length ? way[i + 1] : ME;
            if (!way[i].isEmpty() && !to.isEmpty() && !way[i].equals(to)) lines.put(line(way[i], to), now);
        }
        lines.values().removeIf(at -> now - at > DAY);
        while (lines.size() > MAX_LINES) lines.remove(java.util.Collections.min(lines.entrySet(), Map.Entry.comparingByValue()).getKey());
    }

    /**
     * A raw packet. Only adverts of nodes that are already known are used: the radio passes these on
     * before it has checked them, so they may be damaged or made up.
     */
    private int raw(Frame f, long now) {
        int h = f.u8(3), route = h & 3;
        if (h >> 6 != 0) return 0;
        int at = 4 + (route == 0 || route == 3 ? 4 : 0);
        int hops = f.u8(at) & 63, each = (f.u8(at) >> 6) + 1;
        at += 1 + hops * each;
        if (each == 4 || hops * each > 64 || f.size() < at) return 0;
        if (route < 2) {   // sent to all: each repeater adds itself at the end. Else it lists those still to come.
            path = new String[hops];
            for (int i = 0; i < hops; i++) path[i] = f.hex(at - (hops - i) * each, each);
        }
        if ((h >> 2 & 15) != 4 || f.size() < at + 101) return 0;
        rawKey = f.hex(at, 32);
        rawHops = hops;
        rawStamp = f.u32(at + 32);
        rawSnr = hops == 0 ? f.i8(1) / 4f : Float.NaN;   // else it is the last repeater's
        rawAt = now;
        Node n = nodes.get(rawKey);
        if (n == null) return 0;
        heard(n, now);
        return NODES;
    }

    /** Forget overheard nodes first, then the ones not heard for longest. */
    private void prune(long now) {
        nodes.values().removeIf(n -> !n.contact && now - n.heard > 7 * DAY);
        while (nodes.size() > MAX_NODES) {
            Node oldest = null;
            for (Node n : nodes.values()) if (oldest == null || n.heard < oldest.heard) oldest = n;
            nodes.remove(oldest.key);
        }
    }

    // ---- messages ----

    /** {@code at} is where the sender's key starts. */
    private int direct(Frame f, int at, long now) {
        Message m = new Message();
        m.peer = f.hex(at, 6);
        int kind = f.u8(at + 7), text = at + 12;
        if (m.peer.equals(CONSOLE) || kind != 0 && kind != 2) return 0;   // others are admin traffic
        if (kind == 2) {   // a room post: the room passes on who wrote it
            m.room = m.peer;
            m.peer = f.hex(text, 4);
            text += 4;
        }
        m.sent = f.u32(at + 8) * 1000;
        m.text = f.text(text);
        return add(m, now);
    }

    /** {@code at} is where the channel's number is. */
    private int channel(Frame f, int at, long now) {
        if (f.u8(at + 2) != 0) return 0;
        Message m = new Message();
        m.channel = f.u8(at);
        m.sent = f.u32(at + 3) * 1000;
        m.text = f.text(at + 7);
        int colon = m.text.indexOf(": ");
        if (colon > 0 && colon <= 32) {
            m.who = m.text.substring(0, colon).replace('\n', ' ');
            m.text = m.text.substring(colon + 2).trim();
        }
        int changed = add(m, now);
        if (changed != 0 && WeatherPost.parse(m.text) != null) {
            Post p = new Post();
            p.channel = channelTitle(m.channel);
            p.who = m.who;
            p.text = m.text;
            p.at = now;
            p.sent = m.sent;
            // Waiting messages can arrive after newer ones: the newest report stays.
            Post old = weather.get(p.channel);
            if (old != null && p.time() <= old.time()) return changed;
            weather.remove(p.channel);   // to the end of the list
            weather.put(p.channel, p);
            if (weather.size() > MAX_POSTS) weather.remove(weather.keySet().iterator().next());
            changed |= WEATHER;
        }
        return changed;
    }

    private int mine(Frame a, int channel, String to, long sent, String text, long now) {
        if (to.equals(CONSOLE)) return 0;
        Message m = new Message();
        m.mine = true;
        m.channel = channel;
        m.peer = to;
        m.sent = sent * 1000;
        m.text = text;
        return add(m, now);
    }

    private int add(Message m, long now) {
        if (m.text.isEmpty()) return 0;
        if (m.text.length() > MAX_TEXT) m.text = m.text.substring(0, MAX_TEXT);
        m.at = now;
        if (m.channel >= 0) m.title = channels.getOrDefault(m.channel, "");
        // A radio may hand over its history again on every connection.
        for (Message old : messages) if (old.id().equals(m.id())) return 0;
        messages.add(m);
        fresh = m;
        while (messages.size() > MAX_MESSAGES) messages.remove(0);
        return MESSAGES;
    }

    // ---- for the widgets ----

    String channelTitle(int index) {
        String s = channels.get(index);
        return s != null ? s : "Channel " + index;
    }

    /** Which chat a message belongs to: "c:" and the channel's name, or "p:" and the start of a contact's key. */
    String chatOf(Message m) { return m.channel >= 0 ? "c:" + where(m) : "p:" + (m.room.isEmpty() ? m.peer : m.room); }

    String chatName(String chat) { return chat.startsWith("c:") ? chat.substring(2) : nameOf(chat.substring(2)); }

    /** Whom the user can write to: the channels, then people and rooms by name. */
    List<String> chats() {
        List<String> all = new ArrayList<>();
        for (String s : channels.values()) if (!all.contains("c:" + s)) all.add("c:" + s);
        nodes.values().stream().filter(n -> n.contact && (n.type == CHAT || n.type == ROOM))
                .sorted((a, b) -> nameOf(a).compareToIgnoreCase(nameOf(b))).forEach(n -> all.add("p:" + n.key.substring(0, 12)));
        return all;
    }

    /** The contact behind a chat, or null. */
    Node peer(String chat) {
        if (chat.startsWith("p:") && chat.length() > 2) for (Node n : nodes.values()) if (n.key.startsWith(chat.substring(2))) return n;
        return null;
    }

    /** How many bytes a message to this chat can have. On a channel the own name goes with it, and the radio cuts off what is too much. */
    int room(String chat) { return MAX_BYTES - (chat.startsWith("c:") ? name.getBytes(StandardCharsets.UTF_8).length + 2 : 0); }

    /** A message from here to a chat, as {@link #mine} will note it once the radio has taken it. null: the radio has no such chat. */
    Message write(String chat, String text, long seconds) {
        Message m = new Message();
        m.mine = true;
        m.text = text;
        m.sent = seconds * 1000;
        if (chat.startsWith("c:")) {
            for (Map.Entry<Integer, String> e : channels.entrySet()) if (m.channel < 0 && e.getValue().equals(chat.substring(2))) m.channel = e.getKey();
            m.title = chat.substring(2);
            return m.channel < 0 ? null : m;
        }
        Node n = peer(chat);
        if (n == null || !n.contact) return null;
        m.peer = n.key.substring(0, 12);
        return m;
    }

    /** The command that sends it. */
    static byte[] command(Message m) {
        byte[] t = m.text.getBytes(StandardCharsets.UTF_8);
        int at = m.channel >= 0 ? 7 : 13;
        byte[] f = new byte[at + t.length];
        f[0] = (byte) (m.channel >= 0 ? 3 : 2);
        if (m.channel >= 0) f[2] = (byte) m.channel;
        else for (int i = 0; i < 6; i++) f[7 + i] = (byte) Integer.parseInt(m.peer.substring(2 * i, 2 * i + 2), 16);
        long s = m.sent / 1000;
        for (int i = 0; i < 4; i++) f[3 + i] = (byte) (s >> 8 * i);
        System.arraycopy(t, 0, f, at, t.length);
        return f;
    }

    /** The user deleted this chat. */
    boolean forget(String chat) { return messages.removeIf(m -> chatOf(m).equals(chat)); }

    /** The last ones of a chat since then, oldest first. */
    List<Message> since(String chat, long from, int most) {
        List<Message> all = new ArrayList<>();
        for (Message m : messages) if (m.at >= from && chatOf(m).equals(chat)) all.add(m);
        return new ArrayList<>(all.subList(Math.max(0, all.size() - most), all.size()));
    }

    String where(Message m) { return m.title.isEmpty() ? channelTitle(m.channel) : m.title; }

    /** The name behind a key prefix, or the start of the key. */
    String nameOf(String prefix) {
        if (prefix.isEmpty()) return "";
        if (key.startsWith(prefix)) return name;
        for (Node n : nodes.values()) if (n.key.startsWith(prefix) && !n.name.isEmpty()) return n.name;
        return prefix.length() > 8 ? prefix.substring(0, 8) : prefix;
    }

    /** When it was written if that is believable, else when it arrived. */
    static long shownTime(long at, long sent) {
        return sent <= at + 600000 && sent > at - 30 * DAY ? Math.min(at, sent) : at;
    }

    /** Ages count from here: while the app was away the nodes did not go silent, nobody listened. */
    long knownAt(long now) { return lastData == 0 ? now : Math.min(now, lastData); }

    /** Heard last first; those never heard are left out. */
    List<Node> byTime() {
        List<Node> all = new ArrayList<>();
        for (Node n : nodes.values()) if (n.heard > 0) all.add(n);
        all.sort((a, b) -> Long.compare(b.heard, a.heard));
        return all;
    }

    /** Heard straight, without a repeater between, since then: the best signal first. */
    List<Node> bySignal(long since) {
        List<Node> all = new ArrayList<>();
        for (Node n : nodes.values()) if (n.heard >= since && n.hops == 0 && !Float.isNaN(n.snr)) all.add(n);
        all.sort((a, b) -> Float.compare(b.snr, a.snr));
        return all;
    }

    static String nameOf(Node n) { return n.name.isEmpty() ? n.key.substring(0, Math.min(8, n.key.length())) : n.name; }

    int heardSince(long since) {
        int n = 0;
        for (Node x : nodes.values()) if (x.heard >= since) n++;
        return n;
    }

    /** MeshCore's own rule for a lithium cell: 3.0 V is empty, 4.2 V is full. -1 = no battery reading. */
    int batteryPercent() {
        if (millivolts < 2000 || millivolts > 6000) return UNKNOWN;
        return Math.max(0, Math.min(100, (millivolts - 3000) / 12));
    }

    // ---- saved as one JSON file per radio ----

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject().put("v", 1).put("key", key).put("name", name).put("board", board)
                .put("firmware", firmware).put("lat", lat).put("lon", lon).put("power", power)
                .put("freq", freqKhz).put("bw", bandwidthHz).put("sf", sf).put("cr", cr)
                .put("mv", millivolts).put("mvAt", batteryAt).put("last", lastData).put("contactsAt", contactsAt);
        JSONArray a = new JSONArray();
        for (Node n : nodes.values()) {
            JSONObject x = new JSONObject().put("key", n.key).put("name", n.name).put("type", n.type)
                    .put("lat", n.lat).put("lon", n.lon).put("contact", n.contact).put("heard", n.heard).put("hops", n.hops);
            if (!Float.isNaN(n.snr)) x.put("snr", n.snr);
            a.put(x);
        }
        o.put("nodes", a);
        JSONObject c = new JSONObject();
        for (Map.Entry<Integer, String> e : channels.entrySet()) c.put(String.valueOf(e.getKey()), e.getValue());
        o.put("channels", c);
        a = new JSONArray();
        for (Message m : messages)
            a.put(new JSONObject().put("mine", m.mine).put("channel", m.channel).put("peer", m.peer).put("room", m.room).put("title", m.title)
                    .put("who", m.who).put("text", m.text).put("at", m.at).put("sent", m.sent));
        o.put("messages", a);
        a = new JSONArray();
        for (Post p : weather.values())
            a.put(new JSONObject().put("channel", p.channel).put("who", p.who).put("text", p.text).put("at", p.at).put("sent", p.sent));
        o.put("weather", a);
        c = new JSONObject();
        for (Map.Entry<Long, Integer> e : traffic.entrySet()) c.put(String.valueOf(e.getKey()), e.getValue());
        o.put("traffic", c);
        c = new JSONObject();
        for (Map.Entry<String, Long> e : lines.entrySet()) c.put(e.getKey(), e.getValue());
        o.put("lines", c);
        a = new JSONArray();
        for (long[] r : battery) a.put(r[0]).put(r[1]);
        return o.put("battery", a);
    }

    static MeshData fromJson(JSONObject o) throws JSONException {
        MeshData d = new MeshData();
        d.key = o.optString("key");
        d.name = o.optString("name");
        d.board = o.optString("board");
        d.firmware = o.optString("firmware");
        d.lat = o.optInt("lat");
        d.lon = o.optInt("lon");
        d.power = o.optInt("power");
        d.freqKhz = o.optLong("freq");
        d.bandwidthHz = o.optLong("bw");
        d.sf = o.optInt("sf");
        d.cr = o.optInt("cr");
        d.millivolts = o.optInt("mv");
        d.batteryAt = o.optLong("mvAt");
        d.lastData = o.optLong("last");
        d.contactsAt = o.optLong("contactsAt");
        JSONArray a = o.optJSONArray("nodes");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.getJSONObject(i);
            Node n = new Node(x.getString("key"));
            n.name = x.optString("name");
            n.type = x.optInt("type");
            n.lat = x.optInt("lat");
            n.lon = x.optInt("lon");
            n.contact = x.optBoolean("contact");
            n.heard = x.optLong("heard");
            n.hops = x.optInt("hops", UNKNOWN);
            n.snr = (float) x.optDouble("snr");
            d.nodes.put(n.key, n);
        }
        JSONObject c = o.optJSONObject("channels");
        if (c != null)
            for (java.util.Iterator<String> it = c.keys(); it.hasNext(); ) {
                String k = it.next();
                d.channels.put(Integer.parseInt(k), c.getString(k));
            }
        a = o.optJSONArray("messages");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.getJSONObject(i);
            Message m = new Message();
            m.mine = x.optBoolean("mine");
            m.channel = x.optInt("channel", UNKNOWN);
            m.peer = x.optString("peer");
            m.room = x.optString("room");
            m.title = x.optString("title");
            m.who = x.optString("who");
            m.text = x.optString("text");
            m.at = x.optLong("at");
            m.sent = x.optLong("sent");
            d.messages.add(m);
        }
        a = o.optJSONArray("weather");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.getJSONObject(i);
            Post p = new Post();
            p.channel = x.optString("channel");
            p.who = x.optString("who");
            p.text = x.optString("text");
            p.at = x.optLong("at");
            p.sent = x.optLong("sent");
            d.weather.put(p.channel, p);
        }
        c = o.optJSONObject("traffic");
        if (c != null)
            for (java.util.Iterator<String> it = c.keys(); it.hasNext(); ) {
                String k = it.next();
                d.traffic.put(Long.parseLong(k), c.getInt(k));
            }
        c = o.optJSONObject("lines");
        if (c != null)
            for (java.util.Iterator<String> it = c.keys(); it.hasNext(); ) {
                String k = it.next();
                d.lines.put(k, c.getLong(k));
            }
        a = o.optJSONArray("battery");
        for (int i = 0; a != null && i + 1 < a.length(); i += 2) d.battery.add(new long[]{a.getLong(i), a.getLong(i + 1)});
        return d;
    }
}
