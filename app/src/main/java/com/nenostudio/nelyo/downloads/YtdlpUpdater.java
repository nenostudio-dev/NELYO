// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.downloads;

import android.content.Context;
import android.util.Log;

import com.nenostudio.nelyo.utils.MediaUrlUtils;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_common.SharedPrefsHelper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Self-updater for the embedded yt-dlp binary (separate from NELYO APK updates).
 */
public final class YtdlpUpdater {

    private static final String TAG = "YtdlpUpdater";
    private static final String YTDLP_LATEST_URL =
            "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp";

    public static final class Outcome {
        public final String message;
        public Outcome(String message) { this.message = message; }
    }

    private YtdlpUpdater() { }

    public static Outcome updateBinary(Context context) throws Exception {
        Context app = context.getApplicationContext();
        String[] tagOut = new String[1];
        HttpURLConnection conn = followRedirects(openHttp(YTDLP_LATEST_URL), tagOut);
        String tag = tagOut[0];
        if (tag == null) tag = readLatestTagFromApi();

        String oldTag = YoutubeDL.getInstance().version(app);
        if (tag != null && tag.equals(oldTag)) {
            conn.disconnect();
            return new Outcome("Already up to date (" + tag + ")");
        }

        File downloaded = File.createTempFile("ytdlp-new-", null, app.getCacheDir());
        File backup = File.createTempFile("ytdlp-old-", null, app.getCacheDir());
        try {
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(downloaded)) {
                MediaUrlUtils.copyStream(in, out);
            }
            if (downloaded.length() < 500000) {
                throw new IOException("Downloaded file looks invalid ("
                        + downloaded.length() + " bytes)");
            }

            File baseDir = new File(app.getNoBackupFilesDir(), YoutubeDL.baseName);
            File ytdlpDir = new File(baseDir, YoutubeDL.ytdlpDirName);
            File binary = new File(ytdlpDir, YoutubeDL.ytdlpBin);
            boolean hadOld = binary.exists() && binary.length() > 0;
            if (hadOld) {
                try (InputStream in = new FileInputStream(binary);
                     FileOutputStream out = new FileOutputStream(backup)) {
                    MediaUrlUtils.copyStream(in, out);
                }
            }

            try {
                if (!ytdlpDir.exists()) ytdlpDir.mkdirs();
                try (InputStream in = new FileInputStream(downloaded);
                     FileOutputStream out = new FileOutputStream(binary)) {
                    MediaUrlUtils.copyStream(in, out);
                }
                if (!binary.setExecutable(true, false)) {
                    Log.w(TAG, "could not set executable bit on yt-dlp binary");
                }
                String finalTag = tag == null ? "unknown" : tag;
                SharedPrefsHelper.update(app, "dlpVersion", finalTag);
                SharedPrefsHelper.update(app, "dlpVersionName", "yt-dlp " + finalTag);
                return new Outcome("Updated to " + finalTag);
            } catch (Exception e) {
                if (hadOld) {
                    try (InputStream in = new FileInputStream(backup);
                         FileOutputStream out = new FileOutputStream(binary)) {
                        MediaUrlUtils.copyStream(in, out);
                    }
                    binary.setExecutable(true, false);
                } else if (binary.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    binary.delete();
                }
                throw e;
            }
        } finally {
            conn.disconnect();
            //noinspection ResultOfMethodCallIgnored
            downloaded.delete();
            //noinspection ResultOfMethodCallIgnored
            backup.delete();
        }
    }

    private static HttpURLConnection openHttp(String urlString) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(false);
        // GitHub blocks requests without a User-Agent — the library updater forgot
        // this, which caused "failed to update youtube-dl".
        conn.setRequestProperty("User-Agent", "NELYO/1.26.12(4) (Android)");
        conn.setRequestProperty("Accept", "application/octet-stream,application/json");
        return conn;
    }

    /** Follow GitHub's redirect chain manually and capture the release tag. */
    private static HttpURLConnection followRedirects(HttpURLConnection conn,
                                                     String[] tagOut) throws IOException {
        for (int i = 0; i < 6; i++) {
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = conn.getHeaderField("Location");
                if (location == null) {
                    throw new IOException("Redirect without a location (HTTP " + code + ")");
                }
                if (tagOut[0] == null) {
                    Matcher m = Pattern.compile("/releases/download/([^/]+)/")
                            .matcher(location);
                    if (m.find()) tagOut[0] = m.group(1);
                }
                conn.disconnect();
                conn = openHttp(location);
                continue;
            }
            if (code != 200) {
                throw new IOException("HTTP " + code + " while contacting GitHub");
            }
            return conn;
        }
        throw new IOException("Too many redirects while contacting GitHub");
    }

    private static String readLatestTagFromApi() {
        HttpURLConnection conn = null;
        try {
            conn = followRedirects(openHttp(
                    "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"),
                    new String[1]);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                MediaUrlUtils.copyStream(in, bos);
            }
            JSONObject json = new JSONObject(bos.toString("UTF-8"));
            return json.optString("tag_name", null);
        } catch (Exception e) {
            Log.w(TAG, "could not read release tag from API", e);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
