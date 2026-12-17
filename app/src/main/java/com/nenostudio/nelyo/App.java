// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo;
import com.nenostudio.nelyo.R;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;
import android.util.TypedValue;

import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.color.DynamicColors;

/**
 * Owns the persisted appearance settings and applies them before any activity
 * inflates. Every activity calls {@link #applyTheme(Activity)} before
 * {@code super.onCreate} so light, dark, custom-accent and Material You
 * palettes are resolved consistently.
 */
public class App extends Application {

    public static final String PREFS = "settings";

    public static final String KEY_THEME = "theme_mode";
    public static final String KEY_DYNAMIC = "dynamic_color";
    public static final String KEY_ACCENT = "accent_color";
    public static final String KEY_PLAYLIST = "playlist";
    public static final String KEY_EMBED_META = "embed_meta";
    public static final String KEY_EMBED_THUMB = "embed_thumb";
    public static final String KEY_EMBED_SUBS = "embed_subs";
    public static final String KEY_CUSTOM_ARGS = "custom_args";
    public static final String KEY_DOWNLOAD_NOTIFICATIONS = "download_notifications";
    public static final String KEY_PERMISSIONS_PROMPTED = "permissions_prompted";
    public static final String KEY_DOWNLOAD_PATH = "download_path";

    /** Theme spinner modes. Kept in sync with {@code R.array.theme_modes}. */
    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

    /** Accent spinner entries. Kept in sync with {@code R.array.accent_colors}. */
    public static final int ACCENT_DEFAULT = 0;
    public static final int ACCENT_BLUE = 1;
    public static final int ACCENT_VIOLET = 2;
    public static final int ACCENT_ROSE = 3;
    public static final int ACCENT_TEAL = 4;
    public static final int ACCENT_AMBER = 5;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            applyNightMode(this);
        } catch (Throwable ignored) {
            // Appearance settings must never prevent the app from opening.
        }
        try {
            com.nenostudio.nelyo.notifications.DownloadNotifier.ensureChannel(this);
        } catch (Throwable ignored) {
            // Notification channel creation must never prevent the app from opening.
        }
    }

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static int themeMode(Context context) {
        return prefs(context).getInt(KEY_THEME, THEME_LIGHT);
    }

    public static boolean dynamicEnabled(Context context) {
        // The playlist-style paper palette is the default look. Material You
        // remains an opt-in on Android 12+.
        return Build.VERSION.SDK_INT >= 31
                && prefs(context).getBoolean(KEY_DYNAMIC, false);
    }

    public static boolean downloadNotificationsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_DOWNLOAD_NOTIFICATIONS, true);
    }

    public static void setDownloadNotificationsEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_DOWNLOAD_NOTIFICATIONS, enabled).apply();
    }

    public static boolean permissionsPrompted(Context context) {
        return prefs(context).getBoolean(KEY_PERMISSIONS_PROMPTED, false);
    }

    public static void markPermissionsPrompted(Context context) {
        prefs(context).edit().putBoolean(KEY_PERMISSIONS_PROMPTED, true).apply();
    }

    public static String customDownloadPath(Context context) {
        String p = prefs(context).getString(KEY_DOWNLOAD_PATH, "");
        return p == null ? "" : p.trim();
    }

    public static void setCustomDownloadPath(Context context, String path) {
        String clean = path == null ? "" : path.trim();
        prefs(context).edit().putString(KEY_DOWNLOAD_PATH, clean).apply();
    }

    public static int accentIndex(Context context) {
        return Math.max(ACCENT_DEFAULT,
                Math.min(ACCENT_AMBER, prefs(context).getInt(KEY_ACCENT, ACCENT_DEFAULT)));
    }

    /**
     * Theme resource for the selected accent. Dynamic color wins over custom
     * accents so the two systems can never fight over the same roles.
     */
    public static int themeRes(Context context) {
        if (dynamicEnabled(context)) return R.style.AppTheme;
        switch (accentIndex(context)) {
            case ACCENT_BLUE:
                return R.style.AppTheme_Accent_Blue;
            case ACCENT_VIOLET:
                return R.style.AppTheme_Accent_Violet;
            case ACCENT_ROSE:
                return R.style.AppTheme_Accent_Rose;
            case ACCENT_TEAL:
                return R.style.AppTheme_Accent_Teal;
            case ACCENT_AMBER:
                return R.style.AppTheme_Accent_Amber;
            default:
                return R.style.AppTheme;
        }
    }

    /** Must be called before {@code super.onCreate} in every activity. */
    public static void applyTheme(Activity activity) {
        activity.setTheme(themeRes(activity));
    }

    /** Applies the wallpaper palette on top of the selected accent theme. */
    public static void applyDynamicColor(Activity activity) {
        if (dynamicEnabled(activity)) {
            DynamicColors.applyToActivityIfAvailable(activity);
        }
    }

    public static void applyNightMode(Context context) {
        int mode = themeMode(context);
        int night;
        switch (mode) {
            case THEME_LIGHT:
                night = AppCompatDelegate.MODE_NIGHT_NO;
                break;
            case THEME_DARK:
                night = AppCompatDelegate.MODE_NIGHT_YES;
                break;
            default:
                night = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
                break;
        }
        AppCompatDelegate.setDefaultNightMode(night);
    }

    public static boolean isNight(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * Resolves a Material theme attribute (for example
     * {@code colorPrimary}) to an ARGB colour. Used by custom views and the
     * setup page, which cannot use XML theme references everywhere.
     */
    public static int themeColor(Context context, int attr, int fallback) {
        TypedValue value = new TypedValue();
        if (context.getTheme().resolveAttribute(attr, value, true)) {
            if (value.resourceId != 0) {
                return context.getColor(value.resourceId);
            }
            if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return value.data;
            }
        }
        return fallback;
    }
}
