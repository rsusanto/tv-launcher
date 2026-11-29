package com.rsusanto.tvlauncher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Plain HTTP GETs for Open-Meteo, the wallpaper data and the slide images. Call off the UI thread. */
final class Net {
    private static final int TIMEOUT_MS = 15000;

    private Net() {}

    /** The response body as text; throws on anything but 200. */
    static String get(String url) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        fetch(url, out);
        return out.toString("UTF-8");
    }

    /** Copies the response body to {@code out}; throws on anything but 200. */
    static void fetch(String url, OutputStream out) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setRequestProperty("User-Agent", "TvLauncher (Android TV)");
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            InputStream in = c.getInputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } finally {
            c.disconnect();
        }
    }

    /** A base URL from config, without a trailing slash. */
    static String base(String url) {
        return url.replaceAll("/+$", "");
    }
}
