package app.botcoc;

import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Base des ouvriers : la barre (héros puis camps), la base adverse vue comme un losange,
 *  la pose tout autour, les compétences, le 2e village. Même logique que bot_coc.py --nuit. */
final class BuilderBase {
    private BuilderBase() {}

    static final double ABILITY_AFTER_TROOPS = 5.0;
    static final double ABILITY_GAP = 2.0;
    static final double[] MARGINS = {1.5, 2.6, 3.7};
    /** Max drop rounds per stage: a card with several units (4x, 2x...) needs one round per unit. */
    static final int MAX_PASSES = 12;
    static final double NO_CARD = 152.0 / 1080;
    static final double CARD_WIDTH = 132.0 / 1080;
    static final double HERO_OFFSET = 170.0 / 1080;
    static final double R_ISO = 15.84 / 21.2;
    static final double[][] UI = {
            {0.00, 0.00, 0.18, 0.14},     // défenseur
            {0.39, 0.00, 0.61, 0.13},     // chrono
            {0.79, 0.00, 1.00, 0.14},     // attaquant
            {0.00, 0.58, 0.16, 0.79},     // bouton rouge
            {0.89, 0.46, 1.00, 0.67},     // bouton de vitesse
            {0.82, 0.64, 1.00, 0.80}};    // dégâts

    static void log(String m) { BotLog.log(m); }

    // ── la barre ──

    static final class BuilderCard {
        final int x0, x1, rank;
        final String state;          // dispo, posee, utilisee, grise, ? ; héros : dispo, pose, mort
        final boolean hero;
        final String gauge;         // héros posé : « pleine », « charge » ou null

        BuilderCard(int x0, int x1, String state, int rank, boolean hero, String gauge) {
            this.x0 = x0;
            this.x1 = x1;
            this.state = state;
            this.rank = rank;
            this.hero = hero;
            this.gauge = gauge;
        }

        int[] point(int h) { return new int[]{(x0 + x1) / 2, (int) (0.865 * h)}; }

        String describe() { return hero ? "hero" : "camp " + rank; }
    }

    /** Places des cartes apprises au début du combat : x du héros, x de chaque place de camp. */
    static final class Places {
        final int hero;
        final int[] camps;

        Places(int hero, int[] camps) {
            this.hero = hero;
            this.camps = camps;
        }
    }

    static final class Bar {
        final List<BuilderCard> cards;
        final int edges;
        final Places places;

        Bar(List<BuilderCard> cards, int edges, Places places) {
            this.cards = cards;
            this.edges = edges;
            this.places = places;
        }

        BuilderCard hero() {
            for (BuilderCard c : cards) if (c.hero) return c;
            return null;
        }

        List<BuilderCard> camps() {
            List<BuilderCard> r = new ArrayList<>();
            for (BuilderCard c : cards) if (!c.hero) r.add(c);
            return r;
        }

        /** Vraie barre de combat ? (le village ou l'écran de fin n'ont pas de cartes à ces places) */
        boolean valid() {
            int n = camps().size();
            return edges >= 2 && (n >= 2 || (hero() != null && n >= 1));
        }

        BuilderCard card(int rank) {
            for (BuilderCard c : cards) if (c.rank == rank) return c;
            return null;
        }
    }

    /** Le bas de l'écran (pleine taille) : tout ce que lit la barre, sans agrandir l'image entière. */
    static final class BottomBar {
        final Img img;
        final int y0, w, h;

        BottomBar(Screen e) {
            y0 = (int) (0.60 * e.h);
            img = e.zone(0, y0, e.w, e.h);
            w = e.w;
            h = e.h;
        }

        /** img[ya:yb, xa:xb] en coordonnées de l'écran. */
        Img z(double xa, double ya, double xb, double yb) {
            return img.crop((int) xa, (int) ya - y0, (int) xb, (int) yb - y0);
        }
    }

    private static boolean filling(int t, int s, int v) {
        return s > 120 && v > 110 && (t <= 30 || (t >= 35 && t <= 80) || t >= 170);
    }

    private static boolean magenta(Img z, int i) {
        int b = z.p[i * 3] & 0xff, g = z.p[i * 3 + 1] & 0xff, r = z.p[i * 3 + 2] & 0xff;
        return b > 170 && r > 130 && g < 0.75 * r && b - g > 70;
    }

    private static boolean cyan(Img z, int i) {
        int b = z.p[i * 3] & 0xff, g = z.p[i * 3 + 1] & 0xff, r = z.p[i * 3 + 2] & 0xff;
        return b > 170 && g > 140 && r < 120;
    }

    /** Green gauge pixels (the machine's ability gauge when it is full). */
    private static boolean green(Img z, int i) {
        int b = z.p[i * 3] & 0xff, g = z.p[i * 3 + 1] & 0xff, r = z.p[i * 3 + 2] & 0xff;
        return g > 150 && g - r > 50 && g - b > 50;
    }
    private static double greenPart(Img z) {
        if (z.empty()) return Double.NaN;
        int n = 0;
        for (int i = 0; i < z.w * z.h; i++) if (green(z, i)) n++;
        return (double) n / (z.w * z.h);
    }
    private static double magentaPart(Img z) {
        if (z.empty()) return Double.NaN;
        int n = 0;
        for (int i = 0; i < z.w * z.h; i++) if (magenta(z, i)) n++;
        return (double) n / (z.w * z.h);
    }

    /** Pour chaque colonne : {bord (début de carte probable), gauche (fond de carte à droite),
     *  profil}. Le bord gauche d'une carte est clair et précédé d'un petit vide sombre. */
    static double[][] cardEdges(BottomBar bottom) {
        int h = bottom.h, w = bottom.w;
        Img z = bottom.z(0, (int) (0.86 * h), w, (int) (0.97 * h));
        Img hsv = z.hsv();
        double[] profile = new double[w];
        for (int y = 0; y < z.h; y++) {
            for (int x = 0; x < z.w; x++) {
                int i = (y * z.w + x) * 3;
                int s = hsv.p[i + 1] & 0xff, v = hsv.p[i + 2] & 0xff;
                if ((s > 90 && v > 100) || (s < 45 && v > 95)) profile[x]++;
            }
        }
        for (int x = 0; x < w; x++) profile[x] = z.h > 0 ? profile[x] / z.h : Double.NaN;
        double wide = CARD_WIDTH * h;
        int mg = Math.max(4, (int) (0.17 * wide)), tr = Math.max(3, (int) (0.12 * wide));
        double[] cum = new double[w + 1];
        for (int x = 0; x < w; x++) cum[x + 1] = cum[x] + profile[x];
        double[] edge = new double[w], left = new double[w];
        for (int x = 0; x < w; x++) {
            left[x] = avg(cum, x + 2, x + mg, w);
            edge[x] = left[x] - avg(cum, x - tr, x - 2, w);
        }
        return new double[][]{edge, left, profile};
    }

