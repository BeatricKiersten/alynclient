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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AlynWeb: server-driven HTML/JS UI rendered in hardened system WebView overlays.
 *
 * Multiple views can be alive at the same time, each addressed by the server
 * through its own viewid. Two kinds of views exist (flag in the CREATE opcode):
 *
 *  - SHARED (default): uses a WebView from a small pre-warmed pool. When the
 *    view is destroyed the WebView is cleared and returned to the pool, so
 *    reopening a shared panel never pays Chromium start-up.
 *
 *  - STATIC (dedicated): the WebView is pinned to its viewid and is never
 *    shared or pooled. Its DOM/JS state survives hides, so the server can
 *    update it cheaply (Web_Send / Web_Execute) instead of reloading it.
 *    Meant for HUD-like panels: plain HTML, non-interactive, no animation.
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

    /** CREATE state flag: pooled, reusable WebView (also the default for old servers). */
    public static final int STATE_SHARED = 0;
    /** CREATE state flag: dedicated WebView pinned to this viewid. */
    public static final int STATE_STATIC = 1;

    /** How many WebViews are pre-warmed in the shared pool during the loading screen. */
    private static final int SHARED_POOL_SIZE = 2;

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

    /** Full-screen host; only visible while at least one view is visible. */
    private final FrameLayout container;

    /** All live views by viewid (both shared and static). */
    private final Map<Integer, ViewEntry> views = new HashMap<>();

    /** Idle, pre-warmed WebViews for shared views (paused + hidden). */
    private final Deque<ViewEntry> sharedPool = new ArrayDeque<>();

    private boolean warmedUp = false;

    public WebUI(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;

        container = new FrameLayout(activity);
        container.setVisibility(View.GONE);

        // Re-apply normalized bounds when the host is (re)laid out, e.g. the
        // first layout pass after addContentView or a screen-size change.
        container.addOnLayoutChangeListener((v, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                for (ViewEntry entry : views.values()) {
                    applyBounds(entry);
                }
            }
        });

        activity.addContentView(container, new FrameLayout.LayoutParams(-1, -1));
    }

    public boolean isVisible() {
        for (ViewEntry entry : views.values()) {
            if (entry.visible) return true;
        }
        return false;
    }

    public boolean isInteractive() {
        for (ViewEntry entry : views.values()) {
            if (entry.visible && entry.interactive) return true;
        }
        return false;
    }

    /**
     * Creates (or replaces) a view. Coordinates are normalized (0.0 - 1.0).
     * state: STATE_SHARED (pooled) or STATE_STATIC (dedicated, keeps its
     * DOM/JS state for cheap updates).
     */
    public void create(int id, float x, float y, float w, float h, boolean interactive, int state) {
        ViewEntry entry = views.get(id);

        if (entry != null) {
            // Reuse the existing entry; its shared/static nature never changes,
            // a mismatching state flag is ignored (logged for debugging).
            if ((state == STATE_STATIC) != entry.dedicated) {
                Log.w(TAG, "create: view " + id + " state flag changed, keeping "
                        + (entry.dedicated ? "static" : "shared"));
            }
        } else if (state == STATE_STATIC) {
            // Dedicated WebView, created on demand and pinned to this id.
            entry = new ViewEntry(id, true);
            views.put(id, entry);
            Log.i(TAG, "create: static view " + id + " (active: " + (views.size()) + ")");
        } else {
            entry = sharedPool.poll();
            if (entry != null) {
                entry.id = id;
                entry.webView.setViewId(id);
                Log.i(TAG, "create: shared view " + id + " from warm pool");
            } else {
                entry = new ViewEntry(id, false);
                Log.i(TAG, "create: shared view " + id + " (pool empty, created cold)");
            }
            views.put(id, entry);
        }

        entry.boundsX = x;
        entry.boundsY = y;
        entry.boundsW = w;
        entry.boundsH = h;
        setInteractive(id, interactive);

        // Resume a WebView that was paused while pooled/hidden.
        entry.webView.onResume();

        applyBounds(entry);
        // Newest view on top; static HUD panels usually stay below panels
        // that are shown later.
        entry.frame.bringToFront();

        setVisible(id, entry.visible);
    }

    /** Moves/resizes a view without reloading its HTML. Normalized coordinates. */
    public void setBounds(int id, float x, float y, float w, float h) {
        ViewEntry entry = views.get(id);
        if (entry == null) return;

        entry.boundsX = x;
        entry.boundsY = y;
        entry.boundsW = w;
        entry.boundsH = h;
        applyBounds(entry);
    }

    /**
     * Toggles whether a view swallows touches. When false the page is
     * display-only: it stays on top (and stays visible), but every touch
     * falls through to the game/launcher view underneath.
     */
    public void setInteractive(int id, boolean interactive) {
        ViewEntry entry = views.get(id);
        if (entry == null) return;

        entry.interactive = interactive;
        entry.frame.setInteractive(interactive);
        entry.webView.setFocusable(interactive);
        entry.webView.setClickable(interactive);
    }

    private void applyBounds(ViewEntry entry) {
        int cw = container.getWidth();
        int ch = container.getHeight();
        if (cw <= 0 || ch <= 0) return; // retried by the layout listener

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.max(1, (int) (entry.boundsW * cw)),
                Math.max(1, (int) (entry.boundsH * ch)));
        lp.leftMargin = (int) (entry.boundsX * cw);
        lp.topMargin = (int) (entry.boundsY * ch);
        entry.frame.setLayoutParams(lp);
    }

    public void destroy(int id) {
        ViewEntry entry = views.remove(id);
        if (entry == null) return;

        releaseEntry(entry);
    }

    /** Releases every live view (server Web_DestroyAll / launcher cleanup). */
    public void destroyAll() {
        List<ViewEntry> entries = new ArrayList<>(views.values());
        views.clear();

        for (ViewEntry entry : entries) {
            releaseEntry(entry);
        }
    }

    /** Old single-view name kept for the launcher test overlay. */
    public void destroyCurrent() {
        destroyAll();
    }

    /**
     * Fully tears this WebUI down: every WebView, including the warm pool, is
     * destroyed and its memory released. Call when the owning activity stops
     * for good (e.g. the launcher right before the game takes over the process).
     */
    public void shutdown() {
        destroyAll();

        ViewEntry entry;
        while ((entry = sharedPool.poll()) != null) {
            container.removeView(entry.frame);
            entry.webView.destroy();
        }

        container.setVisibility(View.GONE);
    }

    public void setVisible(int id, boolean show) {
        ViewEntry entry = views.get(id);
        if (entry == null) return;

        boolean wasVisible = entry.visible;
        entry.visible = show;
        entry.frame.setVisibility(show ? View.VISIBLE : View.GONE);

        if (show) {
            entry.webView.onResume();
            entry.frame.bringToFront();
        } else if (wasVisible) {
            // Only pause when actually hiding a shown view: a CREATE
            // re-apply right after a load would otherwise pause the
            // WebView while its HTML is still coming in.
            entry.webView.onPause();
        }

        if (show && entry.loadPending) {
            entry.placeholder.setVisibility(View.VISIBLE);
        }

        updateContainerVisibility();
    }

    private void updateContainerVisibility() {
        boolean any = false;
        for (ViewEntry entry : views.values()) {
            if (entry.visible) {
                any = true;
                break;
            }
        }
        container.setVisibility(any ? View.VISIBLE : View.GONE);
    }

    private void releaseEntry(ViewEntry entry) {
        entry.visible = false;
        entry.loadPending = false;
        if (entry.placeholderTimeout != null) {
            container.removeCallbacks(entry.placeholderTimeout);
            entry.placeholderTimeout = null;
        }
        entry.placeholder.setVisibility(View.GONE);
        entry.frame.setVisibility(View.GONE);

        if (entry.dedicated) {
            // Static views are never shared: destroy the WebView for real so
            // its DOM/memory is released.
            views.remove(entry.id);
            container.removeView(entry.frame);
            entry.webView.stopLoading();
            entry.webView.destroy();
            entry.id = -1;
        } else {
            // Shared views keep their WebView warm: quick DOM clear, pause,
            // and back to the pool.
            entry.webView.stopLoading();
            entry.webView.evaluateJavascript("document.open();document.close();", null);
            entry.webView.onPause();
            entry.id = -1;
            entry.webView.setViewId(-1);
            sharedPool.offer(entry);
        }

        updateContainerVisibility();
    }

    public void loadHtml(int id, String html) {
        ViewEntry entry = views.get(id);
        if (entry == null || html == null) return;

        long now = System.currentTimeMillis();
        entry.loadStartMs = now;
        entry.loadPending = true;
        entry.webView.awaitFirstDraw();

        // Safety net: if onPageFinished never fires (broken page, renderer
        // hiccup) the placeholder must not stay on screen forever.
        if (entry.placeholderTimeout != null) {
            container.removeCallbacks(entry.placeholderTimeout);
        }
        final ViewEntry finalEntry = entry;
        entry.placeholderTimeout = () -> {
            if (finalEntry.loadPending) {
                finalEntry.loadPending = false;
                finalEntry.placeholder.setVisibility(View.GONE);
                Log.w(TAG, "onPageFinished timed out, placeholder hidden (view "
                        + finalEntry.id + ")");
            }
            finalEntry.placeholderTimeout = null;
        };
        container.postDelayed(entry.placeholderTimeout, 5000);

        if (entry.visible) {
            entry.placeholder.setVisibility(View.VISIBLE);
        }

        Log.i(TAG, "loadHtml: view=" + id + " html=" + html.length()
                + " bytes, t=" + now);
        entry.webView.loadDataWithBaseURL(BASE_URL, injectShim(html), "text/html", "UTF-8", null);
    }

    public void executeJs(int id, String js) {
        ViewEntry entry = views.get(id);
        if (entry == null || js == null) return;

        activity.runOnUiThread(() -> {
            if (views.get(id) == entry) {
                entry.webView.evaluateJavascript(js, null);
            }
        });
    }

    /** Server -> JS event, dispatched to window.alynweb handlers in the page. */
    public void sendEvent(int id, String event, String payload) {
        if (views.get(id) == null || event == null) return;

        String js = "window.__alynwebDispatch(" + JSONObject.quote(event) + ","
                + (payload == null ? "null" : JSONObject.quote(payload)) + ");";

        executeJs(id, js);
    }

    /** Suspends WebView rendering (called when the game pauses or the server asks). */
    public void pause(boolean paused) {
        if (views.isEmpty() && sharedPool.isEmpty()) return;

        activity.runOnUiThread(() -> {
            for (ViewEntry entry : views.values()) {
                if (paused) {
                    entry.webView.onPause();
                } else if (entry.visible) {
                    entry.webView.onResume();
                }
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
        ViewEntry test = views.get(0);
        if (test != null && test.visible) {
            setVisible(0, false);
            return;
        }

        String html = readAsset(TEST_PAGE_ASSET);
        if (html == null) {
            Log.e(TAG, "Missing test page asset: " + TEST_PAGE_ASSET);
            return;
        }

        create(0, x, y, w, h, true, STATE_SHARED);
        loadHtml(0, html);
        setVisible(0, true);
    }

    /**
     * Pre-creates the shared WebView pool (and their renderers), normally while
     * the loading screen is still covering the game. The first shared view then
     * only has to load its HTML instead of paying the full WebView start-up
     * (~1s on Helio P35 / PowerVR class devices). Static views are created on
     * demand by the server.
     */
    public void warmUp() {
        if (warmedUp) return;
        warmedUp = true;

        while (sharedPool.size() < SHARED_POOL_SIZE) {
            ViewEntry entry = new ViewEntry(-1, false);
            sharedPool.offer(entry);
            // Force the renderer to spin up now, hidden behind the loading screen.
            entry.webView.loadDataWithBaseURL(BASE_URL, "<html><body></body></html>",
                    "text/html", "UTF-8", null);
        }

        Log.i(TAG, "warmUp: " + SHARED_POOL_SIZE + " pooled WebViews ready, t="
                + System.currentTimeMillis());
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

    private float dp(float value) {
        return value * activity.getResources().getDisplayMetrics().density;
    }

    private boolean isInternalUrl(String url) {
        return url != null
                && (url.startsWith("about:")
                || url.startsWith("data:")
                || url.startsWith(BASE_URL));
    }

    /**
     * One live overlay: a touch-gating frame at the view's bounds containing
     * the WebView and its "Loading..." placeholder.
     */
    private final class ViewEntry {
        int id;
        final boolean dedicated;
        final TouchFrame frame;
        final TimingWebView webView;
        final TextView placeholder;

        boolean visible = false;
        boolean interactive = true;
        boolean loadPending = false;
        long loadStartMs = 0L;
        Runnable placeholderTimeout = null;

        float boundsX = 0.0f, boundsY = 0.0f, boundsW = 1.0f, boundsH = 1.0f;

        ViewEntry(int id, boolean dedicated) {
            this.id = id;
            this.dedicated = dedicated;

            frame = new TouchFrame(activity);
            frame.setVisibility(View.GONE);

            webView = new TimingWebView(activity);
            webView.setViewId(id);
            webView.setBackgroundColor(Color.TRANSPARENT);
            // Let the framework pick the layer type. Forcing LAYER_TYPE_HARDWARE
            // on a fully transparent WebView adds an extra offscreen buffer on
            // weak GPUs; the default (hardware accelerated, no explicit layer)
            // is cheaper here.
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

            webView.addJavascriptInterface(new Bridge(this), "AlynBridge");

            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    // sandbox: block everything that is not an internal anchor/blank
                    return !isInternalUrl(request.getUrl().toString());
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    if (ViewEntry.this.loadPending) {
                        ViewEntry.this.loadPending = false;
                        ViewEntry.this.placeholder.setVisibility(View.GONE);
                        Log.i(TAG, "onPageFinished view " + ViewEntry.this.id + " in "
                                + (System.currentTimeMillis() - ViewEntry.this.loadStartMs)
                                + " ms");
                    }
                    if (ViewEntry.this.placeholderTimeout != null) {
                        container.removeCallbacks(ViewEntry.this.placeholderTimeout);
                        ViewEntry.this.placeholderTimeout = null;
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
            frame.addView(webView, new FrameLayout.LayoutParams(-1, -1));
            frame.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
            container.addView(frame, new FrameLayout.LayoutParams(-1, -1));
        }
    }

    /**
     * Bounds-sized host for one view. In interactive mode it behaves like a
     * normal FrameLayout; in display-only mode dispatchTouchEvent() returns
     * false, so this overlay — including the WebView rect — is transparent
     * to touches and the views underneath keep handling them. Rendering is not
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

    /**
     * WebView that logs the first onDraw after each load, so the real
     * perceived latency (load -> something on screen) shows up in logcat.
     */
    private static final class TimingWebView extends WebView {
        private int viewId = -1;
        private boolean awaitingDraw = false;
        private long drawStartMs = 0L;

        TimingWebView(Context context) {
            super(context);
        }

        void setViewId(int id) {
            viewId = id;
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
                Log.i(TAG, "first draw view " + viewId + " "
                        + (System.currentTimeMillis() - drawStartMs) + " ms after load");
            }
        }
    }

    /** The ONLY JS -> native surface. Kept by proguard via @Keep.
     *  One instance per view; runs on the WebView bridge thread, everything is
     *  marshalled to the UI thread. */
    private class Bridge {
        private final ViewEntry entry;

        Bridge(ViewEntry entry) {
            this.entry = entry;
        }

        @Keep
        @JavascriptInterface
        public void emit(final String event, final String payload) {
            activity.runOnUiThread(() -> {
                if (views.get(entry.id) == entry && listener != null) {
                    listener._webEvent(entry.id,
                            event == null ? "" : event,
                            payload == null ? "" : payload);
                }
            });
        }

        @Keep
        @JavascriptInterface
        public void close() {
            activity.runOnUiThread(() -> {
                if (views.get(entry.id) == entry && listener != null) {
                    listener._webClosed(entry.id);
                }
                setVisible(entry.id, false);
            });
        }
    }
}
