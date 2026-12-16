package app.botcoc;

import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Combat : la barre des troupes (cartes, compteurs, sorts, héros), l'état du combat, les
 *  boutons rouge et vert repérés à leur couleur. */
final class Cards {
    private Cards() {}

    static boolean toNumber(Card c) { return c.number != null && c.number != 0; }

    // ── couleurs ──

    /** Vrai tant que le bouton rouge « Terminer la bataille » / « Abandonner » est là. */
    static boolean inBattle(Screen screen, int[] box) {
        int x = box[0], y = box[1], w = box[2], h = box[3];
        Img z = screen.zone(x, y, x + w, y + h);
        if (z.empty()) return false;
        Img hsv = z.hsv();
        int n = 0, total = z.w * z.h;
        for (int i = 0; i < total; i++) {
            int t = hsv.p[i * 3] & 0xff, s = hsv.p[i * 3 + 1] & 0xff, v = hsv.p[i * 3 + 2] & 0xff;
            if ((t < 10 || t > 170) && s > 120 && v > 90) n++;
        }
        return (double) n / total > 0.2;
    }

    /** Part de pixels vifs et colorés : tombe presque à zéro quand une carte grise. */
    static double colorRate(Img img) {
        if (img.empty()) return Double.NaN;
        Img hsv = img.hsv();
        int n = 0, total = img.w * img.h;
        for (int i = 0; i < total; i++) {
            if ((hsv.p[i * 3 + 1] & 0xff) > 90 && (hsv.p[i * 3 + 2] & 0xff) > 90) n++;
        }
        return (double) n / total;
    }

    private static Img cardImg(Screen screen, Card c) { return screen.zone(c.x0, c.y0, c.x1, c.y1); }

    // ── cartes reconnues par leur dessin ──

    private static final class Model {
        String name;
        Img gray;
        int w, h, dx, dy;
        double[] color;
    }

    private static List<Model> models;

    static synchronized void forget() { models = null; spells = null; }

    /** Partie centrale d'une carte (le dessin) : {x0, y0, x1, y1} dans la carte. */
    private static int[] art(int w, int h) {
        return new int[]{(int) (0.10 * w), (int) (0.30 * h), (int) (0.90 * w), (int) (0.74 * h)};
    }

    private static File cardsFolder() { return new File(Config.templates(), "cartes"); }

    private static synchronized List<Model> models() {
        if (models == null) {
            models = new ArrayList<>();
            File[] fs = cardsFolder().listFiles();
            if (fs != null) {
                Arrays.sort(fs);
                for (File f : fs) {
                    if (!f.getName().endsWith(".png")) continue;
                    Img img = Img.read(f, true);
                    if (img == null) continue;
                    int[] a = art(img.w, img.h);
                    Img drawing = img.crop(a[0], a[1], a[2], a[3]);
                    Model m = new Model();
                    m.name = f.getName().substring(0, f.getName().length() - 4);
                    m.gray = drawing.gray().factor(Config.DOWNSCALE, Imgproc.INTER_AREA);
                    m.w = img.w;
                    m.h = img.h;
                    m.dx = a[0];
                    m.dy = a[1];
                    m.color = drawing.average();
                    models.add(m);
                }
            }
        }
        return models;
    }

    static int modelCount() { return models().size(); }

