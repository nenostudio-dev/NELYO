// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.cookies;

import android.content.Context;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/**
 * Resolves and normalizes the active Netscape cookies.txt file for yt-dlp.
 * Thread-safe so concurrent link scans and downloads can call {@link #prepare}
 * without racing on file writes.
 */
public final class CookieNormalizer {

    public interface Logger {
        void log(String message);
    }

    private String lastPath = null;
    private long lastStamp = -1;

    /**
     * Returns the path to pass to yt-dlp's {@code --cookies}, preferring the
     * active Settings cookie profile over a manually entered path.
     */
    public synchronized String prepare(Context context, String manualPath, Logger logger) {
        File profile = CookieStore.activeFile(context);
        if (profile != null && profile.isFile()) {
            return profile.getAbsolutePath();
        }
        String path = manualPath == null ? "" : manualPath.trim();
        if (path.isEmpty()) return null;
        File file = new File(path);
        if (!file.isFile()) return null;

        long stamp = file.length() * 31L + file.lastModified();
        if (path.equals(lastPath) && stamp == lastStamp) {
            return path;
        }
        try {
            int[] stats = normalizeFile(file);
            lastPath = path;
            lastStamp = stamp;
            if (logger != null) {
                if (stats[2] > 0) {
                    logger.log("Cookies: skipped " + stats[2] + " malformed line(s)");
                }
                if (stats[1] > 0) {
                    logger.log("Cookies: fixed " + stats[1] + " domain flag(s)");
                }
                if (stats[0] == 0) {
                    logger.log("WARNING: no usable cookies in " + file.getName()
                            + " — export a fresh Netscape cookies.txt");
                }
            }
        } catch (Exception e) {
            if (logger != null) {
                logger.log("Cookies: could not normalize file (" + e.getMessage() + ")");
            }
        }
        return path;
    }

    /**
     * Rewrites a Netscape cookies file into a form CPython accepts.
     *
     * @return {cookies kept, lines fixed, lines skipped}
     */
    public static int[] normalizeFile(File file) throws IOException {
        CookieStore.NormalizeResult result =
                CookieStore.normalize(CookieStore.readText(file));
        if (result.cookies == 0) {
            return new int[]{0, result.fixed, result.skipped};
        }
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8))) {
            writer.write(result.content);
        }
        return new int[]{result.cookies, result.fixed, result.skipped};
    }
}
