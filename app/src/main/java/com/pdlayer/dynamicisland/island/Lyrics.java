package com.pdlayer.dynamicisland.island;

import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.pdlayer.dynamicisland.xposed.XLog;

/**
 * Time-synced song lyrics from LRCLIB (https://lrclib.net), a free public LRC database.
 * All public methods run on the main thread; network and parsing run on a private worker thread.
 */
public final class Lyrics {

    /** Parsed synced lyrics: line start times in ms (ascending) and their text. */
    public static final class Track {
        final long[] times;
        final String[] lines;

        Track(long[] times, String[] lines) {
            this.times = times;
            this.lines = lines;
        }

        public int size() {
            return lines.length;
        }

        /** Index of the line that is current at {@code posMs}, or -1 before the first line. */
        public int indexAt(long posMs) {
            int lo = 0, hi = times.length - 1, ans = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (times[mid] <= posMs) {
                    ans = mid;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return ans;
        }

        public long timeOf(int index) {
            return times[index];
        }
    }

    private static final String API = "https://lrclib.net/api/";
    private static final String USER_AGENT = "OneUisland (https://github.com/pdlayer/OneUisland)";
    private static final int TIMEOUT_MS = 6000;
    private static final int MAX_BODY = 512 * 1024;
    private static final int MAX_LINES = 400;
    private static final int CACHE_SIZE = 32;
    private static final long RETRY_MS = 10 * 60_000L;
    private static final long DURATION_TOLERANCE_S = 3;
    private static final long MIN_BREAK_MS = 1500;
    private static final long MIN_INTRO_MS = 3000;
    private static final Track NONE = new Track(new long[0], new String[0]);

    private static final Pattern STAMP = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("^\\[offset:\\s*([+-]?\\d+)\\s*\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern DECOR = Pattern.compile(
            "\\s*(?:[(\\[][^)\\]]*(?:remaster|live|version|edit|mix|mono|stereo|feat|ft\\.)[^)\\]]*[)\\]]"
                    + "|\\s-\\s.*(?:remaster|live|version|edit|mix|mono|stereo).*)$", Pattern.CASE_INSENSITIVE);