    static List<Card> knownCards(Screen screen) {
        int ya = (int) (screen.h * Config.BAR[0]);
        Img g = screen.gray();
        Img band = g.crop(0, (int) (ya * Config.DOWNSCALE), g.w, g.h);
        List<Object[]> foundOnes = new ArrayList<>();
        Mat mb = band.mat();
        try {
            for (Model m : models()) {
                if (m.gray.h > band.h || m.gray.w > band.w) continue;
                Mat t = m.gray.mat(), res = new Mat();
                Core.MinMaxLocResult r;
                try {
                    Imgproc.matchTemplate(mb, t, res, Imgproc.TM_CCOEFF_NORMED);
                    r = Core.minMaxLoc(res);
                } finally {
                    t.release();
                    res.release();
                }
                if (r.maxVal < 0.80) continue;
                int x0 = (int) (r.maxLoc.x / Config.DOWNSCALE) - m.dx;
                int y0 = (int) (r.maxLoc.y / Config.DOWNSCALE) + ya - m.dy;
                Img cameraView = screen.zone(Math.max(0, x0), Math.max(0, y0), x0 + m.w, y0 + m.h);
                int[] a = art(cameraView.w, cameraView.h);
                Img drawing = cameraView.crop(a[0], a[1], a[2], a[3]);
                if (drawing.empty()) continue;
                double[] avg = drawing.average();
                double gap = 0;
                for (int k = 0; k < 3; k++) gap = Math.max(gap, Math.abs(avg[k] - m.color[k]));
                if (gap > 45) continue;
                Card c = new Card(x0, y0, x0 + m.w, y0 + m.h);
                c.knownOne = m.name;
                foundOnes.add(new Object[]{r.maxVal, c});
            }
        } finally {
            mb.release();
        }
        foundOnes.sort((p, q) -> Double.compare((double) q[0], (double) p[0]));
        List<Card> cards = new ArrayList<>();
        for (Object[] t : foundOnes) {
            Card c = (Card) t[1];
            boolean free = true;
            for (Card d : cards) if (!(c.x1 <= d.x0 || c.x0 >= d.x1)) free = false;
            if (free) cards.add(c);
        }
        return cards;
    }

    // ── cartes vues comme des blocs clairs (décor sombre) ──

    static List<Card> cardsByBrightness(Screen screen) {
        int h = screen.h, w = screen.w;
        int ya = (int) (h * Config.BAR[0]);
        Img z = screen.zone(0, ya, w, (int) (h * Config.BAR[1]));
        Img hsv = z.hsv();
        int zw = z.w, zh = z.h;
        boolean[] bright = new boolean[zw * zh];
        for (int i = 0; i < zw * zh; i++) bright[i] = (hsv.p[i * 3 + 2] & 0xff) > 120;
        double[] col = new double[zw];
        for (int y = 0; y < zh; y++) for (int x = 0; x < zw; x++) if (bright[y * zw + x]) col[x]++;
        for (int x = 0; x < zw; x++) col[x] /= zh;
        int k = Math.max(3, (int) (0.002 * w) | 1);
        int r = (k - 1) / 2;
        boolean[] top = new boolean[zw];
        for (int x = 0; x < zw; x++) {
            double s = 0;
            for (int t = -r; t <= k - 1 - r; t++) {
                int xx = x + t;
                if (xx >= 0 && xx < zw) s += col[xx];
            }
            top[x] = s / k > 0.28;
        }
        List<int[]> blocks = new ArrayList<>();
        for (int[] s : Img.segments(top)) {
            if (!blocks.isEmpty()) {
                int[] lastItem = blocks.get(blocks.size() - 1);
                if (s[0] - lastItem[1] < 0.004 * w && s[1] - lastItem[0] <= 0.07 * w) {
                    lastItem[1] = s[1];
                    continue;
                }
            }
            blocks.add(new int[]{s[0], s[1]});
        }
        List<Card> cards = new ArrayList<>();
        for (int[] b : blocks) {
            int a = b[0], bb = b[1];
            if (!(0.035 * w <= bb - a && bb - a <= 0.09 * w)) continue;
            boolean[] lines = new boolean[zh];
            for (int y = 0; y < zh; y++) {
                int n = 0;
                for (int x = a; x < bb; x++) if (bright[y * zw + x]) n++;
                lines[y] = (double) n / (bb - a) > 0.3;
            }
            List<int[]> segs = Img.segments(lines);
            if (segs.isEmpty()) continue;
            int[] longest = segs.get(0);
            for (int[] s : segs) if (s[1] - s[0] > longest[1] - longest[0]) longest = s;
            if (longest[1] - longest[0] >= 0.10 * h) cards.add(new Card(a, ya + longest[0], bb, ya + longest[1]));
        }
        return cards;
    }

