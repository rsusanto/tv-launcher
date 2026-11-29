package com.rsusanto.tvlauncher;

import android.app.Activity;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * "All apps": every app in a 6-column grid; OK opens it, a long press pins or unpins it. The pinned
 * row is shown along the bottom, in home-screen order.
 */
final class AppDrawer {
    interface Host {
        List<String> pins();
        void savePins(List<String> pins);
        void launch(AppEntry e);
        void close();
    }

    private static final float TILE_W = 220, TILE_H = 124, RADIUS = 20;
    private static final float SLOT = 12; // ring (4) and badge overhang (10) fit inside
    private static final float FOCUS_SCALE = 1.08f;

    private final Activity a;
    private final Host host;
    private final FrameLayout root;
    private final FixedGrid grid;
    private final ScrollView scroll;
    private final TextView count, message;
    private final List<AppTile> slots = new ArrayList<>();
    private final List<Cell> cells = new ArrayList<>();
    private List<AppEntry> apps = new ArrayList<>();
    private boolean built; // the grid's cells exist; they're made on the first open, not at start-up

    private static final class Cell {
        AppEntry app;
        AppTile tile;
    }

    AppDrawer(Activity a, Host host) {
        this.a = a;
        this.host = host;
        root = new FrameLayout(a);
        root.setBackgroundColor(0xE00A0F16); // dims the wallpaper behind
        root.setClickable(true);
        root.setVisibility(View.GONE);

        // ---- header: back, title; clock and pin count on the right
        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.px(96), Ui.px(56), Ui.px(96), 0);
        header.setClipChildren(false);
        header.setClipToPadding(false);
        root.addView(header, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        ImageButton back = Ui.roundButton(a, R.drawable.ic_back, a.getString(R.string.drawer_back));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { AppDrawer.this.host.close(); }
        });
        header.addView(back);

        LinearLayout titles = new LinearLayout(a);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = Ui.px(28);
        header.addView(titles, tlp);
        TextView title = Ui.text(a, a.getString(R.string.drawer_title), 48, Ui.BOLD, Color.WHITE);
        Ui.letterSpacing(title, -1, 48);
        titles.addView(title);
        TextView sub = Ui.text(a, a.getString(R.string.drawer_hint), 22, Ui.MEDIUM, Ui.TEXT_SUB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.topMargin = Ui.px(8);
        titles.addView(sub, slp);

        LinearLayout right = new LinearLayout(a);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        header.addView(right);
        right.addView(Ui.clock(a, "HH:mm", "h:mm", 40, Ui.BOLD, Color.WHITE), new LinearLayout.LayoutParams(-2, -2));
        count = Ui.text(a, "", 22, Ui.SEMIBOLD, Ui.ACCENT);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.topMargin = Ui.px(6);
        right.addView(count, clp);

        // ---- the grid, scrolling between header and the pinned row
        int pad = Ui.px(24); // room for the focused tile to grow
        scroll = new ScrollView(a);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, pad, 0, pad);
        scroll.setVerticalScrollBarEnabled(false);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, -1);
        sp.topMargin = Ui.px(230 - SLOT) - pad;
        sp.bottomMargin = Ui.px(236);
        root.addView(scroll, sp);
        grid = new FixedGrid(a, 6, Ui.px(40 - 2 * SLOT), Ui.px(36 - SLOT)); // a label, not a slot, ends each cell
        scroll.addView(grid, new FrameLayout.LayoutParams(-1, -2));

        // ---- pinned row
        LinearLayout bottom = new LinearLayout(a);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        blp.bottomMargin = Ui.px(56);
        root.addView(bottom, blp);

        TextView caption = Ui.text(a, a.getString(R.string.drawer_pinned_caption), 18, Ui.BOLD, Ui.TEXT_CAPTION);
        Ui.letterSpacing(caption, 2, 18);
        bottom.addView(caption, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.topMargin = Ui.px(16);
        bottom.addView(row, rlp);
        for (int i = 0; i < HomeRow.SIZE; i++) {
            AppTile s = new AppTile(a, 120, 68, 14, 0);
            s.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s.totalWidth(), s.totalHeight());
            if (i > 0) lp.leftMargin = Ui.px(20);
            row.addView(s, lp);
            slots.add(s);
        }

        message = Ui.text(a, "", 20, Ui.MEDIUM, Ui.WARN);
        message.setMinHeight(Ui.px(28));
        message.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2);
        mlp.topMargin = Ui.px(16);
        bottom.addView(message, mlp);
    }

    View view() { return root; }

    boolean isOpen() { return root.getVisibility() == View.VISIBLE; }

    /** The app list changed: rebuilt now if the drawer is open, else on its next open. */
    void setApps(List<AppEntry> apps) {
        this.apps = new ArrayList<>(apps);
        release();
        if (isOpen()) {
            build();
            refresh();
        }
    }

    /** Lets go of the grid (a cell per app, with its banner) while the drawer is closed; the next open rebuilds it. */
    void release() {
        if (isOpen() || !built) return;
        grid.removeAllViews();
        cells.clear();
        for (AppTile s : slots) s.showEmpty(24); // the pinned row holds banners too
        built = false;
    }

    private void build() {
        grid.removeAllViews();
        cells.clear();
        for (AppEntry e : apps) grid.addView(cell(e));
        built = true;
    }

    void open() {
        message.setText("");
        if (!built) build();
        refresh();
        root.setVisibility(View.VISIBLE);
        scroll.scrollTo(0, 0);
        if (!cells.isEmpty()) cells.get(0).tile.requestFocus();
    }

    void hide() {
        root.setVisibility(View.GONE);
    }

    private View cell(final AppEntry e) {
        final Cell c = new Cell();
        c.app = e;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setClipChildren(false);

        final AppTile t = new AppTile(a, TILE_W, TILE_H, RADIUS, SLOT);
        c.tile = t;
        t.showApp(e, 36);
        t.setFocusable(true);
        t.setElevation(Ui.fpx(6));
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                look(c, has, host.pins());
                Ui.lift(t, has, FOCUS_SCALE, 0, Ui.fpx(12));
            }
        });
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.launch(e); }
        });
        t.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                toggle(e); // the ring, badge, count and pinned row show the result at once: no menu needed
                return true;
            }
        });
        box.addView(t, new LinearLayout.LayoutParams(t.totalWidth(), t.totalHeight()));

        TextView label = Ui.text(a, e.label, 20, Ui.SEMIBOLD, Ui.TEXT_SOFT);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // the tile says it
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(t.tileW, -2);
        llp.topMargin = Ui.px(12) - t.slot;
        box.addView(label, llp);

        cells.add(c);
        return box;
    }

    /** Pinned: accent ring, badge, full opacity. Focused: white ring (if not pinned), grown. */
    private void look(Cell c, boolean focused, List<String> pins) {
        boolean pinned = pins.contains(c.app.key());
        c.tile.ring(pinned ? Ui.ACCENT : focused ? Color.WHITE : 0, 4);
        c.tile.setPinBadge(pinned);
        c.tile.setAlpha(pinned || focused ? 1f : 0.8f);
        c.tile.setContentDescription(a.getString(pinned ? R.string.drawer_tile_pinned : R.string.drawer_tile_unpinned, c.app.label));
    }

    private void toggle(AppEntry e) {
        List<String> pins = host.pins();
        String key = e.key();
        if (pins.contains(key)) {
            pins.remove(key);
            message.setText("");
        } else if (pins.size() >= HomeRow.SIZE) {
            message.setText(R.string.drawer_full);
            return;
        } else {
            pins.add(key);
            message.setText("");
        }
        host.savePins(pins);
        refresh();
    }

    private void refresh() {
        List<String> pins = host.pins();
        for (Cell c : cells) look(c, c.tile.hasFocus(), pins);
        count.setText(a.getString(R.string.drawer_count, pins.size(), HomeRow.SIZE));
        for (int i = 0; i < slots.size(); i++) {
            AppEntry e = null;
            if (i < pins.size()) {
                for (AppEntry a : apps) if (a.key().equals(pins.get(i))) { e = a; break; }
            }
            if (e != null) slots.get(i).showApp(e, 24); else slots.get(i).showEmpty(24);
        }
    }
}
