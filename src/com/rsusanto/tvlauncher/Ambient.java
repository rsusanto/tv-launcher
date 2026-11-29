package com.rsusanto.tvlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The live wallpaper's slides for the chosen set: "space" (the solar system), "places" (places around
 * the world) or "films" (family-safe films). Each set is a pool of slides in a JSON file under data/ in
 * the GitHub repo this APK was built from (data_base, set by build.sh), refreshed daily by a GitHub
 * Action (tools/ambient/). The day's slides are picked from the pool by this TV's own date, so they
 * change at local midnight even while offline. The last pool is kept in prefs so slides show straight
 * away after a reboot, and images go into a small disk cache sized for this screen. It has its own
 * worker thread, so a slow image download doesn't hold up the weather or the app list. The pool is fetched with
 * its last ETag, so on a day the data hasn't changed GitHub answers 304 and nothing is downloaded.
 */
final class Ambient {
    interface Listener {
        void onSlidesChanged(List<Slide> slides);
    }

    /** One slide, as data/<set>.json describes it. */
    static final class Slide {
        String kind, label, title, text, meta, image;
        boolean whole; // a planet, moon or the Sun on black: shown whole, not cropped to fill the screen
    }

    static final long REFRESH_MS = 2 * 60 * 60 * 1000L; // the files change once a day
    static final String SPACE = "space", PLACES = "places", FILMS = "films";
    private static final int PER_DAY = 6;
    private static final String K_JSON = "ambient_json", K_AT = "ambient_at";
    private static final String K_ETAG = "ambient_etag"; // of the saved pool's file, for a conditional fetch
    private static final String TAG = "TvLauncher";
    private static final String K_SET = "ambient_set", K_JSON_SET = "ambient_json_set"; // chosen / saved pool's set
    private static final int MAX_CACHED_IMAGES = 12;

    private final Context c;
    private final SharedPreferences prefs;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui;
    private final String dataBase;
    private final Listener listener;
    private boolean fetching;
    private String pickedDay = ""; // the date the listener last got slides for

    Ambient(Context c, SharedPreferences prefs, Handler ui, String dataBase, Listener listener) {
        this.c = c;
        this.prefs = prefs;
        this.ui = ui;
        this.dataBase = Net.base(dataBase);
        this.listener = listener;
    }

    void shutdown() {
        bg.shutdownNow();
    }

    /** The chosen set: SPACE, PLACES or FILMS. */
    String set() { return prefs.getString(K_SET, SPACE); }

    /** Today's slides from the last pool fetched for the chosen set (possibly from before a reboot). */
    List<Slide> saved() {
        if (!set().equals(prefs.getString(K_JSON_SET, SPACE))) return new ArrayList<>();
        try {
            pickedDay = today();
            return pick(set(), parse(new JSONObject(prefs.getString(K_JSON, "{}"))), pickedDay);
        } catch (Exception ex) {
            return new ArrayList<>();
        }
    }

    /**
     * Every 2 hours, and straight away on a new day. On a new day the saved pool's next slides are
     * shown at once, before (or without) a fetch.
     */
    void refreshIfStale() {
        if (!pickedDay.isEmpty() && !pickedDay.equals(today())) {
            List<Slide> next = saved();
            if (!next.isEmpty()) listener.onSlidesChanged(next);
        }
        long at = prefs.getLong(K_AT, 0);
        boolean newDay = !Weather.dateOf(at).equals(today());
        if (System.currentTimeMillis() - at >= REFRESH_MS || newDay) refresh();
    }

    void refresh() {
        if (fetching) return;
        fetching = true;
        load(set(), null);
    }

    /**
     * Switches to another set. Nothing changes until its slides have arrived; if they can't be had
     * (offline, or a set with no file yet, like films before the TMDB key is set), {@code onFail} runs
     * and the old set stays.
     */
    void choose(String set, Runnable onFail) {
        load(set, onFail);
    }

