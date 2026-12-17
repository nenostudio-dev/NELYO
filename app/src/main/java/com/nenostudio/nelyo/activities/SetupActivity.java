// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.activities;
import com.nenostudio.nelyo.views.SetupDotsView;
import com.nenostudio.nelyo.views.RingProgressView;
import com.nenostudio.nelyo.managers.SetupManager;
import com.nenostudio.nelyo.utils.SafeLaunch;
import com.nenostudio.nelyo.App;
import com.nenostudio.nelyo.R;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * First-run page: installs the Python/FFmpeg/yt-dlp payloads that used to be
 * bundled in the APK. The layout follows the reference "On this phone" screen:
 * a large ring, live percentage, stage line, segmented progress, and a single
 * pill action that starts, pauses and resumes the install.
 */
public class SetupActivity extends AppCompatActivity {

    private static final String TAG = "Setup";
    private static final int REQ_STORAGE = 3001;

    /** Opened from Settings, so a finished engine should not auto-launch Main. */
    public static final String EXTRA_OPEN_READY = "open_ready";

    private TextView permInternet, permNetwork, permStorage, componentList;
    private TextView stageText, stepText, etaText, safeText, percentText;
    private TextView errorText, detailsToggle;
    private View detailsPanel;
    private RingProgressView setupRing;
    private SetupDotsView setupDots;
    private Button downloadBtn, grantStorageBtn;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private volatile boolean installRunning = false;
    private volatile boolean pauseRequested = false;
    private boolean paused = false;
    private boolean ready = false;
    private boolean detailsOpen = false;
    private boolean openReadyOnly = false;
    private boolean opened = false;
    /** Set when startup fails; prevents background setup from touching missing views. */
    private boolean startupFailed = false;

