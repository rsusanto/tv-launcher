package com.rsusanto.tvlauncher;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

/**
 * Home's row of five pinned apps along the bottom, with the focused app's name under it. OK opens the app (or
 * the drawer, on an empty slot); a long press offers move, unpin and app info.
 */
final class HomeRow {
    interface Host {
        List<String> pins();
        void savePins(List<String> pins);
        AppEntry app(String key); // null if it's not installed (or the app list isn't loaded yet)
        void launch(AppEntry e);
        void openAllApps();
    }

    static final int SIZE = 5;
    // tiles, in design px
    private static final float TILE_W = 220, TILE_H = 132, RADIUS = 24, RING = 5;
    private static final float FOCUS_SCALE = 1.12f, FOCUS_LIFT = 8;

    private final Activity a;
    private final Host host;
    private final LinearLayout root; // the row and the name under it
    private final LinearLayout row;
    private final TextView focusedName;
    private int lastFocus;

    HomeRow(Activity a, Host host) {
        this.a = a;
        this.host = host;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setClipChildren(false);

        row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        row.setClipChildren(false);
        root.addView(row, new LinearLayout.LayoutParams(-2, -2));

        focusedName = Ui.text(a, "", 26, Ui.SEMIBOLD, Color.WHITE);
        focusedName.setMinHeight(Ui.px(36));
        focusedName.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
        nlp.topMargin = Ui.px(28 - RING);
        root.addView(focusedName, nlp);
    }

    /** The row and the name under it, for home's bottom edge. */
    View view() { return root; }

    /** The tiles themselves: home's focus rules move between this and the header. */
    LinearLayout tiles() { return row; }

    /** The tile that had focus last, for coming back down from the header. */
    View lastFocused() { return row.getChildAt(Math.min(lastFocus, row.getChildCount() - 1)); }

    /** Rebuilds the five tiles from the pins and focuses the one that had focus. */
    void refresh() {
        row.removeAllViews();
        List<String> pins = host.pins();
        for (int i = 0; i < SIZE; i++) {
            AppEntry e = i < pins.size() ? host.app(pins.get(i)) : null;
            row.addView(tile(e, i));
        }
        lastFocused().requestFocus();
    }

    /** One tile: grows with an accent ring when focused. {@code e} null: an empty slot. */
    private View tile(final AppEntry e, final int index) {
        final AppTile t = new AppTile(a, TILE_W, TILE_H, RADIUS, RING);
        if (e != null) t.showApp(e, 44); else t.showEmpty(44);
        t.setFocusable(true);
        t.setContentDescription(e != null ? e.label : a.getString(R.string.home_empty_slot));
        t.setElevation(e != null ? Ui.fpx(12) : 0);
        if (e == null) t.setOutlineProvider(null); // see-through: a shadow would show inside it
        t.setAlpha(0.85f);
        t.setOnFocusChangeListener((v, has) -> {
            t.ring(has ? Ui.ACCENT : 0, RING);
            t.setAlpha(has ? 1f : 0.85f);
            Ui.lift(t, has, FOCUS_SCALE, Ui.fpx(FOCUS_LIFT), e != null ? Ui.fpx(12) : 0);
            if (has) {
                lastFocus = index;
                boolean jump = focusedName.getText().length() == 0; // coming from elsewhere: don't slide
                focusedName.setText(e != null ? e.label : a.getString(R.string.home_add_app));
                nameUnder(t, jump);
            } else {
                // Clear the name once focus has left the row (it may only be moving to the next tile).
                row.post(() -> { if (!row.hasFocus()) focusedName.setText(""); });
            }
        });
        t.setOnClickListener(v -> {
            if (e != null) host.launch(e); else host.openAllApps();
        });
        if (e != null) {
            t.setOnLongClickListener(v -> {
                showMenu(e);
                return true;
            });
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(t.totalWidth(), t.totalHeight());
        if (index > 0) lp.leftMargin = Ui.px(40 - 2 * RING);
        t.setLayoutParams(lp);
        return t;
    }

    /** Moves the app name (centred in its column) to sit under tile {@code t}, kept on screen. */
    private void nameUnder(final View t, final boolean jump) {
        if (t.isLayoutRequested() || root.getWidth() == 0) { // tiles just (re)built: place it once they're laid out
            t.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    t.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                    if (t.hasFocus()) nameUnder(t, true);
                }
            });
            return;
        }
        float half = root.getWidth() / 2f;
        float x = row.getLeft() + t.getLeft() + t.getWidth() / 2f - half;
        float room = half - focusedName.getPaint().measureText(focusedName.getText().toString()) / 2f - Ui.px(48);
        x = Math.max(-room, Math.min(room, x));
        focusedName.animate().cancel();
        if (jump) focusedName.setTranslationX(x);
        else focusedName.animate().translationX(x).setDuration(Ui.FOCUS_MS).start();
    }

    // ---------------------------------------------------------------- long press

    private void showMenu(final AppEntry e) {
        final String key = e.key();
        new Ui.Menu()
                .add(a.getString(R.string.pin_move_left), edit(pins -> {
                    int i = pins.indexOf(key);
                    if (i > 0) { Collections.swap(pins, i, i - 1); lastFocus = i - 1; }
                }))
                .add(a.getString(R.string.pin_move_right), edit(pins -> {
                    int i = pins.indexOf(key);
                    if (i >= 0 && i < pins.size() - 1) { Collections.swap(pins, i, i + 1); lastFocus = i + 1; }
                }))
                .add(a.getString(R.string.pin_unpin), edit(pins -> pins.remove(key)))
                .add(a.getString(R.string.pin_app_info), () -> Ui.tryStart(a,
                        new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + e.packageName()))))
                .show(a, e.label);
    }

    private interface PinChange {
        void apply(List<String> pins);
    }

    /** A menu action that changes the pins, then saves them and redraws the row. */
    private Runnable edit(final PinChange change) {
        return () -> {
            List<String> pins = host.pins();
            change.apply(pins);
            host.savePins(pins);
            refresh();
        };
    }
}