    private static final Lyrics INSTANCE = new Lyrics();

    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler io;
    private final Map<String, Track> cache = new LinkedHashMap<String, Track>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Track> eldest) {
            return size() > CACHE_SIZE;
        }
    };
    private final Map<String, Long> failedAt = new HashMap<>();
    private final Set<String> inFlight = new HashSet<>();

    private Lyrics() {
    }

    public static Lyrics get() {
        return INSTANCE;
    }

    /**
     * Returns cached synced lyrics for the track, or null. When nothing is cached yet, starts a
     * background lookup and calls {@code onReady} on the main thread once lyrics are found.
     */
    public Track lookup(CharSequence title, CharSequence artist, CharSequence album, long durationMs, Runnable onReady) {
        if (title == null || artist == null) return null;
        final String t = title.toString().trim();
        final String a = artist.toString().trim();
        if (t.isEmpty() || a.isEmpty()) return null;
        final long durationS = durationMs > 0 ? Math.round(durationMs / 1000.0) : -1;
        final String key = (a + '\u0001' + t + '\u0001' + durationS).toLowerCase(Locale.ROOT);
        Track hit = cache.get(key);
        if (hit != null) return hit == NONE ? null : hit;
        if (inFlight.contains(key)) return null;
        Long failed = failedAt.get(key);
        if (failed != null && SystemClock.uptimeMillis() - failed < RETRY_MS) return null;
        inFlight.add(key);
        final String alb = album == null ? null : album.toString().trim();
        io().post(() -> {
            Track result = null;
            boolean error = false;
            try {
                result = fetch(t, a, alb, durationS);
            } catch (Throwable e) {
                error = true;
                XLog.e("lyrics lookup failed: " + a + " - " + t, e);
            }
            final Track found = result;
            final boolean failedNow = error;
            main.post(() -> {
                inFlight.remove(key);
                if (failedNow) {
                    if (failedAt.size() > 64) failedAt.clear();
                    failedAt.put(key, SystemClock.uptimeMillis());
                    return;
                }
                cache.put(key, found == null ? NONE : found);
                if (found != null && onReady != null) onReady.run();
            });
        });
        return null;
    }

    private Handler io() {
        if (io == null) {
            HandlerThread thread = new HandlerThread("IslandLyrics");
            thread.start();
            io = new Handler(thread.getLooper());
        }
        return io;
    }

    // ---- network (worker thread) ----

    private static Track fetch(String title, String artist, String album, long durationS) throws IOException {
        Uri.Builder exact = Uri.parse(API + "get").buildUpon()
                .appendQueryParameter("track_name", title)
                .appendQueryParameter("artist_name", artist);
        if (album != null && !album.isEmpty()) exact.appendQueryParameter("album_name", album);
        if (durationS > 0) exact.appendQueryParameter("duration", String.valueOf(durationS));
        String body = httpGet(exact.build().toString());
        if (body != null) {
            JSONObject o = parseObject(body);
            if (o != null) {
                if (o.optBoolean("instrumental")) return null;
                Track tr = parse(o.optString("syncedLyrics", null));
                if (tr != null) return tr;
            }
        }
        String cleanTitle = DECOR.matcher(title).replaceAll("").trim();
        if (cleanTitle.isEmpty()) cleanTitle = title;
        String search = Uri.parse(API + "search").buildUpon()
                .appendQueryParameter("track_name", cleanTitle)
                .appendQueryParameter("artist_name", primaryArtist(artist))
                .build().toString();
        body = httpGet(search);
        if (body == null) return null;
        JSONArray arr;
        try {
            arr = new JSONArray(body);
        } catch (Throwable t) {
            return null;
        }
        Track fallback = null;
        for (int i = 0; i < arr.length() && i < 20; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || o.optBoolean("instrumental")) continue;
            String synced = o.optString("syncedLyrics", null);
            if (synced == null || synced.isEmpty() || "null".equals(synced)) continue;
            long d = Math.round(o.optDouble("duration", -1));
            boolean durationOk = durationS <= 0 || d <= 0 || Math.abs(d - durationS) <= DURATION_TOLERANCE_S;
            if (durationOk) {
                Track tr = parse(synced);
                if (tr != null) return tr;
            } else if (fallback == null && durationS <= 0) {
                fallback = parse(synced);
            }
        }
        return fallback;
    }

    private static String primaryArtist(String artist) {
        String a = artist;
        for (String sep : new String[] {", ", " & ", " feat. ", " feat ", " ft. ", " x ", " / ", "; "}) {
            int i = a.toLowerCase(Locale.ROOT).indexOf(sep);
            if (i > 0) a = a.substring(0, i);
        }
        return a.trim();
    }

    private static JSONObject parseObject(String body) {
        try {
            return new JSONObject(body);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Returns the response body, null on 404, throws on network or server errors (retried later). */
    private static String httpGet(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("User-Agent", USER_AGENT);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) return null;
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_BODY) throw new IOException("response too large");
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    // ---- LRC parsing ----

    static Track parse(String lrc) {
        if (lrc == null || lrc.isEmpty() || "null".equals(lrc)) return null;
        long offset = 0;
        List<long[]> stamps = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (String raw : lrc.split("\r?\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            Matcher off = OFFSET.matcher(line);
            if (off.find()) {
                try {
                    offset = Long.parseLong(off.group(1));
                } catch (NumberFormatException ignored) {
                }
                continue;
            }
            Matcher m = STAMP.matcher(line);
            int end = 0;
            List<Long> times = null;
            while (m.find() && m.start() == end) {
                long min = Long.parseLong(m.group(1));
                long sec = Long.parseLong(m.group(2));
                long ms = 0;
                String frac = m.group(3);
                if (frac != null) {
                    ms = Long.parseLong(frac);
                    for (int i = frac.length(); i < 3; i++) ms *= 10;
                }
                if (times == null) times = new ArrayList<>(1);
                times.add(min * 60_000L + sec * 1000L + ms);
                end = m.end();
            }
            if (times == null) continue;
            String text = line.substring(end).trim();
            for (long t : times) {
                stamps.add(new long[] {t, texts.size()});
                texts.add(text);
            }
        }
        if (stamps.size() < 2) return null;
        Collections.sort(stamps, (x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));
        List<Long> times = new ArrayList<>(stamps.size() + 1);
        List<String> lines = new ArrayList<>(stamps.size() + 1);
        for (long[] st : stamps) {
            long t = Math.max(0, st[0] - offset);
            String text = texts.get((int) st[1]);
            // An instrumental break is an empty line; consecutive empty lines are one break.
            if (text.isEmpty() && !lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) continue;
            times.add(t);
            lines.add(text);
        }
        // Breaks too short to animate are dropped.
        for (int i = lines.size() - 2; i >= 0; i--) {
            if (lines.get(i).isEmpty() && times.get(i + 1) - times.get(i) < MIN_BREAK_MS) {
                times.remove(i);
                lines.remove(i);
            }
        }
        // A long intro before the first sung line is shown as a break too.
        if (!lines.isEmpty() && !lines.get(0).isEmpty() && times.get(0) >= MIN_INTRO_MS) {
            times.add(0, 0L);
            lines.add(0, "");
        }
        int n = Math.min(MAX_LINES, lines.size());
        if (n < 2) return null;
        long[] outTimes = new long[n];
        String[] outLines = new String[n];
        for (int i = 0; i < n; i++) {
            outTimes[i] = times.get(i);
            outLines[i] = lines.get(i);
        }
        return new Track(outTimes, outLines);
    }
}
