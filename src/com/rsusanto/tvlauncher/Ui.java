package com.rsusanto.tvlauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared look. Every size is in design pixels of a 1920 × 1080 screen and goes through {@link #px},
 * so the layout matches the design on a 1080p TV and scales the same way on 720p or 4K.
 */
final class Ui {
    static final int ACCENT = 0xFFF2B567;
    static final int TEXT_SOFT = 0xFFE6E9EE;    // weather condition, drawer labels
    static final int TEXT_DIM = 0xFFD3D8DF;     // date, city
    static final int TEXT_SUB = 0xFFC9CFD8;     // drawer subtitle
    static final int TEXT_CAPTION = 0xFFAEB6C2; // "PINNED TO HOME"
    static final int WARN = 0xFFFFD7A0;         // "Home row is full"
    static final int BUTTON = 0x26FFFFFF;       // round header buttons
    static final int BUTTON_ON = 0x4DFFFFFF;    // ... focused or open
    static final int MENU_BG = 0xF2151C25;
    static final int ITEM_ON = 0x1FFFFFFF;      // focused menu item
    static final int DIVIDER = 0x40FFFFFF;
    static final int OUTLINE = 0x59FFFFFF;      // dashed empty slot
    static final int OUTLINE_TEXT = 0x80FFFFFF; // its plus sign
    static final int BADGE_INK = 0xFF10151C;    // pin on the accent badge
    static final int TILE_DEFAULT = 0xFF2E3A46; // app with a grey (or no) icon
    static final int DIALOG_THEME = android.R.style.Theme_DeviceDefault_Dialog_Alert;

    static final int MEDIUM = 500, SEMIBOLD = 600, BOLD = 700, EXTRABOLD = 800;
    static final long FOCUS_MS = 180;

    private static float scale = 1f;
    private static final Map<Integer, Typeface> FONTS = new HashMap<>();

    private Ui() {}

    /** Call once per activity, before building views. Fits 1920 × 1080 into the real screen. */
    static void init(Activity a) {
        scale = measure(a);
    }

    /** True when the screen is now a different size than at {@link #init} (the TV switched resolution). */
    static boolean scaleChanged(Activity a) {
        return Math.abs(measure(a) - scale) > 0.001f;
    }

    private static float measure(Activity a) {
        int sw, sh;
        if (Build.VERSION.SDK_INT >= 30) {
            Rect b = a.getWindowManager().getMaximumWindowMetrics().getBounds(); // the whole screen
            sw = b.width();
            sh = b.height();
        } else {
            DisplayMetrics dm = realMetricsBefore30(a);
            sw = dm.widthPixels;
            sh = dm.heightPixels;
        }
        int w = Math.max(sw, sh), h = Math.min(sw, sh);
        return Math.min(w / 1920f, h / 1080f);
    }

    @SuppressWarnings("deprecation")
    private static DisplayMetrics realMetricsBefore30(Activity a) {
        DisplayMetrics dm = new DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        return dm;
    }

    static int px(float design) {
        return Math.round(design * scale);
    }

    static float fpx(float design) {
        return design * scale;
    }

    // ---------------------------------------------------------------- text

    /** Manrope, as in the design; the system sans if the bundled font can't be read. */
    static Typeface font(Context c, int weight) {
        Typeface t = FONTS.get(weight);
        if (t == null) {
            String name = weight >= EXTRABOLD ? "ExtraBold" : weight >= BOLD ? "Bold"
                    : weight >= SEMIBOLD ? "SemiBold" : "Medium";
            try {
                t = Typeface.createFromAsset(c.getAssets(), "fonts/Manrope-" + name + ".ttf");
            } catch (RuntimeException ex) {
                t = Typeface.create("sans-serif", weight >= BOLD ? Typeface.BOLD : Typeface.NORMAL);
            }
            FONTS.put(weight, t);
        }
        return t;
    }

    static TextView text(Context c, String s, float size, int weight, int color) {
        return style(new TextView(c), s, size, weight, color);
    }

    static TextClock clock(Context c, String format24, String format12, float size, int weight, int color) {
        TextClock t = new TextClock(c);
        t.setFormat24Hour(format24);
        t.setFormat12Hour(format12);
        return style(t, null, size, weight, color);
    }

    private static <T extends TextView> T style(T t, String s, float size, int weight, int color) {
        if (s != null) t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, fpx(size));
        t.setTypeface(font(t.getContext(), weight));
        t.setIncludeFontPadding(false);
        return t;
    }

    /** CSS letter-spacing in design px (e.g. -1) for text of the given size. */
    static void letterSpacing(TextView t, float spacing, float size) {
        t.setLetterSpacing(spacing / size);
    }

    // ---------------------------------------------------------------- views

    static ImageView icon(Context c, int res, float size, int tint) {
        ImageView v = new ImageView(c);
        Drawable d = c.getDrawable(res).mutate();
        d.setTint(tint);
        v.setImageDrawable(d);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setLayoutParams(new LinearLayout.LayoutParams(px(size), px(size)));
        return v;
    }

    static final float RING_SLOT = 4; // room around a round button for its focus ring

    /**
     * The design's 72 px round button: translucent white, and with an accent ring when focused
     * (or, through {@link #roundButtonLook}, while its menu is open). The view is a little bigger than
     * the circle to fit the ring; negative margins keep the circle where the design puts it.
     */
    static ImageButton roundButton(Context c, int res, String label) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(res);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setContentDescription(label);
        b.setBackground(new Shape(BUTTON, fpx(36), fpx(RING_SLOT)));
        int p = px(RING_SLOT + 20); // 32 px glyph in the 72 px circle
        b.setPadding(p, p, p, p);
        int s = px(72 + 2 * RING_SLOT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.setMargins(-px(RING_SLOT), -px(RING_SLOT), -px(RING_SLOT), -px(RING_SLOT));
        b.setLayoutParams(lp);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) { roundButtonLook(v, has); }
        });
        return b;
    }

    static void roundButtonLook(View b, boolean on) {
        ((Shape) b.getBackground()).fill(on ? BUTTON_ON : BUTTON).ring(on ? ACCENT : 0, fpx(4));
    }

    /** Makes {@code v} focusable, with a soft rounded highlight while it has focus (menu items, weather). */
    static void highlightOnFocus(View v, float radius) {
        final Shape bg = new Shape(0, fpx(radius), 0);
        v.setBackground(bg);
        v.setFocusable(true);
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View x, boolean has) { bg.fill(has ? ITEM_ON : 0); }
        });
    }

    /** Grows a focused tile, with a short ease like the design's 0.18 s transition. */
    static void lift(View v, boolean on, float scaleTo, float liftPx, float z) {
        v.animate().scaleX(on ? scaleTo : 1f).scaleY(on ? scaleTo : 1f)
                .translationY(on ? -liftPx : 0f).translationZ(on ? z : 0f)
                .setDuration(FOCUS_MS).setInterpolator(new DecelerateInterpolator()).start();
    }

    static AlertDialog.Builder dialog(Context c) {
        return new AlertDialog.Builder(c, DIALOG_THEME);
    }

    /** A pick-one list dialog where each label carries its own action, so they can't get out of step. */
    static final class Menu {
        private final List<String> labels = new ArrayList<>();
        private final List<Runnable> actions = new ArrayList<>();

        Menu add(String label, Runnable action) {
            labels.add(label);
            actions.add(action);
            return this;
        }

        void show(Context c, String title) {
            dialog(c).setTitle(title)
                    .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) { actions.get(which).run(); }
                    })
                    .show();
        }
    }

    // ---------------------------------------------------------------- intents

    static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
    }

    /** Starts an activity, or says it isn't available on this TV. */
    static boolean tryStart(Context c, Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException ex) {
            toast(c, c.getString(R.string.not_available));
            return false;
        }
    }

    /**
     * Registers a receiver for the system's or this app's own broadcasts, never other apps': Android 13+
     * wants that said (system broadcasts still arrive).
     */
    static void registerPrivate(Context c, BroadcastReceiver r, IntentFilter f) {
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else c.registerReceiver(r, f);
    }

    // ---------------------------------------------------------------- colour

    /**
     * Tile colour for an app without a TV banner: the main colour of its icon, kept dark enough for
     * white text, like the design's tiles. Works on a 16 × 16 copy, so it's cheap.
     */
    static int tileColor(Drawable icon) {
        if (icon == null) return TILE_DEFAULT;
        Bitmap small = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        Rect old = icon.copyBounds();
        icon.setBounds(0, 0, 16, 16);
        icon.draw(new Canvas(small));
        icon.setBounds(old);
        float[] hsv = new float[3];
        double x = 0, y = 0, sat = 0, weight = 0;
        for (int py = 0; py < 16; py++) {
            for (int pxl = 0; pxl < 16; pxl++) {
                int p = small.getPixel(pxl, py);
                if (Color.alpha(p) < 128) continue;
                Color.colorToHSV(p, hsv);
                double w = hsv[1] * hsv[2]; // favour vivid pixels over grey/black ones
                if (w < 0.05) continue;
                double a = Math.toRadians(hsv[0]); // average hue on the colour wheel
                x += Math.cos(a) * w;
                y += Math.sin(a) * w;
                sat += hsv[1] * w;
                weight += w;
            }
        }
        small.recycle();
        if (weight < 2) return TILE_DEFAULT;
        float hue = (float) ((Math.toDegrees(Math.atan2(y, x)) + 360) % 360);
        float s = (float) Math.max(0.45, Math.min(0.85, sat / weight));
        return Color.HSVToColor(new float[]{hue, s, 0.62f});
    }

    // ---------------------------------------------------------------- drawables

    /**
     * Rounded rectangle (a circle when the radius is half its size) with an optional ring around it,
     * like CSS {@code box-shadow: 0 0 0 Npx}. {@code slot} keeps room at the edges for the ring, so the
     * view doesn't have to change size when the ring appears. Can also be a dashed outline.
     */
    static final class Shape extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF inner = new RectF(), outer = new RectF();
        private final float radius, slot;
        private float ringWidth;
        private float stroke; // > 0: dashed outline instead of a fill

        Shape(int fillColor, float radius, float slot) {
            fill.setColor(fillColor);
            ring.setStyle(Paint.Style.STROKE);
            this.radius = radius;
            this.slot = slot;
        }

        Shape fill(int color) {
            fill.setColor(color);
            invalidateSelf();
            return this;
        }

        Shape ring(int color, float width) {
            ring.setColor(color);
            ringWidth = color == 0 ? 0 : width;
            ring.setStrokeWidth(ringWidth);
            invalidateSelf();
            return this;
        }

        Shape dashed(int color, float width, float dash, float gap) {
            stroke = width;
            fill.setColor(color);
            fill.setStyle(Paint.Style.STROKE);
            fill.setStrokeWidth(width);
            fill.setPathEffect(new DashPathEffect(new float[]{dash, gap}, 0));
            invalidateSelf();
            return this;
        }

        @Override public void draw(Canvas canvas) {
            inner.set(getBounds());
            inner.inset(slot, slot);
            if (ringWidth > 0) {
                outer.set(inner);
                outer.inset(-ringWidth / 2, -ringWidth / 2);
                canvas.drawRoundRect(outer, radius + ringWidth / 2, radius + ringWidth / 2, ring);
            }
            if (stroke > 0) inner.inset(stroke / 2, stroke / 2);
            if (fill.getColor() != 0) canvas.drawRoundRect(inner, radius, radius, fill);
        }

        /** The shadow (elevation) follows the shape itself, not the ring or its slot. */
        @Override public void getOutline(Outline o) {
            Rect b = getBounds();
            int s = Math.round(slot);
            o.setRoundRect(b.left + s, b.top + s, b.right - s, b.bottom - s, radius);
            o.setAlpha(1f);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
