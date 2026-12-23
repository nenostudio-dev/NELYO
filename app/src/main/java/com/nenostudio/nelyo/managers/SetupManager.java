// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.managers;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import com.yausername.youtubedl_common.SharedPrefsHelper;
import com.yausername.youtubedl_common.utils.ZipUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Downloads the heavy yt-dlp/python/ffmpeg payloads on first run instead of
 * bundling them in the APK.
 *
 * <p>Payloads come from the official Maven Central AARs plus the GitHub yt-dlp
 * release, with alternate mirrors and resumable downloads.
 *
 * <p>Downloads are resumable (HTTP Range when the server supports it), retried
 * with backoff, and installed into a staging directory. The old engine is only
 * replaced after the new one has been fully verified, so a dropped connection
 * can never leave the app without a working runtime.
 */
public final class SetupManager {
    private static final String TAG = "SetupManager";
    private static final String PREF = "setup";
    private static final String KEY_DONE = "deps_v1_done";
    private static final String VER = "0.18.1";

    // Literal copies of the youtubedl-android constants. Reading ENGINE_DIR
    // during startup initializes that library before setup has repaired it; a
    // failed native/class initialization would crash app launch. These values
    // are stable in 0.18.1: youtubedl-android / yt-dlp / yt-dlp.
    private static final String ENGINE_DIR = "youtubedl-android";
    private static final String YTDLP_DIR = "yt-dlp";
    private static final String YTDLP_BIN = "yt-dlp";

    /**
     * Official payload locations. Maven Central has several mirrors; trying
     * more than one makes the first-run download much less fragile.
     */
    private static final String[] MAVEN_BASES = {
            "https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android",
            "https://repo.maven.apache.org/maven2/io/github/junkfood02/youtubedl-android"
    };

    private static final String YTDLP_LATEST =
            "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp";
    private static final String YTDLP_API =
            "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest";

    private static final int DOWNLOAD_ATTEMPTS = 5;
    private static final long MIN_YTDLP_BYTES = 500_000L;
    private static final long REQUIRED_FREE_MB = 320L;
    /** aria2c's shared-library payload is about 4.3 MB compressed. */
    private static final long ARIA2C_DOWNLOAD_MB = 4L;

    public interface Progress {
        void onProgress(String stage, int percent, String detail);

        /** True when the UI asked to pause; install stops at the next checkpoint. */
        default boolean isPaused() {
            return false;
        }
    }

    /** Cooperative cancellation used for the setup page's Pause button. */
    public static class PauseException extends RuntimeException {
        PauseException() {
            super("Setup paused");
        }
    }

    private static void checkPaused(Progress cb) {
        if (cb != null && cb.isPaused()) throw new PauseException();
    }

    public static class DownloadResult {
        File file;
        String finalUrl;
    }

    private SetupManager() {}

    // ------------------------------------------------------------------
    // Configuration
    // ------------------------------------------------------------------

    public static String abi() {
        String[] abis = Build.SUPPORTED_ABIS;
        for (String a : abis) {
            if ("arm64-v8a".equals(a) || "armeabi-v7a".equals(a) || "x86_64".equals(a) || "x86".equals(a)) return a;
        }
        return abis.length > 0 ? abis[0] : "arm64-v8a";
    }

    public static long requiredFreeMb() {
        return REQUIRED_FREE_MB;
    }

    public static long estimatedBytes() {
        String a = abi();
        // Python ~14 MB + FFmpeg ~34 MB + yt-dlp ~3 MB + aria2c ~4 MB.
        if ("arm64-v8a".equals(a)) return 56_000_000L;
        if ("armeabi-v7a".equals(a)) return 50_000_000L;
        if ("x86_64".equals(a)) return 60_000_000L;
        return 54_000_000L;
    }

    // ------------------------------------------------------------------
    // Readiness
    // ------------------------------------------------------------------

    public static boolean isReady(Context ctx) {
        return requiredFilesPresent(ctx);
    }

    public static boolean requiredFilesPresent(Context ctx) {
        File base = new File(ctx.getNoBackupFilesDir(), ENGINE_DIR);
        return runtimePresent(base);
    }

    /** True once setup has unpacked aria2c's shared libraries. */
    public static boolean aria2cReady(Context ctx) {
        return aria2cPresent(new File(ctx.getNoBackupFilesDir(), ENGINE_DIR));
    }

    private static boolean coreRuntimePresent(File base) {
        // Checking real files (not just a flag) means upgrading from a build
        // that already had the engine extracted does not re-download it.
        File pythonCert = new File(base, "packages/python/usr/etc/tls/cert.pem");
        File pythonLib = new File(base, "packages/python/usr/lib/libpython3.12.so.1.0");
        File ffmpegLib = new File(base, "packages/ffmpeg/usr/lib/libavformat.so");
        File ffmpegCodec = new File(base, "packages/ffmpeg/usr/lib/libavcodec.so");
        File ytdlp = new File(base, YTDLP_DIR + "/" + YTDLP_BIN);
        return pythonCert.isFile() && pythonLib.isFile()
                && ffmpegLib.isFile() && ffmpegCodec.isFile()
                && ytdlp.isFile() && ytdlp.length() > MIN_YTDLP_BYTES;
    }

