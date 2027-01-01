// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Reads picture tiles out of a PMTiles v3 archive (github.com/protomaps/PMTiles, spec v3): the
 * one-file map wadamesh devices use from their SD card. The file may be damaged: every size in it is
 * checked before it is used.
 */
final class PmTiles implements MapFile {
    private static final int HEADER = 127, MAX_DIRECTORY = 4 << 20, MAX_ENTRIES = 1 << 17, MAX_TILE = 4 << 20, MAX_DEPTH = 4;

    /** Tile numbers, and for each: how many tiles it stands for (0 = another directory), where, how long. */
    private static final class Directory { long[] id, run, length, offset; }

    private final RandomAccessFile file;
    private final FileChannel in;
    private final long leaves, tiles;
    private final boolean gzip;
    private final int minZoom, maxZoom;
    private final Directory root;
    private final Map<Long, Directory> recent = new LinkedHashMap<Long, Directory>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Directory> e) { return size() > 8; }
    };

    PmTiles(File f) throws IOException {
        file = new RandomAccessFile(f, "r");
        in = file.getChannel();
        boolean ok = false;
        try {
            ByteBuffer h = read(0, HEADER);
            byte[] magic = new byte[7];
            h.get(magic);
            if (!new String(magic, "US-ASCII").equals("PMTiles") || h.get(7) != 3) throw new IOException("This is not a PMTiles version 3 file.");
            int type = h.get(99);
            if (type == 1) throw new IOException("This is a vector map. WadaDroid needs a picture (raster) map.");
            if (h.get(98) > 1) throw new IOException("The tiles in this file are packed in a way WadaDroid cannot read.");
            if (h.get(97) != 1 && h.get(97) != 2) throw new IOException("This file is packed in a way WadaDroid cannot read.");
            gzip = h.get(97) == 2;
            leaves = h.getLong(40);
            tiles = h.getLong(56);
            minZoom = h.get(100) & 0xff;
            maxZoom = h.get(101) & 0xff;
            root = directory(h.getLong(8), h.getLong(16));
            ok = true;
        } finally {
            if (!ok) file.close();
        }
    }

    @Override public synchronized byte[] tile(int z, int x, int y) throws IOException {
        if (z < minZoom || z > maxZoom) return null;
        long want = id(z, x, y);
        Directory d = root;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            int i = last(d.id, want);
            if (i < 0) return null;
            if (d.run[i] > 0) {
                if (want >= d.id[i] + d.run[i] || d.length[i] > MAX_TILE) return null;
                byte[] b = new byte[(int) d.length[i]];
                read(tiles + d.offset[i], b.length).get(b);
                return b;
            }
            Directory next = recent.get(d.offset[i]);
            if (next == null) recent.put(d.offset[i], next = directory(leaves + d.offset[i], d.length[i]));
            d = next;
        }
        return null;
    }

    /** Any one tile, to see what kind of picture it is. */
    @Override public byte[] sample() throws IOException {
        Directory d = root;
        for (int depth = 0; depth < MAX_DEPTH && d.id.length > 0; depth++) {
            if (d.run[0] > 0) {
                byte[] b = new byte[(int) Math.min(MAX_TILE, d.length[0])];
                read(tiles + d.offset[0], b.length).get(b);
                return b;
            }
            d = directory(leaves + d.offset[0], d.length[0]);
        }
        return null;
    }

    @Override public void close() throws IOException { file.close(); }

    // ---- the format ----

    private ByteBuffer read(long at, long n) throws IOException {
        if (at < 0 || n < 0 || n > MAX_TILE || at > in.size() - n) throw new IOException("The map file is damaged.");
        ByteBuffer b = ByteBuffer.allocate((int) n).order(ByteOrder.LITTLE_ENDIAN);
        while (b.hasRemaining()) if (in.read(b, at + b.position()) < 0) throw new IOException("The map file is cut off.");
        b.flip();
        return b;
    }

    private Directory directory(long at, long n) throws IOException {
        InputStream s = new ByteArrayInputStream(read(at, n).array());
        if (gzip) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            try (InputStream z = new GZIPInputStream(s)) {
                for (int k; (k = z.read(b)) > 0; ) {
                    out.write(b, 0, k);
                    if (out.size() > MAX_DIRECTORY) throw new IOException("The map file is damaged.");
                }
            }
            s = new ByteArrayInputStream(out.toByteArray());
        }
        long count = varint(s);
        if (count < 0 || count > MAX_ENTRIES) throw new IOException("The map file is damaged.");
        Directory d = new Directory();
        int c = (int) count;
        d.id = new long[c]; d.run = new long[c]; d.length = new long[c]; d.offset = new long[c];
        long id = 0;
        for (int i = 0; i < c; i++) d.id[i] = id += varint(s);
        for (int i = 0; i < c; i++) d.run[i] = varint(s);
        for (int i = 0; i < c; i++) d.length[i] = varint(s);
        for (int i = 0; i < c; i++) {
            long v = varint(s);
            if (v == 0 && i == 0) throw new IOException("The map file is damaged.");
            d.offset[i] = v == 0 ? d.offset[i - 1] + d.length[i - 1] : v - 1;   // 0 = right after the one before
        }
        return d;
    }

    private static long varint(InputStream s) throws IOException {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            int b = s.read();
            if (b < 0) break;
            v |= (long) (b & 0x7f) << shift;
            if (b < 0x80) { if (v < 0) break; return v; }
        }
        throw new IOException("The map file is damaged.");
    }

    /** The last entry that starts at or before the wanted number; -1 if there is none. */
    private static int last(long[] ids, long want) {
        int lo = 0, hi = ids.length - 1, at = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (ids[mid] <= want) { at = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return at;
    }

    /** Tiles are numbered zoom by zoom along a Hilbert curve. */
    static long id(int z, long x, long y) {
        long before = ((1L << 2 * z) - 1) / 3, d = 0;
        for (long s = 1L << z >> 1; s > 0; s >>= 1) {
            long rx = (x & s) > 0 ? 1 : 0, ry = (y & s) > 0 ? 1 : 0;
            d += s * s * (3 * rx ^ ry);
            if (ry == 0) {
                if (rx == 1) { x = s - 1 - x; y = s - 1 - y; }
                long t = x; x = y; y = t;
            }
        }
        return before + d;
    }
}
