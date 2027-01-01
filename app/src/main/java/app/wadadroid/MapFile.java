// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.io.Closeable;
import java.io.IOException;

/** A map in one file: picture tiles of 256 or 512 pixels, numbered as on every web map (y down). */
interface MapFile extends Closeable {
    /** The picture as it is in the file, or null if the map does not cover this place and zoom. */
    byte[] tile(int z, int x, int y) throws IOException;

    /** Any one picture, or null if the file is empty. */
    byte[] sample() throws IOException;
}
