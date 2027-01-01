// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import java.io.File;
import java.io.IOException;

/** An .mbtiles map: an SQLite file with one picture per row (github.com/mapbox/mbtiles-spec). */
final class MbTiles implements MapFile {
    private final SQLiteDatabase db;

    MbTiles(File f) throws IOException {
        SQLiteDatabase open = null;
        String format = null;
        try {
            open = SQLiteDatabase.openDatabase(f.getPath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                    damaged -> { });   // Android's own way is to delete the file
            try (Cursor c = open.rawQuery("SELECT value FROM metadata WHERE name='format'", null)) {
                if (c.moveToFirst()) format = c.getString(0);
            } catch (SQLiteException noMetadata) { }
            open.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level=0 LIMIT 0", null).close();
        } catch (SQLiteException e) {
            if (open != null) open.close();
            throw new IOException("This is not a map file (.mbtiles).", e);
        }
        if ("pbf".equals(format)) {
            open.close();
            throw new IOException("This is a vector map. WadaDroid needs a picture (raster) map.");
        }
        db = open;
    }

    /** Rows count from the bottom here. */
    @Override public byte[] tile(int z, int x, int y) throws IOException {
        return one("SELECT tile_data FROM tiles WHERE zoom_level=" + z + " AND tile_column=" + x
                + " AND tile_row=" + ((1 << z) - 1 - y));
    }

    @Override public byte[] sample() throws IOException { return one("SELECT tile_data FROM tiles LIMIT 1"); }

    private byte[] one(String sql) throws IOException {
        try (Cursor c = db.rawQuery(sql, null)) {
            return c.moveToFirst() ? c.getBlob(0) : null;
        } catch (RuntimeException e) {   // damaged, or a picture too big for a cursor
            throw new IOException("The map file is damaged.", e);
        }
    }

    @Override public void close() { db.close(); }
}
