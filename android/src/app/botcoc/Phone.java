package app.botcoc;

/** What the bot can do with the phone: see the screen and touch it. */
abstract class Phone {
    boolean verifiedZoomOut = false;

    abstract Screen capture();

    /** Touches the points in order (x, y in screen pixels). */
    abstract void touch(int[]... points);

    /** Same, with a longer pause between two taps. */
    void slowTouch(long gapMs, int[]... points) { touch(points); }

    /** A swiping finger: moves the camera (deploys nothing). */
    abstract void slide(double x1, double y1, double x2, double y2, long ms, long holdMs);

    /** Two-finger pinch; false if the phone cannot do it. */
    abstract boolean pinch(boolean zoomOut);

    abstract int[] dimension();

    /** Images arrive fast (screen sharing): a screen that freezes can be watched for. */
    boolean video() { return true; }

    /** The game no longer responds: it is brought back to the foreground. */
    boolean relaunchGame() { return false; }

    /** Android's Back key: closes the window open in the game. */
    void back() {}

    /** Installed version of Clash of Clans (null: unknown). */
    String gameVersion() { return null; }

    /** Pause that is interrupted if a stop is requested. */
    void nap(double seconds) {
        Controller.verify();
        if (seconds <= 0) return;
        try {
            Thread.sleep((long) (seconds * 1000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StopRequest();
        }
        Controller.verify();
    }

    static double now() { return System.nanoTime() / 1e9; }
}
