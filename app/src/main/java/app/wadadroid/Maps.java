// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The map files the user has added: copied into the app, so they keep working offline. Any thread. */
final class Maps {
    interface Progress { boolean copied(long bytes); }   // false = stop

    private static final long KEEP_FREE = 200L << 20;

    private final File dir;
    private final Map<String, MapFile> open = new LinkedHashMap<>();
    private boolean loaded;

    private static boolean swept;   // once per process: a later activity must not delete a copy still being made

    Maps(File dir) {
        this.dir = dir;
        synchronized (Maps.class) {
            if (swept) return;
            swept = true;
        }
        File[] left = dir.listFiles(f -> f.getName().matches(".*\\.part(-(wal|shm|journal))?"));   // stopped while copying
        if (left != null) for (File f : left) f.delete();
    }

    synchronized List<File> list() {
        File[] all = dir.listFiles(f -> f.isFile() && f.getName().toLowerCase(Locale.ROOT).matches(".*\\.(mbtiles|pmtiles|zip)"));
        if (all == null) return Collections.emptyList();
        Arrays.sort(all);
        return new ArrayList<>(Arrays.asList(all));
    }

    /** Copies the map in and checks it. The message of the exception is for the user. */
    void add(InputStream in, String name, long size, Progress p) throws IOException {
        String clean = name.replaceAll("[^\\p{L}\\p{N}._ -]", "_");
        if (clean.length() > 80) clean = clean.substring(clean.length() - 80);
        String low = clean.toLowerCase(Locale.ROOT);
        if (!low.endsWith(".mbtiles") && !low.endsWith(".pmtiles") && !low.endsWith(".zip"))
            throw new IOException("Choose a map file that ends in .mbtiles, .pmtiles or .zip.");
        dir.mkdirs();
        if (dir.getUsableSpace() < Math.max(0, size) + KEEP_FREE) throw new IOException("There is not enough free space on this phone for that map.");
        File part = File.createTempFile("add", ".part", dir), done = new File(dir, clean);   // its own: one just cancelled may still be busy
        try {
            try (FileOutputStream out = new FileOutputStream(part)) {
                byte[] b = new byte[1 << 16];
                long n = 0;
                for (int k; (k = in.read(b)) > 0; ) {
                    out.write(b, 0, k);
                    n += k;
                    if (!p.copied(n)) throw new IOException("Stopped.");
                    if ((n & 0xffffff) < k && dir.getUsableSpace() < KEEP_FREE) throw new IOException("There is not enough free space on this phone for that map.");
                }
            }
            try (MapFile m = read(part, low)) {
                byte[] picture = m.sample();
                if (picture == null || fit(picture) == null) throw new IOException("There are no map pictures in this file.");
            }
            if (!p.copied(part.length())) throw new IOException("Stopped.");   // during the check
            synchronized (this) {
                close(clean);
                if (!part.renameTo(done)) throw new IOException("The map could not be saved.");
                if (loaded) open.put(clean, read(done, low));
            }
        } finally {
            SQLiteDatabase.deleteDatabase(part);   // any file; an .mbtiles can leave others beside it
        }
    }

    synchronized void remove(String name) {
        close(name);
        for (File f : list()) if (f.getName().equals(name)) SQLiteDatabase.deleteDatabase(f);
    }

    /** The tile as wadamesh can draw it, or null. */
    synchronized byte[] tile(int z, int x, int y) {
        if (!loaded) {
            loaded = true;
            for (File f : list()) {
                try { open.put(f.getName(), read(f, f.getName().toLowerCase(Locale.ROOT))); }
                catch (IOException e) { Log.w(MainActivity.TAG, "map " + f.getName(), e); }
            }
        }
        for (MapFile m : open.values()) {
            try {
                byte[] b = m.tile(z, x, y), jpeg = b == null ? null : fit(b);
                if (jpeg != null) return jpeg;
            } catch (IOException | RuntimeException e) { Log.w(MainActivity.TAG, "map tile", e); }
        }
        return null;
    }

    private void close(String name) {
        MapFile m = open.remove(name);
        if (m != null) try { m.close(); } catch (IOException ignored) { }
    }

    private static MapFile read(File f, String name) throws IOException {
        return name.endsWith(".mbtiles") ? new MbTiles(f) : name.endsWith(".pmtiles") ? new PmTiles(f) : new ZipTiles(f);
    }

    /** Any picture as a 256 x 256 JPEG; null if it is none. */
    private static byte[] fit(byte[] b) {
        if (Jpeg.isTile(b)) return b;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (o.outWidth <= 0 || o.outWidth != o.outHeight || o.outWidth > 1024) return null;
        o.inJustDecodeBounds = false;
        Bitmap raw = BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (raw == null) return null;
        Bitmap tile = raw.getWidth() == 256 ? raw : Bitmap.createScaledBitmap(raw, 256, 256, true);
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 15);
        for (int q = 88; q > 30; q -= 20) {
            out.reset();
            tile.compress(Bitmap.CompressFormat.JPEG, q, out);
            if (out.size() <= Jpeg.MAX) break;
        }
        if (tile != raw) tile.recycle();
        raw.recycle();
        return out.toByteArray();
    }
}
