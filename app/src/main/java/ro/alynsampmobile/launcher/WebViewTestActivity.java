package ro.alynsampmobile.launcher;

import android.graphics.Color;
import android.os.Bundle;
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
            webUI.destroyCurrent();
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
        }
    }

    @Override
    public void _webClosed(int viewId) {
        Log.i(TAG, "closed view=" + viewId);
        webUI.destroyCurrent();
        finish();
    }
}
