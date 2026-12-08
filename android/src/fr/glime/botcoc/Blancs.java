package fr.glime.botcoc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Finds the number written next to a picture on screen (white outlined digits), so the digit
 *  reader can be pointed at any number: where to look, how tall the digits are, and which of the
 *  white shapes in the strip belong to the number. Plain Java, no OpenCV, so it can be tested. */
final class Blancs {
    private Blancs() {}

    /** Pure white only: the game's digits are white (V > 205, S < 55) while bright map details are
     *  greyer, so this keeps highlights from the village from sticking to the digits. */
    static final int V_MIN = 205, S_MAX = 55;

    /** 1 where the pixel is pure white (BGR, 3 bytes per pixel). */
    static byte[] blancs(byte[] bgr, int w, int h, int vmin, int smax) {
        byte[] m = new byte[w * h];
        for (int i = 0; i < w * h; i++) {
            int b = bgr[i * 3] & 0xff, g = bgr[i * 3 + 1] & 0xff, r = bgr[i * 3 + 2] & 0xff;
            int v = Math.max(b, Math.max(g, r)), mn = Math.min(b, Math.min(g, r));
            int s = v == 0 ? 0 : (int) Math.round(255.0 * (v - mn) / v);
            m[i] = (byte) (v > vmin && s < smax ? 1 : 0);
        }
        return m;
    }

    /** The white shapes (8-connected) of a mask, with their boxes. */
    static final class Formes {
        int n;                       // shapes are numbered 1..n
        int[] x, y, w, h, aire;
        int[] etiquette;             // per pixel: shape number, 0 = background
        int largeur, hauteur;
    }

