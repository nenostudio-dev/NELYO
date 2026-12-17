// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Checks GitHub Releases for a newer NELYO APK. */
public final class UpdateChecker {
    private static final String TAG = "NelyoUpdate";
    private static final Pattern NUMBER_TOKEN = Pattern.compile("\\d+");
    private static final Pattern VERSION_CODE_HINT =
            Pattern.compile("(?i)versionCode\\s*[:=]\\s*(\\d+)");

    public static final class Result {
        public final UpdateInfo info;      // non-null when update is available
        public final UpdateInfo latest;    // latest info even if no update
        public final String message;       // human-readable status/error
        public final boolean updateAvailable;

        Result(UpdateInfo info, UpdateInfo latest, String message, boolean updateAvailable) {
            this.info = info;
            this.latest = latest;
            this.message = message;
            this.updateAvailable = updateAvailable;
        }
    }

    private UpdateChecker() { }

    public static Result check(Context context) {
        if (!UpdateConfig.isConfigured()) {
            return new Result(null, null, "GitHub update repository is not configured.", false);
        }
        if (!isNetworkAvailable(context)) {
            return new Result(null, UpdatePreferences.cached(context),
                    "No internet connection.", false);
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(UpdateConfig.GITHUB_LATEST_RELEASE_API).openConnection();
            conn.setConnectTimeout(UpdateConfig.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(UpdateConfig.READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            conn.setRequestProperty("User-Agent",
                    "NELYO/" + installedVersionName(context) + " (Android)");
            conn.setInstanceFollowRedirects(true);

            UpdateInfo cached = UpdatePreferences.cached(context);
            String etag = UpdatePreferences.etag(context);
            if (cached != null && !etag.isEmpty()) {
                conn.setRequestProperty("If-None-Match", etag);
            }

            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && cached != null) {
                UpdatePreferences.setLastCheck(context, System.currentTimeMillis());
                return evaluate(context, cached);
            }
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return new Result(null, cached, "No published GitHub releases found yet.", false);
            }
            if (code == HttpURLConnection.HTTP_FORBIDDEN || code == 429) {
                return new Result(null, cached,
                        "GitHub API rate limit reached. Please try again later.", false);
            }
            if (code != HttpURLConnection.HTTP_OK) {
                return new Result(null, cached,
                        "GitHub release check failed (HTTP " + code + ").", false);
            }

            String newEtag = conn.getHeaderField("ETag");
            String body = readAll(conn.getInputStream());
            UpdateInfo latest = parseGitHubRelease(body);
            if (latest == null || !latest.isValid()) {
                return new Result(null, cached,
                        "Latest GitHub release has no downloadable APK asset.", false);
            }

            if (newEtag != null && !newEtag.trim().isEmpty()) {
                UpdatePreferences.setEtag(context, newEtag);
            }
            UpdatePreferences.cache(context, latest);
            UpdatePreferences.setLastCheck(context, System.currentTimeMillis());

            return evaluate(context, latest);
        } catch (Exception e) {
            Log.w(TAG, "GitHub update check failed", e);
            return new Result(null, UpdatePreferences.cached(context),
                    friendlyError(e), false);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Result evaluate(Context context, UpdateInfo latest) {
        if (isUpdateAvailable(context, latest)) {
            return new Result(latest, latest, "Update available on GitHub.", true);
        }
        return new Result(null, latest, "NELYO is up to date.", false);
    }

    /**
     * Compares the remote release against the installed app version.
     * Prefers structured numeric version comparison (handling tags like
     * {@code v1.26.12-3} vs {@code 1.26.12(2)}) and falls back to versionCode.
     */
    public static boolean isUpdateAvailable(Context context, UpdateInfo latest) {
        if (context == null || latest == null || !latest.isValid()) return false;
        String installedName = installedVersionName(context);
        int cmp = compareVersionStrings(latest.versionName, installedName);
        if (cmp != 0) return cmp > 0;
        int installedCode = installedVersionCode(context);
        return latest.versionCode > 0 && latest.versionCode > installedCode;
    }

    static UpdateInfo parseGitHubRelease(String body) {
        if (body == null || body.trim().isEmpty()) return null;
        try {
            JSONObject release = new JSONObject(body.trim());
            if (release.optBoolean("draft", false)) return null;

            String tagName = release.optString("tag_name", "").trim();
            String releaseName = release.optString("name", "").trim();
            String notes = release.optString("body", "").trim();
            String htmlUrl = release.optString("html_url", UpdateConfig.GITHUB_RELEASES_URL).trim();

            String displayVersion = extractDisplayVersion(releaseName, tagName);
            if (displayVersion.isEmpty()) return null;

            JSONArray assets = release.optJSONArray("assets");
            JSONObject bestApk = selectBestApkAsset(assets);
            if (bestApk == null) return null;

            String downloadUrl = bestApk.optString("browser_download_url", "").trim();
            if (!UpdateConfig.isHttpsUrl(downloadUrl)) return null;

            long assetSize = bestApk.optLong("size", -1L);
            String sha256 = parseSha256Digest(bestApk.optString("digest", ""));
            int versionCode = deriveVersionCode(displayVersion, tagName, notes);
            boolean force = notes.toLowerCase(Locale.ROOT).contains("[force-update]");

            return new UpdateInfo(
                    versionCode,
                    displayVersion,
                    downloadUrl,
                    notes,
                    force,
                    sha256,
                    htmlUrl,
                    assetSize);
        } catch (Exception e) {
            Log.w(TAG, "Failed to parse GitHub release JSON", e);
            return null;
        }
    }

    /** Picks the best matching APK asset from a GitHub Release assets array. */
    private static JSONObject selectBestApkAsset(JSONArray assets) {
        if (assets == null || assets.length() == 0) return null;
        String primaryAbi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0].toLowerCase(Locale.ROOT)
                : "";
        JSONObject best = null;
        int bestScore = Integer.MIN_VALUE;

        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "").trim();
            String url = asset.optString("browser_download_url", "").trim();
            if (!name.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
            if (!UpdateConfig.isHttpsUrl(url)) continue;

            String lower = name.toLowerCase(Locale.ROOT);
            int score = 0;
            // Prefer release over debug if both are uploaded.
            if (lower.contains("release")) score += 30;
            else if (!lower.contains("debug")) score += 20;
            else score += 10;

            // Prefer universal or matching ABI over mismatched ABI.
            boolean mentionsArm64 = lower.contains("arm64") || lower.contains("aarch64");
            boolean mentionsArm32 = lower.contains("armeabi") || lower.contains("armv7");
            boolean mentionsX86 = lower.contains("x86");
            if (!mentionsArm64 && !mentionsArm32 && !mentionsX86) {
                score += 15; // universal APK
            } else if (!primaryAbi.isEmpty()) {
                if (primaryAbi.contains("arm64") && mentionsArm64) score += 25;
                else if (primaryAbi.contains("armeabi") && mentionsArm32) score += 25;
                else if (primaryAbi.contains("x86") && mentionsX86) score += 25;
                else score -= 50; // wrong ABI
            }

            if (score > bestScore) {
                bestScore = score;
                best = asset;
            }
        }
        return best;
    }

