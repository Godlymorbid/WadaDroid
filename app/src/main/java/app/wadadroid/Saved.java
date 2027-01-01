// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Files kept on the phone so that they are there without internet. A file's date is when it was
 * fetched; when the folder is over its limit the oldest go first. Any thread.
 */
final class Saved {
    private final File dir;
    private final long max;
    private long used = -1;   // not measured yet

    Saved(File dir, long max) { this.dir = dir; this.max = max; }

    /** Null if there is none. The caller has checked the name (no "..", no leading slash). */
    byte[] get(String name) {
        try { return Files.readAllBytes(new File(dir, name).toPath()); } catch (IOException e) { return null; }
    }

    boolean has(String name) { return new File(dir, name).isFile(); }

    /** When it was fetched; 0 if there is none. */
    long date(String name) { return new File(dir, name).lastModified(); }

    /** Written aside and then moved, so a reader never sees half a file. */
    synchronized boolean put(String name, byte[] data) {
        File f = new File(dir, name), folder = f.getParentFile();
        File part = null;
        try {
            Files.createDirectories(folder.toPath());
            if (folder.getUsableSpace() < max / 2 + data.length) return false;   // leave a nearly full phone alone
            long old = f.length();
            part = File.createTempFile("new", ".part", folder);
            Files.write(part.toPath(), data);
            Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (used >= 0) used += data.length - old;
            if (used() > max) trim();
            return true;
        } catch (IOException e) {
            if (part != null) part.delete();
            return false;
        }
    }

    synchronized void drop(String name) {
        File f = new File(dir, name);
        long n = f.length();
        if (f.delete() && used >= 0) used -= n;
    }

    /** Those directly in the folder. */
    String[] names() {
        String[] all = dir.list();
        return all != null ? all : new String[0];
    }

    synchronized long used() {
        if (used < 0) {
            used = 0;
            for (File f : files(dir, new ArrayList<>())) used += f.length();
        }
        return used;
    }

    synchronized void clear() {
        for (File f : files(dir, new ArrayList<>())) f.delete();
        used = 0;
    }

    private void trim() {
        List<File> all = files(dir, new ArrayList<>());
        List<long[]> byDate = new ArrayList<>();   // date, index: dates are read once, or sorting could fail
        for (int i = 0; i < all.size(); i++) byDate.add(new long[]{all.get(i).lastModified(), i});
        Collections.sort(byDate, (a, b) -> Long.compare(a[0], b[0]));
        for (long[] d : byDate) {
            if (used <= max * 8 / 10) return;
            File f = all.get((int) d[1]);
            long n = f.length();
            if (f.delete()) used -= n;
        }
    }

    private static List<File> files(File dir, List<File> out) {
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) if (f.isDirectory()) files(f, out); else out.add(f);
        return out;
    }
}
