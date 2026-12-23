// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.models;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Snapshot of a download job started from the UI, with JSON persistence so
 * interrupted or paused downloads can resume after closing the app.
 */
public class DownloadJob {
    public String recordId;
    public String sourceUrl;
    public String playlistTitle = "";
    public String mediaType = "Video";
    public Integer height;
    public String container = "mp4";
    public String subs;
    public String audioQuality;
    public String customArgs = "";
    public boolean playlist;
    public boolean allTracks;
    public boolean useAria;
    public boolean embedMeta;
    public boolean embedThumb;
    public boolean embedSubs;
    public AudioTrack chosen;
    public List<AudioTrack> tracks = new ArrayList<>();
    public int maxAudioKbps;
    public List<PlaylistEntry> entries = new ArrayList<>();
    public int itemsDone;
    public int failedItems;
    /** Photo posts may bundle an original sound that can be saved too. */
    public boolean imageAudio;
    /** True when the queue contains only the photo post's sound. */
    public boolean imageAudioOnly;
    public String imageAudioUrl = "";
    public String imageAudioTitle = "";
    public String imageAudioFormat = "";
    public int imageAudioDuration;
    public boolean audioFailed;
    public final List<PlaylistEntry> failedEntries = new ArrayList<>();
    public volatile boolean pauseRequested;
    public volatile boolean cancelRequested;
    public volatile boolean paused;
    public volatile boolean running;
    public volatile boolean finished;

