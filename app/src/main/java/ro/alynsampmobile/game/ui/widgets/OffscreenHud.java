package ro.alynsampmobile.game.ui.widgets;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.annotation.Keep;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * EXPERIMENT: offscreen HTML -> RGBA texture ("Ultralight style").
 *
 * A dedicated, non-interactive WebView renders a server page into a Bitmap
 * on demand (page load / server event), never every frame. The pixels are
 * pushed to libAlyn_SAMPMOBILE, which turns them into an RwRaster and draws
 * them inside the game frame BEFORE the native touch widgets, so HTML can
 * appear below the punch / sprint buttons.
 *
 * Isolation contract:
 *  - Only view ids {@link #VIEW_ID_BASE}..{@link #VIEW_ID_END} are handled
 *    here. Every other id keeps using the normal on-screen WebUI overlay
 *    (toll panels, menus, dialogs), which this class never touches.
 *  - Kill switch: set {@link #ENABLED} to false, or stop using the reserved
 *    id range on the server, or toggle drawing with the /hudtex client
 *    command. Removing this file + HudTexture.* restores the old client.
 *
 * The WebView itself lives in a 1x1 host pushed off-screen: it must be
 * attached to the window so the Chromium renderer actually paints, but it
 * must never be visible over the game. Its real layout size is the texture
 * size, and draw() is called manually into the capture bitmap.
 */
public class OffscreenHud {
    private static final String TAG = "OffscreenHud";

    private static final String BASE_URL = "https://alynweb.local/";

    /** Reserved WebRPC view id range handled by this offscreen renderer. */
    public static final int VIEW_ID_BASE = 60000;
    public static final int VIEW_ID_END = 60999;

    /** Master switch for the offscreen path (server side must also use 60000+). */
    public static final boolean ENABLED = true;

    /** Upper bound for one captured frame (RGBA), keeps memory bounded. */
    private static final double MAX_CAPTURE_PIXELS = 2000000.0;

    private final Activity activity;
    private final Map<Integer, Entry> views = new HashMap<>();

    public static boolean isHudView(int id) {
        return ENABLED && id >= VIEW_ID_BASE && id <= VIEW_ID_END;
    }

    public OffscreenHud(Activity activity) {
        this.activity = activity;
    }

    /** Must be called on the UI thread. */
    public void create(int id, float x, float y, float w, float h) {
        Entry entry = views.get(id);
        if (entry == null) {
            entry = new Entry(id, x, y, w, h);
            views.put(id, entry);
            Log.i(TAG, "create offscreen view " + id + " (live: " + views.size() + ")");
        }
        entry.setBounds(x, y, w, h);
        entry.setVisible(true);
    }

    /** Must be called on the UI thread. */
    public void loadHtml(int id, String html) {
        Entry entry = views.get(id);
        if (entry == null || html == null) return;
        entry.loadHtml(html);
    }

    /** Must be called on the UI thread. */
    public void executeJs(int id, String js) {
        Entry entry = views.get(id);
        if (entry != null && js != null) entry.executeJs(js);
    }

    /** Must be called on the UI thread. */
    public void sendEvent(int id, String event, String payload) {
        Entry entry = views.get(id);
        if (entry != null && event != null) entry.sendEvent(event, payload);
    }

    /** Must be called on the UI thread. */
    public void setBounds(int id, float x, float y, float w, float h) {
        Entry entry = views.get(id);
        if (entry != null) entry.setBounds(x, y, w, h);
    }

    /** Must be called on the UI thread. */
    public void setVisible(int id, boolean visible) {
        Entry entry = views.get(id);
        if (entry != null) entry.setVisible(visible);
    }

    /** Must be called on the UI thread. */
    public void pause(boolean paused) {
        for (Entry entry : views.values()) {
            if (paused) {
                entry.webView.onPause();
            } else if (entry.visible) {
                entry.webView.onResume();
            }
        }
    }

    /** Must be called on the UI thread. */
    public void destroy(int id) {
        Entry entry = views.remove(id);
        if (entry != null) {
            entry.destroy();
            Log.i(TAG, "destroy offscreen view " + id + " (live: " + views.size() + ")");
        }
    }

    /** Must be called on the UI thread. */
    public void destroyAll() {
        List<Entry> entries = new ArrayList<>(views.values());
        views.clear();
        for (Entry entry : entries) {
            entry.destroy();
        }
        nativeDestroyAll();
    }

    private boolean isInternalUrl(String url) {
        return url != null
                && (url.startsWith("about:")
                || url.startsWith("data:")
                || url.startsWith(BASE_URL));
    }

    /** One offscreen page + its pixel pipeline. UI thread only. */
    private final class Entry {
        final int id;
        final FrameLayout host;
        final WebView webView;

        float x = 0.0f, y = 0.0f, w = 1.0f, h = 1.0f;
        int bitmapW = 0, bitmapH = 0;

        Bitmap bitmap;
        Canvas canvas;
        ByteBuffer pixels;

        boolean visible = true;
        boolean pageReady = false;
        boolean destroyed = false;
        boolean cssLogged = false;

        final List<String> queuedJs = new ArrayList<>();

        Entry(int id, float x, float y, float w, float h) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;

            host = new FrameLayout(activity);
            host.setClipChildren(true);
            // Attached to the window (Chromium needs this) but parked far
            // outside the screen, so it never shows up above the game.
            host.setTranslationX(-100000.0f);
            host.setTranslationY(-100000.0f);

            webView = new WebView(activity);
            webView.setBackgroundColor(Color.TRANSPARENT);
            // Software layer: guarantees that draw(Canvas) produces the page
            // in a plain bitmap without depending on the GL compositor.
            webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null);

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
            settings.setOffscreenPreRaster(false);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                settings.setForceDark(WebSettings.FORCE_DARK_OFF);
            }

            webView.addJavascriptInterface(new Bridge(this), "AlynBridge");
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return !isInternalUrl(request.getUrl().toString());
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    if (destroyed) return;
                    pageReady = true;
                    flushQueuedJs();
                    logCssViewport();
                    scheduleCapture(140L, "loaded");
                    // Second pass: fonts/layout/gradients sometimes settle a
                    // little later on low-end WebView builds.
                    scheduleCapture(650L, "settle");
                }
            });

            recomputeBitmapSize();
            applyLayout();

            host.addView(webView, new FrameLayout.LayoutParams(bitmapW, bitmapH));
            activity.addContentView(host, new FrameLayout.LayoutParams(1, 1));
        }

        void setBounds(float nx, float ny, float nw, float nh) {
            boolean geometryChanged = nx != x || ny != y || nw != w || nh != h;
            x = nx;
            y = ny;
            w = nw;
            h = nh;

            recomputeBitmapSize();
            applyLayout();

            if (geometryChanged && pageReady) {
                scheduleCapture(90L, "bounds");
            }
        }

        void setVisible(boolean value) {
            visible = value;
            nativeSetVisible(id, value);
            if (value && pageReady) {
                scheduleCapture(60L, "show");
            }
        }

        void recomputeBitmapSize() {
            // Geometry source of truth is the REAL content view — the same
            // host size the on-screen WebUI overlays are laid out against.
            // DisplayMetrics can disagree with it (compat/zoom modes).
            View content = activity.findViewById(android.R.id.content);
            int cw = content != null ? content.getWidth() : 0;
            int ch = content != null ? content.getHeight() : 0;
            if (cw <= 0 || ch <= 0) {
                DisplayMetrics dm = activity.getResources().getDisplayMetrics();
                cw = Math.max(1, dm.widthPixels);
                ch = Math.max(1, dm.heightPixels);
            }

            double pxW = Math.max(1.0, w * cw);
            double pxH = Math.max(1.0, h * ch);

            double scale = Math.min(1.0, Math.sqrt(MAX_CAPTURE_PIXELS / (pxW * pxH)));
            bitmapW = Math.max(64, (int) Math.round(pxW * scale));
            bitmapH = Math.max(64, (int) Math.round(pxH * scale));
        }

        void applyLayout() {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(bitmapW, bitmapH);
            webView.setLayoutParams(lp);
            webView.measure(
                    View.MeasureSpec.makeMeasureSpec(bitmapW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(bitmapH, View.MeasureSpec.EXACTLY));
            webView.layout(0, 0, bitmapW, bitmapH);
        }

        void loadHtml(String html) {
            pageReady = false;
            cssLogged = false;
            queuedJs.clear();

            // Re-measure now that the activity is laid out (the entry may have
            // been created while the content view still had size 0).
            recomputeBitmapSize();
            applyLayout();

            // `width=device-width` inside an offscreen WebView can resolve to
            // the full SCREEN width instead of the view width. The page is then
            // laid out ~1.7x too wide, so it looks zoomed and is clipped on the
            // right. Pin the layout width to this view's exact CSS width; when
            // device-width already resolves correctly this is a no-op.
            float density = activity.getResources().getDisplayMetrics().density;
            if (density > 0.0f && html != null) {
                int cssW = Math.max(1, Math.round(bitmapW / density));
                html = html.replaceAll("(?i)width\\s*=\\s*device-width", "width=" + cssW);
            }

            webView.loadDataWithBaseURL(BASE_URL, html, "text/html", "UTF-8", null);
            Log.i(TAG, "loadHtml view=" + id + " html=" + (html == null ? 0 : html.length())
                    + " bytes, view " + webView.getWidth() + "x" + webView.getHeight()
                    + " -> bitmap " + bitmapW + "x" + bitmapH);
        }

        void executeJs(String js) {
            if (!pageReady) {
                queuedJs.add(js);
                return;
            }
            webView.evaluateJavascript(js, null);
            scheduleCapture(110L, "js");
        }

        void sendEvent(String event, String payload) {
            String js = "window.__alynwebDispatch(" + JSONObject.quote(event) + ","
                    + (payload == null ? "null" : JSONObject.quote(payload)) + ");";
            executeJs(js);
        }

        void flushQueuedJs() {
            boolean hadPending = !queuedJs.isEmpty();
            for (String js : queuedJs) {
                webView.evaluateJavascript(js, null);
            }
            queuedJs.clear();
            if (hadPending) {
                scheduleCapture(120L, "flush");
            }
        }

        void scheduleCapture(long delayMs, String why) {
            if (destroyed) return;
            webView.postDelayed(() -> {
                if (!destroyed && pageReady && visible) {
                    capture(why);
                }
            }, delayMs);
        }

        void ensureBuffers() {
            if (bitmap != null
                    && bitmap.getWidth() == bitmapW
                    && bitmap.getHeight() == bitmapH) {
                return;
            }

            bitmap = Bitmap.createBitmap(bitmapW, bitmapH, Bitmap.Config.ARGB_8888);
            // A DENSITY_NONE bitmap (the createBitmap default) makes the
            // software draw scale the page differently from the hardware
            // path. Match the display density; Canvas(bitmap) picks it up.
            bitmap.setDensity(activity.getResources().getDisplayMetrics().densityDpi);
            canvas = new Canvas(bitmap);
            pixels = ByteBuffer.allocateDirect(bitmapW * bitmapH * 4);
        }

        /** Diagnostic: what CSS viewport did Chromium actually give the page? */
        void logCssViewport() {
            if (cssLogged || destroyed) return;
            cssLogged = true;
            webView.evaluateJavascript(
                    "[window.innerWidth,window.innerHeight,window.devicePixelRatio,"
                            + "document.documentElement.clientWidth].join('|')",
                    value -> Log.i(TAG, "css view=" + id
                            + " innerW|innerH|dpr|docClientW=" + value));
        }

        /** Diagnostic: dump the captured frame so it can be inspected as a file. */
        void dumpPng() {
            try {
                File dir = activity.getExternalFilesDir(null);
                if (dir == null || bitmap == null) return;
                File f = new File(dir, "hbe_capture_" + id + ".png");
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 90, fos);
                }
                Log.i(TAG, "capture png -> " + f.getAbsolutePath());
            } catch (Throwable t) {
                Log.w(TAG, "png dump failed: " + t);
            }
        }

        void capture(String why) {
            try {
                ensureBuffers();
                bitmap.eraseColor(Color.TRANSPARENT);
                webView.draw(canvas);

                pixels.clear();
                bitmap.copyPixelsToBuffer(pixels);

                long start = System.nanoTime();
                nativePush(id, bitmapW, bitmapH, pixels, bitmapW * bitmapH * 4,
                        x, y, w, h);
                long elapsedUs = (System.nanoTime() - start) / 1000L;

                Log.i(TAG, "capture view=" + id + " " + bitmapW + "x" + bitmapH
                        + " push=" + elapsedUs + "us why=" + why
                        + (looksEmpty() ? " (EMPTY! software draw may have failed)" : ""));

                if ("loaded".equals(why) || "settle".equals(why)) {
                    dumpPng();
                }
            } catch (Throwable t) {
                Log.e(TAG, "capture view " + id + " failed", t);
            }
        }

        /** Cheap sparse alpha check, to flag a blank software draw in logcat. */
        boolean looksEmpty() {
            try {
                ByteBuffer copy = pixels.duplicate();
                int size = bitmapW * bitmapH * 4;
                int step = Math.max(4, (size / 512) & ~3);
                for (int offset = 3; offset < size; offset += step) {
                    if (copy.get(offset) != 0) {
                        return false;
                    }
                }
                return true;
            } catch (Throwable t) {
                return false;
            }
        }

        void destroy() {
            if (destroyed) return;
            destroyed = true;
            nativeDestroy(id);

            try {
                webView.stopLoading();
                ViewGroup parent = (ViewGroup) host.getParent();
                if (parent != null) {
                    parent.removeView(host);
                }
                host.removeAllViews();
                webView.destroy();
            } catch (Throwable t) {
                Log.w(TAG, "destroy view " + id + " cleanup: " + t);
            }

            bitmap = null;
            canvas = null;
            pixels = null;
        }
    }

    /** The only JS -> native surface. Events just trigger a fresh capture. */
    private final class Bridge {
        private final Entry entry;

        Bridge(Entry entry) {
            this.entry = entry;
        }

        @Keep
        @JavascriptInterface
        public void emit(String event, String payload) {
            activity.runOnUiThread(() -> {
                if (!entry.destroyed && entry.visible) {
                    entry.scheduleCapture(70L, "emit:" + (event == null ? "" : event));
                }
            });
        }

        @Keep
        @JavascriptInterface
        public void close() {
            // Offscreen HUDs are server-owned and never close themselves.
        }
    }

    /* ---- native bridge (HudTexture.cpp) ---- */

    private static native void nativePush(int id, int w, int h, ByteBuffer pixels,
                                         int length, float x, float y, float boundsW,
                                         float boundsH);

    private static native void nativeSetVisible(int id, boolean visible);

    private static native void nativeDestroy(int id);

    private static native void nativeDestroyAll();
}
