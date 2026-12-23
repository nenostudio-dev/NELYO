// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.downloads;

import android.content.Context;
import android.os.Environment;
import android.os.SystemClock;

import com.nenostudio.nelyo.models.AudioTrack;
import com.nenostudio.nelyo.models.DownloadJob;
import com.nenostudio.nelyo.models.DownloadProgressTracker;
import com.nenostudio.nelyo.models.DownloadRecord;
import com.nenostudio.nelyo.models.PlaylistEntry;
import com.nenostudio.nelyo.models.QualityOptions;
import com.nenostudio.nelyo.utils.MediaUrlUtils;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/**
 * Owns the FIFO multi-platform download queue, sequential execution worker,
 * monotonic progress publishing, pause/resume/cancel lifecycle, and persistent
 * cross-restart state snapshots.
 */
public final class DownloadQueueManager {

    private static final long PROGRESS_UI_MS = 200L;

    public interface Host {
        Context getContext();
        File resolveOutputDir(String url, String mediaType);
        String preparedCookiesPath();
        boolean hasCookiesConfigured();
        boolean isEngineReady();
        boolean isUpdating();
        boolean isDestroyed();
        DownloadRecord findRecord(String id);
        void addRecord(DownloadRecord record);
        void updateRecordView(DownloadRecord record);
        void saveRecords(boolean sync);
        void onJobStarted(DownloadJob job, DownloadRecord record, int initialProgress);
        void onItemStarted(int itemNo, int total, String label);
        void onProgress(DownloadJob job, int overall, int itemPercent, int itemNo,
                        int total, String itemLabel, String stage, String detail);
        void onPausing(DownloadJob job);
        void onPaused(DownloadJob job, DownloadRecord record);
        void onResuming(DownloadJob job, DownloadRecord record);
        void onFinished(DownloadJob job, String status, boolean hasMoreQueued);
        void onQueueChanged();
        void onLog(String message);
        void onToast(String message);
        void runOnMain(Runnable r);
        Executor backgroundExecutor();
    }

    private final Host host;
    private final ExecutorService downloadExecutor = Executors.newSingleThreadExecutor();
    private final ArrayDeque<DownloadJob> queue = new ArrayDeque<>();

    private DownloadJob activeJob = null;
    private String activeDownloadId = null;

    private volatile int lastProgressPercent = -1;
    private volatile int lastItemPercent = -1;
    private volatile long lastProgressUiAt = 0;
    private volatile String lastProgressStage = null;
    private volatile String processId = null;

    public DownloadQueueManager(Host host) {
        this.host = host;
    }

    public DownloadJob activeJob() {
        return activeJob;
    }

    public String activeDownloadId() {
        return activeDownloadId;
    }

    public boolean hasActiveJob() {
        return activeJob != null;
    }

    public boolean isPaused() {
        return activeJob != null && activeJob.paused;
    }

    public boolean hasPendingQueue() {
        return !queue.isEmpty();
    }

    /**
     * Adds a download job to the FIFO queue. Starts immediately if idle,
     * otherwise keeps it queued in the Downloads tab until the active job ends.
     */
    public void enqueue(DownloadJob job, DownloadRecord record, boolean announceQueue) {
        record.jobJson = job.toJsonString();
        host.addRecord(record);
        if (activeJob == null) {
            launch(job);
        } else {
            queue.addLast(job);
            int pos = queue.size();
            host.onLog("Queued (" + MediaUrlUtils.detectPlatform(job.sourceUrl) + "): "
                    + record.title + " · position #" + pos);
            if (announceQueue) {
                host.onToast("Added to queue (#" + pos + ")");
            }
            host.onQueueChanged();
        }
    }