    private void load(final String set, final Runnable onFail) {
        bg.execute(new Runnable() {
            @Override public void run() {
                List<Slide> pool = null;
                try {
                    // Send the saved pool's ETag (only if it's this set's): an unchanged file is a 304, no body.
                    String savedEtag = set.equals(prefs.getString(K_JSON_SET, null)) ? prefs.getString(K_ETAG, "") : "";
                    Net.Page page = Net.getIfChanged(dataBase + "/" + set + ".json", savedEtag);
                    boolean unchanged = page.body == null;
                    Log.i(TAG, "wallpaper data " + set + ": " + (unchanged ? "not modified (304)" : "downloaded"));
                    String json = unchanged ? prefs.getString(K_JSON, "{}") : page.body;
                    pool = parse(new JSONObject(json));
                    // Only the chosen set is saved: a switch (onFail set) makes it the chosen one, and a
                    // refresh of a set that was switched away from meanwhile is dropped.
                    boolean wanted = onFail != null || set.equals(set());
                    if (!pool.isEmpty() && wanted) {
                        SharedPreferences.Editor e = prefs.edit();
                        if (onFail != null) e.putString(K_SET, set);
                        e.putString(K_JSON_SET, set).putString(K_JSON, json)
                                .putString(K_ETAG, page.etag != null ? page.etag : "")
                                .putLong(K_AT, System.currentTimeMillis()).apply();
                    }
                } catch (Exception ignored) {
                    // offline, or no such file: keep showing the saved slides
                }
                final List<Slide> result = pool;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (onFail == null) fetching = false;
                        // A late answer for a set that's no longer chosen is dropped.
                        boolean ok = result != null && !result.isEmpty() && set.equals(set());
                        if (ok) {
                            pickedDay = today();
                            listener.onSlidesChanged(pick(set, result, pickedDay));
                        } else if (onFail != null) {
                            onFail.run();
                        }
                    }
                });
            }
        });
    }

    private static String today() { return Weather.dateOf(System.currentTimeMillis()); }

    /**
     * The day's slides: {@link #PER_DAY} of the pool, moving on by that many each day and wrapping round
     * (places: always the newest photo, then 5 of the rest). A pool that small is shown whole.
     */
    static List<Slide> pick(String set, List<Slide> pool, String day) {
        if (pool.size() <= PER_DAY) return pool;
        List<Slide> out = new ArrayList<>();
        if (PLACES.equals(set)) {
            out.add(pool.get(0));
            out.addAll(dailyPick(pool.subList(1, pool.size()), day, PER_DAY - 1));
        } else {
            out.addAll(dailyPick(pool, day, PER_DAY));
        }
        return out;
    }

    /** {@code count} items of the pool for a date (YYYY-MM-DD), the next {@code count} the day after. */
    static List<Slide> dailyPick(List<Slide> pool, String day, int count) {
        long n;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            n = f.parse(day).getTime() / 86400000L; // days since 1970
        } catch (Exception ex) {
            n = 0;
        }
        List<Slide> out = new ArrayList<>();
        for (int i = 0; i < Math.min(count, pool.size()); i++) {
            out.add(pool.get((int) ((n * count + i) % pool.size())));
        }
        return out;
    }

    private static List<Slide> parse(JSONObject d) {
        List<Slide> out = new ArrayList<>();
        JSONArray arr = d.optJSONArray("slides");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Slide s = new Slide();
            s.kind = o.optString("kind");
            s.label = o.optString("label");
            s.title = o.optString("title");
            s.text = o.optString("text");
            s.image = o.optString("image", null);
            s.whole = o.optBoolean("whole", false);
            JSONArray meta = o.optJSONArray("meta");
            StringBuilder m = new StringBuilder();
            for (int j = 0; meta != null && j < meta.length(); j++) {
                if (m.length() > 0) m.append("  ·  ");
                m.append(meta.optString(j));
            }
            s.meta = m.toString();
            if (s.image != null && s.image.startsWith("https://") && !s.title.isEmpty()) out.add(s);
        }
        return out;
    }

    // ---------------------------------------------------------------- images

    interface ImageCallback {
        void onImage(Bitmap b); // null if it couldn't be loaded
    }

    /** Loads an image (from the disk cache, or downloads it first), decoded no larger than needed. */
    void loadImage(final String url, final int maxW, final int maxH, final ImageCallback cb) {
        bg.execute(new Runnable() {
            @Override public void run() {
                Bitmap b = null;
                try {
                    File f = cacheFile(url);
                    if (!f.exists()) download(url, f);
                    //noinspection ResultOfMethodCallIgnored
                    else f.setLastModified(System.currentTimeMillis()); // shown again: keep it over older ones
                    b = decode(f, maxW, maxH);
                } catch (Exception ignored) {}
                final Bitmap result = b;
                ui.post(new Runnable() {
                    @Override public void run() { cb.onImage(result); }
                });
            }
        });
    }

    private File cacheFile(String url) throws Exception {
        File dir = new File(c.getCacheDir(), "ambient");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no cache dir");
        byte[] h = MessageDigest.getInstance("SHA-1").digest(url.getBytes("UTF-8"));
        StringBuilder name = new StringBuilder();
        for (byte x : h) name.append(String.format(Locale.US, "%02x", x));
        return new File(dir, name + ".img");
    }

    private void download(String url, File to) throws IOException {
        File tmp = new File(to.getPath() + ".part");
        FileOutputStream out = new FileOutputStream(tmp);
        boolean ok = false;
        try {
            Net.fetch(url, out);
            ok = true;
        } finally {
            out.close();
            //noinspection ResultOfMethodCallIgnored
            if (!ok) tmp.delete(); // a half download must not count toward the cache's images
        }
        if (!tmp.renameTo(to)) throw new IOException("rename failed");
        trimCache(to.getParentFile());
    }

    /** Keeps the most recently shown few images; slides change daily, so older ones won't come back. */
    private static void trimCache(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_CACHED_IMAGES) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); }
        });
        for (int i = MAX_CACHED_IMAGES; i < files.length; i++) //noinspection ResultOfMethodCallIgnored
            files[i].delete();
    }

    private static Bitmap decode(File f, int maxW, int maxH) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0) {
            //noinspection ResultOfMethodCallIgnored
            f.delete(); // not an image: fetch again next time
            return null;
        }
        int sample = 1;
        while (o.outWidth / (sample * 2) >= maxW && o.outHeight / (sample * 2) >= maxH) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = Bitmap.Config.RGB_565; // half the memory of ARGB; photos look the same on a TV
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), d);
        if (b == null) return null;
        // inSampleSize only halves, so a big picture can still be twice the screen: shrink it to what's
        // drawn (cover crop, or a whole slide's screen height), plus a little margin.
        float scale = Math.max(maxW / (float) b.getWidth(), maxH / (float) b.getHeight()) * 1.15f;
        if (scale < 0.85f) {
            Bitmap small = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * scale),
                    Math.round(b.getHeight() * scale), true);
            if (small != b) b.recycle();
            b = small;
        }
        return b;
    }
}