    /** Serializes this job snapshot to JSON so it can be resumed after app close. */
    public String toJsonString() {
        try {
            JSONObject o = new JSONObject();
            o.put("recordId", recordId == null ? "" : recordId);
            o.put("sourceUrl", sourceUrl == null ? "" : sourceUrl);
            o.put("playlistTitle", playlistTitle == null ? "" : playlistTitle);
            o.put("mediaType", mediaType == null ? "Video" : mediaType);
            if (height != null) o.put("height", height);
            o.put("container", container == null ? "mp4" : container);
            if (subs != null) o.put("subs", subs);
            if (audioQuality != null) o.put("audioQuality", audioQuality);
            o.put("customArgs", customArgs == null ? "" : customArgs);
            o.put("playlist", playlist);
            o.put("allTracks", allTracks);
            o.put("useAria", useAria);
            o.put("embedMeta", embedMeta);
            o.put("embedThumb", embedThumb);
            o.put("embedSubs", embedSubs);
            o.put("maxAudioKbps", maxAudioKbps);
            o.put("itemsDone", itemsDone);
            o.put("failedItems", failedItems);
            o.put("imageAudio", imageAudio);
            o.put("imageAudioOnly", imageAudioOnly);
            o.put("imageAudioUrl", imageAudioUrl == null ? "" : imageAudioUrl);
            o.put("imageAudioTitle", imageAudioTitle == null ? "" : imageAudioTitle);
            o.put("imageAudioFormat", imageAudioFormat == null ? "" : imageAudioFormat);
            o.put("imageAudioDuration", imageAudioDuration);
            o.put("audioFailed", audioFailed);
            if (chosen != null) o.put("chosen", chosen.toJson());
            JSONArray tracksArr = new JSONArray();
            if (tracks != null) {
                for (AudioTrack t : tracks) {
                    if (t != null) tracksArr.put(t.toJson());
                }
            }
            o.put("tracks", tracksArr);
            JSONArray entriesArr = new JSONArray();
            if (entries != null) {
                for (PlaylistEntry e : entries) {
                    if (e != null) entriesArr.put(entryToJson(e));
                }
            }
            o.put("entries", entriesArr);
            return o.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static DownloadJob fromJsonString(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(raw);
            DownloadJob job = new DownloadJob();
            job.recordId = o.optString("recordId", "");
            job.sourceUrl = o.optString("sourceUrl", "");
            if (job.sourceUrl.isEmpty()) return null;
            job.playlistTitle = o.optString("playlistTitle", "");
            job.mediaType = o.optString("mediaType", "Video");
            job.height = o.has("height") && !o.isNull("height") ? o.optInt("height") : null;
            job.container = o.optString("container", "mp4");
            job.subs = o.has("subs") && !o.isNull("subs") ? o.optString("subs", null) : null;
            job.audioQuality = o.has("audioQuality") && !o.isNull("audioQuality")
                    ? o.optString("audioQuality", null) : null;
            job.customArgs = o.optString("customArgs", "");
            job.playlist = o.optBoolean("playlist", false);
            job.allTracks = o.optBoolean("allTracks", false);
            job.useAria = o.optBoolean("useAria", false);
            job.embedMeta = o.optBoolean("embedMeta", true);
            job.embedThumb = o.optBoolean("embedThumb", true);
            job.embedSubs = o.optBoolean("embedSubs", false);
            job.maxAudioKbps = o.optInt("maxAudioKbps", 0);
            job.itemsDone = o.optInt("itemsDone", 0);
            job.failedItems = o.optInt("failedItems", 0);
            job.imageAudio = o.optBoolean("imageAudio", false);
            job.imageAudioOnly = o.optBoolean("imageAudioOnly", false);
            job.imageAudioUrl = o.optString("imageAudioUrl", "");
            job.imageAudioTitle = o.optString("imageAudioTitle", "");
            job.imageAudioFormat = o.optString("imageAudioFormat", "");
            job.imageAudioDuration = o.optInt("imageAudioDuration", 0);
            job.audioFailed = o.optBoolean("audioFailed", false);
            JSONObject chosenObj = o.optJSONObject("chosen");
            if (chosenObj != null) job.chosen = AudioTrack.fromJson(chosenObj);
            JSONArray tracksArr = o.optJSONArray("tracks");
            if (tracksArr != null) {
                for (int i = 0; i < tracksArr.length(); i++) {
                    JSONObject t = tracksArr.optJSONObject(i);
                    if (t != null) job.tracks.add(AudioTrack.fromJson(t));
                }
            }
            JSONArray entriesArr = o.optJSONArray("entries");
            if (entriesArr != null) {
                for (int i = 0; i < entriesArr.length(); i++) {
                    JSONObject e = entriesArr.optJSONObject(i);
                    if (e != null) job.entries.add(entryFromJson(e));
                }
            }
            if (job.entries.isEmpty() && !job.imageAudioOnly) {
                PlaylistEntry fallback = new PlaylistEntry();
                fallback.index = 1;
                fallback.title = job.sourceUrl;
                fallback.url = job.sourceUrl;
                job.entries.add(fallback);
            }
            return job;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static JSONObject entryToJson(PlaylistEntry e) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("index", e.index);
        o.put("title", e.title == null ? "" : e.title);
        o.put("url", e.url == null ? "" : e.url);
        o.put("uploader", e.uploader == null ? "" : e.uploader);
        o.put("thumbUrl", e.thumbUrl == null ? "" : e.thumbUrl);
        o.put("duration", e.duration);
        o.put("selected", e.selected);
        o.put("playlistItem", e.playlistItem);
        o.put("image", e.image);
        o.put("imageUrl", e.imageUrl == null ? "" : e.imageUrl);
        o.put("fileName", e.fileName == null ? "" : e.fileName);
        o.put("width", e.width);
        o.put("height", e.height);
        o.put("sizeBytes", e.sizeBytes);
        o.put("format", e.format == null ? "" : e.format);
        o.put("referer", e.referer == null ? "" : e.referer);
        return o;
    }

    private static PlaylistEntry entryFromJson(JSONObject o) {
        PlaylistEntry e = new PlaylistEntry();
        e.index = o.optInt("index", 1);
        e.title = o.optString("title", "");
        e.url = o.optString("url", "");
        e.uploader = o.optString("uploader", "");
        e.thumbUrl = o.optString("thumbUrl", "");
        e.duration = o.optInt("duration", 0);
        e.selected = o.optBoolean("selected", true);
        e.playlistItem = o.optInt("playlistItem", 0);
        e.image = o.optBoolean("image", false);
        e.imageUrl = o.optString("imageUrl", "");
        e.fileName = o.optString("fileName", "");
        e.width = o.optInt("width", 0);
        e.height = o.optInt("height", 0);
        e.sizeBytes = o.optLong("sizeBytes", 0);
        e.format = o.optString("format", "");
        e.referer = o.optString("referer", "");
        return e;
    }
}
