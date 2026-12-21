package android.content;

import java.io.File;

/** Test stand-in: only what BroadcastAtlas.java uses. */
public class Context {
    private final File dir;
    public Context() {
        try { dir = java.nio.file.Files.createTempDirectory("broadcastatlas").toFile(); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        dir.deleteOnExit();
    }
    public Context getApplicationContext() { return this; }
    public File getNoBackupFilesDir() { return dir; }
}
