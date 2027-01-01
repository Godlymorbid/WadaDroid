// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An emulator has no Bluetooth radio to talk to. In a debug build the file files/test-radio (host:port)
 * takes the place of Bluetooth: test/radio.mjs listens there. Everything above BleLink is the real thing.
 */
final class TestLink implements Link {
    private final Radio radio;
    private final String host;
    private final int port;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService out = Executors.newSingleThreadExecutor();
    private Socket socket;
    private boolean up;
    private int turn;

    static Link of(Radio r) {
        File f = new File(r.c.getFilesDir(), "test-radio");
        if (!BuildConfig.DEBUG || !f.exists()) return null;
        try {
            String[] s = new String(Files.readAllBytes(f.toPath())).trim().split(":");
            return new TestLink(r, s[0], Integer.parseInt(s[1]));
        } catch (IOException | RuntimeException e) { return null; }
    }

    private TestLink(Radio r, String host, int port) { radio = r; this.host = host; this.port = port; }

    private static JSONObject me() throws JSONException { return new JSONObject().put("id", "TE:ST").put("name", "MeshCore-Test"); }

    @Override public void pick(Bridge.Reply r) {
        radio.c.getSharedPreferences("ble", 0).edit().putString("TE:ST", "MeshCore-Test").apply();
        try { r.ok(me().toString()); } catch (JSONException e) { r.fail("json"); }
    }
    @Override public String known() throws JSONException { return new JSONArray().put(me()).toString(); }
    @Override public void fix(String code, Bridge.Reply r) { r.ok(""); }
    @Override public void visible(boolean now) { }
    @Override public void await(String id) { open(id, null, 600000); }
    @Override public void connect(String id, boolean asked, Bridge.Reply r) { if (up) r.ok(""); else open(id, r, 3000); }

    private void open(String id, Bridge.Reply r, long ms) {
        close();
        int mine = ++turn;
        new Thread(() -> {
            long end = System.currentTimeMillis() + ms;
            while (mine == turn) {
                try {
                    Socket s = new Socket();
                    s.connect(new InetSocketAddress(host, port), 2000);
                    InputStream in = s.getInputStream();
                    if (in.read() != '!') throw new IOException("out of range");   // the forwarded port is there even without the radio
                    main.post(() -> {
                        if (mine != turn) { shut(s); return; }
                        socket = s;
                        up = true;
                        radio.up(MeshStore.BLE, id, r != null);
                        if (r != null) r.ok("");
                    });
                    read(in, mine);
                    return;
                } catch (IOException e) {
                    if (System.currentTimeMillis() > end) {
                        main.post(() -> { if (mine == turn) { if (r != null) r.fail("not there"); radio.failed(); } });
                        return;
                    }
                    try { Thread.sleep(500); } catch (InterruptedException x) { return; }
                }
            }
        }, "test radio").start();
    }

    private void read(InputStream in, int mine) {
        Deframer d = new Deframer(Deframer.FROM_NODE, f -> main.post(() -> { if (mine == turn) radio.got(MeshStore.BLE, f); }));
        byte[] b = new byte[4096];
        try { for (int n; (n = in.read(b)) > 0; ) d.add(java.util.Arrays.copyOf(b, n)); } catch (IOException ignored) { }
        main.post(() -> { if (mine == turn && up) { close(); radio.lost(MeshStore.BLE); } });
    }

    @Override public void write(byte[] f, Bridge.Reply r) {
        Socket s = socket;
        out.execute(() -> {
            try { s.getOutputStream().write(Radio.marked(Deframer.TO_NODE, f)); main.post(() -> r.ok("")); }
            catch (IOException | RuntimeException e) { main.post(() -> r.fail("write")); }
        });
    }

    @Override public void close() {
        turn++;
        up = false;
        if (socket != null) shut(socket);
        socket = null;
    }

    private void shut(Socket s) { out.execute(() -> { try { s.close(); } catch (IOException ignored) { } }); }
}
