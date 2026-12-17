// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

/**
 * Centralized update configuration. Replace UPDATE_API_URL with your real
 * HTTPS endpoint (self-hosted JSON or a server that serves this JSON shape).
 *
 * Expected JSON:
 * {
 *   "versionCode": 2612003,
 *   "versionName": "1.26.12(3)",
 *   "downloadUrl": "https://example.com/nelyo.apk",
 *   "releaseNotes": "...",
 *   "forceUpdate": false,
 *   "sha256": "optional hex sha256 of apk"
 * }
 */
public final class UpdateConfig {
    private UpdateConfig() { }

    /**
     * Placeholder endpoint. Keep HTTPS. The updater treats a placeholder/empty
     * URL as "not configured" and reports a clear message instead of crashing.
     */
    public static final String UPDATE_API_URL =
            "https://example.com/nelyo/update.json";

    /** Minimum interval for automatic checks (milliseconds). */
    public static final long AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L; // 6 hours

    public static final int CONNECT_TIMEOUT_MS = 15000;
    public static final int READ_TIMEOUT_MS = 20000;
    public static final int DOWNLOAD_CONNECT_TIMEOUT_MS = 15000;
    public static final int DOWNLOAD_READ_TIMEOUT_MS = 30000;

    /** Re-show the same available version notification at most once per day. */
    public static final long NOTIFICATION_REPEAT_MS = 24L * 60L * 60L * 1000L;

    public static boolean isConfigured() {
        return isHttpsUrl(UPDATE_API_URL)
                && !UPDATE_API_URL.contains("example.com/nelyo/update.json");
    }

    public static boolean isHttpsUrl(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase();
        return u.startsWith("https://") && u.length() > "https://".length();
    }
}
