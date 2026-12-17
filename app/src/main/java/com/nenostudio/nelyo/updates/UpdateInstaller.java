// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.updates;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import androidx.core.content.FileProvider;

import java.io.File;
import java.security.MessageDigest;
import java.util.Arrays;

/** Verifies and launches the system package installer for a downloaded APK. */
public final class UpdateInstaller {
    private static final String TAG = "NelyoUpdate";

    public static final class VerifyResult {
        public final boolean ok;
        public final String message;
        public VerifyResult(boolean ok, String message) { this.ok = ok; this.message = message; }
    }

    private UpdateInstaller() { }

    /** Verify package name + signature match the installed app before install. */
    public static VerifyResult verifyApk(Context context, File apk, UpdateInfo info) {
        if (apk == null || !apk.exists()) return new VerifyResult(false, "Update file is missing.");
        String basic = UpdateDownloader.verifyDownloaded(apk, info);
        if (basic != null) return new VerifyResult(false, basic);

        PackageManager pm = context.getPackageManager();
        PackageInfo archive;
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
            } else {
                archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            }
        } catch (Throwable t) {
            return new VerifyResult(false, "Could not read APK.");
        }
        if (archive == null || archive.packageName == null) {
            return new VerifyResult(false, "Downloaded file is not a valid NELYO update.");
        }
        if (!context.getPackageName().equals(archive.packageName)) {
            return new VerifyResult(false, "Update package does not match this app.");
        }
        long archiveCode = Build.VERSION.SDK_INT >= 28 ? archive.getLongVersionCode() : archive.versionCode;
        long installedCode = UpdateChecker.installedVersionCode(context);
        if (installedCode > 0 && archiveCode < installedCode) {
            return new VerifyResult(false, "Downloaded APK is older than the installed version.");
        }

        // Signature identity check.
        try {
            byte[] installedSig = installedSignature(pm, context.getPackageName());
            byte[] archiveSig = archiveSignature(archive);
            if (installedSig == null || archiveSig == null) {
                return new VerifyResult(false, "Could not verify APK signature.");
            }
            if (!Arrays.equals(installedSig, archiveSig)) {
                return new VerifyResult(false, "APK signature does not match the installed app.");
            }
        } catch (Throwable t) {
            Log.w(TAG, "Signature check failed", t);
            return new VerifyResult(false, "Could not verify APK signature.");
        }
        return new VerifyResult(true, "OK");
    }

    public static VerifyResult install(Context context, File apk, UpdateInfo info) {
        VerifyResult v = verifyApk(context, apk, info);
        if (!v.ok) return v;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!context.getPackageManager().canRequestPackageInstalls()) {
                    Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + context.getPackageName()));
                    perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(perm);
                    return new VerifyResult(false, "Allow installs from this app, then tap Install again.");
                }
            }
            Uri uri = FileProvider.getUriForFile(context,
                    context.getPackageName() + ".fileprovider", apk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return new VerifyResult(true, "Installer opened.");
        } catch (Throwable t) {
            Log.w(TAG, "Install launch failed", t);
            return new VerifyResult(false, "Could not open installer.");
        }
    }

    private static byte[] installedSignature(PackageManager pm, String pkg) throws Exception {
        PackageInfo p;
        if (Build.VERSION.SDK_INT >= 28) {
            p = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
            if (p.signingInfo == null) return null;
            Signature[] sigs = p.signingInfo.hasMultipleSigners()
                    ? p.signingInfo.getApkContentsSigners() : p.signingInfo.getSigningCertificateHistory();
            return digestFirst(sigs);
        } else {
            p = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            return digestFirst(p.signatures);
        }
    }

    private static byte[] archiveSignature(PackageInfo p) throws Exception {
        if (Build.VERSION.SDK_INT >= 28) {
            if (p.signingInfo == null) return null;
            Signature[] sigs = p.signingInfo.hasMultipleSigners()
                    ? p.signingInfo.getApkContentsSigners() : p.signingInfo.getSigningCertificateHistory();
            return digestFirst(sigs);
        }
        return digestFirst(p.signatures);
    }

    private static byte[] digestFirst(Signature[] sigs) throws Exception {
        if (sigs == null || sigs.length == 0 || sigs[0] == null) return null;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return md.digest(sigs[0].toByteArray());
    }
}