    private static double avg(double[] cum, int a, int b, int w) {
        a = Math.max(0, Math.min(w, a));
        b = Math.max(0, Math.min(w, b));
        return b > a ? (cum[b] - cum[a]) / Math.max(1, b - a) : 0.0;
    }

    private static double gridScore(double[] edge, double p, int phi, double wide) {
        double s = 0;
        int n = (int) Math.ceil((edge.length - wide * 0.9 - phi) / p);
        for (int k = 0; k < n; k++) {
            int pos = (int) Math.rint(phi + k * p);
            if (pos < 0 || pos >= edge.length) continue;
            double v = Math.max(0, edge[pos]);
            if (v > 0.25) s += v;
        }
        return s;
    }

    /** Une carte de camp a un bandeau en haut (numéro + barre violette, ou gris si mort). */
    static boolean campHeader(BottomBar bottom, double x0, double wide) {
        int h = bottom.h;
        Img z = bottom.z((int) (x0 + 0.40 * wide), (int) (0.80 * h), (int) (x0 + 0.92 * wide), (int) (0.855 * h));
        if (z.empty()) return false;
        Img hsv = z.hsv();
        int lines = 0;
        for (int y = 0; y < z.h; y++) {
            int gray = 0, mag = 0;
            for (int x = 0; x < z.w; x++) {
                int i = y * z.w + x;
                int s = hsv.p[i * 3 + 1] & 0xff, v = hsv.p[i * 3 + 2] & 0xff;
                if (s < 30 && v > 90 && v < 210) gray++;
                if (magenta(z, i)) mag++;
            }
            if ((double) mag / z.w > 0.6) lines++;
            if ((double) gray / z.w > 0.6) lines++;
        }
        return lines >= Math.max(6, 0.012 * h);
    }

    private static double channelMedian(Img hsv, int k) {
        double[] v = new double[hsv.w * hsv.h];
        for (int i = 0; i < v.length; i++) v[i] = hsv.p[i * 3 + k] & 0xff;
        return Img.median(v);
    }

    /** État d'une carte de camp d'après le fond de sa marge gauche et les couleurs du dessin. */
    /** Card state in English, for log lines only (the internal values stay as they are). */
    static String stateInEnglish(String e) {
        switch (e) {
            case "ready": return "available";
            case "placed_done": case "placed": return "deployed";
            case "used_up": return "used";
            case "grayed": return "greyed out";
            case "dead": return "dead";
            default: return e;
        }
    }

    static String campState(BottomBar bottom, double x0, double wide) {
        // Read the thin band under the card header (number tag). It is purple/blue on a card that
        // hasn't been used, green once the troop is on the field, dark/yellow when it is spent.
        // The troop picture is NOT used: its colours (yellow hair, orange beard, grey cannon...)
        // made some cards look "unknown" and the bot never dropped them.
        int h = bottom.h;
        Img band = bottom.z(x0 + 0.10 * wide, 0.840 * h, x0 + 0.90 * wide, 0.850 * h);
        if (band.empty()) return "?";
        Img hsv = band.hsv();
        double t = channelMedian(hsv, 0), s = channelMedian(hsv, 1), v = channelMedian(hsv, 2);
        if (s >= 100 && v >= 200 && t >= 100 && t <= 155) return "ready";
        if (s >= 100 && v >= 120 && t >= 35 && t <= 80) return "placed_done";
        return "used_up";
    }

    /** État du héros (« pose », « mort », « dispo ») et sa jauge de compétence. */
    static String[] readHero(BottomBar bottom, double x0, double wide) {
        int h = bottom.h;
        int xa = (int) (x0 + 0.08 * wide), xb = (int) (x0 + 0.92 * wide);
        Img zone = bottom.z(xa, (int) (0.70 * h), xb, (int) (0.86 * h));
        Integer yBar = null;
        if (!zone.empty()) {
            Img hsv = zone.hsv();
            for (int y = 0; y < zone.h && yBar == null; y++) {
                int n = 0;
                for (int x = 0; x < zone.w; x++) {
                    int i = (y * zone.w + x) * 3;
                    if (filling(hsv.p[i] & 0xff, hsv.p[i + 1] & 0xff, hsv.p[i + 2] & 0xff)) n++;
                }
                if ((double) n / zone.w >= 0.25) yBar = (int) (0.70 * h) + y;
            }
        }
        Img body = bottom.z(xa, (int) (0.88 * h), xb, (int) (0.96 * h));
        boolean gray = false;
        if (!body.empty()) {
            Img hc = body.hsv();
            int n = 0;
            for (int i = 0; i < body.w * body.h; i++) if ((hc.p[i * 3 + 1] & 0xff) > 70) n++;
            gray = (double) n / (body.w * body.h) < 0.12;
        }
        String state = yBar != null && yBar < 0.815 * h ? "placed" : gray ? "dead" : "ready";
        String gauge = null;
        if (state.equals("placed")) {
            int ya = Math.max(0, (int) (yBar - 0.27 * wide)), yb = (int) (yBar - 0.06 * wide);
            Img bar3 = bottom.z((int) (x0 + 0.60 * wide), ya, (int) (x0 + 0.88 * wide), yb);
            Img whole = bottom.z(xa, ya, xb, yb);
            if (!bar3.empty() && (magentaPart(bar3) >= 0.35 || greenPart(bar3) >= 0.80)) {
                gauge = "full";
            } else if (!whole.empty()) {
                for (int i = 0; i < whole.w * whole.h && gauge == null; i++) {
                    if (magenta(whole, i) || cyan(whole, i)) gauge = "charging";
                }
            }
        }
        return new String[]{state, gauge};
    }

