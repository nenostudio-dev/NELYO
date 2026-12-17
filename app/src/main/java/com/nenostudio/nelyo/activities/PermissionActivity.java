// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.activities;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.nenostudio.nelyo.App;
import com.nenostudio.nelyo.R;
import com.nenostudio.nelyo.notifications.DownloadNotifier;
import com.nenostudio.nelyo.utils.SafeLaunch;

import java.util.ArrayList;
import java.util.List;

/**
 * Themed permission request screen that matches the active NELYO palette
 * (warm paper, dark mode, custom accent or Material You dynamic color).
 * Explains and requests silent download notifications and legacy storage access.
 */
public class PermissionActivity extends AppCompatActivity {

    public static final String EXTRA_FROM_SETTINGS = "from_settings";
    public static final String EXTRA_REQUEST_NOTIFICATIONS = "request_notifications";
    public static final String EXTRA_REQUEST_STORAGE = "request_storage";

    private static final String KEY_ASKED_NOTIF = "perm_asked_notif";
    private static final String KEY_ASKED_STORAGE = "perm_asked_storage";

    private static final int REQ_NOTIF = 4101;
    private static final int REQ_STORAGE = 4102;
    private static final int REQ_ALL = 4103;

    private TextView headlineText, subtitleText;
    private TextView notifStatusText, storageStatusText, storageDescText;
    private TextView installStatusText;
    private Button notifActionBtn, storageActionBtn, installActionBtn, primaryBtn, laterBtn;

    private boolean fromSettings = false;
    private boolean requestNotificationsFocus = false;
    private boolean requestStorageFocus = false;
    private boolean awaitingStorageSettingsReturn = false;
    private boolean startupFailed = false;

    /**
     * True on first launch when at least one runtime permission is still missing
     * and the user has not dismissed this screen yet.
     */
    public static boolean shouldAutoPrompt(Context context) {
        if (context == null || App.permissionsPrompted(context)) return false;
        return needsNotificationPermission(context) || needsStoragePermission(context);
    }

