// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.activities;
import com.nenostudio.nelyo.extractors.ImageExtractor;
import com.nenostudio.nelyo.playlists.PlaylistSession;
import com.nenostudio.nelyo.models.PlaylistEntry;
import com.nenostudio.nelyo.App;
import com.nenostudio.nelyo.R;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen playlist and gallery picker. Video playlists keep the familiar
 * row layout; photo-only posts switch to a responsive thumbnail grid with the
 * same selection state, counters and download hand-off.
 */
public class PlaylistActivity extends AppCompatActivity {

    private List<PlaylistEntry> entries;
    private boolean[] checked;
    private boolean gridMode;
    private ListView list;
    private GridView grid;
    private TextView countText, downloadAction, downloadAll, header, selectAllLabel;
    private ImageView selectAllCheck;
    private EntryAdapter adapter;
    private ImageAdapter imageAdapter;

    private String cookiesPath = "";

    private final ExecutorService thumbs = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> thumbCache = new LruCache<>(16 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private final Set<String> loadingThumbs = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> loadingProbes = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> loadingPreviews = Collections.synchronizedSet(new HashSet<>());
    private final LruCache<String, Bitmap> previewCache = new LruCache<>(32 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private android.app.Dialog previewDialog;
    private HorizontalScrollView previewStripScroll;
    private LinearLayout previewStrip;
    private GestureDetector previewGesture;
    private int previewIndex = -1;
    private int previewToken;
    private int previewStripShown = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        App.applyTheme(this);
        super.onCreate(savedInstanceState);
        App.applyDynamicColor(this);
        entries = PlaylistSession.entries();
        if (entries == null || entries.isEmpty()) {
            Toast.makeText(this, "Scan a playlist or photo post first", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        cookiesPath = PlaylistSession.cookiesPath();

        setContentView(R.layout.activity_playlist);

        list = findViewById(R.id.playlistList);
        grid = findViewById(R.id.playlistGrid);
        countText = findViewById(R.id.playlistSelectedCount);
        downloadAction = findViewById(R.id.playlistDownloadAction);
        downloadAll = findViewById(R.id.playlistDownloadAll);
        header = findViewById(R.id.playlistHeader);
        selectAllCheck = findViewById(R.id.playlistSelectAllCheck);
        selectAllLabel = findViewById(R.id.playlistSelectAllLabel);

        checked = new boolean[entries.size()];
        for (int i = 0; i < entries.size(); i++) checked[i] = entries.get(i).selected;

        int photos = 0;
        int videos = 0;
        for (PlaylistEntry entry : entries) {
            if (entry.image) photos++;
            else videos++;
        }
        gridMode = photos > 0 && videos == 0;

        String playlistTitle = PlaylistSession.title();
        String niceTitle = playlistTitle == null || playlistTitle.trim().isEmpty()
                ? "Playlist" : playlistTitle.trim();
        if (gridMode) {
            header.setText("Select photos to download from \"" + niceTitle
                    + "\". Tap a photo to preview it.");
        } else if (photos > 0) {
            header.setText("Select items to download from \"" + niceTitle
                    + "\". Long-press a thumbnail for a preview.");
        } else {
            header.setText("Select videos to download from \"" + niceTitle + "\"");
        }

        adapter = new EntryAdapter();
        imageAdapter = new ImageAdapter();
        if (gridMode) {
            configureGrid();
            list.setVisibility(View.GONE);
            grid.setVisibility(View.VISIBLE);
            grid.setAdapter(imageAdapter);
            grid.setOnItemClickListener((parent, view, position, id) -> openPreview(position));
        } else {
            list.setVisibility(View.VISIBLE);
            grid.setVisibility(View.GONE);
            list.setAdapter(adapter);
            list.setOnItemClickListener((parent, view, position, id) -> toggle(position));
            list.setOnItemLongClickListener((parent, view, position, id) -> {
                if (entries.get(position).image) {
                    openPreview(position);
                    return true;
                }
                return false;
            });
        }

        findViewById(R.id.playlistClose).setOnClickListener(v -> finish());
        downloadAction.setOnClickListener(v -> applyAndDownload(false));
        downloadAll.setOnClickListener(v -> applyAndDownload(true));
        findViewById(R.id.playlistSelectAllBar).setOnClickListener(v -> toggleAll());

        refreshToolbar();
    }

    private void configureGrid() {
        int widthDp = getResources().getConfiguration().screenWidthDp;
        int columns = Math.max(2, Math.min(5, widthDp / 180));
        grid.setNumColumns(columns);
        grid.setColumnWidth(Math.max(120,
                (widthDp - 24 - (columns - 1) * 8) / Math.max(1, columns)));
    }

    @Override
    protected void onDestroy() {
        if (previewDialog != null) {
            previewDialog.dismiss();
            previewDialog = null;
        }
        thumbs.shutdownNow();
        super.onDestroy();
    }

    private void toggle(int position) {
        checked[position] = !checked[position];
        refreshAdapters();
        refreshToolbar();
    }

    private void setChecked(int position, boolean value) {
        if (position < 0 || position >= checked.length) return;
        checked[position] = value;
        refreshAdapters();
        refreshToolbar();
    }

    private void toggleAll() {
        boolean all = allSelected();
        for (int i = 0; i < checked.length; i++) checked[i] = !all;
        refreshAdapters();
        refreshToolbar();
    }

    private boolean allSelected() {
        for (boolean b : checked) if (!b) return false;
        return true;
    }

    private int selectedCount() {
        int n = 0;
        for (boolean b : checked) if (b) n++;
        return n;
    }

    private void refreshAdapters() {
        if (adapter != null) adapter.notifyDataSetChanged();
        if (imageAdapter != null) imageAdapter.notifyDataSetChanged();
    }

    private void refreshToolbar() {
        int selected = selectedCount();
        int total = entries.size();
        countText.setText(selected + " of " + total + " selected");
        boolean enabled = selected > 0;
        downloadAction.setText("Download selected (" + selected + ")");
        downloadAction.setEnabled(enabled);
        downloadAction.setAlpha(enabled ? 1f : 0.4f);
        boolean all = total > 0 && selected == total;
        selectAllCheck.setImageResource(all
                ? R.drawable.bg_playlist_check_on : R.drawable.bg_playlist_check_off);
        selectAllLabel.setText(all ? "Deselect all" : "Select all");
        downloadAll.setText("Download all (" + total + ")");
        downloadAll.setEnabled(total > 0);
        downloadAll.setAlpha(total > 0 ? 1f : 0.4f);
    }

    private void applyAndDownload(boolean all) {
        if (all) {
            for (int i = 0; i < checked.length; i++) checked[i] = true;
        }
        int selected = selectedCount();
        if (selected == 0) {
            Toast.makeText(this, "Select at least one item", Toast.LENGTH_SHORT).show();
            return;
        }
        for (int i = 0; i < entries.size(); i++) entries.get(i).selected = checked[i];
        Intent data = new Intent();
        data.putExtra(PlaylistSession.EXTRA_DOWNLOAD, true);
        setResult(RESULT_OK, data);
        finish();
    }

    // ------------------------------------------------------------------
    // Full-screen preview
    // ------------------------------------------------------------------

    private void openPreview(int position) {
        if (position < 0 || position >= entries.size()) return;
        PlaylistEntry entry = entries.get(position);
        if (!entry.image) {
            Toast.makeText(this, "Only photos have a preview", Toast.LENGTH_SHORT).show();
            return;
        }
        if (previewDialog == null) {
            previewDialog = new android.app.Dialog(this);
            previewDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            previewDialog.setContentView(R.layout.dialog_image_preview);
            Window window = previewDialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT);
                window.setGravity(Gravity.CENTER);
            }
            previewDialog.setOnDismissListener(d -> {
                previewToken++;
                previewDialog = null;
                previewIndex = -1;
                previewStrip = null;
                previewStripScroll = null;
                previewStripShown = -1;
            });
            buildPreviewStrip();
            previewGesture = new GestureDetector(this,
                    new GestureDetector.SimpleOnGestureListener() {
                        @Override
                        public boolean onDown(MotionEvent e) {
                            return true;
                        }

                        @Override
                        public boolean onFling(MotionEvent e1, MotionEvent e2,
                                               float velocityX, float velocityY) {
                            if (e1 == null || e2 == null) return false;
                            float dx = e2.getX() - e1.getX();
                            float dy = e2.getY() - e1.getY();
                            if (Math.abs(dx) < dp(64)
                                    || Math.abs(dx) < Math.abs(dy) * 1.3f) {
                                return false;
                            }
                            showPreview(neighborImage(previewIndex, dx < 0 ? 1 : -1));
                            return true;
                        }
                    });
            ImageView previewImage = previewDialog.findViewById(R.id.previewImage);
            previewImage.setOnTouchListener((v, event) ->
                    previewGesture.onTouchEvent(event));
            previewDialog.findViewById(R.id.previewClose)
                    .setOnClickListener(v -> previewDialog.dismiss());
            previewDialog.findViewById(R.id.previewPrev)
                    .setOnClickListener(v -> showPreview(neighborImage(previewIndex, -1)));
            previewDialog.findViewById(R.id.previewNext)
                    .setOnClickListener(v -> showPreview(neighborImage(previewIndex, 1)));
            previewDialog.findViewById(R.id.previewToggle)
                    .setOnClickListener(v -> {
                        if (previewIndex >= 0 && previewIndex < checked.length) {
                            setChecked(previewIndex, !checked[previewIndex]);
                            refreshPreviewChrome();
                        }
                    });
        }
        showPreview(position);
        if (!previewDialog.isShowing()) previewDialog.show();
        // Strip cells have no width until the dialog is laid out; refresh once
        // more so their thumbnails decode at the real display size.
        previewDialog.getWindow().getDecorView().post(this::refreshPreviewChrome);
    }

    /** Builds the horizontal filmstrip that makes the viewer behave like a playlist. */
    private void buildPreviewStrip() {
        if (previewDialog == null) return;
        previewStripScroll = previewDialog.findViewById(R.id.previewStripScroll);
        previewStrip = previewDialog.findViewById(R.id.previewStrip);
        if (previewStrip == null) return;
        previewStrip.removeAllViews();

        LayoutInflater inflater = LayoutInflater.from(this);
        int number = 0;
        for (int i = 0; i < entries.size(); i++) {
            final PlaylistEntry entry = entries.get(i);
            if (!entry.image) continue;
            number++;
            View item = inflater.inflate(R.layout.item_preview_strip, previewStrip, false);
            item.setTag(i);
            TextView numberView = item.findViewById(R.id.previewStripNumber);
            numberView.setText(String.valueOf(number));
            ImageView thumb = item.findViewById(R.id.previewStripThumb);
            ImageView check = item.findViewById(R.id.previewStripCheck);
            check.setTag(i);
            check.setContentDescription("Select photo " + number);
            check.setOnClickListener(v -> {
                Object tag = v.getTag();
                if (tag instanceof Integer) {
                    int pos = (Integer) tag;
                    setChecked(pos, !checked[pos]);
                    refreshPreviewChrome();
                }
            });
            item.setOnClickListener(v -> {
                Object tag = v.getTag();
                if (tag instanceof Integer) showPreview((Integer) tag);
            });
            item.setOnLongClickListener(v -> {
                Object tag = v.getTag();
                if (tag instanceof Integer) {
                    int pos = (Integer) tag;
                    setChecked(pos, !checked[pos]);
                    refreshPreviewChrome();
                }
                return true;
            });
            String thumbUrl = entry.thumbUrl == null || entry.thumbUrl.isEmpty()
                    ? entry.imageUrl : entry.thumbUrl;
            thumb.setTag(thumbUrl);
            Bitmap cached = thumbUrl == null || thumbUrl.isEmpty()
                    ? null : thumbCache.get(thumbUrl);
            if (cached == null && entry.imageUrl != null) {
                cached = thumbCache.get(entry.imageUrl);
            }
            if (cached == null && entry.imageUrl != null) {
                cached = previewCache.get(entry.imageUrl);
            }
            if (cached != null) thumb.setImageBitmap(cached);
            previewStrip.addView(item);
        }
    }

    /**
     * Fills strip cells from memory only. Opening the viewer must not start a
     * burst of extra CDN downloads that compete with the full-size photo.
     */
    private void ensureStripThumb(View item, int position) {
        PlaylistEntry entry = entries.get(position);
        ImageView thumb = item.findViewById(R.id.previewStripThumb);
        String url = entry.thumbUrl == null || entry.thumbUrl.isEmpty()
                ? entry.imageUrl : entry.thumbUrl;
        if (url == null || url.isEmpty()) return;
        // Wait for the dialog's first layout pass.
        if (thumb.getWidth() <= 0) return;
        String tagged = String.valueOf(thumb.getTag());
        Bitmap cached = thumbCache.get(url);
        if (cached == null && entry.imageUrl != null) {
            cached = thumbCache.get(entry.imageUrl);
        }
        if (cached == null && entry.imageUrl != null) {
            cached = previewCache.get(entry.imageUrl);
        }
        if (cached != null) {
            thumb.setImageBitmap(cached);
            thumb.setTag(url);
            return;
        }
        if (!url.equals(tagged)) {
            thumb.setTag(url);
            thumb.setImageDrawable(null);
        }
    }

    private void scrollStripTo(int position) {
        if (previewStrip == null || previewStripScroll == null) return;
        if (position == previewStripShown) return;
        View target = null;
        for (int i = 0; i < previewStrip.getChildCount(); i++) {
            View child = previewStrip.getChildAt(i);
            if (child.getTag() instanceof Integer
                    && (Integer) child.getTag() == position) {
                target = child;
                break;
            }
        }
        if (target == null) return;
        final View child = target;
        previewStripShown = position;
        previewStripScroll.post(() -> {
            if (previewStripScroll == null) return;
            int x = child.getLeft()
                    - (previewStripScroll.getWidth() - child.getWidth()) / 2;
            previewStripScroll.smoothScrollTo(Math.max(0, x), 0);
        });
    }

    /** Warm the previous/next photo so swipe navigation feels instant. */
    private void prefetchNeighbors(int position) {
        prefetchPreview(neighborImage(position, -1));
        prefetchPreview(neighborImage(position, 1));
    }

    private void prefetchPreview(int position) {
        if (position < 0 || position >= entries.size()) return;
        PlaylistEntry entry = entries.get(position);
        if (!entry.image) return;
        final String url = entry.imageUrl == null || entry.imageUrl.isEmpty()
                ? entry.thumbUrl : entry.imageUrl;
        if (url == null || url.isEmpty() || previewCache.get(url) != null) return;
        if (!loadingPreviews.add(url)) return;
        final int targetW = Math.max(480,
                getResources().getDisplayMetrics().widthPixels);
        final int targetH = Math.max(480,
                getResources().getDisplayMetrics().heightPixels);
        thumbs.execute(() -> {
            Thumb loaded = null;
            try {
                loaded = decodeSampled(url, targetW, targetH, entry.referer, false);
            } catch (Throwable ignored) {
            } finally {
                loadingPreviews.remove(url);
            }
            if (loaded != null && loaded.bitmap != null) {
                previewCache.put(url, loaded.bitmap);
                if (loaded.width > 0) entry.width = loaded.width;
                if (loaded.height > 0) entry.height = loaded.height;
                if (loaded.contentType != null) {
                    String fmt = ImageExtractor.extensionFromContentType(
                            loaded.contentType);
                    if (!fmt.isEmpty()) entry.format = fmt;
                }
                if (loaded.contentLength > 0) entry.sizeBytes = loaded.contentLength;
            }
        });
    }

    private void showPreview(int position) {
        if (previewDialog == null || position < 0 || position >= entries.size()) return;
        PlaylistEntry entry = entries.get(position);
        if (!entry.image) return;
        previewIndex = position;
        final int token = ++previewToken;

        ImageView image = previewDialog.findViewById(R.id.previewImage);
        ProgressBar progress = previewDialog.findViewById(R.id.previewProgress);
        TextView error = previewDialog.findViewById(R.id.previewError);
        error.setVisibility(View.GONE);

        final String url = entry.imageUrl == null || entry.imageUrl.isEmpty()
                ? entry.thumbUrl : entry.imageUrl;
        final String fallback = entry.thumbUrl == null ? "" : entry.thumbUrl;

        Bitmap full = url == null || url.isEmpty() ? null : previewCache.get(url);
        if (full != null) {
            progress.setVisibility(View.GONE);
            image.setImageBitmap(full);
            image.setVisibility(View.VISIBLE);
            refreshPreviewChrome();
            prefetchNeighbors(position);
            return;
        }

        // Show the already-downloaded gallery thumbnail immediately instead of
        // leaving a spinner up while the full-size slide is fetched again.
        Bitmap quick = url == null || url.isEmpty() ? null : thumbCache.get(url);
        if (quick == null && !fallback.isEmpty() && !fallback.equals(url)) {
            quick = thumbCache.get(fallback);
        }
        image.setImageDrawable(null);
        if (quick != null) {
            image.setImageBitmap(quick);
            image.setVisibility(View.VISIBLE);
            progress.setVisibility(View.GONE);
        } else {
            image.setVisibility(View.INVISIBLE);
            progress.setVisibility(View.VISIBLE);
        }
        refreshPreviewChrome();

        final Bitmap fallbackBitmap = quick;
        final int targetW = Math.max(480,
                getResources().getDisplayMetrics().widthPixels);
        final int targetH = Math.max(480,
                getResources().getDisplayMetrics().heightPixels);
        thumbs.execute(() -> {
            Thumb loaded = null;
            try {
                if (url != null && !url.isEmpty()) {
                    loaded = decodeSampled(url, targetW, targetH, entry.referer, false);
                }
            } catch (Throwable ignored) {
            }
            if (loaded == null && !fallback.isEmpty() && !fallback.equals(url)) {
                try {
                    loaded = decodeSampled(fallback, targetW, targetH, entry.referer, false);
                } catch (Throwable ignored) {
                }
            }
            if (loaded != null) {
                if (loaded.width > 0) entry.width = loaded.width;
                if (loaded.height > 0) entry.height = loaded.height;
                if (loaded.contentType != null) {
                    String fmt = ImageExtractor.extensionFromContentType(loaded.contentType);
                    if (!fmt.isEmpty()) entry.format = fmt;
                }
                if (loaded.contentLength > 0) entry.sizeBytes = loaded.contentLength;
            }
            final Thumb result = loaded;
            runOnUiThread(() -> {
                if (previewDialog == null || token != previewToken || isFinishing()) return;
                progress.setVisibility(View.GONE);
                if (result != null && result.bitmap != null) {
                    if (url != null && !url.isEmpty()) {
                        previewCache.put(url, result.bitmap);
                    }
                    image.setImageBitmap(result.bitmap);
                    image.setVisibility(View.VISIBLE);
                    refreshPreviewChrome();
                    refreshAdapters();
                    prefetchNeighbors(position);
                } else if (fallbackBitmap == null) {
                    error.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    private int neighborImage(int from, int direction) {
        for (int i = from + direction; i >= 0 && i < entries.size(); i += direction) {
            if (entries.get(i).image) return i;
        }
        return -1;
    }

    private void refreshPreviewChrome() {
        if (previewDialog == null || previewIndex < 0 || previewIndex >= entries.size()) return;
        PlaylistEntry entry = entries.get(previewIndex);
        TextView title = previewDialog.findViewById(R.id.previewTitle);
        TextView counter = previewDialog.findViewById(R.id.previewCounter);
        TextView meta = previewDialog.findViewById(R.id.previewMeta);
        TextView prev = previewDialog.findViewById(R.id.previewPrev);
        TextView next = previewDialog.findViewById(R.id.previewNext);
        TextView toggle = previewDialog.findViewById(R.id.previewToggle);

        int photoNo = 0;
        int photoTotal = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (!entries.get(i).image) continue;
            photoTotal++;
            if (i <= previewIndex) photoNo++;
        }
        int selectedPhotos = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).image && checked[i]) selectedPhotos++;
        }
        title.setText(entry.title == null || entry.title.trim().isEmpty()
                ? "Photo " + photoNo : entry.title.trim());
        counter.setText(photoNo + " / " + photoTotal + "  ·  "
                + selectedPhotos + " selected");
        String line = entry.imageMetaLabel();
        if (entry.uploader != null && !entry.uploader.trim().isEmpty()) {
            line += "  ·  " + entry.uploader.trim();
        }
        meta.setText(line);
        boolean hasPrev = neighborImage(previewIndex, -1) >= 0;
        boolean hasNext = neighborImage(previewIndex, 1) >= 0;
        prev.setEnabled(hasPrev);
        prev.setAlpha(hasPrev ? 1f : 0.35f);
        next.setEnabled(hasNext);
        next.setAlpha(hasNext ? 1f : 0.35f);
        toggle.setText(checked[previewIndex] ? "Deselect" : "Select");

        if (previewStrip != null) {
            for (int i = 0; i < previewStrip.getChildCount(); i++) {
                View child = previewStrip.getChildAt(i);
                if (!(child.getTag() instanceof Integer)) continue;
                int pos = (Integer) child.getTag();
                boolean current = pos == previewIndex;
                child.setAlpha(current ? 1f : 0.62f);
                ImageView check = child.findViewById(R.id.previewStripCheck);
                check.setImageResource(checked[pos]
                        ? R.drawable.bg_playlist_check_on
                        : R.drawable.bg_playlist_check_off);
                TextView number = child.findViewById(R.id.previewStripNumber);
                number.setTextColor(current ? 0xFFFFFFFF : 0x88FFFFFF);
                if (Math.abs(pos - previewIndex) <= 3) {
                    ensureStripThumb(child, pos);
                }
            }
            scrollStripTo(previewIndex);
        }
    }

    // ------------------------------------------------------------------
    // List adapter (video playlists and mixed posts)
    // ------------------------------------------------------------------

    private final class EntryAdapter extends BaseAdapter {
        private final LayoutInflater inflater = LayoutInflater.from(PlaylistActivity.this);

        @Override
        public int getCount() {
            return entries.size();
        }

        @Override
        public Object getItem(int position) {
            return entries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            Holder holder;
            if (row == null) {
                row = inflater.inflate(R.layout.item_playlist_entry, parent, false);
                holder = new Holder();
                holder.check = row.findViewById(R.id.playlistEntryCheck);
                holder.thumb = row.findViewById(R.id.playlistEntryThumb);
                holder.title = row.findViewById(R.id.playlistEntryTitle);
                holder.meta = row.findViewById(R.id.playlistEntryMeta);
                row.setTag(holder);
            } else {
                holder = (Holder) row.getTag();
            }

            PlaylistEntry entry = entries.get(position);
            holder.check.setImageResource(checked[position]
                    ? R.drawable.bg_playlist_check_on : R.drawable.bg_playlist_check_off);
            holder.title.setText(entry.title == null || entry.title.trim().isEmpty()
                    ? "Untitled" : entry.title.trim());
            String meta;
            if (entry.image) {
                meta = entry.imageMetaLabel();
                if (entry.uploader != null && !entry.uploader.trim().isEmpty()) {
                    meta = entry.uploader.trim() + "  ·  " + meta;
                }
            } else {
                meta = entry.uploader == null ? "" : entry.uploader.trim();
                if (meta.isEmpty() && entry.duration > 0) {
                    meta = PlaylistEntry.formatDuration(entry.duration);
                    if (!meta.isEmpty()) meta += " long";
                }
            }
            holder.meta.setText(meta.isEmpty() ? (entry.image ? "Photo" : "Video") : meta);
            holder.meta.setVisibility(View.VISIBLE);

            String thumbUrl = entry.thumbUrl == null || entry.thumbUrl.isEmpty()
                    ? entry.imageUrl : entry.thumbUrl;
            holder.thumb.setTag(thumbUrl);
            holder.thumb.setImageDrawable(null);
            if (thumbUrl != null && !thumbUrl.isEmpty()) {
                Bitmap cached = thumbCache.get(thumbUrl);
                if (cached != null) {
                    holder.thumb.setImageBitmap(cached);
                } else {
                    loadThumb(entry, thumbUrl, holder.thumb);
                }
                if (entry.sizeBytes <= 0) probeEntry(entry);
            }
            if (entry.image) {
                final int pos = position;
                holder.thumb.setOnClickListener(v -> openPreview(pos));
            } else {
                holder.thumb.setOnClickListener(null);
            }
            return row;
        }
    }

    private static final class Holder {
        ImageView check;
        ImageView thumb;
        TextView title;
        TextView meta;
    }

    // ------------------------------------------------------------------
    // Gallery adapter
    // ------------------------------------------------------------------

    private final class ImageAdapter extends BaseAdapter {
        private final LayoutInflater inflater = LayoutInflater.from(PlaylistActivity.this);

        @Override
        public int getCount() {
            return entries.size();
        }

        @Override
        public Object getItem(int position) {
            return entries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            ImageHolder holder;
            if (row == null) {
                row = inflater.inflate(R.layout.item_playlist_image, parent, false);
                holder = new ImageHolder();
                holder.thumb = row.findViewById(R.id.imageThumb);
                holder.check = row.findViewById(R.id.imageCheck);
                holder.title = row.findViewById(R.id.imageTitle);
                holder.meta = row.findViewById(R.id.imageMeta);
                holder.file = row.findViewById(R.id.imageFile);
                holder.badge = row.findViewById(R.id.imageFormatBadge);
                row.setTag(holder);
                holder.check.setOnClickListener(v -> {
                    Object tag = v.getTag();
                    if (tag instanceof Integer) toggle((Integer) tag);
                });
            } else {
                holder = (ImageHolder) row.getTag();
            }

            PlaylistEntry entry = entries.get(position);
            holder.check.setTag(position);
            holder.check.setImageResource(checked[position]
                    ? R.drawable.bg_playlist_check_on : R.drawable.bg_playlist_check_off);
            row.setAlpha(checked[position] ? 1f : 0.72f);
            holder.title.setText(entry.title == null || entry.title.trim().isEmpty()
                    ? "Photo " + (position + 1) : entry.title.trim());
            holder.meta.setText(entry.imageMetaLabel());
            holder.file.setText(entry.fileNameLabel());
            String fmt = entry.formatLabel();
            holder.badge.setText(fmt.isEmpty() ? "PHOTO" : fmt);
            holder.badge.setVisibility(View.VISIBLE);

            String thumbUrl = entry.thumbUrl == null || entry.thumbUrl.isEmpty()
                    ? entry.imageUrl : entry.thumbUrl;
            holder.thumb.setTag(thumbUrl);
            holder.thumb.setImageDrawable(null);
            holder.thumb.setBackgroundResource(R.drawable.bg_playlist_thumb);
            if (thumbUrl != null && !thumbUrl.isEmpty()) {
                Bitmap cached = thumbCache.get(thumbUrl);
                if (cached != null) {
                    holder.thumb.setImageBitmap(cached);
                } else {
                    loadThumb(entry, thumbUrl, holder.thumb);
                }
                if (entry.sizeBytes <= 0) probeEntry(entry);
            }
            return row;
        }
    }

    private static final class ImageHolder {
        ImageView thumb;
        ImageView check;
        TextView title;
        TextView meta;
        TextView file;
        TextView badge;
    }

    // ------------------------------------------------------------------
    // Thumbnail and metadata loading
    // ------------------------------------------------------------------

    private static final class Thumb {
        Bitmap bitmap;
        int width;
        int height;
        long contentLength;
        String contentType;
    }

    private void loadThumb(PlaylistEntry entry, String url, ImageView target) {
        if (!loadingThumbs.add(url)) return;
        // Decode close to the view's real pixel size. A fixed 360dp target
        // could decode a full 1080x2126 TikTok slide for every small grid
        // cell, filling the bitmap cache and making the gallery look stuck.
        int targetW = target.getWidth();
        int targetH = target.getHeight();
        if (targetW <= 0) targetW = dp(180);
        if (targetH <= 0) targetH = dp(150);
        final int decodeW = Math.max(1, (int) (targetW * 0.75f));
        final int decodeH = Math.max(1, (int) (targetH * 0.75f));
        thumbs.execute(() -> {
            Thumb loaded = null;
            try {
                loaded = decodeSampled(url, decodeW, decodeH, entry.referer, true);
            } catch (Throwable ignored) {
                // A missing thumbnail only leaves the neutral placeholder.
            } finally {
                loadingThumbs.remove(url);
            }
            if (loaded == null || loaded.bitmap == null) return;
            thumbCache.put(url, loaded.bitmap);
            if (loaded.width > 0) entry.width = loaded.width;
            if (loaded.height > 0) entry.height = loaded.height;
            if (loaded.contentLength > 0) entry.sizeBytes = loaded.contentLength;
            if (loaded.contentType != null) {
                String fmt = ImageExtractor.extensionFromContentType(loaded.contentType);
                if (!fmt.isEmpty()) entry.format = fmt;
            }
            final Thumb result = loaded;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (url.equals(target.getTag())) {
                    target.setImageBitmap(result.bitmap);
                }
                // A recycled row may have missed the in-flight load, so rebind
                // all visible rows from the cache.
                refreshAdapters();
            });
        });
    }

    private void probeEntry(PlaylistEntry entry) {
        if (entry == null || entry.imageUrl == null || entry.imageUrl.isEmpty()) return;
        final String key = entry.imageUrl;
        if (!loadingProbes.add(key)) return;
        thumbs.execute(() -> {
            try {
                ImageExtractor.Probe probe = ImageExtractor.probeImage(
                        entry.imageUrl, cookiesPath, entry.referer);
                if (probe.contentLength > 0) entry.sizeBytes = probe.contentLength;
                if (probe.contentType != null) {
                    String fmt = ImageExtractor.extensionFromContentType(probe.contentType);
                    if (!fmt.isEmpty()) entry.format = fmt;
                }
            } catch (Throwable ignored) {
            } finally {
                loadingProbes.remove(key);
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshAdapters();
            });
        });
    }