    /** Starts a single job on the dedicated sequential download executor. */
    private void launch(DownloadJob job) {
        DownloadRecord record = host.findRecord(job.recordId);
        activeDownloadId = job.recordId;
        activeJob = job;
        int initialProgress = 0;
        if (record != null) {
            initialProgress = Math.max(0, Math.min(99, record.progress));
            record.status = DownloadRecord.STATUS_STARTING;
            record.stage = null;
            record.detail = initialProgress > 0 ? "Resuming from " + initialProgress + "%…" : null;
            record.jobJson = job.toJsonString();
            host.updateRecordView(record);
            host.saveRecords(false);
        }
        lastProgressPercent = -1;
        lastItemPercent = -1;
        lastProgressUiAt = 0;
        lastProgressStage = null;
        host.onJobStarted(job, record, initialProgress);
        host.onQueueChanged();

        if (job.imageAudioOnly) {
            host.onLog("Starting audio download · 1 original sound");
        } else {
            host.onLog("Starting " + job.mediaType.toLowerCase(Locale.ROOT)
                    + " download (" + MediaUrlUtils.detectPlatform(job.sourceUrl) + ")"
                    + (job.playlist
                    ? " · " + job.entries.size()
                    + ("Photo".equals(job.mediaType) ? " photo(s)" : " video(s)")
                    + (job.imageAudio ? " + original sound" : "") : ""));
        }
        List<String> custom = MediaUrlUtils.splitArgs(job.customArgs);
        if (!custom.isEmpty()) {
            host.onLog("Custom arguments: " + String.join(" ", custom));
        }

        downloadExecutor.execute(() -> runJob(job));
    }

    /** Launches the next queued job if no job is currently active. */
    private void startNext() {
        if (activeJob != null) return;
        while (!queue.isEmpty()) {
            DownloadJob next = queue.pollFirst();
            if (next != null && !next.cancelRequested && !next.finished) {
                launch(next);
                return;
            }
        }
    }

    public void pauseResume() {
        DownloadJob job = activeJob;
        if (job == null) {
            host.onToast("No active download");
            return;
        }
        if (job.paused) {
            resumeJob(job);
        } else if (job.pauseRequested) {
            host.onToast("Pausing…");
        } else {
            pauseJob(job);
        }
    }

    private void pauseJob(DownloadJob job) {
        job.pauseRequested = true;
        host.onPausing(job);
        host.onLog("Pause requested — partial files are kept for resume.");
        String id = processId;
        if (id != null) YoutubeDL.getInstance().destroyProcessById(id);
    }

    private void resumeJob(DownloadJob job) {
        job.paused = false;
        job.pauseRequested = false;
        job.cancelRequested = false;
        job.finished = false;
        lastProgressPercent = -1;
        lastItemPercent = -1;
        lastProgressUiAt = 0;
        lastProgressStage = null;
        DownloadRecord activeRecord = host.findRecord(job.recordId);
        host.onResuming(job, activeRecord);
        host.onLog("Resuming playlist queue at item " + (job.itemsDone + 1) + ".");
        downloadExecutor.execute(() -> runJob(job));
    }

    private void markPaused(DownloadJob job) {
        if (job.cancelRequested || job.finished) return;
        job.paused = true;
        job.running = false;
        if (activeJob != job) return;
        DownloadRecord pausedRecord = host.findRecord(job.recordId);
        if (pausedRecord != null) {
            pausedRecord.jobJson = job.toJsonString();
        }
        host.onPaused(job, pausedRecord);
        host.onLog("Download paused. Tap Resume to continue from the partial file.");
        host.saveRecords(false);
    }

    public void cancelActive() {
        DownloadJob job = activeJob;
        if (job == null) return;
        job.cancelRequested = true;
        job.pauseRequested = false;
        host.onLog("Cancel requested");
        String id = processId;
        if (id != null) YoutubeDL.getInstance().destroyProcessById(id);
        finish(job, DownloadRecord.STATUS_CANCELLED);
    }

    /** Resumes a paused download whose job snapshot was saved across app restart. */
    public void resumeSaved(DownloadRecord record) {
        if (record == null) return;
        if (!host.isEngineReady()) {
            host.onToast("Engine is still starting — try again in a moment");
            return;
        }
        if (host.isUpdating()) {
            host.onToast("Wait for yt-dlp update to finish");
            return;
        }
        DownloadJob job = DownloadJob.fromJsonString(record.jobJson);
        if (job == null) {
            host.onToast("Could not restore saved download");
            record.status = DownloadRecord.STATUS_FAILED;
            record.jobJson = null;
            host.updateRecordView(record);
            host.saveRecords(false);
            return;
        }
        job.recordId = record.id;
        job.paused = false;
        job.pauseRequested = false;
        job.cancelRequested = false;
        job.finished = false;
        job.running = false;
        long partialBytes = partialDirBytes(host.getContext(), record.id);
        if (partialBytes > 0) {
            host.onLog(String.format(Locale.US,
                    "Resuming saved download (%d%% · %.1f MB already on disk): %s",
                    record.progress, partialBytes / (1024.0 * 1024.0), record.title));
        } else {
            host.onLog("Resuming saved download (" + record.progress + "%): " + record.title);
        }
        if (activeJob == null) {
            launch(job);
        } else {
            record.status = DownloadRecord.STATUS_QUEUED;
            record.stage = null;
            record.detail = record.progress > 0 ? "Will resume from " + record.progress + "%" : null;
            queue.addLast(job);
            host.updateRecordView(record);
            host.saveRecords(false);
            host.onToast("Queued to resume (#" + queue.size() + ")");
            host.onQueueChanged();
        }
    }

