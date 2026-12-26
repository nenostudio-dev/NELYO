// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.extractors;

import com.nenostudio.nelyo.utils.MediaUrlUtils;

import java.util.Locale;

/**
 * Turns raw yt-dlp scan errors into clear, actionable guidance for the user.
 */
public final class ScanErrorFormatter {

    private ScanErrorFormatter() { }

    /**
     * yt-dlp's presence check fails with a very technical message for image-only
     * Instagram posts. Turn the common failures into guidance a normal user can
     * act on, while the raw error stays in the log for troubleshooting.
     */
    public static String friendly(String url, String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        boolean instagram = "Instagram".equals(MediaUrlUtils.detectPlatform(url));

        if (isNoVideoError(raw)) {
            if (instagram) {
                return "This Instagram post has no downloadable video or photo. "
                        + "It may be private, age-restricted, or the link may be wrong.";
            }
            return "No downloadable video was found at this link. The page may contain "
                    + "only images or other non-video media.";
        }

        if (instagram && isInstagramAuthError(raw)) {
            return "Instagram needs cookies for this post. Add a cookie profile in "
                    + "Settings → Cookie profiles, then scan again.";
        }

        if (isAuthOrAgeError(raw)) {
            return "This site wants you to sign in or confirm your age. Open "
                    + "Settings → Cookie profiles, import cookies from a browser that is "
                    + "logged in to the site, then scan again.";
        }

        if (lower.contains("no impersonate target is available")
                || lower.contains("attempting impersonation")) {
            return "This site requires browser TLS impersonation (curl_cffi), which is not "
                    + "included in the Android yt-dlp runtime yet. Try importing fresh browser "
                    + "cookies in Settings → Cookie profiles.";
        }
        if (lower.contains("http error 403") || lower.contains("403: forbidden")) {
            return "Access was denied by the site (HTTP 403 Forbidden). Try importing fresh "
                    + "browser cookies in Settings → Cookie profiles, or tap Update yt-dlp in Settings.";
        }
        if (lower.contains("unsupported url")) {
            return "This link is not supported by yt-dlp yet. Tap Update yt-dlp in "
                    + "Settings, or add a cookie profile if the page is login-gated.";
        }
        if (lower.contains("http error 429") || lower.contains("too many requests")) {
            return "The site is rate-limiting requests. Wait a few minutes, then try again.";
        }
        return raw;
    }

    public static boolean isNoVideoError(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return lower.contains("no video formats found")
                || lower.contains("there is no video in this post")
                || lower.contains("no video in this post")
                || lower.contains("no video formats");
    }

    public static boolean isUnsupportedUrlError(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return lower.contains("unsupported url");
    }

    /**
     * Login walls and age gates look different on every site, but yt-dlp's
     * messages share a few phrases. Detecting them lets any site — not just
     * Instagram — point the user at cookie profiles instead of a raw traceback.
     */
    public static boolean isAuthOrAgeError(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return lower.contains("sign in to confirm your age")
                || lower.contains("confirm your age")
                || lower.contains("age-restricted")
                || lower.contains("age restricted")
                || lower.contains("inappropriate for some users")
                || lower.contains("login required")
                || lower.contains("log in to confirm")
                || lower.contains("requires authentication")
                || lower.contains("authentication required")
                || lower.contains("this video is private")
                || lower.contains("private video")
                || lower.contains("members-only")
                || lower.contains("join this channel");
    }

    public static boolean isInstagramAuthError(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return lower.contains("login")
                || lower.contains("log in")
                || lower.contains("rate-limit")
                || lower.contains("rate limit")
                || lower.contains("empty media response")
                || lower.contains("restricted")
                || lower.contains("private")
                || lower.contains("cookies")
                || lower.contains("follow");
    }
}
