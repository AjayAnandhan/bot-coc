package app.botcoc;

import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lecture des chiffres du jeu : butin, « Dégâts généraux », compteurs « x50 », étoiles. */
final class Digits {
    private Digits() {}

    /** Masque binaire d'un caractère (valeurs 0 ou 1). */
    static final class Mask {
        final int w, h;
        final byte[] p;

        Mask(int w, int h) { this(w, h, new byte[Math.max(0, w) * Math.max(0, h)]); }

        Mask(int w, int h, byte[] p) {
            this.w = Math.max(0, w);
            this.h = Math.max(0, h);
            this.p = p;
        }

        boolean at(int x, int y) { return p[y * w + x] != 0; }

        int dimension() { return w * h; }

        Mask columns(int a, int b) {
            a = Math.max(0, Math.min(w, a));
            b = Math.max(a, Math.min(w, b));
            Mask r = new Mask(b - a, h);
            for (int y = 0; y < h; y++) System.arraycopy(p, y * w + a, r.p, y * r.w, r.w);
            return r;
        }

        Mask lines(int a, int b) {
            a = Math.max(0, Math.min(h, a));
            b = Math.max(a, Math.min(h, b));
            return new Mask(w, b - a, Arrays.copyOfRange(p, a * w, b * w));
        }
    }

    /** Un caractère lu : (caractère, score de 0 à 1). */
    static final class ReadResult {
        final String c;
        final double s;

        ReadResult(String c, double s) {
            this.c = c;
            this.s = s;
        }
    }

    private static Map<String, List<float[]>> glyphs;     // vecteurs centrés
    private static Map<String, List<Double>> norms;

    static synchronized Map<String, List<float[]>> models() {
        if (glyphs == null) {
            glyphs = new LinkedHashMap<>();
            norms = new LinkedHashMap<>();
            File[] fs = new File(Config.templates(), "glyphes").listFiles();
            if (fs != null) {
                String[] names = new String[fs.length];
                for (int i = 0; i < fs.length; i++) names[i] = fs[i].getPath();
                Arrays.sort(names);
                for (String n : names) {
                    if (!n.endsWith(".png")) continue;
                    Img img = Img.read(new File(n), false);
                    if (img == null) continue;
                    String name = new File(n).getName();
                    String c = name.substring(0, name.length() - 4).split("_")[0];
                    float[] v = new float[img.w * img.h];
                    double s = 0;
                    for (int i = 0; i < v.length; i++) {
                        v[i] = (img.p[i] & 0xff) / 255f;
                        s += v[i];
                    }
                    float m = (float) (s / v.length);
                    double n2 = 0;
                    for (int i = 0; i < v.length; i++) {
                        v[i] -= m;
                        n2 += (double) v[i] * v[i];
                    }
                    glyphs.computeIfAbsent(c, k -> new ArrayList<>()).add(v);
                    norms.computeIfAbsent(c, k -> new ArrayList<>()).add(Math.sqrt(n2));
                }
            }
        }
        return glyphs;
    }

    /** Composantes connexes (8 voisins) : {n, stats (x, y, w, h, aire) × n, étiquettes}. */
    static final class Components {
        final int n;
        final int[] stats;
        final int[] labels;
        final int w;

        Components(int n, int[] stats, int[] labels, int w) {
            this.n = n;
            this.stats = stats;
            this.labels = labels;
            this.w = w;
        }

        int x(int i) { return stats[i * 5]; }
        int y(int i) { return stats[i * 5 + 1]; }
        int lw(int i) { return stats[i * 5 + 2]; }
        int lh(int i) { return stats[i * 5 + 3]; }
        int area(int i) { return stats[i * 5 + 4]; }
    }

    static Components components(byte[] mask, int w, int h, boolean labels) {
        if (w == 0 || h == 0) return new Components(1, new int[5], new int[0], w);
        Mat m = new Mat(h, w, CvType.CV_8UC1), lab = new Mat(), st = new Mat(), cen = new Mat();
        try {
            m.put(0, 0, mask);
            int n = Imgproc.connectedComponentsWithStats(m, lab, st, cen, 8, CvType.CV_32S);
            int[] stats = new int[n * 5];
            st.get(0, 0, stats);
            int[] l = new int[0];
            if (labels) {
                l = new int[w * h];
                lab.get(0, 0, l);
            }
            return new Components(n, stats, l, w);
        } finally {
            m.release();
            lab.release();
            st.release();
            cen.release();
        }
    }

