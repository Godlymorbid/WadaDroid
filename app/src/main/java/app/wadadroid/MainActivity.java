// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.util.SparseArray;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.ConsoleMessage;
import android.webkit.GeolocationPermissions;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/** One full-screen WebView showing the bundled wadamesh page; see {@link LocalSite} and {@link Bridge}. */
public class MainActivity extends Activity {
    static final String TAG = "WadaDroid";

    interface Result { void done(int code, Intent data); }
    interface Granted { void done(boolean ok); }

    private FrameLayout root;
    private WebView web;
    private Bridge bridge;
    private int nextRequest = 100;
    private final SparseArray<Result> results = new SparseArray<>();
    private final SparseArray<Granted> grants = new SparseArray<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            // Keep the page clear of the system bars, the camera cutout and the keyboard.
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, in) -> {
                Insets i = in.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        startWeb();
    }

    private void startWeb() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        bridge = new Bridge(this, web);
        web.addJavascriptInterface(bridge, "WadaNative");
        web.setWebViewClient(new Client(new LocalSite(getAssets())));
        web.setWebChromeClient(new Chrome());
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.loadUrl(LocalSite.ORIGIN + "/");
    }

    private class Client extends WebViewClient {
        private final LocalSite site;
        Client(LocalSite site) { this.site = site; }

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
            bridge.reset();   // a reload starts over: drop the old page's radio link
        }
        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            bridge.reset();
            root.removeView(web);
            web.destroy();
            startWeb();
            return true;
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public boolean onConsoleMessage(ConsoleMessage m) {
            if (BuildConfig.DEBUG) Log.d(TAG, "js: " + m.message());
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

    void launch(Intent i, Result r) {
        int id = nextRequest++;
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
        if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(i.getAction())) bridge.usbAttached();
    }

    /** Back closes what the page has open, else it is wadamesh's own Back key. */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("(function(){var d=document.getElementById('connect-dlg');"
                + "if(d&&d.open){d.close();return;}"
                + "var m=document.getElementById('more-menu');if(m&&!m.hidden){document.body.click();return;}"
                + "try{if(wadamesh.running())wadamesh._m()._wadaWebKey(0x1B);}catch(e){}})()", null);
    }

    @Override
    protected void onDestroy() {
        bridge.destroy();
        root.removeAllViews();
        web.destroy();
        super.onDestroy();
    }
}