    public static boolean needsNotificationPermission(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= 33 && !DownloadNotifier.hasPermission(context)) {
            return true;
        }
        return !DownloadNotifier.systemEnabled(context);
    }

    public static boolean needsStoragePermission(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return !Environment.isExternalStorageManager();
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED;
    }

    public static boolean needsInstallPermission(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        try {
            return !context.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Compact summary shown in Settings -> Permissions. */
    public static String summaryText(Context context) {
        int missing = 0;
        if (needsNotificationPermission(context)) missing++;
        if (needsStoragePermission(context)) missing++;
        if (needsInstallPermission(context)) missing++;
        if (missing == 0) return "All permissions granted (Notifications, Storage, Updates)";
        return (3 - missing) + " of 3 permissions granted · Tap to manage";
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        try {
            App.applyTheme(this);
        } catch (Throwable ignored) { }
        super.onCreate(savedInstanceState);
        App.applyDynamicColor(this);
        try {
            setContentView(R.layout.activity_permissions);
            fromSettings = getIntent().getBooleanExtra(EXTRA_FROM_SETTINGS, false);
            requestNotificationsFocus = getIntent().getBooleanExtra(
                    EXTRA_REQUEST_NOTIFICATIONS, false);
            requestStorageFocus = getIntent().getBooleanExtra(
                    EXTRA_REQUEST_STORAGE, false);

            headlineText = findViewById(R.id.permHeadline);
            subtitleText = findViewById(R.id.permSubtitle);
            notifStatusText = findViewById(R.id.permNotifStatus);
            storageStatusText = findViewById(R.id.permStorageStatus);
            storageDescText = findViewById(R.id.permStorageDesc);
            installStatusText = findViewById(R.id.permInstallStatus);
            notifActionBtn = findViewById(R.id.permNotifBtn);
            storageActionBtn = findViewById(R.id.permStorageBtn);
            installActionBtn = findViewById(R.id.permInstallBtn);
            primaryBtn = findViewById(R.id.permPrimaryBtn);
            laterBtn = findViewById(R.id.permLaterBtn);

            findViewById(R.id.permBack).setOnClickListener(v -> finishWithState());
            notifActionBtn.setOnClickListener(v -> requestNotifications());
            storageActionBtn.setOnClickListener(v -> requestStorage());
            if (installActionBtn != null) {
                installActionBtn.setOnClickListener(v -> openInstallPermissionSettings());
            }
            primaryBtn.setOnClickListener(v -> onPrimaryAction());
            laterBtn.setOnClickListener(v -> {
                App.markPermissionsPrompted(this);
                finishWithState();
            });

            refreshState();
        } catch (Throwable t) {
            startupFailed = true;
            SafeLaunch.showFatal(this, "PermissionActivity.onCreate", t);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (startupFailed) return;
        refreshState();
        if (awaitingStorageSettingsReturn) {
            awaitingStorageSettingsReturn = false;
            if (requestStorageFocus && !needsStoragePermission(this)) {
                App.markPermissionsPrompted(this);
                finishWithState();
            }
        }
    }

    @Override
    public void onBackPressed() {
        App.markPermissionsPrompted(this);
        finishWithState();
    }

    private void refreshState() {
        boolean notifPerm = DownloadNotifier.hasPermission(this);
        boolean notifSys = DownloadNotifier.systemEnabled(this);
        boolean notifGranted = notifPerm && notifSys;
        boolean storageNeeded = needsStoragePermission(this);

        if (notifGranted) {
            notifStatusText.setText("Granted · Silent (no sound)");
            notifStatusText.setTextColor(themeColor(com.google.android.material.R.attr.colorPrimary));
            notifActionBtn.setVisibility(View.GONE);
            DownloadNotifier.ensureChannel(this);
        } else if (!notifPerm) {
            notifStatusText.setText("Not granted");
            notifStatusText.setTextColor(themeColor(
                    com.google.android.material.R.attr.colorOnSurfaceVariant));
            notifActionBtn.setText(shouldOpenNotifSettings()
                    ? "Open notification settings" : "Allow notifications");
            notifActionBtn.setVisibility(View.VISIBLE);
        } else {
            notifStatusText.setText("Disabled in system settings");
            notifStatusText.setTextColor(themeColor(com.google.android.material.R.attr.colorError));
            notifActionBtn.setText("Open notification settings");
            notifActionBtn.setVisibility(View.VISIBLE);
        }

        if (!storageNeeded) {
            storageStatusText.setText(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? "Granted · All folders" : "Granted");
            storageStatusText.setTextColor(themeColor(com.google.android.material.R.attr.colorPrimary));
            storageDescText.setText("NELYO can save downloads to any folder you choose.");
            storageActionBtn.setVisibility(View.GONE);
        } else {
            storageStatusText.setText("Not granted");
            storageStatusText.setTextColor(themeColor(
                    com.google.android.material.R.attr.colorOnSurfaceVariant));
            storageDescText.setText(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? "Required to save downloads to a custom folder you pick."
                    : "Needed on Android 10 and older to save downloads to Downloads/NELYO or a custom folder.");
            storageActionBtn.setText(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    || shouldOpenStorageSettings()
                    ? "Allow storage" : "Allow storage");
            storageActionBtn.setVisibility(View.VISIBLE);
        }

        boolean installNeeded = needsInstallPermission(this);
        if (installStatusText != null && installActionBtn != null) {
            if (!installNeeded) {
                installStatusText.setText("Granted");
                installStatusText.setTextColor(themeColor(com.google.android.material.R.attr.colorPrimary));
                installActionBtn.setVisibility(View.GONE);
            } else {
                installStatusText.setText("Not granted");
                installStatusText.setTextColor(themeColor(
                        com.google.android.material.R.attr.colorOnSurfaceVariant));
                installActionBtn.setVisibility(View.VISIBLE);
            }
        }

        boolean anyMissing = !notifGranted || storageNeeded || (fromSettings && installNeeded);
        if (!anyMissing) {
            headlineText.setText("All permissions ready");
            subtitleText.setText("Silent download progress notifications and storage access are ready to use.");
            primaryBtn.setText(fromSettings ? "Done" : "Continue");
            laterBtn.setVisibility(View.GONE);
        } else {
            if (requestStorageFocus && storageNeeded) {
                headlineText.setText("Allow storage access");
                subtitleText.setText("Grant storage permission so you can pick any custom download folder.");
            } else if (requestNotificationsFocus) {
                headlineText.setText("Allow download notifications");
                subtitleText.setText(
                        "Allow notifications so NELYO can show live download progress in your status bar without sound.");
            } else {
                headlineText.setText("Stay updated silently");
                subtitleText.setText(
                        "Allow notifications for silent download progress and storage access for custom download folders.");
            }
            primaryBtn.setText("Allow & continue");
            laterBtn.setVisibility(fromSettings ? View.GONE : View.VISIBLE);
        }
    }

    private void onPrimaryAction() {
        boolean notifPerm = DownloadNotifier.hasPermission(this);
        boolean notifSys = DownloadNotifier.systemEnabled(this);
        boolean storageNeeded = needsStoragePermission(this);

        if (notifPerm && notifSys && !storageNeeded) {
            App.markPermissionsPrompted(this);
            if (requestNotificationsFocus) {
                App.setDownloadNotificationsEnabled(this, true);
            }
            finishWithState();
            return;
        }

        if (requestStorageFocus && storageNeeded) {
            requestStorage();
            return;
        }

        List<String> toRequest = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33 && !notifPerm && !shouldOpenNotifSettings()) {
            toRequest.add(Manifest.permission.POST_NOTIFICATIONS);
            markAsked(KEY_ASKED_NOTIF);
        }
        if (Build.VERSION.SDK_INT <= 29 && storageNeeded && !shouldOpenStorageSettings()) {
            toRequest.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            toRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            markAsked(KEY_ASKED_STORAGE);
        }

        if (!toRequest.isEmpty()) {
            requestPermissions(toRequest.toArray(new String[0]), REQ_ALL);
            return;
        }

        if (!notifPerm || !notifSys) {
            openNotificationSettings();
        } else if (storageNeeded) {
            requestStorage();
        } else if (fromSettings && needsInstallPermission(this)) {
            openInstallPermissionSettings();
        }
    }

    private void openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            refreshState();
            return;
        }
        try {
            Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(perm);
        } catch (Throwable t) {
            openAppSettings();
        }
    }

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !DownloadNotifier.hasPermission(this)) {
            if (shouldOpenNotifSettings()) {
                openNotificationSettings();
                return;
            }
            markAsked(KEY_ASKED_NOTIF);
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            return;
        }
        if (!DownloadNotifier.systemEnabled(this)) {
            openNotificationSettings();
            return;
        }
        refreshState();
    }

    private void requestStorage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!needsStoragePermission(this)) {
                refreshState();
                return;
            }
            openAllFilesAccessSettings();
            return;
        }
        if (shouldOpenStorageSettings()) {
            openAppSettings();
            return;
        }
        markAsked(KEY_ASKED_STORAGE);
        requestPermissions(new String[]{
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
    }

    private void openAllFilesAccessSettings() {
        awaitingStorageSettingsReturn = true;
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable t2) {
                openAppSettings();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshState();

        boolean notifGranted = DownloadNotifier.hasPermission(this)
                && DownloadNotifier.systemEnabled(this);
        if (notifGranted) {
            DownloadNotifier.ensureChannel(this);
            if (requestNotificationsFocus) {
                App.setDownloadNotificationsEnabled(this, true);
            }
        }

        if (requestCode == REQ_ALL && notifGranted && !needsStoragePermission(this)) {
            App.markPermissionsPrompted(this);
            finishWithState();
        } else if (requestCode == REQ_NOTIF && requestNotificationsFocus && notifGranted) {
            App.markPermissionsPrompted(this);
            finishWithState();
        } else if (requestCode == REQ_STORAGE && requestStorageFocus && !needsStoragePermission(this)) {
            App.markPermissionsPrompted(this);
            finishWithState();
        }
    }

    private boolean shouldOpenNotifSettings() {
        if (Build.VERSION.SDK_INT < 33) return !DownloadNotifier.systemEnabled(this);
        if (DownloadNotifier.hasPermission(this)) return !DownloadNotifier.systemEnabled(this);
        return wasAsked(KEY_ASKED_NOTIF)
                && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS);
    }

    private boolean shouldOpenStorageSettings() {
        if (Build.VERSION.SDK_INT > 29) return false;
        if (!needsStoragePermission(this)) return false;
        return wasAsked(KEY_ASKED_STORAGE)
                && !shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE);
    }

    private void openNotificationSettings() {
        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            } else {
                intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null));
            }
            startActivity(intent);
        } catch (Throwable t) {
            openAppSettings();
        }
    }

    private void openAppSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (Throwable t) {
            Toast.makeText(this, "Open Android Settings to grant permissions",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void markAsked(String key) {
        App.prefs(this).edit().putBoolean(key, true).apply();
    }

    private boolean wasAsked(String key) {
        return App.prefs(this).getBoolean(key, false);
    }

    private int themeColor(int attr) {
        return App.themeColor(this, attr,
                App.isNight(this) ? 0xFFFFFFFF : 0xFF24221C);
    }

    private void finishWithState() {
        boolean notifGranted = DownloadNotifier.hasPermission(this)
                && DownloadNotifier.systemEnabled(this);
        boolean storageGranted = !needsStoragePermission(this);
        Intent result = new Intent();
        result.putExtra(EXTRA_REQUEST_NOTIFICATIONS, notifGranted);
        result.putExtra(EXTRA_REQUEST_STORAGE, storageGranted);
        boolean ok = requestStorageFocus ? storageGranted : notifGranted;
        setResult(ok ? RESULT_OK : RESULT_CANCELED, result);
        finish();
    }
}