    private static String extractDisplayVersion(String releaseName, String tagName) {
        if (releaseName != null && !releaseName.isEmpty()) {
            String cleaned = releaseName.replaceFirst("(?i)^NELYO\\s+", "").trim();
            if (!cleaned.isEmpty() && NUMBER_TOKEN.matcher(cleaned).find()) {
                return cleaned.startsWith("v") || cleaned.startsWith("V")
                        ? cleaned.substring(1) : cleaned;
            }
        }
        if (tagName == null) return "";
        String t = tagName.trim();
        if (t.startsWith("v") || t.startsWith("V")) t = t.substring(1);
        return t;
    }

    private static String parseSha256Digest(String digest) {
        if (digest == null) return "";
        String d = digest.trim().toLowerCase(Locale.ROOT);
        if (d.startsWith("sha256:")) d = d.substring("sha256:".length()).trim();
        return d.matches("[0-9a-f]{64}") ? d : "";
    }

    static int deriveVersionCode(String versionName, String tagName, String notes) {
        if (notes != null && !notes.isEmpty()) {
            Matcher m = VERSION_CODE_HINT.matcher(notes);
            if (m.find()) {
                try {
                    int parsed = Integer.parseInt(m.group(1));
                    if (parsed > 0) return parsed;
                } catch (NumberFormatException ignored) { }
            }
        }
        List<Integer> parts = parseVersionNumbers(versionName);
        if (parts.isEmpty()) parts = parseVersionNumbers(tagName);
        // Match NELYO's convention: 1.26.12(2) / v1.26.12-2 -> 2612002
        if (parts.size() >= 4 && parts.get(0) == 1) {
            return parts.get(1) * 100000 + parts.get(2) * 1000 + parts.get(3);
        }
        if (parts.size() >= 3) {
            return parts.get(0) * 1000000 + parts.get(1) * 1000 + parts.get(2);
        }
        return 0;
    }

    static int compareVersionStrings(String remote, String local) {
        List<Integer> a = parseVersionNumbers(remote);
        List<Integer> b = parseVersionNumbers(local);
        if (a.isEmpty() || b.isEmpty()) return 0;
        int len = Math.max(a.size(), b.size());
        for (int i = 0; i < len; i++) {
            int va = i < a.size() ? a.get(i) : 0;
            int vb = i < b.size() ? b.get(i) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static List<Integer> parseVersionNumbers(String raw) {
        List<Integer> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        Matcher m = NUMBER_TOKEN.matcher(raw);
        while (m.find() && out.size() < 6) {
            try {
                out.add(Integer.parseInt(m.group()));
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    public static boolean isNetworkAvailable(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                android.net.Network n = cm.getActiveNetwork();
                if (n == null) return false;
                NetworkCapabilities cap = cm.getNetworkCapabilities(n);
                return cap != null && (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                        || cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        || cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
            } else {
                android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
                return ni != null && ni.isConnected();
            }
        } catch (Throwable t) {
            return false;
        }
    }

    public static int installedVersionCode(Context context) {
        try {
            PackageInfo p = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return (int) p.getLongVersionCode();
            return p.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    public static String installedVersionName(Context context) {
        try {
            PackageInfo p = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return p.versionName == null ? "" : p.versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String readAll(InputStream is) throws IOException {
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[2048];
        int n;
        while ((n = br.read(buf)) >= 0) {
            sb.append(buf, 0, n);
            if (sb.length() > 512 * 1024) break; // sanity limit
        }
        return sb.toString();
    }

    private static String friendlyError(Exception e) {
        String m = e.getMessage();
        if (m == null) return "Could not check GitHub for updates.";
        String l = m.toLowerCase(Locale.ROOT);
        if (l.contains("unable to resolve host") || l.contains("unknownhost")) return "No internet connection.";
        if (l.contains("timeout")) return "Update check timed out.";
        if (l.contains("ssl") || l.contains("cert")) return "Secure connection failed.";
        return "Could not check GitHub for updates.";
    }
}
