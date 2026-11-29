package com.rsusanto.tvlauncher;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;

/**
 * The design's dark fades at the top (behind weather and clock) and bottom (behind the apps) of home,
 * shared by the drawn landscapes and the slideshow. Sizes are design px on a 1080-high screen.
 */
final class Fades {
    private static final float TOP = 240, BOTTOM = 420;
    private final Paint top = new Paint(), bottom = new Paint();
    private final Rect topRect = new Rect(), bottomRect = new Rect();

    void setBounds(Rect b) {
        int t = Math.round(b.height() * TOP / 1080f), btm = Math.round(b.height() * BOTTOM / 1080f);
        topRect.set(b.left, b.top, b.right, b.top + t);
        bottomRect.set(b.left, b.bottom - btm, b.right, b.bottom);
        top.setShader(new LinearGradient(0, topRect.top, 0, topRect.bottom, 0xA6000000, 0, Shader.TileMode.CLAMP));
        bottom.setShader(new LinearGradient(0, bottomRect.top, 0, bottomRect.bottom, 0, 0xBF000000,
                Shader.TileMode.CLAMP));
    }

    void draw(Canvas c) {
        c.drawRect(topRect, top);
        c.drawRect(bottomRect, bottom);
    }
}
