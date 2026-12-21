package android.util;

/** Test stand-in: Logcat lines go to standard output. */
public final class Log {
    public static int i(String tag, String message) { System.out.println("LOG  " + tag + ": " + message); return 0; }
    public static int d(String tag, String message) { return 0; }
}
