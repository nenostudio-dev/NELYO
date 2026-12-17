// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.playlists;
import com.nenostudio.nelyo.models.PlaylistEntry;
import com.nenostudio.nelyo.activities.PlaylistActivity;

import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;

/**
 * Small hand-off between the scan screen and the full-screen playlist picker.
 * The picker edits the same {@link PlaylistEntry} objects the scan produced, so
 * applying a selection needs no extra parceling or serialization.
 */
public final class PlaylistSession {
    public static final String EXTRA_TITLE = "playlist_title";
    public static final String EXTRA_DOWNLOAD = "playlist_download_now";

    private static String title = "";
    private static String cookiesPath = "";
    private static List<PlaylistEntry> entries = new ArrayList<>();

    private PlaylistSession() {
    }

    public static Intent intent(Context context, String playlistTitle, List<PlaylistEntry> list) {
        return intent(context, playlistTitle, list, "");
    }

    public static Intent intent(Context context, String playlistTitle, List<PlaylistEntry> list,
                         String cookiePath) {
        title = playlistTitle == null ? "Playlist" : playlistTitle;
        cookiesPath = cookiePath == null ? "" : cookiePath;
        entries = list;
        Intent intent = new Intent(context, PlaylistActivity.class);
        intent.putExtra(EXTRA_TITLE, title);
        return intent;
    }

    public static String title() {
        return title;
    }

    public static String cookiesPath() {
        return cookiesPath;
    }

    public static List<PlaylistEntry> entries() {
        return entries;
    }
}
