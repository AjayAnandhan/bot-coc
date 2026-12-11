package fr.glime.botcoc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads the numbers the game draws on screen: resource amounts, storage capacity, prices. Port of lecture.py.
 *
 *  No template of a bar or of an icon is needed: the gold coin and the elixir drop are found by their colour, and
 *  the digits are recognised with the glyphs of templates/glyphes/ (the attack loop reads the loot with the same
 *  ones). Pure Java on a BGR byte array (no OpenCV, no Android), so it can be run and tested on a plain JVM. */
final class Lecture {
    private Lecture() {}

    /** A glyph model: its character and its 24x28 pixels, centred (mean removed) with their norm. */
    static final class Glyph {
        final char c;
        final float[] v;
        final double norm;

        Glyph(char c, float[] v) {
            this.c = c;
            double s = 0;
            for (float f : v) s += f;
            float mean = (float) (s / v.length);
            this.v = new float[v.length];
            double n2 = 0;
            for (int i = 0; i < v.length; i++) {
                this.v[i] = v[i] - mean;
                n2 += (double) this.v[i] * this.v[i];
            }
            this.norm = Math.sqrt(n2);
        }
    }

    /** The coin / drop of a resource bar, in screen pixels. */
    static final class Icon {
        final String key;
        final int x0, y0, x1, y1;

        Icon(String key, int x0, int y0, int x1, int y1) {
            this.key = key;
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
        }

        int h() { return y1 - y0; }

        double cy() { return (y0 + y1) / 2.0; }

        /** Left edge of the icon itself (the fill of the bar, merged with it, is further left). */
        double left() { return x1 - 0.92 * h(); }

        @Override
        public String toString() { return key + " x=" + x0 + "-" + x1 + " y=" + y0 + "-" + y1; }
    }

    /** A BGR image. */
    static final class Pic {
        final byte[] p;
        final int w, h;

        Pic(byte[] p, int w, int h) {
            this.p = p;
            this.w = w;
            this.h = h;
        }

        int b(int x, int y) { return p[(y * w + x) * 3] & 0xff; }

        int g(int x, int y) { return p[(y * w + x) * 3 + 1] & 0xff; }

        int r(int x, int y) { return p[(y * w + x) * 3 + 2] & 0xff; }

        /** [y0:y1, x0:x1] like a numpy slice (bounds brought back into the image). */
        Pic crop(int x0, int y0, int x1, int y1) {
            x0 = Math.max(0, Math.min(w, x0));
            x1 = Math.max(x0, Math.min(w, x1));
            y0 = Math.max(0, Math.min(h, y0));
            y1 = Math.max(y0, Math.min(h, y1));
            int nw = x1 - x0, nh = y1 - y0;
            byte[] q = new byte[nw * nh * 3];
            for (int y = 0; y < nh; y++) System.arraycopy(p, ((y0 + y) * w + x0) * 3, q, y * nw * 3, nw * 3);
            return new Pic(q, nw, nh);
        }

        boolean empty() { return w == 0 || h == 0; }
    }

