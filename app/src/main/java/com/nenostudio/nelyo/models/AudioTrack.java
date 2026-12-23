// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.models;

import com.nenostudio.nelyo.utils.MediaUrlUtils;

import org.json.JSONException;
import org.json.JSONObject;

/** One scanned audio stream/language track exposed by yt-dlp. */
public class AudioTrack {
    public String lang;
    public String fid;
    public String ext;
    public String note;
    public double abr;

    @Override
    public String toString() {
        return MediaUrlUtils.languageLabel(lang) + "  •  " + (int) abr + " kbps  •  " + ext;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("lang", lang == null ? "" : lang);
        o.put("fid", fid == null ? "" : fid);
        o.put("ext", ext == null ? "" : ext);
        o.put("note", note == null ? "" : note);
        o.put("abr", abr);
        return o;
    }

    public static AudioTrack fromJson(JSONObject o) {
        AudioTrack t = new AudioTrack();
        t.lang = o.optString("lang", "");
        t.fid = o.optString("fid", "");
        t.ext = o.optString("ext", "");
        t.note = o.optString("note", "");
        t.abr = o.optDouble("abr", 0);
        return t;
    }
}
