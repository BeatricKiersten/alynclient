package com.rawside.client.game.ui;

import android.content.Context;
import android.graphics.Color;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.MotionEvent;

import com.google.firebase.crashlytics.FirebaseCrashlytics;
import com.joom.paranoid.Obfuscate;

import java.io.UnsupportedEncodingException;
import java.util.Arrays;
import java.util.Objects;

import com.rawside.client.game.SAMP;
import com.rawside.client.game.ui.widgets.ButtonPanel;
import com.rawside.client.game.ui.widgets.Chat;
import com.rawside.client.game.ui.widgets.Copyright;
import com.rawside.client.game.ui.widgets.Dialog;
import com.rawside.client.game.ui.widgets.EditObject;
import com.rawside.client.game.ui.widgets.HeightProvider;
import com.rawside.client.game.ui.widgets.Keyboard;
import com.rawside.client.game.ui.widgets.LoadingScreen;
import com.rawside.client.game.ui.widgets.OffscreenHud;
import com.rawside.client.game.ui.widgets.Scoreboard;
import com.rawside.client.game.ui.widgets.Voice;
import com.rawside.client.game.ui.widgets.WantedLevel;
import com.rawside.client.game.ui.widgets.WebUI;

@Obfuscate
public class UI implements ButtonPanel.Listener, Voice.Listener, Dialog.Listener, Scoreboard.Listener, Keyboard.Listener, Chat.Listener, HeightProvider.Listener, WebUI.Listener {
    private static final String TAG = "UI";

    private final SAMP samp;

    private LoadingScreen loadingScreen;
    private ButtonPanel buttonPanel;
    private Voice voice;
    private Dialog dialog;
    private Keyboard keyboard;
    private Scoreboard scoreboard;
    private WantedLevel wantedLevel;
    private Chat chat = null;
    private EditObject editObject = null;
    private HeightProvider heightProvider = null;
    private WebUI webUI = null;
    /** EXPERIMENT: offscreen HTML -> texture HUDs (reserved view ids 60000+). */
    private OffscreenHud offscreenHud = null;

    private native void sendButtonPanelKey(int id);

    private native void voicePressed();

    private native void keyboardSend(byte[] str);

    private native void sendDialogResponse(int dialog_id, int button_id, int list_item, byte[] input);

    private native void sendScoreboardClick(int player_id);

    private native void chatSend(String str);

    private native void sendWebEvent(int viewId, String event, String payload);

    private native void sendWebClosed(int viewId);

    public UI(SAMP samp) {
        this.samp = samp;
    }

    public void initializeUI() {
        heightProvider = new HeightProvider(samp).init(samp.GetMainView()).setHeightListener(this);
        loadingScreen = new LoadingScreen(samp);
        buttonPanel = new ButtonPanel(samp, this);
        voice = new Voice(samp, this);
        chat = new Chat(samp, this);
        editObject = new EditObject(samp);
        dialog = new Dialog(samp, this);
        scoreboard = new Scoreboard(samp, this);
        keyboard = new Keyboard(samp, this);
        wantedLevel = new WantedLevel(samp);
        webUI = new WebUI(samp, this, buttonPanel.getRootView());
        // Pre-create the WebView (and its renderer) while the loading screen
        // is still up, so the first server-driven page doesn't pay the full
        // Chromium start-up (~1s on low-end devices).
        webUI.warmUp();
        // EXPERIMENT: offscreen HUD manager. Cheap until a reserved view id
        // (60000+) is created; the normal WebUI path is unaffected.
        offscreenHud = new OffscreenHud(samp);
        new Copyright(samp);

        if (samp.getSharedPreferences("samp_settings", Context.MODE_PRIVATE).getInt("game_version", 0) == 0) {
            showLoadingScreen(true);
            showWantedLevel(true);
        }
    }

    public void onBackPressed() {
        if (keyboard != null && keyboard.isVisible()) {
            showKeyboard(false);
        }
    }

    public void onTouchEvent(MotionEvent event) {
        if (keyboard != null) {
            keyboard.onTouchEvent(event);
        }
    }

    public void exitGame() {
        try {
            FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(false);
        } catch (Throwable ignored) {
            // Firebase is optional (google-services.json may be absent)
        }

        samp.finishAndRemoveTask();
        System.exit(0);
    }

    public void onResumeEvent() {
        if (heightProvider != null) {
            heightProvider.init(samp.GetMainView());
        }
    }

    private void showLoadingScreen(boolean z) {
        samp.runOnUiThread(() -> loadingScreen.show(z));
    }

