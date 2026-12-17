// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Checks the configured HTTPS endpoint for a newer NELYO APK. */
public final class UpdateChecker {
    private static final String TAG = "NelyoUpdate";

    public static final class Result {
        public final UpdateInfo info;      // non-null when update is available
        public final UpdateInfo latest;    // latest info even if no update
        public final String message;       // human-readable status/error
        public final boolean updateAvailable;

        Result(UpdateInfo info, UpdateInfo latest, String message, boolean updateAvailable) {
            this.info = info;
            this.latest = latest;
            this.message = message;
            this.updateAvailable = updateAvailable;
        }
    }

    private UpdateChecker() { }

    public static Result check(Context context) {
        if (!UpdateConfig.isConfigured()) {
            return new Result(null, null,
                    "Update server is not configured yet. Set UpdateConfig.UPDATE_API_URL to your HTTPS JSON endpoint.",
                    false);
        }
        if (!isNetworkAvailable(context)) {
            return new Result(null, UpdatePreferences.cached(context),
                    "No internet connection.", false);
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(UpdateConfig.UPDATE_API_URL).openConnection();
            conn.setConnectTimeout(UpdateConfig.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(UpdateConfig.READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "NELYO/" + installedVersionName(context) + " (Android)");
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return new Result(null, UpdatePreferences.cached(context),
                        "Update check failed (HTTP " + code + ").", false);
            }
            String body = readAll(conn.getInputStream());
            UpdateInfo latest = parse(body);
            if (latest == null || !latest.isValid()) {
                return new Result(null, UpdatePreferences.cached(context),
                        "Update information is invalid.", false);
            }
            UpdatePreferences.cache(context, latest);
            UpdatePreferences.setLastCheck(context, System.currentTimeMillis());

            int installed = installedVersionCode(context);
            if (latest.versionCode <= installed) {
                return new Result(null, latest, "NELYO is up to date.", false);
            }
            // Never offer a download URL that points to a different package host by accident? URL already HTTPS.
            return new Result(latest, latest, "Update available.", true);
        } catch (Exception e) {
            Log.w(TAG, "Update check failed", e);
            return new Result(null, UpdatePreferences.cached(context),
                    friendlyError(e), false);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static UpdateInfo parse(String body) {
        if (body == null) return null;
        try {
            JSONObject o = new JSONObject(body.trim());
            int versionCode = o.optInt("versionCode", -1);
            String versionName = o.optString("versionName", "").trim();
            String downloadUrl = o.optString("downloadUrl", "").trim();
            String notes = o.optString("releaseNotes", "").trim();
            boolean force = o.optBoolean("forceUpdate", false);
            String sha256 = o.optString("sha256", "").trim();
            if (versionCode <= 0 || versionName.isEmpty() || downloadUrl.isEmpty()) return null;
            return new UpdateInfo(versionCode, versionName, downloadUrl, notes, force, sha256);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isNetworkAvailable(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                android.net.Network n = cm.getActiveNetwork();
                if (n == null) return false;
                NetworkCapabilities cap = cm.getNetworkCapabilities(n);
                return cap != null && (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                        || cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        || cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
            } else {
                android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
                return ni != null && ni.isConnected();
            }
        } catch (Throwable t) {
            return false;
        }
    }

    public static int installedVersionCode(Context context) {
        try {
            PackageInfo p = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return (int) p.getLongVersionCode();
            return p.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    public static String installedVersionName(Context context) {
        try {
            PackageInfo p = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return p.versionName == null ? "" : p.versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String readAll(InputStream is) throws IOException {
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[2048];
        int n;
        while ((n = br.read(buf)) >= 0) {
            sb.append(buf, 0, n);
            if (sb.length() > 256 * 1024) break; // sanity limit
        }
        return sb.toString();
    }

    private static String friendlyError(Exception e) {
        String m = e.getMessage();
        if (m == null) return "Could not check for updates.";
        String l = m.toLowerCase();
        if (l.contains("unable to resolve host") || l.contains("unknownhost")) return "No internet connection.";
        if (l.contains("timeout")) return "Update check timed out.";
        if (l.contains("ssl") || l.contains("cert")) return "Secure connection failed.";
        return "Could not check for updates.";
    }
}