    // ------------------------------------------------------------------ colour
    /** OpenCV's 8-bit HSV: {H 0-179, S 0-255, V 0-255}. */
    static int[] hsv(int b, int g, int r) {
        int v = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b)), d = v - mn;
        int s = v == 0 ? 0 : (int) Math.rint(255.0 * d / v);
        double h;
        if (d == 0) h = 0;
        else if (v == r) h = 60.0 * (g - b) / d;
        else if (v == g) h = 120.0 + 60.0 * (b - r) / d;
        else h = 240.0 + 60.0 * (r - g) / d;
        if (h < 0) h += 360;
        return new int[]{(int) Math.rint(h / 2) % 180, s, v};
    }

    /** Pixels of the light text. hud: digits of a resource bar; strict: digits on the pale popup panel; price:
     *  white or red text (a price the player cannot pay is red). */
    static boolean[] textMask(Pic roi, String mode) {
        boolean[] m = new boolean[roi.w * roi.h];
        for (int y = 0; y < roi.h; y++) {
            for (int x = 0; x < roi.w; x++) {
                int b = roi.b(x, y), g = roi.g(x, y), r = roi.r(x, y);
                int v = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
                int s = v == 0 ? 0 : (int) Math.rint(255.0 * (v - mn) / v);
                boolean on;
                if (mode.equals("strict")) on = v >= 238 && s <= 40;
                else if (mode.equals("hud")) on = v >= 222 && s <= 52;
                else if (mode.equals("price")) on = (v >= 222 && s <= 52) || (r >= 190 && r - Math.max(g, b) >= 80);
                else on = v > 165 && s < 90;
                m[y * roi.w + x] = on;
            }
        }
        return m;
    }

    // ------------------------------------------------------------------ connected components (8 neighbours)
    static final class Blobs {
        int n;                 // labels 1..n-1
        int[] lab;
        int[][] st;            // x, y, w, h, area
    }

    static Blobs components(boolean[] m, int w, int h) {
        Blobs bl = new Blobs();
        bl.lab = new int[w * h];
        List<int[]> stats = new ArrayList<>();
        stats.add(new int[5]);
        int[] stack = new int[w * h + 1];
        int next = 1;
        for (int i = 0; i < w * h; i++) {
            if (!m[i] || bl.lab[i] != 0) continue;
            int sp = 0;
            stack[sp++] = i;
            bl.lab[i] = next;
            int x0 = w, y0 = h, x1 = -1, y1 = -1, area = 0;
            while (sp > 0) {
                int q = stack[--sp];
                int qx = q % w, qy = q / w;
                area++;
                if (qx < x0) x0 = qx;
                if (qx > x1) x1 = qx;
                if (qy < y0) y0 = qy;
                if (qy > y1) y1 = qy;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = qx + dx, ny = qy + dy;
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                        int ni = ny * w + nx;
                        if (m[ni] && bl.lab[ni] == 0) {
                            bl.lab[ni] = next;
                            stack[sp++] = ni;
                        }
                    }
                }
            }
            stats.add(new int[]{x0, y0, x1 - x0 + 1, y1 - y0 + 1, area});
            next++;
        }
        bl.n = next;
        bl.st = stats.toArray(new int[0][]);
        return bl;
    }

    // ------------------------------------------------------------------ resizing (as OpenCV does it)
    /** cv2.resize(INTER_CUBIC) of a BGR image by a factor (a = -0.75, borders replicated). */
    static Pic cubic(Pic src, double f) {
        int nw = (int) Math.rint(src.w * f), nh = (int) Math.rint(src.h * f);
        double sx = (double) src.w / nw, sy = (double) src.h / nh;
        byte[] out = new byte[nw * nh * 3];
        int[] xi = new int[nw];
        double[][] xw = new double[nw][];
        for (int x = 0; x < nw; x++) {
            double fx = (x + 0.5) * sx - 0.5;
            int ix = (int) Math.floor(fx);
            xi[x] = ix;
            xw[x] = cubicWeights(fx - ix);
        }
        for (int y = 0; y < nh; y++) {
            double fy = (y + 0.5) * sy - 0.5;
            int iy = (int) Math.floor(fy);
            double[] wy = cubicWeights(fy - iy);
            for (int x = 0; x < nw; x++) {
                for (int k = 0; k < 3; k++) {
                    double acc = 0;
                    for (int j = 0; j < 4; j++) {
                        int yy = Math.max(0, Math.min(src.h - 1, iy - 1 + j));
                        double row = 0;
                        for (int i = 0; i < 4; i++) {
                            int xx = Math.max(0, Math.min(src.w - 1, xi[x] - 1 + i));
                            row += xw[x][i] * (src.p[(yy * src.w + xx) * 3 + k] & 0xff);
                        }
                        acc += wy[j] * row;
                    }
                    out[(y * nw + x) * 3 + k] = (byte) Math.max(0, Math.min(255, (int) Math.rint(acc)));
                }
            }
        }
        return new Pic(out, nw, nh);
    }

    private static double[] cubicWeights(double t) {
        final double a = -0.75;
        double[] w = new double[4];
        w[0] = ((a * (t + 1) - 5 * a) * (t + 1) + 8 * a) * (t + 1) - 4 * a;
        w[1] = ((a + 2) * t - (a + 3)) * t * t + 1;
        w[2] = ((a + 2) * (1 - t) - (a + 3)) * (1 - t) * (1 - t) + 1;
        w[3] = 1 - w[0] - w[1] - w[2];
        return w;
    }

    /** cv2.resize(INTER_AREA) of a float image to (dw x dh): exact area average when shrinking, bilinear otherwise. */
    static float[] area(float[] src, int sw, int sh, int dw, int dh) {
        double sx = (double) sw / dw, sy = (double) sh / dh;
        float[] out = new float[dw * dh];
        if (sx >= 1 && sy >= 1) {
            for (int y = 0; y < dh; y++) {
                double ya = y * sy, yb = (y + 1) * sy;
                for (int x = 0; x < dw; x++) {
                    double xa = x * sx, xb = (x + 1) * sx, acc = 0;
                    for (int j = (int) Math.floor(ya); j < Math.min(sh, (int) Math.ceil(yb)); j++) {
                        double wy = Math.min(yb, j + 1) - Math.max(ya, j);
                        for (int i = (int) Math.floor(xa); i < Math.min(sw, (int) Math.ceil(xb)); i++) {
                            double wx = Math.min(xb, i + 1) - Math.max(xa, i);
                            acc += src[j * sw + i] * wx * wy;
                        }
                    }
                    out[y * dw + x] = (float) (acc / (sx * sy));
                }
            }
            return out;
        }
        for (int y = 0; y < dh; y++) {
            double fy = (y + 0.5) * sy - 0.5;
            int y0 = (int) Math.floor(fy);
            double ty = fy - y0;
            int ya = Math.max(0, Math.min(sh - 1, y0)), yb = Math.max(0, Math.min(sh - 1, y0 + 1));
            for (int x = 0; x < dw; x++) {
                double fx = (x + 0.5) * sx - 0.5;
                int x0 = (int) Math.floor(fx);
                double tx = fx - x0;
                int xa = Math.max(0, Math.min(sw - 1, x0)), xb = Math.max(0, Math.min(sw - 1, x0 + 1));
                double top = src[ya * sw + xa] * (1 - tx) + src[ya * sw + xb] * tx;
                double bot = src[yb * sw + xa] * (1 - tx) + src[yb * sw + xb] * tx;
                out[y * dw + x] = (float) (top * (1 - ty) + bot * ty);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ glyphs
    /** A character cut out of a line of text: its mask (rows x cols). */
    static final class Mk {
        final boolean[][] m;

        Mk(boolean[][] m) { this.m = m; }

        int h() { return m.length; }

        int w() { return m.length == 0 ? 0 : m[0].length; }
    }

    static final double GAP = 1.0;     // a gap wider than this (in digit widths) ends a number; a thousands space is ~0.6

    private static double median(List<Integer> v) {
        List<Integer> s = new ArrayList<>(v);
        java.util.Collections.sort(s);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2.0;
    }

    /** Characters of one line of text, left to right, split when they touch. The numbers of the bars and of the panel
     *  are right-aligned against their icon: read from the right, the line stops at the first big gap. */
    static List<Mk> glyphs(Pic roi, double hRef, String mode, List<Glyph> models) {
        boolean[] m = textMask(roi, mode);
        Blobs bl = components(m, roi.w, roi.h);
        List<int[]> c = new ArrayList<>();                     // {label, x, y, w, h}
        for (int i = 1; i < bl.n; i++) {
            int[] s = bl.st[i];
            if (s[3] >= 0.4 * hRef && s[3] <= 0.85 * hRef && s[4] >= 0.035 * hRef * hRef) c.add(new int[]{i, s[0], s[1], s[2], s[3]});
        }
        List<Mk> out = new ArrayList<>();
        if (c.isEmpty()) return out;
        List<Integer> ys = new ArrayList<>(), hs = new ArrayList<>();
        for (int[] q : c) {
            ys.add(q[2]);
            hs.add(q[4]);
        }
        double top = median(ys), hh = median(hs);
        List<int[]> kept = new ArrayList<>();
        for (int[] q : c) if (Math.abs(q[2] - top) < 0.3 * hh && Math.abs(q[4] - hh) < 0.3 * hh) kept.add(q);
        kept.sort((a, b) -> Integer.compare(a[1], b[1]));
        List<Integer> larges = new ArrayList<>();
        for (int[] q : kept) if (q[3] > 0.45 * hh) larges.add(q[3]);
        double lt = larges.isEmpty() ? 0.75 * hh : median(larges);
        double edge = Double.NaN;
        for (int idx = kept.size() - 1; idx >= 0; idx--) {      // from the right
            int[] q = kept.get(idx);
            int x = q[1], y = q[2], w = q[3], h = q[4];
            if (!Double.isNaN(edge) && edge - (x + w) > GAP * lt) break;
            boolean[][] mk = new boolean[h][w];
            for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) mk[j][i] = bl.lab[(y + j) * roi.w + x + i] == q[0];
            int k = w > 1.45 * lt ? (int) Math.rint(w / lt) : 1;
            List<Mk> parts;
            if (k == 1) {
                parts = new ArrayList<>();
                parts.add(new Mk(mk));
            } else {
                parts = null;
                double best = -1e9;
                for (int nn = k - 1; nn <= k + 1; nn++) {
                    if (nn < 2) continue;
                    List<Mk> p = cut(mk, nn, lt);
                    double sc = 1e9;
                    for (Mk e : p) sc = Math.min(sc, recognise(e, models, "0123456789").score);
                    if (p.isEmpty()) sc = -1.0;
                    if (parts == null || sc > best) {
                        parts = p;
                        best = sc;
                    }
                }
                if (parts == null) parts = new ArrayList<>();
            }
            out.addAll(0, parts);
            edge = x;
        }
        return out;
    }

    private static List<Mk> cut(boolean[][] mk, int k, double lt) {
        int h = mk.length, w = mk[0].length;
        double[] cols = new double[w];
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) if (mk[j][i]) cols[i]++;
        List<Integer> cuts = new ArrayList<>();
        cuts.add(0);
        for (int j = 1; j < k; j++) {
            int c = (int) (w * (double) j / k);
            int a = Math.max(1, c - (int) (0.25 * lt)), b = Math.min(w - 1, c + (int) (0.25 * lt));
            int pos = c;
            if (b > a) {
                pos = a;
                for (int i = a; i < b; i++) if (cols[i] < cols[pos]) pos = i;
            }
            cuts.add(pos);
        }
        cuts.add(w);
        List<Mk> parts = new ArrayList<>();
        for (int q = 0; q + 1 < cuts.size(); q++) {
            int a = cuts.get(q), b = cuts.get(q + 1);
            if (b <= a) continue;
            int r0 = -1, r1 = -1;
            for (int j = 0; j < h; j++) {
                boolean any = false;
                for (int i = a; i < b && !any; i++) any = mk[j][i];
                if (any) {
                    if (r0 < 0) r0 = j;
                    r1 = j;
                }
            }
            if (r0 < 0) continue;
            boolean[][] part = new boolean[r1 - r0 + 1][b - a];
            for (int j = r0; j <= r1; j++) System.arraycopy(mk[j], a, part[j - r0], 0, b - a);
            parts.add(new Mk(part));
        }
        return parts;
    }

    private static float[] normalise(Mk mk) {
        int h = mk.h(), w = mk.w();
        int width = Math.max(w, (int) Math.rint(0.9 * h));
        float[] box = new float[h * width];
        int off = (width - w) / 2;
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) if (mk.m[j][i]) box[j * width + off + i] = 1f;
        return area(box, width, h, 24, 28);
    }

    static final class Read {
        final char c;
        final double score;

        Read(char c, double score) {
            this.c = c;
            this.score = score;
        }
    }

    static Read recognise(Mk mk, List<Glyph> models, String alphabet) {
        if (mk.w() == 0 || mk.h() == 0) return new Read('?', -1.0);
        float[] v = normalise(mk);
        double s = 0;
        for (float f : v) s += f;
        float mean = (float) (s / v.length);
        double n2 = 0;
        for (int i = 0; i < v.length; i++) {
            v[i] -= mean;
            n2 += (double) v[i] * v[i];
        }
        double nv = Math.sqrt(n2);
        char best = '?';
        double bestS = -1.0;
        for (Glyph g : models) {
            if (alphabet != null && alphabet.indexOf(g.c) < 0) continue;
            if (g.v.length != v.length) continue;
            double d = nv * g.norm, dot = 0;
            for (int i = 0; i < v.length; i++) dot += (double) v[i] * g.v[i];
            double sc = d != 0 ? dot / d : 0.0;
            if (sc > bestS) {
                bestS = sc;
                best = g.c;
            }
        }
        return new Read(best, bestS);
    }

    private static Mk trim(boolean[][] m, int c0, int c1) {
        int h = m.length;
        int r0 = -1, r1 = -1, a = -1, b = -1;
        for (int j = 0; j < h; j++) {
            for (int i = c0; i < c1; i++) {
                if (m[j][i]) {
                    if (r0 < 0) r0 = j;
                    r1 = j;
                    if (a < 0 || i < a) a = i;
                    if (i > b) b = i;
                }
            }
        }
        if (r0 < 0) return new Mk(new boolean[0][0]);
        boolean[][] out = new boolean[r1 - r0 + 1][b - a + 1];
        for (int j = r0; j <= r1; j++) System.arraycopy(m[j], a, out[j - r0], 0, b - a + 1);
        return new Mk(out);
    }

    private static List<Read> digits(List<Mk> masks, List<Glyph> models) {
        List<Read> out = new ArrayList<>();
        for (Mk mk : masks) {
            Read lu = recognise(mk, models, "0123456789");
            int h = mk.h(), w = mk.w();
            if (lu.score < 0.65 && w > 1.25 * h) {                 // two glued digits (a zero is nearly square)
                Read[] best = null;
                double bestMin = -1e9;
                for (int x = (int) (0.2 * w); x <= (int) (0.8 * w); x++) {
                    Mk g = trim(mk.m, 0, x), d = trim(mk.m, x, w);
                    if (g.w() > 0 && d.w() > 0) {
                        Read[] pair = {recognise(g, models, "0123456789"), recognise(d, models, "0123456789")};
                        double mn = Math.min(pair[0].score, pair[1].score);
                        if (best == null || mn > bestMin) {
                            best = pair;
                            bestMin = mn;
                        }
                    }
                }
                if (best != null && bestMin >= 0.65) {
                    out.add(best[0]);
                    out.add(best[1]);
                    continue;
                }
            }
            out.add(lu);
        }
        return out;
    }

    /** {value, score} of the whole number found in roi, or {-1, 0}. The digit height is not known exactly, so a few are
     *  tried: the reading with the most digits wins (then the best weakest digit). */
    static double[] readNumber(Pic roi, double hIcon, List<Glyph> models, String mode, double[] factors, double min, int minDigits) {
        if (models.isEmpty() || roi.empty()) return new double[]{-1, 0};
        if (roi.h < 60) {                                          // small digits read better enlarged
            double k = roi.h < 40 ? 3.0 : 2.0;
            roi = cubic(roi, k);
            hIcon *= k;
        }
        double[] best = {-1, 0};
        int nMax = 0;
        for (double f : factors) {
            List<Read> lus = digits(glyphs(roi, f * hIcon, mode, models), models);
            if (lus.size() < minDigits) continue;
            double sc = 1e9;
            for (Read r : lus) sc = Math.min(sc, r.score);
            if (sc >= min && (lus.size() > nMax || (lus.size() == nMax && sc > best[1]))) {
                StringBuilder sb = new StringBuilder();
                for (Read r : lus) sb.append(r.c);
                if (sb.length() > 17) continue;
                best = new double[]{Long.parseLong(sb.toString()), sc};
                nMax = lus.size();
            }
        }
        return best;
    }

    static final double[] HUD_FACTORS = {0.6, 0.5, 0.7, 0.8};

    // ------------------------------------------------------------------ the resource bars
    private static List<int[]> blobs(boolean[] m, int w, int h, double hMin, double hMax) {
        Blobs bl = components(m, w, h);
        List<int[]> out = new ArrayList<>();
        for (int i = 1; i < bl.n; i++) {
            int[] s = bl.st[i];
            if (s[3] >= hMin && s[3] <= hMax && s[2] >= 0.6 * s[3] && s[4] >= 0.3 * s[2] * s[3]) out.add(s);
        }
        return out;
    }

    /** {"gold": Icon, "elixir": Icon} of the village HUD, found by colour (what is not seen is missing). */
    static Map<String, Icon> icons(Pic img) {
        Map<String, Icon> res = new HashMap<>();
        int ox = (int) (0.45 * img.w);
        Pic zone = img.crop(ox, 0, img.w, (int) (0.40 * img.h));
        boolean[] gold = new boolean[zone.w * zone.h], elix = new boolean[zone.w * zone.h];
        for (int y = 0; y < zone.h; y++) {
            for (int x = 0; x < zone.w; x++) {
                int[] c = hsv(zone.b(x, y), zone.g(x, y), zone.r(x, y));
                int t = c[0], s = c[1], v = c[2];
                gold[y * zone.w + x] = t >= 15 && t <= 35 && s > 140 && v > 170;
                elix[y * zone.w + x] = t >= 135 && t <= 170 && s > 110 && v > 120;
            }
        }
        double hMin = 0.042 * img.h, hMax = 0.085 * img.h;
        List<int[]> g = blobs(gold, zone.w, zone.h, hMin, hMax), e = blobs(elix, zone.w, zone.h, hMin, hMax);
        // 1. a gold and an elixir icon on the same column, one bar apart (the normal case)
        g.sort((p, q) -> p[1] != q[1] ? Integer.compare(p[1], q[1]) : Integer.compare(q[0], p[0]));
        e.sort((p, q) -> Integer.compare(p[1], q[1]));
        for (int[] gb : g) {
            for (int[] eb : e) {
                double dy = (eb[1] + eb[3] / 2.0) - (gb[1] + gb[3] / 2.0);
                if (Math.abs((gb[0] + gb[2]) - (eb[0] + eb[2])) <= 0.4 * gb[3] && dy >= 1.1 * gb[3] && dy <= 1.7 * gb[3]) {
                    res.put("gold", new Icon("gold", ox + gb[0], gb[1], ox + gb[0] + gb[2], gb[1] + gb[3]));
                    res.put("elixir", new Icon("elixir", ox + eb[0], eb[1], ox + eb[0] + eb[2], eb[1] + eb[3]));
                    return res;
                }
            }
        }
        // 2. only one of them was seen by colour (the other is blurred, hidden by a popup...): the icons are in the
        //    right-most column of the screen, so the right-most blob is the icon and the other bar is one line away
        String bestKey = null;
        int[] best = null;
        for (int pass = 0; pass < 2; pass++) {
            for (int[] b : pass == 0 ? g : e) {
                if (ox + b[0] + b[2] < 0.88 * img.w) continue;
                if (best == null || b[0] + b[2] > best[0] + best[2] || (b[0] + b[2] == best[0] + best[2] && b[1] < best[1])) {
                    best = b;
                    bestKey = pass == 0 ? "gold" : "elixir";
                }
            }
        }
        if (best == null) return res;
        Icon ic = new Icon(bestKey, ox + best[0], best[1], ox + best[0] + best[2], best[1] + best[3]);
        res.put(bestKey, ic);
        double h = ic.h();
        if (bestKey.equals("elixir")) {
            int hg = (int) Math.rint(0.93 * h);
            int y0 = (int) Math.rint(ic.cy() - 1.26 * h - hg / 2.0);
            res.put("gold", new Icon("gold", ic.x1 - hg, y0, ic.x1, y0 + hg));
        } else {
            int he = (int) Math.rint(1.08 * h);
            int y0 = (int) Math.rint(ic.cy() + 1.36 * h - he / 2.0);
            res.put("elixir", new Icon("elixir", ic.x1 - he, y0, ic.x1, y0 + he));
        }
        return res;
    }

    /** Where the number of a bar is: left of the icon, on the line of the icon (dy: lines further down). */
    private static Pic numberRoi(Pic img, Icon ic, double dy) {
        double h = ic.h(), cy = ic.cy() + dy * h;
        int x1 = (int) (ic.left() - 0.1 * h), x0 = (int) (ic.left() - 6.4 * h);
        return img.crop(Math.max(0, x0), Math.max(0, (int) (cy - 0.5 * h)), Math.max(0, x1), (int) (cy + 0.5 * h));
    }

    /** Amount shown on the bar of this icon, or -1. */
    static long amount(Pic img, Icon ic, List<Glyph> models) {
        double[] r = readNumber(numberRoi(img, ic, 0), ic.h(), models, "hud", HUD_FACTORS, 0.5, 1);
        return r[0] < 0 ? -1 : (long) r[0];
    }

    /** Is the pale information panel shown under the bar of this icon? */
    static boolean popupShown(Pic img, Icon ic) {
        double h = ic.h();
        Pic r = img.crop((int) (ic.left() - 5.5 * h), (int) (ic.cy() + 0.75 * h), (int) (ic.left() - 1.0 * h), (int) (ic.cy() + 1.3 * h));
        if (r.empty()) return false;
        int pale = 0;
        for (int y = 0; y < r.h; y++) {
            for (int x = 0; x < r.w; x++) {
                int[] c = hsv(r.b(x, y), r.g(x, y), r.r(x, y));
                if (c[2] > 190 && c[1] < 75) pale++;
            }
        }
        return (double) pale / (r.w * r.h) > 0.30;
    }

    /** The "Max." line of the panel shown when the bar of this icon was tapped, or -1. */
    static long capacity(Pic img, Icon ic, List<Glyph> models) {
        double[] best = {-1, 0};
        for (double dy : new double[]{1.0, 0.9, 1.1, 0.8, 1.2}) {
            double[] r = readNumber(numberRoi(img, ic, dy), ic.h(), models, "strict", new double[]{0.7, 0.6, 0.8, 0.5}, 0.5, 4);
            if (r[0] >= 0 && r[1] > best[1]) best = r;
            if (r[1] >= 0.8) break;
        }
        return best[0] < 0 ? -1 : (long) best[0];
    }

    // ------------------------------------------------------------------ prices
    /** {price or -1, red: 1 red / 0 white / -1 unknown} of a row of the Build list, from the box of its label
     *  (x, y, w, h). The price is on the line under the name, right-aligned; it is red when it cannot be paid. */
    static long[] rowPrice(Pic img, int hx, int hy, int hw, int hh, List<Glyph> models) {
        int cy = hy + hh / 2;
        Pic roi = img.crop((int) (hx + 0.8 * hw), (int) (cy + 0.3 * hh), (int) (hx + 2.9 * hw), (int) (cy + 1.9 * hh));
        if (roi.empty()) return new long[]{-1, -1};
        double[] v = readNumber(roi, 1.7 * hh, models, "price", HUD_FACTORS, 0.5, 3);
        int red = 0, white = 0;
        for (int y = 0; y < roi.h; y++) {
            for (int x = 0; x < roi.w; x++) {
                int b = roi.b(x, y), g = roi.g(x, y), r = roi.r(x, y);
                if (r >= 190 && r - Math.max(g, b) >= 80) red++;
                if (r >= 222 && g >= 222 && b >= 222) white++;
            }
        }
        long colour = red + white < 12 ? -1 : (red > white ? 1 : 0);
        return new long[]{v[0] < 0 ? -1 : (long) v[0], colour};
    }

    /** {price or -1, currency: 1 gold / 2 elixir / 0 unknown} written on the Confirm button of the upgrade dialog, from
     *  the box (x, y, w, h) of the word on the button: the price is on the line under it, then the coin or the drop. */
    static long[] dialogPrice(Pic img, int hx, int hy, int hw, int hh, List<Glyph> models) {
        int cy = hy + hh / 2;
        int y0 = (int) (cy + 0.8 * hh), y1 = (int) (cy + 2.7 * hh);
        Pic roi = img.crop((int) (hx - 0.32 * hw), y0, (int) (hx + 0.88 * hw), y1);
        double[] v = readNumber(roi, 2.0 * hh, models, "hud", HUD_FACTORS, 0.5, 3);
        Pic icon = img.crop((int) (hx + 0.88 * hw), y0, (int) (hx + 1.4 * hw), y1);
        long currency = 0;
        if (!icon.empty()) {
            int yellow = 0, pink = 0;
            for (int y = 0; y < icon.h; y++) {
                for (int x = 0; x < icon.w; x++) {
                    int[] c = hsv(icon.b(x, y), icon.g(x, y), icon.r(x, y));
                    if (c[0] >= 15 && c[0] <= 35 && c[1] > 120 && c[2] > 150) yellow++;
                    if (c[0] >= 135 && c[0] <= 170 && c[1] > 90 && c[2] > 100) pink++;
                }
            }
            if (Math.max(yellow, pink) >= 15) currency = yellow > pink ? 1 : 2;
        }
        return new long[]{v[0] < 0 ? -1 : (long) v[0], currency};
    }

    /** The glyph models from the centred vectors of Chiffres.modeles(). */
    static List<Glyph> models(Map<String, List<float[]>> centred) {
        List<Glyph> out = new ArrayList<>();
        for (Map.Entry<String, List<float[]>> e : centred.entrySet()) {
            if (e.getKey().length() != 1 || !Character.isDigit(e.getKey().charAt(0))) continue;
            for (float[] v : e.getValue()) out.add(new Glyph(e.getKey().charAt(0), v));
        }
        return out;
    }

    static String describe(long[] a) { return Arrays.toString(a); }
}
