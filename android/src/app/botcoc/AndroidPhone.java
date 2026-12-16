package app.botcoc;

/** Le téléphone lui-même : images du partage d'écran, doigts du service d'accessibilité. Tant
 *  que Clash of Clans n'est pas au premier plan, le bot se met en pause (il ne touche jamais une
 *  autre appli). */
final class AndroidPhone extends Phone {
    private int w, h;

    void prepare() {
        BotService s = service();
        int[] t = CaptureService.screenSize(s);
        w = t[0];
        h = t[1];
        if (!s.gameInForeground()) {
            BotLog.log("Clash of Clans isn't showing: launching it");
            s.openGame();
        }
        awaitGame();
    }

    private static BotService service() {
        BotService s = BotService.instance;
        if (s == null) throw new Battle.BattleEnded("The Bot CoC accessibility service is off: turn it back on in settings.");
        return s;
    }

    private static CaptureService sharing() {
        CaptureService c = CaptureService.instance;
        if (c == null || !CaptureService.active()) throw new Battle.BattleEnded("Screen sharing is stopped.");
        return c;
    }

    /** Attend que le jeu revienne au premier plan (notification ouverte, autre appli, écran
     *  verrouillé…). */
    private void awaitGame() {
        BotService s = service();
        if (s.gameInForeground() && !Overlay.panelVisible) return;
        Controller.State before = Controller.state;
        Controller.state(Controller.State.PAUSE);
        boolean cache = !s.gameInForeground();
        if (cache) BotLog.log("  game hidden: pausing");
        while (!s.gameInForeground() || Overlay.panelVisible) {
            super.nap(0.3);
            s = service();
        }
        if (cache) BotLog.log("  game back: resuming");
        Controller.state(before == Controller.State.PAUSE ? Controller.State.RUNNING : before);
        if (cache) super.nap(0.8);
    }

    @Override
    Screen capture() {
        Controller.verify();
        awaitGame();
        Img small = sharing().image(250);
        if (small == null) small = sharing().image(1500);
        if (small == null) throw new Stuck("no image from screen sharing (screen off?)");
        if (Controller.state == Controller.State.STUCK) Controller.state(Controller.State.RUNNING);
        return new Screen(small, w, h);
    }

    @Override
    void touch(int[]... points) {
        if (points.length == 0) return;
        awaitGame();
        service().touch(points, w, h);
    }

    @Override
    void slowTouch(long gapMs, int[]... points) {
        if (points.length == 0) return;
        awaitGame();
        service().touch(points, w, h, gapMs);
    }

    @Override
    void slide(double x1, double y1, double x2, double y2, long ms, long holdMs) {
        awaitGame();
        service().slide(x1, y1, x2, y2, ms, holdMs, w, h);
    }

    @Override
    boolean pinch(boolean zoomOut) {
        awaitGame();
        return service().pinch(zoomOut, w, h);
    }

    @Override
    int[] dimension() { return new int[]{w, h}; }

    @Override
    void back() {
        awaitGame();
        service().back();
    }

    @Override
    String gameVersion() { return service().gameVersion(); }

    @Override
    boolean relaunchGame() {
        BotService s = service();
        s.home();
        nap(1.5);
        if (!s.openGame()) return false;
        double end = now() + 30;
        while (now() < end) {
            nap(1);
            if (s.gameInForeground()) {
                nap(2);
                return true;
            }
        }
        return false;
    }
}
