package ro.alynsampmobile.launcher;

import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.ScaleAnimation;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;

import com.applovin.mediation.MaxAd;
import com.applovin.mediation.MaxAdListener;
import com.applovin.mediation.MaxAdViewAdListener;
import com.applovin.mediation.MaxError;
import com.applovin.mediation.ads.MaxInterstitialAd;
import com.google.android.material.textview.MaterialTextView;
import com.joom.paranoid.Obfuscate;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

import ro.alynsampmobile.game.ui.widgets.WebUI;
import ro.alynsampmobile.launcher.ui.dialog.RateUsDialog;
import ro.alynsampmobile.launcher.ui.fragment.InformationPageFragment;
import ro.alynsampmobile.launcher.ui.fragment.ServersPageFragment;
import ro.alynsampmobile.launcher.ui.fragment.SettingsPageFragment;
import ro.alynsampmobile.launcher.ui.fragment.SupportPageFragment;
import ro.alynsampmobile.launcher.utils.Utils;

@Obfuscate
public class MainActivity extends AppCompatActivity implements MaxAdListener, MaxAdViewAdListener {
    private MaxInterstitialAd interstitialAd = null;

    private int retryAttempt;
    private int selectedTab = 1;

    /** Local AlynWeb overlay for smoke-testing without a server (Home button). */
    private WebUI webTest;

