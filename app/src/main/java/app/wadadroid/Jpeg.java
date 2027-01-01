// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

/** Is this a tile wadamesh can draw? Its decoder reads plain (baseline) JPEGs of 256 x 256 up to 100 KB. */
final class Jpeg {
    static final int MAX = 100 << 10;

    private Jpeg() { }

    static boolean isTile(byte[] b) {
        int n = b.length;
        if (n < 100 || n > MAX || at(b, 0) != 0xffd8 || at(b, n - 2) != 0xffd9) return false;
        for (int i = 2; i + 9 < n; ) {
            if (b[i] != (byte) 0xff) return false;
            int kind = b[i + 1] & 0xff;
            if (kind == 0xff) { i++; continue; }          // padding
            if (kind == 0xc0) return at(b, i + 5) == 256 && at(b, i + 7) == 256;
            if (kind == 0xda || kind > 0xc0 && kind < 0xd0 && kind != 0xc4 && kind != 0xc8 && kind != 0xcc) return false;
            i += 2 + at(b, i + 2);
        }
        return false;
    }

    private static int at(byte[] b, int i) { return (b[i] & 0xff) << 8 | b[i + 1] & 0xff; }
}
