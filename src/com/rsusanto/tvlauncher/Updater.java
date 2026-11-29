package com.rsusanto.tvlauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Check for updates" in the settings menu: asks GitHub for the latest release of the repo this APK was
 * built from (build.sh writes it in), and if it's newer, downloads its APK and hands it to Android's
 * package installer, which asks the user to confirm. Releases and local builds are signed with the same
 * key, so either updates the other. Nothing runs unless the user asks: no background checks.
 */
final class Updater {
    private static final String ACTION_STATUS = "com.rsusanto.tvlauncher.INSTALL_STATUS";

    private final Activity a;
    private final ExecutorService bg;
    private final Handler ui;
    private final String repo; // owner/name on GitHub
    private boolean busy;

    Updater(Activity a, ExecutorService bg, Handler ui, String repo) {
        this.a = a;
        this.bg = bg;
        this.ui = ui;
        this.repo = repo;
    }

    void check() {
        if (busy) return;
        busy = true;
        Ui.toast(a, a.getString(R.string.update_checking));
        bg.execute(new Runnable() {
            @Override public void run() {
                String version = null, apk = null;
                try {
                    JSONObject r = new JSONObject(Net.get("https://api.github.com/repos/" + repo + "/releases/latest"));
                    version = r.getString("tag_name").replaceFirst("^v", "");
                    JSONArray assets = r.optJSONArray("assets");
                    for (int i = 0; assets != null && i < assets.length(); i++) {
                        JSONObject as = assets.getJSONObject(i);
                        if (as.optString("name").endsWith(".apk")) apk = as.optString("browser_download_url", null);
                    }
                } catch (Exception ignored) {
                    // offline, GitHub's rate limit, or no release yet: said below
                }
                final String latest = version, url = apk;
                ui.post(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        if (a.isFinishing()) return;
                        offer(latest, url);
                    }
                });
            }
        });
    }

    private void offer(final String latest, final String url) {
        String current = installedVersion();
        if (latest == null || url == null) {
            Ui.toast(a, a.getString(R.string.update_check_failed));
        } else if (!newer(latest, current)) {
            Ui.toast(a, a.getString(R.string.update_none, current));
        } else {
            AlertDialog d = Ui.dialog(a)
                    .setTitle(R.string.update_title)
                    .setMessage(a.getString(R.string.update_message, latest, current))
                    .setPositiveButton(R.string.update_install, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dlg, int which) { install(url); }
                    })
                    .setNegativeButton(R.string.update_later, null)
                    .create();
            d.show();
        }
    }

    private String installedVersion() {
        try {
            return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
        } catch (Exception ex) {
            return "0";
        }
    }

    /** True if {@code latest} (e.g. 1.1.12) is above {@code current} (e.g. 1.1.9 or 1.1.9-dev). */
    static boolean newer(String latest, String current) {
        List<Integer> l = numbers(latest), c = numbers(current);
        for (int i = 0; i < Math.max(l.size(), c.size()); i++) {
            int x = i < l.size() ? l.get(i) : 0, y = i < c.size() ? c.get(i) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static List<Integer> numbers(String v) {
        List<Integer> out = new ArrayList<>();
        Matcher m = Pattern.compile("\\d+").matcher(v.split("-")[0]);
        while (m.find()) out.add(Integer.parseInt(m.group()));
        return out;
    }

    private void install(final String url) {
        // Android 8+: the user has to let this app install apps once (Settings → Install unknown apps).
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Ui.toast(a, a.getString(R.string.update_allow));
            Ui.tryStart(a, new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName())));
            return;
        }
        if (busy) return;
        busy = true;
        Ui.toast(a, a.getString(R.string.update_downloading));
        bg.execute(new Runnable() {
            @Override public void run() {
                String error = null;
                File f = new File(a.getCacheDir(), "update.apk");
                try {
                    FileOutputStream out = new FileOutputStream(f);
                    try {
                        Net.fetch(url, out);
                    } finally {
                        out.close();
                    }
                    commit(f);
                } catch (Exception ex) {
                    error = a.getString(R.string.update_download_failed);
                }
                final String message = error;
                ui.post(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        if (message != null && !a.isFinishing()) Ui.toast(a, message);
                    }
                });
            }
        });
    }

    /** Hands the APK to the package installer; its answer comes back to {@link #status}. */
    private void commit(File apk) throws Exception {
        PackageInstaller pi = a.getPackageManager().getPackageInstaller();
        int id = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
        PackageInstaller.Session s = pi.openSession(id);
        try {
            InputStream in = new FileInputStream(apk);
            OutputStream out = s.openWrite("TvLauncher.apk", 0, apk.length());
            try {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                s.fsync(out);
            } finally {
                out.close();
                in.close();
            }
            ui.post(new Runnable() {
                @Override public void run() { listen(); }
            });
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent done = PendingIntent.getBroadcast(a, id,
                    new Intent(ACTION_STATUS).setPackage(a.getPackageName()), flags);
            s.commit(done.getIntentSender());
        } finally {
            s.close();
            //noinspection ResultOfMethodCallIgnored
            apk.delete(); // the session has its own copy
        }
    }

    private BroadcastReceiver receiver;

    private void listen() {
        if (receiver != null) return;
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { status(i); }
        };
        IntentFilter f = new IntentFilter(ACTION_STATUS);
        Ui.registerPrivate(a, receiver, f);
    }

    /** The installer's answer: ask the user to confirm, or say why it failed. Success restarts the app. */
    private void status(Intent i) {
        int code = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = confirmIntent(i);
            if (confirm != null) Ui.tryStart(a, confirm);
        } else if (code != PackageInstaller.STATUS_SUCCESS && code != PackageInstaller.STATUS_FAILURE_ABORTED) {
            Ui.toast(a, a.getString(R.string.update_failed, i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)));
        }
    }

    @SuppressWarnings("deprecation") // the typed getParcelableExtra is Android 13+
    private static Intent confirmIntent(Intent i) {
        if (Build.VERSION.SDK_INT >= 33) return i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        return i.getParcelableExtra(Intent.EXTRA_INTENT);
    }

    void release() {
        if (receiver != null) {
            try {
                a.unregisterReceiver(receiver);
            } catch (IllegalArgumentException ignored) {}
            receiver = null;
        }
    }
}
