package com.broadcastatlas.ratings;

import java.io.File;
import java.util.concurrent.Executor;

/**
 * Sends one real test report (stored, never counted) to the live API through
 * the shipped code: a test key, then five minutes of DW News in the past.
 * Run: ./test.sh --live
 */
public final class LiveCheck {
    public static void main(String[] args) throws Exception {
        final long[] behind = { 20 * 60_000 }; // The clock starts 20 minutes ago and runs fast up to now.
        final int[] stored = { 0 };
        final BroadcastAtlas.Http real = new BroadcastAtlas.Https();
        File file = File.createTempFile("broadcastatlas-live", ".properties");
        file.delete();
        BroadcastAtlas.Counter counter = new BroadcastAtlas.Counter(new BroadcastAtlas.Clock() {
            @Override public long wall() { return System.currentTimeMillis() - behind[0]; }
            @Override public long steady() { return wall(); }
        }, new BroadcastAtlas.Http() {
            @Override public BroadcastAtlas.Reply post(String address, String json) {
                BroadcastAtlas.Reply reply = real.post(address, json);
                boolean test = reply.body.replace(" ", "").contains("\"test\":true");
                System.out.println("POST " + address + " -> " + reply.status + (test ? " test" : "") + (reply.ok() ? "" : " " + reply.body));
                if (reply.ok() && test && address.equals(BroadcastAtlas.API) && reply.body.contains("\"dropped\":0")) stored[0]++;
                return new BroadcastAtlas.Reply(reply.status, reply.body, reply.retryAfter, 0);
            }
        }, new Executor() {
            @Override public void execute(Runnable task) { task.run(); }
        }, file);
        counter.setApp("OpenTvRatingsLiveCheck", BroadcastAtlas.VERSION, true);
        counter.watch("DW.de@English", Long.MAX_VALUE);
        while (behind[0] > 0 && stored[0] == 0) { behind[0] = Math.max(0, behind[0] - 15_000); counter.tick(); }
        file.delete();
        System.out.println(stored[0] == 1 ? "LIVE OK: the test report was stored, never counted" : "LIVE FAILED");
        System.exit(stored[0] == 1 ? 0 : 1);
    }
}