    // ── cartes vues par leur contour sombre (décor clair) ──

    /** Gris de la barre en entiers, flou vertical 5 lignes (comme cv2.blur sur int16). */
    private static short[] grayBlur(Screen screen, int y0, int y1, int[] dims, Size kernel) {
        Img z = screen.zone(0, y0, screen.w, y1).gray();
        dims[0] = z.w;
        dims[1] = z.h;
        if (z.empty()) return new short[0];
        Mat a = new Mat(), b = new Mat(), m = z.mat();
        try {
            m.convertTo(a, CvType.CV_16S);
            Imgproc.blur(a, b, kernel);
            short[] r = new short[z.w * z.h];
            b.get(0, 0, r);
            return r;
        } finally {
            a.release();
            b.release();
            m.release();
        }
    }

    static final class LineSet {
        final List<Double> positions;
        final short[] g;
        final int w, h;

        LineSet(List<Double> positions, short[] g, int w, int h) {
            this.positions = positions;
            this.g = g;
            this.w = w;
            this.h = h;
        }
    }

    static LineSet darkLines(Screen screen, int y0, int y1) {
        int[] dims = new int[2];
        short[] g = grayBlur(screen, y0 + 8, y1 - 8, dims, new Size(1, 5));
        int w = dims[0], h = dims[1];
        double[] valley = new double[w];
        if (h > 0) {
            for (int d = 2; d <= 5; d++) {
                for (int x = 0; x < w; x++) {
                    int xg = Math.floorMod(x - d, w), xd = Math.floorMod(x + d, w);
                    int n = 0;
                    for (int y = 0; y < h; y++) {
                        int v = g[y * w + x];
                        if (Math.min(g[y * w + xg], g[y * w + xd]) - v > 18) n++;
                    }
                    valley[x] = Math.max(valley[x], (double) n / h);
                }
            }
        }
        boolean[] m = new boolean[w];
        for (int x = 0; x < w; x++) m[x] = valley[x] >= 0.6;
        List<Double> pos = new ArrayList<>();
        for (int[] s : Img.segments(m)) pos.add((s[0] + s[1] - 1) / 2.0);
        return new LineSet(pos, g, w, h);
    }

    static boolean emptyBetween(List<Double> strokes, double a, double b) {
        for (double t : strokes) if (a + 4 < t && t < b - 4) return false;
        return true;
    }

    static Double widthByContours(List<Double> strokes, int h) {
        List<Double> gaps = new ArrayList<>();
        for (int i = 0; i < strokes.size(); i++) {
            for (int j = i + 1; j < strokes.size(); j++) {
                double e = strokes.get(j) - strokes.get(i);
                if (0.105 * h <= e && e <= 0.14 * h && emptyBetween(strokes, strokes.get(i), strokes.get(j))) gaps.add(e);
            }
        }
        if (gaps.isEmpty()) return null;
        int bestOne = 0, maxVotes = -1;
        for (int i = 0; i < gaps.size(); i++) {
            double e = gaps.get(i);
            int v = 0;
            for (double f : gaps) if (Math.abs(e - f) <= 0.02 * e) v++;
            if (v > maxVotes) {
                maxVotes = v;
                bestOne = i;
            }
        }
        double ref = gaps.get(bestOne);
        List<Double> nears = new ArrayList<>();
        for (double e : gaps) if (Math.abs(e - ref) <= 0.02 * e) nears.add(e);
        return Img.median(nears);
    }

