package app.botcoc;

/** Ce que le bot sait faire avec le téléphone : voir l'écran et le toucher. */
abstract class Phone {
    boolean verifiedZoomOut = false;

    abstract Screen capture();

    /** Touche les points dans l'ordre (x, y en pixels de l'écran). */
    abstract void touch(int[]... points);

    /** Pareil, avec une pause plus longue entre deux touches. */
    void slowTouch(long gapMs, int[]... points) { touch(points); }

    /** Un doigt qui glisse : déplace la caméra (ne pose rien). */
    abstract void slide(double x1, double y1, double x2, double y2, long ms, long holdMs);

    /** Pincement à deux doigts ; false si le téléphone ne sait pas le faire. */
    abstract boolean pinch(boolean zoomOut);

    abstract int[] dimension();

    /** Les images arrivent vite (partage d'écran) : on peut guetter un écran qui se fige. */
    boolean video() { return true; }

    /** Le jeu ne répond plus : on le remet au premier plan. */
    boolean relaunchGame() { return false; }

    /** La touche Retour d'Android : ferme la fenêtre ouverte dans le jeu. */
    void back() {}

    /** Version installée de Clash of Clans (null : inconnue). */
    String gameVersion() { return null; }

    /** Pause qui s'interrompt si l'arrêt est demandé. */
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