    /** Places des cartes, apprises sur la barre du début du combat : la rangée régulière des
     *  camps, prolongée jusqu'à 10 places pour les renforts de l'étape 2, et le héros à gauche. */
    static Places places(BottomBar bottom, double[] edge, double[] left) {
        int h = bottom.h, w = bottom.w;
        double wide = CARD_WIDTH * h;
        double bestS = 0.0, p = -1;
        int phiM = 0;
        int n = (int) Math.ceil((1.03 - 0.97) / 0.004);
        for (int i = 0; i < n; i++) {
            double pp = (0.97 + i * 0.004) * NO_CARD * h;
            for (int phi = 0; phi < (int) pp; phi++) {
                double sc = gridScore(edge, pp, phi, wide);
                if (sc > bestS) {
                    bestS = sc;
                    p = pp;
                    phiM = phi;
                }
            }
        }
        if (p < 0) return null;
        List<Integer> seenOnes = new ArrayList<>();
        int margin = Math.max(3, (int) (0.06 * p));
        int nb = (int) Math.ceil((w - wide * 0.9 - phiM) / p);
        for (int q = 0; q < nb; q++) {
            double xf = phiM + q * p;
            int a = Math.max(0, (int) Math.rint(xf) - margin), z = Math.min(w - 1, (int) Math.rint(xf) + margin);
            int x = a;
            for (int t = a; t <= z; t++) if (edge[t] > edge[x]) x = t;
            if (edge[x] > 0.25 && left[x] > 0.55 && campHeader(bottom, x, wide)) seenOnes.add(x);
        }
        if (seenOnes.isEmpty()) return null;
        int v0 = seenOnes.get(0), vn = seenOnes.get(seenOnes.size() - 1);
        if (seenOnes.size() >= 2) p = (vn - v0) / Math.rint((vn - v0) / p);
        List<Integer> pl = new ArrayList<>();
        for (int k = 0; k < 10; k++) if (v0 + k * p + 0.9 * wide <= w) pl.add(v0 + (int) Math.rint(k * p));
        for (int x : seenOnes) {
            int k = (int) Math.rint((x - v0) / p);
            if (k < pl.size()) pl.set(k, x);
        }
        int[] camps = new int[pl.size()];
        for (int i = 0; i < camps.length; i++) camps[i] = pl.get(i);
        return new Places((int) Math.rint(v0 - HERO_OFFSET * h), camps);
    }

    private static double average(double[] t, int a, int b) {
        a = Math.max(0, a);
        b = Math.min(t.length, b);
        if (b <= a) return Double.NaN;
        double s = 0;
        for (int i = a; i < b; i++) s += t[i];
        return s / (b - a);
    }

    /** Cartes de la barre et leur état ; chaque carte garde sa place (son numéro) tout le combat. */
    static Bar readBar(Screen screen, Places places) {
        BottomBar bottom = new BottomBar(screen);
        int h = bottom.h, w = bottom.w;
        double[][] bg = cardEdges(bottom);
        double[] edge = bg[0], left = bg[1], profile = bg[2];
        double wide = CARD_WIDTH * h;
        if (places == null) {
            places = places(bottom, edge, left);
            if (places == null) return new Bar(new ArrayList<>(), 0, null);
        }
        List<BuilderCard> camps = new ArrayList<>();
        int edges = 0;
        for (int k = 1; k <= places.camps.length; k++) {
            int x = places.camps[k - 1];
            int a = x + (int) (0.05 * wide), z = Math.min(w, x + (int) (0.95 * wide));
            double maxEdge = -Double.MAX_VALUE;
            for (int t = Math.max(0, x - 4); t < Math.min(w, x + 5); t++) maxEdge = Math.max(maxEdge, edge[t]);
            double pm = average(profile, a, z);
            if (z <= a || !(pm >= 0.12) || maxEdge < 0.25) continue;
            String state = campState(bottom, x, wide);
            if (state.equals("?")) continue;
            camps.add(new BuilderCard(x, (int) (x + wide), state, k, false, null));
            edges++;
        }
        List<BuilderCard> cards = new ArrayList<>();
        int xh = places.hero;
        if (xh >= 0 && average(profile, xh + (int) (0.05 * wide), xh + (int) (0.95 * wide)) > 0.35) {
            String[] eh = readHero(bottom, xh, wide);
            cards.add(new BuilderCard(xh, (int) (xh + wide), eh[0], 0, true, eh[1]));
        }
        cards.addAll(camps);
        return new Bar(cards, edges, places);
    }

    static Bar readBar(Screen screen) { return readBar(screen, null); }

    // ── où poser ──

    static List<double[]> zones(Screen screen, Bar bar) {
        int w = screen.w, h = screen.h;
        List<double[]> z = new ArrayList<>();
        for (double[] u : UI) z.add(new double[]{u[0] * w, u[1] * h, u[2] * w, u[3] * h});
        z.add(new double[]{0, 0.79 * h, w, h});
        if (bar != null && bar.hero() != null) {
            BuilderCard hz = bar.hero();
            z.add(new double[]{hz.x0 - 15, 0.72 * h, hz.x1 + 15, h});
        }
        int[] r = Cards.redButton(screen);
        if (r != null) z.add(new double[]{r[0] - 20, r[1] - 20, r[0] + r[2] + 20, r[1] + r[3] + 20});
        return z;
    }

    /** Le losange de la base adverse (en pixels : U = y + R·x, V = y − R·x) et ce qu'il faut pour
     *  poser autour. */
    static final class Base {
        double U0, U1, V0, V1, b;
        int k, sw, sh;
        float[] dens;
        boolean[] visible;
        final Map<String, Double> allowed = new LinkedHashMap<>();

        double get(String c) {
            switch (c) {
                case "U0": return U0;
                case "U1": return U1;
                case "V0": return V0;
                default: return V1;
            }
        }

        void set(String c, double v) {
            switch (c) {
                case "U0": U0 = v; break;
                case "U1": U1 = v; break;
                case "V0": V0 = v; break;
                default: V1 = v;
            }
        }

        float dens(int x, int y) { return dens[y * sw + x]; }
    }

