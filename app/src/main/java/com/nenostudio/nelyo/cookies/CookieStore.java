// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.cookies;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Stores multiple Netscape-format cookie profiles as files in app-private
 * storage. Only metadata lives in SharedPreferences; the cookie contents stay
 * out of world-readable locations so they survive restarts without leaking.
 */
public final class CookieStore {

    private static final String PREFS = "cookie_profiles";
    private static final String KEY_PROFILES = "profiles_v1";
    private static final String KEY_ACTIVE = "active_id";
    private static final String LEGACY_FILE = "cookies.txt";

    public static final class Profile {
        public final String id;
        public final String name;
        public final long updatedAt;
        public final int cookieCount;
        public final int bytes;

        Profile(String id, String name, long updatedAt, int cookieCount, int bytes) {
            this.id = id;
            this.name = name;
            this.updatedAt = updatedAt;
            this.cookieCount = cookieCount;
            this.bytes = bytes;
        }
    }

    public static final class NormalizeResult {
        public final String content;
        public final int cookies;
        public final int fixed;
        public final int skipped;

        NormalizeResult(String content, int cookies, int fixed, int skipped) {
            this.content = content;
            this.cookies = cookies;
            this.fixed = fixed;
            this.skipped = skipped;
        }
    }

    private CookieStore() { }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static File dir(Context context) {
        File dir = new File(context.getFilesDir(), "cookies");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    public static List<Profile> list(Context context) {
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs(context).getString(KEY_PROFILES, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (id.isEmpty()) continue;
                out.add(new Profile(id, o.optString("name", "Cookie profile"),
                        o.optLong("updated", 0), o.optInt("cookies", 0),
                        o.optInt("bytes", 0)));
            }
        } catch (Exception ignored) {
            // Corrupt metadata should never take down the settings page.
        }
        return out;
    }

    public static Profile find(Context context, String id) {
        if (id == null || id.isEmpty()) return null;
        for (Profile profile : list(context)) {
            if (id.equals(profile.id)) return profile;
        }
        return null;
    }

    public static String activeId(Context context) {
        String id = prefs(context).getString(KEY_ACTIVE, "");
        if (id != null && !id.isEmpty() && find(context, id) != null) return id;
        List<Profile> all = list(context);
        return all.isEmpty() ? null : all.get(0).id;
    }

    public static Profile active(Context context) {
        return find(context, activeId(context));
    }

    public static File fileFor(Context context, String id) {
        if (id == null || id.isEmpty()) return null;
        return new File(dir(context), id + ".txt");
    }

    public static File activeFile(Context context) {
        String id = activeId(context);
        if (id == null) return null;
        File file = fileFor(context, id);
        return file != null && file.isFile() ? file : null;
    }

    public static String read(Context context, String id) {
        File file = fileFor(context, id);
        if (file == null || !file.isFile()) return "";
        try {
            return readText(file);
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * Creates or rewrites a profile. Passing a null/unknown id creates a new
     * profile. The content is normalised before it is written.
     */
    public static Profile save(Context context, String id, String name, String content) {
        Profile existing = find(context, id);
        String profileId = existing == null ? UUID.randomUUID().toString() : existing.id;
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty()) cleanName = "Cookie profile";

        NormalizeResult normalized = normalize(content == null ? "" : content);
        File file = fileFor(context, profileId);
        try (OutputStreamWriter writer = new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8)) {
            writer.write(normalized.content);
        } catch (IOException e) {
            throw new IllegalStateException("Could not save cookies", e);
        }

        List<Profile> all = list(context);
        List<Profile> next = new ArrayList<>();
        Profile saved = new Profile(profileId, cleanName, System.currentTimeMillis(),
                normalized.cookies, normalized.content.getBytes(StandardCharsets.UTF_8).length);
        for (Profile profile : all) {
            if (!profile.id.equals(profileId)) next.add(profile);
        }
        next.add(saved);
        writeMetadata(context, next);

        if (activeId(context) == null) setActive(context, profileId);
        return saved;
    }

