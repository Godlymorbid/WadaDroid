// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Insets;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageButton;
import android.widget.TextView;

/** What the app's own screens share. They need no web page: the radio, the chats and the nodes are all in Java. */
abstract class Screen extends Activity {
    private static final int LOOK_MS = 3000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed = this::refresh, look = this::look;
    private boolean shown;

    /** Reads what it shows, again. On the main thread, while it is in sight. */
    abstract void refresh();

    boolean isShown() { return shown && !isDestroyed(); }

    void build(int layout) {
        setContentView(layout);
        View root = findViewById(R.id.screen);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, in) -> {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        } else root.setFitsSystemWindows(true);
        findViewById(R.id.back).setOnClickListener(v -> back());
        findViewById(R.id.tools).setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
    }

    void back() { finish(); }

    void title(String s) { text(R.id.title, s); setTitle(s); }
    void sub(String s) { text(R.id.sub, s); findViewById(R.id.sub).setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE); }

    private void text(int id, String s) { TextView t = findViewById(id); if (!s.contentEquals(t.getText())) t.setText(s); }

    void extra(int icon, int about, Runnable r) {
        ImageButton b = findViewById(R.id.extra);
        b.setVisibility(r == null ? View.GONE : View.VISIBLE);
        if (r == null) return;
        b.setImageResource(icon);
        b.setContentDescription(getString(about));
        b.setOnClickListener(v -> r.run());
    }

    /** How the link to the radio is. */
    String link() {
        if (MeshStore.linked()) return getString(R.string.w_connected_short);
        Radio r = Radio.get(this);
        LinkProblem p = r.problem();
        String name = r.wantedName();
        return p != null && !p.text.isEmpty() ? p.text : name.isEmpty() ? getString(R.string.c_offline) : getString(R.string.c_waiting, name);
    }

    private void look() {   // ages, and the link
        refresh();
        main.postDelayed(look, LOOK_MS);
    }

    @Override
    protected void onStart() {
        super.onStart();
        shown = true;
        MeshStore.watch(changed, true);
        Radio.get(this).near(true);
        look();
    }

    @Override
    protected void onStop() {
        shown = false;
        main.removeCallbacks(look);
        MeshStore.watch(changed, false);
        Radio.get(this).near(false);
        MeshStore.get(this).flush();   // the home screen may be next
        super.onStop();
    }
}