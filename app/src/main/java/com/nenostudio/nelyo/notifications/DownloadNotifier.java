// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.notifications;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.nenostudio.nelyo.App;
import com.nenostudio.nelyo.R;
import com.nenostudio.nelyo.activities.MainActivity;

import java.util.Locale;

/**
 * Posts silent download progress and status notifications (no sound or
 * vibration) when the user has enabled download notifications and granted
 * notification permission.
 */
public final class DownloadNotifier {

    public static final String CHANNEL_ID = "nelyo_downloads_silent";
    private static final int NOTIF_ID = 41031;
    private static final int PENDING_INTENT_REQ = 41032;
    private static final long MIN_UPDATE_INTERVAL_MS = 400L;

    private static long lastPostedAt = 0L;
    private static int lastPostedPercent = -1;
    private static int lastPostedItem = -1;

    private DownloadNotifier() { }

    /**
     * Ensures the silent download notification channel exists on Android 8+.
     * Uses {@link NotificationManager#IMPORTANCE_LOW} with sound and vibration
     * explicitly disabled so progress updates never play audio.
     */
    public static void ensureChannel(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationManager nm = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel existing = nm.getNotificationChannel(CHANNEL_ID);
            if (existing != null) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Download progress",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Silent live progress while downloading videos, audio and photos");
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setVibrationPattern(null);
            channel.enableLights(false);
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        } catch (Throwable ignored) {
            // Notification setup must never crash the app.
        }
    }

    /** True when the runtime POST_NOTIFICATIONS permission is granted (or not needed). */
    public static boolean hasPermission(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < 33) return true;
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** True when app-level OS notifications are enabled in Android settings. */
    public static boolean systemEnabled(Context context) {
        if (context == null) return false;
        try {
            return NotificationManagerCompat.from(context).areNotificationsEnabled();
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** True when the app is allowed and configured to show download notifications. */
    public static boolean canPost(Context context) {
        return context != null
                && App.downloadNotificationsEnabled(context)
                && hasPermission(context)
                && systemEnabled(context);
    }

    /** Shows an indeterminate starting notification for a newly queued download. */
    public static void showStarting(Context context, String title, String subtitle) {
        if (!canPost(context)) {
            cancel(context);
            return;
        }
        resetThrottle();
        String safeTitle = safeTitle(title);
        String text = (subtitle == null || subtitle.trim().isEmpty())
                ? "Starting download…" : subtitle.trim();
        post(context, baseBuilder(context, safeTitle, text)
                .setProgress(100, 0, true)
                .setOngoing(true)
                .setAutoCancel(false));
    }

    /**
     * Updates the ongoing download progress notification silently.
     * Throttled so rapid yt-dlp callbacks do not flood SystemUI.
     */
    public static void showProgress(Context context, String title, int percent,
                                    int itemIndex, int itemCount, String itemLabel) {
        if (!canPost(context)) {
            cancel(context);
            return;
        }
        int clamped = Math.max(0, Math.min(100, percent));
        long now = SystemClock.elapsedRealtime();
        boolean boundary = clamped == 0 || clamped == 100 || itemIndex != lastPostedItem;
        if (!boundary) {
            if (clamped == lastPostedPercent && now - lastPostedAt < MIN_UPDATE_INTERVAL_MS * 2) {
                return;
            }
            if (now - lastPostedAt < MIN_UPDATE_INTERVAL_MS) {
                return;
            }
        }
        lastPostedAt = now;
        lastPostedPercent = clamped;
        lastPostedItem = itemIndex;

        String safeTitle = safeTitle(title);
        String detail = itemLabel == null ? "" : itemLabel.trim();
        String text;
        if (itemCount > 1 && itemIndex > 0) {
            if (!detail.isEmpty() && detail.startsWith("Item ")) {
                text = String.format(Locale.US, "%d%% · %s", clamped, detail);
            } else if (!detail.isEmpty()) {
                text = String.format(Locale.US, "Item %d/%d · %d%% · %s",
                        itemIndex, itemCount, clamped, detail);
            } else {
                text = String.format(Locale.US, "Item %d/%d · %d%%",
                        itemIndex, itemCount, clamped);
            }
        } else if (!detail.isEmpty()) {
            text = String.format(Locale.US, "Downloading · %d%% · %s", clamped, detail);
        } else {
            text = String.format(Locale.US, "Downloading · %d%%", clamped);
        }

        post(context, baseBuilder(context, safeTitle, text)
                .setSubText(clamped + "%")
                .setProgress(100, clamped, false)
                .setOngoing(true)
                .setAutoCancel(false));
    }

    /** Shows a status notification during merging/post-processing. */
    public static void showProcessing(Context context, String title, String stage,
                                      int percent, int itemIndex, int itemCount) {
        if (!canPost(context)) {
            cancel(context);
            return;
        }
        resetThrottle();
        String safeTitle = safeTitle(title);
        String label = (stage == null || stage.trim().isEmpty())
                ? "Merging…" : stage.trim();
        int clamped = Math.max(0, Math.min(100, percent));
        String text = itemCount > 1 && itemIndex > 0
                ? String.format(Locale.US, "Item %d/%d · %s", itemIndex, itemCount, label)
                : label;
        post(context, baseBuilder(context, safeTitle, text)
                .setSubText(label)
                .setProgress(100, clamped, clamped <= 0 || clamped >= 100)
                .setOngoing(true)
                .setAutoCancel(false));
    }

    /** Shows a paused state with the progress bar frozen at the last percentage. */
    public static void showPaused(Context context, String title, int percent,
                                  int itemIndex, int itemCount) {
        if (!canPost(context)) {
            cancel(context);
            return;
        }
        resetThrottle();
        int clamped = Math.max(0, Math.min(100, percent));
        String text = itemCount > 1 && itemIndex > 0
                ? String.format(Locale.US, "Paused at %d%% · Item %d/%d · Tap to resume",
                        clamped, itemIndex, itemCount)
                : String.format(Locale.US, "Paused at %d%% · Tap to resume", clamped);
        post(context, baseBuilder(context, safeTitle(title), text)
                .setSubText("Paused")
                .setProgress(100, clamped, false)
                .setOngoing(false)
                .setAutoCancel(false));
    }

    /** Shows a silent completion notification and clears the progress bar. */
    public static void showCompleted(Context context, String title,
                                     int itemCount, int failedItems) {
        if (!canPost(context)) {
            cancel(context);
            return;
        }
        resetThrottle();
        String text;
        if (itemCount > 1) {
            text = failedItems > 0
                    ? "Finished with " + failedItems + " failed item(s)"
                    : "Completed · " + itemCount + " items saved";
        } else {
            text = "Download complete";
        }
        post(context, baseBuilder(context, safeTitle(title), text)
                .setSubText("Done")
                .setProgress(0, 0, false)
                .setOngoing(false)
                .setAutoCancel(true));
    }

    /** Shows a silent failure notification and clears the progress bar. */
    public static void showFailed(Context context, String title) {
        if (!canPost(context)) {
            cancel(context);
            return;
        }
        resetThrottle();
        post(context, baseBuilder(context, safeTitle(title), "Download failed · Tap to view")
                .setSubText("Failed")
                .setProgress(0, 0, false)
                .setOngoing(false)
                .setAutoCancel(true));
    }

    /** Dismisses any active download notification. */
    public static void cancel(Context context) {
        resetThrottle();
        if (context == null) return;
        try {
            NotificationManagerCompat.from(context).cancel(NOTIF_ID);
        } catch (Throwable ignored) {
            // Safe to ignore if NotificationManager is unavailable.
        }
    }

    private static void resetThrottle() {
        lastPostedAt = 0L;
        lastPostedPercent = -1;
        lastPostedItem = -1;
    }

    private static NotificationCompat.Builder baseBuilder(Context context,
                                                          String title, String text) {
        ensureChannel(context);
        Intent open = new Intent(context, MainActivity.class);
        open.putExtra(MainActivity.EXTRA_OPEN_DOWNLOADS, true);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent contentIntent = PendingIntent.getActivity(
                context, PENDING_INTENT_REQ, open, flags);

        int accent = App.themeColor(context,
                com.google.android.material.R.attr.colorPrimary, 0xFF55641C);

        return new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setColor(accent)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setSound(null)
                .setVibrate(null);
    }

    private static void post(Context context, NotificationCompat.Builder builder) {
        try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID, builder.build());
        } catch (SecurityException ignored) {
            // Permission may have been revoked between check and notify.
        } catch (Throwable ignored) {
            // Notifications must never crash downloads.
        }
    }

    private static String safeTitle(String title) {
        if (title == null || title.trim().isEmpty()) return "NELYO Download";
        String clean = title.trim();
        return clean.length() > 64 ? clean.substring(0, 61) + "…" : clean;
    }
}
