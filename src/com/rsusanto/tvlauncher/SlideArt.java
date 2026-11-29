package com.rsusanto.tvlauncher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** The backgrounds the live wallpaper's slides are drawn with. */
final class SlideArt {
    private SlideArt() {}

    /** A photo filling the screen, cropped around its centre (Webb / Hubble pictures). */
    static final class Cover extends Drawable {
        private final Bitmap bmp;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect();

        Cover(Bitmap bmp) { this.bmp = bmp; }

        /**
         * Daylight photos (places, films) are brighter than space pictures: take them down a little so
         * the wallpaper stays a backdrop. A colour filter on the same draw, so no extra full-screen pass.
         */
        Cover dimmed() {
            paint.setColorFilter(new LightingColorFilter(0xFFD1D1D1, 0)); // about 82% brightness
            return this;
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float scale = Math.max(b.width() / (float) bmp.getWidth(), b.height() / (float) bmp.getHeight());
            int w = Math.round(b.width() / scale), h = Math.round(b.height() / scale);
            int x = (bmp.getWidth() - w) / 2, y = (bmp.getHeight() - h) / 2;
            src.set(x, y, x + w, y + h);
            c.drawBitmap(bmp, src, b, paint);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /**
     * A planet, moon or the Sun on black, shown whole rather than cropped to fill the screen: as tall as
     * the screen and set to the right, clear of the slide's text.
     */
    static final class Whole extends Drawable {
        private final Bitmap bmp;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF dst = new RectF();

        Whole(Bitmap bmp) { this.bmp = bmp; }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            c.drawColor(0xFF000000);
            float h = b.height(), w = h * bmp.getWidth() / bmp.getHeight();
            if (w > b.width() * 0.62f) { // a wide frame: keep it inside the right-hand part
                w = b.width() * 0.62f;
                h = w * bmp.getHeight() / bmp.getWidth();
            }
            float cx = Math.min(b.left + b.width() * 0.68f, b.right - w / 2), cy = b.exactCenterY();
            dst.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
            c.drawBitmap(bmp, null, dst, paint);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /**
     * Everything the slideshow darkens, in one layer: the left side behind the slide's text, and the
     * top and bottom fades behind the header and the apps. The left shade stops where it's clear, so
     * the right side of the picture isn't painted twice for nothing.
     */
    static final class Scrim extends Drawable {
        private static final float LEFT_SHADE = 0.75f; // of the width
        private final Paint left = new Paint();
        private final Rect leftRect = new Rect();
        private final Fades fades = new Fades();

        @Override protected void onBoundsChange(Rect b) {
            leftRect.set(b.left, b.top, b.left + Math.round(b.width() * LEFT_SHADE), b.bottom);
            left.setShader(new LinearGradient(leftRect.left, 0, leftRect.right, 0,
                    new int[]{0xB8000000, 0x70000000, 0x00000000}, new float[]{0f, 2f / 3, 1f}, // darkest behind the text,
                    Shader.TileMode.CLAMP));                                       // which ends about mid-screen
            fades.setBounds(b);
        }

        @Override public void draw(Canvas c) {
            c.drawRect(leftRect, left);
            fades.draw(c);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
