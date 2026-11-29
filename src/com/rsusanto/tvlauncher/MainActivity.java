package com.rsusanto.tvlauncher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A small, dependency-free Android TV home screen: wallpaper, weather and clock, and one row of
 * five pinned apps, all driven by the remote's D-pad.
 */
public class MainActivity extends Activity implements Header.Actions, AppDrawer.Host {

    static final int MAX_PINS = 5;
    private static final String PREFS = "tvlauncher";
    private static final String KEY_PINS = "pins";
    private static final String KEY_FIRST_RUN_DONE = "first_run_done";
    private static final String KEY_LIVE = "live_wallpaper"; // true: slides; false: "Default", the drawn Dusk lake
    /**
     * Testing only, no UI: how long each live wallpaper slide stays, in seconds. Set it over adb, it's kept
     * until cleared (0 or less: back to the normal minute):
     *   adb shell am start -n com.rsusanto.tvlauncher/.MainActivity --ei slide_seconds 5
     *   adb shell am start -n com.rsusanto.tvlauncher/.MainActivity --ei slide_seconds 0
     */
    private static final String EXTRA_SLIDE_SECONDS = "slide_seconds";
    private static final String KEY_SLIDE_SECONDS = "debug_slide_seconds";

    /** Pinned on first run, in this order, if installed. */
    private static final String[] DEFAULT_PINS = {
            "com.google.android.youtube.tv",
            "com.amazon.amazonvideo.livingroom",
            "com.disney.disneyplus",
            "org.jellyfin.androidtv",
            "com.netflix.ninja",
            "com.spotify.tv.android",
            "com.google.android.youtube.tvkids",
            "org.videolan.vlc",
    };

    // home row tiles, in design px
    private static final float TILE_W = 220, TILE_H = 132, RADIUS = 24, RING = 5;
    private static final float FOCUS_SCALE = 1.12f, FOCUS_LIFT = 8;
    /** Package changes often come in bursts (store updates): reload once they settle. */
    private static final long RELOAD_DELAY_MS = 500;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    private PackageManager pm;
    private SharedPreferences prefs;
    private boolean destroyed;
    private boolean resumed; // the slideshow only runs while home is on screen

    private final Map<String, AppEntry> appsByKey = new HashMap<>();
    private final List<AppEntry> allApps = new ArrayList<>();

    private Wallpaper wallpaper;
    private View home;
    private Header header;
    private LinearLayout homeRow;
    private TextView focusedName; // under the focused home tile
    private LinearLayout bottom; // the home row and the name under it
    private AppDrawer drawer;
    private Weather weather;
    private DeviceLocation location;
    private Ambient ambient;
    private Updater updater;
    private LiveWallpaper live;
    private int lastFocus;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pm = getPackageManager();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        Ui.init(this);

        location = new DeviceLocation(this, prefs, bg, ui, new DeviceLocation.Listener() {
            @Override public void onLocationChanged() {
                if (destroyed || weather.isManual()) return;
                weather.refresh();
            }

            @Override public void onPlaceChanged() {
                if (!destroyed) header.showWeather(weather);
            }
        });
        weather = new Weather(prefs, bg, ui, location, new Weather.Listener() {
            @Override public void onWeatherChanged() {
                if (destroyed) return;
                header.showWeather(weather);
            }
        });
        updater = new Updater(this, bg, ui, getString(R.string.repo));
        ambient = new Ambient(this, prefs, ui, getString(R.string.data_base), new Ambient.Listener() {
            @Override public void onSlidesChanged(List<Ambient.Slide> slides) {
                if (destroyed) return;
                live.setSlides(slides);
                if (isLive() && resumed) live.start(); // e.g. just switched from "Default"
            }
        });

        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        wallpaper = new Wallpaper();
        live = new LiveWallpaper(this, ambient, wallpaper);
        applySlideSeconds(getIntent());
        live.setSlides(ambient.saved());
        root.addView(live, new FrameLayout.LayoutParams(-1, -1)); // behind home: the slides, or the landscape
        home = buildHome();
        root.addView(home, new FrameLayout.LayoutParams(-1, -1));
        drawer = new AppDrawer(this, this);
        root.addView(drawer.view(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        header.setOverlayHost(root);

        header.showWeather(weather);
        header.showNetwork(networkType());
        refreshHome();

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        Ui.registerPrivate(this, packageReceiver, f);
        Ui.registerPrivate(this, networkReceiver, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));

        loadApps();
        if (!location.hasPermission()) location.requestPermission(this);
    }