    static Formes etiqueter(byte[] mask, int w, int h) {
        Formes f = new Formes();
        f.largeur = w;
        f.hauteur = h;
        f.etiquette = new int[w * h];
        List<int[]> boites = new ArrayList<>();
        int[] pile = new int[Math.max(1, w * h)];
        int n = 0;
        for (int d = 0; d < w * h; d++) {
            if (mask[d] == 0 || f.etiquette[d] != 0) continue;
            n++;
            int sp = 0, x0 = w, x1 = -1, y0 = h, y1 = -1, aire = 0;
            pile[sp++] = d;
            f.etiquette[d] = n;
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
                        if (mask[j] != 0 && f.etiquette[j] == 0) {
                            f.etiquette[j] = n;
                            pile[sp++] = j;
                        }
                    }
                }
            }
            boites.add(new int[]{x0, y0, x1 - x0 + 1, y1 - y0 + 1, aire});
        }
        f.n = n;
        f.x = new int[n + 1];
        f.y = new int[n + 1];
        f.w = new int[n + 1];
        f.h = new int[n + 1];
        f.aire = new int[n + 1];
        for (int i = 0; i < n; i++) {
            int[] b = boites.get(i);
            f.x[i + 1] = b[0];
            f.y[i + 1] = b[1];
            f.w[i + 1] = b[2];
            f.h[i + 1] = b[3];
            f.aire[i + 1] = b[4];
        }
        return f;
    }

    private static double mediane(List<Integer> l) {
        List<Integer> c = new ArrayList<>(l);
        Collections.sort(c);
        int n = c.size();
        return n % 2 == 1 ? c.get(n / 2) : (c.get(n / 2 - 1) + c.get(n / 2)) / 2.0;
    }

    /** Where the digits are: {top row, height}, or null if there is no white text. The digits are
     *  the white shapes that are as tall as each other and about as wide as tall. */
    static int[] bande(Formes f) {
        int H = f.hauteur;
        List<int[]> cs = new ArrayList<>();
        for (int i = 1; i <= f.n; i++) {
            int bh = f.h[i], bw = f.w[i];
            if (bh >= Math.max(6, 0.18 * H) && bh <= 0.98 * H && bw <= 1.3 * bh && f.aire[i] >= 0.10 * bh * bh) cs.add(new int[]{f.y[i], bh});
        }
        if (cs.isEmpty()) return null;
        List<Integer> hs = new ArrayList<>();
        for (int[] c : cs) hs.add(c[1]);
        double hd = mediane(hs);
        List<Integer> tops = new ArrayList<>();
        for (int[] c : cs) if (Math.abs(c[1] - hd) <= 0.3 * hd) tops.add(c[0]);
        double top = mediane(tops);
        return new int[]{(int) Math.round(top), (int) Math.round(hd)};
    }

    /** Whether a white shape looks like a digit (the digit recognizer decides). */
    interface Chiffre { boolean estUn(Formes f, int numero); }

    /** The run of digits that starts at the anchor: `depuisDroite` for a number that ends at the
     *  right edge of the strip (it sits left of an icon), else it starts at the left edge. Junk
     *  before the first digit is skipped; the run stops at the first shape that is not a digit or
     *  at a gap wider than a space. Returns {x0, x1} (strip pixels) or null. */
    static int[] groupe(Formes f, int hd, boolean depuisDroite, Chiffre reco) {
        List<Integer> cs = new ArrayList<>();
        for (int i = 1; i <= f.n; i++) {
            if (Math.abs(f.h[i] - hd) <= 0.2 * hd && f.w[i] >= 0.25 * hd && f.w[i] <= 2.8 * hd && f.aire[i] >= 0.10 * hd * hd) cs.add(i);
        }
        if (cs.isEmpty()) return null;
        final Formes ff = f;
        Collections.sort(cs, (a, b) -> Integer.compare(ff.x[a], ff.x[b]));
        List<Integer> larges = new ArrayList<>();
        for (int i : cs) if (f.w[i] > 0.45 * hd) larges.add(f.w[i]);
        double lt = larges.isEmpty() ? 0.75 * hd : mediane(larges);
        List<Integer> ordre = new ArrayList<>(cs);
        if (depuisDroite) Collections.reverse(ordre);
        int prec = -1, x0 = Integer.MAX_VALUE, x1 = -1;
        boolean commence = false;
        for (int i : ordre) {
            boolean chiffre = f.w[i] > 1.45 * lt || reco.estUn(f, i);     // touching digits are checked by the full reader
            if (!commence) {
                if (chiffre) {
                    commence = true;
                    prec = i;
                    x0 = Math.min(x0, f.x[i]);
                    x1 = Math.max(x1, f.x[i] + f.w[i]);
                }
                continue;
            }
            int ecart = depuisDroite ? f.x[prec] - (f.x[i] + f.w[i]) : f.x[i] - (f.x[prec] + f.w[prec]);
            if (ecart > 1.2 * lt || !chiffre) break;
            prec = i;
            x0 = Math.min(x0, f.x[i]);
            x1 = Math.max(x1, f.x[i] + f.w[i]);
        }
        return commence ? new int[]{x0, x1} : null;
    }

    /** The strip to read, from a picture's box {x, y, w, h}: {x0, y0, x1, y1}. "left"/"right": the
     *  number beside the picture (reaching a little into it, because a box is never exact);
     *  "above"/"below": a number over or under it; "inside": the box itself. */
    static int[] zone(int[] boite, String cote) {
        int x = boite[0], y = boite[1], w = boite[2], h = Math.max(1, boite[3]);
        int cy = y + h / 2, demi = (int) (0.7 * h) + 2;
        switch (cote) {
            case "inside": return new int[]{x, y, x + w, y + h};
            case "below": return new int[]{(int) (x - 0.5 * w), y + (int) (0.5 * h), (int) (x + 1.5 * w), y + (int) (3.0 * h)};
            case "above": return new int[]{(int) (x - 0.5 * w), y - (int) (3.0 * h), (int) (x + 1.5 * w), y + (int) (0.5 * h)};
            case "left": return new int[]{x - 8 * h, cy - demi, (int) (x + 0.3 * w), cy + demi};
            default: return new int[]{(int) (x + 0.7 * w), cy - demi, (int) (x + 0.7 * w + 8 * h + 0.3 * w), cy + demi};
        }
    }

    /** Share of the strip (0..1) written in red/pink: the game shows a price you cannot pay that way. */
    static double partRouge(byte[] bgr, int w, int h) {
        if (w * h == 0) return 0;
        int n = 0;
        for (int i = 0; i < w * h; i++) {
            int b = bgr[i * 3] & 0xff, g = bgr[i * 3 + 1] & 0xff, r = bgr[i * 3 + 2] & 0xff;
            if (r >= 170 && r - g >= 70 && r - b >= 50) n++;
        }
        return (double) n / (w * h);
    }

    static String forme(Formes f) { return Arrays.toString(Arrays.copyOf(f.w, f.n + 1)); }
}