    public void showEditObject(boolean z) {
        samp.runOnUiThread(() -> editObject.show(z));
    }

    public void setPauseState(boolean pause) {
        samp.runOnUiThread(() -> {
            if (webUI != null) {
                webUI.pause(pause);
            }
            if (offscreenHud != null) {
                offscreenHud.pause(pause);
            }

            if (pause) {
                keyboard.show(false);
                wantedLevel.show(false);
                dialog.showWithoutReset(false);
                editObject.showWithoutReset(false);
            } else {
                wantedLevel.show(true);
                dialog.showWithoutReset(true);
                editObject.showWithoutReset(true);
            }
        });
    }

    private void showButtonPanel(boolean z) {
        // Log.i(TAG, "**** showButtonPanel " + z);
        samp.runOnUiThread(() -> buttonPanel.show(z));
    }

    private void showVoice(boolean z) {
        // Log.i(TAG, "**** showVoice " + z);
        samp.runOnUiThread(() -> voice.show(z));
    }

    private void showDialog(int dialog_id, int dialog_style, String title, String message, String button1, String button2) {
        Log.i(TAG, "**** showDialog " + dialog_id + " " + title + " " + message + " " + button1 + " " + button2);
        samp.runOnUiThread(() -> dialog.show(dialog_id, dialog_style, title, message, button1, button2));
    }

    private void showScoreboard(boolean z) {
        Log.i(TAG, "**** showScoreboard " + z);
        samp.runOnUiThread(() -> scoreboard.show(z));
    }

    private void setScoreboardStats(String server, int players) {
        Log.i(TAG, "**** setScoreboardStats " + server + " " + players);
        samp.runOnUiThread(() -> scoreboard.setStats(server, players));
    }

    private void addScoreboardPlayer(int id, String name, int score, int ping, String color) {
        Log.i(TAG, "**** addScoreboardPlayer " + id + " " + name + " " + score + " " + ping + " " + color);
        samp.runOnUiThread(() -> scoreboard.addPlayer(id, name, score, ping, color));
    }

    private void showWantedLevel(boolean z) {
        // Log.i(TAG, "**** showWantedLevel " + z);
        samp.runOnUiThread(() -> wantedLevel.show(z));
    }

    private void setWantedLevel(int level) {
        Log.i(TAG, "**** setWantedLevel " + level);
        samp.runOnUiThread(() -> wantedLevel.setLevel(level));
    }

    public void showKeyboard(boolean z) {
        Log.i(TAG, "**** showKeyboard " + z);
        samp.runOnUiThread(() -> keyboard.show(z));
    }

    private void showChat(boolean z) {
        Log.i(TAG, "**** showChat " + z);
        samp.runOnUiThread(() -> chat.show(z));
    }

    @Override
    public void _sendButtonPanelKey(int id) {
        Log.i(TAG, "**** sendButtonPanelKey " + id);
        sendButtonPanelKey(id);
    }

    @Override
    public void _voicePressed() {
        Log.i(TAG, "**** voicePressed");
        voicePressed();
    }

    @Override
    public void _sendDialogResponse(int dialog_id, int button_id, int list_item, byte[] input) {
        Log.i(TAG, "**** sendDialogResponse " + dialog_id + " " + button_id + " " + list_item + " " + Arrays.toString(input));
        sendDialogResponse(dialog_id, button_id, list_item, input);
    }

    @Override
    public void _sendScoreboardClick(int player_id) {
        Log.i(TAG, "**** _sendScoreboardClick " + player_id);
        sendScoreboardClick(player_id);
    }

