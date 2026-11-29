package com.rsusanto.tvlauncher;

import android.Manifest;
import android.annotation.TargetApi;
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
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/**
 * Where the TV is, from Android's own location service: TVs have no GPS, but the network provider
 * (Google's Wi-Fi positioning) gives a town-level fix with coarse location, all weather needs. A TV doesn't
 * move, so one fix a day is plenty; the last one is kept in prefs with its place name (e.g. "Amsterdam").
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
    private Runnable cancelFix; // set while a fix is being asked for; running it cancels the request
    private Location fallback;  // an older fix to use if no new one comes
    private Runnable timeout;   // gives up on a fix that doesn't come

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
        if (!hasPermission() || cancelFix != null) return;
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
            fallback = best;
            if (Build.VERSION.SDK_INT >= 30) requestFix(lm); else requestFixBefore30(lm);
            timeout = () -> {
                if (cancelFix == null) return; // already answered
                cancelPending();
                if (fallback != null) save(fallback);
            };
            ui.postDelayed(timeout, FIX_TIMEOUT_MS);
        } catch (SecurityException | IllegalArgumentException ex) {
            cancelFix = null; // permission withdrawn, or no network provider on this TV
        }
    }

    @TargetApi(30)
    private void requestFix(LocationManager lm) {
        CancellationSignal signal = new CancellationSignal();
        cancelFix = signal::cancel;
        lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, signal, c.getMainExecutor(), this::onFix);
    }

    /** Android 5 to 10: a one-off listener (the API the newer call replaces). */
    @SuppressWarnings("deprecation")
    private void requestFixBefore30(final LocationManager lm) {
        final LocationListener once = new LocationListener() {
            @Override public void onLocationChanged(Location l) { onFix(l); }
            @Override public void onStatusChanged(String p, int s, Bundle b) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        cancelFix = () -> {
            try { lm.removeUpdates(once); } catch (SecurityException ignored) {}
        };
        lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, once, Looper.getMainLooper());
    }

    /** The answer to a request, on the UI thread; null if no fix came. */
    private void onFix(Location l) {
        if (cancelFix == null) return; // timed out or stopped meanwhile
        cancelFix = null;
        ui.removeCallbacks(timeout);
        if (l != null) save(l);
        else if (fallback != null) save(fallback);
    }

    private void cancelPending() {
        Runnable cancel = cancelFix;
        cancelFix = null;
        if (cancel != null) cancel.run();
    }

    void stop() {
        if (timeout != null) ui.removeCallbacks(timeout);
        cancelPending();
    }

    /** Keeps the fix, then looks up its place name and tells the listener again. */
    private void save(final Location l) {
        prefs.edit()
                .putString(K_LAT, Double.toString(l.getLatitude()))
                .putString(K_LON, Double.toString(l.getLongitude()))
                .putLong(K_AT, System.currentTimeMillis())
                .apply();
        listener.onLocationChanged();
        if (!Geocoder.isPresent()) return;
        if (Build.VERSION.SDK_INT >= 33) {
            lookUpPlace(l);
        } else {
            bg.execute(() -> {
                String name = placeName(addressesBefore33(l));
                ui.post(() -> savePlace(name));
            });
        }
    }

    @TargetApi(33)
    private void lookUpPlace(Location l) {
        try {
            new Geocoder(c, Locale.getDefault()).getFromLocation(l.getLatitude(), l.getLongitude(), 1,
                    new Geocoder.GeocodeListener() {
                        @Override public void onGeocode(List<Address> list) {
                            String name = placeName(list);
                            ui.post(() -> savePlace(name));
                        }

                        @Override public void onError(String message) {} // no network, or no geocoder service
                    });
        } catch (IllegalArgumentException ignored) {}
    }

    /** Android 5 to 12: the blocking lookup, run on the worker thread. */
    @SuppressWarnings("deprecation")
    private List<Address> addressesBefore33(Location l) {
        try {
            return new Geocoder(c, Locale.getDefault()).getFromLocation(l.getLatitude(), l.getLongitude(), 1);
        } catch (Exception ex) {
            return null; // no network, or the geocoder service isn't installed
        }
    }

    private void savePlace(String name) {
        if (name.isEmpty()) return;
        prefs.edit().putString(K_PLACE, name).apply();
        listener.onPlaceChanged();
    }

    /** The district (kecamatan) or town, without its "Kecamatan" / "Kabupaten" prefix; "" if none. */
    private static String placeName(List<Address> list) {
        if (list == null || list.isEmpty()) return "";
        Address a = list.get(0);
        String[] candidates = {a.getLocality(), a.getSubAdminArea(), a.getSubLocality(), a.getAdminArea()};
        for (String s : candidates) {
            if (s == null || s.trim().isEmpty()) continue;
            s = s.trim();
            for (String p : PLACE_PREFIXES) if (s.startsWith(p)) s = s.substring(p.length());
            return s;
        }
        return "";
    }
}
