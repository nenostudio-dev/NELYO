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
 * Thin progress ring used by the setup page: a muted full circle with a
 * primary-coloured arc that starts at twelve o'clock and fills clockwise.
 * Colours are resolved from the active theme so light, dark, custom accents
 * and Material You all stay in sync.
 */
public class RingProgressView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private float stroke;
    private int progress;

    public RingProgressView(Context context, AttributeSet attrs) {
        super(context, attrs);
        stroke = dp(11);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOutlineVariant, 0xFF444444));

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeCap(Paint.Cap.BUTT);
        arcPaint.setColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorPrimary, 0xFF55641C));
    }

    public void setProgress(int percent) {
        int next = Math.max(0, Math.min(100, percent));
        if (next == progress) return;
        progress = next;
        invalidate();
    }

    public int getProgress() {
        return progress;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float inset = stroke / 2f;
        oval.set(inset, inset, getWidth() - inset, getHeight() - inset);
        canvas.drawArc(oval, 0, 360, false, trackPaint);
        if (progress > 0) {
            canvas.drawArc(oval, -90, progress * 3.6f, false, arcPaint);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
