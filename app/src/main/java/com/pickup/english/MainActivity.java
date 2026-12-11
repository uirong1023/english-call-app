package com.pickup.english;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

public class MainActivity extends Activity {
    static volatile MainActivity current;

    WebView web;
    Bridge bridge;
    private volatile boolean pageReady = false;
    private volatile boolean open = false;
    private String pendingLaunch = null;
    private int insetTop, insetBottom;
    private boolean keyboard;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        Ringer.channels(this);

        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }

        FrameLayout root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            applyInsets(in);
            return in;
        });

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setBackgroundColor(getColor(R.color.bg));

        bridge = new Bridge(this);
        web.addJavascriptInterface(bridge, "Native");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                bridge.openUrl(u.toString());
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                pushInsets();
            }
        });

        handleIntent(getIntent());
        web.loadUrl("file:///android_asset/www/index.html");
    }

    // ---------- launch actions (ring / answer) ----------

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        String a = i.getAction();
        boolean isRing = Ringer.ACTION_RING.equals(a);
        boolean isAnswer = Ringer.ACTION_ANSWER.equals(a);
        if (!isRing && !isAnswer) return;
        setIntent(new Intent(this, MainActivity.class));
        if ((i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        long at = i.getLongExtra("at", 0);
        // Only act on the call that is still ringing.
        if (at != Store.ringAt(this) || !"ringing".equals(Store.ringState(this))) return;
        String who = i.getStringExtra("who");
        if (who == null) who = Store.ringWho(this);
        showOverLock(true);
        if (isAnswer) {
            Ringer.cancel(this);
            Store.setRingState(this, "answered");
        }
        dispatchLaunch(Ringer.launchJson(isAnswer ? "answer" : "ring", who, at));
    }

    synchronized void dispatchLaunch(String json) {
        if (pageReady && bridge != null) {
            bridge.emit("launch", json);
        } else {
            pendingLaunch = json;
        }
    }

    synchronized String takeLaunch() {
        String v = pendingLaunch;
        pendingLaunch = null;
        return v == null ? "" : v;
    }

    synchronized void markReady() {
        pageReady = true;
        runOnUiThread(this::pushInsets);
    }

    boolean isPageReady() { return pageReady; }

    boolean isOpen() { return open; }

    void onRingEnded(String state) {
        if (bridge != null && pageReady) bridge.emit("ringend", "{\"state\":\"" + state + "\"}");
    }

    // ---------- window helpers ----------

    void showOverLock(boolean on) {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(on);
            setTurnScreenOn(on);
        } else {
            int f = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON;
            if (on) getWindow().addFlags(f); else getWindow().clearFlags(f);
        }
    }

    void keepAwake(boolean on) {
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @SuppressWarnings("deprecation")
    void setBarIcons(boolean darkIcons) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            c.setSystemBarsAppearance(darkIcons ? mask : 0, mask);
        } else {
            View d = getWindow().getDecorView();
            int f = d.getSystemUiVisibility();
            int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 27) light |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            d.setSystemUiVisibility(darkIcons ? (f | light) : (f & ~light));
        }
    }

    @SuppressWarnings("deprecation")
    private void applyInsets(WindowInsets in) {
        int top, bottom, ime = 0;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets sb = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            top = sb.top;
            bottom = sb.bottom;
            ime = in.getInsets(WindowInsets.Type.ime()).bottom;
        } else {
            top = in.getSystemWindowInsetTop();
            bottom = in.getSystemWindowInsetBottom();
            float d = getResources().getDisplayMetrics().density;
            if (bottom > 120 * d) { ime = bottom; bottom = 0; }
        }
        keyboard = ime > bottom;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) web.getLayoutParams();
        int margin = keyboard ? ime : 0;
        if (lp.bottomMargin != margin) {
            lp.bottomMargin = margin;
            web.setLayoutParams(lp);
        }
        insetTop = top;
        insetBottom = keyboard ? 0 : bottom;
        pushInsets();
    }

    private void pushInsets() {
        if (web == null) return;
        float d = getResources().getDisplayMetrics().density;
        web.evaluateJavascript("window.__insets&&window.__insets(" + Math.round(insetTop / d) + ","
                + Math.round(insetBottom / d) + "," + keyboard + ")", null);
    }

    // ---------- lifecycle ----------

    @Override
    protected void onResume() {
        super.onResume();
        open = true;
        current = this;
        if (pageReady) bridge.emit("resume", "{}");
    }

    @Override
    protected void onPause() {
        super.onPause();
        open = false;
        if (pageReady) bridge.emit("pause", "{}");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        bridge.onPermResult(code, ok);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("window.__back?window.__back():false", v -> {
            if (!"true".equals(v)) moveTaskToBack(true);
        });
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        if (bridge != null) bridge.destroy();
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
