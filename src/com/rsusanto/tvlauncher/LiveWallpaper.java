package com.rsusanto.tvlauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The home background: full-screen slides of the chosen set (solar system, places or films) that cross-fade
 * every minute, with the slide's title and a few lines of text on the left; or the drawn landscape,
 * which is this view's own background whenever no slide is up ("Default" chosen, first start offline,
 * the data not reachable). Between fades nothing moves, so nothing is redrawn: the TVs it runs on have
 * slow chips (a slow drift cost a whole CPU core). For the same reason every full-screen layer counts:
 * the landscape isn't drawn under a slide, and all the shading is one layer.
 */
final class LiveWallpaper extends FrameLayout {
    static final int SLIDE_SECONDS = 60;
    private static final long QUIET_MS = 15 * 1000L; // after a key press, wait this long before changing slide
    private long slideMs = SLIDE_SECONDS * 1000L;
    private static final long FADE_MS = 1000;

    private final Ambient ambient;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Wallpaper landscape;
    private final ImageView[] layers = new ImageView[2]; // layers[1] is drawn over layers[0]
    private int front; // index into layers
    private final View scrim;
    private final LinearLayout info, dots;
    private final TextView label, title, text, meta;
    private final int screenW, screenH;
    private List<Ambient.Slide> slides = new ArrayList<>();
    private int index = -1;
    private long lastKey;
    private boolean running;
    private boolean shown; // a slide is on screen (else the landscape is)
    private boolean infoWanted = true; // false while the app drawer is over it

