package com.rsusanto.tvlauncher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * A rounded app tile: the app's TV banner, or its icon on a coloured card, or two letters.
 * The view is {@code slot} px bigger on every side than the tile itself, which leaves room for the
 * focus / pinned ring and the pin badge without the layout shifting when they appear.
 */
final class AppTile extends FrameLayout {
    final int tileW, tileH, slot;
    private final float radius;
    private final Ui.Shape bg, ringShape;
    private final FrameLayout face;
    private View badge;

    /** All sizes in design px. */
    AppTile(Context c, float w, float h, float radius, float slot) {
        super(c);
        tileW = Ui.px(w);
        tileH = Ui.px(h);
        this.slot = Ui.px(slot);
        this.radius = Ui.fpx(radius);
        bg = new Ui.Shape(Ui.TILE_DEFAULT, this.radius, this.slot);
        setBackground(bg);
        setPadding(this.slot, this.slot, this.slot, this.slot);
        setClipChildren(false);
        setClipToPadding(false); // the pin badge sits partly in the padding

        face = new FrameLayout(c);
        face.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), AppTile.this.radius);
            }
        });
        face.setClipToOutline(true);
        addView(face, new LayoutParams(tileW, tileH));

        // The ring is drawn over the face, overlapping its edge by a pixel: drawn behind it (in the
        // background), a scaled face could round a pixel short and leave a dark line inside the ring.
        ringShape = new Ui.Shape(0, this.radius - 1, this.slot + 1);
        View ringView = new View(c);
        ringView.setBackground(ringShape);
        LayoutParams rlp = new LayoutParams(totalWidth(), totalHeight());
        rlp.leftMargin = rlp.topMargin = -this.slot;
        addView(ringView, rlp);
    }

    int totalWidth() { return tileW + 2 * slot; }
    int totalHeight() { return tileH + 2 * slot; }

    void showApp(AppEntry e, float glyphSize) {
        face.removeAllViews();
        bg.fill(e.color);
        face.setBackground(new ColorDrawable(e.color));
        if (e.banner != null || e.icon != null) {
            ImageView img = new ImageView(getContext());
            img.setImageDrawable(copy(e.banner != null ? e.banner : e.icon));
            if (e.banner != null) {
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                face.addView(img, new LayoutParams(-1, -1));
            } else {
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int s = Math.round(tileH * 0.56f);
                face.addView(img, new LayoutParams(s, s, Gravity.CENTER));
            }
        } else {
            face.addView(glyph(e.glyph(), glyphSize, Color.WHITE), new LayoutParams(-2, -2, Gravity.CENTER));
        }
    }

    /** A drawable has one size and one view at a time; the same app shows on home and in the drawer. */
    private Drawable copy(Drawable d) {
        Drawable.ConstantState s = d.getConstantState();
        return s != null ? s.newDrawable(getResources()) : d;
    }

    /** Dashed slot with a plus sign: no app here yet. */
    void showEmpty(float plusSize) {
        face.removeAllViews();
        bg.fill(0);
        face.setBackground(new Ui.Shape(0, radius, 0).dashed(Ui.OUTLINE, Ui.fpx(2), Ui.fpx(10), Ui.fpx(8)));
        face.addView(glyph("+", plusSize, Ui.OUTLINE_TEXT), new LayoutParams(-2, -2, Gravity.CENTER));
    }

    private TextView glyph(String s, float size, int color) {
        TextView t = Ui.text(getContext(), s, size, Ui.EXTRABOLD, color);
        Ui.letterSpacing(t, -1, size);
        return t;
    }

    /**
     * Fades the tile. Its parts overlap (card, banner, ring), so a fade needs them flattened first: without a
     * layer, Android does that offscreen on every frame, for every faded tile. A hardware layer flattens it once
     * and keeps it until the tile changes. A tile at full opacity needs neither.
     */
    void fade(float alpha) {
        setAlpha(alpha);
        setLayerType(alpha < 1f ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE, null);
    }

    void ring(int color, float width) {
        ringShape.ring(color, Ui.fpx(width) + 1);
    }

    /** Accent badge with a pin, overlapping the tile's top-right corner by 10 px. */
    void setPinBadge(boolean show) {
        if (show && badge == null) {
            FrameLayout b = new FrameLayout(getContext());
            b.setBackground(new Ui.Shape(Ui.ACCENT, Ui.fpx(18), 0));
            ImageView pin = Ui.icon(getContext(), R.drawable.ic_pin, 18, Ui.BADGE_INK);
            b.addView(pin, new LayoutParams(Ui.px(18), Ui.px(18), Gravity.CENTER));
            LayoutParams lp = new LayoutParams(Ui.px(36), Ui.px(36), Gravity.TOP | Gravity.END);
            lp.topMargin = lp.rightMargin = -Ui.px(10);
            addView(b, lp);
            badge = b;
        }
        if (badge != null) badge.setVisibility(show ? VISIBLE : GONE);
    }
}
