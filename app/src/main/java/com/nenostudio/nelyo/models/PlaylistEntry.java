// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.models;
import com.nenostudio.nelyo.extractors.ImageExtractor;

/** One selectable item inside a scanned playlist, gallery or photo post. */
public class PlaylistEntry {
    public int index;
    public String title = "";
    public String url = "";
    public String uploader = "";
    public String thumbUrl = "";
    public int duration;
    public boolean selected = true;
    /** Instagram carousel entries share a post URL; this selects the slide. */
    public int playlistItem;
    /** Photo entries are fetched over HTTP instead of yt-dlp. */
    public boolean image;
    /** Full-resolution photo URL for image entries. */
    public String imageUrl = "";
    /** Optional websafe filename; empty means derive it from the title. */
    public String fileName = "";
    /** Image metadata, filled from yt-dlp, page JSON or a lightweight probe. */
    public int width;
    public int height;
    public long sizeBytes;
    public String format = "";
    /** Referer required by some image CDNs (Instagram, Facebook, X, Reddit). */
    public String referer = "";

    public static String formatDuration(int seconds) {
        if (seconds <= 0) return "";
        int h = seconds / 3600;
        int m = (seconds % 3600) / 60;
        int s = seconds % 60;
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m " + s + "s";
        return s + "s";
    }

    /** "1440 × 1800" or an empty string when the size is not known yet. */
    public String resolutionLabel() {
        return width > 0 && height > 0 ? width + " × " + height : "";
    }

    public String formatLabel() {
        if (format != null && !format.trim().isEmpty()) {
            return format.trim().toUpperCase(java.util.Locale.ROOT);
        }
        String ext = ImageExtractor.extensionFromUrl(imageUrl);
        return ext.isEmpty() ? "" : ext.toUpperCase(java.util.Locale.ROOT);
    }

    public String sizeLabel() {
        if (sizeBytes <= 0) return "";
        if (sizeBytes < 1024) return sizeBytes + " B";
        double kb = sizeBytes / 1024.0;
        if (kb < 1024) return String.format(java.util.Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        return String.format(java.util.Locale.US, "%.1f MB", mb);
    }

    /** Compact line used by the gallery cards and previews. */
    public String imageMetaLabel() {
        StringBuilder out = new StringBuilder();
        String res = resolutionLabel();
        if (!res.isEmpty()) out.append(res);
        String fmt = formatLabel();
        if (!fmt.isEmpty()) {
            if (out.length() > 0) out.append(" · ");
            out.append(fmt);
        }
        String size = sizeLabel();
        if (!size.isEmpty()) {
            if (out.length() > 0) out.append(" · ");
            out.append(size);
        }
        return out.length() == 0 ? "Photo" : out.toString();
    }

    /** The name the photo will be saved as, shown on gallery cards. */
    public String fileNameLabel() {
        if (fileName != null && !fileName.trim().isEmpty()) {
            return fileName.trim();
        }
        String ext = formatLabel().toLowerCase(java.util.Locale.ROOT);
        String base = title == null ? "" : title.trim();
        base = base.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                .replaceAll("\\s+", " ").trim();
        if (base.length() > 60) base = base.substring(0, 60).trim();
        if (base.isEmpty()) base = "Photo";
        if (index > 0) base = String.format(java.util.Locale.US, "%03d - ", index) + base;
        return ext.isEmpty() ? base : base + "." + ext;
    }
}
