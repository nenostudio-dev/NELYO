// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.activities;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.nenostudio.nelyo.App;
import com.nenostudio.nelyo.R;
import com.nenostudio.nelyo.utils.SafeLaunch;

/**
 * Displays NELYO's license and all third-party open-source component licenses
 * (yt-dlp, FFmpeg, aria2, CPython, youtubedl-android, AndroidX, Material).
 */
public class LicensesActivity extends AppCompatActivity {

    private static final class Entry {
        final String name;
        final String license;
        final String description;
        final String url;

        Entry(String name, String license, String description, String url) {
            this.name = name;
            this.license = license;
            this.description = description;
            this.url = url;
        }
    }

    private static final Entry[] ENTRIES = new Entry[]{
            new Entry(
                    "NELYO",
                    "GPL-3.0",
                    "NELYO is a product of NenoStudio — native Android media downloader.",
                    "https://github.com/nenostudio-dev/NELYO/blob/main/LICENSE"),
            new Entry(
                    "yt-dlp",
                    "Unlicense",
                    "Command-line audio and video extractor powering site scanning and downloads.",
                    "https://github.com/yt-dlp/yt-dlp/blob/master/LICENSE"),
            new Entry(
                    "FFmpeg",
                    "LGPL-2.1+ / GPL-2.0+",
                    "Multimedia framework used for stream muxing, audio extraction and subtitle/thumbnail embedding.",
                    "https://www.ffmpeg.org/legal.html"),
            new Entry(
                    "aria2",
                    "GPL-2.0+",
                    "Lightweight multi-connection download utility for accelerated HTTP/HTTPS transfers.",
                    "https://github.com/aria2/aria2/blob/master/COPYING"),
            new Entry(
                    "CPython (Python Runtime)",
                    "PSF License v2",
                    "Embedded Python interpreter used internally to execute yt-dlp on Android.",
                    "https://docs.python.org/3/license.html"),
            new Entry(
                    "youtubedl-android",
                    "GPL-3.0",
                    "Android wrapper library bundling the Python, FFmpeg and aria2 runtime bridge.",
                    "https://github.com/yausername/youtubedl-android/blob/master/LICENSE"),
            new Entry(
                    "AndroidX Libraries",
                    "Apache-2.0",
                    "AppCompat, Core and Activity compatibility libraries from the Android Open Source Project.",
                    "https://www.apache.org/licenses/LICENSE-2.0"),
            new Entry(
                    "Material Components for Android",
                    "Apache-2.0",
                    "Material 3 UI components, switches, chips, cards and Dynamic Colors.",
                    "https://github.com/material-components/material-components-android/blob/master/LICENSE")
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        try {
            App.applyTheme(this);
        } catch (Throwable ignored) { }
        super.onCreate(savedInstanceState);
        App.applyDynamicColor(this);
        try {
            setContentView(R.layout.activity_licenses);
            findViewById(R.id.licensesBack).setOnClickListener(v -> finish());

            LinearLayout list = findViewById(R.id.licensesList);
            LayoutInflater inflater = LayoutInflater.from(this);
            for (Entry entry : ENTRIES) {
                View card = inflater.inflate(R.layout.item_license, list, false);
                TextView name = card.findViewById(R.id.licenseName);
                TextView badge = card.findViewById(R.id.licenseBadge);
                TextView desc = card.findViewById(R.id.licenseDesc);
                MaterialButton open = card.findViewById(R.id.licenseOpenBtn);

                name.setText(entry.name);
                badge.setText(entry.license);
                desc.setText(entry.description);
                open.setOnClickListener(v -> openUrl(entry.url));
                card.setOnClickListener(v -> openUrl(entry.url));
                list.addView(card);
            }
        } catch (Throwable t) {
            SafeLaunch.showFatal(this, "LicensesActivity.onCreate", t);
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, "Could not open link", Toast.LENGTH_SHORT).show();
        }
    }
}
