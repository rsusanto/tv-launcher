package com.rsusanto.tvlauncher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Tests for the app's plain logic: no Android needed, so build.sh runs them on the build machine (and in CI)
 * with a JVM, before the APK is made. No test library: a failed check prints what and exits non-zero.
 * Run on their own: ./build.sh (they run as part of every build).
 */
public final class LogicTest {
    private static int checks, failures;

    public static void main(String[] args) {
        updaterNewer();
        ambientDailyPick();
        ambientPick();
        appEntryGlyph();
        weatherCodes();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- Updater.newer

    private static void updaterNewer() {
        is("1.1.1 > 1.1.0", true, Updater.newer("1.1.1", "1.1.0"));
        is("1.1.10 > 1.1.9 (numbers, not text)", true, Updater.newer("1.1.10", "1.1.9"));
        is("1.1.0 > 1.0.19 (the history reset)", true, Updater.newer("1.1.0", "1.0.19"));
        is("same version is not newer", false, Updater.newer("1.1.3", "1.1.3"));
        is("older is not newer", false, Updater.newer("1.1.2", "1.1.3"));
        is("-dev counts as its release", false, Updater.newer("1.1.3", "1.1.3-dev"));
        is("a release beats an older -dev", true, Updater.newer("1.1.4", "1.1.3-dev"));
        is("missing part counts as 0", false, Updater.newer("1.1", "1.1.0"));
        is("v prefix is stripped before this; digits only", true, Updater.newer("2.0.0", "1.9.99"));
    }

    // ---------------------------------------------------------------- Ambient.pick / dailyPick

    private static List<Ambient.Slide> pool(int n) {
        List<Ambient.Slide> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Ambient.Slide s = new Ambient.Slide();
            s.title = "s" + i;
            out.add(s);
        }
        return out;
    }

    private static String titles(List<Ambient.Slide> slides) {
        StringBuilder b = new StringBuilder();
        for (Ambient.Slide s : slides) b.append(b.length() > 0 ? "," : "").append(s.title);
        return b.toString();
    }

    private static void ambientDailyPick() {
        List<Ambient.Slide> p = pool(20);
        // 1970-01-01 is day 0, so it starts at the top of the pool; each day moves on by `count`.
        is("day 0", "s0,s1,s2,s3,s4,s5", titles(Ambient.dailyPick(p, "1970-01-01", 6)));
        is("day 1", "s6,s7,s8,s9,s10,s11", titles(Ambient.dailyPick(p, "1970-01-02", 6)));
        is("wraps round the pool", "s18,s19,s0,s1,s2,s3", titles(Ambient.dailyPick(p, "1970-01-04", 6)));
        is("same date, same slides", titles(Ambient.dailyPick(p, "2026-11-29", 6)),
                titles(Ambient.dailyPick(p, "2026-11-29", 6)));
        is("next date, different slides", false, titles(Ambient.dailyPick(p, "2026-11-29", 6))
                .equals(titles(Ambient.dailyPick(p, "2026-11-30", 6))));
        is("bad date falls back to day 0", "s0,s1", titles(Ambient.dailyPick(p, "not a date", 2)));
        Set<String> seen = new HashSet<>();
        for (Ambient.Slide s : Ambient.dailyPick(p, "2026-11-29", 6)) seen.add(s.title);
        is("six different slides", 6, seen.size());
    }

    private static void ambientPick() {
        is("a small pool is shown whole", 4, Ambient.pick(Ambient.SPACE, pool(4), "2026-11-29").size());
        is("six a day", 6, Ambient.pick(Ambient.SPACE, pool(20), "2026-11-29").size());
        List<Ambient.Slide> places = Ambient.pick(Ambient.PLACES, pool(15), "2026-11-29");
        is("places: six a day", 6, places.size());
        is("places: today's photo first", "s0", places.get(0).title);
        boolean newestAgain = false;
        for (int i = 1; i < places.size(); i++) newestAgain |= places.get(i).title.equals("s0");
        is("places: today's photo only once", false, newestAgain);
    }

    // ---------------------------------------------------------------- AppEntry.glyph

    private static String glyph(String label) {
        return new AppEntry(null, label, null, null).glyph();
    }

    private static void appEntryGlyph() {
        is("two words: initials", "YT", glyph("YouTube TV"));
        is("one word: first two letters", "NE", glyph("Netflix"));
        is("extra spaces", "PV", glyph("  prime   video "));
        is("one letter", "X", glyph("x"));
        is("empty label", "?", glyph(""));
    }

    // ---------------------------------------------------------------- Weather codes (WMO, Open-Meteo)

    private static void weatherCodes() {
        is("0 clear", R.string.wx_clear, Weather.describe(0));
        is("3 overcast", R.string.wx_overcast, Weather.describe(3));
        is("61 light rain", R.string.wx_light_rain, Weather.describe(61));
        is("63 rain", R.string.wx_rain, Weather.describe(63));
        is("81 showers", R.string.wx_showers, Weather.describe(81));
        is("95 storm", R.string.wx_thunderstorms, Weather.describe(95));
        is("unknown code: no text", 0, Weather.describe(4));
        is("icon 0", "clear", Weather.iconKey(0));
        is("icon 45 fog", "fog", Weather.iconKey(45));
        is("icon 73 snow", "snow", Weather.iconKey(73));
        is("icon 81 showers are rain", "rain", Weather.iconKey(81));
        is("icon 99 storm", "storm", Weather.iconKey(99));
        is("night clear icon", R.drawable.wx_night, Weather.iconRes("clear", false));
        is("unknown icon key", R.drawable.wx_partly, Weather.iconRes("nonsense", true));
    }

    // ---------------------------------------------------------------- checks

    private static void is(String what, Object expected, Object actual) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            failures++;
            System.out.println("FAIL " + what + ": expected " + expected + ", got " + actual);
        }
    }
}
