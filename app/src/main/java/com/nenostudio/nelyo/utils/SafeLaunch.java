// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.utils;

import android.app.Activity;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

/** Last-resort guard for startup code: log the cause and keep the app visible. */
public final class SafeLaunch {
    private static final String TAG = "NelyoStartup";

    private SafeLaunch() {}

    /** Runs one startup step. Returns false instead of propagating any throwable. */
    public static boolean run(String stage, Runnable action) {
        try {
            action.run();
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Startup step failed: " + stage, t);
            return false;
        }
    }

    /** Replaces the current content with a diagnostics screen the user can read. */
    public static void showFatal(Activity activity, String stage, Throwable t) {
        if (activity == null || activity.isFinishing()) return;
        try {
            ScrollView scroll = new ScrollView(activity);
            TextView text = new TextView(activity);
            int pad = (int) (16 * activity.getResources().getDisplayMetrics().density);
            text.setPadding(pad, pad, pad, pad);
            text.setGravity(Gravity.TOP | Gravity.START);
            text.setTextSize(14f);
            text.setText("NELYO could not finish opening.\n\n"
                    + "Step: " + stage + "\n"
                    + describe(t)
                    + "\n\nSend this text to the developer if the problem repeats.");
            scroll.addView(text, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            Button retry = new Button(activity);
            retry.setText("Retry");
            retry.setOnClickListener(v -> {
                try {
                    activity.recreate();
                } catch (Throwable ignored) {
                    activity.finish();
                }
            });

            android.widget.LinearLayout root = new android.widget.LinearLayout(activity);
            root.setOrientation(android.widget.LinearLayout.VERTICAL);
            root.setBackgroundColor(0xFFFFFFFF);
            root.addView(scroll, new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            root.addView(retry, new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            activity.setContentView(root);
        } catch (Throwable ignored) {
            Log.e(TAG, "Could not show startup error screen", t);
        }
    }

    private static String describe(Throwable t) {
        if (t == null) return "Unknown error";
        StringBuilder sb = new StringBuilder();
        Throwable current = t;
        int depth = 0;
        while (current != null && depth++ < 6) {
            if (sb.length() > 0) sb.append("\nCaused by: ");
            sb.append(current.getClass().getName());
            if (current.getMessage() != null && !current.getMessage().isEmpty()) {
                sb.append(": ").append(current.getMessage());
            }
            StackTraceElement[] stack = current.getStackTrace();
            for (int i = 0; i < Math.min(6, stack.length); i++) {
                sb.append("\n  at ").append(stack[i].toString());
            }
            current = current.getCause();
        }
        return sb.toString();
    }
}
