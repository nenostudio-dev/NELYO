// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.activities;
import com.nenostudio.nelyo.utils.LibraryLoader;
import com.nenostudio.nelyo.utils.SafeLaunch;
import com.nenostudio.nelyo.extractors.ImageExtractor;
import com.nenostudio.nelyo.cookies.CookieStore;
import com.nenostudio.nelyo.playlists.PlaylistSession;
import com.nenostudio.nelyo.downloads.DownloadStore;
import com.nenostudio.nelyo.managers.SetupManager;
import com.nenostudio.nelyo.models.QualityOptions;
import com.nenostudio.nelyo.models.PlaylistEntry;
import com.nenostudio.nelyo.models.DownloadProgressTracker;
import com.nenostudio.nelyo.models.DownloadRecord;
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
    /** Dedicated sequential worker for queued download jobs so scans never block on downloads. */
    private final ExecutorService downloadExecutor = Executors.newSingleThreadExecutor();
    /** FIFO queue of pending download jobs (accessed on main thread). */
    private final java.util.ArrayDeque<DownloadJob> downloadQueue = new java.util.ArrayDeque<>();
    private final List<Track> tracks = new ArrayList<>();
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
    /** Record id of the download currently running, or null. */
    private String activeDownloadId = null;
    private DownloadJob activeJob = null;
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

    private volatile int lastProgressPercent = -1;
    private volatile int lastItemPercent = -1;
    private volatile long lastProgressUiAt = 0;
    private volatile String lastProgressStage = null;
    private volatile String processId = null;
    private volatile String cookiesPath = null;
    private String lastNormalizedCookies = null;
    private long lastNormalizedCookiesStamp = -1;
    private volatile boolean scanning = false;
    private volatile boolean updating = false;
    private volatile boolean busy = false;
    private volatile boolean ready = false;
    /** Set when startup fails; prevents onResume from touching half-bound views. */
    private boolean startupFailed = false;
    /** URL whose formats are currently reflected in the quality selector. */
    private String scannedUrl = null;

    static class Track {
        String lang, fid, ext, note;
        double abr;

        @Override
        public String toString() {
            return languageLabel(lang) + "  •  " + (int) abr + " kbps  •  " + ext;
        }
    }

    /** Everything the scan found for a link, single video or playlist. */
    static class ScanResult {
        String title = "";
        String uploader = "";
        String thumbnail = "";
        String platform = "";
        int duration;
        int videoFormats;
        int maxAudioKbps;
        boolean playlist;
        /** Number of video entries in a playlist (or 1 for a single video). */
        int videoEntries;
        /** Number of photo entries (Instagram image-only posts and carousels). */
        int imageCount;
        /** True when the post has photos but no downloadable video. */
        boolean imageOnly;
        /** Optional audio track bundled with a photo post (TikTok sound). */
        String imageAudioUrl = "";
        String imageAudioTitle = "";
        String imageAudioFormat = "";
        int imageAudioDuration;
        final List<Track> tracks = new ArrayList<>();
        final List<Integer> heights = new ArrayList<>();
        final List<PlaylistEntry> entries = new ArrayList<>();
    }

    /** Immutable snapshot of a download started from the UI. */
    public static class DownloadJob {
        String recordId;
        String sourceUrl;
        String playlistTitle = "";
        String mediaType = "Video";
        Integer height;
        String container = "mp4";
        String subs;
        String audioQuality;
        String customArgs = "";
        boolean playlist;
        boolean allTracks;
        boolean useAria;
        boolean embedMeta;
        boolean embedThumb;
        boolean embedSubs;
        Track chosen;
        List<Track> tracks = new ArrayList<>();
        int maxAudioKbps;
        List<PlaylistEntry> entries = new ArrayList<>();
        int itemsDone;
        int failedItems;
        /** Photo posts may bundle an original sound that can be saved too. */
        boolean imageAudio;
        /** True when the queue contains only the photo post's sound. */
        boolean imageAudioOnly;
        String imageAudioUrl = "";
        String imageAudioTitle = "";
        String imageAudioFormat = "";
        int imageAudioDuration;
        boolean audioFailed;
        final List<PlaylistEntry> failedEntries = new ArrayList<>();
        volatile boolean pauseRequested;
        volatile boolean cancelRequested;
        volatile boolean paused;
        volatile boolean running;
        volatile boolean finished;
    }

    /** Human-readable language name plus its short code, e.g. "Bangla (bn)". */
    private static String languageLabel(String lang) {
        if (lang == null || lang.isEmpty()) return "Original";
        String raw = lang.toLowerCase(Locale.ROOT).trim();
        if ("original".equals(raw) || "unknown".equals(raw)) return "Original";
        String base = raw.contains("-") ? raw.substring(0, raw.indexOf('-')) : raw;
        String entry;
        switch (base) {
            case "bn": case "bangla": case "bengali": entry = "Bangla|bn"; break;
            case "en": case "english": entry = "English|en"; break;
            case "hi": case "hindi": entry = "Hindi|hi"; break;
            case "ta": case "tamil": entry = "Tamil|ta"; break;
            case "te": case "telugu": entry = "Telugu|te"; break;
            case "mr": case "marathi": entry = "Marathi|mr"; break;
            case "pa": case "punjabi": entry = "Punjabi|pa"; break;
            case "gu": case "gujarati": entry = "Gujarati|gu"; break;
            case "kn": case "kannada": entry = "Kannada|kn"; break;
            case "ml": case "malayalam": entry = "Malayalam|ml"; break;
            case "ur": case "urdu": entry = "Urdu|ur"; break;
            case "ne": case "nepali": entry = "Nepali|ne"; break;
            case "si": case "sinhala": case "sinhalese": entry = "Sinhala|si"; break;
            case "es": case "spanish": entry = "Spanish|es"; break;
            case "fr": case "french": entry = "French|fr"; break;
            case "de": case "german": entry = "German|de"; break;
            case "pt": case "portuguese": entry = "Portuguese|pt"; break;
            case "ru": case "russian": entry = "Russian|ru"; break;
            case "ja": case "japanese": entry = "Japanese|ja"; break;
            case "ko": case "korean": entry = "Korean|ko"; break;
            case "zh": case "chinese": entry = "Chinese|zh"; break;
            case "ar": case "arabic": entry = "Arabic|ar"; break;
            case "tr": case "turkish": entry = "Turkish|tr"; break;
            case "id": case "indonesian": entry = "Indonesian|id"; break;
            case "vi": case "vietnamese": entry = "Vietnamese|vi"; break;
            case "th": case "thai": entry = "Thai|th"; break;
            case "it": case "italian": entry = "Italian|it"; break;
            case "nl": case "dutch": entry = "Dutch|nl"; break;
            case "pl": case "polish": entry = "Polish|pl"; break;
            default:
                String cap = Character.toUpperCase(base.charAt(0)) + base.substring(1);
                entry = cap + "|" + base;
                break;
        }
        String[] parts = entry.split("\\|");
        return parts[0] + " (" + parts[1] + ")";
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
    protected void onDestroy() {
        DownloadJob job = activeJob;
        if (job != null) {
            job.cancelRequested = true;
            String id = processId;
            if (id != null) {
                try {
                    YoutubeDL.getInstance().destroyProcessById(id);
                } catch (Throwable ignored) { }
            }
            DownloadNotifier.cancel(this);
        }
        downloadQueue.clear();
        executor.shutdownNow();
        downloadExecutor.shutdownNow();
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

    private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\s]+");

    private String extractUrl(String text) {
        List<String> urls = extractUrls(text);
        return urls.isEmpty() ? null : urls.get(0);
    }

    /** Extracts all distinct HTTP(S) URLs from text, preserving order. */
    private List<String> extractUrls(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = URL_PATTERN.matcher(text);
        while (m.find()) {
            String u = m.group();
            u = u.replaceAll("[.,;:!?)]+$", "");
            u = u.replaceAll("['\"]+$", "");
            if (u.contains("instagram.com") || u.contains("instagr.am")) {
                try {
                    Uri uri = Uri.parse(u);
                    u = uri.getScheme() + "://" + uri.getAuthority() + uri.getPath();
                } catch (Exception ignored) { }
            }
            if (!u.isEmpty() && !out.contains(u)) {
                out.add(u);
            }
        }
        return out;
    }

    private String detectPlatform(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        if (u.contains("youtube") || u.contains("youtu.be")) return "YouTube";
        if (u.contains("tiktok")) return "TikTok";
        if (u.contains("facebook") || u.contains("fb.watch")) return "Facebook";
        if (u.contains("instagram") || u.contains("instagr.am")) return "Instagram";
        if (u.contains("twitter") || u.contains("x.com")) return "Twitter";
        if (u.contains("vimeo")) return "Vimeo";
        if (u.contains("soundcloud")) return "SoundCloud";
        if (u.contains("dailymotion") || u.contains("dai.ly")) return "Dailymotion";
        if (u.contains("twitch")) return "Twitch";
        if (u.contains("reddit")) return "Reddit";
        if (u.contains("pinterest") || u.contains("pin.it")) return "Pinterest";
        if (u.contains("snapchat")) return "Snapchat";
        if (u.contains("linkedin")) return "LinkedIn";
        if (u.contains("tumblr")) return "Tumblr";
        if (u.contains("bandcamp")) return "Bandcamp";
        if (u.contains("mixcloud")) return "Mixcloud";
        if (u.contains("vk.com") || u.contains("vkvideo")) return "VK";
        if (u.contains("ok.ru")) return "OK.ru";
        if (u.contains("streamable")) return "Streamable";
        if (u.contains("loom")) return "Loom";
        return "Other";
    }

    /**
     * yt-dlp's presence check fails with a very technical message for image-only
     * Instagram posts. Turn the common failures into guidance a normal user can
     * act on, while the raw error stays in the log for troubleshooting.
     */
    private String friendlyScanError(String url, String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        boolean instagram = "Instagram".equals(detectPlatform(url));

        if (isNoVideoError(raw)) {
            if (instagram) {
                return "This Instagram post has no downloadable video or photo. "
                        + "It may be private, age-restricted, or the link may be wrong.";
            }
            return "No downloadable video was found at this link. The page may contain "
                    + "only images or other non-video media.";
        }

        if (instagram && isInstagramAuthError(raw)) {
            return "Instagram needs cookies for this post. Add a cookie profile in "
                    + "Settings → Cookie profiles, then scan again.";
        }

        if (isAuthOrAgeError(raw)) {
            return "This site wants you to sign in or confirm your age. Open "
                    + "Settings → Cookie profiles, import cookies from a browser that is "
                    + "logged in to the site, then scan again.";
        }

        if (lower.contains("unsupported url")) {
            return "This link is not supported by yt-dlp yet. Tap Update yt-dlp in "
                    + "Settings, or add a cookie profile if the page is login-gated.";
        }
        if (lower.contains("http error 429") || lower.contains("too many requests")) {
            return "The site is rate-limiting requests. Wait a few minutes, then try again.";
        }
        return raw;
    }

    private static boolean isNoVideoError(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return lower.contains("no video formats found")
                || lower.contains("there is no video in this post")
                || lower.contains("no video in this post")
                || lower.contains("no video formats");
    }

    private static boolean isUnsupportedUrlError(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return lower.contains("unsupported url");
    }

    /**
     * Login walls and age gates look different on every site, but yt-dlp's
     * messages share a few phrases. Detecting them lets any site — not just
     * Instagram — point the user at cookie profiles instead of a raw traceback.
     */
    private static boolean isAuthOrAgeError(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return lower.contains("sign in to confirm your age")
                || lower.contains("confirm your age")
                || lower.contains("age-restricted")
                || lower.contains("age restricted")
                || lower.contains("inappropriate for some users")
                || lower.contains("login required")
                || lower.contains("log in to confirm")
                || lower.contains("requires authentication")
                || lower.contains("authentication required")
                || lower.contains("this video is private")
                || lower.contains("private video")
                || lower.contains("members-only")
                || lower.contains("join this channel");
    }

    private static boolean isInstagramAuthError(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return lower.contains("login")
                || lower.contains("log in")
                || lower.contains("rate-limit")
                || lower.contains("rate limit")
                || lower.contains("empty media response")
                || lower.contains("restricted")
                || lower.contains("private")
                || lower.contains("cookies")
                || lower.contains("follow");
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
        Track t = chosenTrack();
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
    private List<Track> parseAudioTracks(JSONObject info) {
        Map<String, Track> best = new LinkedHashMap<>();
        JSONArray formats = info.optJSONArray("formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                String acodec = f.optString("acodec", "none");
                String vcodec = f.optString("vcodec", "none");
                if (acodec.isEmpty() || "none".equals(acodec)) continue;
                if (!vcodec.isEmpty() && !"none".equals(vcodec)) continue;

                String fid = f.optString("format_id", "");
                if (fid.isEmpty()) continue;
                String lang = f.optString("language", "");
                if (lang.isEmpty()) lang = "original";
                lang = lang.toLowerCase(Locale.ROOT);

                Track t = new Track();
                t.lang = lang;
                t.fid = fid;
                t.ext = f.optString("ext", "");
                t.note = f.optString("format_note", "");
                t.abr = f.optDouble("abr", 0);
                if (t.abr <= 0) t.abr = f.optDouble("tbr", 0);

                Track cur = best.get(lang);
                if (cur == null || t.abr > cur.abr) best.put(lang, t);
            }
        }
        List<Track> found = new ArrayList<>(best.values());
        Collections.sort(found, (a, b) -> Double.compare(b.abr, a.abr));
        return found;
    }

    private JSONObject parseInfoJson(String raw) throws Exception {
        if (raw == null) throw new Exception("Empty output from yt-dlp");
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new Exception("Could not parse yt-dlp JSON: " + raw.substring(0,
                    Math.min(raw.length(), 200)));
        }
        return new JSONObject(raw.substring(start, end + 1));
    }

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
            if (activeJob == null) statusText.setText("Scanning link...");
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
                    if (activeJob == null) {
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

    /** Reads a single video or a whole playlist without downloading anything. */
    private ScanResult collectScan(String url, boolean detectPlaylists) throws Exception {
        // A direct bitmap link is not something yt-dlp can download. Detect it
        // before invoking the engine so a pasted .jpg/.png opens as a photo.
        if (ImageExtractor.looksLikeImageUrl(url)) {
            ImageExtractor.Result images = ImageExtractor.direct(url, preparedCookiesPath());
            return imageOnlyScanResult(url, images);
        }

        // yt-dlp rejects /photo/ links even though TikTok's mobile page embeds
        // the complete slideshow. Read it directly so the scan succeeds without
        // waiting for an "unsupported URL" error and losing the sound metadata.
        if (ImageExtractor.isTikTokPhotoUrl(url)) {
            try {
                ImageExtractor.Result images = ImageExtractor.extract(url, "TikTok",
                        preparedCookiesPath(), false, null);
                if (!images.entries.isEmpty()) {
                    appendLog("TikTok photo post: " + images.entries.size()
                            + " photo(s)" + (images.audioUrl.isEmpty()
                            ? "" : " + original sound"));
                    return imageOnlyScanResult(url, images);
                }
            } catch (Throwable t) {
                appendLog("TikTok photo parser: "
                        + (t.getMessage() == null ? t.toString() : t.getMessage()));
            }
        }

        final boolean instagram = "Instagram".equals(detectPlatform(url));
        YoutubeDLRequest req = new YoutubeDLRequest(url);
        applyCacheDir(req);
        req.addOption("--dump-single-json");
        req.addOption("--skip-download");
        req.addOption("--no-warnings");
        req.addOption("--flat-playlist");
        if (!detectPlaylists && !instagram) req.addOption("--no-playlist");
        if (instagram) {
            // Photo posts have no formats at all. Without this flag yt-dlp
            // aborts before printing the metadata we need for their image URLs.
            req.addOption("--ignore-no-formats-error");
        }
        String cookieArg = preparedCookiesPath();
        if (cookieArg != null) {
            req.addOption("--cookies", cookieArg);
        }
        YoutubeDLResponse resp;
        try {
            resp = YoutubeDL.getInstance().execute(req, null);
        } catch (Throwable firstError) {
            if (!isUnsupportedUrlError(firstError.getMessage())) throw firstError;
            // No dedicated extractor matched this host. yt-dlp's generic
            // extractor can still read standard players, embeds and direct
            // media on many smaller sites, so give it one chance before the
            // scan is reported as unsupported.
            appendLog("No dedicated extractor — retrying with the generic extractor.");
            req.addOption("--force-generic-extractor");
            resp = YoutubeDL.getInstance().execute(req, null);
        }
        JSONObject info = parseInfoJson(resp.getOut());

        ScanResult result = new ScanResult();
        result.platform = detectPlatform(url);
        JSONArray entries = info.optJSONArray("entries");
        // Instagram carousels are posts, not playlists: always expose every
        // slide so photo carousels work even when playlist detection is off.
        boolean playlist = (detectPlaylists || instagram)
                && entries != null && entries.length() > 0
                && !"video".equals(info.optString("_type", ""));

        if (playlist) {
            fillPlaylistInfo(result, info);
            if (result.entries.isEmpty()) {
                throw new Exception("This playlist has no downloadable videos");
            }
            result.imageOnly = result.imageCount > 0 && result.videoEntries == 0;
            // Playlist metadata is flat, so inspect the first real video once to
            // discover the real resolutions and audio languages. Image-only
            // carousels have nothing to inspect.
            PlaylistEntry firstVideo = null;
            for (PlaylistEntry candidate : result.entries) {
                if (!candidate.image) {
                    firstVideo = candidate;
                    break;
                }
            }
            if (firstVideo != null) {
                try {
                    JSONObject first = fetchVideoInfo(firstVideo.url, firstVideo.playlistItem);
                    fillVideoDetails(result, first, true);
                    if (result.thumbnail == null || result.thumbnail.isEmpty()) {
                        result.thumbnail = extractThumbnail(first);
                    }
                } catch (Throwable t) {
                    appendLog("Playlist: could not read formats from the first video ("
                            + (t.getMessage() == null ? t.toString() : t.getMessage())
                            + "). Best quality will be used.");
                }
            }
            if (result.videoEntries == 0 && result.imageCount == 0) {
                throw new Exception("There is no video in this post");
            }
            appendLog("Playlist detected: " + result.title + " ("
                    + result.videoEntries + " video(s), " + result.imageCount
                    + " photo(s))");
        } else {
            fillVideoDetails(result, info, false);
            if (result.videoFormats == 0 && isImageInfo(info)) {
                String imageUrl = pickImageUrl(info);
                PlaylistEntry photo = new PlaylistEntry();
                photo.index = 1;
                photo.title = imageTitle(result.title);
                photo.url = url;
                photo.uploader = result.uploader;
                photo.image = true;
                photo.imageUrl = imageUrl;
                photo.thumbUrl = imageUrl;
                JSONObject best = bestImageInfo(info);
                if (best != null) {
                    photo.width = best.optInt("width", 0);
                    photo.height = best.optInt("height", 0);
                }
                photo.format = ImageExtractor.extensionFromUrl(imageUrl);
                photo.referer = result.platform.equals("Instagram")
                        ? "https://www.instagram.com/" : "";
                result.entries.add(photo);
                result.imageCount = 1;
                result.imageOnly = true;
                String preview = pickSmallImageUrl(info);
                result.thumbnail = preview.isEmpty() ? imageUrl : preview;
            }
            if (result.videoFormats == 0 && result.imageCount == 0) {
                throw new Exception("No video formats found!");
            }
        }

        // yt-dlp only reports one thumbnail per post. Fill in the remaining
        // photos for platforms whose galleries live outside its video model.
        maybeMergePlatformImages(url, result, cookieArg);

        if (result.imageOnly) {
            result.title = imageTitle(result.title);
        }
        if (result.title == null || result.title.trim().isEmpty()) {
            result.title = "Untitled";
        }
        return result;
    }

    /** Converts an {@link ImageExtractor.Result} into the existing scan shape. */
    private ScanResult imageOnlyScanResult(String url, ImageExtractor.Result images) {
        ScanResult result = new ScanResult();
        result.platform = detectPlatform(url);
        result.title = images.title == null || images.title.trim().isEmpty()
                ? "Photos" : images.title.trim();
        result.uploader = images.uploader == null ? "" : images.uploader;
        result.thumbnail = images.thumbnail == null ? "" : images.thumbnail;
        result.entries.addAll(images.entries);
        result.imageCount = result.entries.size();
        result.videoEntries = 0;
        result.videoFormats = 0;
        result.imageOnly = true;
        result.playlist = result.entries.size() > 1;
        result.imageAudioUrl = images.audioUrl == null ? "" : images.audioUrl;
        result.imageAudioTitle = images.audioTitle == null ? "" : images.audioTitle;
        result.imageAudioFormat = images.audioFormat == null ? "" : images.audioFormat;
        result.imageAudioDuration = images.audioDuration;
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            for (PlaylistEntry entry : result.entries) {
                if (entry.thumbUrl != null && !entry.thumbUrl.isEmpty()) {
                    result.thumbnail = entry.thumbUrl;
                    break;
                }
            }
        }
        if (result.title == null || result.title.trim().isEmpty()) {
            result.title = "Photo";
        }
        return result;
    }

    /** Last-chance image extraction after yt-dlp says there is no video. */
    private ScanResult tryFallbackImages(String url) {
        String platform = detectPlatform(url);
        String cookies = preparedCookiesPath();
        boolean capable = "TikTok".equals(platform) || "Reddit".equals(platform)
                || "X".equals(platform) || "Twitter".equals(platform)
                || "Pinterest".equals(platform) || "Facebook".equals(platform)
                || "Instagram".equals(platform);
        try {
            if (ImageExtractor.looksLikeImageUrl(url)) {
                ImageExtractor.Result direct = ImageExtractor.direct(url, cookies);
                if (!direct.entries.isEmpty()) return imageOnlyScanResult(url, direct);
            }
            ImageExtractor.Probe probe = ImageExtractor.probeImage(url, cookies, "");
            if (probe.contentType != null
                    && probe.contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
                ImageExtractor.Result direct = ImageExtractor.direct(url, cookies);
                if (!direct.entries.isEmpty()) return imageOnlyScanResult(url, direct);
            }
            if (!capable) return null;
            ImageExtractor.Result images = ImageExtractor.extract(
                    url, platform, cookies, false, null);
            return images.entries.isEmpty() ? null : imageOnlyScanResult(url, images);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void maybeMergePlatformImages(String url, ScanResult result, String cookieArg) {
        String platform = result.platform == null ? "" : result.platform;
        boolean capable = "TikTok".equals(platform) || "Reddit".equals(platform)
                || "X".equals(platform) || "Twitter".equals(platform)
                || "Pinterest".equals(platform) || "Facebook".equals(platform)
                || "Instagram".equals(platform);
        if (!capable) return;
        boolean hasVideo = result.videoFormats > 0 || result.videoEntries > 0;
        // Instagram photos already come from yt-dlp's carousel entries. For a
        // video-only post the page's CDN thumbnails are covers, not extra
        // photos, so they must not be added to the gallery.
        if ("Instagram".equals(platform) && (result.imageCount > 0 || hasVideo)) return;
        ImageExtractor.Result images = ImageExtractor.extract(
                url, platform, cookieArg, hasVideo, result.title);
        if (images == null || images.entries.isEmpty()) return;

        java.util.Set<String> existing = new java.util.HashSet<>();
        for (PlaylistEntry entry : result.entries) {
            if (entry.image && entry.imageUrl != null) {
                existing.add(imageKey(entry.imageUrl));
            }
        }
        int added = 0;
        for (PlaylistEntry entry : images.entries) {
            if (entry.imageUrl == null || entry.imageUrl.isEmpty()) continue;
            if (!existing.add(imageKey(entry.imageUrl))) continue;
            result.entries.add(entry);
            result.imageCount++;
            added++;
        }
        if (!hasVideo && !images.audioUrl.isEmpty()) {
            result.imageAudioUrl = images.audioUrl;
            result.imageAudioTitle = images.audioTitle;
            result.imageAudioFormat = images.audioFormat;
            result.imageAudioDuration = images.audioDuration;
        }
        if (added == 0) return;
        boolean video = result.videoFormats > 0 || result.videoEntries > 0;
        result.imageOnly = !video && result.imageCount > 0;
        if (result.entries.size() > 1) result.playlist = true;
        if (result.imageOnly) {
            result.title = imageTitle(result.title);
            result.videoFormats = 0;
        }
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            result.thumbnail = images.thumbnail;
        }
        appendLog("Image gallery: added " + added + " photo(s) from "
                + (platform.isEmpty() ? "this link" : platform));
    }

    private static String imageKey(String url) {
        if (url == null) return "";
        String clean = url;
        int cut = clean.indexOf('?');
        if (cut >= 0) clean = clean.substring(0, cut);
        cut = clean.indexOf('#');
        if (cut >= 0) clean = clean.substring(0, cut);
        return clean.toLowerCase(Locale.ROOT);
    }

    /** One detailed (non-flat) extraction used for the first playlist entry. */
    private JSONObject fetchVideoInfo(String videoUrl) throws Exception {
        return fetchVideoInfo(videoUrl, 0);
    }

    private JSONObject fetchVideoInfo(String videoUrl, int playlistItem) throws Exception {
        YoutubeDLRequest req = new YoutubeDLRequest(videoUrl);
        applyCacheDir(req);
        req.addOption("--dump-single-json");
        req.addOption("--skip-download");
        req.addOption("--no-warnings");
        req.addOption("--no-playlist");
        if (playlistItem > 0) {
            req.addOption("--playlist-items", String.valueOf(playlistItem));
        }
        String cookieArg = preparedCookiesPath();
        if (cookieArg != null) {
            req.addOption("--cookies", cookieArg);
        }
        YoutubeDLResponse resp = YoutubeDL.getInstance().execute(req, null);
        return parseInfoJson(resp.getOut());
    }

    private void fillPlaylistInfo(ScanResult result, JSONObject info) {
        result.playlist = true;
        final boolean instagram = "Instagram".equals(result.platform);
        result.title = info.optString("title", "Playlist");
        if (result.title.trim().isEmpty()) result.title = "Playlist";
        result.uploader = info.optString("uploader", "");
        result.thumbnail = extractThumbnail(info);
        String preview = pickSmallImageUrl(info);
        if (!preview.isEmpty()) result.thumbnail = preview;
        JSONArray entries = info.optJSONArray("entries");
        long totalDuration = 0;
        int sequential = 1;
        if (entries != null) {
            for (int i = 0; i < entries.length(); i++) {
                JSONObject e = entries.optJSONObject(i);
                if (e == null) continue;
                PlaylistEntry entry = new PlaylistEntry();
                entry.index = e.optInt("playlist_index", sequential);
                if (entry.index <= 0) entry.index = sequential;
                sequential++;
                if (instagram) entry.playlistItem = entry.index;
                entry.title = e.optString("title", "Untitled");
                if (entry.title == null || entry.title.trim().isEmpty()) {
                    entry.title = "Untitled";
                }
                entry.duration = e.optInt("duration", 0);
                entry.uploader = e.optString("uploader", "");
                if (entry.uploader == null || entry.uploader.trim().isEmpty()) {
                    entry.uploader = e.optString("channel", "");
                }
                if (entry.uploader == null) entry.uploader = "";
                entry.thumbUrl = pickPlaylistThumbnail(e);

                String entryUrl = e.optString("webpage_url", "");
                if (!entryUrl.startsWith("http")) entryUrl = e.optString("url", "");
                if (!entryUrl.startsWith("http")) {
                    String id = e.optString("id", "");
                    if ("YouTube".equals(result.platform) && !id.isEmpty()) {
                        entryUrl = "https://www.youtube.com/watch?v=" + id;
                    }
                }
                if (!entryUrl.startsWith("http")) {
                    entryUrl = info.optString("webpage_url", "");
                }

                // Instagram carousels mix videos and photos. Photos have no
                // formats at all, but their largest thumbnail is the full image.
                if (instagram && countVideoFormats(e) == 0) {
                    if (!isImageInfo(e)) continue;
                    String imageUrl = pickImageUrl(e);
                    if (imageUrl.isEmpty()) continue;
                    entry.image = true;
                    entry.imageUrl = imageUrl;
                    entry.url = entryUrl;
                    entry.title = "Photo " + entry.index;
                    entry.format = ImageExtractor.extensionFromUrl(imageUrl);
                    entry.referer = "https://www.instagram.com/";
                    if (entry.thumbUrl == null || entry.thumbUrl.isEmpty()) {
                        entry.thumbUrl = imageUrl;
                    }
                    result.entries.add(entry);
                    result.imageCount++;
                    continue;
                }

                if (!entryUrl.startsWith("http")) continue;
                entry.url = entryUrl;
                if ((entry.thumbUrl == null || entry.thumbUrl.isEmpty())
                        && "YouTube".equals(result.platform)) {
                    entry.thumbUrl = youtubeThumbnail(entryUrl);
                }
                result.entries.add(entry);
                result.videoEntries++;
                totalDuration += Math.max(0, entry.duration);
            }
        }
        result.duration = (int) Math.min(Integer.MAX_VALUE, totalDuration);
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            for (PlaylistEntry entry : result.entries) {
                if (entry.thumbUrl != null && !entry.thumbUrl.isEmpty()) {
                    result.thumbnail = entry.thumbUrl;
                    break;
                }
            }
        }
        if ((result.thumbnail == null || result.thumbnail.isEmpty())
                && !result.entries.isEmpty()) {
            result.thumbnail = youtubeThumbnail(result.entries.get(0).url);
        }
    }

    private void fillVideoDetails(ScanResult result, JSONObject info, boolean keepTitle) {
        String title = info.optString("title", "Untitled");
        if (!keepTitle) {
            result.title = title;
            result.duration = info.optInt("duration", 0);
            result.uploader = info.optString("uploader", "");
        }
        if (result.uploader == null || result.uploader.isEmpty()) {
            result.uploader = info.optString("uploader", "");
        }
        if (result.thumbnail == null || result.thumbnail.isEmpty()) {
            result.thumbnail = extractThumbnail(info);
        }

        result.tracks.clear();
        result.tracks.addAll(parseAudioTracks(info));

        JSONArray formats = info.optJSONArray("formats");
        int videoCount = 0;
        int maxAudioKbps = 0;
        List<Integer> rawHeights = new ArrayList<>();
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                String vcodec = f.optString("vcodec", "");
                String acodec = f.optString("acodec", "");
                // Several HLS extractors (XVideos and similar) omit vcodec
                // entirely. A positive height is still proof of a video stream,
                // so never rely on vcodec alone: doing so made the scan report
                // "No video formats found!" even though the download worked.
                int height = f.optInt("height", 0);
                boolean vcodecVideo = !vcodec.isEmpty()
                        && !"none".equalsIgnoreCase(vcodec);
                boolean hasVideo = vcodecVideo || height > 0;
                boolean hasAudio = !acodec.isEmpty()
                        && !"none".equalsIgnoreCase(acodec);

                if (hasVideo) {
                    videoCount++;
                    if (height > 0) rawHeights.add(height);
                }
                if (hasAudio) {
                    double abr = f.optDouble("abr", 0);
                    if (abr <= 0 && !hasVideo) abr = f.optDouble("tbr", 0);
                    if (abr > 0) {
                        maxAudioKbps = Math.max(maxAudioKbps, (int) Math.round(abr));
                    }
                }
            }
        }
        for (Track t : result.tracks) {
            if (t.abr > 0) {
                maxAudioKbps = Math.max(maxAudioKbps, (int) Math.round(t.abr));
            }
        }
        // Some extractors expose a single top-level stream instead of formats.
        int topHeight = info.optInt("height", 0);
        if (topHeight > 0) {
            rawHeights.add(topHeight);
            if (videoCount == 0) videoCount = 1;
        }
        double topAbr = info.optDouble("abr", 0);
        if (topAbr > 0) {
            maxAudioKbps = Math.max(maxAudioKbps, (int) Math.round(topAbr));
        }

        result.videoFormats = videoCount;
        result.maxAudioKbps = maxAudioKbps;
        result.heights.clear();
        result.heights.addAll(QualityOptions.normalizeHeights(rawHeights));
    }

    /** Number of usable video streams in an info object. */
    private static int countVideoFormats(JSONObject info) {
        JSONArray formats = info.optJSONArray("formats");
        if (formats == null) return 0;
        int count = 0;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String vcodec = f.optString("vcodec", "");
            int height = f.optInt("height", 0);
            boolean vcodecVideo = !vcodec.isEmpty()
                    && !"none".equalsIgnoreCase(vcodec);
            // Height is authoritative when an extractor does not report a
            // codec at all (common for HLS playlists).
            if (vcodecVideo || height > 0) count++;
        }
        return count;
    }

    /**
     * A photo post has no formats and no media extension, but yt-dlp still
     * reports the photo itself through its thumbnail list.
     */
    private static boolean isImageInfo(JSONObject info) {
        if (countVideoFormats(info) > 0) return false;
        String ext = info.optString("ext", "").trim().toLowerCase(Locale.ROOT);
        if (!ext.isEmpty() && !isImageExtension(ext)) return false;
        return !pickImageUrl(info).isEmpty();
    }

    private static boolean isImageExtension(String ext) {
        return "jpg".equals(ext) || "jpeg".equals(ext) || "png".equals(ext)
                || "webp".equals(ext) || "avif".equals(ext) || "heic".equals(ext);
    }

    private static final Pattern IMAGE_SIZE_IN_STP =
            Pattern.compile("s(\\d{2,5})x(\\d{2,5})");

    /**
     * Instagram does not report thumbnail dimensions, but it encodes them in
     * the URL's {@code stp=...s480x480...} parameter. Returns 0 when unsized.
     */
    private static int imageUrlSize(String url) {
        String raw = url == null ? "" : url;
        String stp = "";
        int stpAt = raw.indexOf("stp=");
        if (stpAt >= 0) {
            int end = raw.indexOf('&', stpAt);
            stp = raw.substring(stpAt + 4, end < 0 ? raw.length() : end);
        }
        int size = 0;
        Matcher m = IMAGE_SIZE_IN_STP.matcher(stp);
        while (m.find()) {
            try {
                size = Math.max(size, Integer.parseInt(m.group(1)));
                size = Math.max(size, Integer.parseInt(m.group(2)));
            } catch (NumberFormatException ignored) { }
        }
        return size;
    }

    /** Instagram marks its full-resolution original by omitting a size suffix. */
    private static int imageScore(String url, JSONObject thumb) {
        int score = Math.max(thumb.optInt("width", 0), thumb.optInt("height", 0));
        int urlSize = imageUrlSize(url);
        score = Math.max(score, urlSize);
        if (urlSize == 0) score = Math.max(score, 100000);
        return score;
    }

    /**
     * Picks a mid-size thumbnail for list rows and the result card, so opening
     * a 12-photo carousel does not download twelve full-resolution originals
     * just to draw 108x61 dp previews.
     */
    private static String pickSmallImageUrl(JSONObject info) {
        JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) return "";
        String preferred = "";
        int preferredSize = Integer.MAX_VALUE;
        String largest = "";
        int largestSize = -1;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject t = thumbs.optJSONObject(i);
            if (t == null) continue;
            String url = t.optString("url", "");
            if (url.isEmpty()) continue;
            int size = Math.max(t.optInt("width", 0), t.optInt("height", 0));
            if (size <= 0) size = imageUrlSize(url);
            if (size <= 0) continue;
            if (size > largestSize) {
                largestSize = size;
                largest = url;
            }
            if (size >= 480 && size < preferredSize) {
                preferredSize = size;
                preferred = url;
            }
        }
        return preferred.isEmpty() ? largest : preferred;
    }

    /** Picks the largest photo URL, preferring Instagram's uncropped original. */
    private static String pickImageUrl(JSONObject info) {
        String best = "";
        int bestScore = -1;
        JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs != null) {
            for (int i = 0; i < thumbs.length(); i++) {
                JSONObject t = thumbs.optJSONObject(i);
                if (t == null) continue;
                String url = t.optString("url", "");
                if (url.isEmpty()) continue;
                int score = imageScore(url, t);
                if (score > bestScore) {
                    bestScore = score;
                    best = url;
                }
            }
        }
        String direct = info.optString("thumbnail", "");
        if (!direct.isEmpty()) {
            int score = imageScore(direct, new JSONObject());
            if (score > bestScore) best = direct;
        }
        return best;
    }

    /** Returns the thumbnail object that {@link #pickImageUrl} selects. */
    private static JSONObject bestImageInfo(JSONObject info) {
        JSONObject best = null;
        int bestScore = -1;
        JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs != null) {
            for (int i = 0; i < thumbs.length(); i++) {
                JSONObject t = thumbs.optJSONObject(i);
                if (t == null) continue;
                String url = t.optString("url", "");
                if (url.isEmpty()) continue;
                int score = imageScore(url, t);
                if (score > bestScore) {
                    bestScore = score;
                    best = t;
                }
            }
        }
        return best;
    }

    /** Photo posts are occasionally titled "Video by …" by the extractor. */
    private static String imageTitle(String raw) {
        if (raw == null) return "Photo";
        String title = raw.trim();
        if (title.startsWith("Video by ")) {
            return "Photo by " + title.substring("Video by ".length());
        }
        return title.isEmpty() ? "Photo" : title;
    }

    private static String extractThumbnail(JSONObject info) {
        String direct = info.optString("thumbnail", "");
        if (direct != null && !direct.isEmpty()) return direct;
        JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) return "";
        String best = "";
        int bestWidth = -1;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject t = thumbs.optJSONObject(i);
            if (t == null) continue;
            String u = t.optString("url", "");
            if (u.isEmpty()) continue;
            int width = t.optInt("width", 0);
            if (width >= bestWidth) {
                bestWidth = width;
                best = u;
            }
        }
        return best;
    }

    /**
     * Picks a small thumbnail for the playlist rows. 320-480 px wide images
     * look sharp at 108x61 dp without downloading the full-size artwork for
     * every row.
     */
    private static String pickPlaylistThumbnail(JSONObject entry) {
        String small = pickSmallImageUrl(entry);
        if (!small.isEmpty()) return small;
        String direct = entry.optString("thumbnail", "");
        if (direct != null && !direct.trim().isEmpty()) return direct;
        return "";
    }

    private static String youtubeThumbnail(String videoUrl) {
        if (videoUrl == null) return "";
        Matcher m = Pattern.compile("[?&]v=([A-Za-z0-9_-]{6,})").matcher(videoUrl);
        if (m.find()) {
            return "https://i.ytimg.com/vi/" + m.group(1) + "/hqdefault.jpg";
        }
        return "";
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
                for (Track t : result.tracks) {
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
        for (Track t : result.tracks) labels.add(t.toString());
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
        if (activeJob == null) statusText.setText("Ready");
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
        final boolean queueing = activeJob != null;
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

    /** Makes a playlist title safe for a folder name on every file system. */
    static String safeName(String raw) {
        if (raw == null) return "Playlist";
        String name = raw.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        name = name.replaceAll("\\s+", " ");
        if (name.length() > 60) name = name.substring(0, 60).trim();
        return name.isEmpty() ? "Playlist" : name;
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

    private Track chosenTrack() {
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
        Track t = chosenTrack();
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

    /**
     * Folder used on disk. Known platforms keep their friendly name; any other
     * site gets its own folder named after the host, so unrelated sites do not
     * pile up together in a single "Other" directory.
     */
    private String platformFolder(String url) {
        String platform = detectPlatform(url);
        if (!"Other".equals(platform)) return platform;
        try {
            String host = Uri.parse(url).getHost();
            if (host != null) {
                host = host.toLowerCase(Locale.ROOT);
                if (host.startsWith("www.")) host = host.substring(4);
                host = host.replaceAll("[^a-z0-9.]+", "_");
                if (!host.isEmpty()) return host;
            }
        } catch (Throwable ignored) {
        }
        return "Other";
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

    /** Creates the folder if needed and proves it accepts new files. */
    private static boolean isWritableDir(File dir) {
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            File probe = new File(dir, "write-probe.tmp");
            if (probe.exists() && !probe.delete()) return false;
            if (!probe.createNewFile()) return false;
            //noinspection ResultOfMethodCallIgnored
            probe.delete();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * yt-dlp's download archive must not live in shared storage: on scoped
     * storage the hidden dot-file can be unreadable, which aborted every
     * playlist item before the download even started. Keep it in app storage.
     */
    private File archiveFile(File outDir) {
        File dir = new File(getFilesDir(), "ytdlp-archives");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        String key = String.format(Locale.US, "%08x-%08x",
                outDir.getAbsolutePath().hashCode(),
                outDir.getName().hashCode());
        return new File(dir, key + ".txt");
    }

    // ------------------------------------------------------------------
    // yt-dlp option helpers
    // ------------------------------------------------------------------

    /**
     * Persistent cache directory so yt-dlp reuses downloaded YouTube JS players
     * and solved JS challenges across scans and downloads instead of re-fetching
     * them on every request.
     */
    private void applyCacheDir(YoutubeDLRequest req) {
        File dir = new File(getCacheDir(), "ytdlp-cache");
        if (isWritableDir(dir)) {
            req.addOption("--cache-dir", dir.getAbsolutePath());
        }
    }

    private void commonOptions(YoutubeDLRequest req, boolean useAria, boolean playlist) {
        applyCacheDir(req);
        req.addOption("--no-mtime");
        req.addOption("--concurrent-fragments", 8);
        req.addOption("--buffer-size", "64K");
        if (!playlist) req.addOption("--no-playlist");
        String cookieArg = preparedCookiesPath();
        if (cookieArg != null) {
            req.addOption("--cookies", cookieArg);
        }
        if (useAria) {
            req.addOption("--downloader", "libaria2c.so");
            req.addOption("--downloader-args",
                    "aria2c:-x 16 -s 16 -k 1M --min-split-size=1M"
                            + " --file-allocation=none"
                            + " --optimize-concurrent-downloads=true"
                            + " --disk-cache=32M");
        } else {
            req.addOption("--http-chunk-size", "10M");
        }
    }

    /** Splits a custom argument string, honouring single and double quotes. */
    static List<String> splitArgs(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        boolean has = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                else cur.append(c);
                has = true;
            } else if (c == '"' || c == '\'') {
                quote = c;
                has = true;
            } else if (Character.isWhitespace(c)) {
                if (has) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    has = false;
                }
            } else {
                cur.append(c);
                has = true;
            }
        }
        if (has) out.add(cur.toString());
        return out;
    }

    /** Applies the user's extra yt-dlp arguments to a request. */
    private void applyCustomArgs(YoutubeDLRequest req, String raw) {
        List<String> args = splitArgs(raw);
        if (args.isEmpty()) return;
        for (String arg : args) req.addOption(arg);
        appendLog("Custom arguments: " + String.join(" ", args));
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
        final Track chosen = matchesScan && !imageOnly ? chosenTrack() : null;
        final List<Track> selectedTracks = matchesScan && !imageOnly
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

    /**
     * Adds a download job to the FIFO queue. Starts immediately if idle,
     * otherwise keeps it queued in the Downloads tab until the active job ends.
     */
    private void enqueueJob(DownloadJob job, DownloadRecord record, boolean announceQueue) {
        addDownloadRecord(record);
        if (activeJob == null) {
            launchJob(job);
        } else {
            downloadQueue.addLast(job);
            int pos = downloadQueue.size();
            appendLog("Queued (" + detectPlatform(job.sourceUrl) + "): " + record.title
                    + " · position #" + pos);
            if (announceQueue) {
                toast("Added to queue (#" + pos + ")");
            }
            refreshBusyUi();
        }
    }

    /** Starts a single job on the dedicated sequential download executor. */
    private void launchJob(DownloadJob job) {
        DownloadRecord record = findRecord(job.recordId);
        activeDownloadId = job.recordId;
        activeJob = job;
        if (record != null) {
            record.status = DownloadRecord.STATUS_STARTING;
            record.progress = 0;
            record.itemProgress = 0;
            record.stage = null;
            record.detail = null;
            updateRecordView(record);
            DownloadNotifier.showStarting(this, record.title, record.itemLabel);
        }
        refreshBusyUi();
        progressBar.setProgress(0);
        lastProgressPercent = -1;
        lastItemPercent = -1;
        lastProgressUiAt = 0;
        lastProgressStage = null;
        statusText.setText("0%");
        pauseBtn.setText("Pause");

        if (job.imageAudioOnly) {
            appendLog("Starting audio download · 1 original sound");
        } else {
            appendLog("Starting " + job.mediaType.toLowerCase(Locale.ROOT)
                    + " download (" + detectPlatform(job.sourceUrl) + ")"
                    + (job.playlist
                    ? " · " + job.entries.size()
                    + ("Photo".equals(job.mediaType) ? " photo(s)" : " video(s)")
                    + (job.imageAudio ? " + original sound" : "") : ""));
        }
        List<String> custom = splitArgs(job.customArgs);
        if (!custom.isEmpty()) {
            appendLog("Custom arguments: " + String.join(" ", custom));
        }

        downloadExecutor.execute(() -> runJob(job));
    }

    /** Launches the next queued job if no job is currently active. */
    private void startNextQueuedJob() {
        if (activeJob != null) return;
        while (!downloadQueue.isEmpty()) {
            DownloadJob next = downloadQueue.pollFirst();
            if (next != null && !next.cancelRequested && !next.finished) {
                launchJob(next);
                return;
            }
        }
    }

    /** Runs one snapshot of the queue. Safe to call again after a pause. */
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
            File baseDir = ensureOut(job.sourceUrl, job.mediaType);
            File outDir = job.playlist
                    ? new File(baseDir, safeName(job.playlistTitle)) : baseDir;
            if (!isWritableDir(outDir)) {
                File ext = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                File altBase = ext == null ? null : new File(ext, "NELYO"
                        + File.separator + platformFolder(job.sourceUrl)
                        + File.separator + job.mediaType);
                File alt = altBase == null ? null : job.playlist
                        ? new File(altBase, safeName(job.playlistTitle)) : altBase;
                if (alt == null || !isWritableDir(alt)) {
                    throw new IOException("Could not create " + outDir.getAbsolutePath());
                }
                appendLog("Folder is read-only — saving to " + alt);
                outDir = alt;
            }
            if (job.imageAudioOnly) {
                appendLog("Audio queue: 1 original sound → " + outDir);
            } else if (job.playlist) {
                boolean photosOnly = "Photo".equals(job.mediaType);
                appendLog((photosOnly ? "Photo queue: " : "Playlist queue: ") + total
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
                    runOnUiThread(() -> updateActiveRecordItem(itemNo, total, label));
                    appendLog(job.playlist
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
                        appendLog("ITEM FAILED " + itemNo + "/" + total + ": "
                                + entry.title + " — " + msg);
                        if (!job.playlist) throw e;
                        job.itemsDone = i + 1;
                    }
                    continue;
                }

                // The optional original sound is the final queue item.
                final int itemNo = i + 1;
                final String audioTitle = job.imageAudioTitle == null
                        || job.imageAudioTitle.trim().isEmpty()
                        ? "Original sound" : job.imageAudioTitle.trim();
                final String label = job.playlist
                        ? "Item " + itemNo + "/" + total + " · " + audioTitle
                        : audioTitle;
                runOnUiThread(() -> updateActiveRecordItem(itemNo, total, label));
                appendLog(job.playlist
                        ? "Queue item " + itemNo + "/" + total + ": photo audio"
                        : "Downloading photo audio");
                try {
                    downloadPhotoAudio(job, itemNo, outDir);
                    if (job.pauseRequested || job.cancelRequested) break;
                    job.itemsDone = i + 1;
                } catch (Throwable e) {
                    if (job.pauseRequested || job.cancelRequested) break;
                    String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                    job.failedItems++;
                    job.audioFailed = true;
                    appendLog("ITEM FAILED " + itemNo + "/" + total
                            + ": photo audio — " + msg);
                    job.itemsDone = i + 1;
                }
            }
        } catch (Throwable e) {
            if (!job.pauseRequested && !job.cancelRequested) {
                failed = true;
                failure = e.getMessage() == null ? e.toString() : e.getMessage();
                appendLog("ERROR: " + failure);
            }
        } finally {
            job.running = false;
        }

        if (job.pauseRequested && !job.cancelRequested) {
            runOnUiThread(() -> markPaused(job));
            return;
        }
        if (job.cancelRequested) {
            runOnUiThread(() -> finishJob(job, DownloadRecord.STATUS_CANCELLED));
            return;
        }
        if (failed && !job.playlist) {
            final String msg = failure;
            runOnUiThread(() -> finishJob(job, DownloadRecord.STATUS_FAILED));
            if (msg != null && detectPlatform(job.sourceUrl).equals("Instagram")
                    && (cookiesPath == null || cookiesPath.isEmpty())) {
                appendLog("TIP: Instagram often needs a cookies.txt file — use 'Pick'.");
            }
            return;
        }
        if (job.failedItems > 0) {
            appendLog("Playlist finished with " + job.failedItems + " failed item(s).");
        } else {
            appendLog("All tasks finished.");
        }
        runOnUiThread(() -> finishJob(job, DownloadRecord.STATUS_COMPLETED));
    }

    private void downloadEntry(DownloadJob job, PlaylistEntry entry, int itemNo,
                               File outDir) throws Exception {
        if (entry.image) {
            downloadPhotoEntry(job, entry, itemNo, outDir);
            return;
        }
        if ("Audio".equals(job.mediaType)) {
            if (job.allTracks && job.tracks.size() > 1) {
                int trackCount = job.tracks.size();
                appendLog("Downloading " + trackCount + " separate audio files");
                for (int t = 0; t < trackCount; t++) {
                    Track track = job.tracks.get(t);
                    if (job.pauseRequested || job.cancelRequested) return;
                    String resolved = QualityOptions.resolveAudioQuality(
                            job.audioQuality, track.abr, job.maxAudioKbps);
                    YoutubeDLRequest req = buildAudioRequest(job, entry, track.fid,
                            resolved, outDir, track.lang);
                    appendLog("Audio track: " + languageLabel(track.lang)
                            + " (" + resolved + ")");
                    executeWithProgress(req, job, itemNo,
                            entry.title + " · " + languageLabel(track.lang),
                            true, 1, t, trackCount);
                }
            } else {
                Track chosen = job.chosen;
                // "bestaudio/best" falls back to a muxed stream on sites like
                // XVideos that expose no audio-only format; -x then extracts
                // the sound. A bare "bestaudio" would fail there.
                String fid = chosen == null ? "bestaudio/best" : chosen.fid;
                double abr = chosen == null ? 0 : chosen.abr;
                String resolved = QualityOptions.resolveAudioQuality(
                        job.audioQuality, abr, job.maxAudioKbps);
                appendLog("Audio quality target: " + resolved);
                executeWithProgress(buildAudioRequest(job, entry, fid, resolved, outDir,
                        chosen == null ? null : chosen.lang), job, itemNo, entry.title,
                        true, 1, 0, 1);
            }
            return;
        }

        List<String> fids = null;
        String container = job.container;
        if (job.allTracks && job.tracks.size() > 1) {
            fids = new ArrayList<>();
            for (Track track : job.tracks) fids.add(track.fid);
            container = "mkv";
            appendLog("Multi-audio: muxing " + fids.size() + " tracks into MKV");
        } else if (job.chosen != null) {
            fids = Collections.singletonList(job.chosen.fid);
            appendLog("Using audio track: " + languageLabel(job.chosen.lang));
        }

        String fmt = buildFormat(job.height, fids);
        int expectedStreams = fids != null ? 1 + fids.size() : 2;
        appendLog("Format: " + fmt + "  |  container: " + container
                + "  |  quality: " + (job.height == null ? "best" : job.height + "p"));
        executeWithProgress(buildVideoRequest(job, entry, fmt, container, outDir),
                job, itemNo, entry.title, false, expectedStreams, 0, 1);
    }

    /**
     * Downloads one full-resolution photo over HTTP. The original bytes are
     * kept, so resolution and quality match the source exactly.
     */
    private void downloadPhotoEntry(DownloadJob job, PlaylistEntry entry, int itemNo,
                                    File outDir) throws Exception {
        String imageUrl = entry.imageUrl == null ? "" : entry.imageUrl.trim();
        if (imageUrl.isEmpty()) throw new IOException("No photo URL was found");

        String extension = entry.format != null && !entry.format.isEmpty()
                ? entry.format : ImageExtractor.extensionFromUrl(imageUrl);
        if (extension.isEmpty()) extension = "jpg";
        String baseName = entry.fileName != null && !entry.fileName.trim().isEmpty()
                ? stripExtension(entry.fileName)
                : (entry.index > 0 ? String.format(Locale.US, "%03d - ", entry.index) : "")
                + safeName(entry.title);
        File target = uniqueImageFile(outDir, baseName, extension);
        File part = new File(outDir, target.getName() + ".part");
        appendLog("Photo: " + entry.title);
        HttpURLConnection conn = null;
        boolean completed = false;
        try {
            conn = openImageConnection(imageUrl, entry.referer);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("Photo server returned HTTP " + code
                        + " — the link may have expired; scan the post again");
            }
            long total = conn.getContentLengthLong();
            String contentType = conn.getContentType();
            String typed = ImageExtractor.extensionFromContentType(contentType);
            if (!typed.isEmpty() && !typed.equals(extension)) {
                // Trust the server's content type so the saved file opens
                // correctly, and keep the base name unchanged.
                String stem = stripExtension(target.getName());
                target = uniqueImageFile(outDir, stem, typed);
                part = new File(outDir, target.getName() + ".part");
            }
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[16384];
                long done = 0;
                int lastPercent = -1;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (job.cancelRequested || job.pauseRequested) {
                        throw new InterruptedException("Photo download interrupted");
                    }
                    out.write(buffer, 0, read);
                    done += read;
                    if (total > 0) {
                        int percent = (int) Math.min(100, done * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            publishProgress(percent, job, itemNo, entry.title);
                        }
                    }
                }
            }
            if (job.cancelRequested || job.pauseRequested) {
                throw new InterruptedException("Photo download interrupted");
            }
            File saved = savePhoto(part, target, imageUrl, contentType);
            completed = true;
            publishProgress(100f, job, itemNo, entry.title, null, "", true);
            appendLog("Saved photo: " + saved.getAbsolutePath()
                    + (entry.sizeBytes > 0 ? " · " + entry.sizeLabel() : ""));
        } finally {
            if (conn != null) conn.disconnect();
            if (!completed) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    /**
     * Saves the original sound attached to a photo slideshow. The signed MP3
     * URL comes from the same TikTok imagePost payload as the photos, so no
     * extra yt-dlp run or re-encode is needed.
     */
    private void downloadPhotoAudio(DownloadJob job, int itemNo, File outDir)
            throws Exception {
        String audioUrl = job.imageAudioUrl == null ? "" : job.imageAudioUrl.trim();
        if (audioUrl.isEmpty()) throw new IOException("No photo audio URL was found");
        String title = job.imageAudioTitle == null
                || job.imageAudioTitle.trim().isEmpty()
                ? "Original sound" : job.imageAudioTitle.trim();
        String extension = job.imageAudioFormat == null ? "" : job.imageAudioFormat.trim();
        if (extension.isEmpty()) extension = audioExtension("", audioUrl);
        String base = job.playlist ? safeName(title)
                : safeName((job.playlistTitle == null ? "" : job.playlistTitle + " - ")
                + title);
        File target = uniqueImageFile(outDir, base, extension);
        File part = new File(outDir, target.getName() + ".part");
        appendLog("Photo audio: " + title);
        HttpURLConnection conn = null;
        boolean completed = false;
        try {
            conn = openImageConnection(audioUrl, "https://www.tiktok.com/");
            conn.setRequestProperty("Accept", "audio/*,*/*;q=0.8");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("Audio server returned HTTP " + code
                        + " — scan the post again");
            }
            long total = conn.getContentLengthLong();
            String contentType = conn.getContentType();
            String lowerType = contentType == null ? ""
                    : contentType.toLowerCase(Locale.ROOT);
            if (lowerType.contains("text/") || lowerType.contains("html")
                    || lowerType.startsWith("image/") || lowerType.startsWith("video/")) {
                throw new IOException("The photo sound link expired — scan the post again");
            }
            String typed = audioExtension(contentType, audioUrl);
            if (!typed.isEmpty() && !typed.equals(extension)) {
                String stem = stripExtension(target.getName());
                target = uniqueImageFile(outDir, stem, typed);
                part = new File(outDir, target.getName() + ".part");
            }
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[16384];
                long done = 0;
                int lastPercent = -1;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (job.cancelRequested || job.pauseRequested) {
                        throw new InterruptedException("Photo audio interrupted");
                    }
                    out.write(buffer, 0, read);
                    done += read;
                    if (total > 0) {
                        int percent = (int) Math.min(100, done * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            publishProgress(percent, job, itemNo, title);
                        }
                    }
                }
            }
            if (job.cancelRequested || job.pauseRequested) {
                throw new InterruptedException("Photo audio interrupted");
            }
            if (!part.renameTo(target)) {
                try (FileInputStream in = new FileInputStream(part);
                     FileOutputStream out = new FileOutputStream(target)) {
                    copyStream(in, out);
                }
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
            completed = true;
            publishProgress(100f, job, itemNo, title, null, "", true);
            appendLog("Saved photo audio: " + target.getAbsolutePath());
        } finally {
            if (conn != null) conn.disconnect();
            if (!completed) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    private static String audioExtension(String contentType, String url) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("mpeg") || type.contains("mp3")) return "mp3";
        if (type.contains("mp4") || type.contains("m4a") || type.contains("aac")) {
            return "m4a";
        }
        if (type.contains("ogg") || type.contains("opus")) return "ogg";
        if (type.contains("wav")) return "wav";
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (lower.contains("audio_mpeg") || lower.contains("audio%2fmpeg")
                || lower.contains("audio/mpeg") || lower.contains(".mp3")) {
            return "mp3";
        }
        if (lower.contains("audio_mp4") || lower.contains("audio%2fmp4")
                || lower.contains("audio/mp4") || lower.contains("m4a")
                || lower.contains("aac")) {
            return "m4a";
        }
        if (lower.contains("audio_ogg") || lower.contains("audio/ogg")
                || lower.contains("opus")) {
            return "ogg";
        }
        return "mp3";
    }

    private static HttpURLConnection openImageConnection(String imageUrl, String referer)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(imageUrl).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
        conn.setRequestProperty("Referer",
                referer == null || referer.isEmpty()
                        ? "https://www.instagram.com/" : referer);
        conn.setRequestProperty("Accept",
                "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
        conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        return conn;
    }

    /**
     * Keeps the downloaded bytes untouched so the original resolution, quality
     * and metadata survive. The extension is derived from the content type and
     * the URL when the server does not send one.
     */
    private File savePhoto(File part, File target, String imageUrl, String contentType)
            throws IOException {
        String extension = ImageExtractor.extensionFromContentType(contentType);
        if (extension.isEmpty()) extension = imageExtension(imageUrl + " " + contentType);
        String stem = stripExtension(target.getName());
        File dest = target;
        String current = extensionFromFileName(target.getName());
        if (!extension.isEmpty() && !extension.equals(current)) {
            dest = uniqueImageFile(target.getParentFile(), stem, extension);
        }
        if (!part.renameTo(dest)) {
            try (FileInputStream in = new FileInputStream(part);
                 FileOutputStream out = new FileOutputStream(dest)) {
                copyStream(in, out);
            }
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
        appendLog("Saved photo without conversion (" + extensionFromFileName(dest.getName()) + ")");
        return dest;
    }

    private static String extensionFromFileName(String name) {
        if (name == null) return "jpg";
        int dot = name.lastIndexOf('.');
        return dot >= 0 && dot < name.length() - 1
                ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "jpg";
    }

    private static String stripExtension(String name) {
        if (name == null) return "";
        String base = name.trim();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            String ext = base.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.matches("[a-z0-9]{2,5}")) base = base.substring(0, dot);
        }
        return base;
    }

    private static File uniqueImageFile(File dir, String base, String extension) {
        String cleanBase = base == null || base.trim().isEmpty() ? "Photo" : base;
        String ext = extension == null || extension.isEmpty() ? "jpg" : extension;
        File file = new File(dir, cleanBase + "." + ext);
        int suffix = 2;
        while (file.exists()) {
            file = new File(dir, cleanBase + " (" + suffix++ + ")." + ext);
        }
        return file;
    }

    private static String imageExtension(String raw) {
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (lower.contains("image/png") || lower.contains(".png")) return "png";
        if (lower.contains("image/webp") || lower.contains(".webp")) return "webp";
        if (lower.contains("image/avif") || lower.contains(".avif")) return "avif";
        if (lower.contains("image/heic") || lower.contains(".heic")) return "heic";
        if (lower.contains("image/gif") || lower.contains(".gif")) return "gif";
        if (lower.contains("image/bmp") || lower.contains(".bmp")) return "bmp";
        return "jpg";
    }

    private String outputPattern(DownloadJob job, PlaylistEntry entry, String lang) {
        String base = job.playlist
                ? String.format(Locale.US, "%03d - ", Math.max(1, entry.index)) + "%(title).80s"
                : "%(title).80s";
        if (lang != null && !lang.isEmpty()) {
            String safe = lang.replaceAll("[^\\p{L}\\p{N}_-]", "_");
            base += " [" + safe + "]";
        }
        return base + ".%(ext)s";
    }

    /**
     * Fast internal temp directory isolated per job so concurrent/queued jobs
     * from different platforms never collide on intermediate files or partials.
     */
    private File ytdlpTempDir(String recordId) {
        String key = (recordId == null || recordId.isEmpty()) ? "default" : recordId;
        File dir = new File(new File(getCacheDir(), "ytdlp-tmp"), key);
        return isWritableDir(dir) ? dir : null;
    }

    /** Deletes a finished or cancelled job's temp directory in the background. */
    private void cleanupJobTempDir(String recordId) {
        if (recordId == null || recordId.isEmpty()) return;
        final File dir = new File(new File(getCacheDir(), "ytdlp-tmp"), recordId);
        executor.execute(() -> deleteRecursively(dir));
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursively(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /**
     * Configures {@code -P home:}, {@code -P temp:}, and relative {@code -o}
     * so yt-dlp downloads, merges, and post-processes on native internal storage
     * before moving the final output file to {@code outDir}.
     * Note: yt-dlp ignores {@code -P} when {@code -o} is an absolute path, so
     * {@code outputName} must be passed as a relative filename template.
     */
    private void configureOutputPaths(YoutubeDLRequest req, File outDir,
                                      String outputName, String recordId) {
        File tempDir = ytdlpTempDir(recordId);
        if (tempDir != null && !tempDir.equals(outDir)) {
            req.addOption("-P", "home:" + outDir.getAbsolutePath());
            req.addOption("-P", "temp:" + tempDir.getAbsolutePath());
            req.addOption("-o", outputName);
        } else {
            req.addOption("-o", new File(outDir, outputName).getAbsolutePath());
        }
    }

    private YoutubeDLRequest buildVideoRequest(DownloadJob job, PlaylistEntry entry,
                                               String fmt, String container,
                                               File outDir) {
        YoutubeDLRequest req = new YoutubeDLRequest(entry.url);
        commonOptions(req, job.useAria, false);
        if (entry.playlistItem > 0) {
            req.addOption("--playlist-items", String.valueOf(entry.playlistItem));
        }
        req.addOption("--progress");
        req.addOption("--newline");
        req.addOption("--merge-output-format", container);
        String formatSort = QualityOptions.formatSortForContainer(container);
        if (formatSort != null) {
            req.addOption("-S", formatSort);
        }
        req.addOption("--postprocessor-args",
                "Merger+ffmpeg_o:-threads 0 -max_muxing_queue_size 4096");
        req.addOption("--write-info-json");
        req.addOption("-f", fmt);
        if (job.embedMeta) req.addOption("--embed-metadata");
        if (job.embedThumb) req.addOption("--embed-thumbnail");
        if (job.subs != null) {
            req.addOption("--write-subs");
            req.addOption("--write-auto-subs");
            req.addOption("--sub-langs", job.subs);
            req.addOption("--convert-subs", "srt");
            if (job.embedSubs) req.addOption("--embed-subs");
        }
        configureOutputPaths(req, outDir, outputPattern(job, entry, null), job.recordId);
        if (job.playlist) {
            req.addOption("--download-archive",
                    archiveFile(outDir).getAbsolutePath());
        }
        applyCustomArgs(req, job.customArgs);
        return req;
    }

    private YoutubeDLRequest buildAudioRequest(DownloadJob job, PlaylistEntry entry,
                                               String fid, String quality,
                                               File outDir, String lang) {
        YoutubeDLRequest req = new YoutubeDLRequest(entry.url);
        commonOptions(req, job.useAria, false);
        if (entry.playlistItem > 0) {
            req.addOption("--playlist-items", String.valueOf(entry.playlistItem));
        }
        req.addOption("--progress");
        req.addOption("--newline");
        req.addOption("-f", fid);
        req.addOption("-x");
        req.addOption("--audio-format", "mp3");
        req.addOption("--audio-quality", quality);
        req.addOption("--write-info-json");
        if (job.embedMeta) req.addOption("--embed-metadata");
        if (job.embedThumb) req.addOption("--embed-thumbnail");
        configureOutputPaths(req, outDir, outputPattern(job, entry, lang), job.recordId);
        if (job.playlist) {
            req.addOption("--download-archive",
                    archiveFile(outDir).getAbsolutePath());
        }
        applyCustomArgs(req, job.customArgs);
        return req;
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
        final DownloadProgressTracker tracker =
                new DownloadProgressTracker(audioOnly, expectedStreams);

        Function3<Float, Long, String, Unit> callback = (progress, eta, line) -> {
            if (job.pauseRequested || job.cancelRequested) return Unit.INSTANCE;
            final String l = line == null ? "" : line;
            final float reported = progress == null ? -1f : progress;
            DownloadProgressTracker.Update u = tracker.onLine(l, reported);
            if (u.shouldLog) {
                String trimmed = l.trim();
                if (!trimmed.isEmpty()) appendLog(trimmed);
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
                    appendLog("yt-dlp exited with code " + resp.getExitCode());
                }
                String err = resp.getErr();
                if (err != null && !err.trim().isEmpty()) {
                    appendLog(err);
                }
                if (resp.getExitCode() == 0) {
                    float donePercent = safeSubCount <= 1
                            ? 100f
                            : (float) (((safeSubIndex + 1.0) * 100.0) / safeSubCount);
                    publishProgress(donePercent, job, itemNo, itemLabel, null, "", true);
                    appendLog("Item completed.");
                }
            }
        } finally {
            if (myProcessId.equals(processId)) processId = null;
        }
    }

    /** Convenience overload for photo / photo-audio HTTP downloads. */
    private void publishProgress(float raw, DownloadJob job, int itemNo,
                                 String itemLabel) {
        publishProgress(raw, job, itemNo, itemLabel, null, "", raw >= 100f);
    }

    /**
     * Overall percentage across the whole playlist, plus the current item's
     * percentage, stage, and live speed/ETA detail. Pushed to the UI at most
     * five times per second unless urgent (stage change or 100%).
     */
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
        if (isFinishing() || isDestroyed()) return;
        uiHandler.post(() -> {
            if (activeJob != job || job.pauseRequested || job.cancelRequested || job.finished) {
                return;
            }
            progressBar.setProgress(shownOverall);
            statusText.setText(shownStage != null ? shownStage : (shownOverall + "%"));
            updateActiveRecordProgress(shownOverall, shownItem, itemNo, total,
                    itemLabel, shownStage, shownDetail);
        });
    }

    private void pauseResumeDownload() {
        DownloadJob job = activeJob;
        if (job == null) {
            toast("No active download");
            return;
        }
        if (job.paused) {
            resumeJob(job);
        } else if (job.pauseRequested) {
            toast("Pausing…");
        } else {
            pauseJob(job);
        }
    }

    private void pauseJob(DownloadJob job) {
        job.pauseRequested = true;
        pauseBtn.setEnabled(false);
        cancelBtn.setEnabled(true);
        statusText.setText("Pausing…");
        updateActiveRecordStatus(DownloadRecord.STATUS_PAUSING);
        appendLog("Pause requested — partial files are kept for resume.");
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
        statusText.setText("Resuming…");
        pauseBtn.setText("Pause");
        pauseBtn.setEnabled(true);
        cancelBtn.setEnabled(true);
        updateActiveRecordStatus(DownloadRecord.STATUS_STARTING);
        DownloadRecord activeRecord = findRecord(job.recordId);
        if (activeRecord != null) {
            if (activeRecord.progress > 0) {
                DownloadNotifier.showProgress(this, activeRecord.title, activeRecord.progress,
                        Math.max(1, activeRecord.itemIndex), Math.max(1, activeRecord.itemCount),
                        activeRecord.itemLabel);
            } else {
                DownloadNotifier.showStarting(this, activeRecord.title, "Resuming download…");
            }
        }
        appendLog("Resuming playlist queue at item " + (job.itemsDone + 1) + ".");
        downloadExecutor.execute(() -> runJob(job));
    }

    private void markPaused(DownloadJob job) {
        if (job.cancelRequested || job.finished) return;
        job.paused = true;
        job.running = false;
        if (activeJob != job) return;
        statusText.setText("Paused");
        pauseBtn.setText("Resume");
        pauseBtn.setEnabled(true);
        cancelBtn.setEnabled(true);
        updateActiveRecordStatus(DownloadRecord.STATUS_PAUSED);
        DownloadRecord pausedRecord = findRecord(job.recordId);
        if (pausedRecord != null) {
            DownloadNotifier.showPaused(this, pausedRecord.title, pausedRecord.progress,
                    pausedRecord.itemIndex, pausedRecord.itemCount);
        }
        appendLog("Download paused. Tap Resume to continue from the partial file.");
        DownloadStore.save(this, downloadRecords);
    }

    private void cancelDownload() {
        DownloadJob job = activeJob;
        if (job == null) return;
        job.cancelRequested = true;
        job.pauseRequested = false;
        appendLog("Cancel requested");
        String id = processId;
        if (id != null) YoutubeDL.getInstance().destroyProcessById(id);
        finishJob(job, DownloadRecord.STATUS_CANCELLED);
    }

    /** Cancels a queued job before it starts without interrupting the active download. */
    private void cancelRecord(DownloadRecord record) {
        if (record == null) return;
        if (record.id.equals(activeDownloadId)) {
            cancelDownload();
            return;
        }
        if (DownloadRecord.STATUS_QUEUED.equals(record.status)) {
            java.util.Iterator<DownloadJob> it = downloadQueue.iterator();
            while (it.hasNext()) {
                DownloadJob q = it.next();
                if (record.id.equals(q.recordId)) {
                    q.cancelRequested = true;
                    q.finished = true;
                    it.remove();
                    break;
                }
            }
            record.status = DownloadRecord.STATUS_CANCELLED;
            record.stage = null;
            record.detail = null;
            record.itemLabel = "Cancelled";
            updateRecordView(record);
            DownloadStore.save(this, downloadRecords);
            appendLog("Removed from queue: " + record.title);
            refreshBusyUi();
        }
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

    private static final String YTDLP_LATEST_URL =
            "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp";

    private static class UpdateOutcome {
        final String message;
        UpdateOutcome(String message) { this.message = message; }
    }

    private void updateYtdlp() {
        if (scanning || updating || activeJob != null || !downloadQueue.isEmpty()) {
            toast("Wait for downloads and scans to finish before updating yt-dlp");
            return;
        }
        updating = true;
        refreshBusyUi();
        statusText.setText("Updating yt-dlp...");
        appendLog("Checking for a newer yt-dlp release...");
        executor.execute(() -> {
            try {
                final UpdateOutcome outcome = updateYtdlpBinary();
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

    private static HttpURLConnection openHttp(String urlString) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(false);
        // GitHub blocks requests without a User-Agent — the library updater forgot
        // this, which caused "failed to update youtube-dl".
        conn.setRequestProperty("User-Agent", "NELYO/1.26.12(2) (Android)");
        conn.setRequestProperty("Accept", "application/octet-stream,application/json");
        return conn;
    }

    /** Follow GitHub's redirect chain manually and capture the release tag. */
    private static HttpURLConnection followRedirects(HttpURLConnection conn,
                                                     String[] tagOut) throws IOException {
        for (int i = 0; i < 6; i++) {
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = conn.getHeaderField("Location");
                if (location == null) {
                    throw new IOException("Redirect without a location (HTTP " + code + ")");
                }
                if (tagOut[0] == null) {
                    Matcher m = Pattern.compile("/releases/download/([^/]+)/")
                            .matcher(location);
                    if (m.find()) tagOut[0] = m.group(1);
                }
                conn.disconnect();
                conn = openHttp(location);
                continue;
            }
            if (code != 200) {
                throw new IOException("HTTP " + code + " while contacting GitHub");
            }
            return conn;
        }
        throw new IOException("Too many redirects while contacting GitHub");
    }

    private static String readLatestTagFromApi() {
        HttpURLConnection conn = null;
        try {
            conn = followRedirects(openHttp(
                    "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"),
                    new String[1]);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                copyStream(in, bos);
            }
            JSONObject json = new JSONObject(bos.toString("UTF-8"));
            return json.optString("tag_name", null);
        } catch (Exception e) {
            Log.w(TAG, "could not read release tag from API", e);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void copyStream(InputStream in, FileOutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static void copyStream(InputStream in, ByteArrayOutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private UpdateOutcome updateYtdlpBinary() throws Exception {
        Context app = getApplicationContext();
        String[] tagOut = new String[1];
        HttpURLConnection conn = followRedirects(openHttp(YTDLP_LATEST_URL), tagOut);
        String tag = tagOut[0];
        if (tag == null) tag = readLatestTagFromApi();

        String oldTag = YoutubeDL.getInstance().version(app);
        if (tag != null && tag.equals(oldTag)) {
            conn.disconnect();
            return new UpdateOutcome("Already up to date (" + tag + ")");
        }

        File downloaded = File.createTempFile("ytdlp-new-", null, app.getCacheDir());
        File backup = File.createTempFile("ytdlp-old-", null, app.getCacheDir());
        try {
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(downloaded)) {
                copyStream(in, out);
            }
            if (downloaded.length() < 500000) {
                throw new IOException("Downloaded file looks invalid ("
                        + downloaded.length() + " bytes)");
            }

            File baseDir = new File(app.getNoBackupFilesDir(), YoutubeDL.baseName);
            File ytdlpDir = new File(baseDir, YoutubeDL.ytdlpDirName);
            File binary = new File(ytdlpDir, YoutubeDL.ytdlpBin);
            boolean hadOld = binary.exists() && binary.length() > 0;
            if (hadOld) {
                try (InputStream in = new FileInputStream(binary);
                     FileOutputStream out = new FileOutputStream(backup)) {
                    copyStream(in, out);
                }
            }

            try {
                if (!ytdlpDir.exists()) ytdlpDir.mkdirs();
                try (InputStream in = new FileInputStream(downloaded);
                     FileOutputStream out = new FileOutputStream(binary)) {
                    copyStream(in, out);
                }
                if (!binary.setExecutable(true, false)) {
                    Log.w(TAG, "could not set executable bit on yt-dlp binary");
                }
                String finalTag = tag == null ? "unknown" : tag;
                SharedPrefsHelper.update(app, "dlpVersion", finalTag);
                SharedPrefsHelper.update(app, "dlpVersionName", "yt-dlp " + finalTag);
                return new UpdateOutcome("Updated to " + finalTag);
            } catch (Exception e) {
                if (hadOld) {
                    try (InputStream in = new FileInputStream(backup);
                         FileOutputStream out = new FileOutputStream(binary)) {
                        copyStream(in, out);
                    }
                    binary.setExecutable(true, false);
                } else if (binary.exists()) {
                    binary.delete();
                }
                throw e;
            }
        } finally {
            conn.disconnect();
            downloaded.delete();
            backup.delete();
        }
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
    private synchronized String preparedCookiesPath() {
        // A cookie profile chosen in Settings always wins over a stale path.
        File profile = CookieStore.activeFile(this);
        if (profile != null && profile.isFile()) {
            cookiesPath = profile.getAbsolutePath();
            return cookiesPath;
        }
        String path = cookiesPath == null ? "" : cookiesPath.trim();
        if (path.isEmpty()) return null;
        File file = new File(path);
        if (!file.isFile()) return null;

        long stamp = file.length() * 31L + file.lastModified();
        if (path.equals(lastNormalizedCookies) && stamp == lastNormalizedCookiesStamp) {
            return path;
        }
        try {
            int[] stats = normalizeCookiesFile(file);
            lastNormalizedCookies = path;
            lastNormalizedCookiesStamp = stamp;
            if (stats[2] > 0) {
                appendLog("Cookies: skipped " + stats[2] + " malformed line(s)");
            }
            if (stats[1] > 0) {
                appendLog("Cookies: fixed " + stats[1] + " domain flag(s)");
            }
            if (stats[0] == 0) {
                appendLog("WARNING: no usable cookies in " + file.getName()
                        + " — export a fresh Netscape cookies.txt");
            }
        } catch (Exception e) {
            appendLog("Cookies: could not normalize file (" + e.getMessage() + ")");
        }
        return path;
    }

    /**
     * Rewrites a Netscape cookies file into a form CPython accepts.
     *
     * @return {cookies kept, lines fixed, lines skipped}
     */
    private static int[] normalizeCookiesFile(File file) throws IOException {
        CookieStore.NormalizeResult result =
                CookieStore.normalize(CookieStore.readText(file));
        if (result.cookies == 0) {
            return new int[]{0, result.fixed, result.skipped};
        }
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8))) {
            writer.write(result.content);
        }
        return new int[]{result.cookies, result.fixed, result.skipped};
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
        DownloadJob job = activeJob;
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
        for (DownloadRecord record : loaded) {
            if (record.unfinished()) {
                // The process that owned the job is gone; a paused job cannot be
                // resumed because its queue snapshot was not persisted.
                record.status = DownloadRecord.STATUS_FAILED;
                if (record.itemCount > 1) {
                    record.itemLabel = "Interrupted by app restart";
                }
                changed = true;
            }
            downloadRecords.add(record);
        }
        if (changed) DownloadStore.save(this, downloadRecords);
        renderDownloads();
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
            if (record.id.equals(activeDownloadId)) pauseResumeDownload();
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
        DownloadRecord record = findRecord(activeDownloadId);
        if (record == null) return;
        record.itemIndex = itemNo;
        record.itemCount = total;
        record.itemsDone = Math.max(0, itemNo - 1);
        record.itemProgress = 0;
        record.itemLabel = label;
        record.stage = null;
        record.detail = null;
        record.status = DownloadRecord.STATUS_DOWNLOADING;
        updateRecordView(record);
        DownloadNotifier.showProgress(this, record.title, record.progress, itemNo, total, label);
    }

    private void updateActiveRecordStatus(String status) {
        DownloadRecord record = findRecord(activeDownloadId);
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
        DownloadRecord record = findRecord(activeDownloadId);
        if (record == null) return;
        if (DownloadRecord.STATUS_PAUSING.equals(record.status)
                || DownloadRecord.STATUS_PAUSED.equals(record.status)) {
            return;
        }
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

    /** Finalizes the active record exactly once and starts the next queued job. */
    private void finishJob(DownloadJob job, String status) {
        if (job == null || job.finished) return;
        job.finished = true;
        cleanupJobTempDir(job.recordId);
        DownloadRecord record = findRecord(job.recordId);
        if (record != null) {
            record.status = status;
            record.stage = null;
            record.detail = null;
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
        }
        if (activeJob == job) {
            activeJob = null;
            activeDownloadId = null;
        }
        // The retry button is only shown while no other job is active, so the
        // row must be re-bound after clearing activeJob.
        if (record != null) updateRecordView(record);
        DownloadStore.save(this, downloadRecords);

        boolean hasMoreQueued = !downloadQueue.isEmpty();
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
        refreshBusyUi();
        startNextQueuedJob();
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
        if (activeDownloadId != null || !downloadQueue.isEmpty()) {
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
        busy = scanning || updating || activeJob != null;
        runOnUiThread(() -> {
            final boolean canScan = ready && !scanning && !updating;
            final boolean hasJob = activeJob != null;
            final boolean canUpdate = ready && !scanning && !updating
                    && !hasJob && downloadQueue.isEmpty();
            scanBtn.setEnabled(canScan);
            updateBtn.setEnabled(canUpdate);
            updateDownloadActionLabel();
            cancelBtn.setEnabled(hasJob);
            pauseBtn.setEnabled(hasJob);
            pauseBtn.setText(activeJob != null && activeJob.paused ? "Resume" : "Pause");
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