    /** Netteté (gradient de couleur) de l'image réduite k fois. */
    private static float[] texture(Img img, int k, int[] dims) {
        int sw = img.w / k, sh = img.h / k;
        dims[0] = sw;
        dims[1] = sh;
        Mat m = img.mat(), s = new Mat(), lab8 = new Mat(), lab = new Mat(), blur = new Mat(), gx = new Mat(), gy = new Mat();
        try {
            Imgproc.resize(m, s, new Size(sw, sh), 0, 0, Imgproc.INTER_AREA);
            Imgproc.cvtColor(s, lab8, Imgproc.COLOR_BGR2Lab);
            lab8.convertTo(lab, CvType.CV_32F);
            Imgproc.GaussianBlur(lab, blur, new Size(0, 0), 1.0);
            Imgproc.Sobel(blur, gx, CvType.CV_32F, 1, 0, 3);
            Imgproc.Sobel(blur, gy, CvType.CV_32F, 0, 1, 3);
            float[] ax = new float[sw * sh * 3], ay = new float[sw * sh * 3];
            gx.get(0, 0, ax);
            gy.get(0, 0, ay);
            float[] r = new float[sw * sh];
            for (int i = 0; i < r.length; i++) {
                double t = 0;
                for (int c = 0; c < 3; c++) {
                    double a = ax[i * 3 + c] / 8.0, b = ay[i * 3 + c] / 8.0;
                    t += a * a + b * b;
                }
                r[i] = (float) Math.sqrt(t);
            }
            return r;
        } finally {
            m.release();
            s.release();
            lab8.release();
            lab.release();
            blur.release();
            gx.release();
            gy.release();
        }
    }

    /** Demi-hauteur b d'une case, mesurée sur le damier du sol nu (période verticale 2b). */
    static Double cellSize(Img img, boolean[] smooth, int lw, int lh) {
        int w2 = img.w / 2, h2 = img.h / 2, h = img.h;
        Mat m = img.mat(), s = new Mat(), g8 = new Mat(), g = new Mat(), blur = new Mat();
        float[] gf = new float[w2 * h2];
        try {
            Imgproc.resize(m, s, new Size(w2, h2), 0, 0, Imgproc.INTER_AREA);
            Imgproc.cvtColor(s, g8, Imgproc.COLOR_BGR2GRAY);
            g8.convertTo(g, CvType.CV_32F);
            Imgproc.GaussianBlur(g, blur, new Size(0, 0), 6);
            Core.subtract(g, blur, g);
            g.get(0, 0, gf);
        } finally {
            m.release();
            s.release();
            g8.release();
            g.release();
            blur.release();
        }
        boolean[] mm = new boolean[w2 * h2];
        int total = 0;
        for (int y = 0; y < h2; y++) {
            int sy = Math.min(lh - 1, (int) Math.floor(y * (double) lh / h2));
            for (int x = 0; x < w2; x++) {
                int sx = Math.min(lw - 1, (int) Math.floor(x * (double) lw / w2));
                if (smooth[sy * lw + sx]) {
                    mm[y * w2 + x] = true;
                    total++;
                }
            }
        }
        if (total < 3000) return null;
        double c0 = 0;
        for (int i = 0; i < gf.length; i++) {
            if (!mm[i]) gf[i] = 0;
            else c0 += (double) gf[i] * gf[i];
        }
        c0 = c0 / total;
        if (c0 == 0) c0 = 1.0;
        double[] corr = new double[43];
        for (int d = 7; d < 50; d++) {
            double s2 = 0;
            int n = 0;
            for (int i = 0; i < (h2 - d) * w2; i++) {
                if (mm[i] && mm[i + d * w2]) {
                    s2 += (double) gf[i] * gf[i + d * w2];
                    n++;
                }
            }
            corr[d - 7] = n > 1500 ? s2 / n / c0 : 0.0;
        }
        for (int i = 1; i < corr.length - 1; i++) {
            if (corr[i] > corr[i - 1] && corr[i] >= corr[i + 1] && corr[i] > 0.04) {
                double period = 2 * (i + 7);
                if (0.006 * h <= period / 2 && period / 2 <= 0.045 * h) return period / 2;
            }
        }
        return null;
    }

