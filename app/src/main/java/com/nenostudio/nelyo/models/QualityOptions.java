// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.models;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * Pure helpers that turn scanned yt-dlp format data into the quality choices
 * shown in the UI and into the yt-dlp selector used for the download.
 *
 * Keeping this free of Android types makes the rules testable on the JVM.
 */
public final class QualityOptions {

    /** Common MP3 bitrate targets, highest first. */
    private static final int[] AUDIO_TIERS = {320, 256, 192, 160, 128, 96, 64, 48, 32};

    private QualityOptions() { }

    /** Distinct, positive heights in descending order. */
    public static List<Integer> normalizeHeights(List<Integer> rawHeights) {
        TreeSet<Integer> set = new TreeSet<>(Collections.reverseOrder());
        if (rawHeights != null) {
            for (Integer h : rawHeights) {
                if (h != null && h > 0) set.add(h);
            }
        }
        return new ArrayList<>(set);
    }

    public static int maxHeight(List<Integer> heights) {
        int max = 0;
        if (heights != null) {
            for (Integer h : heights) {
                if (h != null && h > max) max = h;
            }
        }
        return max;
    }

    /**
     * Spinner rows: index 0 is "best" (null height), followed by every real
     * height except the maximum, because "Best quality" already selects it.
     */
    public static List<Integer> spinnerHeights(List<Integer> heights) {
        List<Integer> out = new ArrayList<>();
        out.add(null);
        int max = maxHeight(heights);
        if (heights != null) {
            for (Integer h : heights) {
                if (h != null && h > 0 && h != max) out.add(h);
            }
        }
        return out;
    }

    public static String bestLabel(List<Integer> heights) {
        int max = maxHeight(heights);
        return max > 0 ? "Best quality — " + heightLabel(max) : "Best quality";
    }

    public static String heightLabel(int height) {
        switch (height) {
            case 2160: return "2160p (4K)";
            case 1440: return "1440p (2K)";
            case 1080: return "1080p (Full HD)";
            case 720:  return "720p (HD)";
            case 480:  return "480p";
            case 360:  return "360p";
            case 240:  return "240p";
            case 144:  return "144p";
            default:   return height + "p";
        }
    }

    // ------------------------------------------------------------------
    // Audio quality (an MP3 transcode target derived from the real source)
    // ------------------------------------------------------------------

    /** Highest sensible MP3 target at or below the source bitrate. */
    public static int targetAudioKbps(int sourceKbps) {
        if (sourceKbps <= 0) return 0;
        int cap = Math.min(320, sourceKbps);
        if (cap < 32) return Math.max(8, cap);
        for (int tier : AUDIO_TIERS) {
            if (tier <= cap) return tier;
        }
        return 32;
    }

    public static String bestAudioLabel(int maxSourceKbps) {
        int target = targetAudioKbps(maxSourceKbps);
        return target > 0 ? "Best quality — " + target + " kbps" : "Best quality";
    }

    /**
     * Values aligned with the audio-quality spinner. Index 0 is null ("best");
     * explicit targets above the source bitrate are not offered.
     */
    public static List<String> audioQualityChoices(int maxSourceKbps) {
        List<String> out = new ArrayList<>();
        out.add(null);
        int best = targetAudioKbps(maxSourceKbps);
        if (best > 0) {
            for (int tier : AUDIO_TIERS) {
                if (tier < best) out.add(tier + "k");
            }
        }
        return out;
    }

    /** Resolves "best" against the selected track (or the video-wide maximum). */
    public static String resolveAudioQuality(String choice, double trackAbrKbps, int maxSourceKbps) {
        if (choice != null) return choice;
        int source = trackAbrKbps > 0
                ? (int) Math.round(trackAbrKbps)
                : maxSourceKbps;
        int target = targetAudioKbps(source);
        return target > 0 ? target + "k" : "0";
    }

    /**
     * Builds a yt-dlp -f selector for an exact scanned height, falling back to
     * the closest lower video-only stream and finally to a muxed format.
     */
    public static String buildFormat(Integer height, List<String> audioFids) {
        String audio = null;
        if (audioFids != null && !audioFids.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String fid : audioFids) {
                if (fid == null || fid.isEmpty()) continue;
                if (sb.length() > 0) sb.append('+');
                sb.append(fid);
            }
            if (sb.length() > 0) audio = sb.toString();
        }

        if (height == null) {
            return audio == null ? "bv*+ba/b" : "bv*+" + audio + "/b";
        }

        String exact = "bv*[height=" + height + "]";
        String upTo = "bv*[height<=" + height + "]";
        String exactAudio = audio == null ? exact + "+ba" : exact + "+" + audio;
        String upToAudio = audio == null ? upTo + "+ba" : upTo + "+" + audio;
        return exactAudio + "/" + upToAudio
                + "/b[height=" + height + "]/b";
    }

    /**
     * Returns a yt-dlp {@code -S} format sort expression that keeps resolution,
     * frame rate and HDR as top priority while preferring streams whose native
     * container matches {@code container}, avoiding slow cross-container
     * remuxing when merging long videos.
     */
    public static String formatSortForContainer(String container) {
        if (container == null) return null;
        String lower = container.trim().toLowerCase(java.util.Locale.ROOT);
        if ("mp4".equals(lower)) {
            return "quality,res,fps,hdr:12,ext:mp4:m4a";
        }
        if ("webm".equals(lower)) {
            return "quality,res,fps,hdr:12,ext:webm";
        }
        return null;
    }
}
