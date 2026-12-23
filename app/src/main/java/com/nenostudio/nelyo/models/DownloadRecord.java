// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.models;


import org.json.JSONException;
import org.json.JSONObject;

/** One row in the in-app download history. */
public class DownloadRecord {
    public static final String STATUS_QUEUED = "Queued";
    public static final String STATUS_STARTING = "Starting";
    public static final String STATUS_DOWNLOADING = "Downloading";
    public static final String STATUS_PAUSING = "Pausing…";
    public static final String STATUS_PAUSED = "Paused";
    public static final String STATUS_COMPLETED = "Completed";
    public static final String STATUS_FAILED = "Failed";
    public static final String STATUS_CANCELLED = "Cancelled";

    public String id;
    public String title;
    public String url;
    public String type;
    public String quality;
    public String status = STATUS_STARTING;
    public int progress;
    public long time;

    /** "single" or "playlist". */
    public String kind = "single";
    /** 1-based current item and total item count for playlist jobs. */
    public int itemIndex;
    public int itemProgress;
    public int itemCount;
    public int itemsDone;
    public String itemLabel;
    public int failedItems;
    /** Transient live post-processing stage label (e.g. "Merging…"); never persisted. */
    public String stage;
    /** Transient live progress detail (e.g. "Video · 1.9MiB/s · ETA 1m38s"); never persisted. */
    public String detail;
    /** Serialized DownloadJob JSON persisted while resumable so downloads survive app restarts. */
    public String jobJson;
    /** In-memory snapshot used by "Retry failed"; never persisted. */
    public DownloadJob retryJob; // transient in-memory retry snapshot

    public boolean canRetry() {
        return retryJob != null && failedItems > 0 && !active();
    }

    public boolean canResumeSaved() {
        return paused() && jobJson != null && !jobJson.isEmpty();
    }

    public boolean active() {
        return STATUS_QUEUED.equals(status) || STATUS_STARTING.equals(status)
                || STATUS_DOWNLOADING.equals(status)
                || STATUS_PAUSING.equals(status) || STATUS_PAUSED.equals(status);
    }

    /** True when the process that owned the job is gone (used after a restart). */
    public boolean unfinished() {
        return active();
    }

    public boolean paused() {
        return STATUS_PAUSED.equals(status);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("title", title);
        o.put("url", url);
        o.put("type", type);
        o.put("quality", quality);
        o.put("status", status);
        o.put("progress", progress);
        o.put("time", time);
        o.put("kind", kind);
        o.put("itemIndex", itemIndex);
        o.put("itemProgress", itemProgress);
        o.put("itemCount", itemCount);
        o.put("itemsDone", itemsDone);
        o.put("itemLabel", itemLabel);
        o.put("failedItems", failedItems);
        if (jobJson != null && !jobJson.isEmpty()) {
            o.put("jobJson", jobJson);
        }
        return o;
    }

    public static DownloadRecord fromJson(JSONObject o) {
        DownloadRecord r = new DownloadRecord();
        r.id = o.optString("id", "");
        r.title = o.optString("title", "Download");
        r.url = o.optString("url", "");
        r.type = o.optString("type", "Video");
        r.quality = o.optString("quality", "");
        r.status = o.optString("status", STATUS_COMPLETED);
        r.progress = o.optInt("progress", 0);
        r.time = o.optLong("time", System.currentTimeMillis());
        r.kind = o.optString("kind", "single");
        r.itemIndex = o.optInt("itemIndex", 0);
        r.itemProgress = o.optInt("itemProgress", 0);
        r.itemCount = o.optInt("itemCount", 0);
        r.itemsDone = o.optInt("itemsDone", 0);
        r.itemLabel = o.optString("itemLabel", "");
        r.failedItems = o.optInt("failedItems", 0);
        String savedJob = o.optString("jobJson", "");
        r.jobJson = savedJob.isEmpty() ? null : savedJob;
        return r;
    }
}
