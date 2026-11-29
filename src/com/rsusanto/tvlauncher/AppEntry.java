package com.rsusanto.tvlauncher;

import android.content.ComponentName;
import android.graphics.drawable.Drawable;

import java.util.Locale;

final class AppEntry {
    final ComponentName component;
    final String label;
    /** The app's TV banner (320 × 180), or null: then its icon goes on a tile in {@link #color}. */
    final Drawable banner;
    final Drawable icon; // only loaded when there's no banner
    final int color;

    AppEntry(ComponentName component, String label, Drawable banner, Drawable icon) {
        this.component = component;
        this.label = label;
        this.banner = banner;
        this.icon = icon;
        this.color = banner != null ? 0xFF000000 : Ui.tileColor(icon);
    }

    String key() {
        return component.flattenToShortString();
    }

    String packageName() {
        return component.getPackageName();
    }

    /** Two letters for an app with neither banner nor icon, like the design's "YT" / "PV" tiles. */
    String glyph() {
        String[] words = label.trim().split("\\s+");
        String g;
        if (words.length >= 2 && !words[1].isEmpty()) g = words[0].substring(0, 1) + words[1].substring(0, 1);
        else g = words[0].length() >= 2 ? words[0].substring(0, 2) : words[0];
        return g.isEmpty() ? "?" : g.toUpperCase(Locale.ROOT);
    }
}
