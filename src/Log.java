/** Einfache Debug-Ausgabe, aktivierbar mit -Dft.debug=true. */
final class Log {
    static final boolean DEBUG = Boolean.getBoolean("ft.debug");

    private Log() {
    }

    static void debug(String msg) {
        if (DEBUG) {
            System.err.println("[debug " + (System.nanoTime() / 1_000_000 % 100000) + "] " + msg);
        }
    }
}