    /** Caractères d'une ligne de texte du jeu (clairs, cernés de noir), de gauche à droite,
     *  découpés s'ils se touchent. */
    static List<Mask> glyphs(Img roi, double refH) {
        List<Mask> output = new ArrayList<>();
        if (roi.empty()) return output;
        Img hsv = roi.hsv();
        int w = roi.w, h = roi.h;
        byte[] m = new byte[w * h];
        for (int i = 0; i < w * h; i++) {
            if ((hsv.p[i * 3 + 2] & 0xff) > 165 && (hsv.p[i * 3 + 1] & 0xff) < 90) m[i] = 1;
        }
        Components cc = components(m, w, h, true);
        List<Integer> cands = new ArrayList<>();
        for (int i = 1; i < cc.n; i++) {
            if (0.4 * refH <= cc.lh(i) && cc.lh(i) <= 0.85 * refH && cc.area(i) >= 0.035 * refH * refH) cands.add(i);
        }
        if (cands.isEmpty()) return output;
        List<Integer> ys = new ArrayList<>(), hs = new ArrayList<>();
        for (int i : cands) {
            ys.add(cc.y(i));
            hs.add(cc.lh(i));
        }
        double top = Img.median(ys), hh = Img.median(hs);
        List<Integer> kept = new ArrayList<>();
        for (int i : cands) {
            if (Math.abs(cc.y(i) - top) < 0.3 * hh && Math.abs(cc.lh(i) - hh) < 0.3 * hh) kept.add(i);
        }
        kept.sort((a, b) -> Integer.compare(cc.x(a), cc.x(b)));
        List<Integer> wides = new ArrayList<>();
        for (int i : kept) if (cc.lw(i) > 0.45 * hh) wides.add(cc.lw(i));
        double lt = wides.isEmpty() ? 0.75 * hh : Img.median(wides);
        Integer prevEnd = null;
        for (int i : kept) {
            int x = cc.x(i), y = cc.y(i), cw = cc.lw(i), ch = cc.lh(i);
            if (prevEnd != null && x - prevEnd > 1.6 * lt) break;
            Mask mk = new Mask(cw, ch);
            for (int yy = 0; yy < ch; yy++) {
                for (int xx = 0; xx < cw; xx++) {
                    if (cc.labels[(y + yy) * w + x + xx] == i) mk.p[yy * cw + xx] = 1;
                }
            }
            int k = cw > 1.45 * lt ? Img.roundShape(cw / lt) : 1;
            if (k <= 1) {
                output.add(mk);
            } else {
                // chiffres collés : en k - 1, k ou k + 1 morceaux (deux « 0 » collés sont plus larges
                // que deux chiffres moyens) ; on garde la découpe dont le morceau le moins
                // ressemblant ressemble le plus à un caractère
                List<Mask> better = null;
                double betterScore = 0;
                for (int n = k - 1; n <= k + 1; n++) {
                    if (n < 2) continue;
                    List<Mask> parts = cutOut(mk, n, lt);
                    double worst = parts.isEmpty() ? -1.0 : Double.MAX_VALUE;
                    for (Mask part : parts) worst = Math.min(worst, recognize(part, null).s);
                    if (better == null || worst > betterScore) {
                        better = parts;
                        betterScore = worst;
                    }
                }
                output.addAll(better);
            }
            prevEnd = x + cw;
        }
        return output;
    }

    /** Un masque de k caractères collés, coupé aux colonnes les plus creuses. */
    private static List<Mask> cutOut(Mask mk, int k, double lt) {
        int cw = mk.w, ch = mk.h;
        int[] cols = new int[cw];
        for (int yy = 0; yy < ch; yy++) for (int xx = 0; xx < cw; xx++) cols[xx] += mk.p[yy * cw + xx];
        List<Integer> cuts = new ArrayList<>();
        cuts.add(0);
        for (int j = 1; j < k; j++) {
            int c = (int) ((double) cw * j / k);
            int a = Math.max(1, c - (int) (0.25 * lt)), b = Math.min(cw - 1, c + (int) (0.25 * lt));
            if (b > a) {
                int best = a;
                for (int t = a; t < b; t++) if (cols[t] < cols[best]) best = t;
                cuts.add(best);
            } else {
                cuts.add(c);
            }
        }
        cuts.add(cw);
        List<Mask> parts = new ArrayList<>();
        for (int q = 0; q + 1 < cuts.size(); q++) {
            Mask part = mk.columns(cuts.get(q), cuts.get(q + 1));
            int firstOne = -1, last = -1;
            for (int yy = 0; yy < part.h; yy++) {
                boolean full = false;
                for (int xx = 0; xx < part.w && !full; xx++) full = part.at(xx, yy);
                if (full) {
                    if (firstOne < 0) firstOne = yy;
                    last = yy;
                }
            }
            if (firstOne >= 0) parts.add(part.lines(firstOne, last + 1));
        }
        return parts;
    }