    private static long partialDirBytes(Context context, String recordId) {
        if (context == null || recordId == null || recordId.isEmpty()) return 0L;
        File dir = new File(new File(context.getFilesDir(), "ytdlp-partial"), recordId);
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long total = 0L;
        for (File f : files) {
            if (f != null && f.isFile()) total += f.length();
        }
        return total;
    }

    /** Cancels an active, queued, or saved paused record cleanly. */
    public void cancelRecord(DownloadRecord record) {
        if (record == null) return;
        if (record.id.equals(activeDownloadId)) {
            cancelActive();
            return;
        }
        if (DownloadRecord.STATUS_QUEUED.equals(record.status) || record.paused()) {
            Iterator<DownloadJob> it = queue.iterator();
            while (it.hasNext()) {
                DownloadJob q = it.next();
                if (record.id.equals(q.recordId)) {
                    q.cancelRequested = true;
                    q.finished = true;
                    it.remove();
                    break;
                }
            }
            YtdlpRequestBuilder.cleanupPartialDir(
                    host.getContext(), record.id, host.backgroundExecutor());
            record.status = DownloadRecord.STATUS_CANCELLED;
            record.stage = null;
            record.detail = null;
            record.jobJson = null;
            record.itemLabel = "Cancelled";
            host.updateRecordView(record);
            host.saveRecords(false);
            host.onLog("Cancelled: " + record.title);
            host.onQueueChanged();
        }
    }

    /**
     * Synchronously snapshots active and queued jobs into DownloadStore so
     * partial downloads survive background kills or closing the app.
     */
    public void persistResumableState(boolean markPaused) {
        boolean changed = false;
        DownloadJob job = activeJob;
        if (job != null && !job.finished && !job.cancelRequested) {
            DownloadRecord rec = host.findRecord(job.recordId);
            if (rec != null) {
                rec.jobJson = job.toJsonString();
                if (markPaused && rec.active()) {
                    rec.status = DownloadRecord.STATUS_PAUSED;
                    rec.stage = null;
                    rec.detail = null;
                }
                changed = true;
            }
        }
        for (DownloadJob queued : queue) {
            if (queued == null || queued.finished || queued.cancelRequested) continue;
            DownloadRecord rec = host.findRecord(queued.recordId);
            if (rec != null) {
                rec.jobJson = queued.toJsonString();
                if (markPaused && rec.active()) {
                    rec.status = DownloadRecord.STATUS_PAUSED;
                    rec.stage = null;
                    rec.detail = null;
                }
                changed = true;
            }
        }
        if (changed) {
            host.saveRecords(true);
        }
    }

    /** Stops the running process cleanly as paused and shuts down the executor. */
    public void shutdown() {
        DownloadJob job = activeJob;
        if (job != null) {
            job.pauseRequested = true;
            String id = processId;
            if (id != null) {
                try {
                    YoutubeDL.getInstance().destroyProcessById(id);
                } catch (Throwable ignored) { }
            }
        }
        persistResumableState(true);
        queue.clear();
        downloadExecutor.shutdownNow();
    }

    private void finish(DownloadJob job, String status) {
        if (job == null || job.finished) return;
        job.finished = true;
        if (DownloadRecord.STATUS_COMPLETED.equals(status)
                || DownloadRecord.STATUS_CANCELLED.equals(status)) {
            YtdlpRequestBuilder.cleanupPartialDir(
                    host.getContext(), job.recordId, host.backgroundExecutor());
        }
        if (activeJob == job) {
            activeJob = null;
            activeDownloadId = null;
        }
        boolean hasMoreQueued = !queue.isEmpty();
        host.onFinished(job, status, hasMoreQueued);
        host.onQueueChanged();
        startNext();
    }

