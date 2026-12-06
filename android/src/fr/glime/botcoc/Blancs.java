package fr.glime.botcoc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Finds how tall the digits are in a strip of game text (white letters with a dark outline), so
 *  the digit reader can be pointed at any number on screen. Plain Java, no OpenCV. */
final class Blancs {
    private Blancs() {}

    /** Height in pixels of the white characters in an image (BGR, 3 bytes per pixel), or 0 if
     *  there are none: the median height of the tall, narrow white shapes. */
    static double hauteurChiffres(byte[] bgr, int w, int h) {
        if (w < 4 || h < 4 || bgr.length < w * h * 3) return 0;
        boolean[] blanc = new boolean[w * h];
        for (int i = 0; i < w * h; i++) {
            int b = bgr[i * 3] & 0xff, g = bgr[i * 3 + 1] & 0xff, r = bgr[i * 3 + 2] & 0xff;
            int v = Math.max(b, Math.max(g, r)), mn = Math.min(b, Math.min(g, r));
            int s = v == 0 ? 0 : (int) Math.round(255.0 * (v - mn) / v);
            blanc[i] = v > 165 && s < 90;               // same test as Chiffres.glyphes
        }
        boolean[] vu = new boolean[w * h];
        int[] pile = new int[w * h];
        List<Integer> hauteurs = new ArrayList<>();
        for (int d = 0; d < w * h; d++) {
            if (!blanc[d] || vu[d]) continue;
            int sp = 0, x0 = w, x1 = -1, y0 = h, y1 = -1, aire = 0;
            pile[sp++] = d;
            vu[d] = true;
            while (sp > 0) {
                int i = pile[--sp];
                int x = i % w, y = i / w;
                aire++;
                if (x < x0) x0 = x;
                if (x > x1) x1 = x;
                if (y < y0) y0 = y;
                if (y > y1) y1 = y;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx, ny = y + dy;
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                        int j = ny * w + nx;
                        if (blanc[j] && !vu[j]) {
                            vu[j] = true;
                            pile[sp++] = j;
                        }
                    }
                }
            }
            int bh = y1 - y0 + 1, bw = x1 - x0 + 1;
            if (bh >= 0.3 * h && bh <= 0.98 * h && bw <= 1.3 * bh && aire >= 0.05 * bh * bh) hauteurs.add(bh);
        }
        if (hauteurs.isEmpty()) return 0;
        Collections.sort(hauteurs);
        return hauteurs.get(hauteurs.size() / 2);
    }

    /** The strip to read, from a picture's box {x, y, w, h}: the number that sits to its right or
     *  left (nine picture-heights wide) or inside it. Returns {x0, y0, x1, y1}. */
    static int[] zone(int[] boite, String cote) {
        int x = boite[0], y = boite[1], w = boite[2], h = Math.max(1, boite[3]);
        int cy = y + h / 2, demi = (int) (0.7 * h) + 1;
        switch (cote) {
            case "inside": return new int[]{x, y, x + w, y + h};
            case "left": return new int[]{x - 9 * h, cy - demi, x, cy + demi};
            default: return new int[]{x + w, cy - demi, x + w + 9 * h, cy + demi};
        }
    }
}
