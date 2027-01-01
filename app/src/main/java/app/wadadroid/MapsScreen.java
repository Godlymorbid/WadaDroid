// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.format.Formatter;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** The More menu's "Offline maps": what is on the phone, adding a map file, making room. */
final class MapsScreen {
    private final MainActivity a;

    MapsScreen(MainActivity a) { this.a = a; }

    void show() {
        List<File> maps = a.maps.list();
        new Thread(() -> {
            long tiles = a.saved.used();   // counts files: not on the main thread
            a.runOnUiThread(() -> { if (!a.isFinishing()) show(maps, tiles); });
        }).start();
    }

    private void show(List<File> maps, long tiles) {
        String[] rows = new String[maps.size() + 1];
        for (int i = 0; i < maps.size(); i++) rows[i] = maps.get(i).getName() + "\n" + size(maps.get(i).length());
        rows[maps.size()] = "Seen before, kept on this phone\n" + size(tiles);
        new AlertDialog.Builder(a).setTitle("Offline maps")
                .setItems(rows, (d, i) -> { if (i < maps.size()) remove(maps.get(i)); else clear(tiles); })
                .setPositiveButton("Add a map file", (d, w) -> choose())
                .setNegativeButton("Close", null).show();
    }

    private String size(long n) { return Formatter.formatShortFileSize(a, n); }

    private void remove(File map) {
        new AlertDialog.Builder(a).setTitle("Remove this map?").setMessage(map.getName() + " is deleted from this app. The file you added it from stays.")
                .setPositiveButton("Remove", (d, w) -> { a.maps.remove(map.getName()); MapWidget.mapsChanged(a); show(); })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void clear(long tiles) {
        if (tiles == 0) {
            new AlertDialog.Builder(a).setMessage("Map pieces you look at while you have internet are kept here, so they are there again without it.")
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        new AlertDialog.Builder(a).setTitle("Clear what was kept?")
                .setMessage("Deletes " + size(tiles) + " of map pieces, heights and Store files. Without internet the map is then empty, except for map files you added.")
                .setPositiveButton("Clear", (d, w) -> new Thread(() -> { a.saved.clear(); MapWidget.mapsChanged(a); }).start())
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void choose() {
        // These files have no type Android knows, so all are shown.
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        a.launch(i, (code, data) -> { if (code == Activity.RESULT_OK && data != null && data.getData() != null) add(data.getData()); });
    }

    @SuppressWarnings("deprecation")   // ProgressDialog: exactly what is needed here
    private void add(Uri u) {
        String name = "map";
        long size = -1;
        try (Cursor c = a.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) name = c.getString(0);
                if (!c.isNull(1)) size = c.getLong(1);
            }
        } catch (RuntimeException ignored) { }   // some file apps answer nothing
        AtomicBoolean stop = new AtomicBoolean();
        ProgressDialog p = new ProgressDialog(a);
        p.setTitle("Adding the map");
        p.setMessage(name);
        p.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        p.setIndeterminate(size <= 0);
        p.setMax((int) Math.max(1, size >> 20));
        p.setProgressNumberFormat(size > 0 ? "%1d of %2d MB" : null);
        p.setCanceledOnTouchOutside(false);
        p.setButton(AlertDialog.BUTTON_NEGATIVE, a.getString(android.R.string.cancel), (d, w) -> stop.set(true));
        p.setOnCancelListener(d -> stop.set(true));
        p.show();
        String title = name;
        long bytes = size;
        new Thread(() -> {
            String problem = null;
            try (InputStream in = a.getContentResolver().openInputStream(u)) {
                if (in == null) throw new IOException("The file could not be opened.");
                a.maps.add(in, title, bytes, n -> { p.setProgress((int) (n >> 20)); return !stop.get(); });
                MapWidget.mapsChanged(a);
            } catch (IOException | RuntimeException e) {
                problem = e.getMessage() == null ? "The file could not be read." : e.getMessage();
            }
            String why = problem;
            a.runOnUiThread(() -> {
                if (a.isDestroyed()) return;
                p.dismiss();
                if (stop.get()) return;
                if (why == null) Toast.makeText(a, "Map added", Toast.LENGTH_SHORT).show();
                else new AlertDialog.Builder(a).setTitle("The map was not added").setMessage(why).setPositiveButton(android.R.string.ok, null).show();
            });
        }, "add map").start();
    }
}
