package fr.glime.botcoc;

/** Coffre : 4 touches pour l'ouvrir, puis « Continuer ». Images à mettre dans templates/ :
 *  coffre.png (le coffre fermé) et continuer.png (le bouton ; sans elle, le gros bouton vert du
 *  bas de l'écran est touché). Sans coffre.png, ce code ne fait rien. */
final class Coffre {
    private Coffre() {}

    static final int TOUCHES = 4;
    static final double PAUSE = 0.7;       // s entre deux touches (animation du coffre)
    static final double ATTENTE = 12.0;    // s d'attente du bouton « Continuer »

    private static Trouve vu(Ecran e) {
        return Gabarits.existe("coffre") ? Gabarits.localiser(e, "coffre") : null;
    }

    /** Un coffre est à l'écran : l'ouvre et continue. true si un coffre a été traité. */
    static boolean ouvrir(Tel tel, Ecran ecran) {
        Trouve t = vu(ecran);
        if (t == null) return false;
        Journal.log("  → chest: opening");
        int[] cible = t.point();
        for (int k = 0; k < TOUCHES; k++) {
            tel.toucher(cible);
            tel.dormir(PAUSE);
            if (k < TOUCHES - 1) {                       // le coffre bouge un peu pendant l'animation
                Trouve n = vu(tel.capture());
                if (n != null) cible = n.point();
            }
        }
        boolean modele = Gabarits.existe("continuer");
        double fin = Tel.maintenant() + ATTENTE;
        while (Tel.maintenant() < fin) {
            Ecran e = tel.capture();
            int[] p = null;
            if (modele) {
                Trouve c = Gabarits.localiser(e, "continuer");
                if (c != null) p = c.point();
            } else {
                p = Cartes.boutonVert(e, new double[]{0.25, 0.60, 0.75, 0.98});
            }
            if (p != null) {
                tel.dormir(0.3);                         // que le bouton ait fini d'apparaître
                tel.toucher(p);
                Journal.log("  → chest: continue");
                tel.dormir(1.0);
                return true;
            }
            if (vu(e) != null) tel.toucher(cible);        // pas encore ouvert : une touche de plus
            tel.dormir(0.5);
        }
        Journal.log("  chest: 'Continue' button not found (add templates/continuer.png)");
        return true;
    }
}