    static List<Card> cardsByContours(Screen screen, double widthPx, int y0, int y1, LineSet tr) {
        List<Double> strokes = tr.positions;
        short[] g = tr.g;
        int w = tr.w, h = tr.h;
        List<Card> cards = new ArrayList<>();
        double end = -1;
        for (int i = 0; i < strokes.size(); i++) {
            double xa = strokes.get(i);
            if (xa <= end) continue;
            for (int j = i + 1; j < strokes.size(); j++) {
                double xb = strokes.get(j);
                if (Math.abs(xb - xa - widthPx) <= 0.06 * widthPx && emptyBetween(strokes, xa, xb)) {
                    int a = Math.max(0, (int) xa + 6), b = Math.min(w, (int) xb - 6);
                    if (b > a && h > 1) {
                        double s = 0;
                        for (int y = 0; y + 1 < h; y++) {
                            for (int x = a; x < b; x++) s += Math.abs(g[(y + 1) * w + x] - g[y * w + x]);
                        }
                        if (s / ((double) (h - 1) * (b - a)) >= 3.5) {
                            cards.add(new Card(Img.roundShape(xa), y0, Img.roundShape(xb), y1));
                            end = xb;
                        }
                    }
                    break;
                }
                if (xb - xa > 1.1 * widthPx) break;
            }
        }
        return cards;
    }

    /** Les cartes de la barre du bas, de gauche à droite. */
    static List<Card> detect(Screen screen) {
        List<Card> knownOnes = knownCards(screen);
        List<Card> others = cardsByBrightness(screen);
        List<Card> ref = !knownOnes.isEmpty() ? knownOnes : others;
        int y0, y1;
        if (!ref.isEmpty()) {
            List<Integer> a = new ArrayList<>(), b = new ArrayList<>();
            for (Card c : ref) {
                a.add(c.y0);
                b.add(c.y1);
            }
            y0 = (int) Img.median(a);
            y1 = (int) Img.median(b);
        } else {
            y0 = (int) (0.83 * screen.h);
            y1 = (int) (0.983 * screen.h);
        }
        LineSet tr = darkLines(screen, y0, y1);
        double widthPx;
        if (!knownOnes.isEmpty()) {
            List<Integer> l = new ArrayList<>();
            for (Card c : knownOnes) l.add(c.x1 - c.x0);
            widthPx = Img.median(l);
        } else {
            Double lc = widthByContours(tr.positions, screen.h);
            if (lc != null) {
                widthPx = lc;
            } else if (others.size() >= 3) {
                List<Integer> l = new ArrayList<>();
                for (Card c : others) l.add(c.x1 - c.x0);
                widthPx = Img.median(l);
            } else {
                widthPx = 0.123 * screen.h;
            }
        }
        others.addAll(cardsByContours(screen, widthPx, y0, y1, tr));
        List<Card> cards = new ArrayList<>(knownOnes);
        for (Card c : others) {
            if (Math.abs((c.x1 - c.x0) - widthPx) > 0.15 * widthPx || Math.abs(c.y1 - y1) > 0.06 * screen.h) continue;
            boolean free = true;
            for (Card d : cards) {
                if (!(c.x1 <= d.x0 + 0.1 * widthPx || c.x0 >= d.x1 - 0.1 * widthPx)) free = false;
            }
            if (free) cards.add(c);
        }
        for (Card c : cards) {
            c.y0 = y0;
            c.y1 = y1;
            c.color0 = colorRate(cardImg(screen, c));
        }
        cards.sort((p, q) -> Integer.compare(p.x0, q.x0));
        return cards;
    }

    /** Retient le dessin des nouvelles cartes sûres (compteur lu, cadre de héros, sort reconnu). */
    static void learn(Screen screen, List<Card> cards) {
        int newItems = 0;
        for (Card c : cards) {
            if (c.knownOne != null || !(toNumber(c) || c.hero || c.spell != null)) continue;
            File[] fs = cardsFolder().listFiles();
            if (fs != null && fs.length >= 60) break;
            String name = "appris_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + "_" + c.x0;
            if (screen.zone(c.x0, c.y0, c.x1, c.y1).writeOut(new File(cardsFolder(), name + ".png"))) {
                c.knownOne = name;
                newItems++;
            }
        }
        if (newItems > 0) {
            synchronized (Cards.class) { models = null; }
            BotLog.log("  " + newItems + " new card(s) learned");
        }
    }

    static boolean exhausted(Screen screen, Card c) {
        return colorRate(cardImg(screen, c)) < 0.4 * c.color0;
    }

    private static Map<String, Img> spells;

