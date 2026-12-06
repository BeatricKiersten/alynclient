package com.rawside.client.launcher.ui.fragment;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.joom.paranoid.Obfuscate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.rawside.client.launcher.R;
import com.rawside.client.launcher.ui.adapter.ServerAdapter;
import com.rawside.client.launcher.utils.ServerModel;
import com.rawside.client.launcher.utils.Utils;

@Obfuscate
public class ServersPageFragment extends Fragment {
    private ServerAdapter serverAdapter;
    private List<ServerModel> serverModel;
    private SwipeRefreshLayout swipeRefreshLayout;
    private RecyclerView recyclerView;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.layout_servers, container, false);

        serverModel = new ArrayList<>();

        RecyclerView recyclerView = view.findViewById(R.id.servers_list);
        this.recyclerView = recyclerView;
        recyclerView.setLayoutManager(new LinearLayoutManager(view.getContext()));
        recyclerView.setHasFixedSize(true);

        serverAdapter = new ServerAdapter(getActivity(), serverModel, false);
        // RawSide is always the first entry on the Play page.
        serverAdapter.pinnedServer = new ServerModel(
                "RawSide", Utils.RAWSIDE_HOST, Utils.RAWSIDE_PORT,
                "0", "RawSide client", "0", "0", "English");
        recyclerView.setAdapter(serverAdapter);

        TextInputEditText searchEditText = view.findViewById(R.id.search_edit_text);

        searchEditText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch(Objects.requireNonNull(searchEditText.getText()).toString());
                return true;
            }
            return false;
        });

        swipeRefreshLayout = view.findViewById(R.id.refresh);
        swipeRefreshLayout.setOnRefreshListener(this::refreshServers);

        MaterialButton add_server = view.findViewById(R.id.add_server);
        add_server.setOnClickListener(view1 -> {
            View v = inflater.inflate(R.layout.layout_server_add, null);

            AlertDialog.Builder dialogBuilder = new AlertDialog.Builder(requireActivity()).setView(v);
            AlertDialog dialog = dialogBuilder.create();

            TextInputEditText address = v.findViewById(R.id.address_input_text);
            MaterialButton add_server2 = v.findViewById(R.id.add_server);

            address.setOnEditorActionListener((textView, i, keyEvent) -> i == EditorInfo.IME_ACTION_DONE || i == EditorInfo.IME_ACTION_NEXT || i == EditorInfo.IME_ACTION_UNSPECIFIED);

            add_server2.setOnClickListener(view2 -> {
                // replace \n from the address
                address.setText(Objects.requireNonNull(address.getText()).toString().replace("\n", ""));

                Pattern pattern = Pattern.compile("^(((?!-)[A-Za-z0-9-]{1,63}(?<!-)\\.)+[A-Za-z]{2,6}|localhost|(([0-9]{1,3}\\.){3})[0-9]{1,3}):[0-9]{1,5}$");
                Pattern pattern2 = Pattern.compile("^(((?!-)[A-Za-z0-9-]{1,63}(?<!-)\\.)+[A-Za-z]{2,6}|localhost|(([0-9]{1,3}\\.){3})[0-9]{1,3})$");

                Matcher matcher = pattern.matcher(Objects.requireNonNull(address.getText()).toString());
                Matcher matcher2 = pattern2.matcher(address.getText().toString());

                if (matcher.find() || matcher2.find()) {
                    if (!address.getText().toString().contains(":")) {
                        address.setText(address.getText().toString() + ":7777");
                    }
                    try {
                        if (Utils.addServerToFavorites(getActivity(), address.getText().toString())) {
                            Toast.makeText(getActivity(), "Successfully added server to favorites.", Toast.LENGTH_LONG).show();
                            dialog.dismiss();
                            refreshServers();
                        } else {
                            Toast.makeText(getActivity(), "Server is already in favorites list.", Toast.LENGTH_LONG).show();
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    Toast.makeText(getActivity(), "Invalid host. (Use format HOST:PORT or HOST)", Toast.LENGTH_LONG).show();
                }
            });

            dialog.show();
        });

        requireActivity().getSharedPreferences("samp_settings", Context.MODE_PRIVATE).edit().putBoolean("offline_mode", false).apply();

        refreshServers();

        return view;
    }

    /**
     * "Play now" from the Home page: opens the connect dialog of the first
     * server in the list (RawSide), the same as tapping it manually.
     */
    public void openFirstServer() {
        if (recyclerView == null || serverAdapter == null || serverAdapter.getItemCount() == 0) {
            return;
        }

        RecyclerView.ViewHolder holder = recyclerView.findViewHolderForAdapterPosition(0);
        if (holder != null) {
            holder.itemView.performClick();
            return;
        }

        // The list was still hidden (first time opening straight from Home):
        // wait for the layout pass, then simulate the tap.
        recyclerView.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                recyclerView.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                RecyclerView.ViewHolder viewHolder = recyclerView.findViewHolderForAdapterPosition(0);
                if (viewHolder != null) {
                    viewHolder.itemView.performClick();
                }
            }
        });
    }

    private void performSearch(String query) {
        List<ServerModel> model = new ArrayList<>();

        // RawSide always stays on top, even when filtering.
        if (serverAdapter.pinnedServer != null) {
            model.add(serverAdapter.pinnedServer);
        }

        if (!query.isEmpty()) {
            query = query.toLowerCase();

            // search by host or hostname
            for (ServerModel server : serverModel) {
                if (serverAdapter.pinnedServer != null && server.server_host.equals(serverAdapter.pinnedServer.server_host)) {
                    continue;
                }

                if (server.server_host.toLowerCase().contains(query) || server.server_name.toLowerCase().contains(query)) {
                    model.add(server);
                }
            }
        } else {
            for (ServerModel server : serverModel) {
                if (serverAdapter.pinnedServer != null && server.server_host.equals(serverAdapter.pinnedServer.server_host)) {
                    continue;
                }

                model.add(server);
            }
        }

        serverAdapter.serverModel = model;
        serverAdapter.notifyDataSetChanged();
    }

    public void refreshServers() {
        swipeRefreshLayout.setRefreshing(true);
        serverModel = new ArrayList<>();
        serverAdapter.serverModel = serverModel;
        serverAdapter.refreshServers();
        swipeRefreshLayout.setRefreshing(false);
    }
}
