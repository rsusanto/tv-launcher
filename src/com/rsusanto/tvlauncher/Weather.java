package com.rsusanto.tvlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;

/**
 * Today's weather where the TV is: the day's low and high, its worst weather, sunrise and sunset (local
 * day, midnight to midnight), plus the current reading as a fallback, straight from Open-Meteo (no key;
 * about 48 calls a day per TV, far under its free limits).
 * The place comes from the device location, or a city the user picked; a picked city's day and sun times
 * are in its own time zone. The last reading is kept in prefs so the header shows it straight away after
 * a reboot.
 */
final class Weather {
    interface Listener {
        void onWeatherChanged();
    }

    private static final String K_MANUAL = "wx_manual", K_CITY = "wx_city", K_LAT = "wx_lat", K_LON = "wx_lon",
            K_CITY_TZ = "wx_city_tz";
    private static final String K_TEMP = "wx_temp", K_COND = "wx_cond", K_ICON = "wx_icon", K_DAY = "wx_day";
    private static final String K_AT = "wx_at";
    // The WMO weather codes; the text is looked up when shown, in the TV's language. K_COND / K_DAY_COND hold the
    // English text older versions saved, read until the next fetch replaces it.
    private static final String K_CODE = "wx_code", K_DAY_CODE = "wx_day_code";
    private static final String K_DATE = "wx_day_date", K_LOW = "wx_low", K_HIGH = "wx_high", K_DAY_COND = "wx_day_cond",
            K_DAY_ICON = "wx_day_icon", K_SUNRISE = "wx_sunrise", K_SUNSET = "wx_sunset";
    static final long REFRESH_MS = 30 * 60 * 1000L;

    private final Context ctx;
    private final SharedPreferences prefs;
    private final ExecutorService bg;
    private final Handler ui;
    private final DeviceLocation location;
    private final Listener listener;
    private boolean fetching;

    Weather(Context ctx, SharedPreferences prefs, ExecutorService bg, Handler ui, DeviceLocation location, Listener listener) {
        this.ctx = ctx;
        this.prefs = prefs;
        this.bg = bg;
        this.ui = ui;
        this.location = location;
        this.listener = listener;
    }

    /** True when the user picked a city; otherwise the TV's own location is used. */
    boolean isManual() { return prefs.getBoolean(K_MANUAL, false); }

    /** False until the TV has a location or the user picked a city: the header then asks for one. There's no default city. */
    boolean hasPlace() { return coordinates() != null; }

    String place() {
        if (isManual()) return prefs.getString(K_CITY, "");
        return location.has() ? location.place() : "";
    }

    /** {lat, lon} of the picked city, else of the TV's location; null if neither is known yet. */
    double[] coordinates() {
        if (isManual()) {
            if (!prefs.contains(K_LAT) || !prefs.contains(K_LON)) return null;
            return new double[]{coord(K_LAT), coord(K_LON)};
        }
        return location.has() ? new double[]{location.lat(), location.lon()} : null;
    }

    /** A picked city's coordinate, kept as text like the TV's own location (a float before 1.1.x). */
    private double coord(String key) {
        try {
            return Double.parseDouble(prefs.getString(key, "0"));
        } catch (ClassCastException ex) {
            return prefs.getFloat(key, 0);
        }
    }

    boolean hasReading() { return prefs.contains(K_CODE) || prefs.contains(K_COND); }
    int temperature() { return Math.round(prefs.getFloat(K_TEMP, 0)); }
    String condition() { return text(K_CODE, K_COND); }
    int iconRes() { return iconRes(prefs.getString(K_ICON, "partly"), prefs.getBoolean(K_DAY, true)); }

    /** True when there's a forecast for today's date (not one left over from yesterday). */
    boolean hasToday() { return today().equals(prefs.getString(K_DATE, "")); }
    int low() { return Math.round(prefs.getFloat(K_LOW, 0)); }
    int high() { return Math.round(prefs.getFloat(K_HIGH, 0)); }
    /** The day's worst weather, e.g. "Thunderstorms"; its icon is always the daytime one. */
    String dayCondition() { return text(K_DAY_CODE, K_DAY_COND); }

    /** A saved weather code as words in the TV's language, or the English text an older version saved. */
    private String text(String codeKey, String oldKey) {
        if (!prefs.contains(codeKey)) return prefs.getString(oldKey, "");
        int res = describe(prefs.getInt(codeKey, -1));
        return res == 0 ? "" : ctx.getString(res);
    }
    int dayIconRes() { return iconRes(prefs.getString(K_DAY_ICON, "partly"), true); }
    String sunrise() { return prefs.getString(K_SUNRISE, ""); }
    String sunset() { return prefs.getString(K_SUNSET, ""); }