    /** Le losange de la base adverse, ou null si aucun bâtiment n'est visible au centre. */
    static Base diamond(Screen screen, List<double[]> zones) {
        int k = 3;
        double threshold = 8.0, tau = 0.12;
        Img img = screen.img();
        int h = screen.h;
        int[] dims = new int[2];
        float[] gm = texture(img, k, dims);
        int sw = dims[0], sh = dims[1], n = sw * sh;
        boolean[] busy = new boolean[n], visible = new boolean[n];
        Arrays.fill(visible, true);
        for (int i = 0; i < n; i++) busy[i] = gm[i] > threshold;
        for (double[] z : zones) {
            int y0 = Math.max(0, (int) (z[1] / k)), y1 = Math.min(sh, Math.max(0, (int) (z[3] / k) + 1));
            int x0 = Math.max(0, (int) (z[0] / k)), x1 = Math.min(sw, Math.max(0, (int) (z[2] / k) + 1));
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) visible[y * sw + x] = false;
        }
        float[] dens = new float[n];
        Mat mo = new Mat(sh, sw, CvType.CV_32F), md = new Mat();
        try {
            float[] o = new float[n];
            for (int i = 0; i < n; i++) o[i] = busy[i] ? 1f : 0f;
            mo.put(0, 0, o);
            Imgproc.blur(mo, md, new Size(7, 7));
            md.get(0, 0, dens);
        } finally {
            mo.release();
            md.release();
        }
        boolean[] smooth = new boolean[n];
        for (int i = 0; i < n; i++) smooth[i] = dens[i] < 0.08 && visible[i];
        Double b = cellSize(img, smooth, sw, sh);
        double bb = b != null ? b : 15.84 * h / 1080;
        float[] U = new float[n], V = new float[n];
        List<Float> us = new ArrayList<>(), vs = new ArrayList<>();
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                int i = y * sw + x;
                U[i] = (float) (y * k + R_ISO * x * k);
                V[i] = (float) (y * k - R_ISO * x * k);
                if (visible[i] && busy[i] && Math.abs(x - sw / 2.0) < 0.25 * sw && y > 0.12 * sh && y < 0.75 * sh) {
                    us.add(U[i]);
                    vs.add(V[i]);
                }
            }
        }
        if (us.size() < 50) return null;
        double uc = Img.median(us), vc = Img.median(vs);
        double d = 2 * bb;
        Base base = new Base();
        base.U0 = uc - 2 * d;
        base.U1 = uc + 2 * d;
        base.V0 = vc - 2 * d;
        base.V1 = vc + 2 * d;
        base.b = bb;
        base.k = k;
        base.sw = sw;
        base.sh = sh;
        base.dens = dens;
        base.visible = visible;
        List<String> actives = new ArrayList<>(List.of("U0", "U1", "V0", "V1"));
        for (int turn = 0; turn < 80 && !actives.isEmpty(); turn++) {
            for (String side : new ArrayList<>(actives)) {
                Double p1 = band(base, U, V, busy, side, 0, d);
                if (p1 == null) {
                    actives.remove(side);
                    continue;
                }
                Double p2 = band(base, U, V, busy, side, 1, d);
                if (p1 < tau && (p2 == null || p2 < tau)) {
                    actives.remove(side);
                    continue;
                }
                base.set(side, base.get(side) + (side.endsWith("0") ? -d : d));
            }
        }
        mapEdges(img, base, U, V);
        return base;
    }

    /** Part de pixels occupés dans la bande d'une case derrière ce côté (+ decal cases). */
    private static Double band(Base L, float[] U, float[] V, boolean[] busy, String side, int shift, double d) {
        int total = 0, occ = 0;
        boolean onU = side.charAt(0) == 'U';
        double a = side.equals("U0") ? L.U0 - (shift + 1) * d : side.equals("U1") ? L.U1 + shift * d
                : side.equals("V0") ? L.V0 - (shift + 1) * d : L.V1 + shift * d;
        for (int i = 0; i < U.length; i++) {
            if (!L.visible[i]) continue;
            boolean m = onU ? U[i] >= a && U[i] < a + d && V[i] >= L.V0 && V[i] <= L.V1
                    : V[i] >= a && V[i] < a + d && U[i] >= L.U0 && U[i] <= L.U1;
            if (m) {
                total++;
                if (busy[i]) occ++;
            }
        }
        return total > 30 ? (double) occ / total : null;
    }

    /** Jusqu'où l'on peut poser derrière chaque côté (en cases) : jusqu'au bord de la carte, là
     *  où le sol change franchement de couleur ou se couvre de décor sur deux bandes de suite. */
    private static void mapEdges(Img img, Base base, float[] U, float[] V) {
        int k = base.k, sw = base.sw, sh = base.sh;
        float[] lab = new float[sw * sh * 3];
        Mat m = img.mat(), s = new Mat(), l8 = new Mat(), lf = new Mat(), blur = new Mat();
        try {
            Imgproc.resize(m, s, new Size(sw, sh), 0, 0, Imgproc.INTER_AREA);
            Imgproc.cvtColor(s, l8, Imgproc.COLOR_BGR2Lab);
            l8.convertTo(lf, CvType.CV_32F);
            Imgproc.GaussianBlur(lf, blur, new Size(0, 0), 1.5);
            blur.get(0, 0, lab);
        } finally {
            m.release();
            s.release();
            l8.release();
            lf.release();
            blur.release();
        }
        double b = base.b;
        Map<String, List<double[]>> profiles = new LinkedHashMap<>();
        for (String side : new String[]{"U0", "U1", "V0", "V1"}) {
            List<double[]> items = new ArrayList<>();
            for (int st = 0; st < 24; st++) {
                double a = side.equals("U0") ? base.U0 - (st + 1) * b : side.equals("U1") ? base.U1 + st * b
                        : side.equals("V0") ? base.V0 - (st + 1) * b : base.V1 + st * b;
                boolean onU = side.charAt(0) == 'U';
                double l0 = 0, l1 = 0, l2 = 0, dsum = 0;
                int n = 0;
                for (int i = 0; i < U.length; i++) {
                    if (!base.visible[i]) continue;
                    boolean inside = onU ? U[i] >= a && U[i] < a + b && V[i] >= base.V0 && V[i] <= base.V1
                            : V[i] >= a && V[i] < a + b && U[i] >= base.U0 && U[i] <= base.U1;
                    if (inside) {
                        l0 += lab[i * 3];
                        l1 += lab[i * 3 + 1];
                        l2 += lab[i * 3 + 2];
                        dsum += base.dens[i];
                        n++;
                    }
                }
                items.add(n >= 15 ? new double[]{l0 / n, l1 / n, l2 / n, dsum / n} : null);
            }
            profiles.put(side, items);
        }
        List<double[]> refs = new ArrayList<>();
        for (List<double[]> items : profiles.values()) {
            for (int i = 1; i < 4; i++) {
                double[] p = items.get(i);
                if (p != null && p[3] < 0.15) refs.add(p);
            }
        }
        for (Map.Entry<String, List<double[]>> e : profiles.entrySet()) {
            base.allowed.put(e.getKey(), 99.0);
            if (refs.isEmpty()) continue;
            double[] ref = new double[3];
            for (int c = 0; c < 3; c++) {
                double[] col = new double[refs.size()];
                for (int i = 0; i < col.length; i++) col[i] = refs.get(i)[c];
                ref[c] = Img.median(col);
            }
            List<double[]> items = e.getValue();
            boolean[] outOf = new boolean[items.size()];
            for (int i = 0; i < outOf.length; i++) {
                double[] p = items.get(i);
                if (p == null) continue;
                double dist = Math.sqrt(Math.pow(p[0] - ref[0], 2) + Math.pow(p[1] - ref[1], 2) + Math.pow(p[2] - ref[2], 2));
                outOf[i] = dist > 22 || p[3] > 0.30;
            }
            for (int st = 0; st < outOf.length - 1; st++) {
                if (outOf[st] && outOf[st + 1]) {
                    base.allowed.put(e.getKey(), 0.5 * st - 0.5);
                    break;
                }
            }
        }
    }

    private static double[] toXY(double u, double v) { return new double[]{(u - v) / (2 * R_ISO), (u + v) / 2}; }

    /** Points où poser, tout autour de la base, à `marge` cases de son losange (coin gauche → haut
     *  → droit → bas), visibles, hors des affichages et, si solNu, sur du sol sans décor. */
    static List<int[]> ring(Base base, double margin, List<double[]> zones, int w, int h, boolean bareGround) {
        Map<String, Double> m = new LinkedHashMap<>(), d = new LinkedHashMap<>();
        for (String c : new String[]{"U0", "U1", "V0", "V1"}) {
            m.put(c, Math.min(margin, base.allowed.getOrDefault(c, 99.0)));
            d.put(c, 2 * base.b * Math.max(0.0, m.get(c)));
        }
        double U0 = base.U0 - d.get("U0"), U1 = base.U1 + d.get("U1"), V0 = base.V0 - d.get("V0"), V1 = base.V1 + d.get("V1");
        double[][] corners = {{U0, V1}, {U0, V0}, {U1, V0}, {U1, V1}, {U0, V1}};
        String[] sides = {"U0", "V0", "U1", "V1"};
        double step = 1.6 * base.b;
        int k = base.k;
        int r = Math.max(1, (int) (0.8 * base.b / k));
        List<int[]> points = new ArrayList<>();
        for (int q = 0; q < 4; q++) {
            if (m.get(sides[q]) < 0.9) continue;
            double[] a = toXY(corners[q][0], corners[q][1]), b2 = toXY(corners[q + 1][0], corners[q + 1][1]);
            int n = Math.max(1, (int) (Math.hypot(b2[0] - a[0], b2[1] - a[1]) / step));
            for (int t = 0; t < n; t++) {
                double x = a[0] + (b2[0] - a[0]) * t / n, y = a[1] + (b2[1] - a[1]) * t / n;
                if (!(0.01 * w < x && x < 0.99 * w && 0.02 * h < y && y < h)) continue;
                boolean forbidden = false;
                for (double[] z : zones) if (z[0] <= x && x <= z[2] && z[1] <= y && y <= z[3]) forbidden = true;
                if (forbidden) continue;
                if (bareGround) {
                    int cx = (int) (x / k), cy = (int) (y / k);
                    float mx = 0;
                    for (int yy = Math.max(0, cy - r); yy < Math.min(base.sh, cy + r + 1); yy++) {
                        for (int xx = Math.max(0, cx - r); xx < Math.min(base.sw, cx + r + 1); xx++) mx = Math.max(mx, base.dens(xx, yy));
                    }
                    if (mx > 0.25) continue;
                }
                points.add(new int[]{Img.roundShape(x), Img.roundShape(y)});
            }
        }
        return points;
    }

    // ── le combat ──

    static final class BuilderBattle {
        final Phone phone;
        final boolean debug;
        final int sequence;
        final double duration;
        final int w, h;
        Places places;
        int stage = 0;
        double begin = 0;
        boolean abandon = false;
        final Map<Integer, Double> deployedSet = new LinkedHashMap<>();
        final List<double[]> abilities = new ArrayList<>();      // {heure, rang}
        final Set<Integer> doneOnes = new HashSet<>(), givenUp = new HashSet<>(), launched = new HashSet<>();
        double lastAbility = 0, heroTapped = 0, factor = 1.0;
        final Battle.SpeedInfo speed;

        BuilderBattle(Phone phone, boolean debug, int sequence, double duration) {
            this.phone = phone;
            this.debug = debug;
            this.sequence = sequence;
            this.duration = duration;
            int[] t = phone.dimension();
            w = t[0];
            h = t[1];
            speed = new Battle.SpeedInfo(phone);
        }

        Object[] read(Screen screen) {
            if (screen == null) screen = phone.capture();
            Bar bar = readBar(screen, places);
            if (bar.valid() && places == null) places = bar.places;
            return new Object[]{screen, bar};
        }

        void newStage(Screen screen, Bar bar) {
            if (places == null && bar.valid()) places = bar.places;
            stage++;
            deployedSet.clear();
            doneOnes.clear();
            givenUp.clear();
            abilities.clear();
            List<BuilderCard> toPlace = ready(bar);
            log("  stage " + stage + " : " + (toPlace.isEmpty() ? "nothing to deploy" : describe(toPlace)));
            if (toPlace.isEmpty()) return;
            if (!Battle.zoomOutCamera(phone)) log("  I can't zoom out by myself: zoom all the way out by hand (the game keeps the zoom)");
            Places previous = places;
            if (stage == 1) places = null;
            Object[] r = read(phone.capture());
            screen = (Screen) r[0];
            bar = (Bar) r[1];
            if (!bar.valid() && previous != null) {
                places = previous;
                bar = readBar(screen, previous);
            }
            if (!bar.valid()) throw new BattleOver();
            Object[] v = stage >= 2 ? Battle.readSpeed(screen) : null;
            factor = v != null && "4x".equals(v[0]) ? 4.0 : 1.0;
            if (factor > 1) log("  battle already at ×4: abilities fired 4 times closer together (same pace in game)");
            toPlace = ready(bar);
            List<double[]> zones = zones(screen, bar);
            Base base = diamond(screen, zones);
            if (base == null) {
                log("  enemy base not found: deploying around the screen centre");
                double cu = 0.42 * h + R_ISO * 0.5 * w, cv = 0.42 * h - R_ISO * 0.5 * w;
                base = new Base();
                base.U0 = cu - 150;
                base.U1 = cu + 150;
                base.V0 = cv - 150;
                base.V1 = cv + 150;
                base.b = 15.84 * h / 1080;
                base.k = 3;
                base.sw = w / 3;
                base.sh = h / 3;
                base.dens = new float[base.sw * base.sh];
            }
            putDown(screen, base, zones, toPlace);
        }

        private static List<BuilderCard> ready(Bar bar) {
            List<BuilderCard> r = new ArrayList<>();
            for (BuilderCard c : bar.cards) if (c.state.equals("ready")) r.add(c);
            return r;
        }

        private static String describe(List<BuilderCard> cs) {
            List<String> l = new ArrayList<>();
            for (BuilderCard c : cs) l.add(c.describe());
            return String.join(", ", l);
        }

        /** Pose les cartes tout autour de la base, espacées ; vérifie ; repose plus loin ce qui a
         *  été refusé (3 essais), en évitant les endroits déjà refusés. */
        void putDown(Screen screen, Base base, List<double[]> zones, List<BuilderCard> toPlace) {
            List<int[]> refusedOnes = new ArrayList<>(), drawing = null;
            boolean finished = false;
            for (int pass = 0; pass < MAX_PASSES; pass++) {
                double margin = MARGINS[Math.min(pass, MARGINS.length - 1)];
                List<int[]> ring = ring(base, margin, zones, w, h, true);
                if (ring.isEmpty()) ring = ring(base, margin, zones, w, h, false);
                if (ring.isEmpty()) {
                    log("  no visible deploy point around the base");
                    finished = true;
                    break;
                }
                List<int[]> far = new ArrayList<>();
                for (int[] p : ring) {
                    boolean ok = true;
                    for (int[] r : refusedOnes) if (Math.hypot(p[0] - r[0], p[1] - r[1]) <= 1.5 * base.b) ok = false;
                    if (ok) far.add(p);
                }
                List<int[]> points = far.isEmpty() ? ring : far;
                if (drawing == null) drawing = points;
                int n = toPlace.size();
                if (begin == 0) begin = Phone.now();
                log("  deploying (" + (pass == 0 ? "all around the base" : String.format(java.util.Locale.US, "%.1f tiles further out", margin))
                        + ") : " + describe(toPlace));
                Map<Integer, Double> hours = new LinkedHashMap<>();
                Map<Integer, int[]> orPlaced = new LinkedHashMap<>();
                for (int q = 0; q < n; q++) {
                    BuilderCard c = toPlace.get(q);
                    int[] p = points.get(Math.floorMod((int) (((q + 0.5) / n + 0.37 * pass) * points.size()), points.size()));
                    phone.slowTouch(50, c.point(h), p);
                    hours.put(c.rank, Phone.now());
                    orPlaced.put(c.rank, p);
                }
                phone.nap(0.7);
                Bar bar = (Bar) read(null)[1];
                if (!bar.valid()) throw new BattleOver();
                List<BuilderCard> remaining = new ArrayList<>();
                for (BuilderCard c : toPlace) {
                    BuilderCard d = bar.card(c.rank);
                    if (d != null && d.state.equals("ready")) {
                        remaining.add(d);
                        refusedOnes.add(orPlaced.get(c.rank));
                    } else if (!c.hero && !launched.contains(c.rank) && (d == null || !d.state.equals("used_up"))) {
                        deployedSet.putIfAbsent(c.rank, hours.get(c.rank));
                    }
                }
                if (remaining.isEmpty()) {
                    log("  checked: everything is deployed");
                    finished = true;
                    break;
                }
                toPlace = remaining;
            }
            if (!finished) {
                log("  can't place: " + describe(toPlace));
                for (BuilderCard c : toPlace) givenUp.add(c.rank);
            }
            schedule();
            if (debug && drawing != null) Battle.saveImage(annotate(screen, readBar(screen, places), zones, base, drawing), "builder_" + sequence + "_stage" + stage);
        }

        /** Compétence de chaque camp posé : 5 s après sa pose, 2 s au moins après la précédente
         *  (temps du jeu : divisés par 4 si le combat tourne en ×4). */
        void schedule() {
            if (!Config.BUILDER_ABILITIES_TROOPS) return;      // no troop abilities in the Builder Base
            double last = 0;
            for (double[] c : abilities) last = Math.max(last, c[0]);
            List<Map.Entry<Integer, Double>> l = new ArrayList<>(deployedSet.entrySet());
            l.sort((a, b) -> a.getValue().equals(b.getValue()) ? Integer.compare(a.getKey(), b.getKey()) : Double.compare(a.getValue(), b.getValue()));
            for (Map.Entry<Integer, Double> e : l) {
                int rank = e.getKey();
                if (doneOnes.contains(rank)) continue;
                double t = Math.max(e.getValue() + ABILITY_AFTER_TROOPS / factor, last + ABILITY_GAP / factor);
                abilities.add(new double[]{t, rank});
                doneOnes.add(rank);
                last = t;
            }
            abilities.sort((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        }

        /** Lance les compétences prévues d'ici `avance` s, seulement sur une carte vue verte. */
        void abilitiesDue(Bar bar, double advance) {
            while (!abilities.isEmpty()) {
                double plannedT = abilities.get(0)[0];
                int rank = (int) abilities.get(0)[1];
                double t = Math.max(plannedT, lastAbility + ABILITY_GAP / factor);
                if (t > Phone.now() + advance) break;
                BuilderCard c = bar.card(rank);
                if (c == null && Phone.now() - plannedT < 3.0) break;
                double waiting = t - Phone.now();
                if (waiting > 0) phone.nap(waiting);
                abilities.remove(0);
                if (c == null || !c.state.equals("placed_done")) continue;
                phone.touch(c.point(h));
                lastAbility = Phone.now();
                launched.add(rank);
                log("  → ability of camp " + rank);
            }
        }

        /** Compétences à l'heure et surveillance de la barre, jusqu'à ce qu'elle disparaisse (fin
         *  du combat ou étape suivante). */
        void monitor() {
            int absent = 0, newOne = 0;
            double end = Phone.now() + 420, turn = 0;
            while (Phone.now() < end) {
                phone.nap(Math.max(0.0, turn + 0.25 - Phone.now()));
                turn = Phone.now();
                if (duration > 0 && begin > 0 && !abandon && Phone.now() - begin >= duration) {
                    abandon = true;
                    abilities.clear();
                    Battle.giveUp(phone, null, "time limit reached");
                    return;
                }
                Bar bar = (Bar) read(null)[1];
                if (!bar.valid()) {
                    absent++;
                    if (absent >= 2) return;
                    continue;
                }
                absent = 0;
                boolean toPlace = false;
                for (BuilderCard c : bar.cards) if (c.state.equals("ready") && !givenUp.contains(c.rank)) toPlace = true;
                newOne = toPlace ? newOne + 1 : 0;
                if (newOne >= 2) {
                    newOne = 0;
                    phone.nap(1.0);
                    Object[] r = read(phone.capture());
                    if (((Bar) r[1]).valid()) newStage((Screen) r[0], (Bar) r[1]);
                    continue;
                }
                BuilderCard hz = bar.hero();
                if (hz != null && hz.state.equals("placed") && "full".equals(hz.gauge) && Phone.now() - heroTapped > 2) {
                    phone.touch(hz.point(h));
                    heroTapped = Phone.now();
                    log("  → hero ability (gauge full)");
                }
                abilitiesDue(bar, 0.3);
                if (abilities.isEmpty() && !abandon) speed.watch(begin);
            }
            throw new Stuck("battle longer than 7 minutes?");
        }
    }

    static Img annotate(Screen screen, Bar bar, List<double[]> zones, Base base, List<int[]> ring) {
        Mat img = screen.img().mat();
        try {
            int ep = Math.max(2, screen.w / 800);
            for (double[] z : zones) Imgproc.rectangle(img, new Point((int) z[0], (int) z[1]), new Point((int) z[2], (int) z[3]), new Scalar(0, 0, 255), ep);
            if (base != null) {
                double[][] corners = {{base.U0, base.V1}, {base.U0, base.V0}, {base.U1, base.V0}, {base.U1, base.V1}};
                for (int i = 0; i < 4; i++) {
                    double[] a = toXY(corners[i][0], corners[i][1]), b = toXY(corners[(i + 1) % 4][0], corners[(i + 1) % 4][1]);
                    Imgproc.line(img, new Point(a[0], a[1]), new Point(b[0], b[1]), new Scalar(0, 220, 255), ep);
                }
            }
            for (int[] p : ring) Imgproc.circle(img, new Point(p[0], p[1]), 9, new Scalar(0, 230, 0), -1);
            if (bar != null) for (BuilderCard c : bar.cards) {
                Scalar col = c.state.equals("ready") ? new Scalar(255, 140, 0) : c.state.startsWith("placed") ? new Scalar(0, 200, 0) : new Scalar(160, 160, 160);
                Imgproc.rectangle(img, new Point(c.x0, (int) (0.82 * screen.h)), new Point(c.x1, (int) (0.98 * screen.h)), col, ep);
            }
            return Img.de(img);
        } finally {
            img.release();
        }
    }

    // ── le cycle ──

    /** Du village jusqu'au combat : « Combat » (haches), puis « Trouver ! », jusqu'à la barre. */
    static Object[] waitForBattle(Phone phone, double delay) {
        double end = Phone.now() + delay;
        Map<String, Double> last = new LinkedHashMap<>();
        Screen screen = null;
        List<String> names = new ArrayList<>(Templates.popups());
        names.addAll(List.of("builder/find", "builder/find_match", "find_match", "builder/attack", "builder/battle"));
        Map<String, int[]> seenOnes = new LinkedHashMap<>();
        double nothingSince = Phone.now();
        while (Phone.now() < end) {
            screen = phone.capture();
            Bar bar = readBar(screen);
            if (bar.valid()) return new Object[]{screen, bar};
            Map<String, int[]> newOnes = new LinkedHashMap<>();
            for (String name : names) {
                Found t = Templates.locate(screen, name);
                if (t == null) continue;
                newOnes.put(name, new int[]{t.x, t.y});
                if (Templates.isSamePlace(seenOnes, name, t, 12) && Phone.now() - last.getOrDefault(name, 0.0) > 2.5) {
                    log("  → " + name.replace("builder/", ""));
                    phone.touch(t.point());
                    last.put(name, Phone.now());
                    if (name.contains("find")) last.put("builder/battle", Phone.now() + 10);
                }
                break;
            }
            seenOnes = newOnes;
            if (!newOnes.isEmpty()) {
                nothingSince = Phone.now() + 30;      // la recherche d'adversaire n'affiche aucun bouton connu
            } else if (Phone.now() - nothingSince >= SelfRepair.after) {
                SelfRepair.fix(phone, List.of("builder/battle", "builder/find"), true);
                nothingSince = Phone.now() + 20;
            }
            phone.nap(0.3);
        }
        throw new Stuck("the battle didn't start", screen);
    }

    /** Après le combat : « Rentrer ». "combat" si la barre revient (2e village). */
    static String waitForEnd(Phone phone, double delay) {
        double end = Phone.now() + delay, begin = Phone.now();
        Screen screen = null;
        while (Phone.now() < end) {
            screen = phone.capture();
            if (readBar(screen).valid()) return "battle";
            if (Templates.locate(screen, "builder/battle") != null) return "village";
            for (String name : new String[]{"builder/return_home", "return_home"}) {
                Found t = Templates.locate(screen, name);
                if (t != null) {
                    phone.touch(t.point());
                    log("  → go home");
                    return "returned";
                }
            }
            for (String name : Templates.popups()) {
                Found p = Templates.locate(screen, name);
                if (p != null) {
                    phone.touch(p.point());
                    break;
                }
            }
            if (Phone.now() - begin > 8) {
                int[] p = Cards.greenButton(screen, new double[]{0.25, 0.70, 0.75, 0.98});
                if (p != null) {
                    phone.touch(p);
                    log("  → go home (green bottom button)");
                    return "returned";
                }
            }
            phone.nap(0.4);
        }
        throw new Stuck("no end screen after " + Math.round(delay) + " s", screen);
    }

    static void oneAttack(Phone phone, int sequence, boolean debug, double duration) {
        log("Attack #" + sequence + " (Builder Base)");
        Controller.attack(sequence);
        Object[] r = waitForBattle(phone, 120);
        Screen screen = (Screen) r[0];
        Bar bar = (Bar) r[1];
        List<String> l = new ArrayList<>();
        for (BuilderCard c : bar.cards) l.add(c.describe() + " (" + stateInEnglish(c.state) + ")");
        log("  bar: " + String.join(", ", l));
        BuilderBattle battle = new BuilderBattle(phone, debug, sequence, duration);
        String followUp = "battle";
        boolean firstOne = true;
        while (followUp.equals("battle")) {
            try {
                if (firstOne) {
                    firstOne = false;
                    battle.newStage(screen, bar);
                }
                battle.monitor();
            } catch (BattleOver ignored) {
            }
            followUp = waitForEnd(phone, 90);
        }
        if (followUp.equals("village")) log("  already back in the village");
    }
}
