package ro.alynsampmobile.launcher;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.joom.paranoid.Obfuscate;

import ro.alynsampmobile.game.ui.widgets.WebUI;

/**
 * Standalone AlynWeb smoke test.
 *
 * Loads assets/webui/index.html in the exact same hardened WebView used by the
 * in-game UI, without connecting to any SA-MP server. The Pawn side is
 * simulated locally, so both directions (JS -> native and native -> JS) can be
 * verified on a device:
 *
 *   Ping -> AlynBridge.emit -> _webEvent -> sendEvent("pong") -> page footer
 *
 * Reachable from Home -> "Test WebView (no server)".
 */
@Obfuscate
public class WebViewTestActivity extends AppCompatActivity implements WebUI.Listener {
    private static final String TAG = "WebViewTest";

    private WebUI webUI;
    private int resizeStep;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#121212"));
        setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        webUI = new WebUI(this, this);
        webUI.showTestPage();
    }

    @Override
    protected void onDestroy() {
        if (webUI != null) {
            webUI.shutdown();
            webUI = null;
        }
        super.onDestroy();
    }

    @Override
    public void _webEvent(int viewId, String event, String payload) {
        Log.i(TAG, "event=" + event + " payload=" + payload);

        // Simulate the Pawn side so the full JS -> native -> JS loop works
        // without a server connection.
        if ("ping".equals(event)) {
            webUI.sendEvent(viewId, "pong", "local " + (System.currentTimeMillis() % 100000) + " ms");
        } else if ("info".equals(event)) {
            webUI.sendEvent(viewId, "server", "local test ok: " + payload);
            Toast.makeText(this, "AlynBridge ok", Toast.LENGTH_SHORT).show();
        } else if ("toggle-touch".equals(event)) {
            // Simulates Web_SetInteractive(..., false), then restores after 8s
            // so the page can be used again.
            webUI.setInteractive(viewId, false);
            webUI.sendEvent(viewId, "touch", "off");
            Toast.makeText(this, "Click-through ON for 8s", Toast.LENGTH_LONG).show();

            final WebUI overlay = webUI;
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (overlay.isVisible()) {
                    overlay.setInteractive(viewId, true);
                    overlay.sendEvent(viewId, "touch", "on");
                }
            }, 8000);
        } else if ("resize".equals(event)) {
            // Simulates Web_SetBounds(...): live resize, no reload.
            resizeStep = (resizeStep + 1) % 3;
            float x, y, w, h;
            switch (resizeStep) {
                case 1: x = 0.08f; y = 0.30f; w = 0.60f; h = 0.60f; break;
                case 2: x = 0.30f; y = 0.10f; w = 0.62f; h = 0.45f; break;
                default: x = 0.05f; y = 0.08f; w = 0.90f; h = 0.84f; break;
            }
            webUI.setBounds(viewId, x, y, w, h);
            webUI.sendEvent(viewId, "bounds", String.format(
                    java.util.Locale.US, "x=%.2f y=%.2f w=%.2f h=%.2f", x, y, w, h));
        }
    }

    @Override
    public void _webClosed(int viewId) {
        Log.i(TAG, "closed view=" + viewId);
        webUI.destroyCurrent();
        finish();
    }
}