    /** Imports a file as a profile, updating the matching name when present. */
    public static Profile saveOrUpdateByName(Context context, String name, String content) {
        String wanted = name == null ? "" : name.trim();
        for (Profile profile : list(context)) {
            if (profile.name.equalsIgnoreCase(wanted)) {
                return save(context, profile.id, wanted, content);
            }
        }
        return save(context, null, wanted, content);
    }

    public static void delete(Context context, String id) {
        if (id == null || id.isEmpty()) return;
        File file = fileFor(context, id);
        if (file != null && file.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        List<Profile> next = new ArrayList<>();
        for (Profile profile : list(context)) {
            if (!profile.id.equals(id)) next.add(profile);
        }
        writeMetadata(context, next);
        if (id.equals(prefs(context).getString(KEY_ACTIVE, ""))) {
            prefs(context).edit().remove(KEY_ACTIVE).apply();
            if (!next.isEmpty()) setActive(context, next.get(0).id);
        }
    }

    public static void setActive(Context context, String id) {
        if (find(context, id) == null) return;
        prefs(context).edit().putString(KEY_ACTIVE, id).apply();
    }

    /** Brings an existing 1.x cookies.txt into the profile list a single time. */
    public static void importLegacy(Context context) {
        if (!list(context).isEmpty()) return;
        File legacy = new File(context.getFilesDir(), LEGACY_FILE);
        if (!legacy.isFile()) return;
        try {
            String content = readText(legacy);
            if (!content.trim().isEmpty()) {
                Profile profile = save(context, null, "Imported cookies", content);
                setActive(context, profile.id);
                // Remove the legacy copy so deleting all profiles later does not
                // silently resurrect it on the next launch.
                //noinspection ResultOfMethodCallIgnored
                legacy.delete();
            }
        } catch (IOException ignored) {
            // A broken legacy file just means the user starts with no profile.
        }
    }

    private static void writeMetadata(Context context, List<Profile> profiles) {
        JSONArray array = new JSONArray();
        for (Profile profile : profiles) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", profile.id);
                o.put("name", profile.name);
                o.put("updated", profile.updatedAt);
                o.put("cookies", profile.cookieCount);
                o.put("bytes", profile.bytes);
                array.put(o);
            } catch (Exception ignored) {
                // JSONObject.put only fails for invalid numbers, which we control.
            }
        }
        prefs(context).edit().putString(KEY_PROFILES, array.toString()).apply();
    }

    public static String readText(File file) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            char[] buf = new char[8192];
            int n;
            while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
        }
        return sb.toString();
    }

    public static int cookieCount(String content) {
        return normalize(content).cookies;
    }

    /**
     * Rewrites a Netscape cookies file into the form CPython accepts. The
     * "include subdomains" flag must match the leading dot in the domain or
     * yt-dlp/requests abort with "invalid Netscape format cookies file".
     */
    public static NormalizeResult normalize(String content) {
        List<String> output = new ArrayList<>();
        int cookies = 0, fixed = 0, skipped = 0;
        String[] lines = content.replace("\uFEFF", "").split("\n", -1);
        for (String line : lines) {
            String raw = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            String work = raw;
            String prefix = "";
            if (work.startsWith("#HttpOnly_")) {
                prefix = "#HttpOnly_";
                work = work.substring(prefix.length());
            } else if (work.trim().isEmpty() || work.startsWith("#")) {
                output.add(raw);
                continue;
            }

            String[] f = work.split("\t", -1);
            if (f.length < 7) {
                skipped++;
                continue;
            }
            String domain = f[0].trim();
            if (domain.isEmpty()) {
                skipped++;
                continue;
            }
            String wanted = domain.startsWith(".") ? "TRUE" : "FALSE";
            if (!wanted.equalsIgnoreCase(f[1].trim())) {
                f[1] = wanted;
                fixed++;
            }
            StringBuilder sb = new StringBuilder(prefix).append(f[0]);
            for (int i = 1; i < f.length; i++) sb.append('\t').append(f[i]);
            output.add(sb.toString());
            cookies++;
        }

        StringBuilder joined = new StringBuilder();
        for (String line : output) {
            joined.append(line);
            if (!line.endsWith("\n")) joined.append('\n');
        }
        return new NormalizeResult(joined.toString(), cookies, fixed, skipped);
    }
}
