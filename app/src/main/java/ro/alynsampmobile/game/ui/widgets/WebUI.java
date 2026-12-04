package ro.alynsampmobile.game.ui.widgets;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Keep;

import com.joom.paranoid.Obfuscate;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * AlynWeb: server-driven HTML/JS UI rendered in a hardened system WebView overlay.
 *
 * Security model: the server is considered untrusted.
 *  - HTML is loaded with an https base URL (no file:// / content:// access at all)
 *  - navigation outside the sandboxed base URL is blocked
 *  - mixed content is never allowed
 *  - the only JS-to-native surface is the strict AlynBridge message interface
 */
@Obfuscate
public class WebUI {
    private static final String TAG = "WebUI";

    private static final String BASE_URL = "https://alynweb.local/";
    private static final String TEST_PAGE_ASSET = "webui/index.html";

    /**
     * Injected into every server-provided page before its own scripts run.
     * Exposes the stable window.alynweb API and the dispatch hook used by
     * WebUI.sendEvent(). Pages may override window.alynweb; the contract is the same.
     */
    private static final String BRIDGE_SHIM =
            "(function(){"
            + "if(window.alynweb&&window.__alynwebDispatch)return;"
            + "var h={};"
            + "window.__alynwebDispatch=function(n,p){"
            + "var l=h[n]||[];for(var i=0;i<l.length;i++){try{l[i](p);}catch(e){}}}"
            + "window.alynweb={"
            + "on:function(n,cb){(h[n]=h[n]||[]).push(cb);},"
            + "emit:function(n,p){"
            + "var t=typeof p==='string'?p:JSON.stringify(p||{});"
            + "if(window.AlynBridge)window.AlynBridge.emit(String(n),t);},"
            + "close:function(){if(window.AlynBridge)window.AlynBridge.close();}"
            + "};"
            + "})();";

    private static String injectShim(String html) {
        String tag = "<script>" + BRIDGE_SHIM + "</script>";
        String lower = html.toLowerCase();

        int head = lower.indexOf("<head");
        if (head >= 0) {
            int openEnd = html.indexOf('>', head);
            if (openEnd >= 0) {
                return html.substring(0, openEnd + 1) + tag + html.substring(openEnd + 1);
            }
        }

        return tag + html;
    }

    public interface Listener {
        void _webEvent(int viewId, String event, String payload);
        void _webClosed(int viewId);
    }

    private final Activity activity;
    private final Listener listener;

    private final TouchFrame container;
    private FrameLayout webFrame;
    private TimingWebView webView;
    private TextView placeholder;

    private int viewId = -1;
    private boolean visible = false;
    private boolean interactive = true;
    private boolean warmedUp = false;

    // Tracks the in-flight page load so the "Loading..." placeholder can be
    // shown immediately and swapped out on the first finished paint.
    private boolean loadPending = false;
    private long loadStartMs = 0L;
    private Runnable placeholderTimeout;

    // Current normalized bounds (0.0 - 1.0), reapplied whenever the host lays out.
    private float boundsX = 0.0f, boundsY = 0.0f, boundsW = 1.0f, boundsH = 1.0f;

    public WebUI(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;

        container = new TouchFrame(activity);
        container.setVisibility(View.GONE);

        // Re-apply normalized bounds when the host is (re)laid out, e.g. the
        // first layout pass after addContentView or a screen-size change.
        container.addOnLayoutChangeListener((v, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                applyBounds();
            }
        });

        activity.addContentView(container, new FrameLayout.LayoutParams(-1, -1));
    }

    public boolean isVisible() {
        return visible;
    }

    /** Creates (or replaces) the current web view. Coordinates are normalized (0.0 - 1.0). */
    public void create(int id, float x, float y, float w, float h, boolean interactive) {
        this.viewId = id;
        this.interactive = interactive;
        this.boundsX = x;
        this.boundsY = y;
        this.boundsW = w;
        this.boundsH = h;

        ensureWebView();

        // Resume a WebView that was paused when a previous page was closed.
        // Global pauseTimers()/resumeTimers() are intentionally NOT used here:
        // they pause/resume every WebView in the process and that round-trip
        // showed up as a ~1s delay before the UI appeared on low-end devices.
        webView.onResume();

        webView.setFocusable(interactive);
        webView.setClickable(interactive);
        container.setInteractive(interactive);

        applyBounds();
        setVisible(id, visible);
    }

    /** Moves/resizes the current view without reloading its HTML. Normalized coordinates. */
    public void setBounds(int id, float x, float y, float w, float h) {
        if (id != viewId) return;

        this.boundsX = x;
        this.boundsY = y;
        this.boundsW = w;
        this.boundsH = h;
        applyBounds();
    }

    /**
     * Toggles whether this view swallows touches. When false the page is
     * display-only: the overlay stays on top (and stays visible), but every
     * touch falls through to the game/launcher view underneath.
     */
    public void setInteractive(int id, boolean interactive) {
        if (id != viewId) return;

        this.interactive = interactive;
        container.setInteractive(interactive);
        if (webView != null) {
            webView.setFocusable(interactive);
            webView.setClickable(interactive);
        }
    }

    public boolean isInteractive() {
        return interactive;
    }

    private void applyBounds() {
        if (webFrame == null) return;

        int cw = container.getWidth();
        int ch = container.getHeight();
        if (cw <= 0 || ch <= 0) return; // retried by the layout listener

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.max(1, (int) (boundsW * cw)),
                Math.max(1, (int) (boundsH * ch)));
        lp.leftMargin = (int) (boundsX * cw);
        lp.topMargin = (int) (boundsY * ch);
        webFrame.setLayoutParams(lp);
    }

    public void destroy(int id) {
        if (id != viewId) return;
        destroyCurrent();
    }

    public void destroyCurrent() {
        visible = false;
        viewId = -1;
        loadPending = false;
        if (placeholderTimeout != null) {
            container.removeCallbacks(placeholderTimeout);
            placeholderTimeout = null;
        }
        setPlaceholderVisible(false);
        container.setVisibility(View.GONE);
        if (webView != null) {
            // Stop the page but keep the WebView warm (paused, NOT reloaded
            // with about:blank and NOT globally timer-paused). Tearing it
            // down made every reopen pay ~1s of Chromium start-up on
            // low-end devices. A GONE, paused WebView costs almost nothing.
            webView.stopLoading();
            webView.onPause();
        }
    }

    public void setVisible(int id, boolean show) {
        if (id != viewId && id != -1) return;

        boolean wasVisible = visible;
        visible = show;
        container.setVisibility(show ? View.VISIBLE : View.GONE);

        if (webView != null) {
            if (show) {
                webView.onResume();
            } else if (wasVisible) {
                // Only pause when actually hiding a shown view: a CREATE
                // re-apply right after a load would otherwise pause the
                // WebView while its HTML is still coming in.
                webView.onPause();
            }
        }

        if (show && loadPending) {
            setPlaceholderVisible(true);
        }
    }

    public void loadHtml(int id, String html) {
        if (id != viewId || html == null) return;
        ensureWebView();

        long now = System.currentTimeMillis();
        loadStartMs = now;
        loadPending = true;
        webView.awaitFirstDraw();

        // Safety net: if onPageFinished never fires (broken page, renderer
        // hiccup) the placeholder must not stay on screen forever.
        if (placeholderTimeout != null) {
            container.removeCallbacks(placeholderTimeout);
        }
        placeholderTimeout = () -> {
            if (loadPending) {
                loadPending = false;
                setPlaceholderVisible(false);
                Log.w(TAG, "onPageFinished timed out, placeholder hidden");
            }
            placeholderTimeout = null;
        };
        container.postDelayed(placeholderTimeout, 5000);

        if (visible) {
            setPlaceholderVisible(true);
        }

        Log.i(TAG, "loadHtml: view=" + id + " html=" + html.length()
                + " bytes, t=" + now);
        webView.loadDataWithBaseURL(BASE_URL, injectShim(html), "text/html", "UTF-8", null);
    }

    public void executeJs(int id, String js) {
        if (id != viewId || js == null || webView == null) return;

        activity.runOnUiThread(() -> {
            if (webView != null) {
                webView.evaluateJavascript(js, null);
            }
        });
    }

    /** Server -> JS event, dispatched to window.alynweb handlers in the page. */
    public void sendEvent(int id, String event, String payload) {
        if (id != viewId || event == null || webView == null) return;

        String js = "window.__alynwebDispatch(" + JSONObject.quote(event) + ","
                + (payload == null ? "null" : JSONObject.quote(payload)) + ");";

        executeJs(id, js);
    }

    /** Suspends WebView rendering (called when the game pauses or the server asks). */
    public void pause(boolean paused) {
        if (webView == null) return;

        activity.runOnUiThread(() -> {
            if (webView == null) return;
            if (paused) {
                webView.onPause();
            } else {
                webView.onResume();
            }
        });
    }

    /** Local PoC page, toggled by the /webtest client command. */
    public void showTestPage() {
        // Partial, centered overlay: the game/launcher stays visible behind the
        // transparent edges and keeps receiving touches outside this rect.
        showTestPage(0.05f, 0.08f, 0.90f, 0.84f);
    }

    /** Same test page, but with explicit normalized bounds. */
    public void showTestPage(float x, float y, float w, float h) {
        if (visible) {
            setVisible(viewId, false);
            return;
        }

        String html = readAsset(TEST_PAGE_ASSET);
        if (html == null) {
            Log.e(TAG, "Missing test page asset: " + TEST_PAGE_ASSET);
            return;
        }

        create(0, x, y, w, h, true);
        loadHtml(0, html);
        setVisible(0, true);
    }

    /**
     * Creates the WebView and its Chromium renderer ahead of time, normally
     * while the loading screen is still covering the game. The first server
     * UI request then only has to load its HTML instead of paying the full
     * WebView start-up (~1s on Helio P35 / PowerVR class devices).
     */
    public void warmUp() {
        ensureWebView();

        if (!warmedUp) {
            warmedUp = true;
            Log.i(TAG, "warmUp: preloading empty page, t=" + System.currentTimeMillis());
            webView.loadDataWithBaseURL(BASE_URL, "<html><body></body></html>",
                    "text/html", "UTF-8", null);
        }
    }

    private void ensureWebView() {
        if (webView != null) return;

        webFrame = new FrameLayout(activity);

        webView = new TimingWebView(activity);
        webView.setBackgroundColor(Color.TRANSPARENT);
        // Let the framework pick the layer type. Forcing LAYER_TYPE_HARDWARE on
        // a fully transparent, full-screen WebView adds an extra offscreen
        // buffer on weak GPUs; the default (hardware accelerated, no explicit
        // layer) is cheaper here.
        webView.setLayerType(View.LAYER_TYPE_NONE, null);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        // The overlay is only visible while it is on screen; do not keep an
        // offscreen raster of the page in memory.
        settings.setOffscreenPreRaster(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        }

        webView.addJavascriptInterface(new Bridge(), "AlynBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // sandbox: block everything that is not an internal anchor/blank
                return !isInternalUrl(request.getUrl().toString());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (loadPending) {
                    loadPending = false;
                    setPlaceholderVisible(false);
                    Log.i(TAG, "onPageFinished in "
                            + (System.currentTimeMillis() - loadStartMs) + " ms");
                }
                if (placeholderTimeout != null) {
                    container.removeCallbacks(placeholderTimeout);
                    placeholderTimeout = null;
                }
            }
        });

        placeholder = new TextView(activity);
        placeholder.setText("Loading\u2026");
        placeholder.setTextColor(0xFF00E0FF);
        placeholder.setTextSize(15.0f);
        placeholder.setGravity(Gravity.CENTER);
        GradientDrawable placeholderBg = new GradientDrawable();
        placeholderBg.setColor(0xE6001428);
        placeholderBg.setCornerRadius(dp(10.0f));
        placeholder.setBackground(placeholderBg);
        placeholder.setClickable(false);
        placeholder.setFocusable(false);
        placeholder.setVisibility(View.GONE);

        // Placeholder is added after the WebView so it stays on top until
        // the page has painted; it is not clickable, so touches fall through.
        webFrame.addView(webView, new FrameLayout.LayoutParams(-1, -1));
        webFrame.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
        container.addView(webFrame, new FrameLayout.LayoutParams(-1, -1));
    }

    private void setPlaceholderVisible(boolean show) {
        if (placeholder == null) return;
        placeholder.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private float dp(float value) {
        return value * activity.getResources().getDisplayMetrics().density;
    }

    private boolean isInternalUrl(String url) {
        return url != null
                && (url.startsWith("about:")
                || url.startsWith("data:")
                || url.startsWith(BASE_URL));
    }

    private String readAsset(String path) {
        try (InputStream in = activity.getAssets().open(path);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toString("UTF-8");
        } catch (Exception e) {
            Log.e(TAG, "Failed to read asset " + path, e);
            return null;
        }
    }

    /**
     * WebView that logs the first onDraw after each load, so the real
     * perceived latency (load -> something on screen) shows up in logcat.
     */
    private static final class TimingWebView extends WebView {
        private boolean awaitingDraw = false;
        private long drawStartMs = 0L;

        TimingWebView(Context context) {
            super(context);
        }

        void awaitFirstDraw() {
            awaitingDraw = true;
            drawStartMs = System.currentTimeMillis();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (awaitingDraw) {
                awaitingDraw = false;
                Log.i(TAG, "first draw " + (System.currentTimeMillis() - drawStartMs)
                        + " ms after load");
            }
        }
    }

    /**
     * Full-screen host for the WebView. In interactive mode it behaves like a
     * normal FrameLayout; in display-only mode dispatchTouchEvent() returns
     * false, so the whole overlay — including the WebView rect — is transparent
     * to touches and the view underneath keeps handling them. Rendering is not
     * affected: the page is still composited on top.
     */
    private static final class TouchFrame extends FrameLayout {
        private volatile boolean interactive = true;

        TouchFrame(Context context) {
            super(context);
        }

        void setInteractive(boolean value) {
            interactive = value;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (!interactive) {
                return false;
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    /** The ONLY JS -> native surface. Kept by proguard via @Keep.
     *  Runs on the WebView bridge thread; everything is marshalled to the UI thread. */
    private class Bridge {
        @Keep
        @JavascriptInterface
        public void emit(final String event, final String payload) {
            final int id = viewId;
            if (id == -1) return;

            activity.runOnUiThread(() -> {
                if (listener != null && viewId == id) {
                    listener._webEvent(id,
                            event == null ? "" : event,
                            payload == null ? "" : payload);
                }
            });
        }

        @Keep
        @JavascriptInterface
        public void close() {
            final int id = viewId;
            if (id == -1) return;

            activity.runOnUiThread(() -> {
                if (listener != null && viewId == id) {
                    listener._webClosed(id);
                }
                setVisible(id, false);
            });
        }
    }
}
