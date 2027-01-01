// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** A zipped tile folder (.../zoom/x/y.png), such as the maps/osm folder of a wadamesh SD card. */
final class ZipTiles implements MapFile {
    private static final Pattern TILE = Pattern.compile("(|.*/)\\d{1,2}/\\d{1,7}/\\d{1,7}(\\.(?i:png|jpe?g|webp))");
    private static final int MAX_TILE = 4 << 20;

    private final ZipFile zip;
    private String folder, ending;
    private ZipEntry any;

    ZipTiles(File f) throws IOException {
        zip = new ZipFile(f);
        for (Enumeration<? extends ZipEntry> all = zip.entries(); all.hasMoreElements(); ) {
            ZipEntry e = all.nextElement();
            Matcher m = TILE.matcher(e.getName());
            if (!m.matches()) continue;
            boolean street = m.group(1).endsWith("osm/");   // a card can hold several maps
            if (folder != null && !street) continue;
            folder = m.group(1);
            ending = m.group(2);
            any = e;
            if (street) break;
        }
        if (folder == null) {
            zip.close();
            throw new IOException("There are no map tiles (zoom/x/y.png) in this zip file.");
        }
    }

    @Override public byte[] tile(int z, int x, int y) throws IOException {
        ZipEntry e = zip.getEntry(folder + z + "/" + x + "/" + y + ending);
        return e == null ? null : read(e);
    }

    @Override public byte[] sample() throws IOException { return read(any); }

    private byte[] read(ZipEntry e) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        try (InputStream in = zip.getInputStream(e)) {
            for (int n; (n = in.read(b)) > 0; ) {
                out.write(b, 0, n);
                if (out.size() > MAX_TILE) return null;
            }
        }
        return out.toByteArray();
    }

    @Override public void close() throws IOException { zip.close(); }
}
