// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads what wadamesh has saved of its chats (its /msgs/seg_*.bin, layout in its UITask.cpp: UiSegHeader, UiSegMsg),
 * so that the app's own chats do not start empty. It never writes there. No Android here, so src/test can run it.
 */
final class OldChats {
    private static final int HEAD = 16, MAGIC = 0x55495347, THREAD = 10, SENDER = 43, TEXT = 68, SEQ = 229, MORE = 233;

    static final class One {
        boolean channel, mine;
        long at;              // ms
        String chat, who, text;
    }

    private OldChats() { }

    /** One file. Anything that is not what it should be is left out. */
    static List<One> read(byte[] b) {
        List<One> all = new ArrayList<>();
        Frame f = new Frame(b);
        if (b.length < HEAD || f.i32(0) != MAGIC || f.u16(4) != 1) return all;
        int each = f.u16(6);
        if (each < SEQ) return all;
        for (int at = HEAD; at + each <= b.length; at += each) {
            One o = new One();
            o.at = f.u32(at) * 1000;
            o.channel = f.u8(at + 4) != 0;
            o.mine = f.u8(at + 5) != 0;
            o.chat = f.name(at + THREAD, SENDER - THREAD);
            o.who = o.mine ? "" : name(f, b, at, each);
            o.text = f.text(at + TEXT, SEQ - TEXT);
            if (!o.chat.isEmpty() && !o.text.isEmpty()) all.add(o);
        }
        return all;
    }

    /** A long name goes on at the end of the record. */
    private static String name(Frame f, byte[] b, int at, int each) {
        int n = 0;
        byte[] s = new byte[TEXT - SENDER + Math.max(0, each - MORE)];
        while (n < TEXT - SENDER && b[at + SENDER + n] != 0) { s[n] = b[at + SENDER + n]; n++; }
        if (n >= TEXT - SENDER - 1) for (int i = at + MORE; i < at + each && b[i] != 0; i++) s[n++] = b[i];
        return new Frame(s).name(0, s.length);
    }
}