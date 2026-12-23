// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.activities;
import com.nenostudio.nelyo.utils.LibraryLoader;
import com.nenostudio.nelyo.utils.MediaUrlUtils;
import com.nenostudio.nelyo.utils.SafeLaunch;
import com.nenostudio.nelyo.extractors.ImageExtractor;
import com.nenostudio.nelyo.extractors.LinkScanner;
import com.nenostudio.nelyo.extractors.ScanErrorFormatter;
import com.nenostudio.nelyo.cookies.CookieNormalizer;
import com.nenostudio.nelyo.cookies.CookieStore;
import com.nenostudio.nelyo.playlists.PlaylistSession;
import com.nenostudio.nelyo.downloads.DownloadQueueManager;
import com.nenostudio.nelyo.downloads.DownloadStore;
import com.nenostudio.nelyo.downloads.PhotoDownloader;
import com.nenostudio.nelyo.downloads.YtdlpRequestBuilder;
import com.nenostudio.nelyo.downloads.YtdlpUpdater;
import com.nenostudio.nelyo.managers.SetupManager;
import com.nenostudio.nelyo.models.AudioTrack;
import com.nenostudio.nelyo.models.DownloadJob;
import com.nenostudio.nelyo.models.QualityOptions;
import com.nenostudio.nelyo.models.PlaylistEntry;
import com.nenostudio.nelyo.models.DownloadProgressTracker;
import com.nenostudio.nelyo.models.DownloadRecord;
import com.nenostudio.nelyo.models.ScanResult;
import com.nenostudio.nelyo.notifications.DownloadNotifier;
import com.nenostudio.nelyo.App;
import com.nenostudio.nelyo.R;
import com.nenostudio.nelyo.updates.UpdateChecker;
import com.nenostudio.nelyo.updates.UpdateDialog;
import com.nenostudio.nelyo.updates.UpdateInfo;
import com.nenostudio.nelyo.updates.UpdateManager;
import com.nenostudio.nelyo.updates.UpdatePreferences;
import android.text.format.DateFormat;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.SwitchCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.yausername.youtubedl_common.SharedPrefsHelper;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/**
 * Native Android front-end for yt-dlp.
 *
 * yt-dlp is a Python program, so the app uses "youtubedl-android", which runs
 * a CPython runtime, yt-dlp and ffmpeg. The heavy runtime files are downloaded
 * once by SetupActivity (see SetupManager/LibraryLoader) instead of being
 * bundled in this APK. The user never runs Python or a terminal: everything
 * happens through this UI.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "UltimateDL";
    private static final int REQ_COOKIES = 1001;
    private static final int REQ_STORAGE = 1002;
    private static final int REQ_PLAYLIST = 1003;
    private static final int REQ_PERMISSIONS = 1004;
    private static final int REQ_DOWNLOAD_DIR = 1005;

    public static final String EXTRA_OPEN_UPDATES = "open_updates";
    public static final String EXTRA_OPEN_DOWNLOADS = "open_downloads";
    private static boolean autoUpdateCheckedThisProcess = false;

    private static final String[] SUBS = {null, "en", "bn", "en,bn", "all"};

    /** Frames of log text are flushed at most this often, off the download threads. */
    private static final long LOG_FLUSH_MS = 400;
    private static final int LOG_MAX_CHARS = 48000;
    /** Progress is pushed to the UI at most this often (except urgent stage/100% updates). */
    private static final long PROGRESS_UI_MS = 200;

    // Audio selection modes must match @array/audio_modes
    private static final int AUDIO_AUTO = 0;
    private static final int AUDIO_PICK = 1;
    private static final int AUDIO_ALL = 2;

    /** aria2c's executable ships in the APK; setup installs its libraries. */
    private boolean hasAria2c() {
        return SetupManager.aria2cReady(this);
    }

    private EditText urlInput, cookiesInput, customArgsInput;
    private Spinner mergeSpin, subsSpin, audioModeSpin, trackSpin, themeSpin, accentSpin;
    private ChipGroup qualityChips, audioQualityChips;
    private MaterialButtonToggleGroup typeToggle;
    private CheckBox ariaBox;

    private Button scanBtn, downloadBtn, cancelBtn, cookiesBtn, updateBtn, copyLogBtn;
    private Button checkAppUpdateBtn, downloadAppUpdateBtn;
    private TextView appCurrentVersionText, appLatestVersionText, appLastCheckedText, appUpdateStatusText;
    private UpdateInfo availableAppUpdate = null;
    private Button pasteBtn, clearDownloadsBtn, setupBtn, clearLogBtn, pauseBtn;
    private Button playlistSelectBtn, playlistSelectAllBtn;
    private Button manageCookiesBtn, importCookiesBtn, managePermissionsBtn, openLicensesBtn;
    private Button chooseDownloadPathBtn, resetDownloadPathBtn;
    private SwitchCompat dynamicColorSwitch, playlistSwitch, embedMetaSwitch;
    private SwitchCompat embedThumbSwitch, embedSubsSwitch, downloadNotifSwitch;
    private ProgressBar scanProgress, progressBar;
    private TextView scanStatus, platformText, outputText, statusText, logText, selectedTrackText;
    private TextView audioSourceText, engineText, playlistInfo, playlistSummary, cookieSummary;
    private TextView playlistCardTitle, formatHint, audioQualityLabel, notifPermStatus;
    private TextView downloadPathText, homeDownloadPathHint, allPermissionsSummary;
    private boolean updatingNotifSwitch = false;
    private boolean pendingEnableNotifFromPermission = false;
    private boolean pendingPickDownloadDirFromPermission = false;
    private MaterialSwitch imageAudioSwitch;
    private ScrollView logScroll;

    private MaterialToolbar toolbar;
    private MaterialButton videoTypeBtn, audioTypeBtn;
    private BottomNavigationView bottomNav;
    private View homeContent, downloadsContent, logsContent, settingsContent;
    private View downloadsEmpty, advancedBody;
    private LinearLayout downloadsList;
    private ImageView advancedChevron;

    private View resultsCard;
    private ImageView resultThumb;
    private TextView resultTitle, resultMeta, resultFormats, resultTracks;
    private View playlistCard;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private DownloadQueueManager queueManager;
    private final List<AudioTrack> tracks = new ArrayList<>();
    /** Selectable entries of the scanned playlist (empty for a single video). */
    private final List<PlaylistEntry> playlistEntries = new ArrayList<>();
    /** Values aligned with qualityChips; item 0 is null ("best"). */
    private final List<Integer> qualityHeights = new ArrayList<>();
    /** Values aligned with audioQualityChips; item 0 is null ("best"). */
    private final List<String> audioQualityValues = new ArrayList<>();
    private final List<DownloadRecord> downloadRecords = new ArrayList<>();
    private final Map<String, View> downloadViews = new LinkedHashMap<>();
    private final StringBuilder logBuilder = new StringBuilder();
    private ArrayAdapter<String> trackAdapter;
    private DownloadJob activeJob() {
        return queueManager == null ? null : queueManager.activeJob();
    }

    private String activeDownloadId() {
        return queueManager == null ? null : queueManager.activeDownloadId();
    }
    private int currentTab = R.id.nav_home;
    private String scannedTitle = null;
    private boolean scannedIsPlaylist = false;
    /** True when the scanned Instagram post contains only photos (no video). */
    private boolean scannedImageOnly = false;
    /** Original sound bundled with a photo post, when the platform exposes one. */
    private String scannedImageAudioUrl = "";
    private String scannedImageAudioTitle = "";
    private String scannedImageAudioFormat = "";
    private int scannedImageAudioDuration;
    /** Invalidates late scan results when the link changes while scanning. */
    private int scanGeneration = 0;
    /** Highest audio bitrate yt-dlp reported for the scanned video (kbps). */
    private int scannedMaxAudioKbps = 0;

    /** Log lines are buffered on worker threads and flushed to the TextView in batches. */
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final StringBuilder pendingLog = new StringBuilder();
    private final Object logLock = new Object();
    private boolean logFlushScheduled = false;
    private final Runnable flushLogTask = this::flushLog;


    private volatile String cookiesPath = null;
    private final CookieNormalizer cookieNormalizer = new CookieNormalizer();
    private volatile boolean scanning = false;
    private volatile boolean updating = false;
    private volatile boolean busy = false;
    private volatile boolean ready = false;
    /** Set when startup fails; prevents onResume from touching half-bound views. */
    private boolean startupFailed = false;
    /** URL whose formats are currently reflected in the quality selector. */
    private String scannedUrl = null;

    private static String languageLabel(String lang) {
        return MediaUrlUtils.languageLabel(lang);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        try {
            App.applyTheme(this);
        } catch (Throwable ignored) { }
        super.onCreate(savedInstanceState);
        App.applyDynamicColor(this);
        try {
        if (!SetupManager.isReady(this)) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_main);
        queueManager = createDownloadQueueManager();

        urlInput = findViewById(R.id.urlInput);
        cookiesInput = findViewById(R.id.cookiesInput);
        customArgsInput = findViewById(R.id.customArgsInput);
        cookiesInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                String p = s.toString().trim();
                cookiesPath = p.isEmpty() ? null : p;
            }
        });
        typeToggle = findViewById(R.id.typeToggle);
        videoTypeBtn = findViewById(R.id.videoBtn);
        audioTypeBtn = findViewById(R.id.audioBtn);
        formatHint = findViewById(R.id.formatHint);
        audioQualityLabel = findViewById(R.id.audioQualityLabel);
        qualityChips = findViewById(R.id.qualityChips);
        audioQualityChips = findViewById(R.id.audioQualityChips);
        audioSourceText = findViewById(R.id.audioSourceText);
        mergeSpin = findViewById(R.id.mergeSpin);
        subsSpin = findViewById(R.id.subsSpin);
        audioModeSpin = findViewById(R.id.audioModeSpin);
        trackSpin = findViewById(R.id.trackSpin);
        ariaBox = findViewById(R.id.ariaBox);
        if (!hasAria2c()) ariaBox.setVisibility(View.GONE);

        scanBtn = findViewById(R.id.scanBtn);
        scanProgress = findViewById(R.id.scanProgress);
        scanStatus = findViewById(R.id.scanStatus);
        downloadBtn = findViewById(R.id.downloadBtn);
        cancelBtn = findViewById(R.id.cancelBtn);
        pauseBtn = findViewById(R.id.pauseBtn);
        cookiesBtn = findViewById(R.id.cookiesBtn);
        updateBtn = findViewById(R.id.updateBtn);
        checkAppUpdateBtn = findViewById(R.id.checkAppUpdateBtn);
        downloadAppUpdateBtn = findViewById(R.id.downloadAppUpdateBtn);
        appCurrentVersionText = findViewById(R.id.appCurrentVersionText);
        appLatestVersionText = findViewById(R.id.appLatestVersionText);
        appLastCheckedText = findViewById(R.id.appLastCheckedText);
        appUpdateStatusText = findViewById(R.id.appUpdateStatusText);
        platformText = findViewById(R.id.platformText);
        outputText = findViewById(R.id.outputText);
        statusText = findViewById(R.id.statusText);
        logText = findViewById(R.id.logText);
        logScroll = findViewById(R.id.logScroll);
        copyLogBtn = findViewById(R.id.copyLogBtn);
        selectedTrackText = findViewById(R.id.selectedTrackText);
        progressBar = findViewById(R.id.progressBar);
        engineText = findViewById(R.id.engineText);

        toolbar = findViewById(R.id.toolbar);
        bottomNav = findViewById(R.id.bottomNav);
        homeContent = findViewById(R.id.homeContent);
        downloadsContent = findViewById(R.id.downloadsContent);
        logsContent = findViewById(R.id.logsContent);
        settingsContent = findViewById(R.id.settingsContent);
        downloadsList = findViewById(R.id.downloadsList);
        downloadsEmpty = findViewById(R.id.downloadsEmpty);
        advancedBody = findViewById(R.id.advancedBody);
        advancedChevron = findViewById(R.id.advancedChevron);

        resultsCard = findViewById(R.id.resultsCard);
        playlistCard = findViewById(R.id.playlistCard);
        playlistInfo = findViewById(R.id.playlistInfo);
        playlistSummary = findViewById(R.id.playlistSummary);
        playlistCardTitle = findViewById(R.id.playlistCardTitle);
        imageAudioSwitch = findViewById(R.id.imageAudioSwitch);
        if (imageAudioSwitch != null) {
            imageAudioSwitch.setOnCheckedChangeListener(
                    (buttonView, isChecked) -> updateDownloadActionLabel());
        }
        playlistSelectBtn = findViewById(R.id.playlistSelectBtn);
        playlistSelectAllBtn = findViewById(R.id.playlistSelectAllBtn);
        resultThumb = findViewById(R.id.resultThumb);
        resultTitle = findViewById(R.id.resultTitle);
        resultMeta = findViewById(R.id.resultMeta);
        resultFormats = findViewById(R.id.resultFormats);
        resultTracks = findViewById(R.id.resultTracks);

        logText.setText("");

        List<String> labels = new ArrayList<>();
        labels.add("Auto (recommended)");
        trackAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, labels);
        trackAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        trackSpin.setAdapter(trackAdapter);

        resetQualityOptions();
        resetAudioQualityOptions();

        AdapterView.OnItemSelectedListener summaryListener =
                new AdapterView.OnItemSelectedListener() {
                    public void onItemSelected(AdapterView<?> parent, View v,
                                               int position, long id) {
                        updateTrackSummary();
                        refreshAudioQualityForSelection();
                    }
                    public void onNothingSelected(AdapterView<?> parent) { }
                };
        audioModeSpin.setOnItemSelectedListener(summaryListener);
        trackSpin.setOnItemSelectedListener(summaryListener);

        urlInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                String u = extractUrl(s.toString());
                if (!Objects.equals(u, scannedUrl)) {
                    // Scan data belongs to the previous link: never offer stale
                    // qualities or audio format ids for a different video.
                    scanGeneration++;
                    boolean hadScan = scannedUrl != null;
                    scannedUrl = null;
                    scannedIsPlaylist = false;
                    scannedImageOnly = false;
                    playlistEntries.clear();
                    if (playlistCard != null) playlistCard.setVisibility(View.GONE);
                    if (hadScan) {
                        resetQualityOptions();
                        resetAudioQualityOptions();
                    }
                    if (!tracks.isEmpty()) {
                        tracks.clear();
                        resetTrackAdapter();
                        updateTrackSummary();
                    }
                    resultsCard.setVisibility(View.GONE);
                    scannedTitle = null;
                    configureImageMode();
                    updateDownloadActionLabel();
                }
                platformText.setText("Platform: " + (u == null ? "—" : detectPlatform(u)));
                outputText.setText("Output: "
                        + (u == null ? "—" : outputDescription(u, scannedMediaType())));
            }
        });

        scanBtn.setOnClickListener(v -> scanLink());
        downloadBtn.setOnClickListener(v -> startDownload());
        cancelBtn.setOnClickListener(v -> cancelDownload());
        pauseBtn.setOnClickListener(v -> pauseResumeDownload());
        cookiesBtn.setOnClickListener(v -> pickCookies());
        updateBtn.setOnClickListener(v -> updateYtdlp());
        if (checkAppUpdateBtn != null) checkAppUpdateBtn.setOnClickListener(v -> manualAppUpdateCheck());
        if (downloadAppUpdateBtn != null) downloadAppUpdateBtn.setOnClickListener(v -> {
            if (availableAppUpdate != null) UpdateDialog.show(this, availableAppUpdate, true, (started) -> refreshUpdateUi());
        });

        typeToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            String u = extractUrl(urlInput.getText().toString().trim());
            outputText.setText("Output: "
                    + (u == null ? "—" : outputDescription(u, scannedMediaType())));
            updateFormatSections();
            refreshAudioQualityForSelection();
            refreshImageModeUi();
        });
        updateFormatSections();

        View advancedHeader = findViewById(R.id.advancedHeader);
        advancedHeader.setOnClickListener(v -> {
            boolean show = advancedBody.getVisibility() != View.VISIBLE;
            advancedBody.setVisibility(show ? View.VISIBLE : View.GONE);
            advancedChevron.setImageResource(show
                    ? R.drawable.ic_chevron_up : R.drawable.ic_chevron_down);
        });

        bottomNav.setOnItemSelectedListener(item -> {
            showTab(item.getItemId());
            return true;
        });
        showTab(R.id.nav_home);

        setupSettings();

        pasteBtn = findViewById(R.id.pasteBtn);
        pasteBtn.setOnClickListener(v -> pasteFromClipboard());
        clearDownloadsBtn = findViewById(R.id.clearDownloadsBtn);
        clearDownloadsBtn.setOnClickListener(v -> clearDownloadHistory());
        setupBtn = findViewById(R.id.setupBtn);
        setupBtn.setOnClickListener(v ->
                startActivity(new Intent(this, SetupActivity.class)
                        .putExtra(SetupActivity.EXTRA_OPEN_READY, true)));
        clearLogBtn = findViewById(R.id.clearLogBtn);
        clearLogBtn.setOnClickListener(v -> clearLog());
        copyLogBtn.setOnClickListener(v -> copyLogToClipboard());
        playlistSelectBtn.setOnClickListener(v -> openPlaylistPicker());
        playlistSelectAllBtn.setOnClickListener(v -> {
            for (PlaylistEntry entry : playlistEntries) entry.selected = true;
            updatePlaylistUi();
        });

        loadDownloadHistory();

        Intent incoming = getIntent();
        handleIncomingIntent(incoming);

        if (PermissionActivity.shouldAutoPrompt(this)
                && (incoming == null || !Intent.ACTION_SEND.equals(incoming.getAction()))) {
            startActivityForResult(new Intent(this, PermissionActivity.class), REQ_PERMISSIONS);
        }

        CookieStore.importLegacy(this);
        refreshActiveCookies();
        refreshNotificationSettingsUi();
        executor.execute(this::initialize);
        } catch (Throwable t) {
            startupFailed = true;
            SafeLaunch.showFatal(this, "MainActivity.onCreate", t);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (startupFailed) return;
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent incoming) {
        if (incoming == null) return;
        if (Intent.ACTION_SEND.equals(incoming.getAction())
                && incoming.getType() != null
                && incoming.getType().startsWith("text/")) {
            String shared = incoming.getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null && urlInput != null) {
                urlInput.setText(shared);
                if (bottomNav != null) bottomNav.setSelectedItemId(R.id.nav_home);
            }
        } else if (incoming.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false)) {
            if (bottomNav != null) bottomNav.setSelectedItemId(R.id.nav_downloads);
            else showTab(R.id.nav_downloads);
        } else if (incoming.getBooleanExtra(EXTRA_OPEN_UPDATES, false)) {
            if (bottomNav != null) bottomNav.setSelectedItemId(R.id.nav_settings);
            else showTab(R.id.nav_settings);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (startupFailed) return;
        // Cookie profiles and OS notification permissions may have changed.
        refreshActiveCookies();
        refreshNotificationSettingsUi();
    }

    private void refreshActiveCookies() {
        CookieStore.Profile active = CookieStore.active(this);
        if (active != null) {
            File file = CookieStore.fileFor(this, active.id);
            if (file != null && file.isFile()) {
                cookiesPath = file.getAbsolutePath();
                if (cookiesInput != null
                        && !cookiesPath.contentEquals(cookiesInput.getText())) {
                    cookiesInput.setText(cookiesPath);
                }
            }
        }
        if (cookieSummary != null) {
            if (active == null) {
                cookieSummary.setText("No cookie profile active");
                if (cookiesPath != null && !new File(cookiesPath).isFile()) {
                    cookiesPath = null;
                    if (cookiesInput != null) cookiesInput.setText("");
                }
            } else {
                cookieSummary.setText(active.name + " · " + active.cookieCount
                        + " cookies · active");
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!startupFailed && queueManager != null) {
            queueManager.persistResumableState(false);
        }
    }

    @Override
    protected void onDestroy() {
        if (queueManager != null) {
            if (queueManager.hasActiveJob()) {
                DownloadNotifier.cancel(this);
            }
            if (!startupFailed) {
                queueManager.shutdown();
            }
        }
        executor.shutdownNow();
        uiHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // Initialization
    // ------------------------------------------------------------------

    private void initialize() {
        try {
            Context app = getApplicationContext();
            LibraryLoader.init(app);
            final String version = YoutubeDL.getInstance().versionName(app);
            runOnUiThread(() -> {
                ready = true;
                statusText.setText("Ready");
                if (engineText != null) {
                    engineText.setText("yt-dlp " + version + " · ready");
                }
                appendLog("Initialized. yt-dlp " + version);
                scanBtn.setEnabled(true);
                downloadBtn.setEnabled(true);
                updateBtn.setEnabled(true);
            });
        } catch (Throwable e) {
            Log.e(TAG, "init failed", e);
            runOnUiThread(() -> {
                statusText.setText("Initialization failed");
                if (engineText != null) {
                    engineText.setText("yt-dlp failed to load — run setup to repair");
                }
                appendLog("INIT ERROR: " + e.getMessage());
            });
        }
    }

    // ------------------------------------------------------------------
    // URL / platform helpers
    // ------------------------------------------------------------------

    private String extractUrl(String text) {
        return MediaUrlUtils.extractUrl(text);
    }

    private List<String> extractUrls(String text) {
        return MediaUrlUtils.extractUrls(text);
    }

    private String detectPlatform(String url) {
        return MediaUrlUtils.detectPlatform(url);
    }

    private String friendlyScanError(String url, String raw) {
        return ScanErrorFormatter.friendly(url, raw);
    }

    private static boolean isNoVideoError(String raw) {
        return ScanErrorFormatter.isNoVideoError(raw);
    }

    private static boolean isAuthOrAgeError(String raw) {
        return ScanErrorFormatter.isAuthOrAgeError(raw);
    }

    private static boolean isInstagramAuthError(String raw) {
        return ScanErrorFormatter.isInstagramAuthError(raw);
    }

    private String type() {
        if (scannedImageOnly) {
            return imageAudioOnly() ? "Audio" : "Photo";
        }
        return typeToggle.getCheckedButtonId() == R.id.audioBtn ? "Audio" : "Video";
    }

    private String scannedMediaType() {
        return type();
    }

    /** True while an image post is set to save only its bundled sound. */
    private boolean imageAudioOnly() {
        return scannedImageOnly && hasScannedImageAudio()
                && typeToggle != null
                && typeToggle.getCheckedButtonId() == R.id.audioBtn;
    }

    // ------------------------------------------------------------------
    // Dynamic quality choices (only resolutions the scanned video really has)
    // ------------------------------------------------------------------

    private Chip addChoiceChip(ChipGroup group, String label, boolean checked) {
        Chip chip = (Chip) getLayoutInflater().inflate(
                R.layout.item_choice_chip, group, false);
        chip.setId(View.generateViewId());
        chip.setText(label);
        chip.setChecked(checked);
        group.addView(chip);
        return chip;
    }

    private int checkedChipIndex(ChipGroup group) {
        int id = group.getCheckedChipId();
        if (id == View.NO_ID) return -1;
        View chip = group.findViewById(id);
        return chip == null ? -1 : group.indexOfChild(chip);
    }

    private void resetQualityOptions() {
        qualityHeights.clear();
        qualityChips.removeAllViews();
        qualityHeights.add(null);
        addChoiceChip(qualityChips, "Best quality", true);
    }

    /**
     * Rebuilds the quality chips from the heights yt-dlp actually reported.
     * "Best quality" always selects the highest available stream, so the max
     * height is not repeated as a separate entry.
     */
    private void applyScannedQualities(List<Integer> heights) {
        qualityHeights.clear();
        qualityChips.removeAllViews();

        qualityHeights.addAll(QualityOptions.spinnerHeights(heights));
        addChoiceChip(qualityChips, QualityOptions.bestLabel(heights), true);
        for (int i = 1; i < qualityHeights.size(); i++) {
            addChoiceChip(qualityChips,
                    QualityOptions.heightLabel(qualityHeights.get(i)), false);
        }
    }

    private void resetAudioQualityOptions() {
        scannedMaxAudioKbps = 0;
        audioQualityValues.clear();
        audioQualityChips.removeAllViews();
        audioQualityValues.add(null);
        addChoiceChip(audioQualityChips, "Best quality", true);
        if (audioSourceText != null) {
            audioSourceText.setText("Source audio: scan a link to detect");
        }
    }

    private void applyScannedAudioQuality(int maxKbps) {
        scannedMaxAudioKbps = maxKbps;
        renderAudioQualityOptions(maxKbps);
    }

    private void renderAudioQualityOptions(int sourceKbps) {
        audioQualityValues.clear();
        audioQualityChips.removeAllViews();

        audioQualityValues.addAll(QualityOptions.audioQualityChoices(sourceKbps));
        addChoiceChip(audioQualityChips,
                QualityOptions.bestAudioLabel(sourceKbps), true);
        for (int i = 1; i < audioQualityValues.size(); i++) {
            String value = audioQualityValues.get(i);
            addChoiceChip(audioQualityChips, value.replace("k", " kbps"), false);
        }

        if (audioSourceText != null) {
            audioSourceText.setText(sourceKbps > 0
                    ? "Source audio: up to " + sourceKbps + " kbps"
                    : "Source audio: bitrate not reported");
        }
    }

    /**
     * Video mode hides audio-only controls and vice versa. Photo posts have no
     * re-encoding options at all, so every quality/container section is hidden
     * and only the Photos / Audio only switch remains visible.
     */
    private void updateFormatSections() {
        boolean audioOnly = typeToggle != null
                && typeToggle.getCheckedButtonId() == R.id.audioBtn;
        boolean imagePost = scannedImageOnly;
        int videoVisibility = (audioOnly || imagePost) ? View.GONE : View.VISIBLE;
        View videoLabel = findViewById(R.id.videoQualityLabel);
        if (videoLabel != null) videoLabel.setVisibility(videoVisibility);
        if (qualityChips != null) qualityChips.setVisibility(videoVisibility);
        View containerLabel = findViewById(R.id.containerLabel);
        if (containerLabel != null) containerLabel.setVisibility(videoVisibility);
        View subtitlesLabel = findViewById(R.id.subtitlesLabel);
        if (subtitlesLabel != null) subtitlesLabel.setVisibility(videoVisibility);
        if (mergeSpin != null) mergeSpin.setVisibility(videoVisibility);
        if (subsSpin != null) subsSpin.setVisibility(videoVisibility);

        int audioVisibility = imagePost ? View.GONE : View.VISIBLE;
        if (audioQualityLabel != null) {
            audioQualityLabel.setVisibility(audioVisibility);
        }
        if (audioQualityChips != null) {
            audioQualityChips.setVisibility(audioVisibility);
        }
        if (audioSourceText != null) {
            audioSourceText.setVisibility(audioVisibility);
        }

        View advancedHeader = findViewById(R.id.advancedHeader);
        View advancedBody = findViewById(R.id.advancedBody);
        if (advancedHeader != null) {
            advancedHeader.setVisibility(imagePost ? View.GONE : View.VISIBLE);
        }
        if (imagePost && advancedBody != null) {
            advancedBody.setVisibility(View.GONE);
        }
        if (imagePost && advancedChevron != null) {
            advancedChevron.setImageResource(R.drawable.ic_chevron_down);
        }
    }

    /**
     * Photo posts reuse the Video/Audio switch: Photos saves the gallery,
     * Audio only saves just the bundled original sound. Non-photo links keep
     * their normal Video/Audio labels.
     */
    private void configureImageMode() {
        if (typeToggle == null || videoTypeBtn == null || audioTypeBtn == null) return;
        boolean hasAudio = hasScannedImageAudio();
        if (scannedImageOnly) {
            videoTypeBtn.setText("Photos");
            audioTypeBtn.setText("Audio only");
            audioTypeBtn.setVisibility(hasAudio ? View.VISIBLE : View.GONE);
            typeToggle.check(R.id.videoBtn);
            if (formatHint != null) {
                formatHint.setText(hasAudio
                        ? "Save the original photos, or switch to Audio only for the slideshow sound."
                        : "Each selected photo keeps its original resolution and format.");
            }
            if (imageAudioSwitch != null) {
                // Photos means photos only unless the user opts into the sound.
                imageAudioSwitch.setChecked(false);
            }
        } else {
            videoTypeBtn.setText("Video");
            audioTypeBtn.setText("Audio");
            audioTypeBtn.setVisibility(View.VISIBLE);
            typeToggle.check(R.id.videoBtn);
            if (formatHint != null) {
                formatHint.setText("Quality choices come from the fetched link.");
            }
        }
        updateFormatSections();
        refreshImageModeUi();
    }

    /** Keeps the photo gallery, audio switch and download label in sync. */
    private void refreshImageModeUi() {
        if (!scannedImageOnly) {
            if (imageAudioSwitch != null) imageAudioSwitch.setVisibility(View.GONE);
            return;
        }
        boolean audioOnly = imageAudioOnly();
        if (imageAudioSwitch != null) {
            imageAudioSwitch.setText(imageAudioLabel());
            imageAudioSwitch.setVisibility(hasScannedImageAudio() && !audioOnly
                    ? View.VISIBLE : View.GONE);
        }
        if (audioOnly) {
            // Selection is irrelevant when only the slideshow sound is saved.
            if (playlistCard != null) playlistCard.setVisibility(View.GONE);
        } else if ((scannedIsPlaylist || scannedImageOnly) && !playlistEntries.isEmpty()) {
            if (playlistCard != null) playlistCard.setVisibility(View.VISIBLE);
            updatePlaylistUi();
        }
        updateDownloadActionLabel();
    }

    /** Re-renders audio targets for the chosen language track, if one is selected. */
    private void refreshAudioQualityForSelection() {
        if (audioQualityChips == null) return;
        if (scannedMaxAudioKbps <= 0 && tracks.isEmpty()) return;
        int sourceKbps = scannedMaxAudioKbps;
        AudioTrack t = chosenTrack();
        if (t != null && t.abr > 0) sourceKbps = (int) Math.round(t.abr);
        renderAudioQualityOptions(sourceKbps);
    }

    /** Value captured from the UI; null means "best for the selected track". */
    private String selectedAudioQuality() {
        int pos = checkedChipIndex(audioQualityChips);
        if (pos <= 0 || pos >= audioQualityValues.size()) return null;
        return audioQualityValues.get(pos);
    }

    /** Height captured from the UI before work moves to a background thread. */
    private Integer selectedHeight() {
        int pos = checkedChipIndex(qualityChips);
        if (pos <= 0 || pos >= qualityHeights.size()) return null;
        return qualityHeights.get(pos);
    }

    private void resetTrackAdapter() {
        List<String> labels = new ArrayList<>();
        labels.add("Auto (recommended)");
        trackAdapter.clear();
        trackAdapter.addAll(labels);
        trackAdapter.notifyDataSetChanged();
        trackSpin.setSelection(0);
    }

    // ------------------------------------------------------------------
    // SCAN LINK
    // ------------------------------------------------------------------

    /** Parse every standalone audio language track from a yt-dlp JSON blob. */
    private void scanLink() {
        final String url = extractUrl(urlInput.getText().toString().trim());
        if (url == null) {
            toast("Enter or paste a valid link first");
            return;
        }
        if (scanning || updating) {
            toast(updating ? "Wait for yt-dlp update to finish" : "Scan is already running");
            return;
        }
        final boolean detectPlaylists = playlistSwitch.isChecked();
        final int generation = ++scanGeneration;
        scanning = true;
        refreshBusyUi();
        runOnUiThread(() -> {
            resultsCard.setVisibility(View.GONE);
            playlistCard.setVisibility(View.GONE);
            resultThumb.setVisibility(View.GONE);
            scanProgress.setVisibility(View.VISIBLE);
            scanProgress.setIndeterminate(true);
            scanStatus.setVisibility(View.VISIBLE);
            scanStatus.setText(detectPlaylists
                    ? "Scanning link… reading videos, formats and languages"
                    : "Scanning link… reading formats and languages");
            if (activeJob() == null) statusText.setText("Scanning link...");
            appendLog("Scanning link: " + url);
            scannedUrl = null;
            scannedTitle = null;
            scannedIsPlaylist = false;
            scannedImageOnly = false;
            scannedImageAudioUrl = "";
            scannedImageAudioTitle = "";
            scannedImageAudioFormat = "";
            scannedImageAudioDuration = 0;
            if (imageAudioSwitch != null) {
                imageAudioSwitch.setVisibility(View.GONE);
                imageAudioSwitch.setChecked(false);
            }
            configureImageMode();
            playlistEntries.clear();
            resetQualityOptions();
            resetAudioQualityOptions();
            tracks.clear();
            resetTrackAdapter();
            updateDownloadActionLabel();
        });

        executor.execute(() -> {
            try {
                final ScanResult result = collectScan(url, detectPlaylists);
                runOnUiThread(() -> {
                    if (generation != scanGeneration) {
                        scanning = false;
                        refreshBusyUi();
                        return;
                    }
                    applyScanResult(url, result);
                    scanning = false;
                    refreshBusyUi();
                });
            } catch (Throwable e) {
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                final String friendly = friendlyScanError(url, msg);
                final boolean noVideo = isNoVideoError(msg);
                final boolean instagram = "Instagram".equals(detectPlatform(url));
                final boolean hasCookies = (cookiesPath != null && !cookiesPath.isEmpty())
                        || CookieStore.active(this) != null;
                final ScanResult fallback = tryFallbackImages(url);
                if (fallback != null) {
                    runOnUiThread(() -> {
                        if (generation != scanGeneration) {
                            scanning = false;
                            refreshBusyUi();
                            return;
                        }
                        appendLog("yt-dlp found no video; using the image extractor.");
                        applyScanResult(url, fallback);
                        scanning = false;
                        refreshBusyUi();
                    });
                    return;
                }
                runOnUiThread(() -> {
                    if (generation != scanGeneration) {
                        scanning = false;
                        refreshBusyUi();
                        return;
                    }
                    scanProgress.setVisibility(View.GONE);
                    scanStatus.setVisibility(View.VISIBLE);
                    scanStatus.setText(friendly);
                    if (activeJob() == null) {
                        statusText.setText(noVideo ? "No video found" : "Scan failed");
                    }
                    appendLog("SCAN ERROR: " + msg);
                    if (!friendly.equals(msg)) appendLog(friendly);
                    if (instagram && !hasCookies && isInstagramAuthError(msg)) {
                        appendLog("TIP: Instagram needs cookies for this post — add a profile in Settings → Cookie profiles.");
                    } else if (!hasCookies && isAuthOrAgeError(msg)) {
                        appendLog("TIP: this site wants a sign-in or age check — add a cookie profile in Settings → Cookie profiles.");
                    }
                    scanning = false;
                    refreshBusyUi();
                });
            }
        });
    }

    private LinkScanner scanner() {
        return new LinkScanner(this, this::preparedCookiesPath, this::appendLog);
    }

    private ScanResult collectScan(String url, boolean detectPlaylists) throws Exception {
        return scanner().collectScan(url, detectPlaylists);
    }

    private ScanResult tryFallbackImages(String url) {
        return scanner().tryFallbackImages(url);
    }

    private void applyScanResult(String url, ScanResult result) {
        String meta;
        if (result.imageOnly) {
            meta = result.platform + "  •  " + result.imageCount
                    + (result.imageCount == 1 ? " photo" : " photos")
                    + (result.uploader == null || result.uploader.isEmpty()
                    ? "" : "  •  " + result.uploader);
        } else if (result.playlist) {
            String counts = result.videoEntries + (result.videoEntries == 1
                    ? " video" : " videos");
            if (result.imageCount > 0) {
                counts += " + " + result.imageCount
                        + (result.imageCount == 1 ? " photo" : " photos");
            }
            meta = "Playlist  •  " + counts;
            if (result.duration > 0) {
                meta += "  •  " + PlaylistEntry.formatDuration(result.duration);
            }
            if (result.uploader != null && !result.uploader.isEmpty()) {
                meta += "  •  " + result.uploader;
            }
        } else {
            meta = result.platform
                    + (result.duration > 0
                    ? "  •  " + PlaylistEntry.formatDuration(result.duration) : "")
                    + (result.uploader == null || result.uploader.isEmpty()
                    ? "" : "  •  " + result.uploader);
        }

        int bestHeight = QualityOptions.maxHeight(result.heights);
        String formatSummary;
        StringBuilder trackList = new StringBuilder();
        if (result.imageOnly) {
            boolean audio = result.imageAudioUrl != null
                    && !result.imageAudioUrl.trim().isEmpty();
            formatSummary = result.imageCount
                    + (result.imageCount == 1 ? " photo" : " photos")
                    + "  •  original resolution  •  original file format"
                    + (audio ? "  •  audio available" : "");
            trackList.append("Image gallery — each photo is saved at its original "
                    + "resolution and format.\n");
            if (audio) {
                String duration = PlaylistEntry.formatDuration(result.imageAudioDuration);
                String format = result.imageAudioFormat == null
                        || result.imageAudioFormat.trim().isEmpty()
                        ? "MP3" : result.imageAudioFormat.toUpperCase(Locale.ROOT);
                trackList.append("Photos keeps the slideshow; Audio only saves the "
                        + "original sound.\n");
                trackList.append("Original sound: ").append(result.imageAudioTitle)
                        .append(duration.isEmpty() ? "" : " · " + duration)
                        .append(" · ").append(format);
            } else {
                trackList.append("No audio or video streams are involved.");
            }
        } else {
            formatSummary = (result.playlist
                    ? result.videoEntries + " video(s) in playlist\n" : "")
                    + result.videoFormats + " video format(s)"
                    + (bestHeight > 0 ? "  •  up to " + bestHeight + "p" : "")
                    + "  •  " + result.tracks.size() + " audio language(s)"
                    + (result.imageCount > 0
                    ? "  •  " + result.imageCount + " photo(s)" : "");
            if (result.tracks.isEmpty()) {
                trackList.append("No separate audio tracks reported (single audio stream).");
            } else {
                for (AudioTrack t : result.tracks) {
                    trackList.append(languageLabel(t.lang)).append("  •  ")
                            .append((int) t.abr).append(" kbps  •  ")
                            .append(t.ext).append('\n');
                }
            }
            if (result.imageCount > 0) {
                trackList.append("\n").append(result.imageCount)
                        .append(" photo(s) in this post will be saved too.");
            }
            if (result.playlist) {
                trackList.append("\nLanguage and quality choices apply to every video.");
            }
        }

        resultTitle.setText(result.title);
        resultMeta.setText(meta);
        resultFormats.setText(formatSummary);
        resultTracks.setText(trackList.toString());

        applyScannedQualities(result.heights);
        applyScannedAudioQuality(result.maxAudioKbps);
        updateFormatSections();

        tracks.clear();
        tracks.addAll(result.tracks);
        List<String> labels = new ArrayList<>();
        labels.add("Auto (recommended)");
        for (AudioTrack t : result.tracks) labels.add(t.toString());
        trackAdapter.clear();
        trackAdapter.addAll(labels);
        trackAdapter.notifyDataSetChanged();
        trackSpin.setSelection(0);

        playlistEntries.clear();
        playlistEntries.addAll(result.entries);
        scannedIsPlaylist = result.playlist;
        scannedImageOnly = result.imageOnly;
        scannedImageAudioUrl = result.imageAudioUrl == null ? "" : result.imageAudioUrl;
        scannedImageAudioTitle = result.imageAudioTitle == null ? "" : result.imageAudioTitle;
        scannedImageAudioFormat = result.imageAudioFormat == null
                ? "" : result.imageAudioFormat;
        scannedImageAudioDuration = result.imageAudioDuration;
        configureImageMode();
        if ((result.playlist || result.imageOnly) && !playlistEntries.isEmpty()) {
            playlistCard.setVisibility(View.VISIBLE);
            updatePlaylistUi();
        } else {
            playlistCard.setVisibility(View.GONE);
        }

        scannedUrl = url;
        scannedTitle = result.title;
        String shownUrl = extractUrl(urlInput.getText().toString().trim());
        if (shownUrl != null) {
            outputText.setText("Output: " + outputDescription(shownUrl, scannedMediaType()));
        }
        resultsCard.setVisibility(View.VISIBLE);
        scanProgress.setVisibility(View.GONE);
        scanStatus.setVisibility(View.GONE);
        if (activeJob() == null) statusText.setText("Ready");
        updateDownloadActionLabel();
        if (result.imageOnly) {
            appendLog("Scan complete: " + result.title + " | " + result.imageCount
                    + " photo(s) | original resolution"
                    + (hasScannedImageAudio() ? " | audio available ("
                    + scannedImageAudioFormat.toUpperCase(Locale.ROOT) + ")" : ""));
        } else {
            appendLog("Scan complete: " + result.title + " | " + result.videoFormats
                    + " video format(s) | " + result.heights.size() + " quality option(s)"
                    + " | audio up to " + result.maxAudioKbps + " kbps"
                    + (result.imageCount > 0 ? " | " + result.imageCount + " photo(s)" : ""));
        }
        if (result.imageOnly) {
            appendLog("Photo post ready: download saves every selected photo in its original quality.");
        } else if (result.playlist) {
            appendLog("Playlist ready: choose items with 'Select videos' or download all.");
        }
        updateTrackSummary();
        if (result.thumbnail != null && !result.thumbnail.isEmpty()) {
            loadThumbnail(result.thumbnail);
        }
    }

    private int selectedPlaylistCount() {
        int count = 0;
        for (PlaylistEntry entry : playlistEntries) {
            if (entry.selected) count++;
        }
        return count;
    }

    private void updatePlaylistUi() {
        if (playlistInfo == null || playlistSummary == null) return;
        int total = playlistEntries.size();
        int selected = selectedPlaylistCount();
        int photos = 0;
        int videos = 0;
        long duration = 0;
        for (PlaylistEntry entry : playlistEntries) {
            if (entry.image) photos++;
            else videos++;
            duration += Math.max(0, entry.duration);
        }
        boolean allPhotos = photos > 0 && videos == 0;
        boolean hasAudio = allPhotos && hasScannedImageAudio();
        boolean audioOnly = allPhotos && imageAudioOnly();
        if (playlistCardTitle != null) {
            playlistCardTitle.setText(audioOnly ? "Photo audio" : allPhotos
                    ? (hasAudio ? "Photo gallery + audio" : "Photo gallery")
                    : (photos > 0 ? "Playlist & gallery" : "Playlist"));
        }
        if (imageAudioSwitch != null) {
            imageAudioSwitch.setText(imageAudioLabel());
            imageAudioSwitch.setVisibility(hasAudio && !audioOnly
                    ? View.VISIBLE : View.GONE);
        }
        String noun = allPhotos ? "photos" : (photos > 0 ? "items" : "videos");
        if (allPhotos) {
            String audioLine = PlaylistEntry.formatDuration(scannedImageAudioDuration);
            String format = scannedImageAudioFormat == null
                    || scannedImageAudioFormat.trim().isEmpty()
                    ? "MP3" : scannedImageAudioFormat.toUpperCase(Locale.ROOT);
            playlistInfo.setText(audioOnly
                    ? "Original sound  •  " + format
                    + (audioLine.isEmpty() ? "" : "  •  " + audioLine)
                    : total + " photos  •  original resolution  •  original format"
                    + (hasAudio ? "  •  audio available" : ""));
        } else if (photos > 0) {
            playlistInfo.setText(total + " items  •  " + videos + " video(s), "
                    + photos + " photo(s)"
                    + (duration > 0 ? "  •  "
                    + PlaylistEntry.formatDuration((int) Math.min(
                    Integer.MAX_VALUE, duration)) : ""));
        } else {
            playlistInfo.setText(total + " videos"
                    + (duration > 0 ? "  •  " + PlaylistEntry.formatDuration((int) Math.min(
                    Integer.MAX_VALUE, duration)) : "")
                    + "  •  formats from the first video");
        }
        if (selected == 0) {
            playlistSummary.setText("No " + noun + " selected — use Select");
        } else if (selected == total) {
            playlistSummary.setText("All " + total + " " + noun + " selected");
        } else {
            playlistSummary.setText(selected + " of " + total + " " + noun + " selected");
        }
        if (playlistSelectAllBtn != null) {
            playlistSelectAllBtn.setEnabled(selected < total);
        }
        if (playlistSelectBtn != null) {
            playlistSelectBtn.setText(allPhotos ? "Select photos"
                    : (photos > 0 ? "Select items" : "Select videos"));
        }
        updateDownloadActionLabel();
    }

    private boolean hasScannedImageAudio() {
        return scannedImageAudioUrl != null && !scannedImageAudioUrl.trim().isEmpty();
    }

    /** True only while the photo post's audio option is actually enabled. */
    private boolean includeImageAudio() {
        return scannedImageOnly && hasScannedImageAudio()
                && imageAudioSwitch != null && imageAudioSwitch.isChecked();
    }

    private String imageAudioLabel() {
        String title = scannedImageAudioTitle == null
                || scannedImageAudioTitle.trim().isEmpty()
                ? "original sound" : scannedImageAudioTitle.trim();
        String duration = PlaylistEntry.formatDuration(scannedImageAudioDuration);
        String format = scannedImageAudioFormat == null
                || scannedImageAudioFormat.trim().isEmpty()
                ? "MP3" : scannedImageAudioFormat.toUpperCase(Locale.ROOT);
        return "Also save photo audio · " + title
                + (duration.isEmpty() ? "" : " (" + duration + ")")
                + " · " + format;
    }

    private void updateDownloadActionLabel() {
        if (downloadBtn == null) return;
        final boolean canQueue = ready && !scanning && !updating;
        final boolean queueing = activeJob() != null;
        final String verb = queueing ? "Queue" : "Download";
        List<String> inputUrls = urlInput == null
                ? Collections.emptyList()
                : extractUrls(urlInput.getText().toString().trim());
        if (inputUrls.size() > 1) {
            downloadBtn.setText(verb + " " + inputUrls.size() + " links");
            downloadBtn.setEnabled(canQueue);
            return;
        }
        if (imageAudioOnly()) {
            String duration = PlaylistEntry.formatDuration(scannedImageAudioDuration);
            downloadBtn.setText(verb + " audio"
                    + (duration.isEmpty() ? "" : " (" + duration + ")"));
            downloadBtn.setEnabled(canQueue);
            return;
        }
        boolean audio = includeImageAudio();
        String audioSuffix = audio ? " + audio" : "";
        if (scannedImageOnly && !playlistEntries.isEmpty()) {
            int selected = selectedPlaylistCount();
            int total = playlistEntries.size();
            if (total == 1) {
                downloadBtn.setText(verb + " photo" + audioSuffix);
            } else if (selected == total) {
                downloadBtn.setText(verb + " all photos (" + selected + ")"
                        + audioSuffix);
            } else {
                downloadBtn.setText(verb + " photos (" + selected + ")" + audioSuffix);
            }
            downloadBtn.setEnabled(canQueue && selected > 0);
        } else if (scannedIsPlaylist && !playlistEntries.isEmpty()) {
            int selected = selectedPlaylistCount();
            if (scannedImageOnly) {
                downloadBtn.setText(selected == playlistEntries.size()
                        ? verb + " all photos (" + selected + ")" + audioSuffix
                        : verb + " photos (" + selected + ")" + audioSuffix);
            } else {
                downloadBtn.setText(selected == playlistEntries.size()
                        ? verb + " playlist (" + selected + ")"
                        : verb + " selected (" + selected + ")");
            }
            downloadBtn.setEnabled(canQueue && selected > 0);
        } else {
            downloadBtn.setText(scannedImageOnly
                    ? verb + " photo" + audioSuffix
                    : (queueing ? "Add to queue" : "Download"));
            downloadBtn.setEnabled(canQueue);
        }
    }

    private void openPlaylistPicker() {
        if (playlistEntries.isEmpty()) {
            toast("Scan a playlist or photo post first");
            return;
        }
        startActivityForResult(
                PlaylistSession.intent(this, scannedTitle, playlistEntries,
                        preparedCookiesPath()), REQ_PLAYLIST);
    }

    private String outputDescription(String url, String mediaType) {
        String base = outPath(url, mediaType);
        if (!imageAudioOnly() && scannedIsPlaylist && scannedTitle != null
                && !scannedTitle.trim().isEmpty()) {
            base = new File(base, safeName(scannedTitle)).getAbsolutePath();
        }
        return base;
    }

    static String safeName(String raw) {
        return MediaUrlUtils.safeName(raw);
    }

    private void loadThumbnail(String url) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                try (InputStream in = conn.getInputStream()) {
                    final Bitmap bitmap = BitmapFactory.decodeStream(in);
                    if (bitmap != null) {
                        runOnUiThread(() -> {
                            resultThumb.setImageBitmap(bitmap);
                            resultThumb.setVisibility(View.VISIBLE);
                        });
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "thumbnail load failed", e);
            }
        });
    }

    // ------------------------------------------------------------------
    // Audio selection helpers
    // ------------------------------------------------------------------

    private boolean allTracks() {
        return audioModeSpin.getSelectedItemPosition() == AUDIO_ALL;
    }

    private AudioTrack chosenTrack() {
        if (audioModeSpin.getSelectedItemPosition() != AUDIO_PICK) return null;
        int i = trackSpin.getSelectedItemPosition();
        if (i > 0 && i - 1 < tracks.size()) return tracks.get(i - 1);
        return null;
    }

    private void updateTrackSummary() {
        if (selectedTrackText == null) return;
        if (tracks.isEmpty()) {
            selectedTrackText.setText("Scan a link to list audio languages");
            return;
        }
        AudioTrack t = chosenTrack();
        if (t != null) {
            selectedTrackText.setText("Selected: " + languageLabel(t.lang) + " • "
                    + (int) t.abr + " kbps • " + t.ext);
        } else if (allTracks()) {
            selectedTrackText.setText(tracks.size()
                    + " language track(s) — all will be downloaded/muxed");
        } else {
            selectedTrackText.setText(tracks.size()
                    + " language track(s) found — choose 'Choose language' to pick one");
        }
    }

    private String rootDir() {
        String custom = App.customDownloadPath(this);
        if (!custom.isEmpty()) {
            File customDir = new File(custom);
            if (customDir.exists() || customDir.mkdirs()) return customDir.getAbsolutePath();
        }
        File pub = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        File dir = new File(pub, "NELYO");
        if (dir.exists() || dir.mkdirs()) return dir.getAbsolutePath();

        File ext = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (ext != null) {
            File fallback = new File(ext, "NELYO");
            if (fallback.exists() || fallback.mkdirs()) return fallback.getAbsolutePath();
        }
        return getFilesDir().getAbsolutePath();
    }

    private String platformFolder(String url) {
        return MediaUrlUtils.platformFolder(url);
    }

    private String outPath(String url, String mediaType) {
        return new File(rootDir(), platformFolder(url) + File.separator + mediaType)
                .getAbsolutePath();
    }

    private File ensureOut(String url, String mediaType) {
        File f = new File(outPath(url, mediaType));
        if (isWritableDir(f)) return f;

        // Public Download is not writable on some scoped-storage devices.
        File ext = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (ext != null) {
            File fallback = new File(ext, "NELYO" + File.separator
                    + platformFolder(url) + File.separator + mediaType);
            if (isWritableDir(fallback)) {
                appendLog("Public Download is read-only — saving to " + fallback);
                return fallback;
            }
        }
        File internal = new File(getFilesDir(), "downloads" + File.separator
                + platformFolder(url) + File.separator + mediaType);
        isWritableDir(internal);
        return internal;
    }

    private static boolean isWritableDir(File dir) {
        return MediaUrlUtils.isWritableDir(dir);
    }

    // ------------------------------------------------------------------
    // yt-dlp option helpers
    // ------------------------------------------------------------------

    private void applyCacheDir(YoutubeDLRequest req) {
        YtdlpRequestBuilder.applyCacheDir(this, req);
    }

    static List<String> splitArgs(String raw) {
        return MediaUrlUtils.splitArgs(raw);
    }

    private String buildFormat(Integer height, List<String> audioFids) {
        return QualityOptions.buildFormat(height, audioFids);
    }

    // ------------------------------------------------------------------
    // Downloads
    // ------------------------------------------------------------------

    private void startDownload() {
        final List<String> urls = extractUrls(urlInput.getText().toString().trim());
        if (urls.isEmpty()) {
            toast("Enter or paste a valid link first");
            return;
        }
        if (scanning || updating) {
            toast(updating ? "Wait for yt-dlp update to finish" : "Wait for link scan to finish");
            return;
        }

        // Multiple URLs pasted together (e.g. YouTube + TikTok + Instagram):
        // queue each link as its own job so every platform gets its own output
        // folder, temp directory, and independent retry/cancel lifecycle.
        if (urls.size() > 1) {
            final String mediaType = type();
            final Integer height = selectedHeight();
            final String container = String.valueOf(mergeSpin.getSelectedItem());
            final String subs = SUBS[subsSpin.getSelectedItemPosition()];
            final String audioQuality = selectedAudioQuality();
            final boolean useAria = hasAria2c() && ariaBox.isChecked();
            final boolean embedMeta = embedMetaSwitch.isChecked();
            final boolean embedThumb = embedThumbSwitch.isChecked();
            final boolean embedSubs = embedSubsSwitch.isChecked();
            final String customArgs = customArgsInput.getText().toString();

            int added = 0;
            for (String u : urls) {
                PlaylistEntry entry = new PlaylistEntry();
                entry.index = 1;
                entry.title = u;
                entry.url = u;

                DownloadJob job = new DownloadJob();
                job.recordId = UUID.randomUUID().toString();
                job.sourceUrl = u;
                job.playlist = false;
                job.playlistTitle = detectPlatform(u);
                job.mediaType = mediaType;
                job.height = height;
                job.container = container;
                job.subs = subs;
                job.audioQuality = audioQuality;
                job.allTracks = false;
                job.chosen = null;
                job.tracks = new ArrayList<>();
                job.useAria = useAria;
                job.maxAudioKbps = 0;
                job.embedMeta = embedMeta;
                job.embedThumb = embedThumb;
                job.embedSubs = embedSubs;
                job.customArgs = customArgs;
                job.entries = new ArrayList<>(Collections.singletonList(entry));

                String quality = "Audio".equals(mediaType)
                        ? (audioQuality == null ? "Best quality"
                        : audioQuality.replace("k", " kbps")) + " · MP3"
                        : (height == null ? "Best quality" : height + "p") + " · " + container;

                DownloadRecord record = new DownloadRecord();
                record.id = job.recordId;
                record.kind = "single";
                record.title = detectPlatform(u) + " · " + u;
                record.url = u;
                record.type = mediaType;
                record.quality = quality;
                record.status = DownloadRecord.STATUS_QUEUED;
                record.time = System.currentTimeMillis();
                record.itemCount = 1;
                record.itemLabel = "";
                record.progress = 0;
                record.itemProgress = 0;

                enqueueJob(job, record, false);
                added++;
            }
            toast("Queued " + added + " downloads");
            return;
        }

        final String url = urls.get(0);
        // Only apply scanned metadata/tracks when the scanned URL matches this link.
        final boolean matchesScan = url.equals(scannedUrl);
        final boolean imageOnly = matchesScan && scannedImageOnly;
        final boolean audioOnlyPost = imageOnly && imageAudioOnly();
        final String mediaType = imageOnly
                ? (audioOnlyPost ? "Audio" : "Photo") : type();
        final Integer height = imageOnly ? null : selectedHeight();
        final String container = imageOnly ? "original"
                : String.valueOf(mergeSpin.getSelectedItem());
        final String subs = imageOnly ? null : SUBS[subsSpin.getSelectedItemPosition()];
        final String audioQuality = imageOnly ? null : selectedAudioQuality();
        final boolean all = matchesScan && !imageOnly && allTracks();
        final AudioTrack chosen = matchesScan && !imageOnly ? chosenTrack() : null;
        final List<AudioTrack> selectedTracks = matchesScan && !imageOnly
                ? new ArrayList<>(tracks) : new ArrayList<>();
        final boolean useAria = !imageOnly && hasAria2c() && ariaBox.isChecked();
        final int maxAudioKbps = matchesScan ? scannedMaxAudioKbps : 0;
        final boolean embedMeta = !imageOnly && embedMetaSwitch.isChecked();
        final boolean embedThumb = !imageOnly && embedThumbSwitch.isChecked();
        final boolean embedSubs = !imageOnly && embedSubsSwitch.isChecked();
        final boolean imageAudio = imageOnly && hasScannedImageAudio()
                && (audioOnlyPost || includeImageAudio());
        final String customArgs = customArgsInput.getText().toString();
        final boolean isPlaylist = matchesScan && !audioOnlyPost && scannedIsPlaylist
                && !playlistEntries.isEmpty();

        final List<PlaylistEntry> entries = new ArrayList<>();
        if (audioOnlyPost) {
            // No photo queue: the slideshow's original sound is the only item.
        } else if (isPlaylist) {
            for (PlaylistEntry entry : playlistEntries) {
                if (entry.selected) entries.add(entry);
            }
            if (entries.isEmpty()) {
                toast("Select at least one item in the list");
                return;
            }
        } else if (imageOnly && !playlistEntries.isEmpty()) {
            // Single photo post: reuse the scanned entry so its image URL is kept.
            entries.add(playlistEntries.get(0));
        } else {
            PlaylistEntry entry = new PlaylistEntry();
            entry.index = 1;
            entry.title = (matchesScan && scannedTitle != null) ? scannedTitle : url;
            entry.url = url;
            entries.add(entry);
        }

        DownloadJob job = new DownloadJob();
        job.recordId = UUID.randomUUID().toString();
        job.sourceUrl = url;
        job.playlist = isPlaylist;
        job.playlistTitle = (matchesScan && scannedTitle != null) ? scannedTitle : "Playlist";
        job.mediaType = mediaType;
        job.height = height;
        job.container = container;
        job.subs = subs;
        job.audioQuality = audioQuality;
        job.allTracks = all;
        job.chosen = chosen;
        job.tracks = selectedTracks;
        job.useAria = useAria;
        job.maxAudioKbps = maxAudioKbps;
        job.embedMeta = embedMeta;
        job.embedThumb = embedThumb;
        job.embedSubs = embedSubs;
        job.customArgs = customArgs;
        job.entries = entries;
        job.imageAudio = imageAudio;
        job.imageAudioOnly = audioOnlyPost;
        job.imageAudioUrl = imageAudio ? scannedImageAudioUrl : "";
        job.imageAudioTitle = imageAudio ? scannedImageAudioTitle : "";
        job.imageAudioFormat = imageAudio ? scannedImageAudioFormat : "";
        job.imageAudioDuration = imageAudio ? scannedImageAudioDuration : 0;

        String quality;
        if (audioOnlyPost) {
            String duration = PlaylistEntry.formatDuration(scannedImageAudioDuration);
            String format = scannedImageAudioFormat == null
                    || scannedImageAudioFormat.trim().isEmpty()
                    ? "MP3" : scannedImageAudioFormat.toUpperCase(Locale.ROOT);
            quality = "Original sound"
                    + (duration.isEmpty() ? "" : " · " + duration) + " · " + format;
        } else if (imageOnly) {
            quality = "Original resolution · " + entries.size()
                    + (entries.size() == 1 ? " photo" : " photos") + " · original quality"
                    + (imageAudio ? " + audio" : "");
        } else if ("Audio".equals(mediaType)) {
            quality = (audioQuality == null ? "Best quality"
                    : audioQuality.replace("k", " kbps")) + " · MP3";
        } else {
            quality = (height == null ? "Best quality" : height + "p")
                    + " · " + container;
        }
        if (isPlaylist && !imageOnly) quality += " · " + entries.size() + " videos";

        DownloadRecord record = new DownloadRecord();
        record.id = job.recordId;
        record.kind = isPlaylist ? "playlist" : "single";
        record.title = isPlaylist ? job.playlistTitle
                : ((matchesScan && scannedTitle != null) ? scannedTitle : url);
        record.url = url;
        record.type = audioOnlyPost ? "Audio · photo post"
                : imageOnly
                ? (isPlaylist ? "Photo carousel" : "Photo") + (imageAudio ? " + audio" : "")
                : (isPlaylist ? "Playlist · " + mediaType : mediaType);
        record.quality = quality;
        record.status = DownloadRecord.STATUS_QUEUED;
        record.time = System.currentTimeMillis();
        record.itemCount = entries.size() + (imageAudio ? 1 : 0);
        record.itemLabel = isPlaylist
                ? (imageOnly ? "Preparing photos…" : "Preparing playlist…")
                : (audioOnlyPost ? "Preparing original sound…" : "");
        record.progress = 0;
        record.itemProgress = 0;

        enqueueJob(job, record, true);
    }

    private DownloadQueueManager createDownloadQueueManager() {
        return new DownloadQueueManager(new DownloadQueueManager.Host() {
            @Override public Context getContext() { return MainActivity.this; }
            @Override public File resolveOutputDir(String url, String mediaType) { return ensureOut(url, mediaType); }
            @Override public String preparedCookiesPath() { return MainActivity.this.preparedCookiesPath(); }
            @Override public boolean hasCookiesConfigured() { return cookiesPath != null && !cookiesPath.isEmpty(); }
            @Override public boolean isEngineReady() { return ready; }
            @Override public boolean isUpdating() { return updating; }
            @Override public boolean isDestroyed() { return MainActivity.this.isFinishing() || MainActivity.this.isDestroyed(); }
            @Override public DownloadRecord findRecord(String id) { return MainActivity.this.findRecord(id); }
            @Override public void addRecord(DownloadRecord record) { addDownloadRecord(record); }
            @Override public void updateRecordView(DownloadRecord record) { MainActivity.this.updateRecordView(record); }
            @Override public void saveRecords(boolean sync) {
                if (sync) DownloadStore.saveNow(MainActivity.this, downloadRecords);
                else DownloadStore.save(MainActivity.this, downloadRecords);
            }
            @Override public void onJobStarted(DownloadJob job, DownloadRecord record, int initialProgress) {
                if (record != null) {
                    if (initialProgress > 0) {
                        DownloadNotifier.showProgress(MainActivity.this, record.title, initialProgress,
                                Math.max(1, record.itemIndex), Math.max(1, record.itemCount), "Resuming…");
                    } else {
                        DownloadNotifier.showStarting(MainActivity.this, record.title, record.itemLabel);
                    }
                }
                progressBar.setProgress(initialProgress);
                statusText.setText(initialProgress > 0 ? "Resuming…" : "0%");
                pauseBtn.setText("Pause");
            }
            @Override public void onItemStarted(int itemNo, int total, String label) {
                updateActiveRecordItem(itemNo, total, label);
            }
            @Override public void onProgress(DownloadJob job, int overall, int itemPercent, int itemNo,
                                             int total, String itemLabel, String stage, String detail) {
                progressBar.setProgress(overall);
                statusText.setText(stage != null ? stage : (overall + "%"));
                updateActiveRecordProgress(overall, itemPercent, itemNo, total, itemLabel, stage, detail);
            }
            @Override public void onPausing(DownloadJob job) {
                pauseBtn.setEnabled(false);
                cancelBtn.setEnabled(true);
                statusText.setText("Pausing…");
                updateActiveRecordStatus(DownloadRecord.STATUS_PAUSING);
            }
            @Override public void onPaused(DownloadJob job, DownloadRecord record) {
                statusText.setText("Paused");
                pauseBtn.setText("Resume");
                pauseBtn.setEnabled(true);
                cancelBtn.setEnabled(true);
                updateActiveRecordStatus(DownloadRecord.STATUS_PAUSED);
                if (record != null) {
                    DownloadNotifier.showPaused(MainActivity.this, record.title, record.progress,
                            record.itemIndex, record.itemCount);
                }
            }
            @Override public void onResuming(DownloadJob job, DownloadRecord record) {
                statusText.setText("Resuming…");
                pauseBtn.setText("Pause");
                pauseBtn.setEnabled(true);
                cancelBtn.setEnabled(true);
                updateActiveRecordStatus(DownloadRecord.STATUS_STARTING);
                if (record != null) {
                    if (record.progress > 0) {
                        DownloadNotifier.showProgress(MainActivity.this, record.title, record.progress,
                                Math.max(1, record.itemIndex), Math.max(1, record.itemCount), record.itemLabel);
                    } else {
                        DownloadNotifier.showStarting(MainActivity.this, record.title, "Resuming download…");
                    }
                }
            }
            @Override public void onFinished(DownloadJob job, String status, boolean hasMoreQueued) {
                finishJobUi(job, status, hasMoreQueued);
            }
            @Override public void onQueueChanged() { refreshBusyUi(); }
            @Override public void onLog(String message) { appendLog(message); }
            @Override public void onToast(String message) { toast(message); }
            @Override public void runOnMain(Runnable r) { uiHandler.post(r); }
            @Override public java.util.concurrent.Executor backgroundExecutor() { return executor; }
        });
    }

    private void enqueueJob(DownloadJob job, DownloadRecord record, boolean announceQueue) {
        queueManager.enqueue(job, record, announceQueue);
    }

    private void pauseResumeDownload() {
        queueManager.pauseResume();
    }

    private void cancelDownload() {
        queueManager.cancelActive();
    }

    private void resumeSavedRecord(DownloadRecord record) {
        queueManager.resumeSaved(record);
    }

    private void cancelRecord(DownloadRecord record) {
        queueManager.cancelRecord(record);
    }

    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // NELYO app updates (separate from yt-dlp engine updates)
    // ------------------------------------------------------------------

    private void refreshUpdateUi() {
        if (appCurrentVersionText != null) {
            appCurrentVersionText.setText(UpdateChecker.installedVersionName(this));
        }
        UpdateInfo cached = UpdatePreferences.cached(this);
        long last = UpdatePreferences.lastCheck(this);
        if (appLastCheckedText != null) {
            appLastCheckedText.setText(last <= 0 ? "Never"
                    : DateFormat.format("yyyy-MM-dd HH:mm", last).toString());
        }
        if (cached != null) {
            availableAppUpdate = UpdateChecker.isUpdateAvailable(this, cached) ? cached : null;
            if (appLatestVersionText != null) appLatestVersionText.setText(cached.versionName);
        } else {
            availableAppUpdate = null;
            if (appLatestVersionText != null) appLatestVersionText.setText("Not checked yet");
        }
        if (appUpdateStatusText != null) {
            if (availableAppUpdate != null) {
                appUpdateStatusText.setText("Update available. " + (availableAppUpdate.forceUpdate ? "This update is required." : "You can download and install it."));
            } else {
                appUpdateStatusText.setText(cached != null ? "NELYO is up to date." : "");
            }
        }
        if (downloadAppUpdateBtn != null) {
            downloadAppUpdateBtn.setVisibility(availableAppUpdate != null ? View.VISIBLE : View.GONE);
        }
    }

    private void manualAppUpdateCheck() {
        if (checkAppUpdateBtn != null) checkAppUpdateBtn.setEnabled(false);
        if (appUpdateStatusText != null) appUpdateStatusText.setText("Checking for updates...");
        UpdateManager.checkManual(this, result -> {
            if (checkAppUpdateBtn != null) checkAppUpdateBtn.setEnabled(true);
            if (result.latest != null) UpdatePreferences.cache(this, result.latest);
            if (result.latest != null || result.updateAvailable) {
                UpdatePreferences.setLastCheck(this, System.currentTimeMillis());
            }
            refreshUpdateUi();
            if (appUpdateStatusText != null && result.message != null) appUpdateStatusText.setText(result.message);
            if (result.updateAvailable && result.info != null) {
                UpdateDialog.show(this, result.info, true, (started) -> refreshUpdateUi());
            } else if (!result.updateAvailable && result.message != null) {
                Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void maybeAutoCheckForAppUpdate() {
        if (autoUpdateCheckedThisProcess) return;
        autoUpdateCheckedThisProcess = true;
        if (!UpdatePreferences.shouldAutoCheck(this)) {
            refreshUpdateUi();
            return;
        }
        // Check silently; dialog/notification only when update exists.
        UpdateManager.checkAutomatic(this);
        // Refresh cached labels after a moment.
        new Handler(Looper.getMainLooper()).postDelayed(this::refreshUpdateUi, 2500);
    }
    // yt-dlp self-update
    // ------------------------------------------------------------------

    private void updateYtdlp() {
        if (scanning || updating || activeJob() != null || (queueManager != null && queueManager.hasPendingQueue())) {
            toast("Wait for downloads and scans to finish before updating yt-dlp");
            return;
        }
        updating = true;
        refreshBusyUi();
        statusText.setText("Updating yt-dlp...");
        appendLog("Checking for a newer yt-dlp release...");
        executor.execute(() -> {
            try {
                final YtdlpUpdater.Outcome outcome = YtdlpUpdater.updateBinary(this);
                runOnUiThread(() -> {
                    toast(outcome.message);
                    appendLog("yt-dlp update: " + outcome.message);
                    statusText.setText(outcome.message);
                    updating = false;
                    refreshBusyUi();
                });
            } catch (Throwable e) {
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                runOnUiThread(() -> {
                    toast("Update failed: " + msg);
                    appendLog("UPDATE ERROR: " + msg);
                    appendLog("You can still download; only the self-update failed.");
                    statusText.setText("Update failed");
                    updating = false;
                    refreshBusyUi();
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Cookies picker
    // ------------------------------------------------------------------

    private void pickCookies() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_COOKIES);
        } catch (Exception e) {
            toast("No file picker available");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DOWNLOAD_DIR) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            Uri treeUri = data.getData();
            try {
                int takeFlags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                getContentResolver().takePersistableUriPermission(treeUri, takeFlags);
            } catch (Throwable ignored) { }
            String resolved = resolveTreeUriToPath(treeUri);
            if (resolved == null || resolved.isEmpty()) {
                toast("Could not use that folder — choose a folder on device storage");
                return;
            }
            if (!isWritableDir(new File(resolved))) {
                toast("That folder is not writable — try a folder inside Download, Movies, Music, or Documents");
                return;
            }
            App.setCustomDownloadPath(this, resolved);
            refreshDownloadPathUi();
            toast("Download folder set to " + resolved);
            return;
        }
        if (requestCode == REQ_PERMISSIONS) {
            boolean granted = DownloadNotifier.hasPermission(this)
                    && DownloadNotifier.systemEnabled(this);
            if (pendingEnableNotifFromPermission) {
                pendingEnableNotifFromPermission = false;
                if (granted) {
                    App.setDownloadNotificationsEnabled(this, true);
                }
            }
            boolean openPicker = pendingPickDownloadDirFromPermission;
            pendingPickDownloadDirFromPermission = false;
            refreshNotificationSettingsUi();
            syncActiveDownloadNotification();
            if (openPicker && !PermissionActivity.needsStoragePermission(this)) {
                launchDownloadFolderPicker();
            }
            return;
        }
        if (requestCode == REQ_PLAYLIST) {
            if (resultCode == RESULT_OK && data != null) {
                updatePlaylistUi();
                appendLog("Playlist selection: " + selectedPlaylistCount() + " of "
                        + playlistEntries.size() + " item(s)");
                if (data.getBooleanExtra(PlaylistSession.EXTRA_DOWNLOAD, false)) {
                    if (busy) {
                        toast("A task is already running");
                    } else {
                        startDownload();
                    }
                }
            }
            return;
        }
        if (requestCode != REQ_COOKIES || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        File target = new File(getFilesDir(), "cookies.txt");
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);

            CookieStore.NormalizeResult stats = CookieStore.normalize(
                    CookieStore.readText(target));
            if (stats.cookies == 0) {
                toast("No cookies found in that file — export a Netscape cookies.txt");
                appendLog("Cookies file has no usable cookie lines");
                return;
            }

            CookieStore.Profile profile = CookieStore.saveOrUpdateByName(
                    this, "Imported cookies", stats.content);
            CookieStore.setActive(this, profile.id);
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            refreshActiveCookies();

            toast("Cookies imported as active profile (" + stats.cookies + " cookies)");
            appendLog("Cookie profile '" + profile.name + "': " + stats.cookies
                    + " cookies" + (stats.fixed > 0 ? " (" + stats.fixed + " fixed)" : "")
                    + (stats.skipped > 0 ? " (" + stats.skipped + " skipped)" : ""));
        } catch (Exception e) {
            toast("Could not read cookies: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Cookies normalisation
    // ------------------------------------------------------------------

    /**
     * Path to pass to yt-dlp's --cookies, after fixing common export bugs.
     *
     * Browser-exported Netscape files frequently contain lines such as
     * {@code .instagram.com  FALSE  ...}. CPython's http.cookiejar asserts that
     * the "include subdomains" flag matches the domain's leading dot, so yt-dlp
     * aborts with "invalid Netscape format cookies file". Normalising the flag
     * (and dropping junk lines) makes those files load correctly.
     */
    private String preparedCookiesPath() {
        String prepared = cookieNormalizer.prepare(this, cookiesPath, this::appendLog);
        if (prepared != null) cookiesPath = prepared;
        return prepared;
    }

    // ------------------------------------------------------------------
    // Tabs, settings and download history
    // ------------------------------------------------------------------

    private void showTab(int itemId) {
        currentTab = itemId;
        homeContent.setVisibility(itemId == R.id.nav_home ? View.VISIBLE : View.GONE);
        downloadsContent.setVisibility(itemId == R.id.nav_downloads
                ? View.VISIBLE : View.GONE);
        logsContent.setVisibility(itemId == R.id.nav_logs ? View.VISIBLE : View.GONE);
        settingsContent.setVisibility(itemId == R.id.nav_settings
                ? View.VISIBLE : View.GONE);
        if (toolbar != null) {
            if (itemId == R.id.nav_downloads) toolbar.setTitle("Downloads");
            else if (itemId == R.id.nav_logs) toolbar.setTitle("Logs");
            else if (itemId == R.id.nav_settings) toolbar.setTitle("Settings");
            else toolbar.setTitle(R.string.app_name);
        }
        if (itemId == R.id.nav_logs) {
            flushLog();
        } else if (itemId == R.id.nav_downloads) {
            renderDownloads();
        } else if (itemId == R.id.nav_settings) {
            refreshNotificationSettingsUi();
            try {
                refreshUpdateUi();
            } catch (Throwable ignored) {
                // Settings must still open if cached update state is unreadable.
            }
        }
    }

    private void setupSettings() {
        themeSpin = findViewById(R.id.themeSpin);
        accentSpin = findViewById(R.id.accentSpin);
        dynamicColorSwitch = findViewById(R.id.dynamicColorSwitch);
        downloadNotifSwitch = findViewById(R.id.downloadNotifSwitch);
        notifPermStatus = findViewById(R.id.notifPermStatus);
        allPermissionsSummary = findViewById(R.id.allPermissionsSummary);
        managePermissionsBtn = findViewById(R.id.managePermissionsBtn);
        openLicensesBtn = findViewById(R.id.openLicensesBtn);
        playlistSwitch = findViewById(R.id.playlistSwitch);
        embedMetaSwitch = findViewById(R.id.embedMetaSwitch);
        embedThumbSwitch = findViewById(R.id.embedThumbSwitch);
        embedSubsSwitch = findViewById(R.id.embedSubsSwitch);
        cookieSummary = findViewById(R.id.cookieSummary);
        manageCookiesBtn = findViewById(R.id.manageCookiesBtn);
        importCookiesBtn = findViewById(R.id.importCookiesBtn);
        downloadPathText = findViewById(R.id.downloadPathText);
        homeDownloadPathHint = findViewById(R.id.homeDownloadPathHint);
        chooseDownloadPathBtn = findViewById(R.id.chooseDownloadPathBtn);
        resetDownloadPathBtn = findViewById(R.id.resetDownloadPathBtn);

        SharedPreferences prefs = App.prefs(this);
        themeSpin.setSelection(prefs.getInt(App.KEY_THEME, App.THEME_LIGHT));
        accentSpin.setSelection(App.accentIndex(this));
        dynamicColorSwitch.setChecked(App.dynamicEnabled(this));
        playlistSwitch.setChecked(prefs.getBoolean(App.KEY_PLAYLIST, true));
        embedMetaSwitch.setChecked(prefs.getBoolean(App.KEY_EMBED_META, true));
        embedThumbSwitch.setChecked(prefs.getBoolean(App.KEY_EMBED_THUMB, true));
        embedSubsSwitch.setChecked(prefs.getBoolean(App.KEY_EMBED_SUBS, false));
        customArgsInput.setText(prefs.getString(App.KEY_CUSTOM_ARGS, ""));
        customArgsInput.setSelection(customArgsInput.getText().length());
        accentSpin.setEnabled(!App.dynamicEnabled(this));
        if (Build.VERSION.SDK_INT < 31) {
            dynamicColorSwitch.setChecked(false);
            dynamicColorSwitch.setEnabled(false);
            dynamicColorSwitch.setText("Dynamic color (needs Android 12+)");
        }

        themeSpin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view,
                                       int position, long id) {
                if (App.prefs(MainActivity.this).getInt(App.KEY_THEME, App.THEME_LIGHT)
                        == position) {
                    return;
                }
                App.prefs(MainActivity.this).edit()
                        .putInt(App.KEY_THEME, position).apply();
                AppCompatDelegate.setDefaultNightMode(modeToNight(position));
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });

        accentSpin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view,
                                       int position, long id) {
                if (App.dynamicEnabled(MainActivity.this)) return;
                if (App.accentIndex(MainActivity.this) == position) return;
                App.prefs(MainActivity.this).edit()
                        .putInt(App.KEY_ACCENT, position).apply();
                recreate();
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });

        dynamicColorSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (Build.VERSION.SDK_INT < 31) return;
            if (App.dynamicEnabled(MainActivity.this) == checked) return;
            App.prefs(MainActivity.this).edit()
                    .putBoolean(App.KEY_DYNAMIC, checked).apply();
            recreate();
        });

        manageCookiesBtn.setOnClickListener(v ->
                startActivity(new Intent(this, CookieActivity.class)));
        importCookiesBtn.setOnClickListener(v -> pickCookies());

        if (managePermissionsBtn != null) {
            managePermissionsBtn.setOnClickListener(v ->
                    startActivityForResult(new Intent(this, PermissionActivity.class)
                            .putExtra(PermissionActivity.EXTRA_FROM_SETTINGS, true),
                            REQ_PERMISSIONS));
        }
        if (openLicensesBtn != null) {
            openLicensesBtn.setOnClickListener(v ->
                    startActivity(new Intent(this, LicensesActivity.class)));
        }
        if (downloadNotifSwitch != null) {
            downloadNotifSwitch.setOnCheckedChangeListener((button, checked) -> {
                if (updatingNotifSwitch) return;
                if (!checked) {
                    App.setDownloadNotificationsEnabled(MainActivity.this, false);
                    DownloadNotifier.cancel(MainActivity.this);
                    refreshNotificationSettingsUi();
                    return;
                }
                boolean allowed = DownloadNotifier.hasPermission(MainActivity.this)
                        && DownloadNotifier.systemEnabled(MainActivity.this);
                if (allowed) {
                    App.setDownloadNotificationsEnabled(MainActivity.this, true);
                    refreshNotificationSettingsUi();
                    syncActiveDownloadNotification();
                } else {
                    updatingNotifSwitch = true;
                    downloadNotifSwitch.setChecked(false);
                    updatingNotifSwitch = false;
                    pendingEnableNotifFromPermission = true;
                    startActivityForResult(new Intent(MainActivity.this, PermissionActivity.class)
                            .putExtra(PermissionActivity.EXTRA_FROM_SETTINGS, true)
                            .putExtra(PermissionActivity.EXTRA_REQUEST_NOTIFICATIONS, true),
                            REQ_PERMISSIONS);
                }
            });
        }
        refreshNotificationSettingsUi();

        if (chooseDownloadPathBtn != null) {
            chooseDownloadPathBtn.setOnClickListener(v -> pickDownloadFolder());
        }
        if (resetDownloadPathBtn != null) {
            resetDownloadPathBtn.setOnClickListener(v -> {
                App.setCustomDownloadPath(MainActivity.this, "");
                refreshDownloadPathUi();
                toast("Download folder reset to default");
            });
        }
        refreshDownloadPathUi();

        playlistSwitch.setOnCheckedChangeListener((button, checked) ->
                App.prefs(MainActivity.this).edit()
                        .putBoolean(App.KEY_PLAYLIST, checked).apply());
        embedMetaSwitch.setOnCheckedChangeListener((button, checked) ->
                App.prefs(MainActivity.this).edit()
                        .putBoolean(App.KEY_EMBED_META, checked).apply());
        embedThumbSwitch.setOnCheckedChangeListener((button, checked) ->
                App.prefs(MainActivity.this).edit()
                        .putBoolean(App.KEY_EMBED_THUMB, checked).apply());
        embedSubsSwitch.setOnCheckedChangeListener((button, checked) ->
                App.prefs(MainActivity.this).edit()
                        .putBoolean(App.KEY_EMBED_SUBS, checked).apply());

        customArgsInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                App.prefs(MainActivity.this).edit()
                        .putString(App.KEY_CUSTOM_ARGS, s.toString()).apply();
            }
        });
    }

    private void pickDownloadFolder() {
        if (PermissionActivity.needsStoragePermission(this)) {
            pendingPickDownloadDirFromPermission = true;
            startActivityForResult(new Intent(this, PermissionActivity.class)
                    .putExtra(PermissionActivity.EXTRA_FROM_SETTINGS, true)
                    .putExtra(PermissionActivity.EXTRA_REQUEST_STORAGE, true),
                    REQ_PERMISSIONS);
            return;
        }
        launchDownloadFolderPicker();
    }

    private void launchDownloadFolderPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_DOWNLOAD_DIR);
        } catch (Exception e) {
            toast("No folder picker available on this device");
        }
    }

    private void refreshDownloadPathUi() {
        String custom = App.customDownloadPath(this);
        boolean hasCustom = !custom.isEmpty();
        if (downloadPathText != null) {
            downloadPathText.setText(hasCustom ? custom : "Default (Downloads/NELYO)");
        }
        if (resetDownloadPathBtn != null) {
            resetDownloadPathBtn.setVisibility(hasCustom ? View.VISIBLE : View.GONE);
        }
        if (homeDownloadPathHint != null) {
            homeDownloadPathHint.setText("Downloads are saved under "
                    + (hasCustom ? custom : "Downloads/NELYO") + ".");
        }
        if (urlInput != null && outputText != null) {
            String u = extractUrl(urlInput.getText().toString().trim());
            if (u != null) {
                outputText.setText("Output: " + outputDescription(u, scannedMediaType()));
            }
        }
    }

    /** Resolves an ACTION_OPEN_DOCUMENT_TREE URI to a local filesystem path. */
    private String resolveTreeUriToPath(Uri treeUri) {
        if (treeUri == null) return null;
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            if (docId == null || docId.trim().isEmpty()) return null;
            if (docId.startsWith("raw:")) {
                return docId.substring(4);
            }
            int colon = docId.indexOf(':');
            String volume = colon >= 0 ? docId.substring(0, colon) : docId;
            String rel = colon >= 0 ? docId.substring(colon + 1) : "";
            while (rel.startsWith("/")) rel = rel.substring(1);

            if ("primary".equalsIgnoreCase(volume)) {
                File base = Environment.getExternalStorageDirectory();
                return rel.isEmpty() ? base.getAbsolutePath()
                        : new File(base, rel).getAbsolutePath();
            }
            if ("home".equalsIgnoreCase(volume)) {
                File docs = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOCUMENTS);
                return rel.isEmpty() ? docs.getAbsolutePath()
                        : new File(docs, rel).getAbsolutePath();
            }
            if (!volume.isEmpty()) {
                File storage = new File("/storage/" + volume);
                return rel.isEmpty() ? storage.getAbsolutePath()
                        : new File(storage, rel).getAbsolutePath();
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void refreshNotificationSettingsUi() {
        boolean prefOn = App.downloadNotificationsEnabled(this);
        boolean permGranted = DownloadNotifier.hasPermission(this);
        boolean sysEnabled = DownloadNotifier.systemEnabled(this);
        boolean effectiveOn = prefOn && permGranted && sysEnabled;

        if (downloadNotifSwitch != null) {
            updatingNotifSwitch = true;
            downloadNotifSwitch.setChecked(effectiveOn);
            updatingNotifSwitch = false;
        }
        if (notifPermStatus != null) {
            int fallback = App.isNight(this) ? 0xFFFFFFFF : 0xFF24221C;
            if (!permGranted) {
                notifPermStatus.setText("Notification permission not granted");
                notifPermStatus.setTextColor(App.themeColor(this,
                        com.google.android.material.R.attr.colorOnSurfaceVariant, fallback));
            } else if (!sysEnabled) {
                notifPermStatus.setText("Disabled in Android notification settings");
                notifPermStatus.setTextColor(App.themeColor(this,
                        com.google.android.material.R.attr.colorError, fallback));
            } else if (prefOn) {
                notifPermStatus.setText("On · Silent progress (no sound)");
                notifPermStatus.setTextColor(App.themeColor(this,
                        com.google.android.material.R.attr.colorPrimary, fallback));
            } else {
                notifPermStatus.setText("Off · Download progress notifications muted");
                notifPermStatus.setTextColor(App.themeColor(this,
                        com.google.android.material.R.attr.colorOnSurfaceVariant, fallback));
            }
        }
        if (allPermissionsSummary != null) {
            allPermissionsSummary.setText(PermissionActivity.summaryText(this));
        }
    }

    private void syncActiveDownloadNotification() {
        DownloadJob job = activeJob();
        if (job == null || job.finished) return;
        DownloadRecord record = findRecord(job.recordId);
        if (record == null) return;
        if (!DownloadNotifier.canPost(this)) {
            DownloadNotifier.cancel(this);
            return;
        }
        if (job.paused) {
            DownloadNotifier.showPaused(this, record.title, record.progress,
                    record.itemIndex, record.itemCount);
        } else if (record.progress > 0 || record.itemIndex > 0) {
            DownloadNotifier.showProgress(this, record.title, record.progress,
                    Math.max(1, record.itemIndex), Math.max(1, record.itemCount),
                    record.itemLabel);
        } else {
            DownloadNotifier.showStarting(this, record.title, record.itemLabel);
        }
    }

    /** Maps the theme spinner position to an AppCompat night mode. */
    static int modeToNight(int mode) {
        switch (mode) {
            case 1: return AppCompatDelegate.MODE_NIGHT_NO;
            case 2: return AppCompatDelegate.MODE_NIGHT_YES;
            default: return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
    }

    private void loadDownloadHistory() {
        List<DownloadRecord> loaded = DownloadStore.load(this);
        downloadRecords.clear();
        boolean changed = false;
        int resumableCount = 0;
        for (DownloadRecord record : loaded) {
            if (record.unfinished()) {
                if (record.jobJson != null && !record.jobJson.isEmpty()) {
                    // Preserve interrupted/queued downloads as Paused so the user
                    // can tap Resume anytime to continue from the partial file.
                    if (!DownloadRecord.STATUS_PAUSED.equals(record.status)) {
                        record.status = DownloadRecord.STATUS_PAUSED;
                        changed = true;
                    }
                    record.stage = null;
                    record.detail = record.progress > 0
                            ? "Paused at " + record.progress + "% · Tap Resume to continue"
                            : "Paused · Tap Resume to continue";
                    resumableCount++;
                } else {
                    record.status = DownloadRecord.STATUS_FAILED;
                    if (record.itemCount > 1) {
                        record.itemLabel = "Interrupted by app restart";
                    }
                    changed = true;
                }
            }
            downloadRecords.add(record);
        }
        if (changed) DownloadStore.save(this, downloadRecords);
        renderDownloads();
        if (resumableCount > 0) {
            appendLog(resumableCount + " paused download(s) ready to resume in the Downloads tab.");
        }
    }

    private void addDownloadRecord(DownloadRecord record) {
        downloadRecords.add(0, record);
        while (downloadRecords.size() > 60) {
            DownloadRecord removed = downloadRecords.remove(downloadRecords.size() - 1);
            downloadViews.remove(removed.id);
        }
        DownloadStore.save(this, downloadRecords);
        if (currentTab == R.id.nav_downloads) renderDownloads();
    }

    private void renderDownloads() {
        if (downloadsList == null) return;
        downloadViews.clear();
        downloadsList.removeAllViews();
        downloadsEmpty.setVisibility(downloadRecords.isEmpty()
                ? View.VISIBLE : View.GONE);
        for (DownloadRecord record : downloadRecords) {
            View view = getLayoutInflater().inflate(
                    R.layout.item_download, downloadsList, false);
            bindDownload(view, record);
            downloadsList.addView(view);
            downloadViews.put(record.id, view);
        }
    }

    private void bindDownload(View view, DownloadRecord record) {
        Button copy = view.findViewById(R.id.downloadCopyBtn);
        Button retry = view.findViewById(R.id.downloadRetryBtn);
        Button pause = view.findViewById(R.id.downloadPauseBtn);
        Button cancel = view.findViewById(R.id.downloadCancelBtn);
        Button remove = view.findViewById(R.id.downloadRemoveBtn);

        copy.setOnClickListener(v -> copyToClipboard(record.url));
        retry.setOnClickListener(v -> retryFailed(record));
        pause.setOnClickListener(v -> {
            if (record.id.equals(activeDownloadId())) {
                pauseResumeDownload();
            } else if (record.canResumeSaved()) {
                resumeSavedRecord(record);
            }
        });
        cancel.setOnClickListener(v -> cancelRecord(record));
        remove.setOnClickListener(v -> {
            downloadRecords.remove(record);
            DownloadStore.save(this, downloadRecords);
            renderDownloads();
        });
        updateRecordView(view, record);
    }

    /** Updates texts and bars in one existing history row without re-binding listeners. */
    private void updateRecordView(DownloadRecord record) {
        View view = downloadViews.get(record.id);
        if (view != null) updateRecordView(view, record);
    }

    private void updateRecordView(View view, DownloadRecord record) {
        TextView title = view.findViewById(R.id.downloadTitle);
        TextView status = view.findViewById(R.id.downloadStatus);
        TextView meta = view.findViewById(R.id.downloadMeta);
        ProgressBar bar = view.findViewById(R.id.downloadProgress);
        TextView item = view.findViewById(R.id.downloadItem);
        ProgressBar itemBar = view.findViewById(R.id.downloadItemProgress);
        Button pause = view.findViewById(R.id.downloadPauseBtn);
        Button retry = view.findViewById(R.id.downloadRetryBtn);
        Button cancel = view.findViewById(R.id.downloadCancelBtn);
        Button remove = view.findViewById(R.id.downloadRemoveBtn);

        title.setText(record.title == null || record.title.isEmpty()
                ? record.url : record.title);
        String statusLabel = record.status;
        if (DownloadRecord.STATUS_DOWNLOADING.equals(record.status)) {
            statusLabel = record.stage != null && !record.stage.isEmpty()
                    ? record.stage
                    : record.status + " · " + record.progress + "%";
        } else if (DownloadRecord.STATUS_PAUSED.equals(record.status) && record.progress > 0) {
            statusLabel = record.status + " · " + record.progress + "%";
        }
        status.setText(statusLabel);
        String metaText = record.type + "  •  " + record.quality;
        if (record.itemCount > 1) {
            metaText += "  •  " + record.itemsDone + "/" + record.itemCount;
            if (record.failedItems > 0) metaText += "  •  " + record.failedItems + " failed";
        }
        meta.setText(metaText);
        bar.setProgress(record.progress);

        boolean multi = record.itemCount > 1;
        boolean hasDetail = record.active()
                && record.detail != null && !record.detail.isEmpty();
        item.setVisibility(multi || hasDetail ? View.VISIBLE : View.GONE);
        itemBar.setVisibility(multi ? View.VISIBLE : View.GONE);
        if (multi) {
            String baseLabel = record.itemLabel == null || record.itemLabel.isEmpty()
                    ? "Item " + record.itemIndex + "/" + record.itemCount
                    : record.itemLabel;
            item.setText(hasDetail ? baseLabel + " · " + record.detail : baseLabel);
            itemBar.setProgress(record.itemProgress);
        } else if (hasDetail) {
            item.setText(record.detail);
        }

        boolean active = record.active();
        boolean queued = DownloadRecord.STATUS_QUEUED.equals(record.status);
        boolean canRetry = record.canRetry() && !updating;
        retry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
        retry.setEnabled(canRetry);
        pause.setVisibility(active && !queued ? View.VISIBLE : View.GONE);
        pause.setText(record.paused() ? "Resume" : "Pause");
        pause.setEnabled(active && !queued);
        cancel.setVisibility(active ? View.VISIBLE : View.GONE);
        remove.setVisibility(active ? View.GONE : View.VISIBLE);
    }

    private DownloadRecord findRecord(String id) {
        if (id == null) return null;
        for (DownloadRecord record : downloadRecords) {
            if (id.equals(record.id)) return record;
        }
        return null;
    }

    private void updateActiveRecordItem(int itemNo, int total, String label) {
        DownloadRecord record = findRecord(activeDownloadId());
        if (record == null) return;
        boolean sameItem = record.itemIndex == itemNo;
        record.itemIndex = itemNo;
        record.itemCount = total;
        record.itemsDone = Math.max(0, itemNo - 1);
        if (!sameItem) record.itemProgress = 0;
        record.itemLabel = label;
        record.stage = null;
        record.detail = null;
        record.status = DownloadRecord.STATUS_DOWNLOADING;
        DownloadJob cur = activeJob();
        if (cur != null && record.id.equals(cur.recordId)) {
            record.jobJson = cur.toJsonString();
        }
        updateRecordView(record);
        DownloadStore.save(this, downloadRecords);
        DownloadNotifier.showProgress(this, record.title, record.progress, itemNo, total, label);
    }

    private void updateActiveRecordStatus(String status) {
        DownloadRecord record = findRecord(activeDownloadId());
        if (record == null) return;
        record.status = status;
        record.stage = null;
        record.detail = null;
        if (DownloadRecord.STATUS_STARTING.equals(status)) {
            record.itemProgress = 0;
        }
        updateRecordView(record);
    }

    private void updateActiveRecordProgress(int percent, int itemPercent, int itemNo,
                                            int total, String itemLabel,
                                            String stage, String detail) {
        DownloadRecord record = findRecord(activeDownloadId());
        if (record == null) return;
        if (DownloadRecord.STATUS_PAUSING.equals(record.status)
                || DownloadRecord.STATUS_PAUSED.equals(record.status)) {
            return;
        }
        int prevBucket = record.progress / 5;
        record.progress = percent;
        record.itemProgress = itemPercent;
        record.itemIndex = itemNo;
        record.itemCount = total;
        record.itemsDone = Math.max(0, itemNo - 1);
        record.stage = stage;
        record.detail = (detail == null || detail.isEmpty()) ? null : detail;
        if (itemLabel != null && !itemLabel.isEmpty()) record.itemLabel = itemLabel;
        if (DownloadRecord.STATUS_STARTING.equals(record.status)) {
            record.status = DownloadRecord.STATUS_DOWNLOADING;
        }
        updateRecordView(record);
        if (percent / 5 != prevBucket) {
            DownloadStore.save(this, downloadRecords);
        }
        if (stage != null) {
            DownloadNotifier.showProcessing(
                    this, record.title, stage, percent, itemNo, total);
        } else {
            String notifDetail = total > 1
                    ? (record.detail != null && !record.detail.isEmpty()
                    ? record.itemLabel + " · " + record.detail : record.itemLabel)
                    : (record.detail != null ? record.detail : "");
            DownloadNotifier.showProgress(
                    this, record.title, percent, itemNo, total, notifDetail);
        }
    }

    /** Updates history row, status label, and notifications when a job finishes. */
    private void finishJobUi(DownloadJob job, String status, boolean hasMoreQueued) {
        DownloadRecord record = findRecord(job.recordId);
        if (record != null) {
            record.status = status;
            record.stage = null;
            record.detail = null;
            if (DownloadRecord.STATUS_COMPLETED.equals(status)
                    || DownloadRecord.STATUS_CANCELLED.equals(status)) {
                record.jobJson = null;
            } else {
                record.jobJson = job.toJsonString();
            }
            record.failedItems = job.failedItems;
            record.retryJob = job.failedEntries.isEmpty() && !job.audioFailed
                    ? null : job;
            if (DownloadRecord.STATUS_COMPLETED.equals(status)) {
                record.progress = 100;
                record.itemProgress = 100;
                record.itemsDone = record.itemCount;
                if (record.itemCount > 1) {
                    record.itemLabel = job.failedItems > 0
                            ? "Finished with " + job.failedItems + " failed item(s)"
                            : "All items completed";
                }
            }
            if (DownloadRecord.STATUS_CANCELLED.equals(status)
                    || DownloadRecord.STATUS_FAILED.equals(status)) {
                record.itemLabel = DownloadRecord.STATUS_CANCELLED.equals(status)
                        ? "Cancelled" : "Stopped after an error";
            }
            updateRecordView(record);
        }
        DownloadStore.save(this, downloadRecords);

        if (!hasMoreQueued) {
            if (DownloadRecord.STATUS_COMPLETED.equals(status)) {
                progressBar.setProgress(100);
                statusText.setText("100%");
                DownloadNotifier.showCompleted(this,
                        record != null ? record.title : job.playlistTitle,
                        record != null ? record.itemCount : 1,
                        job.failedItems);
            } else if (DownloadRecord.STATUS_CANCELLED.equals(status)) {
                statusText.setText("Cancelled");
                DownloadNotifier.cancel(this);
            } else if (DownloadRecord.STATUS_FAILED.equals(status)) {
                statusText.setText("Failed");
                DownloadNotifier.showFailed(this,
                        record != null ? record.title : job.playlistTitle);
            }
        }
    }

    /** Re-queues only the entries that failed in an earlier batch. */
    private void retryFailed(DownloadRecord record) {
        if (record == null || record.retryJob == null
                || (record.retryJob.failedEntries.isEmpty()
                && !record.retryJob.audioFailed)) {
            toast("Nothing to retry");
            return;
        }
        if (updating) {
            toast("Wait for yt-dlp update to finish");
            return;
        }
        DownloadJob source = record.retryJob;
        final List<PlaylistEntry> entries = new ArrayList<>(source.failedEntries);

        DownloadJob job = new DownloadJob();
        job.recordId = UUID.randomUUID().toString();
        job.sourceUrl = source.sourceUrl;
        job.playlist = source.playlist;
        job.playlistTitle = source.playlistTitle;
        job.mediaType = source.mediaType;
        job.height = source.height;
        job.container = source.container;
        job.subs = source.subs;
        job.audioQuality = source.audioQuality;
        job.customArgs = source.customArgs;
        job.allTracks = source.allTracks;
        job.useAria = source.useAria;
        job.embedMeta = source.embedMeta;
        job.embedThumb = source.embedThumb;
        job.embedSubs = source.embedSubs;
        job.chosen = source.chosen;
        job.tracks = new ArrayList<>(source.tracks);
        job.maxAudioKbps = source.maxAudioKbps;
        job.entries = entries;
        // Only re-download the sound when it failed earlier. A photo-only
        // retry must not create a second copy of an already saved MP3.
        job.imageAudio = source.audioFailed && source.imageAudioUrl != null
                && !source.imageAudioUrl.trim().isEmpty();
        job.imageAudioUrl = source.imageAudioUrl;
        job.imageAudioTitle = source.imageAudioTitle;
        job.imageAudioFormat = source.imageAudioFormat;
        job.imageAudioDuration = source.imageAudioDuration;
        job.imageAudioOnly = source.imageAudioOnly;

        DownloadRecord retry = new DownloadRecord();
        retry.id = job.recordId;
        retry.kind = source.playlist ? "playlist" : "single";
        retry.title = (record.title == null || record.title.isEmpty()
                ? "Failed items" : record.title) + " · retry";
        retry.url = record.url;
        retry.type = record.type;
        retry.quality = record.quality;
        retry.status = DownloadRecord.STATUS_QUEUED;
        retry.time = System.currentTimeMillis();
        retry.itemCount = entries.size() + (job.imageAudio ? 1 : 0);
        retry.itemLabel = "Retrying " + retry.itemCount + " failed item(s)…";
        retry.progress = 0;
        retry.itemProgress = 0;

        // The old row must not offer the same retry twice.
        record.retryJob = null;
        updateRecordView(record);

        appendLog("Retrying " + retry.itemCount + " failed item(s).");
        enqueueJob(job, retry, true);
    }

    private void clearDownloadHistory() {
        if (activeDownloadId() != null || (queueManager != null && queueManager.hasPendingQueue())) {
            toast("Cancel active and queued downloads first");
            return;
        }
        downloadRecords.clear();
        DownloadStore.save(this, downloadRecords);
        renderDownloads();
    }

    private void clearLog() {
        synchronized (logLock) {
            pendingLog.setLength(0);
        }
        logBuilder.setLength(0);
        logText.setText("");
    }

    private void pasteFromClipboard() {
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || !clipboard.hasPrimaryClip()) {
            toast("Clipboard is empty");
            return;
        }
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            toast("Clipboard is empty");
            return;
        }
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        if (text == null || text.toString().trim().isEmpty()) {
            toast("Clipboard is empty");
            return;
        }
        urlInput.setText(text.toString().trim());
        urlInput.setSelection(urlInput.getText().length());
    }

    private void copyToClipboard(String text) {
        if (text == null || text.trim().isEmpty()) {
            toast("Nothing to copy");
            return;
        }
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) {
            toast("Clipboard unavailable");
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("NELYO", text));
        toast("Copied");
    }

    // ------------------------------------------------------------------
    // UI utilities
    // ------------------------------------------------------------------

    private void setBusy(boolean b) {
        busy = b;
        refreshBusyUi();
    }

    private void refreshBusyUi() {
        busy = scanning || updating || activeJob() != null;
        runOnUiThread(() -> {
            final boolean canScan = ready && !scanning && !updating;
            final boolean hasJob = activeJob() != null;
            final boolean canUpdate = ready && !scanning && !updating
                    && !hasJob && (queueManager == null || !queueManager.hasPendingQueue());
            scanBtn.setEnabled(canScan);
            updateBtn.setEnabled(canUpdate);
            updateDownloadActionLabel();
            cancelBtn.setEnabled(hasJob);
            pauseBtn.setEnabled(hasJob);
            pauseBtn.setText(activeJob() != null && queueManager.isPaused() ? "Resume" : "Pause");
            if (themeSpin != null) themeSpin.setEnabled(canUpdate);
            if (dynamicColorSwitch != null) {
                dynamicColorSwitch.setEnabled(canUpdate && Build.VERSION.SDK_INT >= 31);
            }
        });
    }

    private void appendLog(String text) {
        if (text == null) return;
        if (isFinishing() || isDestroyed()) return;
        boolean added = false;
        synchronized (logLock) {
            for (String raw : text.replace("\r", "").split("\n")) {
                String t = raw.trim();
                if (t.isEmpty()) continue;
                pendingLog.append(t).append('\n');
                added = true;
            }
            if (pendingLog.length() > LOG_MAX_CHARS * 2) {
                pendingLog.delete(0, pendingLog.length() - LOG_MAX_CHARS);
            }
            if (added && !logFlushScheduled) {
                logFlushScheduled = true;
                // Never touch a TextView from the download worker threads.
                uiHandler.postDelayed(flushLogTask, LOG_FLUSH_MS);
            }
        }
    }

    /** Runs on the main thread only. */
    private void flushLog() {
        final String chunk;
        synchronized (logLock) {
            logFlushScheduled = false;
            if (pendingLog.length() == 0) return;
            chunk = pendingLog.toString();
            pendingLog.setLength(0);
        }
        logBuilder.append(chunk);
        if (logBuilder.length() > LOG_MAX_CHARS) {
            int cut = logBuilder.length() - LOG_MAX_CHARS;
            int newline = logBuilder.indexOf("\n", cut);
            logBuilder.delete(0, newline >= 0 ? newline + 1 : cut);
        }
        logText.setText(logBuilder.toString());
        if (logScroll != null) {
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void toast(String message) {
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
    }

    /** Copy the whole log to the clipboard; the log text can also be selected by hand. */
    private void copyLogToClipboard() {
        flushLog();
        final String text = logBuilder.toString();
        if (text.trim().isEmpty()) {
            toast("Log is empty");
            return;
        }
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) {
            toast("Clipboard unavailable");
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("NELYO log", text));
        toast("Log copied (" + text.length() + " characters)");
    }
}
