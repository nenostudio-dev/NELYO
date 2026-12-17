// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.extractors;
import com.nenostudio.nelyo.models.PlaylistEntry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Image support that yt-dlp itself does not expose.  yt-dlp is still the
 * primary scanner for videos; this class fills the gaps for photo posts,
 * slideshows, carousels, galleries and direct image links.
 *
 * <p>Every platform returns the same {@link PlaylistEntry} shape as the
 * existing playlist picker, so the gallery, selection state and download
 * queue stay on one code path.</p>
 */
public final class ImageExtractor {
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final int MAX_HTML_BYTES = 6 * 1024 * 1024;

    private static final Pattern IMAGE_EXT = Pattern.compile(
            "(?i).+\\.(jpe?g|png|webp|avif|heic|heif|gif|bmp)$");
    private static final Pattern JSON_LD = Pattern.compile(
            "<script[^>]+type=[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern META_TAG = Pattern.compile(
            "<meta\\b[^>]*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ATTR = Pattern.compile(
            "([\\w:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')",
            Pattern.DOTALL);
    private static final Pattern TIKTOK_DATA = Pattern.compile(
            "<script[^>]+id=[\"']__UNIVERSAL_DATA_FOR_REHYDRATION__[\"'][^>]*>(.*?)</script>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private ImageExtractor() {
    }

    public static final class Result {
        public String title = "";
        public String uploader = "";
        public String thumbnail = "";
        public boolean directImage;
        /** Optional audio track bundled with a photo post (TikTok slideshows). */
        public String audioUrl = "";
        public String audioTitle = "";
        public String audioFormat = "";
        public int audioDuration;
        public final List<PlaylistEntry> entries = new ArrayList<>();
    }

    public static final class Probe {
        public String contentType = "";
        public long contentLength = -1;
        public String finalUrl = "";
    }

    /** True for URLs that point directly at a bitmap rather than a web page. */
    public static boolean looksLikeImageUrl(String raw) {
        if (raw == null) return false;
        String url = raw.trim();
        if (url.isEmpty()) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        String path = lower;
        int cut = path.indexOf('?');
        String query = "";
        if (cut >= 0) {
            query = path.substring(cut + 1);
            path = path.substring(0, cut);
        }
        if (IMAGE_EXT.matcher(path).matches()) return true;
        if (query.contains("format=jpg") || query.contains("format=jpeg")
                || query.contains("format=png") || query.contains("format=webp")) {
            return true;
        }
        if (path.contains("/originals/") && lower.contains("pinimg.com")) return true;
        if (lower.contains("pbs.twimg.com/media/")) return true;
        if (lower.contains("i.redd.it/") || lower.contains("preview.redd.it/")) return true;
        if (lower.contains("cdninstagram.com/") && lower.contains(".jpg")) return true;
        return false;
    }

    /** A lightweight filename suggestion for direct links. */
    public static String fileNameFromUrl(String raw) {
        if (raw == null) return "";
        try {
            URI uri = new URI(raw.trim());
            String path = uri.getPath();
            if (path == null) return "";
            int slash = path.lastIndexOf('/');
            String name = slash >= 0 ? path.substring(slash + 1) : path;
            return URLDecoder.decode(name, "UTF-8");
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String extensionFromUrl(String raw) {
        if (raw == null) return "";
        String url = raw.trim();
        String lower = url.toLowerCase(Locale.ROOT);
        int cut = lower.indexOf('?');
        String path = cut >= 0 ? lower.substring(0, cut) : lower;
        int dot = path.lastIndexOf('.');
        if (dot >= 0) {
            String ext = path.substring(dot + 1);
            if (ext.matches("[a-z0-9]{2,5}")) return normalizeExtension(ext);
        }
        if (cut >= 0) {
            Matcher m = Pattern.compile("(?:^|&)format=([a-z0-9]+)").matcher(lower);
            if (m.find()) return normalizeExtension(m.group(1));
        }
        if (lower.contains("pinimg.com")) return "jpg";
        if (lower.contains("cdninstagram.com")) return "jpg";
        if (lower.contains("fbcdn.net")) return "jpg";
        if (lower.contains("twimg.com")) return "jpg";
        if (lower.contains("redd.it")) return "jpg";
        return "";
    }

    private static String normalizeExtension(String ext) {
        String e = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        if ("jpeg".equals(e) || "pjpeg".equals(e)) return "jpg";
        if ("tif".equals(e) || "tiff".equals(e)) return "tiff";
        return e.matches("[a-z0-9]+") ? e : "jpg";
    }

    /** Format from an HTTP content type, or an empty string. */
    public static String extensionFromContentType(String contentType) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("image/jpeg") || type.contains("image/jpg")) return "jpg";
        if (type.contains("image/png")) return "png";
        if (type.contains("image/webp")) return "webp";
        if (type.contains("image/avif")) return "avif";
        if (type.contains("image/heic") || type.contains("image/heif")) return "heic";
        if (type.contains("image/gif")) return "gif";
        if (type.contains("image/bmp")) return "bmp";
        return "";
    }

