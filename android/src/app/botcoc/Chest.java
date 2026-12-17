package app.botcoc;

/** Chest: 4 taps to open it, then "Continue". Images to put in templates/:
 *  chest.png (the closed chest) and continue.png (the button; without it, the big green button at the
 *  bottom of the screen is tapped). Without chest.png, this code does nothing. */
final class Chest {
    private Chest() {}

    static final int TAPS = 4;
    static final double PAUSE = 0.7;       // s between two taps (chest animation)
    static final double WAITING = 12.0;    // s of waiting for the "Continue" button

    private static Found seen(Screen e) {
        return Templates.exists("chest") ? Templates.locate(e, "chest") : null;
    }

    /** A chest is on screen: opens it and continues. true if a chest was handled. */
    static boolean open(Phone phone, Screen screen) {
        Found t = seen(screen);
        if (t == null) return false;
        BotLog.log("  → chest: opening");
        int[] target = t.point();
        for (int k = 0; k < TAPS; k++) {
            phone.touch(target);
            phone.nap(PAUSE);
            if (k < TAPS - 1) {                       // the chest moves a little during the animation
                Found n = seen(phone.capture());
                if (n != null) target = n.point();
            }
        }
        boolean model = Templates.exists("continue");
        double end = Phone.now() + WAITING;
        while (Phone.now() < end) {
            Screen e = phone.capture();
            int[] p = null;
            if (model) {
                Found c = Templates.locate(e, "continue");
                if (c != null) p = c.point();
            } else {
                p = Cards.greenButton(e, new double[]{0.25, 0.60, 0.75, 0.98});
            }
            if (p != null) {
                phone.nap(0.3);                         // wait for the button to finish appearing
                phone.touch(p);
                BotLog.log("  → chest: continue");
                phone.nap(1.0);
                return true;
            }
            if (seen(e) != null) phone.touch(target);        // not open yet: one more tap
            phone.nap(0.5);
        }
        BotLog.log("  chest: 'Continue' button not found (add templates/continuer.png)");
        return true;
    }
}
