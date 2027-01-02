// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.webkit.ConsoleMessage;
import android.webkit.GeolocationPermissions;
import android.webkit.JsResult;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.List;

/** One full-screen WebView showing the bundled wadamesh page; see {@link LocalSite} and {@link Bridge}. */
public class MainActivity extends Activity {
    static final String TAG = "WadaDroid";
    private static final int SLEEP_MS = 30000;
    static final int SAVE = 99;   // a fixed number, so that an answer whose asker is gone is recognized
    @TargetApi(30)
    private static final int BARS = Build.VERSION.SDK_INT < 30 ? 0 : WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
    private static final int BACKGROUND = 0xff000400;   // the page's own

    interface Result { void done(int code, Intent data); }
    interface Granted { void done(boolean ok); }

    private FrameLayout root;
    private WebView web;
    private Bridge bridge;
    Net net;
    Saved saved;
    Maps maps;
    LocalSite site;
    volatile String backEdges = "0,0";
    private int keyboard = 0;           // its height over the page, in CSS pixels
    private boolean keyboardMoving;
    private boolean loaded, started, restartWeb;
    private final Runnable sleep = this::sleep;
    private int crashes;
    private long lastCrash, backAsked;
    private volatile String chat = "";   // the one to open
    private volatile long chatAsked;
    private int nextRequest = 100;
    private final SparseArray<Result> results = new SparseArray<>();
    private final SparseArray<Granted> grants = new SparseArray<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        saved = new Saved(new File(getFilesDir(), "saved"), 200L << 20);
        maps = new Maps(new File(getFilesDir(), "maps"));
        net = new Net(this, there -> { if (bridge != null) bridge.internet(there); }, LocalSite::probe);
        site = new LocalSite(getAssets(), saved, maps, net);
        root = new FrameLayout(this);
        root.setBackgroundColor(BACKGROUND);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            // Keep the page clear of the system bars and the camera cutout. The keyboard covers
            // it: the page is told how much, and shows the field itself.
            getWindow().setDecorFitsSystemWindows(false);
            // They are reported one by one while the app starts, and wadamesh starts over when the
            // window gets shorter: so ask for all of them now, and believe that for the first seconds.
            Insets bars = getWindowManager().getCurrentWindowMetrics().getWindowInsets().getInsets(BARS);
            long settled = SystemClock.elapsedRealtime() + 3000;
            root.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            root.postDelayed(root::requestApplyInsets, 3100);
            root.setOnApplyWindowInsetsListener((v, in) -> {
                Insets i = in.getInsets(BARS);
                if (SystemClock.elapsedRealtime() < settled) i = Insets.max(i, bars);
                v.setPadding(i.left, i.top, i.right, i.bottom);
                Insets g = in.getInsets(WindowInsets.Type.systemGestures());
                backEdges = css(g.left - i.left) + "," + css(g.right - i.right);
                keyboard = css(in.getInsets(WindowInsets.Type.ime()).bottom - i.bottom);
                if (!keyboardMoving) bridge.keyboard(keyboard, 0);
                return WindowInsets.CONSUMED;
            });
            followKeyboard();
        } else if (Build.VERSION.SDK_INT == 29) {
            root.setOnApplyWindowInsetsListener((v, in) -> {
                WindowInsets all = v.getRootWindowInsets();   // in `in` the window's own frame has used up the edges
                if (all == null) all = in;
                Insets g = all.getSystemGestureInsets(), i = all.getSystemWindowInsets();
                backEdges = css(g.left - i.left) + "," + css(g.right - i.right);
                return v.onApplyWindowInsets(in);
            });
        }
        applyOrientation();
        // Android hands out the same intent again when the app comes back from the list of recent ones.
        if (state == null && (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) want(getIntent());
        startWeb();
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (b > t) v.post(this::load); });
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
    }

    /** Once the window has its size: wadamesh lays itself out for the size it starts with. */
    private void load() {
        if (loaded || web == null) return;
        loaded = true;
        web.loadUrl(LocalSite.ORIGIN + "/");
    }

    /** Phones stay upright unless the user wants otherwise: turning restarts wadamesh in its other layout. */
    void applyOrientation() {
        boolean free = getResources().getConfiguration().smallestScreenWidthDp >= 600 || rotates();
        setRequestedOrientation(free ? ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED : ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT);
    }

    boolean rotates() { return getPreferences(MODE_PRIVATE).getBoolean("rotate", false); }

    void setRotates(boolean on) {
        getPreferences(MODE_PRIVATE).edit().putBoolean("rotate", on).apply();
        applyOrientation();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        applyOrientation();   // a fold or a move to another screen
    }

    private int css(int px) { return Math.max(0, Math.round(px / getResources().getDisplayMetrics().density)); }

    /** The page slides along: it gets the final height and the time once, as the keyboard sets off. */
    @TargetApi(30)
    private void followKeyboard() {
        root.setWindowInsetsAnimationCallback(new WindowInsetsAnimation.Callback(WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
            private boolean isKeyboard(WindowInsetsAnimation a) { return (a.getTypeMask() & WindowInsets.Type.ime()) != 0; }
            @Override public void onPrepare(WindowInsetsAnimation a) { if (isKeyboard(a)) keyboardMoving = true; }
            @Override public WindowInsetsAnimation.Bounds onStart(WindowInsetsAnimation a, WindowInsetsAnimation.Bounds b) {
                if (isKeyboard(a)) bridge.keyboard(keyboard, Math.max(0, a.getDurationMillis()));
                return b;
            }
            @Override public WindowInsets onProgress(WindowInsets in, List<WindowInsetsAnimation> all) { return in; }
            @Override public void onEnd(WindowInsetsAnimation a) {
                if (!isKeyboard(a)) return;
                keyboardMoving = false;
                bridge.keyboard(keyboard, 0);
            }
        });
    }

    private void startWeb() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        web = new WebView(this);
        web.resumeTimers();   // stopped for all pages of the app, also those to come: see sleep()
        web.setBackgroundColor(BACKGROUND);
        // The hidden text field is for messages: nothing for a password app to fill in or keep.
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        bridge = new Bridge(this, web);
        web.addJavascriptInterface(bridge, "WadaNative");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private class Client extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            return site.handle(r);
        }
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            // The bridge must never be offered to another site: links open in the browser.
            Uri u = r.getUrl();
            if (LocalSite.isLocal(u)) return false;
            if ("https".equals(u.getScheme()) || "http".equals(u.getScheme())) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException ignored) { }
            }
            return true;
        }
        @Override
        public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
            bridge.reset();
        }
        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            bridge.destroy();
            root.removeView(web);
            web.destroy();
            web = null;
            long now = SystemClock.elapsedRealtime();
            crashes = now - lastCrash < 60000 ? crashes + 1 : 1;
            lastCrash = now;
            if (crashes > 3) {   // it would only go on like this
                Toast.makeText(MainActivity.this, "WadaDroid keeps stopping. Try updating Android System WebView.", Toast.LENGTH_LONG).show();
                finish();
            } else if (started) restart();
            else restartWeb = true;   // killed for its memory in the background: not needed until it is looked at
            return true;
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public boolean onConsoleMessage(ConsoleMessage m) {
            if (BuildConfig.DEBUG) Log.d(TAG, "js: " + m.message());
            return true;
        }
        /** "Disconnect from your node? What..." becomes a title, the rest, and a button that says "Disconnect". */
        @Override
        public boolean onJsConfirm(WebView v, String url, String text, JsResult r) {
            int q = text.indexOf('?') + 1;
            String verb = text.split("[ ?]", 2)[0];
            new AlertDialog.Builder(MainActivity.this).setTitle(q > 0 ? text.substring(0, q) : null)
                    .setMessage(text.substring(q).trim())
                    .setPositiveButton(q > 0 ? verb : getString(android.R.string.ok), (d, w) -> r.confirm())
                    .setNegativeButton(android.R.string.cancel, (d, w) -> r.cancel())
                    .setOnCancelListener(d -> r.cancel()).show();
            return true;
        }
        @Override
        public boolean onJsAlert(WebView v, String url, String text, JsResult r) {
            new AlertDialog.Builder(MainActivity.this).setMessage(text).setPositiveButton(android.R.string.ok, null)
                    .setOnDismissListener(d -> r.confirm()).show();
            return true;
        }
        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
            if (!LocalSite.isLocal(Uri.parse(origin))) { cb.invoke(origin, false, false); return; }
            ask(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION},
                    ok -> cb.invoke(origin, ok || has(Manifest.permission.ACCESS_COARSE_LOCATION), false));
        }
        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            // The page checks the content itself; .tar has no reliable type on Android.
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            launch(i, (code, data) -> cb.onReceiveValue(
                    code == RESULT_OK && data != null && data.getData() != null ? new Uri[]{data.getData()} : null));
            return true;
        }
    }

    // ---- small helpers for the bridge ----

    void launch(Intent i, Result r) { launch(i, nextRequest++, r); }

    void launch(Intent i, int id, Result r) {
        results.put(id, r);
        try {
            startActivityForResult(i, id);
        } catch (ActivityNotFoundException | SecurityException e) {
            results.remove(id);
            r.done(RESULT_CANCELED, null);
        }
    }

    boolean has(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    void ask(String[] permissions, Granted g) {
        boolean all = true;
        for (String p : permissions) all &= has(p);
        if (all) { g.done(true); return; }
        int id = nextRequest++;
        grants.put(id, g);
        requestPermissions(permissions, id);
    }

    @Override
    protected void onActivityResult(int id, int code, Intent data) {
        Result r = results.get(id);
        results.remove(id);
        if (r != null) r.done(code, data);
        else if (id == SAVE && code == RESULT_OK)   // Android closed the app behind its save screen, and the data with it
            Toast.makeText(this, "Not saved: WadaDroid was restarted. Please save again.", Toast.LENGTH_LONG).show();
    }

    @Override
    public void onRequestPermissionsResult(int id, String[] permissions, int[] got) {
        Granted g = grants.get(id);
        grants.remove(id);
        if (g == null) return;
        boolean all = got.length > 0;
        for (int x : got) all &= x == PackageManager.PERMISSION_GRANTED;
        g.done(all);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (web != null && UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(i.getAction())) bridge.usbAttached();
        if (want(i) && web != null) bridge.chatWanted();
    }

    // ---- the chat of a tapped notification. The page asks for it, for it may still have to load. ----

    /** name: what to look for, "" to only open the app. The data makes it one of its own for each chat. */
    static PendingIntent toChat(Context c, String chat, String name, String text) {
        Intent i = new Intent(c, MainActivity.class).setData(Uri.fromParts("chat", chat, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("name", name).putExtra("text", text);
        return PendingIntent.getActivity(c, 20, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private boolean want(Intent i) {
        String name = i.getData() != null && "chat".equals(i.getData().getScheme()) ? i.getStringExtra("name") : null;
        if (name == null || name.isEmpty()) return false;
        String text = i.getStringExtra("text");
        try { chat = new JSONObject().put("name", name).put("text", text == null ? "" : text).toString(); }
        catch (JSONException e) { return false; }
        chatAsked = SystemClock.elapsedRealtime();
        return true;
    }

    String chat() { return SystemClock.elapsedRealtime() - chatAsked < 60000 ? chat : ""; }
    void chatDone() { chat = ""; }

    /** Without it the app works the same, but Android hides what keeps it running. */
    void askNotifications(Granted g) {
        if (Build.VERSION.SDK_INT >= 33) ask(new String[]{Manifest.permission.POST_NOTIFICATIONS}, g); else g.done(Alerts.allowed(this));
    }

    void cannotNotify() { Toast.makeText(this, R.string.a_blocked, Toast.LENGTH_LONG).show(); }

    void openNotificationSettings() {
        try { startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())); }
        catch (ActivityNotFoundException e) { cannotNotify(); }
    }

    private void restart() {
        restartWeb = false;
        loaded = false;
        startWeb();
        root.post(this::load);
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        root.removeCallbacks(sleep);
        if (restartWeb) restart(); else if (web != null) web.resumeTimers();
        MapWidget.online(site);
        net.inSight(true);
        Alerts.inSight(this, true);
        Radio.get(this).visible(true);
        MeshStore.get(this).flush();
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) WidgetPins.front(this);
    }

    @Override
    protected void onStop() {
        started = false;
        MapWidget.online(null);
        net.inSight(false);
        Alerts.inSight(this, false);
        Radio.get(this).visible(false);
        Here.note(this);
        MeshStore.get(this).flush();   // the home screen is about to show
        root.postDelayed(sleep, SLEEP_MS);
        super.onStop();
    }

    /**
     * The app was left and the page has saved what it had. Its timers would go on once a second for as long
     * as the app stays connected to the radio, which can be all day.
     */
    private void sleep() {
        if (started || web == null) return;
        if (bridge.wifi) root.postDelayed(sleep, SLEEP_MS);   // that link lives in the page
        else web.pauseTimers();
    }

    @Override
    @SuppressWarnings("deprecation")   // Android 12 and older
    public void onBackPressed() { back(); }

    /** The page decides: something of its own to close, wadamesh's Back key, or nothing left to go back to. */
    private void back() {
        if (web == null || !loaded) { moveTaskToBack(true); return; }
        web.evaluateJavascript("window.WadaBridge?(WadaBridge.back(),1):0", v -> { if (!"1".equals(v)) nothingToGoBackTo(); });
    }

    void nothingToGoBackTo() {
        long now = SystemClock.elapsedRealtime();
        if (now - backAsked < 3000) { backAsked = 0; moveTaskToBack(true); return; }
        backAsked = now;
        Toast.makeText(this, "Go back again to leave", Toast.LENGTH_SHORT).show();
    }

    void about() {
        AlertDialog d = new AlertDialog.Builder(this).setTitle("WadaDroid " + BuildConfig.VERSION_NAME)
                .setMessage(R.string.about)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton("wadamesh.com", (x, w) -> browse("https://wadamesh.com/"))
                .setNegativeButton("Project page", (x, w) -> browse("https://github.com/Godlymorbid/WadaDroid")).show();
        ((TextView) d.findViewById(android.R.id.message)).setTextIsSelectable(true);
    }

    private void browse(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (ActivityNotFoundException ignored) { }
    }

    @Override
    protected void onDestroy() {
        root.removeCallbacks(sleep);
        net.close();
        WifiRoute.to(this, "");
        if (web != null) bridge.destroy();
        root.removeAllViews();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
