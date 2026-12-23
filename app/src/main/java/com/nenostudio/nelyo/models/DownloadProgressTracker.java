// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.models;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java stateful progress parser and smoother for a single yt-dlp / aria2c
 * download invocation.
 *
 * <p>Solves the common progress bugs in yt-dlp + aria2c on Android:
 * <ul>
 *   <li>Parses both yt-dlp {@code [download]} lines and aria2c {@code [#id ...]} lines,
 *       including fragment downloads and approximate sizes that youtubedl-android's
 *       built-in regex misses.</li>
 *   <li>Tracks multi-stream downloads (e.g. video + audio {@code 398+140}) and maps
 *       each stream plus post-processing into a single monotonic {@code 0..100%}
 *       range so the progress bar never jumps backwards from 100% to 0%.</li>
 *   <li>Extracts live download speed and ETA when available.</li>
 *   <li>Maps post-processing stages ({@code [Merger]}, {@code [ExtractAudio]},
 *       {@code [Metadata]}, {@code [EmbedThumbnail]}, {@code [MoveFiles]}) to
 *       clear user-facing labels and advancing percentages (96% → 99%).</li>
 * </ul>
 */
public final class DownloadProgressTracker {

    private static final Pattern YTDLP_PROGRESS = Pattern.compile(
            "^\\[download]\\s+(\\d+(?:\\.\\d+)?)%(?:\\s+of\\s+~?\\s*\\S+)?"
                    + "(?:\\s+at\\s+([^\\s]+))?(?:\\s+ETA\\s+([^\\s]+))?");

    private static final Pattern ARIA_PROGRESS = Pattern.compile(
            "\\[#[0-9a-fA-F]+\\s+[^\\]]*\\((\\d+(?:\\.\\d+)?)%\\)"
                    + "(?:[^\\]]*\\bDL:([^\\s\\]]+))?"
                    + "(?:[^\\]]*\\bETA:([^\\s\\]]+))?");

    private static final Pattern FORMATS_LINE = Pattern.compile(
            "^\\[info]\\s+.*Downloading\\s+\\d+\\s+format\\(s\\):\\s+(\\S+)");

    private final boolean audioOnly;
    private int streamCount;
    private int streamIndex = -1;
    private boolean sawProgressInStream = false;
    private boolean inPostProcess = false;
    private int maxPercent = 0;
    private String lastPhase = null;
    private int loggedBucket = -1;

    public static final class Update {
        /** Monotonic overall item percentage in {@code 0..100}, or {@code -1} if unchanged/non-progress. */
        public final int percent;
        /** Raw current-stream percentage in {@code 0..100}, or {@code -1} if not a download progress line. */
        public final int rawStreamPercent;
        /** User-facing stage label during post-processing (e.g. "Merging…"), or null while downloading. */
        public final String stage;
        /** Human-readable detail line (e.g. "Video · 1.9MiB/s · ETA 1m38s"), or empty. */
        public final String detail;
        /** True when this line is a yt-dlp or aria2c progress tick. */
        public final boolean isProgressLine;
        /** True when this line should be written to the log (respecting 5% throttling). */
        public final boolean shouldLog;
        /** True when UI should update immediately (e.g. stage transition or 100%). */
        public final boolean urgent;

        Update(int percent, int rawStreamPercent, String stage, String detail,
               boolean isProgressLine, boolean shouldLog, boolean urgent) {
            this.percent = percent;
            this.rawStreamPercent = rawStreamPercent;
            this.stage = stage;
            this.detail = detail;
            this.isProgressLine = isProgressLine;
            this.shouldLog = shouldLog;
            this.urgent = urgent;
        }
    }

    public DownloadProgressTracker(boolean audioOnly, int expectedStreams) {
        this(audioOnly, expectedStreams, 0);
    }

    public DownloadProgressTracker(boolean audioOnly, int expectedStreams, int initialPercent) {
        this.audioOnly = audioOnly;
        this.streamCount = Math.max(1, expectedStreams);
        this.maxPercent = Math.max(0, Math.min(95, initialPercent));
    }

    /** Feeds one stdout line and youtubedl-android's reported float progress. */
    public Update onLine(String rawLine, float reportedProgress) {
        String trimmed = rawLine == null ? "" : rawLine.trim();
        if (trimmed.isEmpty()) {
            return new Update(-1, -1, null, "", false, false, false);
        }

        // 1. Detect exact stream count from "[info] ... Downloading 1 format(s): 398+140"
        Matcher fmt = FORMATS_LINE.matcher(trimmed);
        if (fmt.find()) {
            String spec = fmt.group(1);
            if (spec != null && !spec.isEmpty()) {
                int count = 1;
                for (int i = 0; i < spec.length(); i++) {
                    if (spec.charAt(i) == '+') count++;
                }
                if (count > streamCount) streamCount = count;
            }
            if (maxPercent < 7) maxPercent = 7;
            return new Update(maxPercent, -1, null, "Selecting format…", false, true, true);
        }

        // 2. Detect stream transitions from "[download] Destination: ..."
        if (trimmed.startsWith("[download] Destination:")) {
            boolean firstStream = streamIndex < 0;
            if (firstStream) {
                streamIndex = 0;
            } else if (sawProgressInStream) {
                streamIndex++;
                if (streamIndex >= streamCount) streamCount = streamIndex + 1;
            }
            sawProgressInStream = false;
            loggedBucket = -1;
            inPostProcess = false;
            if (firstStream) {
                if (maxPercent < 8) maxPercent = 8;
                return new Update(maxPercent, -1, null, "Starting download…", false, true, true);
            }
            return new Update(-1, -1, null, "", false, true, false);
        }

        // 3. Handle already-downloaded stream
        if (trimmed.startsWith("[download]") && trimmed.contains("has already been downloaded")) {
            if (streamIndex < 0) streamIndex = 0;
            sawProgressInStream = true;
            int mapped = mapStreamPercent(100f);
            if (mapped > maxPercent) maxPercent = mapped;
            return new Update(maxPercent, 100, null, "", false, true, true);
        }

        // 4. Detect post-processing stages
        String stage = detectPostProcessStage(trimmed);
        if (stage != null) {
            inPostProcess = true;
            int stagePercent = stagePercent(stage);
            if (stagePercent > maxPercent) maxPercent = stagePercent;
            boolean changed = !stage.equals(lastPhase);
            lastPhase = stage;
            return new Update(maxPercent, -1, stage, stage, false, true, changed);
        }

        // 5. Parse download progress (yt-dlp or aria2c)
        float streamPct = -1f;
        String speed = null;
        String eta = null;
        boolean matchedLine = false;

        Matcher ytdlp = YTDLP_PROGRESS.matcher(trimmed);
        if (ytdlp.find()) {
            matchedLine = true;
            streamPct = parseFloatSafe(ytdlp.group(1), reportedProgress);
            speed = cleanMetric(ytdlp.group(2));
            eta = cleanMetric(ytdlp.group(3));
        } else {
            Matcher aria = ARIA_PROGRESS.matcher(trimmed);
            if (aria.find()) {
                matchedLine = true;
                streamPct = parseFloatSafe(aria.group(1), reportedProgress);
                String dl = cleanMetric(aria.group(2));
                if (dl != null) speed = dl.endsWith("/s") ? dl : dl + "/s";
                eta = cleanMetric(aria.group(3));
            } else if (reportedProgress >= 0f && !inPostProcess) {
                streamPct = reportedProgress;
            }
        }

        if (streamPct >= 0f) {
            if (streamIndex < 0) streamIndex = 0;
            // If a second stream starts without a Destination line, detect the wrap-around
            if (sawProgressInStream && streamPct < 5f && loggedBucket >= 16
                    && streamIndex + 1 < streamCount) {
                streamIndex++;
                loggedBucket = -1;
            }
            sawProgressInStream = true;
            inPostProcess = false;

            float clamped = Math.max(0f, Math.min(100f, streamPct));
            int rawInt = (int) Math.floor(clamped);
            int mapped = mapStreamPercent(clamped);
            if (mapped > maxPercent) maxPercent = mapped;

            boolean shouldLog = true;
            if (matchedLine) {
                int bucket = rawInt / 5;
                if (bucket <= loggedBucket) {
                    shouldLog = false;
                } else {
                    loggedBucket = bucket;
                }
            }

            String detail = buildDetail(speed, eta);
            lastPhase = null;
            return new Update(maxPercent, rawInt, null, detail, matchedLine, shouldLog, rawInt >= 100);
        }

        // 6. Map pre-download extraction/preparation steps into 1%..8% so the
        // progress bar moves smoothly right from the start instead of sitting at 0%.
        if (streamIndex < 0 && !inPostProcess) {
            Update prep = detectPreparationStep(trimmed);
            if (prep != null) return prep;
        }

        return new Update(-1, -1, null, "", false, true, false);
    }

    private Update detectPreparationStep(String line) {
        String lower = line.toLowerCase(java.util.Locale.ROOT);
        int target = -1;
        String detail = null;

        if (lower.contains("extracting url")) {
            target = Math.max(maxPercent, 1);
            detail = "Connecting…";
        } else if (lower.contains("downloading webpage")) {
            target = Math.max(maxPercent, 2);
            detail = "Fetching video info…";
        } else if (lower.contains("client config")
                || lower.contains("downloading player")
                || lower.contains("player api json")
                || lower.contains("downloading android")
                || lower.contains("downloading ios")
                || lower.contains("downloading tv")
                || lower.contains("downloading web")) {
            target = Math.min(5, Math.max(maxPercent + 1, 3));
            detail = "Fetching streams…";
        } else if (lower.contains("solving js") || lower.contains("[jsc:")) {
            target = Math.max(maxPercent, 6);
            detail = "Preparing stream…";
        } else if (lower.contains("m3u8") || lower.contains("mpd")) {
            target = Math.max(maxPercent, 6);
            detail = "Loading formats…";
        } else if (lower.startsWith("[info]") && lower.contains("writing video metadata")) {
            target = Math.max(maxPercent, 7);
            detail = "Preparing download…";
        } else if (lower.startsWith("[download]") && lower.contains("temporary cookies")) {
            target = Math.max(maxPercent, 8);
            detail = "Starting download…";
        }

        if (target < 0) return null;
        if (target > maxPercent) maxPercent = target;
        return new Update(maxPercent, -1, null, detail, false, true, true);
    }

    /** Maps current stream's 0..100% into the overall item's 8..95% download budget. */
    private int mapStreamPercent(float streamPct) {
        double frac = Math.max(0.0, Math.min(1.0, streamPct / 100.0));
        int idx = Math.max(0, streamIndex);
        int total = Math.max(1, streamCount);

        double start;
        double span;
        if (total == 1) {
            start = 8.0;
            span = audioOnly ? 84.0 : 87.0;
        } else if (total == 2) {
            // Typical YouTube video + audio: video is ~80% of bytes, audio ~15%
            if (idx == 0) {
                start = 8.0;
                span = 74.0;
            } else {
                start = 82.0;
                span = 13.0;
            }
        } else {
            // Multi-audio: video gets 68%, remaining audio tracks split 19%
            if (idx == 0) {
                start = 8.0;
                span = 68.0;
            } else {
                int audioTracks = total - 1;
                double each = 19.0 / audioTracks;
                start = 76.0 + Math.min(idx - 1, audioTracks - 1) * each;
                span = each;
            }
        }
        int mapped = (int) Math.floor(start + frac * span);
        return Math.max(8, Math.min(95, mapped));
    }

    private String buildDetail(String speed, String eta) {
        StringBuilder sb = new StringBuilder();
        if (!audioOnly && streamCount > 1) {
            sb.append(streamIndex <= 0 ? "Video" : "Audio");
        }
        if (speed != null) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(speed);
        }
        if (eta != null) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("ETA ").append(eta);
        }
        return sb.toString();
    }

    private static String detectPostProcessStage(String line) {
        if (line.startsWith("[Merger]")) return "Merging…";
        if (line.startsWith("[ExtractAudio]")) return "Converting audio…";
        if (line.startsWith("[Metadata]")
                || line.startsWith("[EmbedThumbnail]")
                || line.startsWith("[EmbedSubtitle]")) {
            return "Finalizing…";
        }
        if (line.startsWith("[MoveFiles]")) return "Saving…";
        return null;
    }

    private static int stagePercent(String stage) {
        if ("Merging…".equals(stage) || "Converting audio…".equals(stage)) return 96;
        if ("Finalizing…".equals(stage)) return 98;
        if ("Saving…".equals(stage)) return 99;
        return 96;
    }

    private static float parseFloatSafe(String value, float fallback) {
        if (value == null || value.isEmpty()) return fallback;
        try {
            return Float.parseFloat(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String cleanMetric(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || "Unknown".equalsIgnoreCase(s)
                || "UnknownB/s".equalsIgnoreCase(s)
                || "N/A".equalsIgnoreCase(s)
                || "00:00".equals(s)) {
            return null;
        }
        return s;
    }
}
