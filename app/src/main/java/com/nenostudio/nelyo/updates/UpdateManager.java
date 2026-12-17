// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.nenostudio.nelyo.R;
import com.nenostudio.nelyo.activities.MainActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Coordinates automatic/manual update checks and notifications. */
public final class UpdateManager {
    private static final String CHANNEL_ID = "nelyo_updates";
    private static final int NOTIF_ID = 41021;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static volatile boolean checking = false;

    public interface CheckCallback {
        void onResult(UpdateChecker.Result result);
    }

    private UpdateManager() {}

    public static void checkManual(Activity activity, CheckCallback cb) {
        check(activity, true, cb);
    }

    public static void checkAutomatic(Activity activity) {
        if (!UpdatePreferences.shouldAutoCheck(activity)) return;
        check(activity, false, result -> {
            if (result.updateAvailable && result.info != null && activity != null && !activity.isFinishing()) {
                activity.runOnUiThread(() -> UpdateDialog.show(activity, result.info, false));
                maybeNotify(activity, result.info);
            }
        });
    }

    private static void check(Activity activity, boolean manual, CheckCallback cb) {
        if (checking) {
            if (cb != null) cb.onResult(new UpdateChecker.Result(null, UpdatePreferences.cached(activity), "Update check already in progress.", false));
            return;
        }
        checking = true;
        Context app = activity.getApplicationContext();
        EXEC.execute(() -> {
            UpdateChecker.Result result = UpdateChecker.check(app);
            checking = false;
            if (activity != null && !activity.isFinishing()) {
                activity.runOnUiThread(() -> { if (cb != null) cb.onResult(result); });
            } else if (cb != null) {
                cb.onResult(result);
            }
        });
    }

    public static void maybeNotify(Context context, UpdateInfo info) {
        if (context == null || info == null) return;
        if (!UpdatePreferences.shouldNotify(context, info.versionCode)) return;
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("NELYO update notifications");
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(context, MainActivity.class);
            open.putExtra(MainActivity.EXTRA_OPEN_UPDATES, true);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(context, 100, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            NotificationCompat.Builder b = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_refresh)
                    .setContentTitle("NELYO update available")
                    .setContentText("Version " + info.versionName + " is ready to download.")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT);
            NotificationManagerCompat.from(context).notify(NOTIF_ID, b.build());
            UpdatePreferences.markNotified(context, info.versionCode);
        } catch (Throwable ignored) {
            // notifications must never crash the app
        }
    }
}
