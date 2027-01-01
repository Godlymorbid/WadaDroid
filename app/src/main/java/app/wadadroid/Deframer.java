// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Cuts a USB byte stream into companion frames: a mark, a 16-bit length, the frame. The stream
 * can be split anywhere and can hold log text, so a mark only counts when what follows fits
 * (the same rule as wadamesh's web/mesh/CompanionTransport.h).
 */
final class Deframer {
    static final int FROM_NODE = 0x3E, TO_NODE = 0x3C;
    private static final int MAX_FRAME = 300, MAX_KEPT = 4096;

    private final int mark;
    private final Consumer<byte[]> out;
    private byte[] kept = new byte[0];

    Deframer(int mark, Consumer<byte[]> out) { this.mark = mark; this.out = out; }

    void add(byte[] more) {
        byte[] b = Arrays.copyOf(kept, kept.length + more.length);
        System.arraycopy(more, 0, b, kept.length, more.length);
        int at = 0;
        while (at < b.length) {
            if ((b[at] & 0xff) != mark) { at++; continue; }
            if (b.length - at < 4) break;   // the length and the first byte are still to come
            int n = (b[at + 1] & 0xff) | (b[at + 2] & 0xff) << 8, code = b[at + 3] & 0xff;
            boolean fits = n > 0 && n <= MAX_FRAME
                    && (mark == TO_NODE ? code < 0x80 : code <= 29 || code == 61 || code >= 0x80 && code <= 0x90);
            if (!fits) { at++; continue; }
            if (b.length - at < 3 + n) break;
            out.accept(Arrays.copyOfRange(b, at + 3, at + 3 + n));
            at += 3 + n;
        }
        kept = b.length - at > MAX_KEPT ? new byte[0] : Arrays.copyOfRange(b, at, b.length);
    }
}
