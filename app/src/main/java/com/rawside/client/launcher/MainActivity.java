package com.rawside.client.launcher;

import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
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
import androidx.fragment.app.FragmentTransaction;

import com.applovin.mediation.MaxAd;
import com.applovin.mediation.MaxAdListener;
import com.applovin.mediation.MaxAdViewAdListener;
import com.applovin.mediation.MaxError;
import com.applovin.mediation.ads.MaxInterstitialAd;
import com.joom.paranoid.Obfuscate;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

import com.rawside.client.launcher.ui.dialog.RateUsDialog;
import com.rawside.client.launcher.ui.fragment.InformationPageFragment;
import com.rawside.client.launcher.ui.fragment.ServersPageFragment;
import com.rawside.client.launcher.ui.fragment.SettingsPageFragment;
import com.rawside.client.launcher.utils.Utils;

@Obfuscate
public class MainActivity extends AppCompatActivity implements MaxAdListener, MaxAdViewAdListener {
    private static final int TAB_HOME = 1;
    private static final int TAB_PLAY = 2;
    private static final int TAB_SETTINGS = 3;

    private MaxInterstitialAd interstitialAd = null;

    private int retryAttempt;
    private int selectedTab = TAB_HOME;

    private InformationPageFragment homeFragment;
    private ServersPageFragment serversFragment;
    private SettingsPageFragment settingsFragment;

    private LinearLayout homeLayout, playLayout, settingsLayout;
    private ImageView homeImage, playImage, settingsImage;
    private TextView homeTxt, playTxt, settingsTxt;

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

        // First launch: pick the graphics mode that fits this device.
        Utils.applyAutoGraphicsMode(this);
        // Ads are disabled in this fork: the AppLovin unit id is a placeholder,
        // so loading it only causes repeated failed requests/retry backoff.
        // To re-enable, restore createInterstitialAd() with a real unit id and
        // the AppLovin init block in SplashActivity.
        // if (interstitialAd == null && !Utils.isTester(this)) {
        //     createInterstitialAd();
        // }

        homeLayout = findViewById(R.id.homeLayout);
        playLayout = findViewById(R.id.playLayout);
        settingsLayout = findViewById(R.id.settingsLayout);

        homeImage = findViewById(R.id.homeImage);
        playImage = findViewById(R.id.playImage);
        settingsImage = findViewById(R.id.settingsImage);

        homeTxt = findViewById(R.id.homeTxt);
        playTxt = findViewById(R.id.playTxt);
        settingsTxt = findViewById(R.id.settingsTxt);

        if (Utils.isTester(this)) {
            new AlertDialog.Builder(this).setTitle("Tester")
                    .setMessage("You are a tester! You have access to the latest features and updates.")
                    .setPositiveButton("Ok", null).setCancelable(false).show();
        }

        // All fragments are created once and kept attached. Switching tabs
        // only shows/hides them, so heavy layouts are never re-inflated and
        // the server list is not re-queried on every tab change.
        homeFragment = new InformationPageFragment();
        serversFragment = new ServersPageFragment();
        settingsFragment = new SettingsPageFragment();

        getSupportFragmentManager().beginTransaction()
                .setReorderingAllowed(true)
                .add(R.id.fragmentContainer, homeFragment)
                .add(R.id.fragmentContainer, serversFragment)
                .add(R.id.fragmentContainer, settingsFragment)
                .hide(serversFragment)
                .hide(settingsFragment)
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

        homeLayout.setOnClickListener(v -> selectTab(TAB_HOME));
        playLayout.setOnClickListener(v -> selectTab(TAB_PLAY));
        settingsLayout.setOnClickListener(v -> selectTab(TAB_SETTINGS));
    }

    private void selectTab(int tab) {
        if (tab == selectedTab) {
            return;
        }
        selectedTab = tab;

        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        transaction.setReorderingAllowed(true);
        transaction.hide(homeFragment);
        transaction.hide(serversFragment);
        transaction.hide(settingsFragment);

        if (tab == TAB_HOME) {
            transaction.show(homeFragment);
        } else if (tab == TAB_PLAY) {
            transaction.show(serversFragment);
        } else {
            transaction.show(settingsFragment);
        }
        transaction.commit();

        homeTxt.setVisibility(tab == TAB_HOME ? View.VISIBLE : View.GONE);
        playTxt.setVisibility(tab == TAB_PLAY ? View.VISIBLE : View.GONE);
        settingsTxt.setVisibility(tab == TAB_SETTINGS ? View.VISIBLE : View.GONE);

        homeImage.setImageResource(tab == TAB_HOME ? R.drawable.home_selected_icon : R.drawable.home_icon);
        playImage.setImageResource(tab == TAB_PLAY ? R.drawable.play_selected_icon : R.drawable.play_icon);
        settingsImage.setImageResource(tab == TAB_SETTINGS ? R.drawable.settings_selected_icon : R.drawable.settings_icon);

        homeLayout.setBackgroundResource(tab == TAB_HOME ? R.drawable.round_back_navbg : android.R.color.transparent);
        playLayout.setBackgroundResource(tab == TAB_PLAY ? R.drawable.round_back_navbg : android.R.color.transparent);
        settingsLayout.setBackgroundResource(tab == TAB_SETTINGS ? R.drawable.round_back_navbg : android.R.color.transparent);

        LinearLayout selected = tab == TAB_HOME ? homeLayout : tab == TAB_PLAY ? playLayout : settingsLayout;
        ScaleAnimation scaleAnimation = new ScaleAnimation(0.8f, 1.0f, 1f, 1f, Animation.RELATIVE_TO_SELF, tab == TAB_HOME ? 0.0f : 1.0f, Animation.RELATIVE_TO_SELF, 0.0f);
        scaleAnimation.setDuration(150);
        scaleAnimation.setFillAfter(true);
        selected.startAnimation(scaleAnimation);
    }

    /**
     * "Play now" on the Home page: open the Play tab and immediately show the
     * connect dialog of the first server (RawSide), exactly like tapping it.
     */
    public void openPlayAndFirstServer() {
        selectTab(TAB_PLAY);

        if (serversFragment != null) {
            serversFragment.openFirstServer();
        }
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
        // Interstitial ad is ready to be shown. interstitialAd.isReady() will now be 'true'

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

    @Override
    protected void onStop() {
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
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
