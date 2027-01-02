// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;

/**
 * Messages taken from the radio while wadamesh was out of sight. The radio hands each one over only
 * once, so they are on the disk before the next is asked for, and stay until wadamesh has them.
 * One file per radio. No Android here, so src/test can run it.
 */
final class Mail {
    private static final int MAX = 500, TIDY = 25;

    private final File dir;
    private final ArrayDeque<byte[]> waiting = new ArrayDeque<>();
    private File file;
    private boolean broken;   // the file may end in half a message
    private int taken;   // still in the file, though wadamesh has them: it knows a message it already has

    Mail(File dir) { this.dir = dir; }

    /** From here on the mail of this radio. */
    void open(String radio) {
        File f = new File(dir, radio.replaceAll("[^A-Za-z0-9]", "_") + ".mail");
        if (f.equals(file)) return;
        file = f;
        taken = 0;
        broken = false;
        waiting.clear();
        byte[] b;
        try { b = Files.readAllBytes(f.toPath()); } catch (IOException e) { return; }   // none yet
        int at = 0;
        while (at + 2 <= b.length) {
            int n = (b[at] & 0xff) | (b[at + 1] & 0xff) << 8;
            if (n == 0 || at + 2 + n > b.length) break;   // cut off while it was written
            if (b[at + 2] != Relay.DATA) waiting.add(java.util.Arrays.copyOfRange(b, at + 2, at + 2 + n));   // 0.6.0 kept these
            at += 2 + n;
        }
        if (at != b.length) write();   // or what is added later could not be read
    }

    boolean isEmpty() { return waiting.isEmpty(); }
    int size() { return waiting.size(); }

    void add(byte[] frame) {
        if (file == null || frame.length == 0 || frame.length > 0xffff) return;
        waiting.add(frame.clone());
        if (waiting.size() > MAX) waiting.remove();
        else if (!broken) { append(frame); return; }
        write();
    }

    private void append(byte[] frame) {
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write(packed(frame));
            out.getFD().sync();
        } catch (IOException e) { broken = true; }   // a full phone: they are still here in memory
    }

    byte[] peek() { return waiting.peek(); }

    /** The oldest one, or null. */
    byte[] take() {
        byte[] b = waiting.poll();
        if (b == null) return null;
        if (++taken >= TIDY) write();
        return b;
    }

    /** What was taken is safe with wadamesh now. */
    void tidy() {
        if (taken == 0) return;
        if (!waiting.isEmpty()) { write(); return; }
        file.delete();
        taken = 0;
        broken = false;
    }

    private void write() {
        taken = 0;
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (byte[] f : waiting) { byte[] p = packed(f); all.write(p, 0, p.length); }
        File part = new File(dir, file.getName() + ".part");
        dir.mkdirs();
        try {
            try (FileOutputStream out = new FileOutputStream(part)) { out.write(all.toByteArray()); out.getFD().sync(); }
            Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            broken = false;
        } catch (IOException e) { part.delete(); }
    }

    private static byte[] packed(byte[] f) {
        byte[] p = new byte[f.length + 2];
        p[0] = (byte) f.length;
        p[1] = (byte) (f.length >> 8);
        System.arraycopy(f, 0, p, 2, f.length);
        return p;
    }
}