    LiveWallpaper(Context c, Ambient ambient, Wallpaper landscape) {
        super(c);
        this.ambient = ambient;
        this.landscape = landscape;
        screenW = c.getResources().getDisplayMetrics().widthPixels;
        screenH = c.getResources().getDisplayMetrics().heightPixels;
        setBackground(landscape); // until a slide is up

        for (int i = 0; i < 2; i++) {
            ImageView v = new ImageView(c);
            v.setScaleType(ImageView.ScaleType.FIT_XY);
            v.setAlpha(0f);
            addView(v, new LayoutParams(-1, -1));
            layers[i] = v;
        }

        // Darkens the left (text), top (weather, clock) and bottom (apps) so they read on any image.
        scrim = new View(c);
        scrim.setBackground(new SlideArt.Scrim());
        addView(scrim, new LayoutParams(-1, -1));

        info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        LayoutParams ilp = new LayoutParams(Ui.px(1240), -2, Gravity.BOTTOM | Gravity.START); // about 65% of the width
        ilp.leftMargin = Ui.px(96);
        ilp.bottomMargin = Ui.px(372);
        addView(info, ilp);

        label = Ui.text(c, "", 20, Ui.BOLD, Ui.ACCENT);
        Ui.letterSpacing(label, 3, 20);
        info.addView(label, new LinearLayout.LayoutParams(-2, -2));
        title = Ui.text(c, "", 60, Ui.EXTRABOLD, Color.WHITE);
        Ui.letterSpacing(title, -1.5f, 60);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title, gap(14));
        text = Ui.text(c, "", 26, Ui.MEDIUM, Ui.TEXT_SOFT);
        text.setLineSpacing(0, 1.4f);
        text.setMaxLines(3);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxWidth(Ui.px(1000));
        info.addView(text, gap(14));
        meta = Ui.text(c, "", 22, Ui.SEMIBOLD, Ui.TEXT_DIM);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(meta, gap(14));
        dots = new LinearLayout(c);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        info.addView(dots, gap(26));
        updateOverlays();
    }

    private static LinearLayout.LayoutParams gap(float design) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = Ui.px(design);
        return lp;
    }

    // ---------------------------------------------------------------- control

    void setSlides(List<Ambient.Slide> list) {
        String current = index >= 0 && index < slides.size() ? key(slides.get(index)) : null;
        slides = new ArrayList<>(list);
        index = -1;
        for (int i = 0; current != null && i < slides.size(); i++) {
            if (key(slides.get(i)).equals(current)) index = i; // keep showing the same slide, updated
        }
        if (index >= 0) showInfo(slides.get(index)); // its text may have changed
        else if (running) advance();
    }

    private static String key(Ambient.Slide s) {
        return s.kind + "|" + s.title + "|" + s.image;
    }

    /** How long each slide stays: {@link #SLIDE_SECONDS} normally, shorter for testing (see MainActivity). */
    void setSlideSeconds(int seconds) {
        slideMs = seconds * 1000L;
        if (running && index >= 0) schedule(slideMs);
    }

    void start() {
        if (running) return;
        running = true;
        if (index < 0) advance(); else schedule(slideMs);
    }

    void stop() {
        running = false;
        ui.removeCallbacksAndMessages(null);
    }

    /** A key was pressed: don't change the picture under the user's eyes for a while. */
    void nudge() {
        lastKey = System.currentTimeMillis();
    }

    /** Hidden behind the app drawer (which dims everything), the text would only get in the way. */
    void setInfoVisible(boolean show) {
        infoWanted = show;
        updateOverlays();
    }

    /** The drawn landscape instead of slides ("Default" chosen): stops, and lets go of the pictures. */
    void showLandscape() {
        stop();
        index = -1;
        shown = false;
        for (ImageView v : layers) {
            v.animate().cancel();
            v.setImageDrawable(null);
            v.setAlpha(0f);
        }
        setBackground(landscape);
        updateOverlays();
    }

    /** Shading and text only over a slide: the landscape has its own fades and nothing to say. */
    private void updateOverlays() {
        scrim.setVisibility(shown ? VISIBLE : GONE);
        info.setVisibility(shown && infoWanted ? VISIBLE : INVISIBLE);
    }

    private void schedule(long delay) {
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, delay);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long quiet = System.currentTimeMillis() - lastKey;
            long hold = Math.min(QUIET_MS, slideMs);
            if (quiet < hold) schedule(hold - quiet);
            else advance();
        }
    };

    /** Loads the next slide's picture, then fades it in. */
    private void advance() {
        if (!running || slides.isEmpty()) return;
        final int next = (index + 1) % slides.size();
        final Ambient.Slide s = slides.get(next);
        // A whole slide is drawn at most screen-high, so only its height matters (1 = any width).
        ambient.loadImage(s.image, s.whole ? 1 : screenW, screenH, new Ambient.ImageCallback() {
            @Override public void onImage(Bitmap b) {
                if (!running) return;
                if (b == null) { // skip it this round
                    index = next;
                    if (slides.size() > 1) schedule(1000); else schedule(slideMs);
                    return;
                }
                if (s.whole) show(next, new SlideArt.Whole(b));
                else if ("space".equals(s.kind)) show(next, new SlideArt.Cover(b));
                else show(next, new SlideArt.Cover(b).dimmed()); // places, films: daylight photos
            }
        });
    }

    private void show(int i, Drawable art) {
        index = i;
        final ImageView old = layers[front];
        front = 1 - front;
        final ImageView now = layers[front];
        old.animate().cancel();
        now.animate().cancel();
        now.setImageDrawable(art);
        Runnable done = new Runnable() {
            @Override public void run() {
                old.setImageDrawable(null); // let its bitmap go
                old.setAlpha(0f);
                setBackground(null); // the landscape is covered now: don't draw it every frame
            }
        };
        // Cross-fade without reordering views: if the new picture's layer is on top (or nothing is up
        // yet), fade it in; if it's underneath, put it up and fade the old one out from over it.
        if (front == 1 || old.getAlpha() == 0f) {
            now.setAlpha(0f);
            now.animate().alpha(1f).setDuration(FADE_MS).withEndAction(done).start();
        } else {
            now.setAlpha(1f);
            old.animate().alpha(0f).setDuration(FADE_MS).withEndAction(done).start();
        }
        if (!shown) { // first slide: the shading fades in with it
            shown = true;
            updateOverlays();
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(FADE_MS).start();
        }
        showInfo(slides.get(i));
        schedule(slideMs);
    }

    private void showInfo(final Ambient.Slide s) {
        info.animate().cancel();
        info.animate().alpha(0f).setDuration(250).withEndAction(new Runnable() {
            @Override public void run() {
                label.setText(s.label);
                title.setText(s.title);
                text.setText(s.text);
                text.setVisibility(s.text.isEmpty() ? GONE : VISIBLE);
                meta.setText(s.meta);
                meta.setVisibility(s.meta.isEmpty() ? GONE : VISIBLE);
                buildDots();
                info.animate().alpha(1f).setDuration(400).start();
            }
        }).start();
    }

    private void buildDots() {
        dots.removeAllViews();
        if (slides.size() < 2) return;
        for (int i = 0; i < slides.size(); i++) {
            View d = new View(getContext());
            d.setBackground(new Ui.Shape(i == index ? Ui.ACCENT : 0x59FFFFFF, Ui.fpx(3), 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.px(i == index ? 40 : 12), Ui.px(6));
            if (i > 0) lp.leftMargin = Ui.px(8);
            dots.addView(d, lp);
        }
    }
}