    private long startedAt = 0;
    private int displayedPercent = 0;
    private String lastStage = "Starting setup";
    private String lastDetail = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        try {
            App.applyTheme(this);
        } catch (Throwable ignored) { }
        super.onCreate(savedInstanceState);
        App.applyDynamicColor(this);
        try {
        openReadyOnly = getIntent().getBooleanExtra(EXTRA_OPEN_READY, false);

        if (SetupManager.isReady(this) && !openReadyOnly) {
            openMain();
            return;
        }

        setContentView(R.layout.activity_setup);

        permInternet = findViewById(R.id.permInternet);
        permNetwork = findViewById(R.id.permNetwork);
        permStorage = findViewById(R.id.permStorage);
        componentList = findViewById(R.id.componentList);
        stageText = findViewById(R.id.stageText);
        stepText = findViewById(R.id.stepText);
        etaText = findViewById(R.id.etaText);
        safeText = findViewById(R.id.safeText);
        percentText = findViewById(R.id.setupPercent);
        errorText = findViewById(R.id.errorText);
        detailsToggle = findViewById(R.id.detailsToggle);
        detailsPanel = findViewById(R.id.detailsPanel);
        setupRing = findViewById(R.id.setupRing);
        setupDots = findViewById(R.id.setupDots);
        downloadBtn = findViewById(R.id.downloadBtn);
        grantStorageBtn = findViewById(R.id.grantStorageBtn);

        downloadBtn.setOnClickListener(v -> onPrimaryAction());
        grantStorageBtn.setOnClickListener(v -> requestStoragePermission());
        findViewById(R.id.setupBack).setOnClickListener(v -> onBackPressed());
        detailsToggle.setOnClickListener(v -> toggleDetails());
        detailsToggle.setCompoundDrawablesRelativeWithIntrinsicBounds(
                0, 0, R.drawable.ic_chevron_down_setup, 0);

        updateComponentChecks(0);
        refreshEnvironment();
        if (SetupManager.isReady(this)) {
            showReadyState();
        } else {
            showIdleState();
            // First-run setup starts on its own; the pill becomes Pause/Resume.
            ui.post(this::beginInstall);
        }
        } catch (Throwable t) {
            startupFailed = true;
            SafeLaunch.showFatal(this, "SetupActivity.onCreate", t);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (startupFailed) return;
        refreshEnvironment();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (installRunning) {
            toast("Setup continues in the background");
            moveTaskToBack(true);
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------------
    // States
    // ------------------------------------------------------------------

    private void showIdleState() {
        ready = false;
        displayedPercent = 0;
        renderProgress("Ready to install", 0,
                "Python, FFmpeg, yt-dlp and aria2c · This step · 0:00");
        etaText.setText("About 3 min left");
        safeText.setText("One-time setup. Safe to leave while it runs.");
        downloadBtn.setText("Starting setup…");
        downloadBtn.setEnabled(false);
        errorText.setVisibility(View.GONE);
    }

    private void showReadyState() {
        ready = true;
        paused = false;
        installRunning = false;
        displayedPercent = 100;
        updateComponentChecks(100);
        renderProgress("Engine ready", 100,
                "Python, FFmpeg, yt-dlp and aria2c · Installed");
        etaText.setText("Everything is installed");
        safeText.setText("You can close this page.");
        errorText.setVisibility(View.GONE);
        downloadBtn.setText("Done");
        downloadBtn.setEnabled(true);
        downloadBtn.setOnClickListener(v -> finish());
    }

    private void onPrimaryAction() {
        if (ready) {
            if (openReadyOnly) {
                finish();
            } else {
                openMain();
            }
            return;
        }
        if (installRunning) {
            requestPause();
            return;
        }
        beginInstall();
    }

    private void requestPause() {
        if (!installRunning || pauseRequested) return;
        pauseRequested = true;
        stageText.setText("Pausing setup…");
        etaText.setText("Paused");
        downloadBtn.setText("Pausing…");
        downloadBtn.setEnabled(false);
    }

    private void onInstallPaused() {
        installRunning = false;
        pauseRequested = false;
        paused = true;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (isFinishing() || isDestroyed()) return;
        stageText.setText("Setup paused");
        etaText.setText("Paused");
        stepText.setText("Partial downloads are kept · Resume any time");
        safeText.setText("Resume whenever you're ready.");
        downloadBtn.setText("Resume setup");
        downloadBtn.setEnabled(true);
    }

    private void onInstallSuccess() {
        installRunning = false;
        pauseRequested = false;
        paused = false;
        ready = true;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (isFinishing() || isDestroyed()) return;
        displayedPercent = 100;
        updateComponentChecks(100);
        renderProgress("Setup complete", 100,
                "Python, FFmpeg, yt-dlp and aria2c · Installed");
        etaText.setText("Ready to use");
        safeText.setText("Your download engine is ready.");
        errorText.setVisibility(View.GONE);
        downloadBtn.setEnabled(true);
        downloadBtn.setText(openReadyOnly ? "Done" : "Open app");
        downloadBtn.setOnClickListener(v -> {
            if (openReadyOnly) finish();
            else openMain();
        });
        if (!openReadyOnly) {
            ui.postDelayed(this::openMain, 900);
        }
    }

    private void onInstallError(String message) {
        installRunning = false;
        pauseRequested = false;
        paused = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (isFinishing() || isDestroyed()) return;
        stageText.setText("Setup failed");
        etaText.setText("Not installed");
        stepText.setText("Check the connection and try again.");
        safeText.setText("Nothing was changed on this phone.");
        errorText.setText(message);
        errorText.setVisibility(View.VISIBLE);
        if (!detailsOpen) toggleDetails();
        downloadBtn.setText("Try again");
        downloadBtn.setEnabled(true);
    }

    private void renderProgress(String stage, int percent, String detail) {
        displayedPercent = Math.max(displayedPercent, Math.max(0, Math.min(100, percent)));
        percentText.setText(String.format(Locale.US, "%d%%", displayedPercent));
        setupRing.setProgress(displayedPercent);
        setupDots.setProgress(displayedPercent);
        if (stage != null && !stage.isEmpty()) stageText.setText(stage);
        if (detail != null && !detail.isEmpty()) stepText.setText(detail);
    }

    private void applyProgress(String stage, int percent, String detail) {
        if (isFinishing() || isDestroyed() || paused || !installRunning) return;
        if (stage != null && !stage.isEmpty()) lastStage = stage;
        if (detail != null && !detail.isEmpty()) lastDetail = detail;

        displayedPercent = Math.max(displayedPercent, Math.max(0, Math.min(100, percent)));
        percentText.setText(String.format(Locale.US, "%d%%", displayedPercent));
        setupRing.setProgress(displayedPercent);
        setupDots.setProgress(displayedPercent);
        stageText.setText(lastStage);

        String base = lastDetail.isEmpty() ? lastStage : lastDetail;
        stepText.setText(base + " · This step · " + elapsedLabel());
        etaText.setText(estimateLabel(displayedPercent));
        updateComponentChecks(displayedPercent);
    }

    private String elapsedLabel() {
        if (startedAt <= 0) return "0:00";
        long seconds = Math.max(0, (System.currentTimeMillis() - startedAt) / 1000);
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    private String estimateLabel(int percent) {
        if (percent >= 100) return "Almost done";
        long elapsed = System.currentTimeMillis() - startedAt;
        if (percent < 3 || elapsed < 4000) return "About 3 min left";
        long remaining = elapsed * (100 - percent) / Math.max(1, percent);
        long minutes = Math.max(1, Math.round(remaining / 60000.0));
        return minutes <= 1 ? "Less than a minute left" : "About " + minutes + " min left";
    }

    private void toggleDetails() {
        detailsOpen = !detailsOpen;
        detailsPanel.setVisibility(detailsOpen ? View.VISIBLE : View.GONE);
        detailsToggle.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0,
                detailsOpen ? R.drawable.ic_chevron_up_setup : R.drawable.ic_chevron_down_setup, 0);
    }

    // ------------------------------------------------------------------
    // Environment / permissions
    // ------------------------------------------------------------------

    private void refreshEnvironment() {
        if (permInternet == null) return;
        permInternet.setText("Internet permission — granted");
        permInternet.setTextColor(themeColor(com.google.android.material.R.attr.colorPrimary));

        boolean online = isOnline();
        String transport = networkTransport();
        permNetwork.setText(online
                ? "Network — connected" + (transport.isEmpty() ? "" : " (" + transport + ")")
                : "Network — no connection. Connect to Wi-Fi or mobile data.");
        permNetwork.setTextColor(themeColor(online
                ? com.google.android.material.R.attr.colorPrimary
                : com.google.android.material.R.attr.colorError));

        long freeMb = freeSpaceMb();
        long needed = SetupManager.requiredFreeMb();
        boolean needStoragePerm = Build.VERSION.SDK_INT <= 29 && !hasStoragePermission();
        if (freeMb < 0) {
            permStorage.setText("Storage — unable to check free space.");
            permStorage.setTextColor(themeColor(com.google.android.material.R.attr.colorTertiary));
        } else if (freeMb < needed) {
            permStorage.setText("Storage — only " + freeMb + " MB free (need about "
                    + needed + " MB).");
            permStorage.setTextColor(themeColor(com.google.android.material.R.attr.colorError));
        } else {
            permStorage.setText("Storage — " + freeMb + " MB free"
                    + (Build.VERSION.SDK_INT >= 30 ? " (app-private)" : ""));
            permStorage.setTextColor(themeColor(com.google.android.material.R.attr.colorPrimary));
        }
        grantStorageBtn.setVisibility(needStoragePerm ? View.VISIBLE : View.GONE);
    }

    private int themeColor(int attr) {
        return App.themeColor(this, attr,
                App.isNight(this) ? 0xFFFFFFFF : 0xFF24221C);
    }

    private boolean isOnline() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return true;
        Network network = cm.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private String networkTransport() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return "";
        Network network = cm.getActiveNetwork();
        NetworkCapabilities caps = network == null ? null : cm.getNetworkCapabilities(network);
        if (caps == null) return "";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "mobile data";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet";
        return "";
    }

    private long freeSpaceMb() {
        try {
            StatFs stat = new StatFs(getFilesDir().getAbsolutePath());
            return stat.getAvailableBytes() / (1024L * 1024L);
        } catch (Throwable t) {
            return -1;
        }
    }

    private boolean hasStoragePermission() {
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT > 29) {
            refreshEnvironment();
            return;
        }
        requestPermissions(new String[]{
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) refreshEnvironment();
    }

    // ------------------------------------------------------------------
    // Install
    // ------------------------------------------------------------------

    private void beginInstall() {
        if (startupFailed || downloadBtn == null || stageText == null) return;
        if (installRunning) return;
        refreshEnvironment();
        if (!isOnline()) {
            onInstallError("Connect to the internet first.");
            return;
        }
        long needed = SetupManager.requiredFreeMb();
        if (freeSpaceMb() >= 0 && freeSpaceMb() < needed) {
            onInstallError("Not enough free space. About " + needed + " MB is needed.");
            return;
        }

        final boolean resuming = paused;
        paused = false;
        pauseRequested = false;
        installRunning = true;
        ready = false;
        startedAt = System.currentTimeMillis();
        if (!resuming) {
            displayedPercent = 0;
            lastStage = "Starting setup";
            lastDetail = "";
            setupRing.setProgress(0);
            setupDots.setProgress(0);
            percentText.setText("0%");
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        errorText.setVisibility(View.GONE);
        downloadBtn.setEnabled(true);
        downloadBtn.setText("Pause setup");
        stageText.setText(resuming ? "Resuming setup" : "Starting setup");
        etaText.setText(resuming ? "Resuming…" : "About 3 min left");
        stepText.setText("Preparing the one-time engine download");
        safeText.setText("Safe to leave. Setup keeps going in the background.");

        final Context app = getApplicationContext();
        executor.execute(() -> {
            try {
                SetupManager.install(app, new SetupManager.Progress() {
                    @Override
                    public void onProgress(String stage, int percent, String detail) {
                        ui.post(() -> applyProgress(stage, percent, detail));
                    }

                    @Override
                    public boolean isPaused() {
                        return pauseRequested || isFinishing() || isDestroyed();
                    }
                });
                ui.post(this::onInstallSuccess);
            } catch (SetupManager.PauseException e) {
                ui.post(this::onInstallPaused);
            } catch (Throwable e) {
                Log.e(TAG, "install failed", e);
                final String msg = describe(e);
                ui.post(() -> onInstallError(msg));
            }
        });
    }

    private static String describe(Throwable e) {
        StringBuilder sb = new StringBuilder();
        Throwable t = e;
        int depth = 0;
        while (t != null && depth++ < 6) {
            if (sb.length() > 0) sb.append("\nCaused by: ");
            sb.append(t.getClass().getName());
            if (t.getMessage() != null && !t.getMessage().isEmpty()) {
                sb.append(": ").append(t.getMessage());
            }
            t = t.getCause();
        }
        return sb.toString();
    }

    private void updateComponentChecks(int percent) {
        if (componentList == null) return;
        componentList.setText(
                "Python runtime (14 MB)  ·  " + componentState(percent, 1, 35) + "\n" +
                "FFmpeg (34 MB)  ·  " + componentState(percent, 35, 67) + "\n" +
                "yt-dlp (3 MB)  ·  " + componentState(percent, 67, 79) + "\n" +
                "aria2c (4 MB)  ·  " + componentState(percent, 79, 96));
    }

    private static String componentState(int percent, int started, int done) {
        if (percent >= done) return "ready";
        if (percent >= started) return "downloading";
        return "waiting";
    }

    private void openMain() {
        if (opened) return;
        opened = true;
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
