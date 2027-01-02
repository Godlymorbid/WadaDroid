// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Files as wadamesh writes them: a head of 16 bytes, then records of 240, or 233 from before its names got longer. */
public class OldChatsTest {
    private static byte[] file(int each, Object[]... all) {
        ByteBuffer b = ByteBuffer.allocate(16 + each * all.length + 5).order(ByteOrder.LITTLE_ENDIAN);   // and a torn end
        b.putInt(0x55495347).putShort((short) 1).putShort((short) each);
        for (int i = 0; i < all.length; i++) {
            int at = 16 + i * each;
            b.putInt(at, (Integer) all[i][0]).put(at + 4, (byte) (int) (Integer) all[i][1]).put(at + 5, (byte) (int) (Integer) all[i][2]);
            put(b, at + 10, (String) all[i][3]);
            String who = (String) all[i][4];
            put(b, at + 43, who.substring(0, Math.min(24, who.length())));
            if (who.length() > 24) put(b, at + 233, who.substring(24));
            put(b, at + 68, (String) all[i][5]);
        }
        return b.array();
    }
    private static void put(ByteBuffer b, int at, String s) { byte[] x = s.getBytes(StandardCharsets.UTF_8); for (int i = 0; i < x.length; i++) b.put(at + i, x[i]); }

    @Test public void readsBothSizes() {
        for (int each : new int[]{233, 240}) {
            List<OldChats.One> all = OldChats.read(file(each, new Object[]{1700000000, 1, 0, "Public", "Ana", "good morning"}, new Object[]{1700000060, 0, 1, "Ben", "me", "on my way"}));
            assertEquals(2, all.size());
            OldChats.One a = all.get(0), b = all.get(1);
            assertEquals("Public|Ana|good morning|1700000000000", a.chat + "|" + a.who + "|" + a.text + "|" + a.at);
            assertTrue(a.channel);
            assertFalse(a.mine);
            assertEquals("Ben||on my way", b.chat + "|" + b.who + "|" + b.text);
            assertTrue(b.mine);
            assertFalse(b.channel);
        }
    }

    @Test public void aLongNameIsWhole() {
        String name = "A name of thirty characters ab";
        assertEquals(name, OldChats.read(file(240, new Object[]{1700000000, 1, 0, "Public", name, "x"})).get(0).who);
    }

    @Test public void anythingElseIsNothing() {
        assertTrue(OldChats.read(new byte[0]).isEmpty());
        assertTrue(OldChats.read(new byte[300]).isEmpty());
        byte[] f = file(240, new Object[]{1700000000, 1, 0, "Public", "Ana", "x"});
        f[4] = 2;                                      // a layout that nobody knows yet
        assertTrue(OldChats.read(f).isEmpty());
        f = file(240, new Object[]{1700000000, 1, 0, "Public", "Ana", ""});   // deleted
        assertTrue(OldChats.read(f).isEmpty());
    }
}
