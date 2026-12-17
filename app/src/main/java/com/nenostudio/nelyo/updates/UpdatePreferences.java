// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

import android.content.Context;
import android.content.SharedPreferences;

/** Persisted state for GitHub Release update checks, ETag caching, and notifications. */
public final class UpdatePreferences {
    private static final String PREF = "nelyo_updates";
    private static final String KEY_LAST_CHECK = "last_check";
    private static final String KEY_LAST_NOTIFIED_VERSION = "last_notified_version";
    private static final String KEY_LAST_NOTIFIED_AT = "last_notified_at";
    private static final String KEY_ETAG = "github_etag";
    private static final String KEY_CACHED_LATEST_CODE = "cached_latest_code";
    private static final String KEY_CACHED_LATEST_NAME = "cached_latest_name";
    private static final String KEY_CACHED_NOTES = "cached_notes";
    private static final String KEY_CACHED_URL = "cached_url";
    private static final String KEY_CACHED_FORCE = "cached_force";
    private static final String KEY_CACHED_SHA256 = "cached_sha256";
    private static final String KEY_CACHED_HTML_URL = "cached_html_url";
    private static final String KEY_CACHED_SIZE = "cached_size";

    private UpdatePreferences() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static long lastCheck(Context c) { return prefs(c).getLong(KEY_LAST_CHECK, 0L); }
    public static void setLastCheck(Context c, long t) { prefs(c).edit().putLong(KEY_LAST_CHECK, t).apply(); }

    public static String etag(Context c) { return prefs(c).getString(KEY_ETAG, ""); }
    public static void setEtag(Context c, String etag) {
        prefs(c).edit().putString(KEY_ETAG, etag == null ? "" : etag.trim()).apply();
    }

    public static boolean shouldAutoCheck(Context c) {
        long last = lastCheck(c);
        return last <= 0L || (System.currentTimeMillis() - last) >= UpdateConfig.AUTO_CHECK_INTERVAL_MS;
    }

    public static void cache(Context c, UpdateInfo info) {
        if (info == null) return;
        prefs(c).edit()
                .putInt(KEY_CACHED_LATEST_CODE, info.versionCode)
                .putString(KEY_CACHED_LATEST_NAME, info.versionName)
                .putString(KEY_CACHED_NOTES, info.releaseNotes)
                .putString(KEY_CACHED_URL, info.downloadUrl)
                .putBoolean(KEY_CACHED_FORCE, info.forceUpdate)
                .putString(KEY_CACHED_SHA256, info.sha256)
                .putString(KEY_CACHED_HTML_URL, info.htmlUrl)
                .putLong(KEY_CACHED_SIZE, info.assetSize)
                .apply();
    }

    public static UpdateInfo cached(Context c) {
        SharedPreferences p = prefs(c);
        UpdateInfo info = new UpdateInfo(
                p.getInt(KEY_CACHED_LATEST_CODE, 0),
                p.getString(KEY_CACHED_LATEST_NAME, ""),
                p.getString(KEY_CACHED_URL, ""),
                p.getString(KEY_CACHED_NOTES, ""),
                p.getBoolean(KEY_CACHED_FORCE, false),
                p.getString(KEY_CACHED_SHA256, ""),
                p.getString(KEY_CACHED_HTML_URL, ""),
                p.getLong(KEY_CACHED_SIZE, -1L));
        return info.isValid() ? info : null;
    }

    public static boolean shouldNotify(Context c, int versionCode) {
        SharedPreferences p = prefs(c);
        int lastCode = p.getInt(KEY_LAST_NOTIFIED_VERSION, -1);
        long lastAt = p.getLong(KEY_LAST_NOTIFIED_AT, 0L);
        if (lastCode != versionCode) return true;
        return (System.currentTimeMillis() - lastAt) >= UpdateConfig.NOTIFICATION_REPEAT_MS;
    }

    public static void markNotified(Context c, int versionCode) {
        prefs(c).edit()
                .putInt(KEY_LAST_NOTIFIED_VERSION, versionCode)
                .putLong(KEY_LAST_NOTIFIED_AT, System.currentTimeMillis())
                .apply();
    }
}
