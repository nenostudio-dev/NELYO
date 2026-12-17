// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.nenostudio.nelyo.R;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Simple update dialog using existing app styles. */
public final class UpdateDialog {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static volatile boolean showing = false;
    private static volatile UpdateDownloader activeDownload;

    private UpdateDialog() {}

    public interface Listener { void onDismissed(boolean startedInstall); }

    public static void show(Activity activity, UpdateInfo info, boolean manual) {
        show(activity, info, manual, null);
    }

    public static void show(Activity activity, UpdateInfo info, boolean manual, Listener listener) {
        if (activity == null || activity.isFinishing() || info == null) return;
        if (showing && !manual) return;
        showing = true;

        View v = LayoutInflater.from(activity).inflate(R.layout.dialog_app_update, null);
        TextView title = v.findViewById(R.id.updateTitle);
        TextView versions = v.findViewById(R.id.updateVersions);
        TextView notes = v.findViewById(R.id.updateNotes);
        TextView status = v.findViewById(R.id.updateStatus);
        ProgressBar progress = v.findViewById(R.id.updateProgress);

        title.setText("Update available");
        String current = UpdateChecker.installedVersionName(activity);
        versions.setText("Current: " + (current.isEmpty() ? "-" : current) + "\nLatest: " + info.versionName);
        String rn = info.releaseNotes == null || info.releaseNotes.trim().isEmpty() ? "Bug fixes and improvements." : info.releaseNotes.trim();
        notes.setText(rn);
        status.setText(info.forceUpdate ? "This update is required." : "You can install now or later.");
        progress.setVisibility(View.GONE);

        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setView(v)
                .setCancelable(!info.forceUpdate);
        b.setPositiveButton("Update", null);
        if (!info.forceUpdate) b.setNegativeButton("Later", (d, w) -> showing = false);
        AlertDialog dialog = b.create();
        dialog.setCanceledOnTouchOutside(!info.forceUpdate);
        dialog.setOnDismissListener(d -> showing = false);
        dialog.show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(btn -> {
            btn.setEnabled(false);
            progress.setVisibility(View.VISIBLE);
            progress.setIndeterminate(true);
            status.setText("Downloading update...");
            UpdateDownloader dl = new UpdateDownloader();
            activeDownload = dl;
            EXEC.execute(() -> {
                dl.download(activity.getApplicationContext(), info, new UpdateDownloader.Callback() {
                    @Override public void onProgress(int percent, long downloaded, long total) {
                        activity.runOnUiThread(() -> {
                            if (percent >= 0) {
                                progress.setIndeterminate(false);
                                progress.setProgress(percent);
                                status.setText("Downloading..." + percent + "%");
                            } else {
                                progress.setIndeterminate(true);
                                status.setText("Downloading... " + (downloaded / 1024 / 1024) + " MB");
                            }
                        });
                    }
                    @Override public void onSuccess(File apkFile) {
                        activity.runOnUiThread(() -> {
                            status.setText("Verifying...");
                            UpdateInstaller.VerifyResult r = UpdateInstaller.install(activity, apkFile, info);
                            status.setText(r.message);
                            btn.setEnabled(true);
                            if (r.ok) {
                                if (listener != null) listener.onDismissed(true);
                                if (!info.forceUpdate) dialog.dismiss();
                            }
                        });
                    }
                    @Override public void onError(String message) {
                        activity.runOnUiThread(() -> {
                            progress.setVisibility(View.GONE);
                            status.setText(message);
                            btn.setEnabled(true);
                        });
                    }
                });
            });
        });
    }

    public static void cancelActiveDownload() {
        UpdateDownloader d = activeDownload;
        if (d != null) d.cancel();
    }
}