    static String identifySpell(Screen screen, Card card) {
        synchronized (Cards.class) {
            if (spells == null) {
                spells = new LinkedHashMap<>();
                File[] fs = new File(Config.templates(), "sorts").listFiles();
                if (fs != null) {
                    Arrays.sort(fs);
                    for (File f : fs) {
                        if (f.getName().endsWith(".png")) spells.put(f.getName().substring(0, f.getName().length() - 4), Img.read(f, true));
                    }
                }
            }
        }
        Img cell = screen.zone(card.x0, card.y0, card.x1, card.y1);
        String bestOne = null;
        double score = 0.6;
        Mat mc = cell.mat();
        try {
            for (Map.Entry<String, Img> e : spells.entrySet()) {
                Img icon = e.getValue();
                if (icon == null || icon.h > cell.h || icon.w > cell.w) continue;
                Mat t = icon.mat(), res = new Mat();
                try {
                    Imgproc.matchTemplate(mc, t, res, Imgproc.TM_CCOEFF_NORMED);
                    double s = Core.minMaxLoc(res).maxVal;
                    if (s > score) {
                        score = s;
                        bestOne = e.getKey();
                    }
                } finally {
                    t.release();
                    res.release();
                }
            }
        } finally {
            mc.release();
        }
        return bestOne;
    }

    /** Les cartes de héros ont un épais cadre bleu foncé (l'engin de siège, non). */
    static boolean heroFrame(Screen screen, Card c) {
        int w = c.x1 - c.x0, h = c.y1 - c.y0;
        Img edge = screen.zone(c.x0, c.y0, c.x0 + Math.max(4, (int) (0.08 * w)), c.y0 + h / 2);
        if (edge.empty()) return false;
        Img hsv = edge.hsv();
        int n = 0, total = edge.w * edge.h;
        for (int i = 0; i < total; i++) {
            int t = hsv.p[i * 3] & 0xff, s = hsv.p[i * 3 + 1] & 0xff, v = hsv.p[i * 3 + 2] & 0xff;
            if (t >= 105 && t <= 140 && s > 120 && v < 170) n++;
        }
        return (double) n / total >= 0.15;
    }

    /** Bande juste au-dessus d'une carte : là qu'apparaît la barre de vie de l'unité posée. */
    static Img bandAbove(Screen screen, Card c) {
        int hc = c.y1 - c.y0, m = (c.x1 - c.x0) / 20;
        int ya = Math.max(0, c.y0 - (int) (0.27 * hc)), yb = c.y0 - (int) (0.09 * hc);
        if (yb <= ya) return new Img(0, 0, 3);
        return screen.zone(c.x0 + m, ya, c.x1 - m, yb);
    }

    /** Une ligne porte-t-elle une barre de vie : remplissage uni vert, jaune, orange ou rouge,
     *  en retrait des deux bords de la carte et long d'au moins un quart de sa largeur ? */
    static boolean healthBar(Img zone) {
        if (zone.empty()) return false;
        Img hsv = zone.hsv();
        int widthPx = zone.w;
        for (int r = 0; r < zone.h; r++) {
            boolean[] line = new boolean[widthPx];
            for (int x = 0; x < widthPx; x++) {
                int i = (r * widthPx + x) * 3;
                int t = hsv.p[i] & 0xff, s = hsv.p[i + 1] & 0xff, v = hsv.p[i + 2] & 0xff;
                line[x] = s > 120 && v > 110 && (t <= 28 || (t >= 48 && t <= 82) || t >= 168);
            }
            int a = -1;
            for (int x = 0; x < widthPx / 4; x++) if (line[x]) { a = x; break; }
            if (a < 2) continue;
            int b = widthPx;
            for (int x = a; x < widthPx; x++) if (!line[x]) { b = x; break; }
            if (b - a >= 0.25 * widthPx && b <= widthPx - 3) {
                double maxStd = 0;
                for (int k = 0; k < 3; k++) {
                    double s = 0, s2 = 0;
                    for (int x = a; x < b; x++) {
                        int v = zone.v(x, r, k);
                        s += v;
                        s2 += (double) v * v;
                    }
                    double m = s / (b - a);
                    maxStd = Math.max(maxStd, Math.sqrt(Math.max(0, s2 / (b - a) - m * m)));
                }
                if (maxStd < 30) return true;
            }
        }
        return false;
    }

