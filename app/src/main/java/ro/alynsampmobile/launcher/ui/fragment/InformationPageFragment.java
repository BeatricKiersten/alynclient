package ro.alynsampmobile.launcher.ui.fragment;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.joom.paranoid.Obfuscate;

import ro.alynsampmobile.launcher.BuildConfig;
import ro.alynsampmobile.launcher.R;
import ro.alynsampmobile.launcher.databinding.FragmentInformationPageBinding;
import ro.alynsampmobile.launcher.utils.Utils;

@Obfuscate
public class InformationPageFragment extends Fragment {
    private FragmentInformationPageBinding binding;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = FragmentInformationPageBinding.inflate(inflater, container, false);

        TextView version = binding.appVersion;
        if (version != null) {
            version.setText("v" + BuildConfig.VERSION_NAME);
        }

        // Quick actions: jump straight to the Play / Settings tabs.
        binding.quickPlay.setOnClickListener(v -> {
            View playTab = requireActivity().findViewById(R.id.playLayout);
            if (playTab != null) {
                playTab.performClick();
            }
        });

        binding.quickSettings.setOnClickListener(v -> {
            View settingsTab = requireActivity().findViewById(R.id.settingsLayout);
            if (settingsTab != null) {
                settingsTab.performClick();
            }
        });

        binding.discordCard.setOnClickListener(v -> openUrl(Utils.discord));
        binding.iconDiscord.setOnClickListener(v -> openUrl(Utils.discord));

        View.OnClickListener showChangelog = v ->
                new AlertDialog.Builder(requireActivity())
                        .setTitle("Changelog:")
                        .setMessage(Utils.getChangelog())
                        .setPositiveButton("OK", (dialog, which) -> dialog.dismiss())
                        .show();
        binding.changelogCard.setOnClickListener(showChangelog);
        binding.iconChangelogs.setOnClickListener(showChangelog);

        return binding.getRoot();
    }

    private void openUrl(String url) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        startActivity(intent);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