    /**
     * One HTTP probe for a direct image.  HEAD is tried first because it is
     * cheap; a one-byte ranged GET is the fallback for CDNs that reject HEAD.
     */
    public static Result direct(String url, String cookiesPath) {
        Result result = new Result();
        result.directImage = true;
        String full = url;
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (lower.contains("pinimg.com")) {
            String original = pinterestOriginal(url);
            if (!original.isEmpty()) full = original;
        }
        result.title = titleFromFileName(full);
        Probe probe = probeImage(full, cookiesPath, "");
        PlaylistEntry entry = new PlaylistEntry();
        entry.index = 1;
        entry.title = result.title;
        entry.url = url;
        entry.image = true;
        entry.imageUrl = full;
        entry.thumbUrl = full;
        entry.fileName = fileNameFromUrl(full);
        entry.format = extensionFromContentType(probe.contentType);
        if (entry.format.isEmpty()) entry.format = extensionFromUrl(full);
        entry.sizeBytes = probe.contentLength;
        entry.referer = refererFor(entry.imageUrl);
        result.entries.add(entry);
        result.thumbnail = full;
        return result;
    }

    /**
     * Extracts every photo the current page exposes.  {@code hasVideo} tells
     * platforms such as Pinterest and Facebook not to return a video poster as
     * if it were a separately downloadable photo.
     */
    public static Result extract(String url, String platform, String cookiesPath,
                          boolean hasVideo, String fallbackTitle) {
        Result result = new Result();
        result.title = fallbackTitle == null ? "" : fallbackTitle;
        String p = platform == null ? "" : platform;

        try {
            if ("TikTok".equals(p)) {
                extractTikTok(url, cookiesPath, result);
            } else if ("Reddit".equals(p)) {
                extractReddit(url, cookiesPath, result);
            } else if ("X".equals(p) || "Twitter".equals(p)) {
                extractTwitter(url, cookiesPath, result);
            } else if ("Pinterest".equals(p)) {
                if (!hasVideo || isPinterestBoard(url)) {
                    extractPinterest(url, cookiesPath, result);
                }
            } else if ("Facebook".equals(p)) {
                if (!hasVideo || isFacebookAlbum(url)) {
                    extractFacebook(url, cookiesPath, result);
                }
            } else if ("Instagram".equals(p)) {
                extractInstagram(url, cookiesPath, result);
            }
        } catch (Throwable ignored) {
            // A platform parser is best-effort; the generic page parser below
            // still has a chance to find structured image metadata.
        }

        if (result.entries.isEmpty() && !hasVideo) {
            try {
                extractGeneric(url, cookiesPath, result);
            } catch (Throwable ignored) {
            }
        }

        dedupeAndIndex(result, url, p);
        if (result.title == null || result.title.trim().isEmpty()) {
            result.title = result.entries.isEmpty() ? "Photo" : "Photos";
        }
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            for (PlaylistEntry entry : result.entries) {
                if (entry.thumbUrl != null && !entry.thumbUrl.isEmpty()) {
                    result.thumbnail = entry.thumbUrl;
                    break;
                }
            }
        }
        return result;
    }

    private static void dedupeAndIndex(Result result, String sourceUrl, String platform) {
        Map<String, Integer> positions = new HashMap<>();
        List<PlaylistEntry> unique = new ArrayList<>();
        for (PlaylistEntry entry : result.entries) {
            if (entry == null || entry.imageUrl == null || entry.imageUrl.isEmpty()) continue;
            entry.imageUrl = cleanUrl(entry.imageUrl);
            if (!entry.imageUrl.startsWith("http")) continue;
            String key = imageKey(entry.imageUrl);
            if (key.isEmpty()) continue;
            Integer existingAt = positions.get(key);
            if (existingAt != null) {
                // The same photo often appears at several sizes. Keep the
                // largest/original variant while preserving gallery order.
                PlaylistEntry existing = unique.get(existingAt);
                if (qualityScore(entry.imageUrl) > qualityScore(existing.imageUrl)) {
                    if (entry.width <= 0) entry.width = existing.width;
                    if (entry.height <= 0) entry.height = existing.height;
                    entry.sizeBytes = Math.max(entry.sizeBytes, existing.sizeBytes);
                    if (entry.thumbUrl == null || entry.thumbUrl.isEmpty()) {
                        entry.thumbUrl = existing.thumbUrl;
                    }
                    if (entry.title == null || entry.title.trim().isEmpty()) {
                        entry.title = existing.title;
                    }
                    if (entry.format == null || entry.format.isEmpty()) {
                        entry.format = existing.format;
                    }
                    if (entry.referer == null || entry.referer.isEmpty()) {
                        entry.referer = existing.referer;
                    }
                    if (entry.url == null || entry.url.isEmpty()) entry.url = existing.url;
                    unique.set(existingAt, entry);
                }
                continue;
            }
            positions.put(key, unique.size());
            unique.add(entry);
        }
        result.entries.clear();
        result.entries.addAll(unique);
        for (PlaylistEntry entry : result.entries) {
            if (entry.thumbUrl == null || entry.thumbUrl.isEmpty()) {
                entry.thumbUrl = entry.imageUrl;
            }
            if (entry.title == null || entry.title.trim().isEmpty()) {
                entry.title = result.title == null || result.title.trim().isEmpty()
                        ? "Photo" : result.title;
            }
            if (entry.url == null || entry.url.isEmpty()) entry.url = sourceUrl;
            if (entry.referer == null || entry.referer.isEmpty()) {
                entry.referer = refererFor(platform, entry.imageUrl);
            }
            if (entry.format == null || entry.format.isEmpty()) {
                entry.format = extensionFromUrl(entry.imageUrl);
            }
            entry.selected = true;
        }
        for (int i = 0; i < result.entries.size(); i++) {
            result.entries.get(i).index = i + 1;
        }
    }

    /**
     * Prefers an unsized original URL, then the largest size marker found in
     * the query/path. Used only to pick one URL among duplicates of one image.
     */
    private static int qualityScore(String url) {
        int size = instagramUrlSize(url);
        if (size > 0) return size;
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        Matcher m = Pattern.compile("(?:_|-|/)s(\\d{2,5})x(\\d{2,5})").matcher(lower);
        int best = 0;
        while (m.find()) {
            try {
                best = Math.max(best, Math.max(Integer.parseInt(m.group(1)),
                        Integer.parseInt(m.group(2))));
            } catch (NumberFormatException ignored) {
            }
        }
        return best > 0 ? best : 100000;
    }

    // ------------------------------------------------------------------
    // TikTok
    // ------------------------------------------------------------------

    private static void extractTikTok(String url, String cookiesPath, Result result)
            throws IOException {
        // The desktop photo page is often replaced with a bot-check shell.
        // TikTok's legacy mobile page still embeds the full imagePost object,
        // including every slide and the original sound URL.
        String mobile = tiktokMobileUrl(url);
        List<String> candidates = new ArrayList<>();
        if (isTikTokPhotoUrl(url) && !mobile.isEmpty()) candidates.add(mobile);
        candidates.add(url);
        if (!mobile.isEmpty() && !candidates.contains(mobile)) candidates.add(mobile);

        String html = null;
        IOException lastError = null;
        for (String candidate : candidates) {
            try {
                String candidateHtml = fetchText(candidate, cookiesPath,
                        "https://www.tiktok.com/");
                if (candidateHtml == null) continue;
                html = candidateHtml;
                if (candidateHtml.contains("imagePost")) break;
            } catch (IOException e) {
                lastError = e;
            }
        }
        if (html == null) {
            if (lastError != null) throw lastError;
            return;
        }
        parseTikTokHtml(html, result);
    }

    /** True for share URLs that explicitly identify a TikTok photo post. */
    public static boolean isTikTokPhotoUrl(String url) {
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        return lower.contains("tiktok.com/") && lower.contains("/photo/");
    }

    /**
     * Builds the legacy mobile URL that carries the photo post JSON. Works for
     * /photo/, /video/, /v/ and /embed/v2/ links once an item id is present.
     */
    public static String tiktokMobileUrl(String url) {
        if (url == null) return "";
        Matcher m = Pattern.compile("(?:photo|video|v)/(\\d{10,25})",
                Pattern.CASE_INSENSITIVE).matcher(url);
        if (!m.find()) {
            m = Pattern.compile("/(\\d{15,25})(?:\\D|$)").matcher(url);
            if (!m.find()) return "";
        }
        return "https://m.tiktok.com/v/" + m.group(1) + ".html";
    }

    private static void parseTikTokHtml(String html, Result result) {
        String jsonText = null;
        Matcher m = TIKTOK_DATA.matcher(html);
        if (m.find()) jsonText = decodeHtml(m.group(1));
        if (jsonText == null) {
            int at = html.indexOf("__UNIVERSAL_DATA_FOR_REHYDRATION__");
            if (at >= 0) jsonText = extractJsonAfter(html, at);
        }
        if (jsonText == null) return;

        JSONObject root;
        try {
            root = new JSONObject(jsonText);
        } catch (Throwable t) {
            return;
        }
        JSONObject holder = findObjectWithKey(root, "imagePost");
        if (holder == null) return;
        JSONObject imagePost = holder.optJSONObject("imagePost");
        if (imagePost == null) return;

        JSONObject itemHolder = findObjectWithKey(root, "itemStruct");
        JSONObject item = itemHolder == null ? null : itemHolder.optJSONObject("itemStruct");
        if (item == null) item = holder;
        JSONObject author = item.optJSONObject("author");
        String title = firstNonEmpty(
                imagePost.optString("title", ""),
                item.optString("desc", ""),
                item.optString("title", ""),
                result.title);
        result.title = title;
        result.uploader = firstNonEmpty(
                author == null ? "" : author.optString("nickname", ""),
                author == null ? "" : author.optString("uniqueId", ""),
                item.optString("uniqueId", ""));
        result.thumbnail = urlOf(imagePost.opt("cover"));

        // Photo slideshows often carry a licensed or original sound. Expose it
        // so the UI can offer an "also save audio" download next to the photos.
        JSONObject music = item.optJSONObject("music");
        if (music != null) {
            String playUrl = firstNonEmpty(music.optString("playUrl", ""),
                    urlOf(music.opt("playUrl")));
            if (playUrl.startsWith("http")) {
                result.audioUrl = cleanUrl(playUrl);
                result.audioTitle = firstNonEmpty(music.optString("title", ""),
                        "Original sound");
                result.audioFormat = audioExtensionFromUrl(result.audioUrl);
                result.audioDuration = music.optInt("duration", 0);
            }
        }

        JSONArray images = imagePost.optJSONArray("images");
        if (images == null) return;
        for (int i = 0; i < images.length(); i++) {
            JSONObject image = images.optJSONObject(i);
            if (image == null) continue;
            String imageUrl = firstNonEmpty(
                    urlOf(image.opt("imageURL")),
                    urlOf(image.opt("displayImage")),
                    urlOf(image.opt("imageUrl")),
                    urlOf(image.opt("url")));
            if (imageUrl.isEmpty()) continue;
            int width = image.optInt("imageWidth", 0);
            int height = image.optInt("imageHeight", 0);
            if (width <= 0 || height <= 0) {
                JSONObject info = image.optJSONObject("imageURL");
                if (info != null) {
                    width = info.optInt("width", width);
                    height = info.optInt("height", height);
                }
            }
            addImage(result, imageUrl, imageUrl, title, width, height, "",
                    "https://www.tiktok.com/");
        }
    }

    private static String audioExtensionFromUrl(String url) {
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
        if (lower.contains("audio_ogg") || lower.contains("audio%2fogg")
                || lower.contains("audio/ogg") || lower.contains("opus")) {
            return "ogg";
        }
        if (lower.contains("audio_wav") || lower.contains("audio/wav")) {
            return "wav";
        }
        return "mp3";
    }

    // ------------------------------------------------------------------
    // Twitter / X
    // ------------------------------------------------------------------

    private static void extractTwitter(String url, String cookiesPath, Result result) {
        Matcher idMatcher = Pattern.compile(
                "(?:/status(?:es)?/|/i/web/status/)(\\d{5,})").matcher(url);
        if (!idMatcher.find()) return;
        String id = idMatcher.group(1);
        String api = "https://cdn.syndication.twimg.com/tweet-result?id=" + id
                + "&lang=en&token=a";
        String json = null;
        try {
            json = fetchText(api, cookiesPath, "https://x.com/");
        } catch (Throwable ignored) {
        }
        if (json == null) return;
        JSONObject tweet;
        try {
            tweet = new JSONObject(json);
        } catch (Throwable t) {
            return;
        }
        String text = tweet.optString("text", "");
        result.title = text;
        JSONObject user = tweet.optJSONObject("user");
        if (user != null) {
            result.uploader = firstNonEmpty(
                    user.optString("name", ""), user.optString("screen_name", ""));
        }

        JSONArray media = tweet.optJSONArray("mediaDetails");
        if (media == null) media = tweet.optJSONArray("photos");
        if (media != null) {
            for (int i = 0; i < media.length(); i++) {
                JSONObject item = media.optJSONObject(i);
                if (item == null) continue;
                String type = item.optString("type", "photo");
                String mediaUrl = item.optString("media_url_https",
                        item.optString("media_url", ""));
                if (mediaUrl.isEmpty() && "photo".equals(type)) {
                    mediaUrl = item.optString("url", "");
                }
                // A video's poster is not an extra photo in the gallery.
                if ("video".equals(type) || item.has("video_info")) continue;
                if (mediaUrl.isEmpty()) continue;
                mediaUrl = withoutSizeQuery(mediaUrl);
                if (mediaUrl.isEmpty()) continue;
                int width = 0;
                int height = 0;
                JSONObject original = item.optJSONObject("original_info");
                if (original != null) {
                    width = original.optInt("width", 0);
                    height = original.optInt("height", 0);
                }
                addImage(result, mediaUrl, mediaUrl, text, width, height, "jpg",
                        "https://x.com/");
            }
        }

        JSONObject entities = tweet.optJSONObject("entities");
        JSONArray entityMedia = entities == null ? null : entities.optJSONArray("media");
        if (entityMedia != null) {
            for (int i = 0; i < entityMedia.length(); i++) {
                JSONObject item = entityMedia.optJSONObject(i);
                if (item == null) continue;
                String type = item.optString("type", "");
                if ("video".equals(type)) continue;
                String mediaUrl = item.optString("media_url_https", "");
                if (!mediaUrl.isEmpty()) {
                    addImage(result, withoutSizeQuery(mediaUrl), mediaUrl, text, 0, 0,
                            "jpg", "https://x.com/");
                }
            }
        }
    }

    private static String withoutSizeQuery(String mediaUrl) {
        if (mediaUrl == null || mediaUrl.isEmpty()) return "";
        // pbs.twimg.com/media/...?name=small -> ask for the original.
        String base = mediaUrl;
        String query = "";
        int q = base.indexOf('?');
        if (q >= 0) {
            query = base.substring(q + 1);
            base = base.substring(0, q);
        }
        if (!base.contains("pbs.twimg.com/") && !base.contains("twimg.com/media/")) {
            // A t.co entity link is not the bitmap itself.
            return "";
        }
        String format = "";
        for (String part : query.split("&")) {
            if (part.startsWith("format=") && part.length() > "format=".length()) {
                format = part.substring("format=".length());
                break;
            }
        }
        return base + (format.isEmpty() ? "?name=orig"
                : "?format=" + format + "&name=orig");
    }

    // ------------------------------------------------------------------
    // Reddit
    // ------------------------------------------------------------------

    private static void extractReddit(String url, String cookiesPath, Result result) {
        Matcher idMatcher = Pattern.compile(
                "/(?:comments|gallery)/([a-z0-9]{5,})", Pattern.CASE_INSENSITIVE).matcher(url);
        if (!idMatcher.find()) return;
        String id = idMatcher.group(1);
        String[] endpoints = {
                "https://www.reddit.com/comments/" + id + ".json?raw_json=1&limit=500",
                "https://old.reddit.com/comments/" + id + ".json?raw_json=1&limit=500",
                "https://api.reddit.com/comments/" + id + "?raw_json=1&limit=500"
        };
        JSONObject post = null;
        for (String endpoint : endpoints) {
            try {
                String body = fetchText(endpoint, cookiesPath, "https://www.reddit.com/");
                if (body == null) continue;
                Object parsed = parseJson(body);
                post = redditPost(parsed);
                if (post != null) break;
            } catch (Throwable ignored) {
            }
        }
        if (post == null) return;

        result.title = post.optString("title", result.title);
        result.uploader = post.optString("author", "");
        result.thumbnail = post.optString("thumbnail", "");
        if (result.thumbnail != null && !result.thumbnail.startsWith("http")) {
            result.thumbnail = "";
        }

        JSONObject metadata = post.optJSONObject("media_metadata");
        JSONObject galleryData = post.optJSONObject("gallery_data");
        if (metadata != null) {
            List<String> order = new ArrayList<>();
            JSONArray items = galleryData == null ? null : galleryData.optJSONArray("items");
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item == null) continue;
                    String mediaId = item.optString("media_id", "");
                    if (!mediaId.isEmpty()) order.add(mediaId);
                }
            }
            if (order.isEmpty()) {
                Iterator<String> keys = metadata.keys();
                while (keys.hasNext()) order.add(keys.next());
            }
            for (String mediaId : order) {
                JSONObject media = metadata.optJSONObject(mediaId);
                if (media == null) continue;
                String kind = media.optString("e", "");
                String mime = media.optString("m", "");
                if ("RedditVideo".equalsIgnoreCase(kind)
                        || mime.toLowerCase(Locale.ROOT).startsWith("video/")) {
                    continue;
                }
                JSONObject source = media.optJSONObject("s");
                String imageUrl = source == null ? "" : decodeHtml(source.optString("u", ""));
                if (imageUrl.isEmpty()) {
                    JSONArray previews = media.optJSONArray("p");
                    if (previews != null && previews.length() > 0) {
                        JSONObject largest = previews.optJSONObject(previews.length() - 1);
                        if (largest != null) imageUrl = decodeHtml(largest.optString("u", ""));
                    }
                }
                if (imageUrl.isEmpty()) continue;
                int width = source == null ? 0 : source.optInt("x", 0);
                int height = source == null ? 0 : source.optInt("y", 0);
                String fmt = extensionFromContentType(mime);
                addImage(result, imageUrl, imageUrl, result.title, width, height, fmt,
                        "https://www.reddit.com/");
            }
        }

        // A normal single-image post (not a gallery).
        if (result.entries.isEmpty()) {
            String direct = post.optString("url_overridden_by_dest",
                    post.optString("url", ""));
            if (!direct.isEmpty() && looksLikeImageUrl(direct)) {
                addImage(result, direct, direct, result.title, 0, 0, "", 
                        "https://www.reddit.com/");
            }
            JSONObject preview = post.optJSONObject("preview");
            JSONArray previews = preview == null ? null : preview.optJSONArray("images");
            if (result.entries.isEmpty() && previews != null && previews.length() > 0) {
                JSONObject image = previews.optJSONObject(0);
                JSONObject source = image == null ? null : image.optJSONObject("source");
                if (source != null) {
                    String imageUrl = decodeHtml(source.optString("u", ""));
                    addImage(result, imageUrl, imageUrl, result.title,
                            source.optInt("x", 0), source.optInt("y", 0), "",
                            "https://www.reddit.com/");
                }
            }
        }
    }

    private static JSONObject redditPost(Object parsed) {
        try {
            JSONArray root = parsed instanceof JSONArray ? (JSONArray) parsed : null;
            if (root == null) return null;
            JSONObject listing = root.optJSONObject(0);
            if (listing == null) return null;
            JSONObject data = listing.optJSONObject("data");
            if (data == null) return null;
            JSONArray children = data.optJSONArray("children");
            if (children == null || children.length() == 0) return null;
            JSONObject child = children.optJSONObject(0);
            return child == null ? null : child.optJSONObject("data");
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Pinterest
    // ------------------------------------------------------------------

    private static void extractPinterest(String url, String cookiesPath, Result result)
            throws IOException {
        String html = fetchText(url, cookiesPath, "https://www.pinterest.com/");
        String pageTitle = pageTitle(html);
        List<String> images = new ArrayList<>();
        String title = "";

        Matcher m = JSON_LD.matcher(html);
        while (m.find()) {
            String raw = decodeHtml(m.group(1));
            Object parsed = parseJson(raw);
            if (!(parsed instanceof JSONObject)) continue;
            JSONObject object = (JSONObject) parsed;
            String type = object.optString("@type", "");
            if (type.contains("VideoObject")) continue;
            if (title.isEmpty()) {
                title = firstNonEmpty(object.optString("headline", ""),
                        object.optString("name", ""),
                        object.optString("description", ""));
            }
            collectJsonImages(object.opt("image"), images);
        }

        if (images.isEmpty()) {
            images.addAll(metaImages(html));
        }
        for (String imageUrl : images) {
            String original = pinterestOriginal(imageUrl);
            if (original.isEmpty()) continue;
            addImage(result, original, imageUrl, firstNonEmpty(title, pageTitle),
                    0, 0, "jpg", "https://www.pinterest.com/");
        }
        if (result.title == null || result.title.trim().isEmpty()) {
            result.title = firstNonEmpty(title, pageTitle, result.title);
        }
    }

    private static String pinterestOriginal(String url) {
        String clean = cleanUrl(url);
        if (clean.isEmpty()) return "";
        clean = clean.replace("/236x/", "/originals/")
                .replace("/474x/", "/originals/")
                .replace("/564x/", "/originals/")
                .replace("/736x/", "/originals/")
                .replace("/1200x/", "/originals/");
        return clean;
    }

    private static boolean isPinterestBoard(String url) {
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        return lower.contains("/pin/") == false;
    }

    private static boolean isFacebookAlbum(String url) {
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        return lower.contains("/media/set/") || lower.contains("/photos/")
                || lower.contains("photo.php") || lower.contains("/album");
    }

    // ------------------------------------------------------------------
    // Instagram
    // ------------------------------------------------------------------

    private static void extractInstagram(String url, String cookiesPath, Result result)
            throws IOException {
        String html = fetchText(url, cookiesPath, "https://www.instagram.com/");
        result.title = firstNonEmpty(pageTitle(html), result.title);
        // Instagram embeds carousel images in several JSON shapes.  Extract the
        // escaped CDN URLs and reject avatars and tiny previews. Duplicates at
        // different sizes are resolved later, keeping the largest variant.
        Matcher m = Pattern.compile(
                "https?:\\\\?/\\\\?/[^\"'\\s]*(?:cdninstagram|fbcdn)\\.com[^\"'\\s]*",
                Pattern.CASE_INSENSITIVE).matcher(html);
        while (m.find()) {
            String raw = decodeEscaped(m.group());
            if (raw.isEmpty()) continue;
            String lower = raw.toLowerCase(Locale.ROOT);
            if (lower.contains("profile_pic") || lower.contains("/s100x100/")
                    || lower.contains("/s150x150/") || lower.contains("/s320x320/")) {
                continue;
            }
            int size = instagramUrlSize(raw);
            if (size > 0 && size < 400) continue;
            if (!isImageExtension(extensionFromUrl(raw))) continue;
            addImage(result, raw, raw, result.title, 0, 0, "",
                    "https://www.instagram.com/");
        }
        if (result.entries.isEmpty()) {
            for (String image : metaImages(html)) {
                if (!image.contains("cdninstagram") && !image.contains("fbcdn")) continue;
                addImage(result, image, image, result.title, 0, 0, "",
                        "https://www.instagram.com/");
            }
        }
    }

    private static int instagramUrlSize(String url) {
        Matcher m = Pattern.compile("s(\\d{2,5})x(\\d{2,5})").matcher(url);
        int size = 0;
        while (m.find()) {
            try {
                size = Math.max(size, Math.max(Integer.parseInt(m.group(1)),
                        Integer.parseInt(m.group(2))));
            } catch (NumberFormatException ignored) {
            }
        }
        return size;
    }

    // ------------------------------------------------------------------
    // Facebook
    // ------------------------------------------------------------------

    private static void extractFacebook(String url, String cookiesPath, Result result)
            throws IOException {
        String html = fetchText(url, cookiesPath, "https://www.facebook.com/");
        result.title = firstNonEmpty(pageTitle(html), result.title);
        List<String> images = new ArrayList<>();
        images.addAll(metaImages(html));

        // Facebook exposes photo URLs inside large JSON blobs using escaped
        // slashes.  The album page contains every photo, so collect them and
        // filter obvious chrome (emoji, sprites, tiny profile images).
        Matcher m = Pattern.compile(
                "https?:\\\\?/\\\\?/[^\"'\\s]*scontent[^\"'\\s]*",
                Pattern.CASE_INSENSITIVE).matcher(html);
        while (m.find()) {
            String raw = decodeEscaped(m.group());
            String lower = raw.toLowerCase(Locale.ROOT);
            if (lower.contains("emoji") || lower.contains("rsrc.php")
                    || lower.contains("static.xx") || lower.contains("safe_image")
                    || lower.contains("p50x50") || lower.contains("p64x64")
                    || lower.contains("s40x40") || lower.contains("/t39.30808-1/")
                    || lower.contains("cp0") || lower.contains("c0.0.")) {
                continue;
            }
            if (lower.contains("_s.jpg") || lower.contains("_q.jpg")) continue;
            images.add(raw);
        }

        for (String imageUrl : images) {
            String clean = decodeEscaped(imageUrl);
            if (clean.isEmpty()) continue;
            addImage(result, clean, clean, result.title, 0, 0, "jpg",
                    "https://www.facebook.com/");
        }
    }

    // ------------------------------------------------------------------
    // Generic pages
    // ------------------------------------------------------------------

    private static void extractGeneric(String url, String cookiesPath, Result result) {
        String html;
        try {
            html = fetchText(url, cookiesPath, refererFor(url));
        } catch (Throwable t) {
            return;
        }
        String localized = html.toLowerCase(Locale.ROOT);
        if (localized.contains("<img") || localized.contains("og:image")) {
            result.title = firstNonEmpty(pageTitle(html), result.title);
            List<String> images = new ArrayList<>();
            Matcher m = JSON_LD.matcher(html);
            while (m.find()) {
                Object parsed = parseJson(decodeHtml(m.group(1)));
                if (parsed != null) collectAnyJsonImages(parsed, images);
            }
            images.addAll(metaImages(html));
            for (String imageUrl : images) {
                String clean = cleanUrl(imageUrl);
                if (clean.isEmpty()) continue;
                addImage(result, clean, clean, result.title, 0, 0,
                        extensionFromUrl(clean), refererFor(url));
            }
        }
    }

    // ------------------------------------------------------------------
    // Shared extraction helpers
    // ------------------------------------------------------------------

    private static void addImage(Result result, String imageUrl, String thumbUrl,
                                 String title, int width, int height, String format,
                                 String referer) {
        String clean = cleanUrl(imageUrl);
        if (clean.isEmpty() || !clean.startsWith("http")) return;
        PlaylistEntry entry = new PlaylistEntry();
        entry.title = title == null ? "" : title.trim();
        entry.image = true;
        entry.imageUrl = clean;
        entry.thumbUrl = cleanUrl(thumbUrl).isEmpty() ? clean : cleanUrl(thumbUrl);
        entry.width = Math.max(0, width);
        entry.height = Math.max(0, height);
        entry.format = format == null || format.isEmpty()
                ? extensionFromUrl(clean) : format;
        entry.referer = referer == null ? "" : referer;
        entry.url = "";
        result.entries.add(entry);
    }

    private static String refererFor(String platform, String imageUrl) {
        String p = platform == null ? "" : platform;
        if ("Instagram".equals(p)) return "https://www.instagram.com/";
        if ("Facebook".equals(p)) return "https://www.facebook.com/";
        if ("Reddit".equals(p)) return "https://www.reddit.com/";
        if ("TikTok".equals(p)) return "https://www.tiktok.com/";
        if ("Pinterest".equals(p)) return "https://www.pinterest.com/";
        if ("X".equals(p) || "Twitter".equals(p)) return "https://x.com/";
        return refererFor(imageUrl);
    }

    private static String refererFor(String imageUrl) {
        String lower = imageUrl == null ? "" : imageUrl.toLowerCase(Locale.ROOT);
        if (lower.contains("cdninstagram") || lower.contains("instagram")) {
            return "https://www.instagram.com/";
        }
        if (lower.contains("fbcdn") || lower.contains("facebook")) {
            return "https://www.facebook.com/";
        }
        if (lower.contains("pinimg")) return "https://www.pinterest.com/";
        if (lower.contains("twimg")) return "https://x.com/";
        if (lower.contains("redd.it") || lower.contains("reddit")) {
            return "https://www.reddit.com/";
        }
        if (lower.contains("tiktok")) return "https://www.tiktok.com/";
        return "";
    }

    private static String titleFromFileName(String url) {
        String name = fileNameFromUrl(url);
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name.trim().isEmpty() ? "Image" : name.trim();
    }

    private static void collectJsonImages(Object value, List<String> out) {
        if (value == null) return;
        if (value instanceof String) {
            String s = (String) value;
            if (s.startsWith("http")) out.add(s);
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                collectJsonImages(array.opt(i), out);
            }
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            collectJsonImages(object.opt("url"), out);
            collectJsonImages(object.opt("contentUrl"), out);
            collectJsonImages(object.opt("thumbnailUrl"), out);
        }
    }

    private static void collectAnyJsonImages(Object node, List<String> out) {
        if (node == null) return;
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            String type = object.optString("@type", "");
            if (!type.contains("VideoObject")) {
                collectJsonImages(object.opt("image"), out);
                collectJsonImages(object.opt("thumbnailUrl"), out);
            }
            collectJsonImages(object.opt("primaryImageOfPage"), out);
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object child = object.opt(key);
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectAnyJsonImages(child, out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                collectAnyJsonImages(array.opt(i), out);
            }
        }
    }

    private static List<String> metaImages(String html) {
        List<String> out = new ArrayList<>();
        String image = "";
        String width = "";
        String height = "";
        Matcher tag = META_TAG.matcher(html);
        while (tag.find()) {
            String raw = tag.group();
            String property = "";
            String content = "";
            Matcher attr = ATTR.matcher(raw);
            while (attr.find()) {
                String name = attr.group(1).toLowerCase(Locale.ROOT);
                String value = attr.group(2) != null ? attr.group(2) : attr.group(3);
                if ("property".equals(name) || "name".equals(name) || "itemprop".equals(name)) {
                    property = value == null ? "" : value.toLowerCase(Locale.ROOT);
                } else if ("content".equals(name)) {
                    content = value == null ? "" : value;
                }
            }
            if (property.equals("og:image") || property.equals("og:image:url")
                    || property.equals("twitter:image") || property.equals("twitter:image:src")
                    || property.equals("image")) {
                if (image.isEmpty()) image = content;
            } else if (property.equals("og:image:width")) {
                width = content;
            } else if (property.equals("og:image:height")) {
                height = content;
            }
        }
        if (!image.isEmpty()) out.add(image);
        return out;
    }

    private static String pageTitle(String html) {
        if (html == null) return "";
        Matcher meta = Pattern.compile(
                "<meta[^>]+(?:property|name)=[\"']og:title[\"'][^>]+content=[\"']([^\"']*)",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        if (meta.find()) return decodeHtml(meta.group(1)).trim();
        Matcher title = Pattern.compile("<title[^>]*>(.*?)</title>",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        if (title.find()) return decodeHtml(title.group(1)).trim();
        return "";
    }

    private static JSONObject findObjectWithKey(Object node, String key) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            if (object.has(key)) return object;
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                Object child = object.opt(keys.next());
                JSONObject found = findObjectWithKey(child, key);
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                JSONObject found = findObjectWithKey(array.opt(i), key);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Object parseJson(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        try {
            if (text.startsWith("[")) return new JSONArray(text);
            return new JSONObject(text);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String extractJsonAfter(String html, int at) {
        int start = html.indexOf('{', at);
        if (start < 0) return null;
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < html.length(); i++) {
            char c = html.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') inString = true;
            else if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return html.substring(start, i + 1);
            }
        }
        return null;
    }

    private static String urlOf(Object value) {
        if (value == null) return "";
        if (value instanceof String) return cleanUrl((String) value);
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                String url = urlOf(array.opt(i));
                if (!url.isEmpty()) return url;
            }
            return "";
        }
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            String[] keys = {"url", "src", "imageUrl", "imageURL", "displayUrl",
                    "contentUrl", "urlList"};
            for (String key : keys) {
                String url = urlOf(object.opt(key));
                if (!url.isEmpty()) return url;
            }
        }
        return "";
    }

    public static Probe probeImage(String url, String cookiesPath, String referer) {
        Probe probe = new Probe();
        try {
            HttpURLConnection conn = open(url, cookiesPath, referer);
            conn.setRequestMethod("HEAD");
            int code = conn.getResponseCode();
            String type = conn.getContentType();
            if (code >= 200 && code < 400 && type != null
                    && type.toLowerCase(Locale.ROOT).startsWith("image/")) {
                probe.contentType = type;
                probe.contentLength = conn.getContentLengthLong();
                probe.finalUrl = conn.getURL().toString();
                conn.disconnect();
                return probe;
            }
            conn.disconnect();
        } catch (Throwable ignored) {
        }

        try {
            HttpURLConnection conn = open(url, cookiesPath, referer);
            conn.setRequestProperty("Range", "bytes=0-0");
            int code = conn.getResponseCode();
            String type = conn.getContentType();
            if (code >= 200 && code < 300 && type != null
                    && type.toLowerCase(Locale.ROOT).startsWith("image/")) {
                probe.contentType = type;
                probe.contentLength = conn.getContentLengthLong();
                if (code == 206) {
                    String range = conn.getHeaderField("Content-Range");
                    if (range != null) {
                        int slash = range.lastIndexOf('/');
                        if (slash >= 0) {
                            try {
                                probe.contentLength = Long.parseLong(range.substring(slash + 1));
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                }
                probe.finalUrl = conn.getURL().toString();
            }
            conn.disconnect();
        } catch (Throwable ignored) {
        }
        return probe;
    }

    private static String fetchText(String url, String cookiesPath, String referer)
            throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = open(url, cookiesPath, referer);
            conn.setRequestProperty("Accept",
                    "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            String type = conn.getContentType();
            if (type != null && type.toLowerCase(Locale.ROOT).startsWith("image/")) {
                return "";
            }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (out.size() > MAX_HTML_BYTES) break;
                }
                return out.toString("UTF-8");
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static HttpURLConnection open(String url, String cookiesPath, String referer)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        conn.setRequestProperty("Accept-Encoding", "identity");
        if (referer != null && !referer.isEmpty()) {
            conn.setRequestProperty("Referer", referer);
        }
        String cookies = cookieHeader(cookiesPath, conn.getURL());
        if (!cookies.isEmpty()) conn.setRequestProperty("Cookie", cookies);
        return conn;
    }

    private static String cookieHeader(String cookiesPath, URL url) {
        if (cookiesPath == null || cookiesPath.isEmpty() || url == null) return "";
        File file = new File(cookiesPath);
        if (!file.isFile()) return "";
        String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        StringBuilder header = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("#HttpOnly_")) {
                    line = line.substring("#HttpOnly_".length());
                } else if (line.startsWith("#") || line.trim().isEmpty()) {
                    continue;
                }
                String[] parts = line.split("\t");
                if (parts.length < 7) continue;
                String domain = parts[0].trim().toLowerCase(Locale.ROOT);
                if (domain.startsWith(".")) domain = domain.substring(1);
                if (host.isEmpty() || domain.isEmpty()) continue;
                if (!host.equals(domain) && !host.endsWith("." + domain)) continue;
                String name = parts[5];
                String value = parts[6];
                if (name == null || name.isEmpty()) continue;
                if (header.length() > 0) header.append("; ");
                header.append(name).append('=').append(value);
                if (header.length() > 6000) break;
            }
        } catch (Throwable ignored) {
        }
        return header.toString();
    }

    private static String cleanUrl(String raw) {
        if (raw == null) return "";
        String url = decodeEscaped(raw).trim();
        if (url.startsWith("//")) url = "https:" + url;
        if (url.endsWith("\\")) url = url.substring(0, url.length() - 1);
        url = url.replace("&amp;", "&");
        if (!url.startsWith("http")) return "";
        return url;
    }

    private static String decodeEscaped(String raw) {
        if (raw == null) return "";
        return raw.replace("\\/", "/")
                .replace("\\u0025", "%")
                .replace("\\u0026", "&")
                .replace("\\u003d", "=")
                .replace("\\u003a", ":")
                .replace("\\u002F", "/")
                .replace("\\u002f", "/");
    }

    private static String decodeHtml(String raw) {
        if (raw == null) return "";
        String value = raw.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
        // JSON strings inside scripts often use escaped slashes and unicode.
        return decodeEscaped(value);
    }

    private static String imageKey(String url) {
        String clean = cleanUrl(url);
        if (clean.isEmpty()) return "";
        try {
            URI uri = new URI(clean);
            String path = uri.getPath();
            if (path == null || path.isEmpty()) return clean;
            return path.toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            int cut = clean.indexOf('?');
            return (cut >= 0 ? clean.substring(0, cut) : clean).toLowerCase(Locale.ROOT);
        }
    }

    private static String firstNonEmpty(String... values) {
        if (values == null) return "";
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return "";
    }

    private static boolean isImageExtension(String ext) {
        String e = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        return "jpg".equals(e) || "jpeg".equals(e) || "png".equals(e)
                || "webp".equals(e) || "avif".equals(e) || "heic".equals(e)
                || "heif".equals(e) || "gif".equals(e) || "bmp".equals(e);
    }
}