    /** Runs one job on the sequential download worker. Safe to call again after pause. */
    private void runJob(DownloadJob job) {
        job.running = true;
        job.paused = false;
        boolean failed = false;
        String failure = null;
        try {
            boolean audio = job.imageAudio && job.imageAudioUrl != null
                    && !job.imageAudioUrl.trim().isEmpty();
            int photoCount = job.entries.size();
            int total = photoCount + (audio ? 1 : 0);
            File baseDir = host.resolveOutputDir(job.sourceUrl, job.mediaType);
            File outDir = job.playlist
                    ? new File(baseDir, MediaUrlUtils.safeName(job.playlistTitle)) : baseDir;
            if (!MediaUrlUtils.isWritableDir(outDir)) {
                File ext = host.getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                File altBase = ext == null ? null : new File(ext, "NELYO"
                        + File.separator + MediaUrlUtils.platformFolder(job.sourceUrl)
                        + File.separator + job.mediaType);
                File alt = altBase == null ? null : job.playlist
                        ? new File(altBase, MediaUrlUtils.safeName(job.playlistTitle)) : altBase;
                if (alt == null || !MediaUrlUtils.isWritableDir(alt)) {
                    throw new IOException("Could not create " + outDir.getAbsolutePath());
                }
                host.onLog("Folder is read-only — saving to " + alt);
                outDir = alt;
            }
            if (job.imageAudioOnly) {
                host.onLog("Audio queue: 1 original sound → " + outDir);
            } else if (job.playlist) {
                boolean photosOnly = "Photo".equals(job.mediaType);
                host.onLog((photosOnly ? "Photo queue: " : "Playlist queue: ") + total
                        + (photosOnly ? " item(s) → " : " video(s) → ") + outDir);
            }
            for (int i = job.itemsDone; i < total; i++) {
                if (job.cancelRequested || job.pauseRequested) break;
                if (i < photoCount) {
                    PlaylistEntry entry = job.entries.get(i);
                    final int itemNo = i + 1;
                    final String label = job.playlist
                            ? "Item " + itemNo + "/" + total + " · " + entry.title
                            : entry.title;
                    host.runOnMain(() -> host.onItemStarted(itemNo, total, label));
                    host.onLog(job.playlist
                            ? "Queue item " + itemNo + "/" + total + ": " + entry.title
                            : "Downloading: " + entry.title);
                    try {
                        downloadEntry(job, entry, itemNo, outDir);
                        if (job.pauseRequested || job.cancelRequested) break;
                        job.itemsDone = i + 1;
                    } catch (Throwable e) {
                        if (job.pauseRequested || job.cancelRequested) break;
                        String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                        job.failedItems++;
                        job.failedEntries.add(entry);
                        host.onLog("ITEM FAILED " + itemNo + "/" + total + ": "
                                + entry.title + " — " + msg);
                        if (!job.playlist) throw e;
                        job.itemsDone = i + 1;
                    }
                    continue;
                }

                // Optional original sound attached to a photo slideshow.
                final int itemNo = i + 1;
                final String audioTitle = job.imageAudioTitle == null
                        || job.imageAudioTitle.trim().isEmpty()
                        ? "Original sound" : job.imageAudioTitle.trim();
                final String label = job.playlist
                        ? "Item " + itemNo + "/" + total + " · " + audioTitle
                        : audioTitle;
                host.runOnMain(() -> host.onItemStarted(itemNo, total, label));
                host.onLog(job.playlist
                        ? "Queue item " + itemNo + "/" + total + ": photo audio"
                        : "Downloading photo audio");
                try {
                    PhotoDownloader.downloadPhotoAudio(job, outDir, new PhotoDownloader.Callback() {
                        @Override
                        public void onProgress(float percent, String l, boolean urgent) {
                            publishProgress(percent, job, itemNo, l, null, "", urgent);
                        }
                        @Override
                        public void onLog(String message) {
                            host.onLog(message);
                        }
                    });
                    if (job.pauseRequested || job.cancelRequested) break;
                    job.itemsDone = i + 1;
                } catch (Throwable e) {
                    if (job.pauseRequested || job.cancelRequested) break;
                    String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                    job.failedItems++;
                    job.audioFailed = true;
                    host.onLog("ITEM FAILED " + itemNo + "/" + total
                            + ": photo audio — " + msg);
                    job.itemsDone = i + 1;
                }
            }
        } catch (Throwable e) {
            if (!job.pauseRequested && !job.cancelRequested) {
                failed = true;
                failure = e.getMessage() == null ? e.toString() : e.getMessage();
                host.onLog("ERROR: " + failure);
            }
        } finally {
            job.running = false;
        }

        if (job.pauseRequested && !job.cancelRequested) {
            host.runOnMain(() -> markPaused(job));
            return;
        }
        if (job.cancelRequested) {
            host.runOnMain(() -> finish(job, DownloadRecord.STATUS_CANCELLED));
            return;
        }
        if (failed && !job.playlist) {
            final String msg = failure;
            host.runOnMain(() -> finish(job, DownloadRecord.STATUS_FAILED));
            if (msg != null && MediaUrlUtils.detectPlatform(job.sourceUrl).equals("Instagram")
                    && !host.hasCookiesConfigured()) {
                host.onLog("TIP: Instagram often needs a cookies.txt file — use 'Pick'.");
            }
            return;
        }
        if (job.failedItems > 0) {
            host.onLog("Playlist finished with " + job.failedItems + " failed item(s).");
        } else {
            host.onLog("All tasks finished.");
        }
        host.runOnMain(() -> finish(job, DownloadRecord.STATUS_COMPLETED));
    }