    private static final int MAX_IMAGE_BYTES = 32 * 1024 * 1024;

    private static final class RawImage {
        byte[] bytes;
        long contentLength;
        String contentType;
    }

    /**
     * Downloads the image once into memory. The old implementation opened the
     * CDN twice (bounds, then pixels), which made TikTok slides feel like they
     * were buffering on every swipe.
     */
    private RawImage fetchImageBytes(String url, String referer) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = openImage(url, referer);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("Image server returned HTTP " + code);
            }
            RawImage image = new RawImage();
            image.contentType = conn.getContentType();
            image.contentLength = conn.getContentLengthLong();
            if (image.contentType != null) {
                String type = image.contentType.toLowerCase(java.util.Locale.ROOT);
                if (type.contains("text/") || type.contains("html")) {
                    throw new IOException("The photo link expired — scan the post again");
                }
            }
            int hint = image.contentLength > 0 && image.contentLength < MAX_IMAGE_BYTES
                    ? (int) image.contentLength : 16384;
            try (InputStream in = conn.getInputStream();
                 java.io.ByteArrayOutputStream out =
                         new java.io.ByteArrayOutputStream(Math.max(1024, hint))) {
                byte[] buffer = new byte[16384];
                int total = 0;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_IMAGE_BYTES) {
                        throw new IOException("Photo is too large to preview");
                    }
                    out.write(buffer, 0, read);
                }
                image.bytes = out.toByteArray();
            }
            if (image.bytes.length == 0) throw new IOException("Empty photo response");
            if (image.contentLength <= 0) image.contentLength = image.bytes.length;
            return image;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * @param cover true for centerCrop thumbnails, false for fitCenter previews.
     *              The power-of-two sample keeps enough pixels for the way the
     *              bitmap is actually displayed instead of always decoding the
     *              full slide.
     */
    private Thumb decodeSampled(String url, int targetW, int targetH, String referer,
                                boolean cover) throws Exception {
        if (url == null || url.isEmpty()) return null;
        RawImage raw = fetchImageBytes(url, referer);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(raw.bytes, 0, raw.bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int safeW = Math.max(1, targetW);
        int safeH = Math.max(1, targetH);
        double ratio = cover
                ? Math.min((double) bounds.outWidth / safeW,
                        (double) bounds.outHeight / safeH)
                : Math.max((double) bounds.outWidth / safeW,
                        (double) bounds.outHeight / safeH);
        int sample = 1;
        while (sample * 2 <= ratio) sample *= 2;

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bitmap = BitmapFactory.decodeByteArray(raw.bytes, 0, raw.bytes.length,
                options);
        if (bitmap == null) return null;

        Thumb thumb = new Thumb();
        thumb.bitmap = bitmap;
        thumb.width = bounds.outWidth;
        thumb.height = bounds.outHeight;
        thumb.contentLength = raw.contentLength;
        thumb.contentType = raw.contentType;
        return thumb;
    }

    private HttpURLConnection openImage(String imageUrl, String referer) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(imageUrl).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
        conn.setRequestProperty("Accept",
                "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
        conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        if (referer != null && !referer.isEmpty()) {
            conn.setRequestProperty("Referer", referer);
        }
        return conn;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
