// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.utils;
import com.nenostudio.nelyo.managers.SetupManager;

import android.content.Context;
import android.util.Log;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_common.SharedPrefsHelper;

import java.io.File;

/**
 * Initializes youtubedl-android using the runtimes downloaded by SetupManager.
 *
 * The big python/ffmpeg zip assets are *not* bundled in this APK, so the
 * library's own init() would try to read missing native libs. We pre-create the
 * extracted package directories and tell the library (via its version prefs)
 * that the "zip" version is 0 — the same length a missing lib reports — so it
 * skips extraction and just wires up paths.
 */
public final class LibraryLoader {
    private static final String TAG = "LibLoader";

    private LibraryLoader() {}

    public static synchronized void init(Context app) throws Exception {
        File baseDir = new File(app.getNoBackupFilesDir(), YoutubeDL.baseName);
        File pythonDir = new File(new File(baseDir, "packages"), "python");
        File ffmpegDir = new File(new File(baseDir, "packages"), "ffmpeg");
        File ytdlpBin = new File(new File(baseDir, YoutubeDL.ytdlpDirName), YoutubeDL.ytdlpBin);

        if (!ytdlpBin.isFile()) throw new IllegalStateException("yt-dlp is not installed");
        if (!new File(pythonDir, "usr").isDirectory()) throw new IllegalStateException("Python runtime is not installed");
        if (!new File(ffmpegDir, "usr").isDirectory()) throw new IllegalStateException("FFmpeg is not installed");

        // A missing libpython.zip.so / libffmpeg.zip.so has length "0".
        SharedPrefsHelper.update(app, "pythonLibVersion", "0");
        SharedPrefsHelper.update(app, "ffmpegLibVersion", "0");

        ensureExecutable(ytdlpBin);

        YoutubeDL.getInstance().init(app);
        FFmpeg.getInstance().init(app);

        if (SetupManager.aria2cReady(app)) {
            try {
                // Reflection keeps the optional dependency out of hard links.
                Class<?> cls = Class.forName("com.yausername.aria2c.Aria2c");
                Object instance = cls.getMethod("getInstance").invoke(null);
                cls.getMethod("init", Context.class).invoke(instance, app);
            } catch (Throwable t) {
                Log.w(TAG, "aria2c init skipped", t);
            }
        }
    }

    private static void ensureExecutable(File f) {
        if (f.exists() && !f.canExecute()) {
            //noinspection ResultOfMethodCallIgnored
            f.setExecutable(true, false);
        }
    }
}
