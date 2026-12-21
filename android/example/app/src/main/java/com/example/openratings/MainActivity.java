package com.example.openratings;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.Switch;

import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;

import com.broadcastatlas.ratings.BroadcastAtlas;
import com.broadcastatlas.ratings.BroadcastAtlasMedia3;

/**
 * One test stream, counted in test mode: reports are stored as tests, never
 * counted. Watch them go with: adb logcat -s BroadcastAtlas
 * (the first one about seven minutes after playback starts, at most).
 */
public final class MainActivity extends Activity {
    private static final String STREAM = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8";
    private static final String CHANNEL = "DW.de@English"; // An iptv-org ID or a Broadcast Atlas slug.

    private ExoPlayer player;
    private SurfaceView picture;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        BroadcastAtlas.start(this, "OpenTvRatingsExample", "1.0", true); // Your app: leave out "true".

        picture = new SurfaceView(this);
        Switch dontCount = new Switch(this);
        dontCount.setText("Don't count my viewing in the public TV ratings  ");
        dontCount.setChecked(BroadcastAtlas.optedOut());
        dontCount.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton button, boolean off) {
                if (off) BroadcastAtlas.optOut(); else BroadcastAtlas.optIn();
            }
        });

        FrameLayout screen = new FrameLayout(this);
        screen.addView(picture);
        FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        corner.setMargins(64, 64, 64, 64);
        screen.addView(dontCount, corner);
        setContentView(screen);
        dontCount.requestFocus(); // So a TV remote's OK button flips it.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override protected void onStart() {
        super.onStart();
        player = new ExoPlayer.Builder(this).build();
        player.setVideoSurfaceView(picture);
        player.setRepeatMode(ExoPlayer.REPEAT_MODE_ONE);
        player.setMediaItem(MediaItem.fromUri(STREAM));
        player.prepare();
        player.play();
        BroadcastAtlasMedia3.watching(CHANNEL, player); // The one line.
    }

    @Override protected void onStop() {
        BroadcastAtlas.stopped();
        player.release();
        player = null;
        super.onStop();
    }
}
