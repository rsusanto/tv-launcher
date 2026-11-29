package com.rsusanto.tvlauncher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * The "Default" home background, a dusk lake: a flat-shaded landscape drawn from a handful of shapes (no
 * bitmap, so it costs no memory at 4K), with the design's dark fades at the top and bottom so the text
 * and tiles read. All coordinates are on the design's 1920 × 1080 canvas.
 */
final class Wallpaper extends Drawable {
    private static final float[] DUSK_FAR = {0, 640, 260, 420, 470, 560, 720, 340, 980, 590, 1210, 400,
            1480, 610, 1700, 470, 1920, 580, 1920, 1080, 0, 1080};
    private static final float[] DUSK_NEAR = {0, 760, 320, 560, 560, 700, 840, 520, 1120, 720, 1400, 560,
            1660, 720, 1920, 640, 1920, 1080, 0, 1080};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Fades fades = new Fades();
    private final Path duskFar = path(DUSK_FAR), duskNear = path(DUSK_NEAR);

    private static Path path(float[] pts) {
        Path p = new Path();
        p.moveTo(pts[0], pts[1]);
        for (int i = 2; i < pts.length; i += 2) p.lineTo(pts[i], pts[i + 1]);
        p.close();
        return p;
    }

    @Override protected void onBoundsChange(Rect b) {
        fades.setBounds(b);
    }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        c.save();
        c.translate(b.left, b.top);
        c.scale(b.width() / 1920f, b.height() / 1080f);
        drawDusk(c);
        c.restore();
        fades.draw(c);
    }

    private void drawDusk(Canvas c) {
        fill(c, 0xFF1B2A3A);
        rect(c, 0, 0, 1920, 560, 0xFF2C3E55);
        circle(c, 1380, 430, 120, 0xE6E9A15B);
        shape(c, duskFar, 0xFF22344A);
        shape(c, duskNear, 0xFF17263A);
        rect(c, 0, 820, 1920, 1080, 0xFF0F1C2B);
        // the sun's reflection on the lake
        paint.setColor(0x80E9A15B);
        c.drawRoundRect(1300, 840, 1460, 844, 2, 2, paint);
        paint.setColor(0x59E9A15B);
        c.drawRoundRect(1330, 870, 1430, 873, 2, 2, paint);
    }

    private void fill(Canvas c, int color) {
        rect(c, 0, 0, 1920, 1080, color);
    }

    private void rect(Canvas c, float l, float t, float r, float b, int color) {
        paint.setColor(color);
        c.drawRect(l, t, r, b, paint);
    }

    private void circle(Canvas c, float x, float y, float r, int color) {
        paint.setColor(color);
        c.drawCircle(x, y, r, paint);
    }

    private void shape(Canvas c, Path p, int color) {
        paint.setColor(color);
        c.drawPath(p, paint);
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter cf) {}
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
