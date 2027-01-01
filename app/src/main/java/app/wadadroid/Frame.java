// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** One MeshCore companion frame: little-endian fields at fixed offsets, the code at 0. */
final class Frame {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    /** Control characters but the line break, and what turns text around or cannot be seen. */
    private static final Pattern TRICKS = Pattern.compile("[\\x00-\\x09\\x0b-\\x1f\\x7f-\\x9f\\u061c\\u200b\\u200e\\u200f"
            + "\\u2028-\\u202e\\u2060-\\u206f\\ufeff\\ufff9-\\ufffb]");
    private final byte[] b;

    Frame(byte[] b) { this.b = b; }

    int size() { return b.length; }
    int code() { return u8(0); }
    int u8(int at) { return b[at] & 0xff; }
    int i8(int at) { return b[at]; }
    int u16(int at) { return u8(at) | u8(at + 1) << 8; }
    int i32(int at) { return u16(at) | u16(at + 2) << 16; }
    long u32(int at) { return i32(at) & 0xffffffffL; }

    String hex(int at, int n) {
        StringBuilder s = new StringBuilder(n * 2);
        for (int i = at; i < at + n; i++) s.append(HEX[b[i] >> 4 & 15]).append(HEX[b[i] & 15]);
        return s.toString();
    }

    /** Text up to the first NUL (what follows it can be left over from an older frame), at most n bytes. */
    String text(int at, int n) {
        int end = at, max = Math.min(b.length, at + n);
        while (end < max && b[end] != 0) end++;
        return clean(new String(b, at, end - at, StandardCharsets.UTF_8));
    }

    /** A name: one line. */
    String name(int at, int n) { return text(at, n).replace('\n', ' '); }

    /** Names and messages come from strangers. */
    static String clean(String s) { return TRICKS.matcher(s).replaceAll(" ").trim(); }

    String text(int at) { return text(at, b.length); }
}
