/*
 * Broadcast Atlas counter for Android and Android TV 1.0.0 | CC0 (public domain)
 * Guide: https://broadcastatlas.com/developers/apps#android
 *
 * Counts whole minutes of real playback per channel and reports them, at most
 * once an hour, to https://broadcastatlas.com/api/v1/report. It sends only
 * channel IDs, minutes, the period, your app's name and version and the random
 * key the API gave it. It stores only that key and the viewer's opt-out. No
 * user ID, no device ID. Minutes wait in memory only, so they are lost if the
 * app is closed before they are sent.
 *
 *   BroadcastAtlas.start(context, "MyPlayer", "1.0");  // once, in onCreate
 *   BroadcastAtlas.watching("DW.de@English");         // picture and sound are really playing
 *   BroadcastAtlas.stopped();                          // paused, buffering, muted, ended or left
 *   BroadcastAtlas.optOut();                           // your "Don't count my viewing" switch
 *
 * Android 6 (API 23) and up, no dependencies, needs only the INTERNET
 * permission. Reports need Android 7.1.1 or newer: older versions lack our
 * root certificate. Call it from any thread, in one process of your app. It never
 * throws into your app.
 */
package com.broadcastatlas.ratings;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TimeZone;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BroadcastAtlas {
    public static final String VERSION = "1.0.0";

    static final String API = "https://broadcastatlas.com/api/v1/report";
    private static final String TAG = "BroadcastAtlas";
    private static final long TICK_MS = 15_000;

    private static Counter counter;
    private static ScheduledThreadPoolExecutor worker;
    private static boolean armed;
    private static Boolean choiceBeforeStart;
    private static int follower;

    private BroadcastAtlas() {}

    // ------------------------------------------------------------ public calls

    /** Call once, before watching(). Calling it again is harmless. */
    public static void start(Context context, String appName, String appVersion) {
        start(context, appName, appVersion, false);
    }

    /**
     * With test = true, reports use a test key: they are checked and stored but
     * never counted. They go out every five minutes instead of every hour, and
     * the log (tag BroadcastAtlas) says how each one went.
     */
    public static synchronized void start(Context context, String appName, String appVersion, boolean test) {
        try {
            if (counter == null) {
                worker = new ScheduledThreadPoolExecutor(2, new ThreadFactory() {
                    @Override public Thread newThread(Runnable task) {
                        Thread thread = new Thread(task, "broadcast-atlas");
                        thread.setDaemon(true);
                        return thread;
                    }
                });
                worker.setKeepAliveTime(60, TimeUnit.SECONDS);
                worker.allowCoreThreadTimeOut(true);
                // Never backed up, so two devices never share one key.
                File file = new File(context.getApplicationContext().getNoBackupFilesDir(), "broadcastatlas.properties");
                counter = new Counter(new DeviceClock(), new Https(), worker, file);
            }
            counter.setApp(appName, appVersion, test);
            if (choiceBeforeStart != null) counter.setOff(choiceBeforeStart);
            choiceBeforeStart = null;
            arm();
        } catch (Throwable error) { quiet(error); }
    }

    /**
     * This channel is really playing from now on: its Broadcast Atlas slug or
     * its iptv-org ID (both are in our API's channel replies). Counts until
     * stopped() or the next watching(). Safe to repeat.
     */
    public static synchronized void watching(String channelId) {
        follower++;
        watch(channelId, Long.MAX_VALUE);
    }

    /** Playback paused, is buffering, was muted, ended, or the viewer left the channel. */
    public static synchronized void stopped() {
        follower++;
        watch(null, 0);
    }

    /** The viewer doesn't want to be counted: drops unsent minutes and the key, and remembers the choice on this device. */
    public static synchronized void optOut() { choose(true); }

    /** Undoes optOut(). */
    public static synchronized void optIn() { choose(false); }

    /** Did the viewer opt out? For your switch; right once start() was called. */
    public static synchronized boolean optedOut() {
        try {
            return counter != null ? counter.isOff() : choiceBeforeStart != null && choiceBeforeStart;
        } catch (Throwable error) { quiet(error); return true; }
    }

    /** True when minutes would count now: started with a valid app name, not opted out. */
    public static synchronized boolean counting() {
        try { return counter != null && counter.allowed(); } catch (Throwable error) { quiet(error); return false; }
    }

    // ------------------------------------------- for BroadcastAtlasMedia3.java

    /** A player follower takes over; the next watching() or stopped() ends its turn. */
    static synchronized int follow() { return ++follower; }

    /** Counts for at most forMs more, unless renewed. Null: not playing. False: this follower's turn is over. */
    static synchronized boolean follow(int turn, String channelId, long forMs) {
        if (turn != follower) return false;
        watch(channelId, forMs);
        return true;
    }

    // ---------------------------------------------------------------- plumbing

    private static void watch(String channelId, long forMs) {
        try {
            if (counter == null) return;
            counter.watch(channelId, forMs);
            arm();
        } catch (Throwable error) { quiet(error); }
    }

    private static void choose(boolean off) {
        try {
            if (counter == null) { choiceBeforeStart = off; return; }
            counter.setOff(off);
            arm();
        } catch (Throwable error) { quiet(error); }
    }

    /** One timer, running only while something plays or waits to be sent. */
    private static void arm() {
        if (armed || worker == null || !counter.needsTicks()) return;
        armed = true;
        worker.schedule(new Runnable() {
            @Override public void run() {
                try { counter.tick(); } catch (Throwable error) { quiet(error); }
                synchronized (BroadcastAtlas.class) {
                    armed = false;
                    try { arm(); } catch (Throwable error) { quiet(error); }
                }
            }
        }, TICK_MS, TimeUnit.MILLISECONDS);
    }

    /** Tests put their own counter here. */
    static synchronized void install(Counter testCounter) { counter = testCounter; }

    static void quiet(Throwable error) {
        try { Log.d(TAG, "ignored: " + error); } catch (Throwable ignored) { /* never into the app */ }
    }

    static void say(String message) {
        try { Log.i(TAG, message); } catch (Throwable ignored) { /* never into the app */ }
    }

    interface Clock {
        /** The device's date and time, which can be wrong or change. */
        long wall();
        /** Milliseconds since boot, sleep included; never jumps. */
        long steady();
    }

    interface Http { Reply post(String address, String json); }

    static final class Reply {
        /** The connection failed, so nothing was sent. */
        static final int NOT_SENT = 0;
        /** Sent, but no answer came: it may have been stored. */
        static final int NO_ANSWER = -1;

        final int status;
        final String body;
        final String retryAfter;
        /** The server's own time (its Date header), or 0. */
        final long date;

        Reply(int status, String body, String retryAfter, long date) {
            this.status = status; this.body = body == null ? "" : body; this.retryAfter = retryAfter; this.date = date;
        }
        boolean ok() { return status >= 200 && status < 300; }
    }

    // --------------------------------------------------------------- the rules

    /** All counting and reporting rules, without Android, so tests can run it. */
    static final class Counter {
        static final long MINUTE = 60_000, HOUR = 60 * MINUTE, DAY = 24 * HOUR;
        /** The API takes periods starting within the last 48 hours; the margin covers a slow request. */
        static final long KEEP = 48 * HOUR - 5 * MINUTE;
        /** A longer silence means the device slept: that time is not counted. */
        static final long MAX_GAP = 35_000;
        /** Wait this long after an hour ends, for device clocks that run a little fast. */
        static final long GRACE = 2 * MINUTE;
        static final long TEST_SLOT = 5 * MINUTE;
        static final int MAX_ENTRIES = 100;
        private static final int MAX_SPANS = 5000;
        /** 2026-12-01: a clock before this has not been set yet. */
        private static final long CLOCK_IS_SET = 1_796_083_200_000L;

        private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ._+-]*");
        // A slug or an iptv-org ID. A stream address never fits, so it is never sent.
        private static final Pattern CHANNEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.+-]{0,159}(@[A-Za-z0-9_.+-]{1,60})?");
        private static final Pattern KEY = Pattern.compile("bar_[A-Za-z0-9_-]{43}");
        private static final Pattern REPLY_KEY = Pattern.compile("\"key\"\\s*:\\s*\"(bar_[A-Za-z0-9_-]{43})\"");
        private static final Pattern REPLY_TEST = Pattern.compile("\"test\"\\s*:\\s*true");
        private static final Pattern REPLY_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([a-z_]{1,40})\"");
        private static final Pattern REPLY_DROPPED = Pattern.compile("\"dropped\"\\s*:\\s*(\\d{1,6})");

        /** One stretch of playback, in steady time, so a clock change can't bend it. */
        private static final class Span {
            final String channel;
            long from, to;
            Span(String channel, long from, long to) { this.channel = channel; this.from = from; this.to = to; }
        }

        private static final class Report {
            long start, end, endSteady, minutes;
            String entries;
        }

        private final Clock clock;
        private final Http http;
        private final Executor network;
        private final File file;

        private String app;
        private boolean test, off, blocked, busy;
        private String key, testKey;
        private String channel;
        private long last, watchEnds;
        private final List<Span> spans = new ArrayList<Span>();
        /** Sent without an answer: resent exactly as it was, so it replaces itself and never counts twice. */
        private Report unanswered;
        private long reportedUntil = Long.MIN_VALUE, pausedUntil = Long.MIN_VALUE, nextReport = Long.MIN_VALUE;
        /** Real time minus steady time, from the server's Date header; null until its first answer. */
        private Long serverOffset;
        /** Rises when unsent minutes are dropped, so a late answer can't bring them back. */
        private int generation;

        Counter(Clock clock, Http http, Executor network, File file) {
            this.clock = clock; this.http = http; this.network = network; this.file = file;
            load();
        }

        synchronized void setApp(String name, String version, boolean testMode) {
            checkpoint();
            String cleanName = label(name, 64), cleanVersion = version == null ? null : label(version, 32);
            if (cleanName == null || (version != null && cleanVersion == null)) {
                app = null;
                say("Nothing is counted: the app name (64 characters at most) and version (32 at most) must start with a letter or digit, then only letters, digits, spaces and . _ + -");
            } else {
                app = "{\"name\":\"" + cleanName + "\"" + (cleanVersion == null ? "" : ",\"version\":\"" + cleanVersion + "\"") + "}";
            }
            if (testMode != test) { forget(); reportedUntil = nextReport = pausedUntil = Long.MIN_VALUE; blocked = false; }
            test = testMode;
        }

        synchronized void watch(String channelId, long forMs) {
            checkpoint();
            String id = channelId == null ? null : channelId.trim();
            if (id != null && !CHANNEL.matcher(id).matches()) {
                if (test) say("Not counted: the channel must be a Broadcast Atlas slug or an iptv-org ID such as DW.de@English");
                id = null;
            }
            channel = id;
            watchEnds = forMs >= Long.MAX_VALUE - last ? Long.MAX_VALUE : last + forMs;
        }

        synchronized void setOff(boolean optedOut) {
            checkpoint();
            if (off == optedOut) return;
            off = optedOut;
            if (off) { key = null; testKey = null; forget(); }
            save();
        }

        synchronized boolean isOff() { return off; }
        synchronized boolean allowed() { return app != null && !off && !blocked; }
        synchronized boolean needsTicks() { return allowed() && (channel != null || !spans.isEmpty() || unanswered != null); }

        /** Every 15 seconds: credits the time that passed and sends what is due. */
        void tick() {
            synchronized (this) {
                checkpoint();
                if (busy || !due()) return;
                busy = true;
            }
            try {
                network.execute(new Runnable() {
                    @Override public void run() {
                        try { send(); } catch (Throwable error) { quiet(error); } finally { idle(); }
                    }
                });
            } catch (RuntimeException refused) { idle(); }
        }

        private synchronized void idle() { busy = false; }

        // Credits the time since the last call if a channel was playing then.
        private void checkpoint() {
            long now = clock.steady(), end = Math.min(now, watchEnds);
            if (!allowed()) forget();
            else if (channel != null && end > last && now - last <= MAX_GAP) {
                Span latest = spans.isEmpty() ? null : spans.get(spans.size() - 1);
                if (latest != null && latest.to == last && latest.channel.equals(channel)) latest.to = end;
                else spans.add(new Span(channel, last, end));
                if (spans.size() > MAX_SPANS) spans.remove(0);
            }
            last = now;
        }

        private void forget() {
            spans.clear();
            unanswered = null;
            generation++;
        }

        // ---------------------------------------------------------- what to send

        private long offset() { return serverOffset != null ? serverOffset : clock.wall() - clock.steady(); }
        private long slot() { return test ? TEST_SLOT : HOUR; }

        private boolean due() {
            long now = clock.steady();
            return allowed() && now >= nextReport && now >= pausedUntil && next() != null;
        }

        /** The report to send now: an unanswered one first, else the oldest finished hours of one UTC day. */
        private Report next() {
            long offset = offset(), now = clock.steady() + offset, slot = slot();
            if (now < CLOCK_IS_SET) return null;
            long oldest = Math.max(ceil(now - KEEP, slot), reportedUntil);
            if (unanswered != null && unanswered.start < now - KEEP) unanswered = null;
            if (unanswered != null) return unanswered;
            cut(oldest - offset);
            long finished = floor(now - GRACE, slot);
            while (!spans.isEmpty()) {
                Report report = new Report();
                report.start = floor(spans.get(0).from + offset, slot);
                report.end = Math.min(finished, floor(report.start, DAY) + DAY);
                if (report.end <= report.start) return null;
                report.endSteady = report.end - offset;
                Map<String, Long> watched = new HashMap<String, Long>();
                for (Span span : spans) {
                    long ms = Math.min(span.to, report.endSteady) - span.from;
                    if (ms <= 0) break;
                    Long before = watched.get(span.channel);
                    watched.put(span.channel, (before == null ? 0 : before) + ms);
                }
                List<Map.Entry<String, Long>> most = new ArrayList<Map.Entry<String, Long>>(watched.entrySet());
                Collections.sort(most, new Comparator<Map.Entry<String, Long>>() {
                    @Override public int compare(Map.Entry<String, Long> a, Map.Entry<String, Long> b) {
                        int byTime = b.getValue().compareTo(a.getValue());
                        return byTime != 0 ? byTime : a.getKey().compareTo(b.getKey());
                    }
                });
                StringBuilder entries = new StringBuilder();
                for (int i = 0; i < most.size() && i < MAX_ENTRIES; i++) {
                    long minutes = most.get(i).getValue() / MINUTE;
                    if (minutes == 0) break;
                    entries.append(i == 0 ? "" : ",").append("{\"channel\":\"").append(most.get(i).getKey())
                        .append("\",\"minutes\":").append(minutes).append('}');
                    report.minutes += minutes;
                }
                if (report.minutes > 0) { report.entries = entries.toString(); return report; }
                cut(report.endSteady); // Less than a whole minute on every channel.
            }
            return null;
        }

        /** Drops playback before this steady time. */
        private void cut(long before) {
            while (!spans.isEmpty() && spans.get(0).to <= before) spans.remove(0);
            if (!spans.isEmpty() && spans.get(0).from < before) spans.get(0).from = before;
        }

        // -------------------------------------------------------------- sending

        private void send() {
            String useKey, appNow;
            boolean asTest;
            int turn;
            synchronized (this) {
                if (!allowed() || next() == null) return;
                nextReport = clock.steady() + slot(); // One report an hour at most, whatever happens to it.
                asTest = test; turn = generation; appNow = app;
                useKey = asTest ? testKey : key;
            }
            if (useKey == null) {
                // The key comes first, so a report whose answer got lost can be resent safely.
                Reply reply = http.post(API + "/key" + (asTest ? "?test=1" : ""), "{\"app\":" + appNow + "}");
                synchronized (this) {
                    learnTime(reply);
                    if (turn != generation) return;
                    Matcher found = REPLY_KEY.matcher(reply.body);
                    if (!reply.ok() || !found.find() || REPLY_TEST.matcher(reply.body).find() != asTest) {
                        if (asks(reply)) pause(reply);
                        if (asTest) say("No test key yet: " + describe(reply));
                        return;
                    }
                    useKey = found.group(1);
                    if (asTest) testKey = useKey; else key = useKey;
                    save();
                }
            }
            Report report;
            synchronized (this) {
                if (turn != generation || !allowed()) return;
                report = next();
                if (report == null) return;
            }
            Reply reply = http.post(API, "{\"key\":\"" + useKey + "\",\"app\":" + appNow + ",\"period\":{\"start\":\"" + iso(report.start)
                + "\",\"end\":\"" + iso(report.end) + "\"},\"entries\":[" + report.entries + "]}");
            synchronized (this) {
                learnTime(reply);
                if (asTest) say("Test report, " + report.minutes + " minutes: " + describe(reply));
                if (turn == generation) settle(report, reply);
            }
        }

        private void settle(Report report, Reply reply) {
            String code = code(reply);
            if (reply.ok()) done(report);
            else if (reply.status == Reply.NOT_SENT) return; // Offline: the minutes wait.
            else if (reply.status == 401) { // Unknown key: the next report gets a new one.
                if (test) testKey = null; else key = null;
                save();
            } else if (reply.status == 403) { blocked = true; forget(); }
            else if (reply.status == 429) {
                if (code.endsWith("_minutes_limit")) done(report); // Would be refused again.
                else pause(reply);
            } else if (reply.status >= 400 && reply.status < 500) {
                // A wrong device clock: learnTime() now knows better, so the next report has the right hours.
                if (code.equals("invalid_period") && report != unanswered && reply.date > 0) return;
                done(report);
            } else { // No answer or a server problem: it may be stored, so resend exactly this one later.
                if (reply.status == 503) pause(reply);
                if (report != unanswered) { done(report); unanswered = report; }
            }
        }

        private void done(Report report) {
            if (report == unanswered) { unanswered = null; return; }
            cut(report.endSteady);
            reportedUntil = Math.max(reportedUntil, report.end);
        }

        private static boolean asks(Reply reply) { return reply.status == 429 || reply.status == 503; }

        private void pause(Reply reply) {
            long seconds = 3600;
            try { seconds = Long.parseLong(reply.retryAfter.trim()); } catch (RuntimeException absent) { /* an hour */ }
            pausedUntil = clock.steady() + Math.min(Math.max(seconds, 60), 172_800) * 1000;
        }

        private void learnTime(Reply reply) {
            if (reply.date >= CLOCK_IS_SET) serverOffset = reply.date - clock.steady();
        }

        private static String code(Reply reply) {
            Matcher found = REPLY_CODE.matcher(reply.body);
            return found.find() ? found.group(1) : "";
        }

        private static String describe(Reply reply) {
            if (reply.status == Reply.NOT_SENT) return "no connection, trying again later";
            if (reply.status == Reply.NO_ANSWER) return "no answer, sending the same report again later";
            if (!reply.ok()) return "refused, " + reply.status + " " + code(reply);
            Matcher dropped = REPLY_DROPPED.matcher(reply.body);
            return "stored as a test, never counted; channels not in the catalog: " + (dropped.find() ? dropped.group(1) : "?");
        }

        // -------------------------------------------------- key and opt-out file

        private void load() {
            if (!file.exists()) return;
            try {
                Properties saved = new Properties();
                InputStream in = new FileInputStream(file);
                try { saved.load(in); } finally { in.close(); }
                off = "yes".equals(saved.getProperty("opted_out"));
                key = validKey(saved.getProperty("key"));
                testKey = validKey(saved.getProperty("test_key"));
            } catch (Exception unreadable) { off = true; } // It may hold an opt-out: respect it.
        }

        private static String validKey(String value) { return value != null && KEY.matcher(value).matches() ? value : null; }

        private void save() {
            try {
                String saved = (off ? "opted_out=yes\n" : "") + (key == null ? "" : "key=" + key + "\n")
                    + (testKey == null ? "" : "test_key=" + testKey + "\n");
                if (saved.isEmpty()) { file.delete(); return; }
                File next = new File(file.getPath() + ".new");
                OutputStream out = new FileOutputStream(next);
                try { out.write(saved.getBytes("UTF-8")); } finally { out.close(); }
                if (!next.renameTo(file)) quiet(new java.io.IOException("could not save"));
            } catch (Exception error) { quiet(error); }
        }

        // -------------------------------------------------------- small helpers

        private static String label(String value, int max) {
            String text = value == null ? "" : value.trim();
            return text.length() <= max && NAME.matcher(text).matches() ? text : null;
        }

        private static long floor(long time, long step) { return time - ((time % step) + step) % step; }
        private static long ceil(long time, long step) { return floor(time + step - 1, step); }

        private static String iso(long time) {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.format(new Date(time));
        }
    }

    // ------------------------------------------------------- Android and HTTPS

    private static final class DeviceClock implements Clock {
        @Override public long wall() { return System.currentTimeMillis(); }
        @Override public long steady() { return SystemClock.elapsedRealtime(); }
    }

    static final class Https implements Http {
        @Override public Reply post(String address, String json) {
            HttpURLConnection connection = null;
            boolean sending = false;
            try {
                byte[] body = json.getBytes("UTF-8");
                connection = (HttpURLConnection) new URL(address).openConnection();
                connection.setConnectTimeout(10_000);
                connection.setReadTimeout(20_000);
                connection.setInstanceFollowRedirects(false);
                connection.setUseCaches(false);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                connection.setRequestProperty("Content-Type", "application/json");
                // Android's own User-Agent would name the device model.
                connection.setRequestProperty("User-Agent", "BroadcastAtlasAndroid/" + VERSION);
                connection.connect();
                sending = true;
                OutputStream out = connection.getOutputStream();
                try { out.write(body); } finally { out.close(); }
                int status = connection.getResponseCode();
                if (status < 100) return new Reply(Reply.NO_ANSWER, null, null, 0);
                return new Reply(status, text(status < 400 ? connection.getInputStream() : connection.getErrorStream()),
                    connection.getHeaderField("Retry-After"), connection.getDate());
            } catch (Throwable error) {
                quiet(error);
                return new Reply(sending ? Reply.NO_ANSWER : Reply.NOT_SENT, null, null, 0);
            } finally {
                if (connection != null) connection.disconnect();
            }
        }

        private static String text(InputStream in) throws java.io.IOException {
            if (in == null) return "";
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[2048];
                for (int read; out.size() < 16_384 && (read = in.read(buffer)) > 0; ) out.write(buffer, 0, read);
                return out.toString("UTF-8");
            } finally { in.close(); }
        }
    }
}
