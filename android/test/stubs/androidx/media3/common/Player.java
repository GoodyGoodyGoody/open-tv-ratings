package androidx.media3.common;

import android.os.Looper;

/** Test stand-in: only the calls BroadcastAtlasMedia3.java makes. The example app compiles it against the real one. */
public interface Player {
    int COMMAND_GET_VOLUME = 22;
    final class Events {}
    interface Listener { default void onEvents(Player player, Events events) {} }

    boolean isPlaying();
    float getVolume();
    boolean isCommandAvailable(int command);
    Looper getApplicationLooper();
    void addListener(Listener listener);
    void removeListener(Listener listener);
}
