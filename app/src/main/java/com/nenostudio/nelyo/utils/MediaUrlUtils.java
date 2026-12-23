// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.utils;

import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure URL, platform, language, filename, CLI-argument, and file-system helpers
 * extracted from MainActivity.
 */
public final class MediaUrlUtils {

    private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\s]+");

    private MediaUrlUtils() { }

    public static String extractUrl(String text) {
        List<String> urls = extractUrls(text);
        return urls.isEmpty() ? null : urls.get(0);
    }

    /** Extracts all distinct HTTP(S) URLs from text, preserving order. */
    public static List<String> extractUrls(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = URL_PATTERN.matcher(text);
        while (m.find()) {
            String u = m.group();
            u = u.replaceAll("[.,;:!?)]+$", "");
            u = u.replaceAll("['\"]+$", "");
            if (u.contains("instagram.com") || u.contains("instagr.am")) {
                try {
                    Uri uri = Uri.parse(u);
                    u = uri.getScheme() + "://" + uri.getAuthority() + uri.getPath();
                } catch (Exception ignored) { }
            }
            if (!u.isEmpty() && !out.contains(u)) {
                out.add(u);
            }
        }
        return out;
    }

    public static String detectPlatform(String url) {
        if (url == null) return "Other";
        String u = url.toLowerCase(Locale.ROOT);
        if (u.contains("youtube") || u.contains("youtu.be")) return "YouTube";
        if (u.contains("tiktok")) return "TikTok";
        if (u.contains("facebook") || u.contains("fb.watch")) return "Facebook";
        if (u.contains("instagram") || u.contains("instagr.am")) return "Instagram";
        if (u.contains("twitter") || u.contains("x.com")) return "Twitter";
        if (u.contains("vimeo")) return "Vimeo";
        if (u.contains("soundcloud")) return "SoundCloud";
        if (u.contains("dailymotion") || u.contains("dai.ly")) return "Dailymotion";
        if (u.contains("twitch")) return "Twitch";
        if (u.contains("reddit")) return "Reddit";
        if (u.contains("pinterest") || u.contains("pin.it")) return "Pinterest";
        if (u.contains("snapchat")) return "Snapchat";
        if (u.contains("linkedin")) return "LinkedIn";
        if (u.contains("tumblr")) return "Tumblr";
        if (u.contains("bandcamp")) return "Bandcamp";
        if (u.contains("mixcloud")) return "Mixcloud";
        if (u.contains("vk.com") || u.contains("vkvideo")) return "VK";
        if (u.contains("ok.ru")) return "OK.ru";
        if (u.contains("streamable")) return "Streamable";
        if (u.contains("loom")) return "Loom";
        if (u.contains("bilibili")) return "Bilibili";
        if (u.contains("rumble")) return "Rumble";
        if (u.contains("odysee")) return "Odysee";
        if (u.contains("kick.com")) return "Kick";
        if (u.contains("threads.net") || u.contains("threads.com")) return "Threads";
        if (u.contains("bluesky") || u.contains("bsky.app")) return "Bluesky";
        if (u.contains("ted.com")) return "TED";
        if (u.contains("pornhub")) return "Pornhub";
        if (u.contains("xvideos")) return "XVideos";
        if (u.contains("xnxx")) return "XNXX";
        if (u.contains("xhamster")) return "xHamster";
        return "Other";
    }

    /**
     * Folder used on disk. Known platforms keep their friendly name; any other
     * site gets its own folder named after the host.
     */
    public static String platformFolder(String url) {
        String platform = detectPlatform(url);
        if (!"Other".equals(platform)) return platform;
        try {
            String host = Uri.parse(url).getHost();
            if (host != null) {
                host = host.toLowerCase(Locale.ROOT);
                if (host.startsWith("www.")) host = host.substring(4);
                host = host.replaceAll("[^a-z0-9.]+", "_");
                if (!host.isEmpty()) return host;
            }
        } catch (Throwable ignored) { }
        return "Other";
    }

    /** Human-readable language name plus its short code, e.g. "Bangla (bn)". */
    public static String languageLabel(String lang) {
        if (lang == null || lang.isEmpty()) return "Original";
        String raw = lang.toLowerCase(Locale.ROOT).trim();
        if ("original".equals(raw) || "unknown".equals(raw)) return "Original";
        String base = raw.contains("-") ? raw.substring(0, raw.indexOf('-')) : raw;
        String entry;
        switch (base) {
            case "bn": case "bangla": case "bengali": entry = "Bangla|bn"; break;
            case "en": case "english": entry = "English|en"; break;
            case "hi": case "hindi": entry = "Hindi|hi"; break;
            case "ta": case "tamil": entry = "Tamil|ta"; break;
            case "te": case "telugu": entry = "Telugu|te"; break;
            case "mr": case "marathi": entry = "Marathi|mr"; break;
            case "pa": case "punjabi": entry = "Punjabi|pa"; break;
            case "gu": case "gujarati": entry = "Gujarati|gu"; break;
            case "kn": case "kannada": entry = "Kannada|kn"; break;
            case "ml": case "malayalam": entry = "Malayalam|ml"; break;
            case "ur": case "urdu": entry = "Urdu|ur"; break;
            case "ne": case "nepali": entry = "Nepali|ne"; break;
            case "si": case "sinhala": case "sinhalese": entry = "Sinhala|si"; break;
            case "es": case "spanish": entry = "Spanish|es"; break;
            case "fr": case "french": entry = "French|fr"; break;
            case "de": case "german": entry = "German|de"; break;
            case "pt": case "portuguese": entry = "Portuguese|pt"; break;
            case "ru": case "russian": entry = "Russian|ru"; break;
            case "ja": case "japanese": entry = "Japanese|ja"; break;
            case "ko": case "korean": entry = "Korean|ko"; break;
            case "zh": case "chinese": entry = "Chinese|zh"; break;
            case "ar": case "arabic": entry = "Arabic|ar"; break;
            case "tr": case "turkish": entry = "Turkish|tr"; break;
            case "id": case "indonesian": entry = "Indonesian|id"; break;
            case "vi": case "vietnamese": entry = "Vietnamese|vi"; break;
            case "th": case "thai": entry = "Thai|th"; break;
            case "it": case "italian": entry = "Italian|it"; break;
            case "nl": case "dutch": entry = "Dutch|nl"; break;
            case "pl": case "polish": entry = "Polish|pl"; break;
            default:
                String cap = Character.toUpperCase(base.charAt(0)) + base.substring(1);
                entry = cap + "|" + base;
                break;
        }
        String[] parts = entry.split("\\|");
        return parts[0] + " (" + parts[1] + ")";
    }

    /** Makes a playlist title safe for a folder name on every file system. */
    public static String safeName(String raw) {
        if (raw == null) return "Playlist";
        String cleaned = raw.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                .replaceAll("\\s+", " ").trim();
        while (cleaned.startsWith(".")) cleaned = cleaned.substring(1).trim();
        while (cleaned.endsWith(".")) cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        if (cleaned.length() > 60) cleaned = cleaned.substring(0, 60).trim();
        return cleaned.isEmpty() ? "Playlist" : cleaned;
    }

    public static String stripExtension(String name) {
        if (name == null) return "";
        String base = name.trim();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            String ext = base.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.matches("[a-z0-9]{2,5}")) base = base.substring(0, dot);
        }
        return base;
    }

    public static File uniqueImageFile(File dir, String base, String extension) {
        String cleanBase = base == null || base.trim().isEmpty() ? "Photo" : base;
        String ext = extension == null || extension.isEmpty() ? "jpg" : extension;
        File file = new File(dir, cleanBase + "." + ext);
        int suffix = 2;
        while (file.exists()) {
            file = new File(dir, cleanBase + " (" + suffix++ + ")." + ext);
        }
        return file;
    }

    public static String imageExtension(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (lower.contains("image/png") || lower.contains(".png")) return "png";
        if (lower.contains("image/webp") || lower.contains(".webp")) return "webp";
        if (lower.contains("image/avif") || lower.contains(".avif")) return "avif";
        if (lower.contains("image/heic") || lower.contains(".heic")) return "heic";
        if (lower.contains("image/gif") || lower.contains(".gif")) return "gif";
        if (lower.contains("image/bmp") || lower.contains(".bmp")) return "bmp";
        return "jpg";
    }

    public static String audioExtension(String contentType, String url) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("mpeg") || type.contains("mp3")) return "mp3";
        if (type.contains("mp4") || type.contains("m4a") || type.contains("aac")) {
            return "m4a";
        }
        if (type.contains("ogg") || type.contains("opus")) return "ogg";
        if (type.contains("wav")) return "wav";
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (lower.contains("audio_mpeg") || lower.contains("audio%2fmpeg")
                || lower.contains("audio/mpeg") || lower.contains(".mp3")) {
            return "mp3";
        }
        if (lower.contains("audio_mp4") || lower.contains("audio%2fmp4")
                || lower.contains("audio/mp4") || lower.contains("m4a")
                || lower.contains("aac")) {
            return "m4a";
        }
        if (lower.contains("audio_ogg") || lower.contains("audio/ogg")
                || lower.contains("opus")) {
            return "ogg";
        }
        return "mp3";
    }

    /** Splits a custom argument string, honouring single and double quotes. */
    public static List<String> splitArgs(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        boolean has = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                else cur.append(c);
                has = true;
            } else if (c == '"' || c == '\'') {
                quote = c;
                has = true;
            } else if (Character.isWhitespace(c)) {
                if (has) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    has = false;
                }
            } else {
                cur.append(c);
                has = true;
            }
        }
        if (has) out.add(cur.toString());
        return out;
    }

    /** Creates the folder if needed and proves it accepts new files. */
    public static boolean isWritableDir(File dir) {
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            File probe = new File(dir, "write-probe.tmp");
            if (probe.exists() && !probe.delete()) return false;
            if (!probe.createNewFile()) return false;
            //noinspection ResultOfMethodCallIgnored
            probe.delete();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursively(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    public static void copyStream(InputStream in, FileOutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    public static void copyStream(InputStream in, ByteArrayOutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
