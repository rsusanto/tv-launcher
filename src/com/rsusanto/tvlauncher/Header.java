package com.rsusanto.tvlauncher;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.ForegroundColorSpan;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Home header: weather and city on the left; clock, date, network and settings on the right. */
final class Header {
    interface Actions {
        void openAllApps();
        void changeWallpaper();
        void openTvSettings();
        void checkForUpdates();
        void openNetworkSettings();
        void editCity();
    }

    static final int NET_NONE = 0, NET_WIFI = 1, NET_ETHERNET = 2;

    private final Activity a;
    private final Actions actions;
    private final LinearLayout root;
    private ImageView weatherIcon;
    private TextView temp, condition, city, sunrise, sunset;
    private View sunTimes;
    private ImageButton network, settings;
    private FrameLayout overlayHost;
    private View menu; // the open settings menu, or null

    Header(Activity a, Actions actions) {
        this.a = a;
        this.actions = actions;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL); // weather centred on the clock and date
        root.setPadding(Ui.px(96), Ui.px(56), Ui.px(96), 0);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.addView(buildWeather());
        root.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        root.addView(buildRight());
    }

    View view() { return root; }

    // ---------------------------------------------------------------- weather

    /** Focusable (OK edits the city); a soft highlight around it shows focus. */
    private View buildWeather() {
        final LinearLayout w = new LinearLayout(a);
        w.setOrientation(LinearLayout.HORIZONTAL);
        w.setGravity(Gravity.CENTER_VERTICAL);
        Ui.highlightOnFocus(w, 24);
        int pad = Ui.px(16);
        w.setPadding(pad, pad, Ui.px(24), pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        // The highlight's padding sits outside the design's layout (top and bottom alike, so it stays centred).
        lp.leftMargin = lp.topMargin = lp.bottomMargin = -pad;
        w.setLayoutParams(lp);
        w.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { actions.editCity(); }
        });

        // Kept quiet: the clock and the wallpaper's title lead; the weather is there when you look for it.
        weatherIcon = Ui.icon(a, R.drawable.wx_partly, 48, Ui.TEXT_SOFT);
        weatherIcon.setImageTintList(ColorStateList.valueOf(Ui.TEXT_SOFT)); // survives setImageResource
        w.addView(weatherIcon);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.leftMargin = Ui.px(16);
        w.addView(col, clp);

        // Top line, baseline-aligned: 25° / 35°  Thunderstorms
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        col.addView(top, new LinearLayout.LayoutParams(-2, -2));
        temp = Ui.text(a, "--°", 34, Ui.SEMIBOLD, Ui.TEXT_SOFT);
        Ui.letterSpacing(temp, -0.5f, 34);
        top.addView(temp);

        condition = Ui.text(a, "", 22, Ui.MEDIUM, Ui.TEXT_DIM);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.leftMargin = Ui.px(16);
        top.addView(condition, tlp);

        // Second line: the place, then today's sunrise and sunset.
        LinearLayout place = new LinearLayout(a);
        place.setOrientation(LinearLayout.HORIZONTAL);
        place.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
        plp.topMargin = Ui.px(4);
        col.addView(place, plp);
        place.addView(Ui.icon(a, R.drawable.ic_map_pin, 18, Ui.TEXT_DIM));
        city = Ui.text(a, "", 20, Ui.MEDIUM, Ui.TEXT_DIM);
        LinearLayout.LayoutParams cityLp = new LinearLayout.LayoutParams(-2, -2);
        cityLp.leftMargin = Ui.px(8);
        place.addView(city, cityLp);

        LinearLayout sun = new LinearLayout(a);
        sun.setOrientation(LinearLayout.HORIZONTAL);
        sun.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = Ui.px(28);
        place.addView(sun, slp);
        sunrise = sunTime(sun, R.drawable.ic_sunrise, 0);
        sunset = sunTime(sun, R.drawable.ic_sunset, 20);
        sunTimes = sun;
        return w;
    }

    private TextView sunTime(LinearLayout line, int icon, float gap) {
        ImageView i = Ui.icon(a, icon, 18, Ui.TEXT_DIM);
        ((LinearLayout.LayoutParams) i.getLayoutParams()).leftMargin = Ui.px(gap);
        line.addView(i);
        TextView t = Ui.text(a, "", 20, Ui.MEDIUM, Ui.TEXT_DIM);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = Ui.px(6);
        line.addView(t, lp);
        return t;
    }

    void showWeather(Weather wx) {
        if (!wx.hasPlace()) { // no location and no city picked: OK here opens the city choice
            temp.setText("--°");
            condition.setText(R.string.wx_choose_city);
            city.setText(R.string.wx_press_ok);
            sunTimes.setVisibility(View.GONE);
            weatherIcon.setImageResource(R.drawable.wx_partly);
            weatherIcon.setContentDescription(condition.getText());
            return;
        }
        city.setText(wx.place());
        boolean today = wx.hasToday();
        sunTimes.setVisibility(today && !wx.sunrise().isEmpty() ? View.VISIBLE : View.GONE);
        if (today) {
            // Low dimmer than the high: 25° / 35°
            String low = wx.low() + "° / ";
            SpannableString range = new SpannableString(low + wx.high() + "°");
            range.setSpan(new ForegroundColorSpan(Ui.TEXT_DIM), 0, low.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            temp.setText(range);
            condition.setText(wx.dayCondition());
            weatherIcon.setImageResource(wx.dayIconRes());
            sunrise.setText(clockText(wx.sunrise()));
            sunset.setText(clockText(wx.sunset()));
        } else if (wx.hasReading()) { // no forecast for today yet (offline since before midnight): right now
            temp.setText(wx.temperature() + "°");
            condition.setText(wx.condition());
            weatherIcon.setImageResource(wx.iconRes());
        } else {
            temp.setText("--°");
            condition.setText("");
            weatherIcon.setImageResource(R.drawable.wx_partly);
        }
        weatherIcon.setContentDescription(condition.getText());
    }

    /** "17:32" as the clock shows times: unchanged in 24-hour mode, else "5:32". */
    private String clockText(String hhmm) {
        if (DateFormat.is24HourFormat(a) || hhmm.length() != 5) return hhmm;
        int h = Integer.parseInt(hhmm.substring(0, 2)) % 12;
        return (h == 0 ? 12 : h) + hhmm.substring(2);
    }

    // ---------------------------------------------------------------- clock, network, settings

    private View buildRight() {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setClipChildren(false);

        LinearLayout time = new LinearLayout(a);
        time.setOrientation(LinearLayout.VERTICAL);
        time.setGravity(Gravity.END);
        r.addView(time);
        TextView clock = Ui.clock(a, "HH:mm", "h:mm", 56, Ui.BOLD, Color.WHITE);
        Ui.letterSpacing(clock, -1, 56);
        time.addView(clock, new LinearLayout.LayoutParams(-2, -2));
        // "Sunday, 29 November" in the TV's language and its usual order (e.g. "Sunday, November 29" in the US).
        String datePattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM");
        TextView date = Ui.clock(a, datePattern, datePattern, 22, Ui.MEDIUM, Ui.TEXT_DIM);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.topMargin = Ui.px(6);
        time.addView(date, dlp);

        View divider = new View(a);
        divider.setBackgroundColor(Ui.DIVIDER);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(Ui.px(2), Ui.px(64));
        vlp.leftMargin = vlp.rightMargin = Ui.px(40);
        r.addView(divider, vlp);

        network = Ui.roundButton(a, R.drawable.ic_wifi, a.getString(R.string.net_wifi));
        network.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { actions.openNetworkSettings(); }
        });
        r.addView(network);

        settings = Ui.roundButton(a, R.drawable.ic_settings, a.getString(R.string.settings));
        ((LinearLayout.LayoutParams) settings.getLayoutParams()).leftMargin += Ui.px(16);
        settings.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) { Ui.roundButtonLook(v, has || isMenuOpen()); }
        });
        settings.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openMenu(); }
        });
        r.addView(settings);
        return r;
    }

    void showNetwork(int type) {
        if (type == NET_ETHERNET) {
            network.setImageResource(R.drawable.ic_ethernet);
            network.setContentDescription(a.getString(R.string.net_ethernet_on));
        } else if (type == NET_WIFI) {
            network.setImageResource(R.drawable.ic_wifi);
            network.setContentDescription(a.getString(R.string.net_wifi_on));
        } else {
            network.setImageResource(R.drawable.ic_wifi_off);
            network.setContentDescription(a.getString(R.string.net_off));
        }
    }

    // ---------------------------------------------------------------- settings menu

    /** The frame the menu opens in: the activity's root, above home. Call once after building it. */
    void setOverlayHost(FrameLayout host) {
        overlayHost = host;
    }

    boolean isMenuOpen() {
        return menu != null;
    }

    void dismissMenu() {
        if (menu == null) return;
        overlayHost.removeView(menu);
        menu = null;
        Ui.roundButtonLook(settings, settings.hasFocus());
        settings.requestFocus();
    }

    /**
     * The design's drop-down under the gear: 400 px wide, right-aligned with the button, 16 px below it.
     * It's a view over home (not a separate window), which keeps D-pad focus inside it until it closes.
     */
    void openMenu() {
        if (menu != null) return;
        LinearLayout list = new LinearLayout(a) {
            @Override public View focusSearch(View focused, int direction) {
                View next = FocusFinder.getInstance().findNextFocus(this, focused, direction);
                return next != null ? next : focused; // never leave the menu
            }
        };
        list.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.px(12);
        list.setPadding(p, p, p, p);
        list.setBackground(new Ui.Shape(Ui.MENU_BG, Ui.fpx(24), 0));
        list.setElevation(Ui.fpx(32));

        View first = menuItem(list, R.drawable.ic_grid, R.string.menu_all_apps, new Runnable() {
            @Override public void run() { actions.openAllApps(); }
        });
        menuItem(list, R.drawable.ic_photo, R.string.menu_wallpaper, new Runnable() {
            @Override public void run() { actions.changeWallpaper(); }
        });
        menuItem(list, R.drawable.ic_tv, R.string.menu_tv_settings, new Runnable() {
            @Override public void run() { actions.openTvSettings(); }
        });
        menuItem(list, R.drawable.ic_update, R.string.menu_updates, new Runnable() {
            @Override public void run() { actions.checkForUpdates(); }
        });

        // Line the menu up with the circle (the button view has a ring slot around it).
        int[] host = new int[2], btn = new int[2];
        overlayHost.getLocationInWindow(host);
        settings.getLocationInWindow(btn);
        int ring = Ui.px(Ui.RING_SLOT);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.px(400), -2, Gravity.TOP | Gravity.END);
        lp.topMargin = btn[1] - host[1] + settings.getHeight() - ring + Ui.px(16);
        lp.rightMargin = overlayHost.getWidth() - (btn[0] - host[0] + settings.getWidth() - ring);

        FrameLayout scrim = new FrameLayout(a); // a click outside closes the menu
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismissMenu(); }
        });
        scrim.addView(list, lp);
        overlayHost.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        menu = scrim;
        Ui.roundButtonLook(settings, true);
        first.requestFocus();
    }

    private View menuItem(LinearLayout list, int icon, int label, final Runnable action) {
        LinearLayout item = new LinearLayout(a);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(Ui.px(20), Ui.px(18), Ui.px(20), Ui.px(18));
        Ui.highlightOnFocus(item, 16);
        item.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dismissMenu();
                action.run();
            }
        });
        item.addView(Ui.icon(a, icon, 28, Color.WHITE));
        TextView t = Ui.text(a, a.getString(label), 24, Ui.SEMIBOLD, Color.WHITE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.leftMargin = Ui.px(20);
        item.addView(t, tlp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (list.getChildCount() > 0) lp.topMargin = Ui.px(4);
        list.addView(item, lp);
        return item;
    }
}
