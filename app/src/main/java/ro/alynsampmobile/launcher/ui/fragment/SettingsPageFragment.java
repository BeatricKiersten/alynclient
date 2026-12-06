package ro.alynsampmobile.launcher.ui.fragment;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.Switch;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.joom.paranoid.Obfuscate;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import ro.alynsampmobile.launcher.R;
import ro.alynsampmobile.launcher.SplashActivity;
import ro.alynsampmobile.launcher.utils.Utils;

@Obfuscate
public class SettingsPageFragment extends Fragment {
    private static final int[] RENDER_SCALE_VALUES = {50, 66, 75, 85, 100};
    private static final String[] RENDER_SCALE_LABELS = {
            "Very low (50%)", "Performance (66%)", "Balanced (75%)", "High (85%)", "Native (100%)"
    };

    // Order shown in the dropdown: Potato, Full, Max.
    // Values: 0 = Full, 1 = Potato, 2 = Max.
    private static final int[] GRAPHICS_MODE_VALUES = {1, 0, 2};
    private static final String[] GRAPHICS_MODE_LABELS = {
            "Potato (max FPS)", "Full", "Max"
    };

    private static final int[] FPS_LIMIT_VALUES = {30, 45, 60, 90, 120};
    private static final String[] FPS_LIMIT_LABELS = {
            "30 FPS", "45 FPS", "60 FPS", "90 FPS", "120 FPS"
    };

    private MaterialAutoCompleteTextView samp_version, render_scale, graphics_mode, fps_limit;
    private Switch voice, timestamp, fullscreen, displayfps, systemkeyboard, modify_files;
    private MaterialButton data_full, data_lite, restore_button;
    private MaterialButton chat_minus, chat_strings, chat_plus;
    private TextInputEditText chatposx, chatposy, chatsizex, chatsizey, fontsize;
    private SharedPreferences settings_prefs;

    public SettingsPageFragment() {
        // Required empty public constructor
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_settings_page, container, false);
        settings_prefs = requireActivity().getSharedPreferences("samp_settings", Context.MODE_PRIVATE);

        initViews(view);
        setupListeners();
        setWidgetsForSettings();

