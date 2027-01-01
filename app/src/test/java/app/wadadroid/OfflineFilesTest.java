// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Random;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class OfflineFilesTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    // ---- Saved ----

    @Test public void keepsAndForgets() throws Exception {
        Saved s = new Saved(tmp.getRoot(), 1000);
        assertNull(s.get("12/1/2.jpg"));
        assertTrue(s.put("12/1/2.jpg", new byte[300]));
        assertEquals(300, s.get("12/1/2.jpg").length);
        assertTrue(s.has("12/1/2.jpg"));
        assertFalse(s.has("12/1"));
        s.put("12/1/2.jpg", new byte[100]);
        assertEquals(100, s.used());
        assertEquals(100, new Saved(tmp.getRoot(), 1000).used());   // measured again after a restart
        s.drop("12/1/2.jpg");
        assertNull(s.get("12/1/2.jpg"));
        assertEquals(0, s.used());
        s.put("a", new byte[5]);
        s.clear();
        assertEquals(0, s.used());
        assertNull(s.get("a"));
    }

    @Test public void theOldestGoFirst() throws Exception {
        Saved s = new Saved(tmp.getRoot(), 1000);
        for (int i = 0; i < 10; i++) {
            s.put(i + ".jpg", new byte[100]);
            assertTrue(new File(tmp.getRoot(), i + ".jpg").setLastModified(1000000L * (i + 1)));
        }
        s.put("new.jpg", new byte[100]);
        assertEquals(800, s.used());
        assertFalse(s.has("0.jpg"));
        assertFalse(s.has("2.jpg"));
        assertTrue(s.has("3.jpg"));
        assertTrue(s.has("new.jpg"));
        assertEquals(800, new Saved(tmp.getRoot(), 1000).used());
    }

    // ---- PMTiles ----

    @Test public void numbersTilesLikeTheFormatDoes() {
        assertEquals(0, PmTiles.id(0, 0, 0));
        assertEquals(1, PmTiles.id(1, 0, 0));
        assertEquals(2, PmTiles.id(1, 0, 1));
        assertEquals(3, PmTiles.id(1, 1, 1));
        assertEquals(4, PmTiles.id(1, 1, 0));
        assertEquals(5, PmTiles.id(2, 0, 0));
        assertEquals(19078479, PmTiles.id(12, 3423, 1763));
        for (int z = 0; z < 6; z++) {   // every tile has its own number, zoom after zoom
            java.util.BitSet seen = new java.util.BitSet();
            int before = ((1 << 2 * z) - 1) / 3, n = 1 << z;
            for (int x = 0; x < n; x++) for (int y = 0; y < n; y++) seen.set((int) PmTiles.id(z, x, y) - before);
            assertEquals(n * n, seen.cardinality());
            assertEquals(n * n, seen.length());
        }
    }

    private static void varint(ByteArrayOutputStream o, long v) {
        for (; v >= 128; v >>>= 7) o.write((int) (v & 127 | 128));
        o.write((int) v);
    }

    /** entries: tile number, run, length, offset. */
    private static byte[] directory(boolean gzip, long[]... e) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        varint(o, e.length);
        long last = 0;
        for (long[] x : e) { varint(o, x[0] - last); last = x[0]; }
        for (long[] x : e) varint(o, x[1]);
        for (long[] x : e) varint(o, x[2]);
        for (int i = 0; i < e.length; i++) varint(o, i > 0 && e[i][3] == e[i - 1][3] + e[i - 1][2] ? 0 : e[i][3] + 1);
        if (!gzip) return o.toByteArray();
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(z)) { g.write(o.toByteArray()); }
        return z.toByteArray();
    }

    /** A map with tiles up to zoom 2: one plain, one that stands for three places, one behind a second directory. */
    private static byte[] archive(boolean gzip, int type) throws IOException {
        byte[] data = "PNG-zero|PNG-ocean|PNG-deep".getBytes("US-ASCII");
        byte[] leaf = directory(gzip, new long[]{PmTiles.id(2, 3, 3), 1, 8, 19});
        byte[] root = directory(gzip, new long[]{0, 1, 8, 0}, new long[]{1, 3, 9, 9}, new long[]{5, 0, leaf.length, 0});
        ByteBuffer b = ByteBuffer.allocate(127 + root.length + leaf.length + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("PMTiles".getBytes("US-ASCII")).put((byte) 3).putLong(127).putLong(root.length).putLong(0).putLong(0)
                .putLong(127 + root.length).putLong(leaf.length).putLong(127 + root.length + leaf.length).putLong(data.length);
        b.put(97, (byte) (gzip ? 2 : 1)).put(98, (byte) 1).put(99, (byte) type).put(100, (byte) 0).put(101, (byte) 2);
        b.position(127);
        b.put(root).put(leaf).put(data);
        return b.array();
    }

    private File file(byte[] b) throws IOException {
        File f = tmp.newFile();
        Files.write(f.toPath(), b);
        return f;
    }

    @Test public void readsAPmtilesMap() throws Exception {
        for (boolean gzip : new boolean[]{true, false}) {
            try (PmTiles m = new PmTiles(file(archive(gzip, 2)))) {
                assertEquals("PNG-zero", new String(m.tile(0, 0, 0)));
                assertEquals("PNG-ocean", new String(m.tile(1, 0, 0)));
                assertEquals("PNG-ocean", new String(m.tile(1, 1, 1)));   // the third of a run of three
                assertNull(m.tile(1, 1, 0));                              // just after the run
                assertEquals("PNG-deep", new String(m.tile(2, 3, 3)));
                assertEquals("PNG-deep", new String(m.tile(2, 3, 3)));    // and from what it remembers
                assertNull(m.tile(2, 0, 0));
                assertNull(m.tile(3, 0, 0));
                assertEquals("PNG-zero", new String(m.sample()));
            }
        }
    }

    @Test public void saysWhyAMapCannotBeUsed() throws Exception {
        byte[] vector = archive(true, 1), old = archive(true, 2), text = new byte[500];
        old[7] = 2;
        for (byte[] b : new byte[][]{vector, old, text, new byte[3]}) {
            try { new PmTiles(file(b)).close(); fail("accepted"); } catch (IOException e) { assertNotNull(e.getMessage()); }
        }
        try { new PmTiles(file(vector)).close(); fail(); } catch (IOException e) { assertTrue(e.getMessage().contains("vector")); }
    }

    @Test public void aDamagedMapNeverDoesMoreThanFail() throws Exception {
        Random r = new Random(7);
        byte[] good = archive(false, 2);
        for (int i = 0; i < 400; i++) {   // each one is a real file, so these are slow
            byte[] b = good.clone();
            for (int k = 0; k <= r.nextInt(4); k++) b[8 + r.nextInt(b.length - 8)] = (byte) r.nextInt(256);
            if (r.nextInt(5) == 0) b = java.util.Arrays.copyOf(b, r.nextInt(b.length));
            File f = new File(tmp.getRoot(), "damaged");
            Files.write(f.toPath(), b);
            try (PmTiles m = new PmTiles(f)) {
                for (int z = 0; z < 4; z++) for (int x = 0; x < 1 << z; x++) m.tile(z, x, x);
                m.sample();
            } catch (IOException expected) { }
        }
    }

    // ---- a zipped tile folder ----

    private File zip(String... names) throws IOException {
        File f = tmp.newFile();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (String n : names) { z.putNextEntry(new ZipEntry(n)); if (!n.endsWith("/")) z.write(n.getBytes("UTF-8")); }
        }
        return f;
    }

    @Test public void readsAZippedTileFolder() throws Exception {
        try (ZipTiles m = new ZipTiles(zip("readme.txt", "maps/", "maps/topo/5/1/2.png", "maps/osm/5/1/2.png", "maps/osm/5/1/3.png"))) {
            assertEquals("maps/osm/5/1/2.png", new String(m.tile(5, 1, 2)));
            assertNull(m.tile(5, 1, 4));
            assertNull(m.tile(6, 1, 2));
            assertNotNull(m.sample());
        }
        try (ZipTiles m = new ZipTiles(zip("7/60/50.JPG"))) { assertNotNull(m.tile(7, 60, 50)); }
        try { new ZipTiles(zip("photo.png")).close(); fail(); } catch (IOException e) { assertTrue(e.getMessage().contains("zoom/x/y")); }
    }

    // ---- which pictures wadamesh can draw ----

    private static byte[] jpeg(String name) throws IOException {
        try (java.io.InputStream in = OfflineFilesTest.class.getResourceAsStream("/tile-" + name + ".jpg")) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    @Test public void knowsAUsableTile() throws Exception {
        byte[] good = jpeg("256");
        assertTrue(Jpeg.isTile(good));
        assertFalse(Jpeg.isTile(jpeg("255")));
        assertFalse(Jpeg.isTile(jpeg("512")));
        assertFalse(Jpeg.isTile(jpeg("256-progressive")));
        for (int n = 0; n < good.length; n++) assertFalse(Jpeg.isTile(java.util.Arrays.copyOf(good, n)));   // cut off anywhere
        assertFalse(Jpeg.isTile("<html>Sign in to this Wi-Fi</html>".repeat(9).getBytes("US-ASCII")));
        Random r = new Random(5);
        for (int i = 0; i < 20000; i++) { byte[] b = new byte[100 + r.nextInt(300)]; r.nextBytes(b); b[0] = -1; b[1] = -40; Jpeg.isTile(b); }
    }

    // ---- storage again ----

    @Test public void bytesComeBackUnchanged() throws Exception {
        byte[] b = new byte[70000];
        new Random(3).nextBytes(b);
        Saved s = new Saved(new File(tmp.getRoot(), "deep/er"), 1 << 20);
        assertTrue(s.put("x/y", b));
        assertArrayEquals(b, s.get("x/y"));
        assertTrue(s.date("x/y") > 0);
        assertEquals(0, s.date("none"));
    }
}
