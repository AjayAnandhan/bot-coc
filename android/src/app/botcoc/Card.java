package app.botcoc;

import java.util.ArrayList;
import java.util.List;

/** Une carte de la barre des troupes. */
final class Card {
    int x0, y0, x1, y1;
    double color0 = 0.0;           // taux de couleur au début du combat
    Integer number;                  // compteur « x50 » lu au début ; null = unité unique
    String spell;                     // « precipitation », « rage »… ; null = pas un sort connu
    boolean hero = false;
    String knownOne;                   // modèle de templates/cartes/ qui l'a reconnue
    final List<int[]> points = new ArrayList<>();   // où elle a été posée

    Card(int x0, int y0, int x1, int y1) {
        this.x0 = x0;
        this.y0 = y0;
        this.x1 = x1;
        this.y1 = y1;
    }

    /** Où toucher la carte : haut-centre, pour éviter les icônes du bas. */
    int[] point() { return new int[]{(x0 + x1) / 2, y0 + (y1 - y0) * 2 / 5}; }

    String describe() {
        if (spell != null) return spell + " x" + (number != null ? number : "?");
        if (number != null && number != 0) return "x" + number;
        return hero ? "hero" : "unit";
    }
}