        return view;
    }

    private void initViews(View view) {
        samp_version = view.findViewById(R.id.samp_version);
        render_scale = view.findViewById(R.id.render_scale);
        graphics_mode = view.findViewById(R.id.graphics_mode);
        fps_limit = view.findViewById(R.id.fps_limit);
        voice = view.findViewById(R.id.voice_switch);
        timestamp = view.findViewById(R.id.timestamp_switch);
        fullscreen = view.findViewById(R.id.fullscreen_switch);
        displayfps = view.findViewById(R.id.displayfps_switch);
        systemkeyboard = view.findViewById(R.id.systemkeyboard_switch);
        modify_files = view.findViewById(R.id.modify_switch);
        data_full = view.findViewById(R.id.data_full);
        data_lite = view.findViewById(R.id.data_lite);
        restore_button = view.findViewById(R.id.restore_button);
        chat_minus = view.findViewById(R.id.chat_minus);
        chat_strings = view.findViewById(R.id.chat_strings);
        chat_plus = view.findViewById(R.id.chat_plus);
        chatposx = view.findViewById(R.id.chatposx);
        chatposy = view.findViewById(R.id.chatposy);
        chatsizex = view.findViewById(R.id.chatsizex);
        chatsizey = view.findViewById(R.id.chatsizey);
        fontsize = view.findViewById(R.id.fontsize);

        TextView copyright = view.findViewById(R.id.copyright_text);
        if (copyright != null) {
            copyright.setText(Utils.copyright);
        }
    }

    private void setupListeners() {
        String[] items = {"0.3.7", "0.3.7-R4"};
        ArrayAdapter<String> selectCoreAdapter = new ArrayAdapter<>(requireContext(), R.layout.layout_setting_version, items);
        samp_version.setAdapter(selectCoreAdapter);
        samp_version.setText(items[settings_prefs.getInt("samp_version", 0)], false);
        samp_version.setOnItemClickListener((adapterView, v, i, l) -> savePreference("samp_version", i));

        ArrayAdapter<String> renderScaleAdapter = new ArrayAdapter<>(requireContext(), R.layout.layout_setting_version, RENDER_SCALE_LABELS);
        render_scale.setAdapter(renderScaleAdapter);
        render_scale.setOnItemClickListener((adapterView, v, i, l) -> savePreference("render_scale", RENDER_SCALE_VALUES[i]));

        ArrayAdapter<String> graphicsModeAdapter = new ArrayAdapter<>(requireContext(), R.layout.layout_setting_version, GRAPHICS_MODE_LABELS);
        graphics_mode.setAdapter(graphicsModeAdapter);
        graphics_mode.setOnItemClickListener((adapterView, v, i, l) -> savePreference("graphics_mode", GRAPHICS_MODE_VALUES[i]));

        ArrayAdapter<String> fpsLimitAdapter = new ArrayAdapter<>(requireContext(), R.layout.layout_setting_version, FPS_LIMIT_LABELS);
        fps_limit.setAdapter(fpsLimitAdapter);
        fps_limit.setOnItemClickListener((adapterView, v, i, l) -> savePreference("fps_limit", FPS_LIMIT_VALUES[i]));

        // The launcher only ships the new game version; keep the preference
        // pinned so settings.json always describes it correctly.
        savePreference("game_version", 0);

        setupSwitchListeners();
        setupDataButtons();
        setupRestoreButton();
        setupChatButtons();
        setupTextWatchers();
    }

    private void setupSwitchListeners() {
        Map<CompoundButton, String> switchMap = new HashMap<>();
        switchMap.put(systemkeyboard, "system_keyboard");
        switchMap.put(timestamp, "timestamp");
        switchMap.put(fullscreen, "fullscreen");
        switchMap.put(displayfps, "display_fps");
        switchMap.put(voice, "voice_chat");

        for (Map.Entry<CompoundButton, String> entry : switchMap.entrySet()) {
            setupSwitch(entry.getKey(), entry.getValue());
        }

        setupSwitchWithWarning(modify_files);
    }

    private void setupSwitch(CompoundButton switchButton, String key) {
        switchButton.setOnCheckedChangeListener(null);
        switchButton.setChecked(settings_prefs.getBoolean(key, false));
        switchButton.setOnCheckedChangeListener((buttonView, isChecked) -> savePreference(key, isChecked));
    }

    private void setupSwitchWithWarning(CompoundButton switchButton) {
        switchButton.setOnCheckedChangeListener(null);
        switchButton.setChecked(settings_prefs.getBoolean("modify_files", false));

        switchButton.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked && buttonView.isPressed()) {
                showAlertDialog("If you enable this feature, the launcher will not ask you to update game files anymore. If you face crashes, disable this option and update game files!",
                        (dialog, which) -> dialog.dismiss(), (dialog, which) -> {
                            switchButton.setChecked(false);
                            dialog.dismiss();
                        });
            }
            savePreference("modify_files", isChecked);
        });
    }

    private void setupDataButtons() {
        data_full.setOnClickListener(v -> handleDataChange("full", data_full));
        data_lite.setOnClickListener(v -> handleDataChange("lite", data_lite));
    }

    private void setupRestoreButton() {
        restore_button.setOnClickListener(v -> showAlertDialog("Are you sure you want to restore default settings?", (dialog, which) -> {
            Utils.restoreSettings(requireContext());
            setWidgetsForSettings();
            dialog.dismiss();
        }, (dialog, which) -> dialog.dismiss()));
    }

    private void handleDataChange(String type, MaterialButton button) {
        if (settings_prefs.getString("files_type", "none").equals(type)) {
            button.setChecked(true);
            return;
        }

        showAlertDialog("Are you sure you want to change the game files to " + type + "?", (dialog, which) -> {
                    savePreference("files_type", type);
                    Intent intent = new Intent(getContext(), SplashActivity.class);
                    startActivity(intent);
                    requireActivity().finish();
                },
                (dialog, which) -> {
                    button.setChecked(false);
                    dialog.dismiss();
                });
    }

    private void setupChatButtons() {
        chat_minus.setOnClickListener(v -> {
            adjustChatStrings(-1);
            chat_minus.setChecked(false);
        });
        chat_plus.setOnClickListener(v -> {
            adjustChatStrings(1);
            chat_plus.setChecked(false);
        });
    }

    private void adjustChatStrings(int delta) {
        int currentValue = settings_prefs.getInt("chat_strings", 5);
        int newValue = currentValue + delta;

        if (newValue < 5 || newValue > 20) return;

        chat_strings.setText(String.valueOf(newValue));
        savePreference("chat_strings", newValue);
    }

    private void setupTextWatchers() {
        setupTextWatcher(chatposx, "chat_posx", text -> text.isEmpty() ? 100 : Integer.parseInt(text));
        setupTextWatcher(chatposy, "chat_posy", text -> text.isEmpty() ? 10 : Integer.parseInt(text));
        setupTextWatcher(chatsizex, "chat_sizex", text -> text.isEmpty() ? 400 : Integer.parseInt(text));
        setupTextWatcher(chatsizey, "chat_sizey", text -> text.isEmpty() ? 150 : Integer.parseInt(text));
        setupTextWatcher(fontsize, "font_size", text -> text.isEmpty() ? 0.0f : Float.parseFloat(text));
    }

    private <T> void setupTextWatcher(TextInputEditText editText, String key, Function<String, T> parser) {
        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String text = s.toString();
                if (text.isEmpty()) {
                    return;
                }

                T value;
                try {
                    value = parser.apply(text);
                } catch (NumberFormatException e) {
                    return;
                }

                if (value instanceof Integer) savePreference(key, value);
                if (value instanceof Float) savePreference(key, value);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    private void setWidgetsForSettings() {
        Map<CompoundButton, String> switchMap = new HashMap<>();
        switchMap.put(systemkeyboard, "system_keyboard");
        switchMap.put(timestamp, "timestamp");
        switchMap.put(fullscreen, "fullscreen");
        switchMap.put(displayfps, "display_fps");
        switchMap.put(voice, "voice_chat");
        switchMap.put(modify_files, "modify_files");

        for (Map.Entry<CompoundButton, String> entry : switchMap.entrySet()) {
            entry.getKey().setChecked(settings_prefs.getBoolean(entry.getValue(), false));
        }

        String fileType = settings_prefs.getString("files_type", "none");
        data_full.setChecked("full".equals(fileType));
        data_lite.setChecked("lite".equals(fileType));

        chat_strings.setText(String.valueOf(settings_prefs.getInt("chat_strings", 5)));
        chatposx.setText(String.valueOf(settings_prefs.getInt("chat_posx", 100)));
        chatposy.setText(String.valueOf(settings_prefs.getInt("chat_posy", 10)));
        chatsizex.setText(String.valueOf(settings_prefs.getInt("chat_sizex", 400)));
        chatsizey.setText(String.valueOf(settings_prefs.getInt("chat_sizey", 150)));

        render_scale.setText(renderScaleLabel(settings_prefs.getInt("render_scale", 100)), false);

        graphics_mode.setText(graphicsModeLabel(settings_prefs.getInt("graphics_mode", 0)), false);

        fps_limit.setText(fpsLimitLabel(settings_prefs.getInt("fps_limit", 60)), false);

        fontsize.setText(String.valueOf(settings_prefs.getFloat("font_size", 26.0f)));
    }

    private String renderScaleLabel(int percent) {
        int best = RENDER_SCALE_LABELS.length - 1;
        int bestDelta = Integer.MAX_VALUE;

        for (int i = 0; i < RENDER_SCALE_VALUES.length; i++) {
            int delta = Math.abs(RENDER_SCALE_VALUES[i] - percent);
            if (delta < bestDelta) {
                bestDelta = delta;
                best = i;
            }
        }

        return RENDER_SCALE_LABELS[best];
    }

    private String graphicsModeLabel(int mode) {
        for (int i = 0; i < GRAPHICS_MODE_VALUES.length; i++) {
            if (GRAPHICS_MODE_VALUES[i] == mode) {
                return GRAPHICS_MODE_LABELS[i];
            }
        }

        return graphicsModeLabel(0);
    }

    private String fpsLimitLabel(int fps) {
        int best = FPS_LIMIT_LABELS.length - 1;
        int bestDelta = Integer.MAX_VALUE;

        for (int i = 0; i < FPS_LIMIT_VALUES.length; i++) {
            int delta = Math.abs(FPS_LIMIT_VALUES[i] - fps);
            if (delta < bestDelta) {
                bestDelta = delta;
                best = i;
            }
        }

        return FPS_LIMIT_LABELS[best];
    }

    private void savePreference(String key, Object value) {
        SharedPreferences.Editor editor = settings_prefs.edit();

        if (value instanceof Integer) editor.putInt(key, (Integer) value);
        else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
        else if (value instanceof Float) editor.putFloat(key, (Float) value);
        else if (value instanceof String) editor.putString(key, (String) value);

        editor.apply();
        Utils.saveSettings(getContext());
    }

    private void showAlertDialog(String message, DialogInterface.OnClickListener positiveListener, DialogInterface.OnClickListener negativeListener) {
        new AlertDialog.Builder(requireActivity())
                .setTitle("Warning:")
                .setMessage(message)
                .setPositiveButton("OK", positiveListener)
                .setNegativeButton("Cancel", negativeListener)
                .show();
    }
}