    @Override
    public void _keyboardSend(String str) {
        // Log.i(TAG, "**** keyboardSend " + str);

        byte[] ret = new byte[0];

        try {
            ret = str.getBytes("windows-1251");
        } catch (UnsupportedEncodingException e) {
            e.printStackTrace();
        }

        try {
            keyboardSend(ret);
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, Objects.requireNonNull(e.getMessage()));
        }
    }

    public void addChatMessage(String message, String nick, String nickColor) {
        String formattedMessage = nick + ": " + message;
        SpannableString spannableString = new SpannableString(formattedMessage);
        spannableString.setSpan(new ForegroundColorSpan(Color.parseColor(nickColor)), 0, nick.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        spannableString.setSpan(new ForegroundColorSpan(Color.parseColor("#FFFFFF")), nick.length(), formattedMessage.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        samp.runOnUiThread(() -> chat.addMessage(spannableString));
    }

    public void addInfoMessage(String message) {
        SpannableString spannableString = new SpannableString(message);
        spannableString.setSpan(new ForegroundColorSpan(Color.parseColor("#00C8C8")), 0, message.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        samp.runOnUiThread(() -> chat.addMessage(spannableString));
    }

    public void addDebugMessage(String message) {
        SpannableString spannableString = new SpannableString(message);
        spannableString.setSpan(new ForegroundColorSpan(Color.parseColor("#F4A419")), 0, message.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        samp.runOnUiThread(() -> chat.addMessage(spannableString));
    }

    public void addClientMessage(String message, String color) {
        SpannableString spannableString = new SpannableString(message);
        spannableString.setSpan(new ForegroundColorSpan(Color.parseColor(color)), 0, message.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        samp.runOnUiThread(() -> chat.addMessage(spannableString));
    }

    @Override
    public void chatShowKeyboard(boolean z) {

    }

    @Override
    public void _chatSend(String str) {
        Log.i(TAG, "**** chatSend " + str);
        chatSend(str);
    }

    @Override
    public void onHeightChanged(int orientation, int height) {
        if (keyboard != null) {
            keyboard.onHeightChanged(height);
        }

        if (dialog != null) {
            dialog.onHeightChanged(height);
        }
    }

    /* ---- AlynWeb (called from native via jni) ---- */

    public void webCreate(int viewId, float x, float y, float w, float h, boolean interactive, int state) {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null && OffscreenHud.isHudView(viewId)) {
                offscreenHud.create(viewId, x, y, w, h);
                return;
            }
            if (webUI != null) {
                webUI.create(viewId, x, y, w, h, interactive, state);
            }
        });
    }

    public void webDestroy(int viewId) {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null && OffscreenHud.isHudView(viewId)) {
                offscreenHud.destroy(viewId);
                return;
            }
            if (webUI != null) {
                webUI.destroy(viewId);
            }
        });
    }

    public void webSetVisible(int viewId, boolean visible) {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null && OffscreenHud.isHudView(viewId)) {
                offscreenHud.setVisible(viewId, visible);
                return;
            }
            if (webUI != null) {
                webUI.setVisible(viewId, visible);
            }
        });
    }

    public void webSetBounds(int viewId, float x, float y, float w, float h) {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null && OffscreenHud.isHudView(viewId)) {
                offscreenHud.setBounds(viewId, x, y, w, h);
                return;
            }
            if (webUI != null) {
                webUI.setBounds(viewId, x, y, w, h);
            }
        });
    }

    public void webSetInteractive(int viewId, boolean interactive) {
        samp.runOnUiThread(() -> {
            // Offscreen HUDs are display-only by design.
            if (offscreenHud != null && OffscreenHud.isHudView(viewId)) {
                return;
            }
            if (webUI != null) {
                webUI.setInteractive(viewId, interactive);
            }
        });
    }

    public void webLoadHtml(int viewId, String html) {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null && OffscreenHud.isHudView(viewId)) {
                offscreenHud.loadHtml(viewId, html);
                return;
            }
            if (webUI != null) {
                webUI.loadHtml(viewId, html);
            }
        });
    }

    public void webExecuteJs(int viewId, String js) {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null && OffscreenHud.isHudView(viewId)) {
                offscreenHud.executeJs(viewId, js);
                return;
            }
            if (webUI != null) {
                webUI.executeJs(viewId, js);
            }
        });
    }

    public void webSendEvent(int viewId, String event, String payload) {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null && OffscreenHud.isHudView(viewId)) {
                offscreenHud.sendEvent(viewId, event, payload);
                return;
            }
            if (webUI != null) {
                webUI.sendEvent(viewId, event, payload);
            }
        });
    }

    public void webPause(boolean paused) {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null) {
                offscreenHud.pause(paused);
            }
            if (webUI != null) {
                webUI.pause(paused);
            }
        });
    }

    public void webShowTestPage() {
        samp.runOnUiThread(() -> {
            if (webUI != null) {
                webUI.showTestPage();
            }
        });
    }

    public void webDestroyAll() {
        samp.runOnUiThread(() -> {
            if (offscreenHud != null) {
                offscreenHud.destroyAll();
            }
            if (webUI != null) {
                webUI.destroyCurrent();
            }
        });
    }

    @Override
    public void _webEvent(int viewId, String event, String payload) {
        sendWebEvent(viewId, event, payload);
    }

    @Override
    public void _webClosed(int viewId) {
        sendWebClosed(viewId);
    }
}
