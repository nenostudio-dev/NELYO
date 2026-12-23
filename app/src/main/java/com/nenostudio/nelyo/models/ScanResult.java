// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.models;

import java.util.ArrayList;
import java.util.List;

/** Everything the link scanner found for a single video, photo post, or playlist. */
public class ScanResult {
    public String title = "";
    public String uploader = "";
    public String thumbnail = "";
    public String platform = "";
    public int duration;
    public int videoFormats;
    public int maxAudioKbps;
    public boolean playlist;
    /** Number of video entries in a playlist (or 1 for a single video). */
    public int videoEntries;
    /** Number of photo entries (Instagram/TikTok image-only posts and carousels). */
    public int imageCount;
    /** True when the post has photos but no downloadable video. */
    public boolean imageOnly;
    /** Optional audio track bundled with a photo post (TikTok sound). */
    public String imageAudioUrl = "";
    public String imageAudioTitle = "";
    public String imageAudioFormat = "";
    public int imageAudioDuration;
    public final List<AudioTrack> tracks = new ArrayList<>();
    public final List<Integer> heights = new ArrayList<>();
    public final List<PlaylistEntry> entries = new ArrayList<>();
}