    private void downloadEntry(DownloadJob job, PlaylistEntry entry, int itemNo,
                               File outDir) throws Exception {
        if (entry.image) {
            PhotoDownloader.downloadPhoto(job, entry, outDir, new PhotoDownloader.Callback() {
                @Override
                public void onProgress(float percent, String label, boolean urgent) {
                    publishProgress(percent, job, itemNo, label, null, "", urgent);
                }
                @Override
                public void onLog(String message) {
                    host.onLog(message);
                }
            });
            return;
        }
        if ("Audio".equals(job.mediaType)) {
            if (job.allTracks && job.tracks.size() > 1) {
                int trackCount = job.tracks.size();
                host.onLog("Downloading " + trackCount + " separate audio files");
                for (int t = 0; t < trackCount; t++) {
                    AudioTrack track = job.tracks.get(t);
                    if (job.pauseRequested || job.cancelRequested) return;
                    String resolved = QualityOptions.resolveAudioQuality(
                            job.audioQuality, track.abr, job.maxAudioKbps);
                    YoutubeDLRequest req = YtdlpRequestBuilder.buildAudioRequest(
                            host.getContext(), job, entry, track.fid, resolved, outDir,
                            track.lang, host.preparedCookiesPath(), host::onLog);
                    host.onLog("Audio track: " + MediaUrlUtils.languageLabel(track.lang)
                            + " (" + resolved + ")");
                    executeWithProgress(req, job, itemNo,
                            entry.title + " · " + MediaUrlUtils.languageLabel(track.lang),
                            true, 1, t, trackCount);
                }
            } else {
                AudioTrack chosen = job.chosen;
                String fid = chosen == null ? "bestaudio/best" : chosen.fid;
                double abr = chosen == null ? 0 : chosen.abr;
                String resolved = QualityOptions.resolveAudioQuality(
                        job.audioQuality, abr, job.maxAudioKbps);
                host.onLog("Audio quality target: " + resolved);
                YoutubeDLRequest req = YtdlpRequestBuilder.buildAudioRequest(
                        host.getContext(), job, entry, fid, resolved, outDir,
                        chosen == null ? null : chosen.lang,
                        host.preparedCookiesPath(), host::onLog);
                executeWithProgress(req, job, itemNo, entry.title, true, 1, 0, 1);
            }
            return;
        }

        List<String> fids = null;
        String container = job.container;
        if (job.allTracks && job.tracks.size() > 1) {
            fids = new ArrayList<>();
            for (AudioTrack track : job.tracks) fids.add(track.fid);
            container = "mkv";
            host.onLog("Multi-audio: muxing " + fids.size() + " tracks into MKV");
        } else if (job.chosen != null) {
            fids = Collections.singletonList(job.chosen.fid);
            host.onLog("Using audio track: " + MediaUrlUtils.languageLabel(job.chosen.lang));
        }

        String fmt = QualityOptions.buildFormat(job.height, fids);
        int expectedStreams = fids != null ? 1 + fids.size() : 2;
        host.onLog("Format: " + fmt + "  |  container: " + container
                + "  |  quality: " + (job.height == null ? "best" : job.height + "p"));
        YoutubeDLRequest req = YtdlpRequestBuilder.buildVideoRequest(
                host.getContext(), job, entry, fmt, container, outDir,
                host.preparedCookiesPath(), host::onLog);
        executeWithProgress(req, job, itemNo, entry.title, false, expectedStreams, 0, 1);
    }