    /** The TV switched output resolution (e.g. 720p to 1080p): rebuild home at the new scale. */
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (Ui.scaleChanged(this)) recreate();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == DeviceLocation.REQUEST_CODE) location.refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        header.showNetwork(networkType()); // a change while asleep may not have been announced
        if (!weather.isManual() && (!location.has() || location.isStale())) location.refresh();
        weather.refreshIfStale();
        if (isLive()) {
            live.start();
            ambient.refreshIfStale();
        }
        ui.postDelayed(weatherTick, Weather.REFRESH_MS);
        scheduleMidnight();
    }

    @Override
    protected void onPause() {
        resumed = false;
        live.stop();
        ui.removeCallbacks(weatherTick);
        ui.removeCallbacks(midnightTick);
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applySlideSeconds(intent);
        // Home pressed while already home: close whatever is open.
        header.dismissMenu();
        if (drawer.isOpen()) close();
    }

    /** The testing slide interval: takes a new one from {@code intent} if it has one, then applies it. */
    private void applySlideSeconds(Intent intent) {
        if (intent != null && intent.hasExtra(EXTRA_SLIDE_SECONDS)) {
            int sec = intent.getIntExtra(EXTRA_SLIDE_SECONDS, 0);
            if (sec > 0) prefs.edit().putInt(KEY_SLIDE_SECONDS, Math.max(3, sec)).apply();
            else prefs.edit().remove(KEY_SLIDE_SECONDS).apply();
        }
        live.setSlideSeconds(prefs.getInt(KEY_SLIDE_SECONDS, LiveWallpaper.SLIDE_SECONDS));
    }

    @Override
    public void onBackPressed() {
        if (header.isMenuOpen()) header.dismissMenu();
        else if (drawer.isOpen()) close();
        // otherwise: a launcher has nowhere to go back to
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        live.nudge(); // someone is using the remote: hold the current slide
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU && !drawer.isOpen()) {
            if (header.isMenuOpen()) header.dismissMenu(); else header.openMenu();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /** Home is out of sight (an app is open): the drawer's grid is the biggest thing to let go of. */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN && !drawer.isOpen()) drawer.release();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        try { unregisterReceiver(packageReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(networkReceiver); } catch (Exception ignored) {}
        ui.removeCallbacksAndMessages(null);
        location.stop();
        updater.release();
        ambient.shutdown();
        bg.shutdownNow();
        super.onDestroy();
    }

    private final Runnable weatherTick = new Runnable() {
        @Override public void run() {
            if (!weather.isManual() && location.isStale()) location.refresh(); // once a day; refreshes weather too
            weather.refresh();
            if (isLive()) ambient.refreshIfStale(); // every 2 hours
            ui.postDelayed(this, Weather.REFRESH_MS);
        }
    };

    /** A new day: today's forecast and today's slides, a minute after local midnight. */
    private final Runnable midnightTick = new Runnable() {
        @Override public void run() {
            header.showWeather(weather); // yesterday's low / high no longer counts
            weather.refresh();
            if (isLive()) ambient.refreshIfStale(); // shows the day's slides, then fetches
            scheduleMidnight();
        }
    };

    private void scheduleMidnight() {
        Calendar next = Calendar.getInstance();
        next.add(Calendar.DAY_OF_MONTH, 1);
        next.set(Calendar.HOUR_OF_DAY, 0);
        next.set(Calendar.MINUTE, 1);
        next.set(Calendar.SECOND, 0);
        ui.removeCallbacks(midnightTick);
        ui.postDelayed(midnightTick, next.getTimeInMillis() - System.currentTimeMillis());
    }

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            ui.removeCallbacks(reloadApps);
            ui.postDelayed(reloadApps, RELOAD_DELAY_MS);
        }
    };

    private final Runnable reloadApps = new Runnable() {
        @Override public void run() { loadApps(); }
    };

    private final BroadcastReceiver networkReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int type = networkType();
            header.showNetwork(type);
            if (type != Header.NET_NONE && !weather.hasReading()) weather.refresh();
        }
    };

    private int networkType() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        NetworkInfo n = cm == null ? null : cm.getActiveNetworkInfo();
        // BLOCKED: connected, but this app was briefly cut off (e.g. while the TV wakes from sleep)
        if (n == null || !(n.isConnected() || n.getDetailedState() == NetworkInfo.DetailedState.BLOCKED)) {
            return Header.NET_NONE;
        }
        return n.getType() == ConnectivityManager.TYPE_ETHERNET ? Header.NET_ETHERNET : Header.NET_WIFI;
    }

    // ---------------------------------------------------------------- home

    private View buildHome() {
        FrameLayout h = new FrameLayout(this) {
            @Override public View focusSearch(View focused, int direction) {
                View next = homeFocusSearch(this, focused, direction);
                return next != null ? next : super.focusSearch(focused, direction);
            }
        };
        h.setClipChildren(false);

        header = new Header(this, this);
        h.addView(header.view(), new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setClipChildren(false);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        blp.bottomMargin = Ui.px(96);
        h.addView(bottom, blp);

        homeRow = new LinearLayout(this);
        homeRow.setOrientation(LinearLayout.HORIZONTAL);
        homeRow.setGravity(Gravity.BOTTOM);
        homeRow.setClipChildren(false);
        bottom.addView(homeRow, new LinearLayout.LayoutParams(-2, -2));

        focusedName = Ui.text(this, "", 26, Ui.SEMIBOLD, Color.WHITE);
        focusedName.setMinHeight(Ui.px(36));
        focusedName.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
        nlp.topMargin = Ui.px(28 - RING);
        bottom.addView(focusedName, nlp);
        return h;
    }

    /**
     * Home has two rows, the header (weather, network, settings) and the pinned apps. Left / right cycle
     * within the row, wrapping round at the ends; up / down always switch to the other row (either key,
     * from either row). Null: not a home row, let Android decide.
     */
    private View homeFocusSearch(ViewGroup home, View focused, int direction) {
        ViewGroup top = (ViewGroup) header.view();
        ViewGroup row = within(focused, homeRow) ? homeRow : within(focused, top) ? top : null;
        if (row == null) return null;
        if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
            List<View> items = row.getFocusables(View.FOCUS_FORWARD);
            int i = items.indexOf(focused);
            if (i < 0 || items.isEmpty()) return null;
            int n = items.size();
            return items.get((i + (direction == View.FOCUS_RIGHT ? 1 : n - 1)) % n);
        }
        if (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN) {
            ViewGroup other = row == homeRow ? top : homeRow;
            // The nearest item in the other row: look the natural way first (up from the apps, down from
            // the header), else the other way (the "wrap" key) and take what that finds.
            int natural = row == homeRow ? View.FOCUS_UP : View.FOCUS_DOWN;
            View next = FocusFinder.getInstance().findNextFocus(home, focused, natural);
            if (next != null && within(next, other)) return next;
            if (other == homeRow) return homeRow.getChildAt(Math.min(lastFocus, homeRow.getChildCount() - 1));
            List<View> items = other.getFocusables(View.FOCUS_FORWARD);
            return items.isEmpty() ? focused : items.get(0);
        }
        return null;
    }

    /** Moves the app name (centred in its column) to sit under tile {@code t}, kept on screen. */
    private void nameUnder(final View t, final boolean jump) {
        if (t.isLayoutRequested() || bottom.getWidth() == 0) { // tiles just (re)built: place it once they're laid out
            t.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    t.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                    if (t.hasFocus()) nameUnder(t, true);
                }
            });
            return;
        }
        float half = bottom.getWidth() / 2f;
        float x = homeRow.getLeft() + t.getLeft() + t.getWidth() / 2f - half;
        float room = half - focusedName.getPaint().measureText(focusedName.getText().toString()) / 2f - Ui.px(48);
        x = Math.max(-room, Math.min(room, x));
        focusedName.animate().cancel();
        if (jump) focusedName.setTranslationX(x);
        else focusedName.animate().translationX(x).setDuration(Ui.FOCUS_MS).start();
    }

    private static boolean within(View v, ViewGroup g) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == g) return true;
        return false;
    }

    private void refreshHome() {
        homeRow.removeAllViews();
        List<String> pins = pins();
        for (int i = 0; i < MAX_PINS; i++) {
            AppEntry e = i < pins.size() ? appsByKey.get(pins.get(i)) : null;
            homeRow.addView(homeTile(e, i));
        }
        homeRow.getChildAt(Math.min(lastFocus, MAX_PINS - 1)).requestFocus();
    }

    /** One of the five home tiles: grows with an accent ring when focused. {@code e} null: empty slot. */
    private View homeTile(final AppEntry e, final int index) {
        final AppTile t = new AppTile(this, TILE_W, TILE_H, RADIUS, RING);
        if (e != null) t.showApp(e, 44); else t.showEmpty(44);
        t.setFocusable(true);
        t.setContentDescription(e != null ? e.label : "Empty slot: add an app");
        t.setElevation(e != null ? Ui.fpx(12) : 0);
        if (e == null) t.setOutlineProvider(null); // see-through: a shadow would show inside it
        t.setAlpha(0.85f);
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                t.ring(has ? Ui.ACCENT : 0, RING);
                t.setAlpha(has ? 1f : 0.85f);
                Ui.lift(t, has, FOCUS_SCALE, Ui.fpx(FOCUS_LIFT), e != null ? Ui.fpx(12) : 0);
                if (has) {
                    lastFocus = index;
                    boolean jump = focusedName.getText().length() == 0; // coming from elsewhere: don't slide
                    focusedName.setText(e != null ? e.label : "Add an app");
                    nameUnder(t, jump);
                } else {
                    // Clear the name once focus has left the row (it may only be moving to the next tile).
                    ui.post(new Runnable() {
                        @Override public void run() { if (!homeRow.hasFocus()) focusedName.setText(""); }
                    });
                }
            }
        });
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (e != null) launch(e); else openAllApps();
            }
        });
        if (e != null) {
            t.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    showPinnedMenu(e);
                    return true;
                }
            });
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(t.totalWidth(), t.totalHeight());
        if (index > 0) lp.leftMargin = Ui.px(40 - 2 * RING);
        t.setLayoutParams(lp);
        return t;
    }

    // ---------------------------------------------------------------- apps

    /**
     * Lists apps off the UI thread: TV apps first (with their banners), then phone apps that have no
     * TV entry, one entry per package.
     */
    private void loadApps() {
        bg.execute(new Runnable() {
            @Override public void run() {
                Map<String, ResolveInfo> byPkg = new LinkedHashMap<>();
                String[] categories = {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER};
                for (String cat : categories) {
                    Intent i = new Intent(Intent.ACTION_MAIN).addCategory(cat);
                    for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
                        if (ri.activityInfo == null) continue;
                        String pkg = ri.activityInfo.packageName;
                        if (getPackageName().equals(pkg) || byPkg.containsKey(pkg)) continue;
                        byPkg.put(pkg, ri);
                    }
                }
                final List<AppEntry> list = new ArrayList<>();
                for (ResolveInfo ri : byPkg.values()) {
                    ComponentName cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                    CharSequence label = ri.loadLabel(pm);
                    Drawable banner = ri.activityInfo.loadBanner(pm);
                    Drawable icon = banner == null ? ri.loadIcon(pm) : null;
                    list.add(new AppEntry(cn, label == null ? cn.getPackageName() : label.toString(), banner, icon));
                }
                final Collator col = Collator.getInstance();
                Collections.sort(list, new Comparator<AppEntry>() {
                    @Override public int compare(AppEntry a, AppEntry b) { return col.compare(a.label, b.label); }
                });
                ui.post(new Runnable() {
                    @Override public void run() { if (!destroyed) onAppsLoaded(list); }
                });
            }
        });
    }

    private void onAppsLoaded(List<AppEntry> list) {
        allApps.clear();
        allApps.addAll(list);
        appsByKey.clear();
        for (AppEntry e : list) appsByKey.put(e.key(), e);

        if (!prefs.getBoolean(KEY_FIRST_RUN_DONE, false)) {
            List<String> pins = new ArrayList<>();
            for (String pkg : DEFAULT_PINS) {
                for (AppEntry e : list) {
                    if (pins.size() < MAX_PINS && e.packageName().equals(pkg)) { pins.add(e.key()); break; }
                }
            }
            savePins(pins);
            prefs.edit().putBoolean(KEY_FIRST_RUN_DONE, true).apply();
        }

        drawer.setApps(allApps);
        if (!drawer.isOpen()) refreshHome();
    }

    /** Pins that are still installed (uninstalled ones are dropped once the app list is known). */
    @Override public List<String> pins() {
        List<String> out = new ArrayList<>();
        String s = prefs.getString(KEY_PINS, "");
        if (s.isEmpty()) return out;
        for (String k : s.split("\\|")) {
            if (k.isEmpty() || (!appsByKey.isEmpty() && !appsByKey.containsKey(k))) continue;
            out.add(k);
            if (out.size() == MAX_PINS) break;
        }
        return out;
    }

    @Override public void savePins(List<String> pins) {
        prefs.edit().putString(KEY_PINS, TextUtils.join("|", pins)).apply();
    }

    @Override public void launch(AppEntry e) {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.setComponent(e.component);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (Exception ex) {
            Ui.toast(this, "Can't open " + e.label);
        }
    }

    // ---------------------------------------------------------------- drawer

    @Override public void openAllApps() {
        header.dismissMenu();
        home.setVisibility(View.INVISIBLE);
        live.setInfoVisible(false);
        drawer.open();
    }

    @Override public void close() {
        drawer.hide();
        home.setVisibility(View.VISIBLE);
        live.setInfoVisible(true);
        refreshHome();
    }

    // ---------------------------------------------------------------- menus

    /** Long-press on a home tile. */
    private void showPinnedMenu(final AppEntry e) {
        final String key = e.key();
        new Ui.Menu()
                .add("Move left", new PinEdit() {
                    @Override void edit(List<String> pins) {
                        int idx = pins.indexOf(key);
                        if (idx > 0) { Collections.swap(pins, idx, idx - 1); lastFocus = idx - 1; }
                    }
                })
                .add("Move right", new PinEdit() {
                    @Override void edit(List<String> pins) {
                        int idx = pins.indexOf(key);
                        if (idx >= 0 && idx < pins.size() - 1) { Collections.swap(pins, idx, idx + 1); lastFocus = idx + 1; }
                    }
                })
                .add("Unpin", new PinEdit() {
                    @Override void edit(List<String> pins) { pins.remove(key); }
                })
                .add("App info", new Runnable() {
                    @Override public void run() {
                        Ui.tryStart(MainActivity.this, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + e.packageName())));
                    }
                })
                .show(this, e.label);
    }

    /** Applies a change to the current pins, then saves them and redraws home. */
    private abstract class PinEdit implements Runnable {
        @Override public final void run() {
            List<String> pins = pins();
            edit(pins);
            savePins(pins);
            refreshHome();
        }

        abstract void edit(List<String> pins);
    }

    private boolean isLive() {
        return prefs.getBoolean(KEY_LIVE, false); // "Default" until a live set is picked
    }

    /** "Default" (the drawn dusk lake, also shown behind a live set until it has slides) or a live set. */
    @Override public void changeWallpaper() {
        final boolean slides = isLive();
        Ui.Menu m = new Ui.Menu();
        m.add("Default" + (!slides ? "  ✓" : ""), new Runnable() {
            @Override public void run() {
                prefs.edit().putBoolean(KEY_LIVE, false).apply();
                live.showLandscape();
            }
        });
        String[][] sets = {
                {Ambient.SPACE, "Live: the solar system"},
                {Ambient.PLACES, "Live: places around the world"},
                {Ambient.FILMS, "Live: films"},
        };
        for (final String[] set : sets) {
            boolean on = slides && set[0].equals(ambient.set());
            m.add(set[1] + (on ? "  ✓" : ""), new Runnable() {
                @Override public void run() { chooseLiveSet(set[0], set[1]); }
            });
        }
        m.show(this, "Wallpaper");
    }

    /** Switches the slideshow to another set once its slides have arrived; the current ones stay till then. */
    private void chooseLiveSet(final String set, final String name) {
        final boolean wasLive = isLive();
        prefs.edit().putBoolean(KEY_LIVE, true).apply(); // the slideshow starts when the set's slides arrive
        ambient.choose(set, new Runnable() {
            @Override public void run() {
                if (destroyed) return;
                String what = name.replace("Live: ", "");
                Ui.toast(MainActivity.this, Character.toUpperCase(what.charAt(0)) + what.substring(1)
                        + " isn't available right now");
                if (!wasLive) {
                    prefs.edit().putBoolean(KEY_LIVE, false).apply();
                    live.showLandscape();
                }
            }
        });
    }

    @Override public void checkForUpdates() {
        updater.check();
    }

    @Override public void openTvSettings() {
        Ui.tryStart(this, new Intent(Settings.ACTION_SETTINGS));
    }

    @Override public void openNetworkSettings() {
        if (!Ui.tryStart(this, new Intent(Settings.ACTION_WIFI_SETTINGS)))
            Ui.tryStart(this, new Intent(Settings.ACTION_SETTINGS));
    }

    /** OK on the weather: use this TV's location, or pick a city by name. */
    @Override public void editCity() {
        new Ui.Menu()
                .add("Use this TV's location" + (weather.isManual() ? "" : "  ✓"), new Runnable() {
                    @Override public void run() {
                        if (!location.hasPermission()) {
                            location.requestPermission(MainActivity.this);
                            Ui.toast(MainActivity.this, "Allow location access to use it");
                        } else {
                            location.refresh();
                        }
                        weather.useDeviceLocation();
                    }
                })
                .add("Choose a city…" + (weather.isManual() ? "  ✓ " + weather.place() : ""), new Runnable() {
                    @Override public void run() { chooseCity(); }
                })
                .show(this, "Weather location");
    }

    private void chooseCity() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setText(weather.isManual() ? weather.place() : "");
        input.setSelectAllOnFocus(true);
        FrameLayout box = new FrameLayout(this);
        int p = Ui.px(40);
        box.setPadding(p, Ui.px(8), p, 0);
        box.addView(input);
        Ui.dialog(this)
                .setTitle("Weather location")
                .setMessage("City name, e.g. Sydney or Amsterdam")
                .setView(box)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final String q = input.getText().toString().trim();
                        if (q.isEmpty()) return;
                        weather.setCity(q, new Runnable() {
                            @Override public void run() { Ui.toast(MainActivity.this, "Couldn't find “" + q + "”"); }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
