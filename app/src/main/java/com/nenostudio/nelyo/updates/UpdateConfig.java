// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

/**
 * Centralized GitHub Releases update configuration for NELYO.
 * Checks {@code https://api.github.com/repos/<owner>/<repo>/releases/latest}
 * and downloads the matching APK asset directly from GitHub Releases.
 */
public final class UpdateConfig {
    private UpdateConfig() { }

    public static final String GITHUB_OWNER = "nenostudio-dev";
    public static final String GITHUB_REPO = "NELYO";

    /** GitHub Releases API endpoint for the latest published release. */
    public static final String GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/latest";

    /** Fallback web URL for viewing releases on GitHub. */
    public static final String GITHUB_RELEASES_URL =
            "https://github.com/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases";

    /** Minimum interval for automatic checks (milliseconds). */
    public static final long AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L; // 6 hours

    public static final int CONNECT_TIMEOUT_MS = 15000;
    public static final int READ_TIMEOUT_MS = 20000;
    public static final int DOWNLOAD_CONNECT_TIMEOUT_MS = 15000;
    public static final int DOWNLOAD_READ_TIMEOUT_MS = 30000;

    /** Re-show the same available version notification at most once per day. */
    public static final long NOTIFICATION_REPEAT_MS = 24L * 60L * 60L * 1000L;

    public static boolean isConfigured() {
        return isHttpsUrl(GITHUB_LATEST_RELEASE_API);
    }

    public static boolean isHttpsUrl(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase();
        return u.startsWith("https://") && u.length() > "https://".length();
    }
}
