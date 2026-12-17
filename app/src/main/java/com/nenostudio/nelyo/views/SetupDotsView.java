// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 nenostudio-dev
package com.nenostudio.nelyo.views;
import com.nenostudio.nelyo.R;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import com.google.android.material.color.MaterialColors;

/**
 * Stylised segmented progress indicator: alternating dots and dashes, with the
 * current segment drawn as a wide pill. It mirrors the pattern in the setup
 * reference while staying tied to real install progress.
 */
public class SetupDotsView extends View {

    private static final int SLOTS = 13;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private int progress;
    private final float dotRadius;
    private final float dashWidth;
    private final float dashHeight;
    private final float pillWidth;
    private final float pillHeight;
    private final int green;
    private final int muted;

    public SetupDotsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float d = context.getResources().getDisplayMetrics().density;
        dotRadius = 4f * d;
        dashWidth = 14f * d / 2f;
        dashHeight = 1.8f * d;
        pillWidth = 12f * d;
        pillHeight = 4f * d;
        green = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorPrimary, 0xFF55641C);
        muted = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOutlineVariant, 0xFF444444);
    }

    public void setProgress(int percent) {
        int next = Math.max(0, Math.min(100, percent));
        if (next == progress) return;
        progress = next;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cy = getHeight() / 2f;
        float left = pillWidth;
        float right = getWidth() - pillWidth;
        float pitch = (right - left) / (SLOTS - 1);
        float exact = progress / 100f * (SLOTS - 1);
        int filled = (int) Math.floor(exact);
        float fraction = exact - filled;

        for (int i = 0; i < SLOTS; i++) {
            float cx = left + i * pitch;
            boolean isCurrent = i == filled && progress > 0 && progress < 100;
            paint.setColor(i < filled || (i == filled && progress >= 100) ? green : muted);

            if (isCurrent) {
                paint.setColor(green);
                float w = pillWidth + pillWidth * Math.min(1f, fraction);
                rect.set(cx - w / 2f, cy - pillHeight, cx + w / 2f, cy + pillHeight);
                canvas.drawRoundRect(rect, pillHeight, pillHeight, paint);
            } else if (i % 2 == 0) {
                canvas.drawCircle(cx, cy, dotRadius, paint);
            } else {
                rect.set(cx - dashWidth, cy - dashHeight, cx + dashWidth, cy + dashHeight);
                canvas.drawRoundRect(rect, dashHeight, dashHeight, paint);
            }
        }
    }
}