    private void executeWithProgress(YoutubeDLRequest req, DownloadJob job,
                                     int itemNo, String itemLabel,
                                     boolean audioOnly, int expectedStreams,
                                     int subIndex, int subCount) throws Exception {
        final String myProcessId = "dl-" + UUID.randomUUID().toString();
        processId = myProcessId;
        if (subIndex == 0) {
            lastProgressPercent = -1;
            lastItemPercent = -1;
            lastProgressUiAt = 0;
            lastProgressStage = null;
        }
        final int safeSubCount = Math.max(1, subCount);
        final int safeSubIndex = Math.max(0, Math.min(subIndex, safeSubCount - 1));
        int resumeFloor = 0;
        if (safeSubCount <= 1) {
            DownloadRecord rec = host.findRecord(job.recordId);
            if (rec != null && rec.itemIndex == itemNo && rec.itemProgress > 0) {
                resumeFloor = rec.itemProgress;
            } else if (rec != null && !job.playlist && rec.progress > 0) {
                resumeFloor = rec.progress;
            }
        }
        final DownloadProgressTracker tracker =
                new DownloadProgressTracker(audioOnly, expectedStreams, resumeFloor);

        Function3<Float, Long, String, Unit> callback = (progress, eta, line) -> {
            if (job.pauseRequested || job.cancelRequested) return Unit.INSTANCE;
            final String l = line == null ? "" : line;
            final float reported = progress == null ? -1f : progress;
            DownloadProgressTracker.Update u = tracker.onLine(l, reported);
            if (u.shouldLog) {
                String trimmed = l.trim();
                if (!trimmed.isEmpty()) host.onLog(trimmed);
            }
            if (u.percent >= 0) {
                float scaled = safeSubCount <= 1
                        ? u.percent
                        : (float) (((safeSubIndex + u.percent / 100.0) * 100.0) / safeSubCount);
                publishProgress(scaled, job, itemNo, itemLabel, u.stage, u.detail, u.urgent);
            }
            return Unit.INSTANCE;
        };

        try {
            YoutubeDLResponse resp = YoutubeDL.getInstance().execute(req, myProcessId, callback);
            if (resp != null && !job.pauseRequested && !job.cancelRequested) {
                if (resp.getExitCode() != 0) {
                    host.onLog("yt-dlp exited with code " + resp.getExitCode());
                }
                String err = resp.getErr();
                if (err != null && !err.trim().isEmpty()) {
                    host.onLog(err);
                }
                if (resp.getExitCode() == 0) {
                    float donePercent = safeSubCount <= 1
                            ? 100f
                            : (float) (((safeSubIndex + 1.0) * 100.0) / safeSubCount);
                    publishProgress(donePercent, job, itemNo, itemLabel, null, "", true);
                    host.onLog("Item completed.");
                }
            }
        } finally {
            if (myProcessId.equals(processId)) processId = null;
        }
    }

    private void publishProgress(float raw, DownloadJob job, int itemNo,
                                 String itemLabel, String stage, String detail,
                                 boolean urgent) {
        if (job.pauseRequested || job.cancelRequested || job.finished || raw < 0f) return;
        int item = (int) Math.floor(raw);
        if (item > 100) item = 100;
        int queued = job.entries.size();
        if (job.imageAudio && job.imageAudioUrl != null
                && !job.imageAudioUrl.trim().isEmpty()) {
            queued++;
        }
        final int total = Math.max(1, queued);
        final int overall = total <= 1 ? item : (int) Math.round(
                ((itemNo - 1) + item / 100.0) * 100.0 / total);

        long now = SystemClock.elapsedRealtime();
        boolean stageChanged = stage == null
                ? lastProgressStage != null
                : !stage.equals(lastProgressStage);
        if (!urgent && !stageChanged
                && overall == lastProgressPercent
                && item == lastItemPercent
                && now - lastProgressUiAt < PROGRESS_UI_MS * 2) {
            return;
        }
        if (!urgent && !stageChanged && overall < 100 && item < 100
                && now - lastProgressUiAt < PROGRESS_UI_MS) {
            return;
        }
        lastProgressPercent = overall;
        lastItemPercent = item;
        lastProgressUiAt = now;
        lastProgressStage = stage;

        final int shownOverall = overall;
        final int shownItem = item;
        final String shownStage = stage;
        final String shownDetail = detail == null ? "" : detail;
        if (host.isDestroyed()) return;
        host.runOnMain(() -> {
            if (activeJob != job || job.pauseRequested || job.cancelRequested || job.finished) {
                return;
            }
            host.onProgress(job, shownOverall, shownItem, itemNo, total,
                    itemLabel, shownStage, shownDetail);
        });
    }
}
