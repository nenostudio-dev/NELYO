// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.extractors;

import android.content.Context;
import android.net.Uri;

import com.nenostudio.nelyo.downloads.YtdlpRequestBuilder;
import com.nenostudio.nelyo.models.AudioTrack;
import com.nenostudio.nelyo.models.PlaylistEntry;
import com.nenostudio.nelyo.models.QualityOptions;
import com.nenostudio.nelyo.models.ScanResult;
import com.nenostudio.nelyo.utils.MediaUrlUtils;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scans video, playlist, and photo-post links using yt-dlp and ImageExtractor
 * off the main thread, returning a structured {@link ScanResult}.
 */
public final class LinkScanner {

    public interface CookieProvider {
        String get();
    }

    public interface Logger {
        void log(String message);
    }

    private final Context context;
    private final CookieProvider cookieProvider;
    private final Logger logger;

    public LinkScanner(Context context, CookieProvider cookieProvider, Logger logger) {
        this.context = context.getApplicationContext();
        this.cookieProvider = cookieProvider;
        this.logger = logger;
    }

    private List<AudioTrack> parseAudioTracks(JSONObject info) {
        Map<String, AudioTrack> best = new LinkedHashMap<>();
        JSONArray formats = info.optJSONArray("formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                String acodec = f.optString("acodec", "none");
                String vcodec = f.optString("vcodec", "none");
                if (acodec.isEmpty() || "none".equals(acodec)) continue;
                if (!vcodec.isEmpty() && !"none".equals(vcodec)) continue;

                String fid = f.optString("format_id", "");
                if (fid.isEmpty()) continue;
                String lang = f.optString("language", "");
                if (lang.isEmpty()) lang = "original";
                lang = lang.toLowerCase(Locale.ROOT);

                AudioTrack t = new AudioTrack();
                t.lang = lang;
                t.fid = fid;
                t.ext = f.optString("ext", "");
                t.note = f.optString("format_note", "");
                t.abr = f.optDouble("abr", 0);
                if (t.abr <= 0) t.abr = f.optDouble("tbr", 0);

                AudioTrack cur = best.get(lang);
                if (cur == null || t.abr > cur.abr) best.put(lang, t);
            }
        }
        List<AudioTrack> found = new ArrayList<>(best.values());
        Collections.sort(found, (a, b) -> Double.compare(b.abr, a.abr));
        return found;
    }

    private JSONObject parseInfoJson(String raw) throws Exception {
        if (raw == null) throw new Exception("Empty output from yt-dlp");
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new Exception("Could not parse yt-dlp JSON: " + raw.substring(0,
                    Math.min(raw.length(), 200)));
        }
        return new JSONObject(raw.substring(start, end + 1));
    }


    public ScanResult collectScan(String url, boolean detectPlaylists) throws Exception {
        // A direct bitmap link is not something yt-dlp can download. Detect it
        // before invoking the engine so a pasted .jpg/.png opens as a photo.
        if (ImageExtractor.looksLikeImageUrl(url)) {
            ImageExtractor.Result images = ImageExtractor.direct(url, cookieProvider.get());
            return imageOnlyScanResult(url, images);
        }

        // yt-dlp rejects /photo/ links even though TikTok's mobile page embeds
        // the complete slideshow. Read it directly so the scan succeeds without
        // waiting for an "unsupported URL" error and losing the sound metadata.
        if (ImageExtractor.isTikTokPhotoUrl(url)) {
            try {
                ImageExtractor.Result images = ImageExtractor.extract(url, "TikTok",
                        cookieProvider.get(), false, null);
                if (!images.entries.isEmpty()) {
                    logger.log("TikTok photo post: " + images.entries.size()
                            + " photo(s)" + (images.audioUrl.isEmpty()
                            ? "" : " + original sound"));
                    return imageOnlyScanResult(url, images);
                }
            } catch (Throwable t) {
                logger.log("TikTok photo parser: "
                        + (t.getMessage() == null ? t.toString() : t.getMessage()));
            }
        }

        final boolean instagram = "Instagram".equals(MediaUrlUtils.detectPlatform(url));
        YoutubeDLRequest req = new YoutubeDLRequest(url);
        YtdlpRequestBuilder.applyCacheDir(context, req);
        req.addOption("--dump-single-json");
        req.addOption("--skip-download");
        req.addOption("--no-warnings");
        req.addOption("--flat-playlist");
        if (!detectPlaylists && !instagram) req.addOption("--no-playlist");
        if (instagram) {
            // Photo posts have no formats at all. Without this flag yt-dlp
            // aborts before printing the metadata we need for their image URLs.
            req.addOption("--ignore-no-formats-error");
        }
        String cookieArg = cookieProvider.get();
        if (cookieArg != null) {
            req.addOption("--cookies", cookieArg);
        }
        YoutubeDLResponse resp;
        try {
            resp = YoutubeDL.getInstance().execute(req, null);
        } catch (Throwable firstError) {
            if (!ScanErrorFormatter.isUnsupportedUrlError(firstError.getMessage())) throw firstError;
            // No dedicated extractor matched this host. yt-dlp's generic
            // extractor can still read standard players, embeds and direct
            // media on many smaller sites, so give it one chance before the
            // scan is reported as unsupported.
            logger.log("No dedicated extractor — retrying with the generic extractor.");
            req.addOption("--force-generic-extractor");
            resp = YoutubeDL.getInstance().execute(req, null);
        }
        JSONObject info = parseInfoJson(resp.getOut());

        ScanResult result = new ScanResult();
        result.platform = MediaUrlUtils.detectPlatform(url);
        JSONArray entries = info.optJSONArray("entries");
        // Instagram carousels are posts, not playlists: always expose every
        // slide so photo carousels work even when playlist detection is off.
        boolean playlist = (detectPlaylists || instagram)
                && entries != null && entries.length() > 0
                && !"video".equals(info.optString("_type", ""));

        if (playlist) {
            fillPlaylistInfo(result, info);
            if (result.entries.isEmpty()) {
                throw new Exception("This playlist has no downloadable videos");
            }
            result.imageOnly = result.imageCount > 0 && result.videoEntries == 0;
            // Playlist metadata is flat, so inspect the first real video once to
            // discover the real resolutions and audio languages. Image-only
            // carousels have nothing to inspect.
            PlaylistEntry firstVideo = null;
            for (PlaylistEntry candidate : result.entries) {
                if (!candidate.image) {
                    firstVideo = candidate;
                    break;
                }
            }
            if (firstVideo != null) {
                try {
                    JSONObject first = fetchVideoInfo(firstVideo.url, firstVideo.playlistItem);
                    fillVideoDetails(result, first, true);
                    if (result.thumbnail == null || result.thumbnail.isEmpty()) {
                        result.thumbnail = extractThumbnail(first);
                    }
                } catch (Throwable t) {
                    logger.log("Playlist: could not read formats from the first video ("
                            + (t.getMessage() == null ? t.toString() : t.getMessage())
                            + "). Best quality will be used.");
                }
            }
            if (result.videoEntries == 0 && result.imageCount == 0) {
                throw new Exception("There is no video in this post");
            }
            logger.log("Playlist detected: " + result.title + " ("
                    + result.videoEntries + " video(s), " + result.imageCount
                    + " photo(s))");
        } else {
            fillVideoDetails(result, info, false);
            if (result.videoFormats == 0 && isImageInfo(info)) {
                String imageUrl = pickImageUrl(info);
                PlaylistEntry photo = new PlaylistEntry();
                photo.index = 1;
                photo.title = imageTitle(result.title);
                photo.url = url;
                photo.uploader = result.uploader;
                photo.image = true;
                photo.imageUrl = imageUrl;
                photo.thumbUrl = imageUrl;
                JSONObject best = bestImageInfo(info);
                if (best != null) {
                    photo.width = best.optInt("width", 0);
                    photo.height = best.optInt("height", 0);
                }
                photo.format = ImageExtractor.extensionFromUrl(imageUrl);
                photo.referer = result.platform.equals("Instagram")
                        ? "https://www.instagram.com/" : "";
                result.entries.add(photo);
                result.imageCount = 1;
                result.imageOnly = true;
                String preview = pickSmallImageUrl(info);
                result.thumbnail = preview.isEmpty() ? imageUrl : preview;
            }
            if (result.videoFormats == 0 && result.imageCount == 0) {
                throw new Exception("No video formats found!");
            }
        }

        // yt-dlp only reports one thumbnail per post. Fill in the remaining
        // photos for platforms whose galleries live outside its video model.
        maybeMergePlatformImages(url, result, cookieArg);

        if (result.imageOnly) {
            result.title = imageTitle(result.title);
        }
        if (result.title == null || result.title.trim().isEmpty()) {
            result.title = "Untitled";
        }
        return result;
    }

    /** Converts an {@link ImageExtractor.Result} into the existing scan shape. */
    private ScanResult imageOnlyScanResult(String url, ImageExtractor.Result images) {
        ScanResult result = new ScanResult();
        result.platform = MediaUrlUtils.detectPlatform(url);
        result.title = images.title == null || images.title.trim().isEmpty()
                ? "Photos" : images.title.trim();
        result.uploader = images.uploader == null ? "" : images.uploader;
        result.thumbnail = images.thumbnail == null ? "" : images.thumbnail;
        result.entries.addAll(images.entries);
        result.imageCount = result.entries.size();
        result.videoEntries = 0;
        result.videoFormats = 0;
        result.imageOnly = true;
        result.playlist = result.entries.size() > 1;
        result.imageAudioUrl = images.audioUrl == null ? "" : images.audioUrl;
        result.imageAudioTitle = images.audioTitle == null ? "" : images.audioTitle;
        result.imageAudioFormat = images.audioFormat == null ? "" : images.audioFormat;
        result.imageAudioDuration = images.audioDuration;
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            for (PlaylistEntry entry : result.entries) {
                if (entry.thumbUrl != null && !entry.thumbUrl.isEmpty()) {
                    result.thumbnail = entry.thumbUrl;
                    break;
                }
            }
        }
        if (result.title == null || result.title.trim().isEmpty()) {
            result.title = "Photo";
        }
        return result;
    }

    /** Last-chance image extraction after yt-dlp says there is no video. */
    public ScanResult tryFallbackImages(String url) {
        String platform = MediaUrlUtils.detectPlatform(url);
        String cookies = cookieProvider.get();
        boolean capable = "TikTok".equals(platform) || "Reddit".equals(platform)
                || "X".equals(platform) || "Twitter".equals(platform)
                || "Pinterest".equals(platform) || "Facebook".equals(platform)
                || "Instagram".equals(platform);
        try {
            if (ImageExtractor.looksLikeImageUrl(url)) {
                ImageExtractor.Result direct = ImageExtractor.direct(url, cookies);
                if (!direct.entries.isEmpty()) return imageOnlyScanResult(url, direct);
            }
            ImageExtractor.Probe probe = ImageExtractor.probeImage(url, cookies, "");
            if (probe.contentType != null
                    && probe.contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
                ImageExtractor.Result direct = ImageExtractor.direct(url, cookies);
                if (!direct.entries.isEmpty()) return imageOnlyScanResult(url, direct);
            }
            if (!capable) return null;
            ImageExtractor.Result images = ImageExtractor.extract(
                    url, platform, cookies, false, null);
            return images.entries.isEmpty() ? null : imageOnlyScanResult(url, images);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void maybeMergePlatformImages(String url, ScanResult result, String cookieArg) {
        String platform = result.platform == null ? "" : result.platform;
        boolean capable = "TikTok".equals(platform) || "Reddit".equals(platform)
                || "X".equals(platform) || "Twitter".equals(platform)
                || "Pinterest".equals(platform) || "Facebook".equals(platform)
                || "Instagram".equals(platform);
        if (!capable) return;
        boolean hasVideo = result.videoFormats > 0 || result.videoEntries > 0;
        // Instagram photos already come from yt-dlp's carousel entries. For a
        // video-only post the page's CDN thumbnails are covers, not extra
        // photos, so they must not be added to the gallery.
        if ("Instagram".equals(platform) && (result.imageCount > 0 || hasVideo)) return;
        ImageExtractor.Result images = ImageExtractor.extract(
                url, platform, cookieArg, hasVideo, result.title);
        if (images == null || images.entries.isEmpty()) return;

        java.util.Set<String> existing = new java.util.HashSet<>();
        for (PlaylistEntry entry : result.entries) {
            if (entry.image && entry.imageUrl != null) {
                existing.add(imageKey(entry.imageUrl));
            }
        }
        int added = 0;
        for (PlaylistEntry entry : images.entries) {
            if (entry.imageUrl == null || entry.imageUrl.isEmpty()) continue;
            if (!existing.add(imageKey(entry.imageUrl))) continue;
            result.entries.add(entry);
            result.imageCount++;
            added++;
        }
        if (!hasVideo && !images.audioUrl.isEmpty()) {
            result.imageAudioUrl = images.audioUrl;
            result.imageAudioTitle = images.audioTitle;
            result.imageAudioFormat = images.audioFormat;
            result.imageAudioDuration = images.audioDuration;
        }
        if (added == 0) return;
        boolean video = result.videoFormats > 0 || result.videoEntries > 0;
        result.imageOnly = !video && result.imageCount > 0;
        if (result.entries.size() > 1) result.playlist = true;
        if (result.imageOnly) {
            result.title = imageTitle(result.title);
            result.videoFormats = 0;
        }
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            result.thumbnail = images.thumbnail;
        }
        logger.log("Image gallery: added " + added + " photo(s) from "
                + (platform.isEmpty() ? "this link" : platform));
    }

    private static String imageKey(String url) {
        if (url == null) return "";
        String clean = url;
        int cut = clean.indexOf('?');
        if (cut >= 0) clean = clean.substring(0, cut);
        cut = clean.indexOf('#');
        if (cut >= 0) clean = clean.substring(0, cut);
        return clean.toLowerCase(Locale.ROOT);
    }

    /** One detailed (non-flat) extraction used for the first playlist entry. */
    private JSONObject fetchVideoInfo(String videoUrl) throws Exception {
        return fetchVideoInfo(videoUrl, 0);
    }

    private JSONObject fetchVideoInfo(String videoUrl, int playlistItem) throws Exception {
        YoutubeDLRequest req = new YoutubeDLRequest(videoUrl);
        YtdlpRequestBuilder.applyCacheDir(context, req);
        req.addOption("--dump-single-json");
        req.addOption("--skip-download");
        req.addOption("--no-warnings");
        req.addOption("--no-playlist");
        if (playlistItem > 0) {
            req.addOption("--playlist-items", String.valueOf(playlistItem));
        }
        String cookieArg = cookieProvider.get();
        if (cookieArg != null) {
            req.addOption("--cookies", cookieArg);
        }
        YoutubeDLResponse resp = YoutubeDL.getInstance().execute(req, null);
        return parseInfoJson(resp.getOut());
    }

    private void fillPlaylistInfo(ScanResult result, JSONObject info) {
        result.playlist = true;
        final boolean instagram = "Instagram".equals(result.platform);
        result.title = info.optString("title", "Playlist");
        if (result.title.trim().isEmpty()) result.title = "Playlist";
        result.uploader = info.optString("uploader", "");
        result.thumbnail = extractThumbnail(info);
        String preview = pickSmallImageUrl(info);
        if (!preview.isEmpty()) result.thumbnail = preview;
        JSONArray entries = info.optJSONArray("entries");
        long totalDuration = 0;
        int sequential = 1;
        if (entries != null) {
            for (int i = 0; i < entries.length(); i++) {
                JSONObject e = entries.optJSONObject(i);
                if (e == null) continue;
                PlaylistEntry entry = new PlaylistEntry();
                entry.index = e.optInt("playlist_index", sequential);
                if (entry.index <= 0) entry.index = sequential;
                sequential++;
                if (instagram) entry.playlistItem = entry.index;
                entry.title = e.optString("title", "Untitled");
                if (entry.title == null || entry.title.trim().isEmpty()) {
                    entry.title = "Untitled";
                }
                entry.duration = e.optInt("duration", 0);
                entry.uploader = e.optString("uploader", "");
                if (entry.uploader == null || entry.uploader.trim().isEmpty()) {
                    entry.uploader = e.optString("channel", "");
                }
                if (entry.uploader == null) entry.uploader = "";
                entry.thumbUrl = pickPlaylistThumbnail(e);

                String entryUrl = e.optString("webpage_url", "");
                if (!entryUrl.startsWith("http")) entryUrl = e.optString("url", "");
                if (!entryUrl.startsWith("http")) {
                    String id = e.optString("id", "");
                    if ("YouTube".equals(result.platform) && !id.isEmpty()) {
                        entryUrl = "https://www.youtube.com/watch?v=" + id;
                    }
                }
                if (!entryUrl.startsWith("http")) {
                    entryUrl = info.optString("webpage_url", "");
                }

                // Instagram carousels mix videos and photos. Photos have no
                // formats at all, but their largest thumbnail is the full image.
                if (instagram && countVideoFormats(e) == 0) {
                    if (!isImageInfo(e)) continue;
                    String imageUrl = pickImageUrl(e);
                    if (imageUrl.isEmpty()) continue;
                    entry.image = true;
                    entry.imageUrl = imageUrl;
                    entry.url = entryUrl;
                    entry.title = "Photo " + entry.index;
                    entry.format = ImageExtractor.extensionFromUrl(imageUrl);
                    entry.referer = "https://www.instagram.com/";
                    if (entry.thumbUrl == null || entry.thumbUrl.isEmpty()) {
                        entry.thumbUrl = imageUrl;
                    }
                    result.entries.add(entry);
                    result.imageCount++;
                    continue;
                }

                if (!entryUrl.startsWith("http")) continue;
                entry.url = entryUrl;
                if ((entry.thumbUrl == null || entry.thumbUrl.isEmpty())
                        && "YouTube".equals(result.platform)) {
                    entry.thumbUrl = youtubeThumbnail(entryUrl);
                }
                result.entries.add(entry);
                result.videoEntries++;
                totalDuration += Math.max(0, entry.duration);
            }
        }
        result.duration = (int) Math.min(Integer.MAX_VALUE, totalDuration);
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            for (PlaylistEntry entry : result.entries) {
                if (entry.thumbUrl != null && !entry.thumbUrl.isEmpty()) {
                    result.thumbnail = entry.thumbUrl;
                    break;
                }
            }
        }
        if ((result.thumbnail == null || result.thumbnail.isEmpty())
                && !result.entries.isEmpty()) {
            result.thumbnail = youtubeThumbnail(result.entries.get(0).url);
        }
    }

    private void fillVideoDetails(ScanResult result, JSONObject info, boolean keepTitle) {
        String title = info.optString("title", "Untitled");
        if (!keepTitle) {
            result.title = title;
            result.duration = info.optInt("duration", 0);
            result.uploader = info.optString("uploader", "");
        }
        if (result.uploader == null || result.uploader.isEmpty()) {
            result.uploader = info.optString("uploader", "");
        }
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            result.thumbnail = extractThumbnail(info);
        }

        result.tracks.clear();
        result.tracks.addAll(parseAudioTracks(info));

        JSONArray formats = info.optJSONArray("formats");
        int videoCount = 0;
        int maxAudioKbps = 0;
        List<Integer> rawHeights = new ArrayList<>();
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                String vcodec = f.optString("vcodec", "");
                String acodec = f.optString("acodec", "");
                // Several HLS extractors (XVideos and similar) omit vcodec
                // entirely. A positive height is still proof of a video stream,
                // so never rely on vcodec alone: doing so made the scan report
                // "No video formats found!" even though the download worked.
                int height = f.optInt("height", 0);
                boolean vcodecVideo = !vcodec.isEmpty()
                        && !"none".equalsIgnoreCase(vcodec);
                boolean hasVideo = vcodecVideo || height > 0;
                boolean hasAudio = !acodec.isEmpty()
                        && !"none".equalsIgnoreCase(acodec);

                if (hasVideo) {
                    videoCount++;
                    if (height > 0) rawHeights.add(height);
                }
                if (hasAudio) {
                    double abr = f.optDouble("abr", 0);
                    if (abr <= 0 && !hasVideo) abr = f.optDouble("tbr", 0);
                    if (abr > 0) {
                        maxAudioKbps = Math.max(maxAudioKbps, (int) Math.round(abr));
                    }
                }
            }
        }
        for (AudioTrack t : result.tracks) {
            if (t.abr > 0) {
                maxAudioKbps = Math.max(maxAudioKbps, (int) Math.round(t.abr));
            }
        }
        // Some extractors expose a single top-level stream instead of formats.
        int topHeight = info.optInt("height", 0);
        if (topHeight > 0) {
            rawHeights.add(topHeight);
            if (videoCount == 0) videoCount = 1;
        }
        double topAbr = info.optDouble("abr", 0);
        if (topAbr > 0) {
            maxAudioKbps = Math.max(maxAudioKbps, (int) Math.round(topAbr));
        }

        result.videoFormats = videoCount;
        result.maxAudioKbps = maxAudioKbps;
        result.heights.clear();
        result.heights.addAll(QualityOptions.normalizeHeights(rawHeights));
    }

    /** Number of usable video streams in an info object. */
    private static int countVideoFormats(JSONObject info) {
        JSONArray formats = info.optJSONArray("formats");
        if (formats == null) return 0;
        int count = 0;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String vcodec = f.optString("vcodec", "");
            int height = f.optInt("height", 0);
            boolean vcodecVideo = !vcodec.isEmpty()
                    && !"none".equalsIgnoreCase(vcodec);
            // Height is authoritative when an extractor does not report a
            // codec at all (common for HLS playlists).
            if (vcodecVideo || height > 0) count++;
        }
        return count;
    }

    /**
     * A photo post has no formats and no media extension, but yt-dlp still
     * reports the photo itself through its thumbnail list.
     */
    private static boolean isImageInfo(JSONObject info) {
        if (countVideoFormats(info) > 0) return false;
        String ext = info.optString("ext", "").trim().toLowerCase(Locale.ROOT);
        if (!ext.isEmpty() && !isImageExtension(ext)) return false;
        return !pickImageUrl(info).isEmpty();
    }

    private static boolean isImageExtension(String ext) {
        return "jpg".equals(ext) || "jpeg".equals(ext) || "png".equals(ext)
                || "webp".equals(ext) || "avif".equals(ext) || "heic".equals(ext);
    }

    private static final Pattern IMAGE_SIZE_IN_STP =
            Pattern.compile("s(\\d{2,5})x(\\d{2,5})");

    /**
     * Instagram does not report thumbnail dimensions, but it encodes them in
     * the URL's {@code stp=...s480x480...} parameter. Returns 0 when unsized.
     */
    private static int imageUrlSize(String url) {
        String raw = url == null ? "" : url;
        String stp = "";
        int stpAt = raw.indexOf("stp=");
        if (stpAt >= 0) {
            int end = raw.indexOf('&', stpAt);
            stp = raw.substring(stpAt + 4, end < 0 ? raw.length() : end);
        }
        int size = 0;
        Matcher m = IMAGE_SIZE_IN_STP.matcher(stp);
        while (m.find()) {
            try {
                size = Math.max(size, Integer.parseInt(m.group(1)));
                size = Math.max(size, Integer.parseInt(m.group(2)));
            } catch (NumberFormatException ignored) { }
        }
        return size;
    }

    /** Instagram marks its full-resolution original by omitting a size suffix. */
    private static int imageScore(String url, JSONObject thumb) {
        int score = Math.max(thumb.optInt("width", 0), thumb.optInt("height", 0));
        int urlSize = imageUrlSize(url);
        score = Math.max(score, urlSize);
        if (urlSize == 0) score = Math.max(score, 100000);
        return score;
    }

    /**
     * Picks a mid-size thumbnail for list rows and the result card, so opening
     * a 12-photo carousel does not download twelve full-resolution originals
     * just to draw 108x61 dp previews.
     */
    private static String pickSmallImageUrl(JSONObject info) {
        JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) return "";
        String preferred = "";
        int preferredSize = Integer.MAX_VALUE;
        String largest = "";
        int largestSize = -1;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject t = thumbs.optJSONObject(i);
            if (t == null) continue;
            String url = t.optString("url", "");
            if (url.isEmpty()) continue;
            int size = Math.max(t.optInt("width", 0), t.optInt("height", 0));
            if (size <= 0) size = imageUrlSize(url);
            if (size <= 0) continue;
            if (size > largestSize) {
                largestSize = size;
                largest = url;
            }
            if (size >= 480 && size < preferredSize) {
                preferredSize = size;
                preferred = url;
            }
        }
        return preferred.isEmpty() ? largest : preferred;
    }

    /** Picks the largest photo URL, preferring Instagram's uncropped original. */
    private static String pickImageUrl(JSONObject info) {
        String best = "";
        int bestScore = -1;
        JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs != null) {
            for (int i = 0; i < thumbs.length(); i++) {
                JSONObject t = thumbs.optJSONObject(i);
                if (t == null) continue;
                String url = t.optString("url", "");
                if (url.isEmpty()) continue;
                int score = imageScore(url, t);
                if (score > bestScore) {
                    bestScore = score;
                    best = url;
                }
            }
        }
        String direct = info.optString("thumbnail", "");
        if (!direct.isEmpty()) {
            int score = imageScore(direct, new JSONObject());
            if (score > bestScore) best = direct;
        }
        return best;
    }

    /** Returns the thumbnail object that {@link #pickImageUrl} selects. */
    private static JSONObject bestImageInfo(JSONObject info) {
        JSONObject best = null;
        int bestScore = -1;
        JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs != null) {
            for (int i = 0; i < thumbs.length(); i++) {
                JSONObject t = thumbs.optJSONObject(i);
                if (t == null) continue;
                String url = t.optString("url", "");
                if (url.isEmpty()) continue;
                int score = imageScore(url, t);
                if (score > bestScore) {
                    bestScore = score;
                    best = t;
                }
            }
        }
        return best;
    }

    /** Photo posts are occasionally titled "Video by …" by the extractor. */
    private static String imageTitle(String raw) {
        if (raw == null) return "Photo";
        String title = raw.trim();
        if (title.startsWith("Video by ")) {
            return "Photo by " + title.substring("Video by ".length());
        }
        return title.isEmpty() ? "Photo" : title;
    }

    private static String extractThumbnail(JSONObject info) {
        String direct = info.optString("thumbnail", "");
        if (direct != null && !direct.isEmpty()) return direct;
        JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) return "";
        String best = "";
        int bestWidth = -1;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject t = thumbs.optJSONObject(i);
            if (t == null) continue;
            String u = t.optString("url", "");
            if (u.isEmpty()) continue;
            int width = t.optInt("width", 0);
            if (width >= bestWidth) {
                bestWidth = width;
                best = u;
            }
        }
        return best;
    }

    /**
     * Picks a small thumbnail for the playlist rows. 320-480 px wide images
     * look sharp at 108x61 dp without downloading the full-size artwork for
     * every row.
     */
    private static String pickPlaylistThumbnail(JSONObject entry) {
        String small = pickSmallImageUrl(entry);
        if (!small.isEmpty()) return small;
        String direct = entry.optString("thumbnail", "");
        if (direct != null && !direct.trim().isEmpty()) return direct;
        return "";
    }

    private static String youtubeThumbnail(String videoUrl) {
        if (videoUrl == null) return "";
        Matcher m = Pattern.compile("[?&]v=([A-Za-z0-9_-]{6,})").matcher(videoUrl);
        if (m.find()) {
            return "https://i.ytimg.com/vi/" + m.group(1) + "/hqdefault.jpg";
        }
        return "";
    }

}
