package app.botcoc;

import java.util.ArrayList;
import java.util.List;

/** A card of the troop bar. */
final class Card {
    int x0, y0, x1, y1;
    double color0 = 0.0;           // color rate at the start of the battle
    Integer number;                  // "x50" counter read at the start; null = single unit
    String spell;                     // "haste", "rage"…; null = not a known spell
    boolean hero = false;
    String knownOne;                   // template from templates/cards/ that recognized it
    final List<int[]> points = new ArrayList<>();   // where it was deployed

    Card(int x0, int y0, int x1, int y1) {
        this.x0 = x0;
        this.y0 = y0;
        this.x1 = x1;
        this.y1 = y1;
    }

    /** Where to tap the card: top-center, to avoid the icons at the bottom. */
    int[] point() { return new int[]{(x0 + x1) / 2, y0 + (y1 - y0) * 2 / 5}; }

    String describe() {
        if (spell != null) return spell + " x" + (number != null ? number : "?");
        if (number != null && number != 0) return "x" + number;
        return hero ? "hero" : "unit";
    }
}
