package com.rsusanto.tvlauncher;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/**
 * Where the TV is, from Android's own location service: TVs have no GPS, but the network provider
 * (Google's Wi-Fi positioning) is usually good to tens of metres. A TV doesn't move, so one fix a day
 * is plenty; the last one is kept in prefs with its place name (e.g. "Amsterdam").
 */
final class DeviceLocation {
    interface Listener {
        void onLocationChanged(); // new coordinates: fetch the weather for them
        void onPlaceChanged();    // only its name (looked up after the fix): just redraw it
    }

    static final int REQUEST_CODE = 41;
    static final long MAX_AGE_MS = 24 * 60 * 60 * 1000L;
    private static final long FIX_TIMEOUT_MS = 60 * 1000L;
    private static final String K_LAT = "loc_lat", K_LON = "loc_lon", K_AT = "loc_at", K_PLACE = "loc_place";
    private static final String[] PLACE_PREFIXES = {"Kecamatan ", "Kabupaten ", "Kota ", "Kelurahan ", "Desa "};

    private final Context c;
    private final SharedPreferences prefs;
    private final ExecutorService bg;
    private final Handler ui;
    private final Listener listener;
    private LocationListener pending;
    private Runnable timeout; // gives up on a fix that doesn't come

    DeviceLocation(Context c, SharedPreferences prefs, ExecutorService bg, Handler ui, Listener listener) {
        this.c = c;
        this.prefs = prefs;
        this.bg = bg;
        this.ui = ui;
        this.listener = listener;
    }

    boolean has() { return prefs.contains(K_LAT); }
    double lat() { return Double.parseDouble(prefs.getString(K_LAT, "0")); }
    double lon() { return Double.parseDouble(prefs.getString(K_LON, "0")); }
    String place() { return prefs.getString(K_PLACE, ""); }
    boolean isStale() { return System.currentTimeMillis() - prefs.getLong(K_AT, 0) > MAX_AGE_MS; }

    /** Coarse is all it needs: only the network provider is used (a town-level fix is plenty for weather). */
    boolean hasPermission() {
        return Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Asks once; the answer comes back through the activity's onRequestPermissionsResult. */
    void requestPermission(Activity a) {
        if (Build.VERSION.SDK_INT >= 23 && !hasPermission()) {
            a.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_CODE);
        }
    }

    /** Takes a recent fix the system already has, else asks the network provider for a new one. */
    void refresh() {
        if (!hasPermission() || pending != null) return;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        try {
            Location best = null;
            for (String p : lm.getProviders(true)) {
                Location l;
                try {
                    l = lm.getLastKnownLocation(p);
                } catch (SecurityException ex) {
                    continue; // a provider that needs fine location (GPS): the others still count
                }
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
            if (best != null && System.currentTimeMillis() - best.getTime() < 15 * 60 * 1000L) {
                save(best);
                return;
            }
            if (!lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                if (best != null) save(best); // an older fix still beats none
                return;
            }
            final Location fallback = best;
            pending = new LocationListener() {
                @Override public void onLocationChanged(Location l) { done(); save(l); }
                @Override public void onStatusChanged(String p, int s, Bundle b) {}
                @Override public void onProviderEnabled(String p) {}
                @Override public void onProviderDisabled(String p) {}
            };
            lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, pending, Looper.getMainLooper());
            timeout = new Runnable() {
                @Override public void run() {
                    if (pending == null) return; // already answered
                    done();
                    if (fallback != null) save(fallback);
                }
            };
            ui.postDelayed(timeout, FIX_TIMEOUT_MS);
        } catch (SecurityException | IllegalArgumentException ex) {
            pending = null; // permission withdrawn, or no network provider on this TV
        }
    }

    private void done() {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm != null && pending != null) {
            try { lm.removeUpdates(pending); } catch (SecurityException ignored) {}
        }
        pending = null;
    }

    void stop() {
        if (timeout != null) ui.removeCallbacks(timeout);
        done();
    }

    /** Keeps the fix and looks up its place name off the UI thread, then tells the listener. */
    private void save(final Location l) {
        prefs.edit()
                .putString(K_LAT, Double.toString(l.getLatitude()))
                .putString(K_LON, Double.toString(l.getLongitude()))
                .putLong(K_AT, System.currentTimeMillis())
                .apply();
        listener.onLocationChanged();
        if (!Geocoder.isPresent()) return;
        bg.execute(new Runnable() {
            @Override public void run() {
                final String name = placeName(l);
                if (name.isEmpty()) return;
                ui.post(new Runnable() {
                    @Override public void run() {
                        prefs.edit().putString(K_PLACE, name).apply();
                        listener.onPlaceChanged();
                    }
                });
            }
        });
    }

    /** The district (kecamatan) or town, without its "Kecamatan" / "Kabupaten" prefix. */
    private String placeName(Location l) {
        try {
            List<Address> list = new Geocoder(c, Locale.getDefault())
                    .getFromLocation(l.getLatitude(), l.getLongitude(), 1);
            if (list == null || list.isEmpty()) return "";
            Address a = list.get(0);
            String[] candidates = {a.getLocality(), a.getSubAdminArea(), a.getSubLocality(), a.getAdminArea()};
            for (String s : candidates) {
                if (s == null || s.trim().isEmpty()) continue;
                s = s.trim();
                for (String p : PLACE_PREFIXES) if (s.startsWith(p)) s = s.substring(p.length());
                return s;
            }
        } catch (Exception ignored) {
            // no network, or the geocoder service isn't installed
        }
        return "";
    }
}
