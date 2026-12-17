// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.activities;
import com.nenostudio.nelyo.cookies.CookieStore;
import com.nenostudio.nelyo.App;
import com.nenostudio.nelyo.R;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Dedicated cookie-profile manager opened from Settings. Profiles are stored
 * in app-private files by {@link CookieStore}; the active profile is used for
 * every scan and download without touching the rest of the download flow.
 */
public class CookieActivity extends AppCompatActivity {

    private static final int REQ_IMPORT = 2101;

    private LinearLayout list;
    private TextView empty;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        App.applyTheme(this);
        super.onCreate(savedInstanceState);
        App.applyDynamicColor(this);
        setContentView(R.layout.activity_cookies);

        list = findViewById(R.id.cookieList);
        empty = findViewById(R.id.cookiesEmpty);

        findViewById(R.id.cookiesBack).setOnClickListener(v -> finish());
        findViewById(R.id.addCookieBtn).setOnClickListener(v -> showEditor(null, null));
        findViewById(R.id.importCookieBtn).setOnClickListener(v -> importFile());
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        List<CookieStore.Profile> profiles = CookieStore.list(this);
        String activeId = CookieStore.activeId(this);
        empty.setVisibility(profiles.isEmpty() ? View.VISIBLE : View.GONE);

        LayoutInflater inflater = LayoutInflater.from(this);
        for (CookieStore.Profile profile : profiles) {
            View row = inflater.inflate(R.layout.item_cookie_profile, list, false);
            TextView name = row.findViewById(R.id.cookieName);
            TextView meta = row.findViewById(R.id.cookieMeta);
            MaterialButton edit = row.findViewById(R.id.cookieEditBtn);
            MaterialButton delete = row.findViewById(R.id.cookieDeleteBtn);
            android.widget.ImageView active =
                    row.findViewById(R.id.cookieActiveIcon);

            boolean isActive = profile.id.equals(activeId);
            name.setText(profile.name);
            String when = profile.updatedAt <= 0 ? "" : " · "
                    + new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
                    .format(new Date(profile.updatedAt));
            meta.setText((isActive ? "Active · " : "")
                    + profile.cookieCount + " cookies" + when);
            active.setImageResource(isActive
                    ? R.drawable.bg_playlist_check_on : R.drawable.bg_playlist_check_off);

            row.setOnClickListener(v -> activate(profile));
            edit.setOnClickListener(v -> showEditor(profile, null));
            delete.setOnClickListener(v -> confirmDelete(profile));
            list.addView(row);
        }
    }

    private void activate(CookieStore.Profile profile) {
        if (profile.id.equals(CookieStore.activeId(this))) return;
        CookieStore.setActive(this, profile.id);
        render();
        Toast.makeText(this, profile.name + " is now active", Toast.LENGTH_SHORT).show();
    }

    private void confirmDelete(CookieStore.Profile profile) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Delete cookie profile?")
                .setMessage("“" + profile.name + "” will be removed from this phone.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    CookieStore.delete(this, profile.id);
                    render();
                    Toast.makeText(this, "Cookie profile deleted", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    /**
     * Shows the add/edit dialog. When {@code prefillContent} is non-null it is
     * used instead of the profile's stored contents (used by file import).
     */
    private void showEditor(@Nullable CookieStore.Profile profile,
                            @Nullable String prefillContent) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_cookie_edit, null);
        TextInputLayout nameLayout = view.findViewById(R.id.cookieNameLayout);
        TextInputLayout contentLayout = view.findViewById(R.id.cookieContentLayout);
        TextInputEditText nameInput = view.findViewById(R.id.cookieNameInput);
        TextInputEditText contentInput = view.findViewById(R.id.cookieContentInput);

        boolean editing = profile != null;
        if (editing) {
            nameInput.setText(profile.name);
            contentInput.setText(prefillContent != null
                    ? prefillContent : CookieStore.read(this, profile.id));
        } else if (prefillContent != null) {
            contentInput.setText(prefillContent);
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(editing ? "Edit cookie profile" : "Add cookie profile")
                .setView(view)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    nameLayout.setError(null);
                    contentLayout.setError(null);
                    String name = nameInput.getText() == null
                            ? "" : nameInput.getText().toString().trim();
                    String content = contentInput.getText() == null
                            ? "" : contentInput.getText().toString();
                    if (name.isEmpty()) {
                        nameLayout.setError("Enter a profile name");
                        return;
                    }
                    if (content.trim().isEmpty()) {
                        contentLayout.setError("Paste the cookies.txt content");
                        return;
                    }
                    CookieStore.NormalizeResult stats = CookieStore.normalize(content);
                    if (stats.cookies == 0) {
                        contentLayout.setError(
                                "No cookies found. Export a Netscape cookies.txt file.");
                        return;
                    }
                    try {
                        CookieStore.Profile saved = CookieStore.save(this,
                                editing ? profile.id : null, name, stats.content);
                        if (!editing) CookieStore.setActive(this, saved.id);
                        dialog.dismiss();
                        render();
                        Toast.makeText(this, "Saved “" + saved.name + "” · "
                                + stats.cookies + " cookies", Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        contentLayout.setError("Could not save: " + e.getMessage());
                    }
                }));
        dialog.show();
    }

    private void importFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_IMPORT);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("Could not open file");
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
            }
            String content = CookieStore.normalize(sb.toString()).content;
            showEditor(null, content);
            Toast.makeText(this, "Review and save the imported profile",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Could not read file: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }
}