    private static boolean aria2cPresent(File base) {
        // libaria2c.so (the executable) ships in the APK; these shared
        // libraries are the payload that setup downloads.
        File libDir = new File(base, "packages/aria2c/usr/lib");
        return new File(libDir, "libc++_shared.so").isFile()
                && new File(libDir, "libgnutls.so").isFile()
                && new File(libDir, "libxml2.so.16.0.6").isFile();
    }

    private static boolean runtimePresent(File base) {
        return coreRuntimePresent(base) && aria2cPresent(base);
    }

    public static void markDone(Context ctx, boolean done) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_DONE, done).apply();
    }

    // ------------------------------------------------------------------
    // Install orchestration
    // ------------------------------------------------------------------

    public static void install(Context ctx, Progress cb) throws Exception {
        checkPaused(cb);
        File cache = new File(ctx.getCacheDir(), "setup-dl");
        ensureDir(cache);
        cleanupOldCache(cache);

        // Staging is a sibling of the real engine directory (same filesystem),
        // so the final switch is a cheap rename and the old engine survives any
        // download/extraction failure.
        File staging = new File(ctx.getNoBackupFilesDir(), ENGINE_DIR + ".staging");
        resetStaging(staging);
        restoreBackupIfNeeded(ctx);

        // If the previous engine was restored and is complete, use it instead
        // of downloading everything again. A 1.12 install already has Python,
        // FFmpeg and yt-dlp but not aria2c: add only the missing downloader.
        File currentBase = new File(ctx.getNoBackupFilesDir(), ENGINE_DIR);
        if (coreRuntimePresent(currentBase)) {
            deleteRecursively(staging);
            if (!aria2cPresent(currentBase)) {
                installAria2c(ctx, currentBase, cb);
            }
            markDone(ctx, true);
            cb.onProgress("Ready", 100, aria2cPresent(currentBase)
                    ? "Restored the previous engine"
                    : "aria2c downloader installed");
            return;
        }

        installOfficial(ctx, staging, cb);
        checkPaused(cb);

        cb.onProgress("Verifying installation", 98, "Checking runtime files");
        checkPaused(cb);
        if (!runtimePresent(staging)) {
            throw new IOException("Installation incomplete — a runtime file is missing. Please retry.");
        }

        // Tell the library we've already installed the versions it expects.
        // Version "0" matches a missing zip in nativeLibraryDir (length 0),
        // so the library will not try to re-extract from the APK. Set this
        // before the swap: if the process is killed afterwards, the old
        // (still working) engine keeps being used instead of the library
        // trying to extract a payload that is not in the APK.
        SharedPreferences sp = ctx.getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE);
        sp.edit()
                .putString("pythonLibVersion", "0")
                .putString("ffmpegLibVersion", "0")
                .apply();

        cb.onProgress("Installing", 99, "Swapping in the new engine");
        commit(ctx, staging);

        deleteRecursively(cache);
        markDone(ctx, true);
        cb.onProgress("Ready", 100, "All components installed");
    }

    private static void resetStaging(File staging) throws IOException {
        deleteRecursively(staging);
        ensureDir(staging);
        ensureDir(new File(staging, "packages/python"));
        ensureDir(new File(staging, "packages/ffmpeg"));
        ensureDir(new File(staging, "packages/aria2c"));
        ensureDir(new File(staging, YTDLP_DIR));
    }

    /**
     * If a previous swap was interrupted after moving the old engine aside but
     * before putting the new one in place, put the old engine back so the app
     * can recover instead of forcing a full re-download.
     */
    private static void restoreBackupIfNeeded(Context ctx) {
        File base = new File(ctx.getNoBackupFilesDir(), ENGINE_DIR);
        File backup = new File(ctx.getNoBackupFilesDir(), ENGINE_DIR + ".old");
        if (!base.exists() && backup.isDirectory()) {
            if (backup.renameTo(base)) Log.i(TAG, "restored previous engine from backup");
        }
    }

    private static void commit(Context ctx, File staging) throws IOException {
        File base = new File(ctx.getNoBackupFilesDir(), ENGINE_DIR);
        File backup = new File(ctx.getNoBackupFilesDir(), ENGINE_DIR + ".old");
        deleteRecursively(backup);

        boolean hadOld = base.exists();
        if (hadOld && !base.renameTo(backup)) {
            throw new IOException("Cannot move the old engine out of the way. Close other apps and retry.");
        }
        if (!staging.renameTo(base)) {
            if (hadOld) {
                //noinspection ResultOfMethodCallIgnored
                backup.renameTo(base);
            }
            throw new IOException("Cannot activate the new engine. Free up storage and retry.");
        }
        deleteRecursively(backup);
    }

    // ------------------------------------------------------------------
    // Official Maven Central + GitHub path
    // ------------------------------------------------------------------

    private static void installOfficial(Context ctx, File staging, Progress cb) throws Exception {
        File cache = new File(ctx.getCacheDir(), "setup-dl");
        ensureDir(cache);
        String abi = abi();

        File pyZip = new File(cache, "python-" + abi + "-" + VER + ".zip");
        File ffZip = new File(cache, "ffmpeg-" + abi + "-" + VER + ".zip");
        File ariaZip = new File(cache, "aria2c-" + abi + "-" + VER + ".zip");

        cb.onProgress("Downloading Python runtime", 2, abi + " · ~14 MB");
        downloadAarPayload("library", "jni/" + abi + "/libpython.zip.so", pyZip, cb, 2, 34);
        checkPaused(cb);

        cb.onProgress("Downloading FFmpeg", 35, abi + " · ~34 MB");
        downloadAarPayload("ffmpeg", "jni/" + abi + "/libffmpeg.zip.so", ffZip, cb, 35, 66);
        checkPaused(cb);

        cb.onProgress("Downloading yt-dlp", 67, "~3 MB");
        installYtdlp(ctx, staging, cb, 67, 78);
        checkPaused(cb);

        cb.onProgress("Downloading aria2c", 79, abi + " · ~" + ARIA2C_DOWNLOAD_MB + " MB");
        downloadAarPayload("aria2c", "jni/" + abi + "/libaria2c.zip.so", ariaZip, cb, 79, 89);
        checkPaused(cb);

        cb.onProgress("Extracting Python runtime", 91, "This can take a minute");
        unzip(pyZip, new File(staging, "packages/python"));
        //noinspection ResultOfMethodCallIgnored
        pyZip.delete();
        checkPaused(cb);

        cb.onProgress("Extracting FFmpeg", 93, "Almost there");
        unzip(ffZip, new File(staging, "packages/ffmpeg"));
        //noinspection ResultOfMethodCallIgnored
        ffZip.delete();
        checkPaused(cb);

        cb.onProgress("Extracting aria2c", 95, "Downloader libraries");
        unzip(ariaZip, new File(staging, "packages/aria2c"));
        //noinspection ResultOfMethodCallIgnored
        ariaZip.delete();
        checkPaused(cb);
    }

    /**
     * Adds aria2c to an engine installed by an older version. The Python,
     * FFmpeg and yt-dlp files are left untouched, so upgrading does not
     * re-download ~50 MB just for the downloader.
     */
    private static void installAria2c(Context ctx, File base, Progress cb) throws Exception {
        File cache = new File(ctx.getCacheDir(), "setup-dl");
        ensureDir(cache);
        String abi = abi();
        File ariaZip = new File(cache, "aria2c-" + abi + "-" + VER + ".zip");

        cb.onProgress("Downloading aria2c", 80, abi + " · ~" + ARIA2C_DOWNLOAD_MB + " MB");
        downloadAarPayload("aria2c", "jni/" + abi + "/libaria2c.zip.so",
                ariaZip, cb, 80, 90);
        checkPaused(cb);

        cb.onProgress("Extracting aria2c", 95, "Downloader libraries");
        File tmp = new File(base.getParentFile(), ENGINE_DIR + ".aria2c.tmp");
        deleteRecursively(tmp);
        ensureDir(tmp);
        unzip(ariaZip, tmp);
        checkPaused(cb);

        File dest = new File(base, "packages/aria2c");
        deleteRecursively(dest);
        ensureDir(dest.getParentFile());
        if (!tmp.renameTo(dest)) {
            throw new IOException("Cannot activate the aria2c runtime.");
        }
        //noinspection ResultOfMethodCallIgnored
        ariaZip.delete();
        if (!aria2cPresent(base)) {
            throw new IOException("aria2c installation is incomplete. Please retry.");
        }
    }

    private static void downloadAarPayload(String artifact, String entry, File out,
                                           Progress cb, int pctStart, int pctEnd) throws Exception {
        // A previous attempt may already have downloaded and verified this
        // payload. Keep it, so retrying after a later failure does not throw
        // away completed work.
        if (looksLikeZip(out)) {
            cb.onProgress(null, pctEnd, "Using already downloaded " + artifact);
            return;
        }

        Throwable last = null;
        for (String base : MAVEN_BASES) {
            String url = base + "/" + artifact + "/" + VER + "/" + artifact + "-" + VER + ".aar";
            try {
                downloadAarEntry(url, entry, out, cb, pctStart, pctEnd);
                return;
            } catch (Throwable e) {
                if (e instanceof PauseException) throw e;
                last = e;
                Log.w(TAG, "AAR source failed: " + url, e);
            }
        }
        throw new IOException("Could not download the " + artifact
                + " runtime from any mirror: " + shortMessage(last), last);
    }

    private static boolean looksLikeZip(File f) {
        if (f == null || !f.isFile() || f.length() < 1024) return false;
        try (ZipFile zf = new ZipFile(f)) {
            return zf.size() > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void downloadAarEntry(String aarUrl, String entryName, File out,
                                         Progress cb, int pctStart, int pctEnd) throws Exception {
        File part = new File(out.getPath() + ".part");
        Throwable last = null;

        for (int attempt = 1; attempt <= DOWNLOAD_ATTEMPTS; attempt++) {
            try {
                AarPlan plan;
                try {
                    plan = planAarEntry(aarUrl, entryName);
                } catch (RangeUnsupportedException e) {
                    downloadFullAarAndExtract(aarUrl, entryName, out, cb, pctStart, pctEnd);
                    return;
                }

                downloadEntryData(aarUrl, plan, part, cb, pctStart, pctEnd, entryName);

                if (plan.method == 8) {
                    File inflated = new File(out.getPath() + ".inf");
                    inflateRaw(part, inflated, plan.uncompressedSize);
                    moveReplace(inflated, out);
                } else if (plan.method == 0) {
                    moveReplace(part, out);
                } else {
                    throw new IOException("Unsupported compression method " + plan.method + " for " + entryName);
                }

                if (out.length() != plan.uncompressedSize) {
                    throw new IOException("Size mismatch for " + entryName + ": got " + out.length()
                            + " expected " + plan.uncompressedSize);
                }
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                return;
            } catch (RangeUnsupportedException e) {
                downloadFullAarAndExtract(aarUrl, entryName, out, cb, pctStart, pctEnd);
                return;
            } catch (PauseException e) {
                throw e;
            } catch (Throwable e) {
                last = e;
                if (attempt < DOWNLOAD_ATTEMPTS) {
                    cb.onProgress(null, pctStart, "Network issue — retry " + (attempt + 1)
                            + "/" + DOWNLOAD_ATTEMPTS + "…");
                    sleep(1200L * attempt);
                }
            }
        }
        throw new IOException("Could not download " + entryName + ": " + shortMessage(last), last);
    }

    private static void downloadEntryData(String aarUrl, AarPlan plan, File part,
                                          Progress cb, int pctStart, int pctEnd, String label)
            throws Exception {
        long existing = part.length();
        if (existing > plan.compressedSize) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            existing = 0;
        }
        if (existing == plan.compressedSize) return;

        int attempt = 0;
        while (true) {
            attempt++;
            long start = plan.dataStart + existing;
            long end = plan.dataStart + plan.compressedSize - 1;
            HttpURLConnection conn = openFollowingRedirects(aarUrl, start, end);
            try {
                int code = conn.getResponseCode();
                if (code == 200) {
                    throw new RangeUnsupportedException("Server ignored the Range request");
                }
                if (code == 416) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    existing = 0;
                    if (attempt > 2) throw new IOException("Server rejected resume for " + label);
                    continue;
                }
                if (code != 206) throw new IOException("HTTP " + code + " for " + label);

                long expected = plan.compressedSize - existing;
                long read = 0;
                long lastReport = 0;
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream fos = new FileOutputStream(part, existing > 0)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        read += n;
                        if (read - lastReport >= 1048576) {
                            lastReport = read;
                            reportProgress(cb, pctStart, pctEnd, existing + read, plan.compressedSize, label);
                        }
                    }
                }
                if (read != expected) {
                    throw new IOException("Truncated download for " + label + " (" + read
                            + " of " + expected + " bytes)");
                }
                return;
            } finally {
                conn.disconnect();
            }
        }
    }

    private static AarPlan planAarEntry(String aarUrl, String entryName) throws Exception {
        long size = remoteSize(aarUrl);
        Map<String, CentralEntry> dir = readCentralDirectory(aarUrl, size);
        CentralEntry ce = dir.get(entryName);
        if (ce == null) throw new IOException("Entry not found in AAR: " + entryName);

        byte[] lfh = httpRange(aarUrl, ce.localHeaderOffset, ce.localHeaderOffset + 29);
        if (lfh.length < 30) throw new IOException("Short local header");
        ByteBuffer lb = ByteBuffer.wrap(lfh).order(ByteOrder.LITTLE_ENDIAN);
        if (lb.getInt(0) != 0x04034b50) throw new IOException("Bad local header signature");
        int n = lb.getShort(26) & 0xffff;
        int m = lb.getShort(28) & 0xffff;
        long dataStart = ce.localHeaderOffset + 30L + n + m;

        AarPlan p = new AarPlan();
        p.dataStart = dataStart;
        p.compressedSize = ce.compressedSize;
        p.uncompressedSize = ce.uncompressedSize;
        p.method = ce.method;
        return p;
    }

    private static void downloadFullAarAndExtract(String aarUrl, String entryName, File out,
                                                  Progress cb, int pctStart, int pctEnd)
            throws Exception {
        File cache = new File(out.getParentFile(), "full-aar");
        ensureDir(cache);
        String name = new File(new URL(aarUrl).getPath()).getName();
        File aar = new File(cache, name);
        cb.onProgress("Slow server — downloading full archive", pctStart,
                "This mirror does not support partial downloads");
        downloadFile(aarUrl, aar, cb, pctStart, pctEnd, "full AAR");
        try (ZipFile zf = new ZipFile(aar)) {
            ZipEntry e = zf.getEntry(entryName);
            if (e == null || e.isDirectory()) throw new IOException("Entry not found in full AAR: " + entryName);
            File part = new File(out.getPath() + ".part");
            try (InputStream in = new BufferedInputStream(zf.getInputStream(e));
                 OutputStream os = new BufferedOutputStream(new FileOutputStream(part))) {
                copy(in, os);
            }
            if (e.getSize() >= 0 && part.length() != e.getSize()) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw new IOException("Extracted entry has the wrong size: " + entryName);
            }
            moveReplace(part, out);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            aar.delete();
        }
    }

    // ------------------------------------------------------------------
    // yt-dlp
    // ------------------------------------------------------------------

    private static void installYtdlp(Context ctx, File staging, Progress cb,
                                     int pctStart, int pctEnd) throws Exception {
        File dest = new File(staging, YTDLP_DIR + "/" + YTDLP_BIN);
        if (validYtdlp(dest)) {
            makeExecutable(dest);
            return;
        }
        ensureDir(dest.getParentFile());

        File existing = new File(new File(ctx.getNoBackupFilesDir(), ENGINE_DIR),
                YTDLP_DIR + "/" + YTDLP_BIN);
        List<String> sources = new ArrayList<>();
        sources.add(YTDLP_LATEST);

        YtdlpAsset asset = fetchLatestYtdlpAsset();
        if (asset != null && asset.url != null && !asset.url.isEmpty()
                && !sources.contains(asset.url)) {
            sources.add(asset.url);
        }

        Throwable last = null;
        for (String source : sources) {
            deleteFile(dest);
            deleteFile(new File(dest.getPath() + ".part"));
            try {
                DownloadResult r = downloadFile(source, dest, cb, pctStart, pctEnd, "yt-dlp");
                if (!validYtdlp(dest)) {
                    deleteFile(dest);
                    throw new IOException("Downloaded file is not a valid yt-dlp executable.");
                }
                makeExecutable(dest);
                String tag = tagFromUrl(r.finalUrl);
                if (tag == null && asset != null) tag = asset.tag;
                if (tag == null) tag = "unknown";
                saveYtdlpVersion(ctx, tag);
                return;
            } catch (Throwable e) {
                if (e instanceof PauseException) throw e;
                last = e;
                Log.w(TAG, "yt-dlp source failed: " + source, e);
            }
        }

        // Keep a working yt-dlp from the previous installation rather than
        // failing the whole setup because GitHub is temporarily unreachable.
        if (validYtdlp(existing)) {
            cb.onProgress("Using existing yt-dlp", pctEnd, "Keeping the installed copy");
            copyFile(existing, dest);
            makeExecutable(dest);
            return;
        }

        throw new IOException("Could not download yt-dlp: " + shortMessage(last), last);
    }

    private static void saveYtdlpVersion(Context ctx, String tag) {
        SharedPrefsHelper.update(ctx, "dlpVersion", tag);
        SharedPrefsHelper.update(ctx, "dlpVersionName", "yt-dlp " + tag);
    }

    private static String tagFromUrl(String url) {
        if (url == null) return null;
        Matcher m = Pattern.compile("/releases/download/([^/]+)/").matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private static boolean validYtdlp(File f) {
        if (!f.isFile() || f.length() <= MIN_YTDLP_BYTES) return false;
        try (InputStream in = new FileInputStream(f)) {
            byte[] head = new byte[8192];
            int n = in.read(head);
            if (n <= 0) return false;
            String s = new String(head, 0, n, StandardCharsets.ISO_8859_1);
            return s.startsWith("#!") || s.contains("PK\u0003\u0004");
        } catch (IOException e) {
            return false;
        }
    }

    public static class YtdlpAsset {
        final String url;
        final String tag;
        YtdlpAsset(String url, String tag) { this.url = url; this.tag = tag; }
    }

    private static YtdlpAsset fetchLatestYtdlpAsset() {
        HttpURLConnection conn = null;
        try {
            conn = open(YTDLP_API);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            int code = conn.getResponseCode();
            if (code != 200) return null;
            String body = readText(conn.getInputStream(), 1_000_000);
            JSONObject o = new JSONObject(body);
            String tag = o.optString("tag_name", null);
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a != null && "yt-dlp".equals(a.optString("name"))) {
                        return new YtdlpAsset(a.optString("browser_download_url", null), tag);
                    }
                }
            }
            return new YtdlpAsset(null, tag);
        } catch (Throwable t) {
            Log.w(TAG, "GitHub API lookup failed: " + t.getMessage());
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ------------------------------------------------------------------
    // Resumable file download
    // ------------------------------------------------------------------

    private static DownloadResult downloadFile(String url, File dest, Progress cb,
                                               int pctStart, int pctEnd, String label)
            throws Exception {
        File part = new File(dest.getPath() + ".part");
        ensureDir(dest.getParentFile());
        Throwable last = null;

        for (int attempt = 1; attempt <= DOWNLOAD_ATTEMPTS; attempt++) {
            try {
                DownloadResult r = downloadOnce(url, part, cb, pctStart, pctEnd, label);
                deleteFile(dest);
                if (!part.renameTo(dest)) {
                    copyFile(part, dest);
                    deleteFile(part);
                }
                r.file = dest;
                return r;
            } catch (Throwable e) {
                if (e instanceof PauseException) throw e;
                last = e;
                if (attempt < DOWNLOAD_ATTEMPTS) {
                    cb.onProgress(null, pctStart, "Download interrupted — retrying "
                            + (attempt + 1) + "/" + DOWNLOAD_ATTEMPTS + "…");
                    sleep(1500L * attempt);
                }
            }
        }
        throw new IOException(label + " failed: " + shortMessage(last), last);
    }

    private static DownloadResult downloadOnce(String url, File part, Progress cb,
                                               int pctStart, int pctEnd, String label)
            throws Exception {
        long existing = part.length();
        if (existing < 0) existing = 0;

        HttpURLConnection conn = openFollowingRedirects(url, existing > 0 ? existing : -1, -1);
        try {
            int code = conn.getResponseCode();
            long total;
            if (code == 200) {
                if (existing > 0) {
                    // The server ignored our Range header. It is safe to
                    // restart because this is a plain whole-file download.
                    truncate(part);
                    existing = 0;
                }
                total = conn.getContentLengthLong();
            } else if (code == 206) {
                total = totalFromContentRange(conn.getHeaderField("Content-Range"));
                if (total <= 0) {
                    long len = conn.getContentLengthLong();
                    total = len > 0 ? existing + len : -1;
                }
            } else if (code == 416) {
                // The .part file is probably already complete (or the server
                // cannot resume). Let the next attempt start from zero.
                truncate(part);
                throw new IOException("Server rejected resume; restarting download");
            } else {
                throw new IOException("HTTP " + code + " downloading " + label);
            }

            long read = 0;
            long lastReport = 0;
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream fos = new FileOutputStream(part, existing > 0)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    read += n;
                    if (read - lastReport >= 1048576) {
                        lastReport = read;
                        long done = existing + read;
                        if (total > 0) {
                            int pct = pctStart + (int) ((pctEnd - pctStart)
                                    * (done / (double) total));
                            cb.onProgress(null, Math.min(pctEnd, pct), String.format(Locale.US,
                                    "%.1f / %.1f MB", done / 1048576.0, total / 1048576.0));
                        } else {
                            cb.onProgress(null, pctStart, String.format(Locale.US,
                                    "%.1f MB downloaded", done / 1048576.0));
                        }
                    }
                }
            }

            long written = part.length();
            if (total > 0 && written != total) {
                throw new IOException("Truncated " + label + ": " + written + " of " + total + " bytes");
            }
            if (written <= 0) throw new IOException("Empty download for " + label);

            DownloadResult r = new DownloadResult();
            r.finalUrl = conn.getURL().toString();
            return r;
        } finally {
            conn.disconnect();
        }
    }

    // ------------------------------------------------------------------
    // HTTP helpers
    // ------------------------------------------------------------------

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(60000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "NELYO/1.26.12(4) (Android)");
        c.setRequestProperty("Accept-Encoding", "identity");
        return c;
    }

    /**
     * Manual redirect handling keeps Range headers intact across GitHub's
     * release-asset redirects (HttpURLConnection drops custom headers when it
     * follows a redirect by itself).
     */
    private static HttpURLConnection openFollowingRedirects(String url, long rangeStart, long rangeEnd)
            throws IOException {
        String current = url;
        for (int hop = 0; hop < 10; hop++) {
            HttpURLConnection c = open(current);
            c.setInstanceFollowRedirects(false);
            if (rangeStart >= 0) {
                String range = "bytes=" + rangeStart + "-" + (rangeEnd >= 0 ? rangeEnd : "");
                c.setRequestProperty("Range", range);
            }
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null) throw new IOException("Redirect without Location");
                current = new URL(new URL(current), location).toString();
                continue;
            }
            return c;
        }
        throw new IOException("Too many redirects");
    }

    private static long remoteSize(String url) throws IOException {
        HttpURLConnection head = null;
        try {
            head = open(url);
            head.setRequestMethod("HEAD");
            int code = head.getResponseCode();
            long len = head.getContentLengthLong();
            if (code == 200 && len > 0) return len;
        } catch (IOException ignored) {
            // Fall through to a range probe.
        } finally {
            if (head != null) head.disconnect();
        }

        HttpURLConnection probe = openFollowingRedirects(url, 0, 0);
        try {
            int code = probe.getResponseCode();
            if (code == 206) {
                long total = totalFromContentRange(probe.getHeaderField("Content-Range"));
                if (total > 0) return total;
            }
            if (code == 200) {
                long len = probe.getContentLengthLong();
                if (len > 0) return len;
            }
            throw new IOException("Cannot read remote size: HTTP " + code);
        } finally {
            probe.disconnect();
        }
    }

    private static long totalFromContentRange(String cr) {
        if (cr == null) return -1;
        int slash = cr.lastIndexOf('/');
        if (slash < 0) return -1;
        try {
            return Long.parseLong(cr.substring(slash + 1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static byte[] httpRange(String url, long start, long end) throws IOException {
        long need = end - start + 1;
        if (need <= 0 || need > 32L * 1024 * 1024) throw new IOException("Invalid range");
        HttpURLConnection conn = openFollowingRedirects(url, start, end);
        try {
            int code = conn.getResponseCode();
            if (code == 200 && start > 0) {
                throw new RangeUnsupportedException("Server ignored Range request");
            }
            if (code != 206 && code != 200) {
                throw new IOException("HTTP " + code + " for range request");
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(need, 1 << 20));
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[65536];
                long remaining = need;
                while (remaining > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                    if (n < 0) break;
                    bos.write(buf, 0, n);
                    remaining -= n;
                }
                if (remaining > 0) throw new IOException("Short range response");
            }
            return bos.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private static String readText(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while (total < maxBytes && (n = in.read(buf)) > 0) {
            int take = Math.min(n, maxBytes - total);
            bos.write(buf, 0, take);
            total += take;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------
    // AAR ZIP parsing
    // ------------------------------------------------------------------

    public static class AarPlan {
        long dataStart;
        long compressedSize;
        long uncompressedSize;
        int method;
    }

    public static class CentralEntry {
        long localHeaderOffset;
        long compressedSize;
        long uncompressedSize;
        int method;
    }

    private static Map<String, CentralEntry> readCentralDirectory(String url, long size)
            throws Exception {
        int tailLen = (int) Math.min(size, 131072); // 128KB tail is plenty for these AARs
        byte[] tail = httpRange(url, size - tailLen, size - 1);
        ByteBuffer tb = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN);

        int eocd = -1;
        for (int i = tail.length - 22; i >= 0; i--) {
            if (tb.getInt(i) == 0x06054b50) { eocd = i; break; }
        }
        if (eocd < 0) throw new IOException("EOCD not found in " + url);

        long cdSize = tb.getInt(eocd + 12) & 0xffffffffL;
        long cdOffset = tb.getInt(eocd + 16) & 0xffffffffL;

        if (cdOffset == 0xffffffffL || cdSize == 0xffffffffL) {
            int loc = -1;
            for (int i = eocd - 20; i >= 0; i--) {
                if (tb.getInt(i) == 0x07064b50) { loc = i; break; }
            }
            if (loc >= 0) {
                long z64eocdOff = tb.getLong(loc + 8);
                byte[] z64 = httpRange(url, z64eocdOff, z64eocdOff + 55);
                ByteBuffer zb = ByteBuffer.wrap(z64).order(ByteOrder.LITTLE_ENDIAN);
                cdSize = zb.getLong(40);
                cdOffset = zb.getLong(48);
            }
        }

        byte[] cd = httpRange(url, cdOffset, cdOffset + cdSize - 1);
        ByteBuffer cb = ByteBuffer.wrap(cd).order(ByteOrder.LITTLE_ENDIAN);
        Map<String, CentralEntry> map = new HashMap<>();
        int pos = 0;
        while (pos + 46 <= cd.length) {
            int sig = cb.getInt(pos);
            if (sig != 0x02014b50) break;
            int method = cb.getShort(pos + 10) & 0xffff;
            long csize = cb.getInt(pos + 20) & 0xffffffffL;
            long usize = cb.getInt(pos + 24) & 0xffffffffL;
            int nlen = cb.getShort(pos + 28) & 0xffff;
            int elen = cb.getShort(pos + 30) & 0xffff;
            int clen = cb.getShort(pos + 32) & 0xffff;
            long lhoff = cb.getInt(pos + 42) & 0xffffffffL;
            String name = new String(cd, pos + 46, nlen, StandardCharsets.UTF_8);

            if (csize == 0xffffffffL || usize == 0xffffffffL || lhoff == 0xffffffffL) {
                int epos = pos + 46 + nlen;
                int end = epos + elen;
                while (epos + 4 <= end) {
                    int id = cb.getShort(epos) & 0xffff;
                    int sz = cb.getShort(epos + 2) & 0xffff;
                    if (id == 1) {
                        int zpos = epos + 4;
                        if (usize == 0xffffffffL) { usize = cb.getLong(zpos); zpos += 8; }
                        if (csize == 0xffffffffL) { csize = cb.getLong(zpos); zpos += 8; }
                        if (lhoff == 0xffffffffL) { lhoff = cb.getLong(zpos); }
                        break;
                    }
                    epos += 4 + sz;
                }
            }

            CentralEntry ce = new CentralEntry();
            ce.localHeaderOffset = lhoff;
            ce.compressedSize = csize;
            ce.uncompressedSize = usize;
            ce.method = method;
            map.put(name, ce);
            pos += 46 + nlen + elen + clen;
        }
        return map;
    }

    private static void inflateRaw(File src, File dst, long expected) throws IOException {
        try (InputStream in = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            Inflater inflater = new Inflater(true);
            InflaterInputStream iis = new InflaterInputStream(in, inflater, 65536);
            copy(iis, fos);
            iis.close();
            inflater.end();
        }
        if (expected > 0 && dst.length() != expected) {
            throw new IOException("Inflated size mismatch: got " + dst.length() + " expected " + expected);
        }
    }

    private static void reportProgress(Progress cb, int start, int end,
                                       long done, long total, String label) {
        checkPaused(cb);
        if (total <= 0) {
            cb.onProgress(null, start, String.format(Locale.US,
                    "%s · %.1f MB", label, done / 1048576.0));
            return;
        }
        int pct = start + (int) ((end - start) * (done / (double) total));
        cb.onProgress(null, Math.min(end, pct), String.format(Locale.US,
                "%.1f / %.1f MB", done / 1048576.0, total / 1048576.0));
    }

    // ------------------------------------------------------------------
    // Files / utilities
    // ------------------------------------------------------------------

    private static void unzip(File zip, File targetDir) throws IOException {
        // Use the library's unzip: it creates Unix symlinks (the Python and
        // FFmpeg archives contain many of them). java.util.zip would write the
        // link targets as tiny regular files and the runtimes would break.
        try {
            ensureDir(targetDir);
            ZipUtils.INSTANCE.unzip(zip, targetDir);
        } catch (Throwable e) {
            throw new IOException("Failed to extract " + zip.getName() + ": " + e, e);
        }
    }

    private static void moveReplace(File src, File dst) throws IOException {
        deleteFile(dst);
        if (!src.renameTo(dst)) {
            copyFile(src, dst);
            deleteFile(src);
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        ensureDir(dst.getParentFile());
        try (InputStream in = new BufferedInputStream(new FileInputStream(src));
             OutputStream out = new BufferedOutputStream(new FileOutputStream(dst))) {
            copy(in, out);
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static void truncate(File f) throws IOException {
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        ensureDir(f.getParentFile());
        try (FileOutputStream fos = new FileOutputStream(f, false)) {
            // Truncate.
        }
    }

    private static void makeExecutable(File f) {
        if (!f.setExecutable(true, false)) Log.w(TAG, "chmod failed: " + f);
    }

    private static void deleteFile(File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursively(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void ensureDir(File dir) throws IOException {
        if (dir == null) throw new IOException("Invalid directory");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("Cannot create " + dir);
        }
    }

    private static void cleanupOldCache(File cache) {
        long cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000;
        File[] files = cache.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.lastModified() < cutoff) deleteRecursively(f);
        }
    }

    private static void sleep(long ms) throws IOException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Download cancelled", e);
        }
    }

    private static String shortMessage(Throwable t) {
        if (t == null) return "unknown error";
        String m = t.getMessage();
        if (m == null || m.isEmpty()) m = t.getClass().getSimpleName();
        return m.length() > 300 ? m.substring(0, 300) + "…" : m;
    }

    /** Thrown when a mirror ignores Range requests; caller falls back to the full AAR. */
    public static class RangeUnsupportedException extends IOException {
        RangeUnsupportedException(String message) { super(message); }
    }
}
