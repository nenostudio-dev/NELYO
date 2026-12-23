// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.downloads;

import android.content.Context;

import com.nenostudio.nelyo.models.DownloadJob;
import com.nenostudio.nelyo.models.PlaylistEntry;
import com.nenostudio.nelyo.models.QualityOptions;
import com.nenostudio.nelyo.utils.MediaUrlUtils;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

/**
 * Builds yt-dlp requests and manages persistent partial/cache/archive directories.
 */
public final class YtdlpRequestBuilder {

    public interface Logger {
        void log(String message);
    }

    private YtdlpRequestBuilder() { }

    /**
     * Persistent cache directory so yt-dlp reuses downloaded YouTube JS players
     * and solved JS challenges across scans and downloads.
     */
    public static void applyCacheDir(Context context, YoutubeDLRequest req) {
        File dir = new File(context.getCacheDir(), "ytdlp-cache");
        if (MediaUrlUtils.isWritableDir(dir)) {
            req.addOption("--cache-dir", dir.getAbsolutePath());
        }
    }

    /**
     * Fast persistent internal temp directory isolated per job. Lives under
     * {@link Context#getFilesDir()} so Android never purges partial
     * {@code .part}/{@code .aria2} files while the app is closed.
     */
    public static File partialDir(Context context, String recordId) {
        String key = (recordId == null || recordId.isEmpty()) ? "default" : recordId;
        File dir = new File(new File(context.getFilesDir(), "ytdlp-partial"), key);
        return MediaUrlUtils.isWritableDir(dir) ? dir : null;
    }

    /** Deletes a finished or cancelled job's partial directory in the background. */
    public static void cleanupPartialDir(Context context, String recordId, Executor executor) {
        if (recordId == null || recordId.isEmpty()) return;
        final File dir = new File(new File(context.getFilesDir(), "ytdlp-partial"), recordId);
        executor.execute(() -> MediaUrlUtils.deleteRecursively(dir));
    }

    /**
     * yt-dlp's download archive must live in app storage (not shared storage)
     * so scoped-storage devices do not abort playlists on hidden dot-files.
     */
    public static File archiveFile(Context context, File outDir) {
        File dir = new File(context.getFilesDir(), "ytdlp-archives");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        String key = String.format(Locale.US, "%08x-%08x",
                outDir.getAbsolutePath().hashCode(),
                outDir.getName().hashCode());
        return new File(dir, key + ".txt");
    }

    public static void commonOptions(Context context, YoutubeDLRequest req,
                                     boolean useAria, boolean playlist,
                                     String cookieArg) {
        applyCacheDir(context, req);
        req.addOption("--continue");
        req.addOption("--no-mtime");
        req.addOption("--concurrent-fragments", 8);
        req.addOption("--buffer-size", "64K");
        if (!playlist) req.addOption("--no-playlist");
        if (cookieArg != null) {
            req.addOption("--cookies", cookieArg);
        }
        if (useAria) {
            req.addOption("--downloader", "libaria2c.so");
            req.addOption("--downloader-args",
                    "aria2c:-c --continue=true --always-resume=true"
                            + " --auto-save-interval=1 --allow-piece-length-change=true"
                            + " -x 16 -s 16 -k 1M --min-split-size=1M"
                            + " --file-allocation=none"
                            + " --optimize-concurrent-downloads=true"
                            + " --disk-cache=4M");
        } else {
            req.addOption("--http-chunk-size", "10M");
        }
    }

    public static void applyCustomArgs(YoutubeDLRequest req, String raw, Logger logger) {
        List<String> args = MediaUrlUtils.splitArgs(raw);
        if (args.isEmpty()) return;
        for (String arg : args) req.addOption(arg);
        if (logger != null) {
            logger.log("Custom arguments: " + String.join(" ", args));
        }
    }

