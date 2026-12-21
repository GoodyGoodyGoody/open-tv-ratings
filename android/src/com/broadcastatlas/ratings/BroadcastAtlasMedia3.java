/*
 * Broadcast Atlas counter for Media3 / ExoPlayer 1.0.0 | CC0 (public domain)
 * Guide: https://broadcastatlas.com/developers/apps#android
 *
 * Optional: needs BroadcastAtlas.java beside it. After BroadcastAtlas.start(),
 * one line each time a channel is tuned, on the player's thread:
 *
 *   BroadcastAtlasMedia3.watching("DW.de@English", player);
 *
 * It follows the player: only time really playing with sound counts, so
 * paused, buffering, muted (player volume 0), ended or released never do.
 * BroadcastAtlas.stopped() ends it.
 */
package com.broadcastatlas.ratings;

import android.os.Handler;

import androidx.media3.common.Player;

public final class BroadcastAtlasMedia3 {
    private static final long BEAT_MS = 10_000;
    /** Without a beat for this long (the player's thread is gone), counting stops by itself. */
    private static final long LEASE_MS = 30_000;

    private BroadcastAtlasMedia3() {}

    /** Counts this channel (Broadcast Atlas slug or iptv-org ID) while the player really plays. */
    public static void watching(String channelId, Player player) {
        try {
            Follower follower = new Follower(channelId, player);
            player.addListener(follower);
            follower.run();
        } catch (Throwable error) {
            BroadcastAtlas.quiet(error);
            BroadcastAtlas.stopped();
        }
    }

    private static final class Follower implements Player.Listener, Runnable {
        private final String channelId;
        private final Player player;
        private final Handler handler;
        private final int turn = BroadcastAtlas.follow();

        Follower(String channelId, Player player) {
            this.channelId = channelId;
            this.player = player;
            this.handler = new Handler(player.getApplicationLooper());
        }

        @Override public void onEvents(Player source, Player.Events events) { run(); }

        /** On every player event, and every 10 seconds while playing (a released player sends no event). */
        @Override public void run() {
            try {
                handler.removeCallbacks(this);
                boolean playing = player.isPlaying()
                    && !(player.isCommandAvailable(Player.COMMAND_GET_VOLUME) && player.getVolume() <= 0f);
                boolean myTurn = BroadcastAtlas.follow(turn, playing ? channelId : null, LEASE_MS);
                if (!myTurn) player.removeListener(this);
                else if (playing) handler.postDelayed(this, BEAT_MS);
            } catch (Throwable error) { BroadcastAtlas.quiet(error); }
        }
    }
}
