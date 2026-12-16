package app.botcoc;

/** Coffre : 4 touches pour l'ouvrir, puis « Continuer ». Images à mettre dans templates/ :
 *  coffre.png (le coffre fermé) et continuer.png (le bouton ; sans elle, le gros bouton vert du
 *  bas de l'écran est touché). Sans coffre.png, ce code ne fait rien. */
final class Chest {
    private Chest() {}

    static final int TAPS = 4;
    static final double PAUSE = 0.7;       // s entre deux touches (animation du coffre)
    static final double WAITING = 12.0;    // s d'attente du bouton « Continuer »

    private static Found seen(Screen e) {
        return Templates.exists("coffre") ? Templates.locate(e, "coffre") : null;
    }

    /** Un coffre est à l'écran : l'ouvre et continue. true si un coffre a été traité. */
    static boolean open(Phone phone, Screen screen) {
        Found t = seen(screen);
        if (t == null) return false;
        BotLog.log("  → chest: opening");
        int[] target = t.point();
        for (int k = 0; k < TAPS; k++) {
            phone.touch(target);
            phone.nap(PAUSE);
            if (k < TAPS - 1) {                       // le coffre bouge un peu pendant l'animation
                Found n = seen(phone.capture());
                if (n != null) target = n.point();
            }
        }
        boolean model = Templates.exists("continuer");
        double end = Phone.now() + WAITING;
        while (Phone.now() < end) {
            Screen e = phone.capture();
            int[] p = null;
            if (model) {
                Found c = Templates.locate(e, "continuer");
                if (c != null) p = c.point();
            } else {
                p = Cards.greenButton(e, new double[]{0.25, 0.60, 0.75, 0.98});
            }
            if (p != null) {
                phone.nap(0.3);                         // que le bouton ait fini d'apparaître
                phone.touch(p);
                BotLog.log("  → chest: continue");
                phone.nap(1.0);
                return true;
            }
            if (seen(e) != null) phone.touch(target);        // pas encore ouvert : une touche de plus
            phone.nap(0.5);
        }
        BotLog.log("  chest: 'Continue' button not found (add templates/continuer.png)");
        return true;
    }
}