    public static String outputPattern(DownloadJob job, PlaylistEntry entry, String lang) {
        String base = job.playlist
                ? String.format(Locale.US, "%03d - ", Math.max(1, entry.index)) + "%(title).80s"
                : "%(title).80s";
        if (lang != null && !lang.isEmpty()) {
            String safe = lang.replaceAll("[^\\p{L}\\p{N}_-]", "_");
            base += " [" + safe + "]";
        }
        return base + ".%(ext)s";
    }

    /**
     * Configures {@code -P home:}, {@code -P temp:}, and relative {@code -o}
     * so yt-dlp downloads, merges, and post-processes on native internal storage
     * before moving the final output file to {@code outDir}.
     */
    public static void configureOutputPaths(Context context, YoutubeDLRequest req,
                                            File outDir, String outputName,
                                            String recordId) {
        File tempDir = partialDir(context, recordId);
        if (tempDir != null && !tempDir.equals(outDir)) {
            req.addOption("-P", "home:" + outDir.getAbsolutePath());
            req.addOption("-P", "temp:" + tempDir.getAbsolutePath());
            req.addOption("-o", outputName);
        } else {
            req.addOption("-o", new File(outDir, outputName).getAbsolutePath());
        }
    }

    public static YoutubeDLRequest buildVideoRequest(Context context, DownloadJob job,
                                                     PlaylistEntry entry, String fmt,
                                                     String container, File outDir,
                                                     String cookieArg, Logger logger) {
        YoutubeDLRequest req = new YoutubeDLRequest(entry.url);
        commonOptions(context, req, job.useAria, false, cookieArg);
        if (entry.playlistItem > 0) {
            req.addOption("--playlist-items", String.valueOf(entry.playlistItem));
        }
        req.addOption("--progress");
        req.addOption("--newline");
        req.addOption("--merge-output-format", container);
        String formatSort = QualityOptions.formatSortForContainer(container);
        if (formatSort != null) {
            req.addOption("-S", formatSort);
        }
        req.addOption("--postprocessor-args",
                "Merger+ffmpeg_o:-threads 0 -max_muxing_queue_size 4096");
        req.addOption("--write-info-json");
        req.addOption("-f", fmt);
        if (job.embedMeta) req.addOption("--embed-metadata");
        if (job.embedThumb) req.addOption("--embed-thumbnail");
        if (job.subs != null) {
            req.addOption("--write-subs");
            req.addOption("--write-auto-subs");
            req.addOption("--sub-langs", job.subs);
            req.addOption("--convert-subs", "srt");
            if (job.embedSubs) req.addOption("--embed-subs");
        }
        configureOutputPaths(context, req, outDir, outputPattern(job, entry, null), job.recordId);
        if (job.playlist) {
            req.addOption("--download-archive", archiveFile(context, outDir).getAbsolutePath());
        }
        applyCustomArgs(req, job.customArgs, logger);
        return req;
    }

    public static YoutubeDLRequest buildAudioRequest(Context context, DownloadJob job,
                                                     PlaylistEntry entry, String fid,
                                                     String quality, File outDir,
                                                     String lang, String cookieArg,
                                                     Logger logger) {
        YoutubeDLRequest req = new YoutubeDLRequest(entry.url);
        commonOptions(context, req, job.useAria, false, cookieArg);
        if (entry.playlistItem > 0) {
            req.addOption("--playlist-items", String.valueOf(entry.playlistItem));
        }
        req.addOption("--progress");
        req.addOption("--newline");
        req.addOption("-f", fid);
        req.addOption("-x");
        req.addOption("--audio-format", "mp3");
        req.addOption("--audio-quality", quality);
        req.addOption("--write-info-json");
        if (job.embedMeta) req.addOption("--embed-metadata");
        if (job.embedThumb) req.addOption("--embed-thumbnail");
        configureOutputPaths(context, req, outDir, outputPattern(job, entry, lang), job.recordId);
        if (job.playlist) {
            req.addOption("--download-archive", archiveFile(context, outDir).getAbsolutePath());
        }
        applyCustomArgs(req, job.customArgs, logger);
        return req;
    }
}