    private String today() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(zone());
        return f.format(new Date());
    }

    /** The picked city's time zone (from the city lookup), else the TV's own. */
    private TimeZone zone() {
        String id = isManual() ? prefs.getString(K_CITY_TZ, "") : "";
        return id.isEmpty() ? TimeZone.getDefault() : TimeZone.getTimeZone(id);
    }

    /** The local date of a moment, as YYYY-MM-DD. */
    static String dateOf(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ms));
    }

    /** Every 30 minutes (forecasts change through the day), and straight away on a new day. */
    void refreshIfStale() {
        if (System.currentTimeMillis() - prefs.getLong(K_AT, 0) >= REFRESH_MS || !hasToday()) refresh();
    }

    void useDeviceLocation() {
        prefs.edit().putBoolean(K_MANUAL, false).remove(K_AT).apply();
        refresh();
        listener.onWeatherChanged();
    }

    void refresh() {
        if (fetching) return;
        final double[] where = coordinates();
        if (where == null) return; // nowhere to ask about yet: the header asks for a city
        fetching = true;
        bg.execute(new Runnable() {
            @Override public void run() {
                fromOpenMeteo(where[0], where[1]);
                ui.post(new Runnable() {
                    @Override public void run() {
                        fetching = false;
                        listener.onWeatherChanged();
                    }
                });
            }
        });
    }

    private void fromOpenMeteo(double lat, double lon) {
        try {
            JSONObject d = new JSONObject(Net.get(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,weather_code,is_day"
                            + "&daily=weather_code,temperature_2m_min,temperature_2m_max,sunrise,sunset&forecast_days=1&timezone=%s",
                    lat, lon, URLEncoder.encode(zone().getID(), "UTF-8"))));
            JSONObject c = d.getJSONObject("current");
            int code = c.getInt("weather_code");
            store(c.getDouble("temperature_2m"), code, iconKey(code), c.optInt("is_day", 1) == 1);
            JSONObject t = d.getJSONObject("daily");
            int dayCode = t.getJSONArray("weather_code").getInt(0); // the day's most severe
            storeToday(t.getJSONArray("time").getString(0), t.getJSONArray("temperature_2m_min").getDouble(0),
                    t.getJSONArray("temperature_2m_max").getDouble(0), dayCode, iconKey(dayCode),
                    t.getJSONArray("sunrise").getString(0).substring(11, 16),
                    t.getJSONArray("sunset").getString(0).substring(11, 16));
        } catch (Exception ignored) {
            // offline, or the TV's TLS is too old: keep the last reading and try again later
        }
    }

    private void store(double temp, int code, String icon, boolean day) {
        prefs.edit()
                .putFloat(K_TEMP, (float) temp)
                .putInt(K_CODE, code)
                .remove(K_COND)
                .putString(K_ICON, icon)
                .putBoolean(K_DAY, day)
                .putLong(K_AT, System.currentTimeMillis())
                .apply();
    }

    private void storeToday(String date, double low, double high, int code, String icon, String sunrise, String sunset) {
        prefs.edit()
                .putString(K_DATE, date)
                .putFloat(K_LOW, (float) low)
                .putFloat(K_HIGH, (float) high)
                .putInt(K_DAY_CODE, code)
                .remove(K_DAY_COND)
                .putString(K_DAY_ICON, icon)
                .putString(K_SUNRISE, sunrise)
                .putString(K_SUNSET, sunset)
                .apply();
    }

    /** Looks the city up by name (Open-Meteo geocoding); {@code onFail} runs on the UI thread if it isn't found. */
    void setCity(final String query, final Runnable onFail) {
        bg.execute(new Runnable() {
            @Override public void run() {
                final boolean found = lookUp(query);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (found) refresh(); else onFail.run();
                        listener.onWeatherChanged();
                    }
                });
            }
        });
    }

    /** Finds a city by name and saves it as the picked place, with its time zone. Runs off the UI thread. */
    private boolean lookUp(String query) {
        try {
            JSONArray results = new JSONObject(Net.get(
                    "https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name="
                            + URLEncoder.encode(query.trim(), "UTF-8")))
                    .optJSONArray("results");
            if (results == null || results.length() == 0) return false;
            JSONObject r = results.getJSONObject(0);
            prefs.edit()
                    .putBoolean(K_MANUAL, true)
                    .putString(K_CITY, r.getString("name"))
                    .putString(K_LAT, Double.toString(r.getDouble("latitude")))
                    .putString(K_LON, Double.toString(r.getDouble("longitude")))
                    .putString(K_CITY_TZ, r.optString("timezone", ""))
                    .remove(K_AT)
                    .commit();
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    // ---------------------------------------------------------------- icons and WMO codes (Open-Meteo)

    /** Icon keys: clear, partly, cloudy, fog, rain, storm, snow. */
    static int iconRes(String key, boolean day) {
        if ("clear".equals(key)) return day ? R.drawable.wx_clear : R.drawable.wx_night;
        if ("cloudy".equals(key)) return R.drawable.wx_cloud;
        if ("fog".equals(key)) return R.drawable.wx_fog;
        if ("rain".equals(key)) return R.drawable.wx_rain;
        if ("storm".equals(key)) return R.drawable.wx_storm;
        if ("snow".equals(key)) return R.drawable.wx_snow;
        return R.drawable.wx_partly;
    }

    static String iconKey(int code) {
        if (code <= 1) return "clear";
        if (code == 2) return "partly";
        if (code == 3) return "cloudy";
        if (code == 45 || code == 48) return "fog";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "snow";
        if (code >= 95) return "storm";
        return code >= 51 ? "rain" : "partly";
    }

    /** The words for a WMO code, as a string resource; 0 for a code with none. */
    static int describe(int code) {
        if (code == 0) return R.string.wx_clear;
        if (code == 1) return R.string.wx_mainly_clear;
        if (code == 2) return R.string.wx_partly_cloudy;
        if (code == 3) return R.string.wx_overcast;
        if (code == 45 || code == 48) return R.string.wx_fog;
        if (code >= 51 && code <= 57) return R.string.wx_drizzle;
        if (code == 61) return R.string.wx_light_rain;
        if (code == 65) return R.string.wx_heavy_rain;
        if (code >= 61 && code <= 67) return R.string.wx_rain;
        if (code >= 71 && code <= 77) return R.string.wx_snow;
        if (code == 80) return R.string.wx_light_showers;
        if (code == 82) return R.string.wx_heavy_showers;
        if (code >= 80 && code <= 82) return R.string.wx_showers;
        if (code == 85 || code == 86) return R.string.wx_snow_showers;
        if (code >= 95) return R.string.wx_thunderstorms;
        return 0;
    }
}
