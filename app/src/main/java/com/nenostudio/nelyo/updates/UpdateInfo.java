// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

/** Remote update metadata parsed from a GitHub Release. */
public final class UpdateInfo {
    public final int versionCode;
    public final String versionName;
    public final String downloadUrl;
    public final String releaseNotes;
    public final boolean forceUpdate;
    /** Optional SHA-256 hex digest of the APK for integrity verification. */
    public final String sha256;
    /** GitHub release page URL (optional). */
    public final String htmlUrl;
    /** APK asset size in bytes, or -1 if unknown. */
    public final long assetSize;

    public UpdateInfo(int versionCode, String versionName, String downloadUrl,
                      String releaseNotes, boolean forceUpdate, String sha256) {
        this(versionCode, versionName, downloadUrl, releaseNotes, forceUpdate, sha256, "", -1L);
    }

    public UpdateInfo(int versionCode, String versionName, String downloadUrl,
                      String releaseNotes, boolean forceUpdate, String sha256,
                      String htmlUrl, long assetSize) {
        this.versionCode = versionCode;
        this.versionName = versionName == null ? "" : versionName.trim();
        this.downloadUrl = downloadUrl == null ? "" : downloadUrl.trim();
        this.releaseNotes = releaseNotes == null ? "" : releaseNotes.trim();
        this.forceUpdate = forceUpdate;
        this.sha256 = sha256 == null ? "" : sha256.trim().toLowerCase();
        this.htmlUrl = htmlUrl == null ? "" : htmlUrl.trim();
        this.assetSize = assetSize;
    }

    public boolean isValid() {
        return !versionName.isEmpty()
                && UpdateConfig.isHttpsUrl(downloadUrl);
    }
}