    /** Le cadre d'une carte posée monte haut au-dessus d'elle : au moins deux bords horizontaux
     *  nets qui s'arrêtent aux bords de la carte. */
    static boolean frameAbove(Screen screen, Card c) {
        int hc = c.y1 - c.y0, w = c.x1 - c.x0;
        int ya = c.y0 - (int) (0.29 * hc), yb = c.y0 - (int) (0.15 * hc);
        int xa = c.x0 - (int) (0.11 * w), xb = c.x1 + (int) (0.11 * w);
        if (ya < 2 || xa < 0 || xb > screen.w) return false;
        Img z = screen.zone(xa, ya - 2, xb, yb + 2).gray();
        if (z.empty() || z.h <= 4) return false;
        Mat m = z.mat(), a = new Mat(), b = new Mat();
        short[] g;
        try {
            m.convertTo(a, CvType.CV_16S);
            Imgproc.blur(a, b, new Size(5, 1));
            g = new short[z.w * z.h];
            b.get(0, 0, g);
        } finally {
            m.release();
            a.release();
            b.release();
        }
        int gw = z.w, gh = z.h - 4;
        int mm = (int) (0.09 * w), d = c.x0 - xa;
        int n = 0;
        for (int y = 0; y < gh; y++) {
            int insideCount = 0, nd = 0, hg = 0, ng = 0, hd = 0, ndr = 0;
            for (int x = 0; x < gw; x++) {
                boolean strong = Math.abs(g[(y + 4) * gw + x] - g[y * gw + x]) > 25;
                if (x >= d + mm && x < d + w - mm) { nd++; if (strong) insideCount++; }
                if (x < d - 3) { ng++; if (strong) hg++; }
                if (x >= d + w + 3) { ndr++; if (strong) hd++; }
            }
            double inside = nd > 0 ? (double) insideCount / nd : Double.NaN;
            double left = ng > 0 ? (double) hg / ng : Double.NaN;
            double right = ndr > 0 ? (double) hd / ndr : Double.NaN;
            double outside = Double.isNaN(left) || Double.isNaN(right) ? Double.NaN : Math.max(left, right);
            if (inside >= 0.7 && outside < 0.5) n++;
        }
        return n >= 2;
    }

    static boolean placedPattern(Screen screen, Card c) {
        return healthBar(bandAbove(screen, c)) || frameAbove(screen, c);
    }

    /** Unité unique (héros, engin) posée ? Oui si sa carte est grise ou si sa barre de vie est
     *  apparue au-dessus d'elle, dans un cadre. */
    static boolean deployed(Screen screen, Card c) {
        if (exhausted(screen, c)) return true;
        return !bandAbove(screen, c).empty() && placedPattern(screen, c);
    }

    /** Avant toute touche : compteur de chaque carte, sorts, héros. */
    static void analyze(Screen screen, List<Card> cards) {
        for (Card c : cards) {
            c.number = Digits.readCounter(screen, c);
            c.spell = identifySpell(screen, c);
            c.hero = c.number == null && c.spell == null && heroFrame(screen, c);
        }
    }