    /** Cycles the demo sizes used by the local Resize button. */
    private int resizeStep;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder().permitAll().build());
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);

        if (!getIntent().getStringExtra("extra_check").equals("alynsampmobile1337")) {
            Log.e("MainActivity", "Not joined from launcher!");
            finish();
            return;
        }

        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Ads are disabled in this fork: the AppLovin unit id is a placeholder,
        // so loading it only causes repeated failed requests/retry backoff.
        // To re-enable, restore createInterstitialAd() with a real unit id and
        // the AppLovin init block in SplashActivity.
        // if (interstitialAd == null && !Utils.isTester(this)) {
        //     createInterstitialAd();
        // }

        ((MaterialTextView) findViewById(R.id.ahahaha)).setText(Utils.copyright);

        final LinearLayout homeLayout = findViewById(R.id.homeLayout);
        final LinearLayout playLayout = findViewById(R.id.playLayout);
        final LinearLayout settingsLayout = findViewById(R.id.settingsLayout);
        final LinearLayout supportLayout = findViewById(R.id.supportLayout);

        final ImageView homeImage = findViewById(R.id.homeImage);
        final ImageView playImage = findViewById(R.id.playImage);
        final ImageView settingsImage = findViewById(R.id.settingsImage);
        final ImageView supportImage = findViewById(R.id.supportImage);

        final TextView homeTxt = findViewById(R.id.homeTxt);
        final TextView playTxt = findViewById(R.id.playTxt);
        final TextView settingsTxt = findViewById(R.id.settingsTxt);
        final TextView supportTxt = findViewById(R.id.supportTxt);

        if (Utils.isTester(this)) {
            new AlertDialog.Builder(this).setTitle("Tester")
                    .setMessage("You are a tester! You have access to the latest features and updates.")
                    .setPositiveButton("Ok", null).setCancelable(false).show();
        }

        // set home fragment by default
        getSupportFragmentManager().beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.fragmentContainer, InformationPageFragment.class, null)
                .commit();

        // show rating dialog
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        boolean hasRated = prefs.getBoolean("hasRated", false);
        boolean rateDialogShown = prefs.getBoolean("rate_dialog_shown", false);
        if (!hasRated && !rateDialogShown) {
            // Ask once per install instead of blocking every launch.
            prefs.edit().putBoolean("rate_dialog_shown", true).apply();

            RateUsDialog rateUsDialog = new RateUsDialog(MainActivity.this);
            Objects.requireNonNull(rateUsDialog.getWindow()).setBackgroundDrawable(new ColorDrawable(ContextCompat.getColor(MainActivity.this, android.R.color.transparent)));
            rateUsDialog.show();
        }

        homeLayout.setOnClickListener(v -> {
            // check if home is already selected or not.
            if (selectedTab != 1) {
                // set home fragment
                getSupportFragmentManager().beginTransaction()
                        .setReorderingAllowed(true)
                        .replace(R.id.fragmentContainer, InformationPageFragment.class, null)
                        .commit();

                // unselect other tabs expect home tab
                playTxt.setVisibility(View.GONE);
                settingsTxt.setVisibility(View.GONE);
                supportTxt.setVisibility(View.GONE);

                playImage.setImageResource(R.drawable.play_icon);
                settingsImage.setImageResource(R.drawable.settings_icon);
                supportImage.setImageResource(R.drawable.support_icon);

                playLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));
                settingsLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));
                supportLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));

                // select home tab
                homeTxt.setVisibility(View.VISIBLE);
                homeImage.setImageResource(R.drawable.home_selected_icon);
                homeLayout.setBackgroundResource(R.drawable.round_back_navbg);

                // create animation
                ScaleAnimation scaleAnimation = new ScaleAnimation(0.8f, 1.0f, 1f, 1f, Animation.RELATIVE_TO_SELF, 0.0f, Animation.RELATIVE_TO_SELF, 0.0f);
                scaleAnimation.setDuration(200);
                scaleAnimation.setFillAfter(true);
                homeLayout.startAnimation(scaleAnimation);

                // set 1st tab as selected tab
                selectedTab = 1;
            }
        });

        playLayout.setOnClickListener(v -> {
            // check if play tab is already selected or not.
            if (selectedTab != 2) {
                // set play fragment
                getSupportFragmentManager().beginTransaction()
                        .setReorderingAllowed(true)
                        .replace(R.id.fragmentContainer, ServersPageFragment.class, null)
                        .commit();

                // unselect other tabs expect play tab
                homeTxt.setVisibility(View.GONE);
                settingsTxt.setVisibility(View.GONE);
                supportTxt.setVisibility(View.GONE);

                homeImage.setImageResource(R.drawable.home_icon);
                settingsImage.setImageResource(R.drawable.settings_icon);
                supportImage.setImageResource(R.drawable.support_icon);

                homeLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));
                settingsLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));
                supportLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));

                // select home tab
                playTxt.setVisibility(View.VISIBLE);
                playImage.setImageResource(R.drawable.play_selected_icon);
                playLayout.setBackgroundResource(R.drawable.round_back_navbg);

                // create animation
                ScaleAnimation scaleAnimation = new ScaleAnimation(0.8f, 1.0f, 1f, 1f, Animation.RELATIVE_TO_SELF, 1.0f, Animation.RELATIVE_TO_SELF, 0.0f);
                scaleAnimation.setDuration(200);
                scaleAnimation.setFillAfter(true);
                playLayout.startAnimation(scaleAnimation);

                // set 2nd tab as selected tab
                selectedTab = 2;

            }
        });

        settingsLayout.setOnClickListener(v -> {
            // check if settings tab is already selected or not.
            if (selectedTab != 3) {
                // set settings fragment
                getSupportFragmentManager().beginTransaction()
                        .setReorderingAllowed(true)
                        .replace(R.id.fragmentContainer, SettingsPageFragment.class, null)
                        .commit();

                // unselect other tabs expect settings tab
                homeTxt.setVisibility(View.GONE);
                playTxt.setVisibility(View.GONE);
                supportTxt.setVisibility(View.GONE);

                homeImage.setImageResource(R.drawable.home_icon);
                playImage.setImageResource(R.drawable.play_icon);
                supportImage.setImageResource(R.drawable.support_icon);

                homeLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));
                playLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));
                supportLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));

                // select home tab
                settingsTxt.setVisibility(View.VISIBLE);
                settingsImage.setImageResource(R.drawable.settings_selected_icon);
                settingsLayout.setBackgroundResource(R.drawable.round_back_navbg);

                // create animation
                ScaleAnimation scaleAnimation = new ScaleAnimation(0.8f, 1.0f, 1f, 1f, Animation.RELATIVE_TO_SELF, 1.0f, Animation.RELATIVE_TO_SELF, 0.0f);
                scaleAnimation.setDuration(200);
                scaleAnimation.setFillAfter(true);
                settingsLayout.startAnimation(scaleAnimation);

                // set 3rd tab as selected tab
                selectedTab = 3;

                /*try {
                    if (interstitialAd.isReady()) {
                        interstitialAd.showAd();
                    } else {
                        Log.e("interstitialAd", "interstitialAd not ready!");
                    }
                } catch (Exception e) {
                    Log.e("MainActivity", "Error showing interstitialAd: " + e.getMessage());
                }*/
            }
        });

        supportLayout.setOnClickListener(v -> {
            // check if support tab is already selected or not.
            if (selectedTab != 4) {
                // set support fragment
                getSupportFragmentManager().beginTransaction()
                        .setReorderingAllowed(true)
                        .replace(R.id.fragmentContainer, SupportPageFragment.class, null)
                        .commit();

                // unselect other tabs expect support tab
                homeTxt.setVisibility(View.GONE);
                playTxt.setVisibility(View.GONE);
                settingsTxt.setVisibility(View.GONE);

                homeImage.setImageResource(R.drawable.home_icon);
                playImage.setImageResource(R.drawable.play_icon);
                settingsImage.setImageResource(R.drawable.settings_icon);

                homeLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));
                playLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));
                settingsLayout.setBackgroundColor(ContextCompat.getColor(MainActivity.this, android.R.color.transparent));

                // select home tab
                supportTxt.setVisibility(View.VISIBLE);
                supportImage.setImageResource(R.drawable.support_selected_icon);
                supportLayout.setBackgroundResource(R.drawable.round_back_navbg);

                // create animation
                ScaleAnimation scaleAnimation = new ScaleAnimation(0.8f, 1.0f, 1f, 1f, Animation.RELATIVE_TO_SELF, 1.0f, Animation.RELATIVE_TO_SELF, 0.0f);
                scaleAnimation.setDuration(200);
                scaleAnimation.setFillAfter(true);
                supportLayout.startAnimation(scaleAnimation);

                // set 4th tab as selected tab
                selectedTab = 4;
            }
        });
    }

    void createInterstitialAd() {
        interstitialAd = new MaxInterstitialAd("YOUR_AD_UNIT_ID", this);
        interstitialAd.setListener(this);

        // Load the first ad
        interstitialAd.loadAd();
    }

    // MAX Ad Listener
    @Override
    public void onAdLoaded(final MaxAd maxAd) {
        // Interstitial ad is ready to be shown. interstitialAd.isReady() will now return 'true'

        // Reset retry attempt
        retryAttempt = 0;
    }

    @Override
    public void onAdLoadFailed(final String adUnitId, final MaxError error) {
        // Interstitial ad failed to load
        // AppLovin recommends that you retry with exponentially higher delays up to a maximum delay (in this case 64 seconds)

        retryAttempt++;
        long delayMillis = TimeUnit.SECONDS.toMillis((long) Math.pow(2, Math.min(6, retryAttempt)));

        new Handler().postDelayed(() -> interstitialAd.loadAd(), delayMillis);
    }

    @Override
    public void onAdDisplayFailed(final MaxAd maxAd, final MaxError error) {
        // Interstitial ad failed to display. AppLovin recommends that you load the next ad.
        interstitialAd.loadAd();
    }

    @Override
    public void onAdDisplayed(final MaxAd maxAd) {
    }

    @Override
    public void onAdClicked(final MaxAd maxAd) {
    }

    @Override
    public void onAdHidden(final MaxAd maxAd) {
        // Interstitial ad is hidden. Pre-load the next ad
        interstitialAd.loadAd();
    }

    @Override
    public void onAdExpanded(final MaxAd maxAd) {
    }

    @Override
    public void onAdCollapsed(final MaxAd maxAd) {
    }

    /**
     * Shows the local AlynWeb test page as an overlay ON TOP of the launcher,
     * using the same WebUI/overlay mechanics as the in-game UI (addContentView),
     * instead of opening a separate fullscreen activity.
     */
    public void showWebTestOverlay() {
        if (webTest == null) {
            webTest = new WebUI(this, new WebUI.Listener() {
                @Override
                public void _webEvent(int viewId, String event, String payload) {
                    Log.i("WebTest", "event=" + event + " payload=" + payload);

                    // Simulate the Pawn side; no SA-MP connection needed.
                    if ("ping".equals(event)) {
                        webTest.sendEvent(viewId, "pong",
                                "local " + (System.currentTimeMillis() % 100000) + " ms");
                    } else if ("info".equals(event)) {
                        webTest.sendEvent(viewId, "server", "local test ok: " + payload);
                        Toast.makeText(MainActivity.this, "AlynBridge ok", Toast.LENGTH_SHORT).show();
                    } else if ("toggle-touch".equals(event)) {
                        // Simulates Web_SetInteractive(playerid, viewid, false):
                        // the overlay keeps rendering on top, but for 8 seconds
                        // every touch falls through to the launcher underneath
                        // (try tapping the tabs or scrolling behind the panel).
                        // A real server can keep it display-only for as long as
                        // it wants and re-enable with Web_SetInteractive(..., true).
                        webTest.setInteractive(viewId, false);
                        webTest.sendEvent(viewId, "touch", "off");
                        Toast.makeText(MainActivity.this,
                                "Click-through ON for 8s - try tapping behind the panel",
                                Toast.LENGTH_LONG).show();

                        final WebUI overlay = webTest;
                        new Handler(Looper.getMainLooper()).postDelayed(() -> {
                            if (overlay.isVisible()) {
                                overlay.setInteractive(viewId, true);
                                overlay.sendEvent(viewId, "touch", "on");
                            }
                        }, 8000);
                    } else if ("resize".equals(event)) {
                        // Simulates Web_SetBounds(playerid, viewid, x, y, w, h):
                        // moves/resizes the view live, without reloading the page.
                        resizeStep = (resizeStep + 1) % 3;
                        float x, y, w, h;
                        switch (resizeStep) {
                            case 1: x = 0.05f; y = 0.35f; w = 0.55f; h = 0.60f; break;
                            case 2: x = 0.35f; y = 0.05f; w = 0.60f; h = 0.50f; break;
                            default: x = 0.06f; y = 0.10f; w = 0.88f; h = 0.80f; break;
                        }
                        webTest.setBounds(viewId, x, y, w, h);
                        webTest.sendEvent(viewId, "bounds",
                                String.format(java.util.Locale.US,
                                        "x=%.2f y=%.2f w=%.2f h=%.2f", x, y, w, h));
                    }
                }

                @Override
                public void _webClosed(int viewId) {
                    Log.i("WebTest", "closed view=" + viewId);
                    webTest.destroyCurrent();
                }
            });
        }

        // Centered, partial overlay: launcher stays visible/usable around it.
        webTest.showTestPage(0.06f, 0.10f, 0.88f, 0.80f);
    }

    @Override
    protected void onStop() {
        // The launcher and the game share one process. Tear the overlay down
        // completely (including its pooled WebViews) before the game takes
        // over, so its Chromium renderers cannot keep memory/CPU while the
        // player is in-game. The game's WebUI has its own warm pool.
        if (webTest != null) {
            webTest.shutdown();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (webTest != null) {
            webTest.shutdown();
            webTest = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // Back closes the overlay instead of leaving the launcher.
        if (webTest != null && webTest.isVisible()) {
            webTest.destroyCurrent();
            return;
        }

        super.onBackPressed();
        try {
            if (interstitialAd != null && interstitialAd.isReady()) {
                interstitialAd.showAd();
            }
        } catch (Exception e) {
            Log.e("MainActivity", "Error showing interstitialAd: " + e.getMessage());
        }

        quitApp();
    }

    private long quit_time = 0;

    public void quitApp() {
        if ((System.currentTimeMillis() - quit_time) > 2000) {
            Toast.makeText(this, "Press again to quit.", Toast.LENGTH_LONG).show();
            quit_time = System.currentTimeMillis();
        } else {
            finish();
        }
    }
}
