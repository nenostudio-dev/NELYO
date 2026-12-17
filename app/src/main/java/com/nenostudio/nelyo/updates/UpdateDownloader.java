// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

/** Downloads the update APK to app cache with progress and cancellation. */
public final class UpdateDownloader {
    private static final String TAG = "NelyoUpdate";

    public interface Callback {
        void onProgress(int percent, long downloaded, long total);
        void onSuccess(File apkFile);
        void onError(String message);
    }

    private volatile boolean cancelled = false;
    private volatile HttpURLConnection activeConn;

    public void cancel() {
        cancelled = true;
        HttpURLConnection c = activeConn;
        if (c != null) {
            try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }

    public void download(Context context, UpdateInfo info, Callback cb) {
        if (info == null || !info.isValid()) {
            cb.onError("Update information is invalid.");
            return;
        }
        if (!UpdateChecker.isNetworkAvailable(context)) {
            cb.onError("No internet connection.");
            return;
        }
        File dir = new File(context.getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) {
            cb.onError("Could not create update folder.");
            return;
        }
        // Clean old/incomplete APKs.
        cleanupOld(dir, null);

        String safeVersion = (info.versionName == null || info.versionName.isEmpty())
                ? String.valueOf(info.versionCode)
                : info.versionName.replaceAll("[^A-Za-z0-9._-]+", "_");
        String name = "nelyo-" + safeVersion + ".apk";
        File out = new File(dir, name);
        File part = new File(dir, name + ".part");
        if (out.exists() && out.length() > 1024) {
            // Already downloaded; verify before reusing.
            String err = verifyDownloaded(out, info);
            if (err == null) {
                cb.onProgress(100, out.length(), out.length());
                cb.onSuccess(out);
                return;
            } else {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
            }
        }

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(info.downloadUrl).openConnection();
            activeConn = conn;
            conn.setConnectTimeout(UpdateConfig.DOWNLOAD_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(UpdateConfig.DOWNLOAD_READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "NELYO-Update/" + info.versionName);
            long existing = part.exists() ? part.length() : 0L;
            if (existing > 0) {
                conn.setRequestProperty("Range", "bytes=" + existing + "-");
            }
            int code = conn.getResponseCode();
            boolean append = false;
            long total = -1;
            if (code == HttpURLConnection.HTTP_PARTIAL && existing > 0) {
                append = true;
                total = parseTotalLength(conn.getHeaderField("Content-Range"), existing);
            } else if (code == HttpURLConnection.HTTP_OK) {
                existing = 0;
                total = conn.getContentLengthLong();
            } else {
                cb.onError("Download failed (HTTP " + code + ").");
                return;
            }

            if (cancelled) { cb.onError("Download cancelled."); return; }

            long downloaded = existing;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(part, append)) {
                byte[] buf = new byte[8192];
                int n;
                long lastEmit = 0;
                while ((n = in.read(buf)) >= 0) {
                    if (cancelled) {
                        cb.onError("Download cancelled.");
                        return;
                    }
                    fos.write(buf, 0, n);
                    downloaded += n;
                    long now = System.currentTimeMillis();
                    if (now - lastEmit > 350 || n == -1) {
                        lastEmit = now;
                        int percent = total > 0 ? (int) Math.min(100, (downloaded * 100) / total) : -1;
                        cb.onProgress(percent, downloaded, total);
                    }
                }
                fos.flush();
            }

            if (cancelled) { cb.onError("Download cancelled."); return; }
            if (total > 0 && downloaded < total) {
                cb.onError("Download incomplete. Please try again.");
                return;
            }
            if (!part.renameTo(out)) {
                // fallback copy
                copyFile(part, out);
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
            String verifyError = verifyDownloaded(out, info);
            if (verifyError != null) {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
                cb.onError(verifyError);
                return;
            }
            cb.onProgress(100, out.length(), out.length() > 0 ? out.length() : total);
            cb.onSuccess(out);
        } catch (Exception e) {
            if (cancelled) {
                cb.onError("Download cancelled.");
            } else {
                Log.w(TAG, "Download failed", e);
                cb.onError(friendlyError(e));
            }
        } finally {
            activeConn = null;
            if (conn != null) conn.disconnect();
            if (cancelled && part.exists()) {
                // keep partial file for resume? cancelled means user asked to stop; remove partial.
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    static String verifyDownloaded(File file, UpdateInfo info) {
        if (file == null || !file.exists() || file.length() < 1024) return "Downloaded file is invalid.";
        // Basic APK magic / zip header check.
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] hdr = new byte[4];
            if (in.read(hdr) != 4) return "Downloaded file is invalid.";
            if (!(hdr[0] == 0x50 && hdr[1] == 0x4B && hdr[2] == 0x03 && hdr[3] == 0x04)) {
                return "Downloaded file is not a valid APK.";
            }
        } catch (Exception e) {
            return "Downloaded file could not be verified.";
        }
        if (info != null && info.sha256 != null && !info.sha256.isEmpty()) {
            String actual = sha256(file);
            if (actual == null) return "Could not verify APK integrity.";
            if (!actual.equalsIgnoreCase(info.sha256)) {
                return "APK integrity check failed.";
            }
        }
        return null;
    }

    static String sha256(File file) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static long parseTotalLength(String contentRange, long existing) {
        // bytes start-end/total
        if (contentRange == null) return -1;
        int slash = contentRange.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < contentRange.length()) {
            try { return Long.parseLong(contentRange.substring(slash + 1).trim()); } catch (Exception ignored) {}
        }
        return -1;
    }

    private static void cleanupOld(File dir, File keep) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (keep != null && keep.getAbsolutePath().equals(f.getAbsolutePath())) continue;
            // remove stale .part files older than 7 days and old apks not matching keep
            if (f.isFile()) {
                if (f.getName().endsWith(".part")) {
                    if (System.currentTimeMillis() - f.lastModified() > 7L * 24L * 3600L * 1000L) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                } else if (f.getName().endsWith(".apk") && keep == null) {
                    // keep most recent only
                }
            }
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new java.io.FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n; while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        }
    }

    private static String friendlyError(Exception e) {
        String m = e.getMessage();
        if (m == null) return "Download failed.";
        String l = m.toLowerCase();
        if (l.contains("unable to resolve host") || l.contains("unknownhost")) return "No internet connection.";
        if (l.contains("timeout")) return "Download timed out.";
        if (l.contains("space") || l.contains("enospc")) return "Not enough storage space.";
        return "Download failed.";
    }
}
