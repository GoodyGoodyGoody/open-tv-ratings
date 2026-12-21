package com.broadcastatlas.ratings;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.Player;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** Plain Java tests: a fake clock and a fake API, no Android and no network. Run: ./test.sh */
public final class BroadcastAtlasTest {
    static final long SECOND = 1000, MINUTE = 60 * SECOND, HOUR = 60 * MINUTE, DAY = 24 * HOUR;
    static final long NOON = Instant.parse("2026-12-21T12:00:00Z").toEpochMilli();
    static final String KEY = "bar_" + repeat("k", 43), TEST_KEY = "bar_" + repeat("t", 43);

    static String repeat(String text, int times) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++) out.append(text);
        return out.toString();
    }

    /** The device: its clock (which may be wrong), real time, its storage and the API's answers. */
    static final class Device implements BroadcastAtlas.Clock, BroadcastAtlas.Http {
        final List<String> sent = new ArrayList<String>();
        final List<Long> sentAt = new ArrayList<Long>();
        final List<String> keyCalls = new ArrayList<String>();
        long steady = 5 * HOUR, real = NOON, clockError = 0;
        int status = 200;
        String code = "", retryAfter = null;
        Runnable beforeAnswer;
        File file;
        BroadcastAtlas.Counter counter;

        Device() throws Exception {
            file = File.createTempFile("broadcastatlas", ".properties");
            file.delete();
            file.deleteOnExit();
            restart();
            counter.setApp("MyPlayer", "1.0", false);
        }
        void restart() {
            counter = new BroadcastAtlas.Counter(this, this, new Executor() {
                @Override public void execute(Runnable task) { task.run(); }
            }, file);
        }
        @Override public long wall() { return real + clockError; }
        @Override public long steady() { return steady; }

        /** Time passes, with the 15 second timer. */
        void pass(long ms) {
            for (long left = ms; left > 0; left -= 15 * SECOND) {
                long step = Math.min(left, 15 * SECOND);
                steady += step; real += step;
                counter.tick();
                Handler.runDue(step);
            }
        }
        void sleep(long ms) { steady += ms; real += ms; }
        void answer(int newStatus, String newCode, String newRetryAfter) { status = newStatus; code = newCode; retryAfter = newRetryAfter; }

        @Override public BroadcastAtlas.Reply post(String address, String json) {
            if (beforeAnswer != null) beforeAnswer.run();
            if (status == BroadcastAtlas.Reply.NOT_SENT) return new BroadcastAtlas.Reply(status, null, null, 0);
            boolean askedTest = address.endsWith("?test=1");
            if (address.contains("/key")) {
                keyCalls.add(address + " " + json);
                if (status != 200) return refusal();
                return new BroadcastAtlas.Reply(200, "{\"key\":\"" + (askedTest ? TEST_KEY : KEY) + "\",\"test\":" + askedTest + "}", null, real);
            }
            check(address.equals("https://broadcastatlas.com/api/v1/report"), address);
            sent.add(json); sentAt.add(steady);
            // For the site's own test, which reads each report with the API's real parser.
            System.out.println("BODY " + real + " " + json);
            if (status != 200) return refusal();
            long end = Instant.parse(json.replaceAll(".*\"end\":\"([^\"]+)\".*", "$1")).toEpochMilli();
            if (end > real) return new BroadcastAtlas.Reply(400, "{\"error\":{\"code\":\"invalid_period\",\"message\":\"\"}}", null, real);
            return new BroadcastAtlas.Reply(200, "{\"key\":\"" + KEY + "\",\"test\":" + json.contains(TEST_KEY) + ",\"dropped\":0}", null, real);
        }
        BroadcastAtlas.Reply refusal() {
            if (status == BroadcastAtlas.Reply.NO_ANSWER) return new BroadcastAtlas.Reply(status, null, null, 0);
            return new BroadcastAtlas.Reply(status, "{\"error\":{\"code\":\"" + code + "\",\"message\":\"\"}}", retryAfter, real);
        }
        String stored() throws Exception {
            return file.exists() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
        }
    }

    static int checks = 0;
    static void check(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }
    static void same(Object actual, Object expected) { check(expected.equals(actual), "expected " + expected + "\n     got " + actual); }
    static String entry(String channel, int minutes) { return "{\"channel\":\"" + channel + "\",\"minutes\":" + minutes + "}"; }
    static String report(String key, String start, String end, String entries) {
        return "{\"key\":\"" + key + "\",\"app\":{\"name\":\"MyPlayer\",\"version\":\"1.0\"},\"period\":{\"start\":\"" + start
            + "\",\"end\":\"" + end + "\"},\"entries\":[" + entries + "]}";
    }
    static String hour(String start, String end, String entries) {
        return report(KEY, "2026-12-21T" + start + ":00Z", "2026-12-21T" + end + ":00Z", entries);
    }

    interface Test { void run() throws Exception; }
    static int failed = 0;
    static void test(String name, Test test) {
        try { test.run(); System.out.println("ok   " + name); }
        catch (Throwable error) { failed++; System.out.println("FAIL " + name); error.printStackTrace(System.out); }
    }

    public static void main(String[] args) {
        test("whole minutes, one report after the hour, in the API's exact shape", new Test() { public void run() throws Exception {
            Device d = new Device();
            d.counter.watch("DW.de@English", Long.MAX_VALUE);
            d.pass(20 * MINUTE + 50 * SECOND);
            d.counter.watch(null, 0);
            d.pass(HOUR);
            same(d.sent.size(), 1);
            same(d.sent.get(0), hour("12:00", "13:00", entry("DW.de@English", 20)));
            same(d.keyCalls.toString(), "[https://broadcastatlas.com/api/v1/report/key {\"app\":{\"name\":\"MyPlayer\",\"version\":\"1.0\"}}]");
            d.pass(5 * HOUR);
            same(d.sent.size(), 1);
        } });

        test("pauses don't count, and short stretches add up", new Test() { public void run() throws Exception {
            Device d = new Device();
            for (int i = 0; i < 6; i++) {
                d.counter.watch("dw-news-ea05b41f", Long.MAX_VALUE); d.pass(90 * SECOND);
                d.counter.watch(null, 0); d.pass(4 * MINUTE);
            }
            d.pass(HOUR);
            same(d.sent.get(0), hour("12:00", "13:00", entry("dw-news-ea05b41f", 9)));
        } });

        test("a channel change splits the minutes; most watched first; under a minute is left out", new Test() { public void run() throws Exception {
            Device d = new Device();
            d.counter.watch("A.us", Long.MAX_VALUE); d.pass(10 * MINUTE);
            d.counter.watch("B.uk", Long.MAX_VALUE); d.pass(20 * MINUTE);
            d.counter.watch("C.de", Long.MAX_VALUE); d.pass(45 * SECOND);
            d.counter.watch("A.us", Long.MAX_VALUE); d.pass(5 * MINUTE);
            d.counter.watch(null, 0); d.pass(HOUR);
            same(d.sent.get(0), hour("12:00", "13:00", entry("B.uk", 20) + "," + entry("A.us", 15)));
        } });

        test("all day: never two reports within an hour, no overlap, never more than the time passed", new Test() { public void run() throws Exception {
            Device d = new Device();
            d.counter.watch("A.us", Long.MAX_VALUE);
            d.pass(30 * HOUR);
            int total = 0;
            String lastEnd = "";
            for (int i = 0; i < d.sent.size(); i++) {
                String body = d.sent.get(i);
                if (i > 0) check(d.sentAt.get(i) - d.sentAt.get(i - 1) >= HOUR, "two reports within an hour");
                String start = body.replaceAll(".*\"start\":\"([^\"]+)\".*", "$1");
                check(start.compareTo(lastEnd) >= 0, "overlap: " + body);
                lastEnd = body.replaceAll(".*\"end\":\"([^\"]+)\".*", "$1");
                same(start.substring(0, 10), Instant.parse(lastEnd).minusMillis(1).toString().substring(0, 10));
                total += Integer.parseInt(body.replaceAll(".*\"minutes\":(\\d+).*", "$1"));
            }
            check(total >= 28 * 60 && total <= 30 * 60, "total " + total);
        } });

        test("a sleeping device and a silent timer don't count", new Test() { public void run() throws Exception {
            Device d = new Device();
            d.counter.watch("A.us", Long.MAX_VALUE); d.pass(10 * MINUTE);
            d.sleep(30 * MINUTE);
            d.pass(5 * MINUTE + 15 * SECOND); // The first timer after the sleep only notices it.
            d.counter.watch(null, 0); d.pass(HOUR);
            same(d.sent.get(0), hour("12:00", "13:00", entry("A.us", 15)));
        } });

        test("a clock change neither adds, loses nor misdates minutes", new Test() { public void run() throws Exception {
            // Three hours slow, put right while watching.
            Device d = new Device();
            d.clockError = -3 * HOUR;
            d.counter.watch("A.us", Long.MAX_VALUE); d.pass(10 * MINUTE);
            d.clockError = 0;
            d.pass(10 * MINUTE);
            d.counter.watch(null, 0); d.pass(HOUR);
            same(d.sent.toString(), "[" + hour("12:00", "13:00", entry("A.us", 20)) + "]");
            // Never set (1970): nothing goes out until it is.
            Device box = new Device();
            box.clockError = -NOON;
            box.counter.watch("A.us", Long.MAX_VALUE); box.pass(2 * HOUR + 10 * MINUTE);
            same(box.sent.size(), 0);
            box.clockError = 0; box.pass(MINUTE);
            same(box.sent.toString(), "[" + hour("12:00", "14:00", entry("A.us", 120)) + "]");
            // Set back an hour after a report: no hour is reported twice.
            Device back = new Device();
            back.counter.watch("A.us", Long.MAX_VALUE); back.pass(HOUR + 10 * MINUTE);
            back.clockError = -HOUR; back.pass(HOUR);
            same(back.sent.get(1), hour("13:00", "14:00", entry("A.us", 60)));
        } });

        test("a clock running ahead: the API's own time puts the hours right", new Test() { public void run() throws Exception {
            Device d = new Device();
            Files.write(d.file.toPath(), ("key=" + KEY + "\n").getBytes(StandardCharsets.UTF_8));
            d.restart(); d.counter.setApp("MyPlayer", "1.0", false);
            d.clockError = 5 * HOUR;
            d.counter.watch("A.us", Long.MAX_VALUE); d.pass(30 * MINUTE);
            d.counter.watch(null, 0); d.pass(3 * HOUR);
            same(d.sent.size(), 2); // Refused as in the future, then right.
            same(d.sent.get(1), hour("12:00", "14:00", entry("A.us", 30)));
        } });

        test("offline: minutes wait and go in one report when the network is back", new Test() { public void run() throws Exception {
            Device d = new Device();
            d.answer(BroadcastAtlas.Reply.NOT_SENT, "", null);
            d.counter.watch("A.us", Long.MAX_VALUE); d.pass(90 * MINUTE);
            d.counter.watch(null, 0); d.pass(90 * MINUTE);
            same(d.sent.size(), 0);
            d.answer(200, "", null); d.pass(HOUR + MINUTE);
            same(d.sent.size(), 1);
            check(d.sent.get(0).endsWith("\"entries\":[" + entry("A.us", 90) + "]}"), d.sent.get(0));
            check(d.sent.get(0).contains("\"start\":\"2026-12-21T12:00:00Z\""), d.sent.get(0));
        } });

        test("offline for days: kept up to 48 hours, one UTC day a report", new Test() { public void run() throws Exception {
            Device d = new Device();
            d.answer(BroadcastAtlas.Reply.NOT_SENT, "", null);
            d.counter.watch("Old.us", Long.MAX_VALUE); d.pass(HOUR);
            d.counter.watch(null, 0); d.pass(29 * HOUR);
            d.counter.watch("New.us", Long.MAX_VALUE); d.pass(8 * HOUR);
            d.counter.watch(null, 0); d.pass(12 * HOUR);
            d.answer(200, "", null); d.pass(4 * HOUR);
            for (String body : d.sent) check(!body.contains("Old.us"), "older than 48 hours: " + body);
            same(d.sent.size(), 2);
            check(d.sent.get(0).contains("\"start\":\"2026-12-22T18:00:00Z\",\"end\":\"2026-12-23T00:00:00Z\"") && d.sent.get(0).contains(entry("New.us", 360)), d.sent.get(0));
            check(d.sent.get(1).contains("\"start\":\"2026-12-23T00:00:00Z\"") && d.sent.get(1).contains(entry("New.us", 120)), d.sent.get(1));
        } });

        test("no answer: exactly the same report goes again, never a second count", new Test() { public void run() throws Exception {
            for (int status : new int[] { BroadcastAtlas.Reply.NO_ANSWER, 500, 502 }) {
                Device d = new Device();
                Files.write(d.file.toPath(), ("key=" + KEY + "\n").getBytes(StandardCharsets.UTF_8));
                d.restart(); d.counter.setApp("MyPlayer", "1.0", false);
                d.answer(status, "", null);
                d.counter.watch("A.us", Long.MAX_VALUE); d.pass(HOUR + 10 * MINUTE);
                d.answer(200, "", null); d.pass(2 * HOUR);
                same(d.sent.get(1), d.sent.get(0));
                same(d.sent.get(2), hour("13:00", "15:00", entry("A.us", 120)));
            }
        } });

        test("a wait reply is respected and nothing is lost", new Test() { public void run() throws Exception {
            for (int status : new int[] { 429, 503 }) {
                Device d = new Device();
                Files.write(d.file.toPath(), ("key=" + KEY + "\n").getBytes(StandardCharsets.UTF_8));
                d.restart(); d.counter.setApp("MyPlayer", "1.0", false);
                d.answer(status, "rate_limited", "10800");
                d.counter.watch("A.us", Long.MAX_VALUE); d.pass(30 * MINUTE);
                d.counter.watch(null, 0); d.pass(HOUR);
                same(d.sent.size(), 1);
                d.answer(200, "", null); d.pass(2 * HOUR);
                same(d.sent.size(), 1); // Three hours were asked for.
                d.pass(HOUR);
                same(d.sent.size(), 2);
                check(d.sent.get(1).contains(entry("A.us", 30)), d.sent.get(1));
            }
            // Asked to wait when it wants its first key: same.
            Device first = new Device();
            first.answer(429, "key_limit", "86400");
            first.counter.watch("A.us", Long.MAX_VALUE); first.pass(30 * MINUTE);
            first.counter.watch(null, 0); first.pass(20 * HOUR);
            same(first.keyCalls.size(), 1);
            first.answer(200, "", null); first.pass(6 * HOUR);
            check(first.sent.get(0).contains(entry("A.us", 30)), first.sent.get(0));
        } });

        test("other refusals: never a loop", new Test() { public void run() throws Exception {
            for (String refusal : new String[] { "400 invalid_report", "409 overlapping_period", "429 network_minutes_limit", "403 blocked_key" }) {
                Device d = new Device();
                Files.write(d.file.toPath(), ("key=" + KEY + "\n").getBytes(StandardCharsets.UTF_8));
                d.restart(); d.counter.setApp("MyPlayer", "1.0", false);
                d.answer(Integer.parseInt(refusal.substring(0, 3)), refusal.substring(4), null);
                d.counter.watch("A.us", Long.MAX_VALUE); d.pass(30 * MINUTE);
                d.counter.watch(null, 0); d.pass(6 * HOUR);
                same(refusal + d.sent.size(), refusal + 1);
                d.counter.watch("A.us", Long.MAX_VALUE); d.pass(2 * HOUR);
                check(refusal.startsWith("403") ? d.sent.size() == 1 && !d.counter.allowed() : d.sent.size() > 1, refusal + " afterwards");
            }
            Device unknown = new Device(); // 401: the key is replaced and the minutes still go.
            Files.write(unknown.file.toPath(), ("key=bar_" + repeat("x", 43) + "\n").getBytes(StandardCharsets.UTF_8));
            unknown.restart(); unknown.counter.setApp("MyPlayer", "1.0", false);
            unknown.answer(401, "invalid_key", null);
            unknown.counter.watch("A.us", Long.MAX_VALUE); unknown.pass(30 * MINUTE);
            unknown.counter.watch(null, 0); unknown.pass(40 * MINUTE);
            same(unknown.stored(), "");
            unknown.answer(200, "", null); unknown.pass(HOUR);
            check(unknown.sent.get(1).startsWith("{\"key\":\"" + KEY), unknown.sent.get(1));
        } });

        test("opting out drops everything unsent, lasts across restarts, and opting in starts afresh", new Test() { public void run() throws Exception {
            final Device d = new Device();
            d.counter.watch("A.us", Long.MAX_VALUE); d.pass(HOUR + 30 * MINUTE);
            same(d.sent.size(), 1);
            same(d.stored(), "key=" + KEY + "\n");
            d.counter.setOff(true);
            same(d.stored(), "opted_out=yes\n");
            d.pass(5 * HOUR);
            d.restart(); d.counter.setApp("MyPlayer", "1.0", false);
            check(d.counter.isOff() && !d.counter.allowed() && !d.counter.needsTicks(), "still off");
            d.counter.watch("A.us", Long.MAX_VALUE); d.pass(3 * HOUR);
            same(d.sent.size(), 1);
            same(d.keyCalls.size(), 1);
            d.counter.setOff(false);
            same(d.stored(), "");
            d.pass(HOUR);
            check(d.sent.get(1).contains(entry("A.us", 30)), "only since opting in: " + d.sent.get(1));
            // Opting out while a report is on its way: its answer brings nothing back.
            final Device late = new Device();
            late.answer(BroadcastAtlas.Reply.NO_ANSWER, "", null);
            late.beforeAnswer = new Runnable() { public void run() { late.counter.setOff(true); late.counter.setOff(false); } };
            late.counter.watch("A.us", Long.MAX_VALUE); late.pass(30 * MINUTE);
            late.counter.watch(null, 0); late.pass(40 * MINUTE);
            late.beforeAnswer = null; late.answer(200, "", null); late.pass(3 * HOUR);
            same(late.sent.size(), 0);
            same(late.stored(), "");
        } });

        test("an unreadable file counts as opted out", new Test() { public void run() throws Exception {
            Device d = new Device();
            check(d.file.mkdir(), "mkdir");
            d.restart(); d.counter.setApp("MyPlayer", "1.0", false);
            check(d.counter.isOff(), "off");
            d.file.delete();
        } });

        test("test mode: a test key first, a report every five minutes, never without it", new Test() { public void run() throws Exception {
            Device d = new Device();
            d.counter.setApp("MyPlayer", "1.0", true);
            d.counter.watch("DW.de@English", Long.MAX_VALUE); d.pass(8 * MINUTE);
            same(d.sent.toString(), "[" + report(TEST_KEY, "2026-12-21T12:00:00Z", "2026-12-21T12:05:00Z", entry("DW.de@English", 5)) + "]");
            check(d.keyCalls.size() == 1 && d.keyCalls.get(0).startsWith("https://broadcastatlas.com/api/v1/report/key?test=1 "), "" + d.keyCalls);
            same(d.stored(), "test_key=" + TEST_KEY + "\n");
            // Going live: unsent test minutes are dropped and the real key is a new one.
            d.counter.setApp("MyPlayer", "1.0", false);
            d.pass(HOUR);
            same(d.sent.get(1), hour("12:00", "13:00", entry("DW.de@English", 52)));
        } });

        test("only channel IDs leave the app, never a stream address; a bad app name counts nothing", new Test() { public void run() throws Exception {
            Device d = new Device();
            for (String bad : new String[] { "https://user:pass@example.com/live.m3u8", "example.com/live.m3u8", "My Channel", "", "a\"b", repeat("x", 300) }) {
                d.counter.watch(bad, Long.MAX_VALUE); d.pass(10 * MINUTE);
            }
            d.pass(2 * HOUR);
            same(d.sent.size() + d.keyCalls.size(), 0);
            for (String name : new String[] { null, "", "<b>", repeat("x", 65) }) {
                d.counter.setApp(name, "1.0", false);
                check(!d.counter.allowed(), "" + name);
            }
            d.counter.setApp("MyPlayer", null, false);
            check(d.counter.allowed(), "the version is optional");
        } });

        test("Media3: paused, buffering, muted, ended and released never count", new Test() { public void run() throws Exception {
            Device d = new Device();
            BroadcastAtlas.install(d.counter);
            FakePlayer p = new FakePlayer();
            BroadcastAtlasMedia3.watching("DW.de@English", p);
            d.pass(5 * MINUTE); // Still loading.
            p.set(true, 1f); d.pass(10 * MINUTE); // 10
            p.set(false, 1f); d.pass(5 * MINUTE); // Buffering or paused.
            p.set(true, 1f); d.pass(5 * MINUTE); // 15
            p.set(true, 0f); d.pass(5 * MINUTE); // Muted.
            p.set(true, 0.5f); d.pass(5 * MINUTE); // 20
            p.playing = false; d.pass(5 * MINUTE); // Released: no event, noticed at the next beat.
            d.pass(HOUR);
            same(d.sent.toString(), "[" + hour("12:00", "13:00", entry("DW.de@English", 20)) + "]");
        } });

        test("Media3: the next channel, stopped() and a dead player thread end it", new Test() { public void run() throws Exception {
            Device d = new Device();
            BroadcastAtlas.install(d.counter);
            FakePlayer one = new FakePlayer(), two = new FakePlayer();
            one.playing = two.playing = true;
            BroadcastAtlasMedia3.watching("A.us", one); d.pass(5 * MINUTE);
            BroadcastAtlasMedia3.watching("B.uk", two); d.pass(5 * MINUTE);
            check(one.listeners.isEmpty() && two.listeners.size() == 1, "the old player is let go");
            BroadcastAtlas.stopped(); d.pass(5 * MINUTE);
            check(two.listeners.isEmpty(), "let go after stopped()");
            BroadcastAtlasMedia3.watching("B.uk", two); d.pass(5 * MINUTE);
            Handler.dead = true; d.pass(20 * MINUTE); Handler.dead = false;
            BroadcastAtlas.stopped(); d.pass(HOUR);
            same(d.sent.toString(), "[" + hour("12:00", "13:00", entry("B.uk", 10) + "," + entry("A.us", 5)) + "]");
            p(two);
        } });

        test("F-Droid: optOut right after first start keeps nothing but the choice until optIn", new Test() { public void run() throws Exception {
            Device d = new Device();
            d.restart(); // A fresh counter, before its first start; fake time and HTTP only.
            BroadcastAtlas.install(d.counter);
            BroadcastAtlas.start(null, "MyPlayer", "1.0");
            BroadcastAtlas.optOut();
            check(BroadcastAtlas.optedOut() && !BroadcastAtlas.counting(), "off immediately after start");
            BroadcastAtlas.watching("A.us"); d.pass(2 * HOUR);
            same(d.sent.size(), 0);
            same(d.keyCalls.size(), 0);
            same(d.stored(), "opted_out=yes\n");
            check(!d.counter.needsTicks(), "nothing waiting to send");

            d.restart(); BroadcastAtlas.install(d.counter);
            BroadcastAtlas.start(null, "MyPlayer", "1.0");
            check(BroadcastAtlas.optedOut() && !BroadcastAtlas.counting(), "restart remembers the choice");
            BroadcastAtlas.watching("A.us"); d.pass(2 * HOUR);
            same(d.sent.size(), 0);
            same(d.keyCalls.size(), 0);
            same(d.stored(), "opted_out=yes\n");

            BroadcastAtlas.optIn();
            check(!BroadcastAtlas.optedOut() && BroadcastAtlas.counting(), "optIn enables counting");
            d.pass(5 * MINUTE); BroadcastAtlas.stopped(); d.pass(HOUR);
            same(d.keyCalls.size(), 1);
            same(d.sent.toString(), "[" + hour("16:00", "17:00", entry("A.us", 5)) + "]");
            same(d.stored(), "key=" + KEY + "\n");
            BroadcastAtlas.install(null);
        } });

        test("the public calls: safe before start, opt-out kept, never an exception", new Test() { public void run() throws Exception {
            BroadcastAtlas.install(null);
            BroadcastAtlas.watching("A.us"); BroadcastAtlas.stopped();
            check(!BroadcastAtlas.counting(), "not started");
            BroadcastAtlas.optOut();
            check(BroadcastAtlas.optedOut(), "remembered before start");
            BroadcastAtlas.start(null, "MyPlayer", "1.0"); // A mistake must not crash the app.
            Context context = new Context();
            BroadcastAtlas.start(context, "MyPlayer", "1.0");
            check(BroadcastAtlas.optedOut() && !BroadcastAtlas.counting(), "opted out before start");
            BroadcastAtlas.optIn();
            check(!BroadcastAtlas.optedOut() && BroadcastAtlas.counting(), "counting");
            BroadcastAtlas.watching("A.us"); BroadcastAtlas.watching(null); BroadcastAtlas.stopped();
            BroadcastAtlasMedia3.watching("A.us", null);
            BroadcastAtlas.install(null);
        } });

        System.out.println((failed == 0 ? "ALL OK" : failed + " FAILED") + " (" + checks + " checks)");
        System.exit(failed == 0 ? 0 : 1);
    }

    static void p(FakePlayer player) { check(player.listeners.size() <= 1, "one listener"); }

    static final class FakePlayer implements Player {
        final List<Listener> listeners = new ArrayList<Listener>();
        boolean playing;
        float volume = 1f;
        void set(boolean nowPlaying, float nowVolume) {
            playing = nowPlaying; volume = nowVolume;
            for (Listener listener : new ArrayList<Listener>(listeners)) listener.onEvents(this, null);
        }
        @Override public boolean isPlaying() { return playing; }
        @Override public float getVolume() { return volume; }
        @Override public boolean isCommandAvailable(int command) { return true; }
        @Override public Looper getApplicationLooper() { return null; }
        @Override public void addListener(Listener listener) { listeners.add(listener); }
        @Override public void removeListener(Listener listener) { listeners.remove(listener); }
    }
}
