// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.downloads;

import com.nenostudio.nelyo.extractors.ImageExtractor;
import com.nenostudio.nelyo.models.DownloadJob;
import com.nenostudio.nelyo.models.PlaylistEntry;
import com.nenostudio.nelyo.utils.MediaUrlUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Direct HTTP downloader for full-resolution photos and bundled photo-slideshow audio.
 */
public final class PhotoDownloader {

    public interface Callback {
        void onProgress(float percent, String label, boolean urgent);
        void onLog(String message);
    }

    private PhotoDownloader() { }

    /**
     * Downloads one full-resolution photo over HTTP. The original bytes are
     * kept, so resolution and quality match the source exactly.
     */
    public static void downloadPhoto(DownloadJob job, PlaylistEntry entry,
                                     File outDir, Callback cb) throws Exception {
        String imageUrl = entry.imageUrl == null ? "" : entry.imageUrl.trim();
        if (imageUrl.isEmpty()) throw new IOException("No photo URL was found");

        String extension = entry.format != null && !entry.format.isEmpty()
                ? entry.format : ImageExtractor.extensionFromUrl(imageUrl);
        if (extension.isEmpty()) extension = "jpg";
        String baseName = entry.fileName != null && !entry.fileName.trim().isEmpty()
                ? MediaUrlUtils.stripExtension(entry.fileName)
                : (entry.index > 0 ? String.format(Locale.US, "%03d - ", entry.index) : "")
                + MediaUrlUtils.safeName(entry.title);
        File target = MediaUrlUtils.uniqueImageFile(outDir, baseName, extension);
        File part = new File(outDir, target.getName() + ".part");
        cb.onLog("Photo: " + entry.title);
        HttpURLConnection conn = null;
        boolean completed = false;
        try {
            conn = openImageConnection(imageUrl, entry.referer);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("Photo server returned HTTP " + code
                        + " — the link may have expired; scan the post again");
            }
            long total = conn.getContentLengthLong();
            String contentType = conn.getContentType();
            String typed = ImageExtractor.extensionFromContentType(contentType);
            if (!typed.isEmpty() && !typed.equals(extension)) {
                String stem = MediaUrlUtils.stripExtension(target.getName());
                target = MediaUrlUtils.uniqueImageFile(outDir, stem, typed);
                part = new File(outDir, target.getName() + ".part");
            }
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[16384];
                long done = 0;
                int lastPercent = -1;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (job.cancelRequested || job.pauseRequested) {
                        throw new InterruptedException("Photo download interrupted");
                    }
                    out.write(buffer, 0, read);
                    done += read;
                    if (total > 0) {
                        int percent = (int) Math.min(100, done * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            cb.onProgress(percent, entry.title, percent >= 100);
                        }
                    }
                }
            }
            if (job.cancelRequested || job.pauseRequested) {
                throw new InterruptedException("Photo download interrupted");
            }
            File saved = savePhoto(part, target, imageUrl, contentType, cb);
            completed = true;
            cb.onProgress(100f, entry.title, true);
            cb.onLog("Saved photo: " + saved.getAbsolutePath()
                    + (entry.sizeBytes > 0 ? " · " + entry.sizeLabel() : ""));
        } finally {
            if (conn != null) conn.disconnect();
            if (!completed) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    /**
     * Saves the original sound attached to a photo slideshow directly over HTTP.
     */
    public static void downloadPhotoAudio(DownloadJob job, File outDir,
                                          Callback cb) throws Exception {
        String audioUrl = job.imageAudioUrl == null ? "" : job.imageAudioUrl.trim();
        if (audioUrl.isEmpty()) throw new IOException("No photo audio URL was found");
        String title = job.imageAudioTitle == null
                || job.imageAudioTitle.trim().isEmpty()
                ? "Original sound" : job.imageAudioTitle.trim();
        String extension = job.imageAudioFormat == null ? "" : job.imageAudioFormat.trim();
        if (extension.isEmpty()) extension = MediaUrlUtils.audioExtension("", audioUrl);
        String base = job.playlist ? MediaUrlUtils.safeName(title)
                : MediaUrlUtils.safeName((job.playlistTitle == null ? "" : job.playlistTitle + " - ")
                + title);
        File target = MediaUrlUtils.uniqueImageFile(outDir, base, extension);
        File part = new File(outDir, target.getName() + ".part");
        cb.onLog("Photo audio: " + title);
        HttpURLConnection conn = null;
        boolean completed = false;
        try {
            conn = openImageConnection(audioUrl, "https://www.tiktok.com/");
            conn.setRequestProperty("Accept", "audio/*,*/*;q=0.8");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("Audio server returned HTTP " + code
                        + " — scan the post again");
            }
            long total = conn.getContentLengthLong();
            String contentType = conn.getContentType();
            String lowerType = contentType == null ? ""
                    : contentType.toLowerCase(Locale.ROOT);
            if (lowerType.contains("text/") || lowerType.contains("html")
                    || lowerType.startsWith("image/") || lowerType.startsWith("video/")) {
                throw new IOException("The photo sound link expired — scan the post again");
            }
            String typed = MediaUrlUtils.audioExtension(contentType, audioUrl);
            if (!typed.isEmpty() && !typed.equals(extension)) {
                String stem = MediaUrlUtils.stripExtension(target.getName());
                target = MediaUrlUtils.uniqueImageFile(outDir, stem, typed);
                part = new File(outDir, target.getName() + ".part");
            }
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[16384];
                long done = 0;
                int lastPercent = -1;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (job.cancelRequested || job.pauseRequested) {
                        throw new InterruptedException("Photo audio interrupted");
                    }
                    out.write(buffer, 0, read);
                    done += read;
                    if (total > 0) {
                        int percent = (int) Math.min(100, done * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            cb.onProgress(percent, title, percent >= 100);
                        }
                    }
                }
            }
            if (job.cancelRequested || job.pauseRequested) {
                throw new InterruptedException("Photo audio interrupted");
            }
            if (!part.renameTo(target)) {
                try (FileInputStream in = new FileInputStream(part);
                     FileOutputStream out = new FileOutputStream(target)) {
                    MediaUrlUtils.copyStream(in, out);
                }
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
            completed = true;
            cb.onProgress(100f, title, true);
            cb.onLog("Saved photo audio: " + target.getAbsolutePath());
        } finally {
            if (conn != null) conn.disconnect();
            if (!completed) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    private static HttpURLConnection openImageConnection(String imageUrl, String referer)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(imageUrl).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
        conn.setRequestProperty("Referer",
                referer == null || referer.isEmpty()
                        ? "https://www.instagram.com/" : referer);
        conn.setRequestProperty("Accept",
                "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
        conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        return conn;
    }

    private static File savePhoto(File part, File target, String imageUrl,
                                  String contentType, Callback cb) throws IOException {
        String extension = ImageExtractor.extensionFromContentType(contentType);
        if (extension.isEmpty()) {
            extension = MediaUrlUtils.imageExtension(imageUrl + " " + contentType);
        }
        String stem = MediaUrlUtils.stripExtension(target.getName());
        File dest = target;
        String current = extensionFromFileName(target.getName());
        if (!extension.isEmpty() && !extension.equals(current)) {
            dest = MediaUrlUtils.uniqueImageFile(target.getParentFile(), stem, extension);
        }
        if (!part.renameTo(dest)) {
            try (FileInputStream in = new FileInputStream(part);
                 FileOutputStream out = new FileOutputStream(dest)) {
                MediaUrlUtils.copyStream(in, out);
            }
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
        cb.onLog("Saved photo without conversion (" + extensionFromFileName(dest.getName()) + ")");
        return dest;
    }

    private static String extensionFromFileName(String name) {
        if (name == null) return "jpg";
        int dot = name.lastIndexOf('.');
        return dot >= 0 && dot < name.length() - 1
                ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "jpg";
    }
}