    /** Masque d'un caractère centré dans un cadre fixe de 24×28 (proportions conservées). */
    static float[] normalize(Mask mk) {
        int h = mk.h, w = mk.w;
        int widthPx = Math.max(w, Img.roundShape(0.9 * h));
        float[] box = new float[h * widthPx];
        int dx = (widthPx - w) / 2;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) box[y * widthPx + dx + x] = mk.p[y * w + x];
        Mat a = new Mat(h, widthPx, CvType.CV_32FC1), b = new Mat();
        try {
            a.put(0, 0, box);
            Imgproc.resize(a, b, new Size(24, 28), 0, 0, Imgproc.INTER_AREA);
            float[] r = new float[24 * 28];
            b.get(0, 0, r);
            return r;
        } finally {
            a.release();
            b.release();
        }
    }

    static ReadResult recognize(Mask mk, String alphabet) {
        Map<String, List<float[]>> models = models();
        if (mk.w == 0 || mk.h == 0) return new ReadResult(null, -1.0);
        float[] v = normalize(mk);
        double s = 0;
        for (float f : v) s += f;
        float avg = (float) (s / v.length);
        double nv2 = 0;
        for (int i = 0; i < v.length; i++) {
            v[i] -= avg;
            nv2 += (double) v[i] * v[i];
        }
        double nv = Math.sqrt(nv2);
        String bestC = null;
        double bestS = -1.0;
        for (Map.Entry<String, List<float[]>> e : models.entrySet()) {
            String c = e.getKey();
            if (alphabet != null && !alphabet.contains(c)) continue;
            List<float[]> items = e.getValue();
            List<Double> ns = norms.get(c);
            for (int q = 0; q < items.size(); q++) {
                float[] t = items.get(q);
                if (t.length != v.length) continue;
                double d = nv * ns.get(q);
                double dot = 0;
                for (int i = 0; i < v.length; i++) dot += (double) v[i] * t[i];
                double sc = d != 0 ? dot / d : 0.0;
                if (sc > bestS) {
                    bestS = sc;
                    bestC = c;
                }
            }
        }
        return new ReadResult(bestC, bestS);
    }

    /** Plus grande tache pleine et à peu près ronde d'un masque : {x, y, w, h} ou null. */
    static int[] blob(byte[] mask, int w, int h, double minArea) {
        Components cc = components(mask, w, h, false);
        int choice = -1;
        for (int i = 1; i < cc.n; i++) {
            int lw = cc.lw(i), lh = cc.lh(i), a = cc.area(i);
            double r = (double) lw / lh;
            if (a >= minArea && r >= 0.7 && r <= 1.4 && a >= 0.55 * lw * lh && (choice < 0 || a > cc.area(choice))) choice = i;
        }
        return choice < 0 ? null : new int[]{cc.x(choice), cc.y(choice), cc.lw(choice), cc.lh(choice)};
    }

    /** Chiffres (masques) des trois lignes du butin disponible : or, élixir, élixir noir ; null
     *  si l'écran n'affiche pas de butin. */
    static List<List<Mask>> lootLines(Screen screen) {
        Img zone = screen.zone(0, 0, (int) (0.25 * screen.w), (int) (0.40 * screen.h));
        Img hsv = zone.hsv();
        int w = zone.w, h = zone.h, n = w * h;
        double minArea = 0.002 * h * w;
        byte[] piece = new byte[n], drop = new byte[n];
        for (int i = 0; i < n; i++) {
            int t = hsv.p[i * 3] & 0xff, s = hsv.p[i * 3 + 1] & 0xff, v = hsv.p[i * 3 + 2] & 0xff;
            if (t >= 15 && t <= 35 && s > 140 && v > 170) piece[i] = 1;
            if (t >= 135 && t <= 170 && s > 110 && v > 120) drop[i] = 1;
        }
        int[] p = blob(piece, w, h, minArea);
        if (p == null) return null;
        int x = p[0], y = p[1], pw = p[2], ph = p[3];
        double step = 1.48 * ph;
        int[] g = blob(drop, w, h, 0.6 * minArea);
        if (g != null) {
            double dy = g[1] + g[3] / 2.0 - (y + ph / 2.0);
            if (Math.abs(g[0] + g[2] / 2.0 - (x + pw / 2.0)) < pw && 1.1 * ph < dy && dy < 2.0 * ph) step = dy;
        }
        List<List<Mask>> lines = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            double cy = y + ph / 2.0 + k * step;
            Img roi = zone.crop((int) (x + 1.1 * pw), Math.max(0, (int) (cy - 0.62 * ph)), (int) (x + 7.5 * pw), (int) (cy + 0.62 * ph));
            lines.add(roi.empty() ? new ArrayList<>() : glyphs(roi, ph));
        }
        return lines;
    }

    /** Masque débarrassé de ses lignes et colonnes vides. */
    static Mask crop(Mask mk) {
        int l0 = -1, l1 = -1, c0 = -1, c1 = -1;
        for (int y = 0; y < mk.h; y++) {
            for (int x = 0; x < mk.w; x++) {
                if (mk.at(x, y)) {
                    if (l0 < 0) l0 = y;
                    l1 = y;
                    if (c0 < 0 || x < c0) c0 = x;
                    if (x > c1) c1 = x;
                }
            }
        }
        if (l0 < 0) return mk;
        return mk.lines(l0, l1 + 1).columns(c0, c1 + 1);
    }

    static final String DIGITS = "0123456789";
    /** Au-delà, une lecture du butin est fausse (chiffres mal coupés). */
    static final long MAX_LOOT = 20_000_000;

    /** Un glyphe large et mal reconnu est essayé coupé en deux à chaque colonne. */
    static List<ReadResult> readDigits(List<Mask> masks) {
        List<ReadResult> output = new ArrayList<>();
        for (Mask m : masks) {
            ReadResult lu = recognize(m, DIGITS);
            int h = m.h, w = m.w;
            if (lu.s < 0.65 && w > 0.9 * h) {
                ReadResult[] bestFound = null;
                for (int x = (int) (0.2 * w); x <= (int) (0.8 * w); x++) {
                    Mask g = crop(m.columns(0, x)), d = crop(m.columns(x, w));
                    if (g.dimension() > 0 && d.dimension() > 0) {
                        ReadResult[] pair = {recognize(g, DIGITS), recognize(d, DIGITS)};
                        if (bestFound == null || Math.min(pair[0].s, pair[1].s) > Math.min(bestFound[0].s, bestFound[1].s)) {
                            bestFound = pair;
                        }
                    }
                }
                if (bestFound != null && Math.min(bestFound[0].s, bestFound[1].s) >= 0.65) {
                    output.add(bestFound[0]);
                    output.add(bestFound[1]);
                    continue;
                }
            }
            output.add(lu);
        }
        return output;
    }

    private static Long number(List<ReadResult> readOnes, double minValue) {
        if (readOnes.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (ReadResult l : readOnes) {
            if (l.s < minValue || l.c == null) return null;
            sb.append(l.c);
        }
        try {
            return Long.parseLong(sb.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static final class Loot {
        final long or, elixir, black;

        Loot(long or, long elixir, long black) {
            this.or = or;
            this.elixir = elixir;
            this.black = black;
        }

        long total() { return or + elixir + (long) Config.DARK_WEIGHT * black; }

        boolean sufficient() {
            return total() >= Config.minTotalLoot
                    && (Config.minGold < 0 || or >= Config.minGold)
                    && (Config.minElixir < 0 || elixir >= Config.minElixir)
                    && (Config.minDark < 0 || black >= Config.minDark);
        }

        static boolean perResource() { return Config.minGold >= 0 || Config.minElixir >= 0 || Config.minDark >= 0; }

        @Override
        public String toString() {
            String t = spaces(or) + " gold · " + spaces(elixir) + " elixir · " + spaces(black) + " dark";
            if (!perResource()) t += " = " + spaces(total()) + " total";
            return t;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Loot && ((Loot) o).or == or && ((Loot) o).elixir == elixir && ((Loot) o).black == black;
        }

        @Override
        public int hashCode() { return Long.hashCode(or * 31 + elixir * 7 + black); }
    }

    static String spaces(long n) {
        String s = Long.toString(n);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) sb.append(',');
            sb.append(s.charAt(i));
        }
        return sb.toString();
    }

    static String setLoot() {
        String t;
        if (Loot.perResource()) {
            List<String> parts = new ArrayList<>();
            if (Config.minGold >= 0) parts.add("gold ≥ " + spaces(Config.minGold));
            if (Config.minElixir >= 0) parts.add("elixir ≥ " + spaces(Config.minElixir));
            if (Config.minDark >= 0) parts.add("dark ≥ " + spaces(Config.minDark));
            t = "attack if " + String.join(" and ", parts);
            if (Config.minTotalLoot > 0) t += " and gold + elixir + " + Config.DARK_WEIGHT + " × dark ≥ " + spaces(Config.minTotalLoot);
        } else if (Config.minTotalLoot > 0) {
            t = "attack if gold + elixir + " + Config.DARK_WEIGHT + " × dark ≥ " + spaces(Config.minTotalLoot);
        } else {
            t = "attack the first village found (no minimum loot)";
        }
        return t;
    }

    /** Butin disponible affiché en haut à gauche pendant l'observation, ou null. */
    static Loot readLoot(Screen screen) {
        List<List<Mask>> lines = lootLines(screen);
        if (lines == null) return null;
        long[] values = new long[3];
        for (int k = 0; k < 3; k++) {
            List<ReadResult> readOnes = readDigits(lines.get(k));
            Long n = number(readOnes, 0.65);
            if (n != null) {
                values[k] = n;
            } else if (k == 2) {
                values[k] = 0;
            } else {
                return null;
            }
        }
        if (Math.max(values[0], values[1]) > MAX_LOOT || values[2] > MAX_LOOT / 50) return null;
        return new Loot(values[0], values[1], values[2]);
    }

    /** « Dégâts généraux » (0 à 100) en bas à droite pendant un combat, ou null. */
    static Integer readDamage(Screen screen) {
        int w = screen.w, h = screen.h;
        Img roi = screen.zone(0.885 * w, 0.722 * h, 0.956 * w, 0.780 * h);
        Long v = number(readDigits(glyphs(roi, 0.042 * h)), 0.65);
        return v != null && v <= 100 ? (int) (long) v : null;
    }

    /** Étoiles gagnées (0 à 3), à gauche des « Dégâts généraux ». */
    static int stars(Screen screen) {
        int w = screen.w, h = screen.h, n = 0;
        for (double fx : new double[]{0.8573, 0.8782, 0.8983}) {
            Img z = screen.zone((fx - 0.005) * w, 0.737 * h, (fx + 0.005) * w, 0.759 * h);
            if (z.empty()) continue;
            Img hsv = z.hsv();
            int lights = 0;
            for (int i = 0; i < z.w * z.h; i++) if ((hsv.p[i * 3 + 2] & 0xff) > 170) lights++;
            if ((double) lights / (z.w * z.h) > 0.3) n++;
        }
        return n;
    }

    /** Nombre en haut d'une carte (« x50 » → 50), ou null (héros, engin de siège…). */
    static Integer readCounter(Screen screen, Card card) {
        Integer n = readCounter(screen, card, 0.2);
        return n != null ? n : readCounter(screen, card, 0.05);
    }

    /** La zone lue déborde de `haut` (fraction de la carte) au-dessus d'elle : une carte
     *  sélectionnée remonte un peu. Si le décor au-dessus gêne, on relit sans le débord. */
    static Integer readCounter(Screen screen, Card card, double top) {
        int w = card.x1 - card.x0, h = card.y1 - card.y0;
        Img roi = screen.zone(card.x0 + (int) (0.25 * w), Math.max(0, card.y0 - (int) (top * h)), card.x1, card.y0 + (int) (0.3 * h));
        List<ReadResult> readOnes = new ArrayList<>();
        for (Mask m : glyphs(roi, 0.2 * h)) readOnes.add(recognize(m, null));
        for (int i = 0; i < readOnes.size(); i++) {
            ReadResult l = readOnes.get(i);
            if ("x".equals(l.c) && l.s >= 0.75) {
                List<ReadResult> digits = readOnes.subList(i + 1, readOnes.size());
                if (digits.isEmpty()) return null;
                StringBuilder sb = new StringBuilder();
                for (ReadResult d : digits) {
                    if (d.c == null || !DIGITS.contains(d.c) || d.c.length() != 1 || d.s < 0.65) return null;
                    sb.append(d.c);
                }
                try {
                    return Integer.parseInt(sb.toString());
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return null;
    }
}