    /** Rectangles où le déploiement ne doit jamais toucher. */
    static List<double[]> forbiddenZones(Screen screen, List<Card> cards, int[] redBox, int[] nextBox) {
        int w = screen.w, h = screen.h;
        int m = (int) (0.015 * w);
        int barTop = (int) (h * Config.BAR[0]);
        if (!cards.isEmpty()) {
            barTop = Integer.MAX_VALUE;
            for (Card c : cards) barTop = Math.min(barTop, c.y0);
        }
        List<double[]> zones = new ArrayList<>();
        zones.add(new double[]{0, barTop - m, w, h});
        zones.add(new double[]{0, 0, w, (int) (0.05 * h)});
        for (double[] u : Config.FIXED_UI) zones.add(new double[]{u[0] * w, u[1] * h, u[2] * w, u[3] * h});
        if (nextBox == null) {
            Found t = Templates.locate(screen, "suivant");
            nextBox = t != null ? t.box : null;
        }
        List<int[]> boxes = new ArrayList<>();
        boxes.add(redBox);
        if (nextBox != null) boxes.add(nextBox);
        for (int[] b : boxes) zones.add(new double[]{b[0] - m, b[1] - m, b[0] + b[2] + m, b[1] + b[3] + m});
        return zones;
    }

    // ── boutons repérés à leur couleur ──

    private static int[] biggestButton(Img zone, int hueMin, int hueMax, boolean red, int satMin, int minVal,
                                        int kernel, double minArea, double rMin, double rMax, double filling) {
        Img hsv = zone.hsv();
        int w = zone.w, h = zone.h;
        byte[] m = new byte[w * h];
        for (int i = 0; i < w * h; i++) {
            int t = hsv.p[i * 3] & 0xff, s = hsv.p[i * 3 + 1] & 0xff, v = hsv.p[i * 3 + 2] & 0xff;
            boolean hue = red ? (t < 10 || t > 170) : (t >= hueMin && t <= hueMax);
            if (hue && s > satMin && v > minVal) m[i] = 1;
        }
        Mat a = new Mat(h, w, CvType.CV_8UC1), b = new Mat(), k = Mat.ones(kernel, kernel, CvType.CV_8UC1);
        byte[] closed = new byte[w * h];
        try {
            a.put(0, 0, m);
            Imgproc.morphologyEx(a, b, Imgproc.MORPH_CLOSE, k);
            b.get(0, 0, closed);
        } finally {
            a.release();
            b.release();
            k.release();
        }
        Digits.Components cc = Digits.components(closed, w, h, false);
        int choice = -1;
        for (int i = 1; i < cc.n; i++) {
            int bw = cc.lw(i), bh = cc.lh(i), ar = cc.area(i);
            double r = (double) bw / Math.max(1, bh);
            if (ar >= minArea && r >= rMin && r <= rMax && ar >= filling * bw * bh
                    && (choice < 0 || ar > cc.area(choice))) choice = i;
        }
        return choice < 0 ? null : new int[]{cc.x(choice), cc.y(choice), cc.lw(choice), cc.lh(choice)};
    }

    /** Le bouton rouge « Capituler » / « Terminer la bataille » : {x, y, l, h} ou null. */
    static int[] redButton(Screen screen) {
        int h = screen.h, w = screen.w;
        int ya = (int) (0.55 * h), xb = (int) (0.22 * w), yb = (int) (0.82 * h);
        Img z = screen.zone(0, ya, xb, yb);
        if (z.empty()) return null;
        int[] b = biggestButton(z, 0, 0, true, 130, 110, 7, 0.002 * w * h, 1.5, 5, 0);
        return b == null ? null : new int[]{b[0], b[1] + ya, b[2], b[3]};
    }

    /** Centre du plus gros bouton vert vif de la zone (fractions de l'écran), ou null. */
    static int[] greenButton(Screen screen, double[] zone) {
        int h = screen.h, w = screen.w;
        int xa = (int) (zone[0] * w), ya = (int) (zone[1] * h), xb = (int) (zone[2] * w), yb = (int) (zone[3] * h);
        Img z = screen.zone(xa, ya, xb, yb);
        if (z.empty()) return null;
        int[] b = biggestButton(z, 35, 75, false, 140, 150, 9, 0.004 * w * h, 1.3, 5.5, 0.5);
        return b == null ? null : new int[]{(int) (xa + b[0] + b[2] / 2.0), (int) (ya + b[1] + b[3] / 2.0)};
    }

    static int[] greenButton(Screen screen) { return greenButton(screen, new double[]{0.20, 0.30, 0.80, 0.94}); }
}
