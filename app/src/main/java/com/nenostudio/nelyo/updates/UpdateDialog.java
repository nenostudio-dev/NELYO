// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.nenostudio.nelyo.R;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Material 3 update dialog for GitHub Releases with progress and verification. */
public final class UpdateDialog {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static volatile boolean showing = false;
    private static volatile UpdateDownloader activeDownload;

    private UpdateDialog() { }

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
        String sizeLabel = info.assetSize > 0
                ? String.format(Locale.US, " (%.1f MB)", info.assetSize / (1024.0 * 1024.0))
                : "";
        versions.setText("Current: " + (current.isEmpty() ? "-" : current)
                + "\nLatest: " + info.versionName + sizeLabel);
        String rn = info.releaseNotes == null || info.releaseNotes.trim().isEmpty()
                ? "Bug fixes and improvements."
                : info.releaseNotes.trim();
        notes.setText(rn);
        status.setText(info.forceUpdate
                ? "This update is required."
                : "Download directly from GitHub Releases.");
        progress.setVisibility(View.GONE);

        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(activity)
                .setView(v)
                .setCancelable(!info.forceUpdate)
                .setPositiveButton("Update", null)
                .setNeutralButton("GitHub", (d, w) -> openReleasePage(activity, info));
        if (!info.forceUpdate) {
            b.setNegativeButton("Later", (d, w) -> {
                cancelActiveDownload();
                showing = false;
            });
        }
        AlertDialog dialog = b.create();
        dialog.setCanceledOnTouchOutside(!info.forceUpdate);
        dialog.setOnDismissListener(d -> {
            cancelActiveDownload();
            showing = false;
        });
        dialog.show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(btn -> {
            btn.setEnabled(false);
            progress.setVisibility(View.VISIBLE);
            progress.setIndeterminate(true);
            status.setText("Downloading from GitHub…");
            UpdateDownloader dl = new UpdateDownloader();
            activeDownload = dl;
            EXEC.execute(() -> dl.download(activity.getApplicationContext(), info,
                    new UpdateDownloader.Callback() {
                        @Override
                        public void onProgress(int percent, long downloaded, long total) {
                            activity.runOnUiThread(() -> {
                                if (percent >= 0) {
                                    progress.setIndeterminate(false);
                                    progress.setProgress(percent);
                                    String mb = total > 0
                                            ? String.format(Locale.US, " · %.1f / %.1f MB",
                                                    downloaded / (1024.0 * 1024.0),
                                                    total / (1024.0 * 1024.0))
                                            : "";
                                    status.setText("Downloading… " + percent + "%" + mb);
                                } else {
                                    progress.setIndeterminate(true);
                                    status.setText(String.format(Locale.US,
                                            "Downloading… %.1f MB",
                                            downloaded / (1024.0 * 1024.0)));
                                }
                            });
                        }

                        @Override
                        public void onSuccess(File apkFile) {
                            activity.runOnUiThread(() -> {
                                status.setText("Verifying APK…");
                                UpdateInstaller.VerifyResult r =
                                        UpdateInstaller.install(activity, apkFile, info);
                                status.setText(r.message);
                                btn.setEnabled(true);
                                if (r.ok) {
                                    if (listener != null) listener.onDismissed(true);
                                    if (!info.forceUpdate) dialog.dismiss();
                                }
                            });
                        }

                        @Override
                        public void onError(String message) {
                            activity.runOnUiThread(() -> {
                                progress.setVisibility(View.GONE);
                                status.setText(message);
                                btn.setEnabled(true);
                            });
                        }
                    }));
        });
    }

    private static void openReleasePage(Activity activity, UpdateInfo info) {
        String url = (info != null && UpdateConfig.isHttpsUrl(info.htmlUrl))
                ? info.htmlUrl : UpdateConfig.GITHUB_RELEASES_URL;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(activity, "Could not open GitHub release page",
                    Toast.LENGTH_SHORT).show();
        }
    }

    public static void cancelActiveDownload() {
        UpdateDownloader d = activeDownload;
        if (d != null) d.cancel();
    }
}
