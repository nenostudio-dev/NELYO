// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.downloads;
import com.nenostudio.nelyo.models.DownloadRecord;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Persists the in-app download history as a small JSON array. */
public final class DownloadStore {

    private static final String PREFS = "download_history";
    private static final String KEY = "items";
    private static final int MAX_ITEMS = 60;

    private DownloadStore() { }

    public static List<DownloadRecord> load(Context context) {
        List<DownloadRecord> out = new ArrayList<>();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null) out.add(DownloadRecord.fromJson(o));
            }
        } catch (Exception ignored) {
            // A corrupted history must never stop the app from starting.
        }
        return out;
    }

    public static void save(Context context, List<DownloadRecord> records) {
        write(context, records, false);
    }

    /** Flushes history synchronously; used when the app is stopping or closing. */
    public static void saveNow(Context context, List<DownloadRecord> records) {
        write(context, records, true);
    }

    private static void write(Context context, List<DownloadRecord> records, boolean sync) {
        JSONArray array = new JSONArray();
        int count = Math.min(records.size(), MAX_ITEMS);
        for (int i = 0; i < count; i++) {
            try {
                array.put(records.get(i).toJson());
            } catch (Exception ignored) { }
        }
        SharedPreferences.Editor editor = context
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, array.toString());
        if (sync) editor.commit();
        else editor.apply();
    }
}
