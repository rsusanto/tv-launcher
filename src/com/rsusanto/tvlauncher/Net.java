package com.rsusanto.tvlauncher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Plain HTTP GETs for Open-Meteo, the wallpaper data and the slide images, plus a conditional GET (If-None-Match)
 * so unchanged wallpaper data comes back as a 304. Call off the UI thread.
 */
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
        HttpURLConnection c = open(url);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            copy(c.getInputStream(), out);
        } finally {
            c.disconnect();
        }
    }

    /** A conditional GET's answer: the body, or null if it hasn't changed; and the ETag to send next time. */
    static final class Page {
        String body, etag;
    }

    /**
     * GET that sends {@code etag} (if any) as If-None-Match, so a file that hasn't changed costs a 304 and no
     * body. Throws on anything but 200 or 304.
     */
    static Page getIfChanged(String url, String etag) throws IOException {
        HttpURLConnection c = open(url);
        if (etag != null && !etag.isEmpty()) c.setRequestProperty("If-None-Match", etag);
        try {
            int code = c.getResponseCode();
            Page p = new Page();
            p.etag = c.getHeaderField("ETag");
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                if (p.etag == null) p.etag = etag;
                return p;
            }
            if (code != 200) throw new IOException("HTTP " + code);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(c.getInputStream(), out);
            p.body = out.toString("UTF-8");
            return p;
        } finally {
            c.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setRequestProperty("User-Agent", "TvLauncher (Android TV)");
        return c;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    /** A base URL from config, without a trailing slash. */
    static String base(String url) {
        return url.replaceAll("/+$", "");
    }
}
