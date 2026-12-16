package app.botcoc;

import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.Point;
import org.opencv.core.Rect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Le village principal : caméra, pose des troupes et des sorts, fin du combat, le cycle. */
final class Battle {
    private Battle() {}

    /** Le bot ne peut pas continuer (armée vide…) : arrêt avec ce message. */
    static final class BattleEnded extends RuntimeException {
        BattleEnded(String message) { super(message); }
    }

    static void log(String m) { BotLog.log(m); }

    // ── caméra ──

    /** Petite image grise et floue du milieu de l'écran : pour voir si la caméra a bougé. */
    static final class Thumbnail {
        final float[] p;
        final int w, h;

        Thumbnail(float[] p, int w, int h) {
            this.p = p;
            this.w = w;
            this.h = h;
        }

        double gap(Thumbnail o) {
            if (o == null || o.w != w || o.h != h || p.length == 0) return Double.NaN;
            double s = 0;
            for (int i = 0; i < p.length; i++) s += Math.abs(p[i] - o.p[i]);
            return s / p.length;
        }
    }

    static Thumbnail thumbnail(Phone phone) {
        int[] t = phone.dimension();
        int w = t[0], h = t[1];
        int ya = (int) (0.15 * h), yb = (int) (0.75 * h);
        Screen e = phone.capture();
        Img g = e.gray();
        Img band = g.crop(0, (int) (ya * Config.DOWNSCALE), g.w, (int) (yb * Config.DOWNSCALE));
        Img small = band.resizeTo(Math.max(1, w / 8), Math.max(1, (yb - ya) / 8), Imgproc.INTER_AREA);
        Mat a = small.mat(), f = new Mat(), b = new Mat();
        try {
            a.convertTo(f, CvType.CV_32F);
            Imgproc.GaussianBlur(f, b, new Size(0, 0), 1.5);
            float[] r = new float[small.w * small.h];
            b.get(0, 0, r);
            return new Thumbnail(r, small.w, small.h);
        } finally {
            a.release();
            f.release();
            b.release();
        }
    }

    /** Attend que l'image se fige (fin du glissement de la caméra ou du dézoom). */
    static void waitForStop(Phone phone, double maxValue) { waitForStop(phone, maxValue, 0.06, 1.2); }

    static void waitForStop(Phone phone, double maxValue, double minValue, double threshold) {
        if (!phone.video()) {
            phone.nap(maxValue);
            return;
        }
        phone.nap(minValue);
        double end = Phone.now() + maxValue;
        Thumbnail prev = thumbnail(phone);
        int calm = 0;
        while (Phone.now() < end) {
            Thumbnail v = thumbnail(phone);
            double e = prev.gap(v);
            calm = !Double.isNaN(e) && e < threshold ? calm + 1 : 0;
            if (calm >= 2) return;
            prev = v;
        }
    }

    static boolean hasMoved(Thumbnail a, Thumbnail b) {
        double e = a.gap(b);
        return !Double.isNaN(e) && e > 7.0;
    }

    private static boolean pinches(Phone phone, int n) {
        boolean ok = true;
        for (int k = 0; k < n; k++) {
            ok = phone.pinch(true) && ok;
            if (k < n - 1) phone.nap(0.05);
        }
        waitForStop(phone, 0.45);
        return ok;
    }

    /** Dézoom au maximum. La première fois, on vérifie que l'image bouge vraiment. */
    static boolean zoomOutCamera(Phone phone) {
        if (phone.verifiedZoomOut) return pinches(phone, Config.PINCHES);
        Thumbnail before = thumbnail(phone);
        if (!phone.pinch(true)) return false;
        waitForStop(phone, 0.5);
        Thumbnail after = thumbnail(phone);
        if (hasMoved(before, after)) {
            phone.verifiedZoomOut = true;
            pinches(phone, Config.PINCHES - 1);
            return true;
        }
        phone.pinch(false);
        waitForStop(phone, 0.5);
        if (!hasMoved(after, thumbnail(phone))) {
            log("  the pinch doesn't move anything on screen");
            return false;
        }
        phone.verifiedZoomOut = true;
        pinches(phone, Config.PINCHES);
        return true;
    }

    /** Caméra en butée : « haut » = tout en haut à gauche, « bas » = tout en bas à droite. */
    static void goToView(Phone phone, String cameraView, int w, int h) {
        double[] a, b;
        if (cameraView.equals("haut")) {
            a = new double[]{0.22 * w, 0.34 * h};
            b = new double[]{0.70 * w, 0.76 * h};
        } else {
            a = new double[]{0.80 * w, 0.66 * h};
            b = new double[]{0.30 * w, 0.12 * h};
        }
        for (int k = 0; k < 3; k++) phone.slide(a[0], a[1], b[0], b[1], 200, 0);
        waitForStop(phone, 0.5);
    }

    /** Décalage réel entre la vue haut et la vue bas (en pixels de l'étalonnage), ou null. */
    static double[] measureOffset(Screen top, Screen bottom, GridMap gridMap, List<double[]> zones) {
        int w = top.w, h = top.h;
        List<double[]> zs = new ArrayList<>();
        if (zones == null) {
            for (double[] u : Config.FIXED_UI) zs.add(new double[]{u[0] * w, u[1] * h, u[2] * w, u[3] * h});
            zs.add(new double[]{0, Config.BAR[0] * h, w, h});
        } else {
            for (double[] z : zones) {
                if (!(z[1] <= 0 && z[3] <= 0.06 * h && z[2] - z[0] >= 0.9 * w)) zs.add(z);
            }
        }
        double k = 1 / Config.DOWNSCALE;
        Img gh = top.gray(), gb = bottom.gray();
        double ax = gridMap.offset[0] * gridMap.kx, ay = gridMap.offset[1] * gridMap.ky;
        int tw = 110, th = 70, mx = 280, my = 180;
        List<double[]> measures = new ArrayList<>();
        for (int y0 = (int) (0.52 * h); y0 < (int) (0.79 * h) - th; y0 += 40) {
            for (int x0 = (int) (0.12 * w); x0 < (int) (0.88 * w) - tw; x0 += 90) {
                double xb = x0 + ax, yb = y0 + ay;
                if (yb + th < 0) continue;
                if (tap(zs, x0, y0, tw, th) || tap(zs, xb - 20, yb - 20, tw + 40, th + 40)) continue;
                Img tpl = gh.crop((int) (x0 / k), (int) (y0 / k), (int) ((x0 + tw) / k), (int) ((y0 + th) / k));
                if (tpl.empty() || tpl.stdDev() < 12) continue;
                int xa = Math.max(0, (int) ((xb - mx) / k)), ya = Math.max(0, (int) ((yb - my) / k));
                Img zone = gb.crop(xa, ya, Math.max(xa, (int) ((xb + tw + mx) / k)), Math.max(ya, (int) ((yb + th + my) / k)));
                if (zone.h <= tpl.h || zone.w <= tpl.w) continue;
                Mat mz = zone.mat(), mt = tpl.mat(), res = new Mat();
                try {
                    Imgproc.matchTemplate(mz, mt, res, Imgproc.TM_CCOEFF_NORMED);
                    Core.MinMaxLocResult r = Core.minMaxLoc(res);
                    if (r.maxVal >= 0.6) measures.add(new double[]{(xa + r.maxLoc.x) * k - x0, (ya + r.maxLoc.y) * k - y0});
                } finally {
                    mz.release();
                    mt.release();
                    res.release();
                }
            }
        }
        if (measures.size() < 2) return null;
        double[] xs = new double[measures.size()], ys = new double[measures.size()];
        for (int i = 0; i < xs.length; i++) {
            xs[i] = measures.get(i)[0];
            ys[i] = measures.get(i)[1];
        }
        double mxm = Img.median(xs), mym = Img.median(ys);
        List<Double> px = new ArrayList<>(), py = new ArrayList<>();
        for (double[] m : measures) {
            if (Math.hypot(m[0] - mxm, m[1] - mym) <= 10) {
                px.add(m[0]);
                py.add(m[1]);
            }
        }
        if (px.size() < Math.max(2, 0.4 * measures.size())) return null;
        return new double[]{Img.median(px) / gridMap.kx, Img.median(py) / gridMap.ky};
    }

    private static boolean tap(List<double[]> zones, double x, double y, double ww, double hh) {
        for (double[] z : zones) if (!(x + ww < z[0] || x > z[2] || y + hh < z[1] || y > z[3])) return true;
        return false;
    }

    /** k points régulièrement espacés le long du chemin, décalés d'une fraction du chemin. */
    static List<int[]> redistribute(List<int[]> path, int k, double offset) {
        int n = path.size();
        List<int[]> r = new ArrayList<>();
        if (n == 0 || k <= 0) return r;
        for (int q = 0; q < k; q++) r.add(path.get(Math.floorMod((int) ((offset + (q + 0.5) / k) * n), n)));
        return r;
    }

    /** (dernier écran, jusqu'à n points) où bougent le plus de troupes : trois images à 0,12 s
     *  d'écart comparées en quart de résolution, sur la carte seulement. */
    static Object[] troopHotspots(Phone phone, GridMap gridMap, String cameraView, List<double[]> zones, int n, List<double[]> avoided) {
        double k = 2 / Config.DOWNSCALE;
        Img[] images = new Img[3];
        Screen screen = null;
        for (int i = 0; i < 3; i++) {
            if (i > 0) phone.nap(0.12);
            screen = phone.capture();
            images[i] = screen.gray().factor(0.5, Imgproc.INTER_AREA);
        }
        int w = images[0].w, h = images[0].h;
        float[] moves = new float[w * h];
        for (int i = 0; i < w * h; i++) {
            int a = images[0].p[i] & 0xff, b = images[1].p[i] & 0xff, c = images[2].p[i] & 0xff;
            if (Math.min(Math.abs(b - a), Math.abs(c - b)) > Config.SPELL_MOVE_THRESHOLD) moves[i] = 1f;   // must change in BOTH frame pairs
        }
        Mat mask = Mat.zeros(h, w, CvType.CV_32F), mb = new Mat(h, w, CvType.CV_32F), prod = new Mat(), density = new Mat();
        List<int[]> hotspots = new ArrayList<>();
        try {
            double[][] corners = {
                    gridMap.screen(cameraView, gridMap.edge("i0"), gridMap.edge("j0")), gridMap.screen(cameraView, gridMap.edge("i0"), gridMap.edge("j1")),
                    gridMap.screen(cameraView, gridMap.edge("i1"), gridMap.edge("j1")), gridMap.screen(cameraView, gridMap.edge("i1"), gridMap.edge("j0"))};
            Point[] pts = new Point[4];
            for (int q = 0; q < 4; q++) pts[q] = new Point((int) (corners[q][0] / k), (int) (corners[q][1] / k));
            MatOfPoint poly = new MatOfPoint(pts);
            Imgproc.fillPoly(mask, Collections.singletonList(poly), new Scalar(1.0));
            poly.release();
            for (double[] z : zones) {
                int y0 = Math.max(0, (int) (z[1] / k)), y1 = Math.min(h, Math.max(0, (int) (z[3] / k) + 1));
                int x0 = Math.max(0, (int) (z[0] / k)), x1 = Math.min(w, Math.max(0, (int) (z[2] / k) + 1));
                if (x1 > x0 && y1 > y0) {
                    Mat under = mask.submat(new Rect(x0, y0, x1 - x0, y1 - y0));
                    under.setTo(new Scalar(0));
                    under.release();
                }
            }
            double a = gridMap.cell[0], bb = gridMap.cell[1];
            int rx = Math.max(2, (int) (Config.SPELL_RADIUS * a * 1.41 * gridMap.kx / k));
            int ry = Math.max(2, (int) (Config.SPELL_RADIUS * bb * 1.41 * gridMap.ky / k));
            mb.put(0, 0, moves);
            Core.multiply(mb, mask, prod);
            Imgproc.boxFilter(prod, density, -1, new Size(2 * rx + 1, 2 * ry + 1));
            Core.multiply(density, mask, density);
            for (double[] p : avoided) {
                Imgproc.ellipse(density, new Point((int) (p[0] / k), (int) (p[1] / k)), new Size(rx, ry), 0, 0, 360, new Scalar(0), -1);
            }
            while (hotspots.size() < n) {
                Core.MinMaxLocResult r = Core.minMaxLoc(density);
                if (r.maxVal < Config.SPELL_MIN_DENSITY) break;
                int x = (int) r.maxLoc.x, y = (int) r.maxLoc.y;
                hotspots.add(new int[]{(int) (x * k), (int) (y * k), (int) (r.maxVal * 1000)});   // x, y, density x 1000
                Imgproc.ellipse(density, new Point(x, y), new Size((int) (1.5 * rx), (int) (1.5 * ry)), 0, 0, 360, new Scalar(0), -1);
            }
        } finally {
            mask.release();
            mb.release();
            prod.release();
            density.release();
        }
        return new Object[]{screen, hotspots};
    }

    static int[] redBand(int[] box) { return new int[]{box[1] - 4, box[1] + box[3] + 4}; }

    /** Envoie les touches par paquets de RAFALE ; entre deux paquets, vérifie que le combat continue. */
    static void burst(Phone phone, List<int[]> taps, int[] box) {
        for (int k = 0; k < taps.size(); k += Config.BURST) {
            if (k > 0 && !Cards.inBattle(phone.capture(), box)) throw new BattleOver();
            List<int[]> bundle = taps.subList(k, Math.min(taps.size(), k + Config.BURST));
            phone.touch(bundle.toArray(new int[0][]));
        }
    }

    /** Combien d'unités de cette carte ne sont pas encore sorties (0 = tout est posé). */
    static int rest(Screen screen, Card c) {
        if ((c.number != null && c.number == 0) || c.points.isEmpty()) return 0;
        if (c.number == null) return Cards.deployed(screen, c) ? 0 : 1;
        if (Cards.exhausted(screen, c)) return 0;
        Integer n = Digits.readCounter(screen, c);
        return n != null ? n : 0;
    }

    // ── déploiement ──

    static final class Deployment {
        final Phone phone;
        final List<Card> cards;
        final List<double[]> zones;
        final int[] box;
        final GridMap gridMap;
        final boolean debug;
        final int sequence;
        final List<Card> spells = new ArrayList<>(), troops = new ArrayList<>(), uniqueOnes = new ArrayList<>();
        final List<int[]> bad = new ArrayList<>();
        final Map<String, List<int[]>> deployedSet = new HashMap<>();
        double placeEnd = Phone.now();
        Screen lastBar;
        static int replacedSaved = 0;

        Deployment(Phone phone, List<Card> cards, List<double[]> zones, int[] box, GridMap gridMap, boolean debug, int sequence) {
            this.phone = phone;
            this.cards = cards;
            this.zones = zones;
            this.box = box;
            this.gridMap = gridMap;
            this.debug = debug;
            this.sequence = sequence;
            for (Card c : cards) {
                if (c.spell != null) spells.add(c);
                else if (Cards.toNumber(c)) troops.add(c);
                else if (c.number == null) uniqueOnes.add(c);
                c.points.clear();
            }
        }

        Screen captureBar() {
            phone.nap(phone.video() ? 0.12 : 0.25);
            Screen e = phone.capture();
            if (!Cards.inBattle(e, box)) throw new BattleOver();
            return e;
        }

        Integer countUp(Card c) {
            for (int i = 0; i < 2; i++) {
                Screen e = captureBar();
                if (Cards.exhausted(e, c)) return 0;
                Integer n = Digits.readCounter(e, c);
                if (n != null) return n;
            }
            return null;
        }

        Map<Card, Integer> missingOne(Screen screen) {
            Map<Card, Integer> m = new LinkedHashMap<>();
            for (Card c : cards) {
                int k = rest(screen, c);
                if (k != 0) m.put(c, k);
            }
            return m;
        }

        String describeMissing(Map<Card, Integer> missingOne) {
            List<String> parts = new ArrayList<>();
            for (Card c : cards) {
                if (missingOne.containsKey(c)) parts.add("card " + (cards.indexOf(c) + 1) + " (" + c.describe() + ") : " + missingOne.get(c));
            }
            return String.join(", ", parts);
        }

        /** Trouve les bords de cette vue s'ils ne sont pas encore connus : une troupe à la fois. */
        void probeAt(String cameraView) {
            List<String> keys = new ArrayList<>();
            for (String k : cameraView.equals("haut") ? new String[]{"i0", "j0"} : new String[]{"i1", "j1"}) {
                if (!gridMap.found(k)) keys.add(k);
            }
            Card probe = null;
            for (Card c : troops) if (probe == null || c.number > probe.number) probe = c;
            if (keys.isEmpty() || probe == null) return;
            List<String> names = new ArrayList<>();
            for (String k : keys) names.add(GridMap.edgeName(k));
            log("  looking for the map edge (" + String.join(", ", names) + "): one troop at a time");
            Integer n = countUp(probe);
            if (n == null) {
                log("  counter unreadable: keeping the estimated edges");
                return;
            }
            phone.touch(probe.point());
            for (String key : keys) {
                boolean found = false;
                for (int position : new int[]{20, 8, 32}) {
                    for (double[] cell : gridMap.probes(key, position)) {
                        double[] p = gridMap.screen(cameraView, cell[0], cell[1]);
                        if (!gridMap.free(zones, p[0], p[1])) continue;
                        phone.touch(new int[]{(int) p[0], (int) p[1]});
                        Integer after = countUp(probe);
                        if (after != null && after < n) {
                            gridMap.setEdge(key, cell);
                            probe.points.add(new int[]{(int) p[0], (int) p[1]});
                            log("  edge " + GridMap.edgeName(key) + " found");
                            n = after;
                            found = true;
                            break;
                        }
                        if (after != null) n = after;
                    }
                    if (found) break;
                }
                if (!found) log("  edge " + GridMap.edgeName(key) + " not found: deducing it from the opposite edge (the map is 44 tiles wide)");
            }
            if (cameraView.equals("bas") && gridMap.completeEdges()) {
                gridMap.saveImage();
                log("  map edges saved (templates/carte.json)");
            }
        }

        List<int[]> taps(Card c, List<int[]> points) {
            c.points.addAll(points);
            List<int[]> r = new ArrayList<>();
            if (!points.isEmpty()) {
                r.add(c.point());
                r.addAll(points);
            }
            return r;
        }

        /** Pose dans la vue courante : troupes, puis héros/engin (les sorts viennent après). */
        List<int[]> putDownView(String cameraView, Screen screen) {
            List<int[]> path = gridMap.path(cameraView, zones, 0.5);
            if (path.isEmpty()) throw new Stuck("no deploy point in the " + (cameraView.equals("haut") ? "top" : "bottom") + " view", screen);
            List<int[]> taps = new ArrayList<>();
            for (int q = 0; q < troops.size(); q++) {
                Card c = troops.get(q);
                int k;
                if (cameraView.equals("haut")) {
                    k = Math.floorDiv(c.number - c.points.size() + 1, 2);
                } else {
                    Integer n = Cards.exhausted(screen, c) ? Integer.valueOf(0) : Digits.readCounter(screen, c);
                    k = n != null ? n : Math.max(0, c.number - c.points.size());
                }
                taps.addAll(taps(c, redistribute(path, k, 0.5 * q / Math.max(1, troops.size()))));
            }
            int half = (uniqueOnes.size() + 1) / 2;
            List<Card> which = cameraView.equals("haut") ? uniqueOnes.subList(0, half) : uniqueOnes.subList(half, uniqueOnes.size());
            for (int q = 0; q < which.size(); q++) {
                taps.addAll(taps(which.get(q), redistribute(path, 1, (q + 0.5) / Math.max(1, which.size()) - 0.5)));
            }
            log("  " + (cameraView.equals("haut") ? "top" : "bottom") + " view: " + taps.size() + " taps");
            burst(phone, taps, box);
            List<int[]> deployedOnes = new ArrayList<>();
            for (int[] p : taps) {
                boolean card = false;
                for (Card c : cards) if (Arrays.equals(c.point(), p)) card = true;
                if (!card) deployedOnes.add(p);
            }
            deployedSet.put(cameraView, deployedOnes);
            placeEnd = Phone.now();
            return path;
        }

        /** Contrôles dans la vue bas : on repose ce qui n'est pas sorti, jusqu'à 3 fois. */
        void fillIn(List<int[]> path) {
            for (int pass = 0; pass < 4; pass++) {
                lastBar = captureBar();
                Map<Card, Integer> missingOne = missingOne(lastBar);
                if (missingOne.isEmpty()) {
                    log("  checked: everything is deployed");
                    return;
                }
                if (pass == 3) {
                    log("  can't place everything, still missing " + describeMissing(missingOne));
                    return;
                }
                log("  still missing " + describeMissing(missingOne) + ": placing again");
                if (pass == 0 && replacedSaved < 3) {
                    for (Card c : missingOne.keySet()) {
                        if (c.number == null) {
                            replacedSaved++;
                            saveImage(lastBar.img(), "reste_carte" + (cards.indexOf(c) + 1));
                            break;
                        }
                    }
                }
                List<int[]> pathP = pass == 1 ? gridMap.path("bas", zones, 1.5) : path;
                List<int[]> taps = new ArrayList<>();
                List<Card> order = new ArrayList<>(cards);
                order.sort((a, b) -> Boolean.compare(a.number != null, b.number != null));
                for (int q = 0; q < order.size(); q++) {
                    Card c = order.get(q);
                    Integer k = missingOne.get(c);
                    if (k == null || k == 0) continue;
                    List<int[]> pts;
                    if (c.number == null) {
                        if (!c.points.isEmpty()) bad.add(c.points.get(c.points.size() - 1));
                        List<int[]> freeOnes = new ArrayList<>();
                        for (int[] p : pathP) {
                            boolean refused = false;
                            for (int[] m : bad) if (Arrays.equals(m, p)) refused = true;
                            if (!refused) freeOnes.add(p);
                        }
                        pts = redistribute(freeOnes.isEmpty() ? pathP : freeOnes, 1, 0.13 * pass + 0.29 * q);
                    } else {
                        pts = redistribute(pathP, k + Config.EXTRA, 0.17 * pass + 0.07 * q);
                    }
                    taps.addAll(taps(c, pts));
                }
                burst(phone, taps, box);
            }
        }

        Screen measureBottomView(Screen top, Screen bottom) {
            double[] measure = measureOffset(top, bottom, gridMap, zones);
            if (measure == null) {
                phone.nap(0.2);
                bottom = phone.capture();
                measure = measureOffset(top, bottom, gridMap, zones);
            }
            if (measure == null) {
                log(String.format(Locale.US, "  bottom view not measured: keeping offset %+.0f, %+.0f px", gridMap.offset[0], gridMap.offset[1]));
            } else {
                gridMap.noteOffset(measure);
            }
            return bottom;
        }

        void launch() {
            int w = gridMap.w, h = gridMap.h;
            if (!zoomOutCamera(phone)) log("  I can't zoom out by myself: zoom all the way out by hand once (the game keeps the zoom)");
            goToView(phone, "haut", w, h);
            Screen topScreen = phone.capture();
            probeAt("haut");
            List<String> army = new ArrayList<>();
            for (Card c : cards) army.add(c.describe());
            log("  army: " + String.join(", ", army));
            List<int[]> path = putDownView("haut", topScreen);
            if (debug) saveImage(annotate(topScreen, cards, zones, path, null), "combat_" + sequence + "_haut");

            goToView(phone, "bas", w, h);
            Screen bottomScreen = phone.capture();
            if (!Cards.inBattle(bottomScreen, box)) throw new BattleOver();
            bottomScreen = measureBottomView(topScreen, bottomScreen);
            probeAt("bas");
            path = putDownView("bas", bottomScreen);
            if (debug) saveImage(annotate(bottomScreen, cards, zones, path, null), "combat_" + sequence + "_bas");

            fillIn(path);
            List<int[]> hero = new ArrayList<>();
            for (Card c : uniqueOnes) if (c.hero) hero.add(c.point());
            if (!hero.isEmpty()) {
                heroesWaiting = hero.toArray(new int[0][]);
                heroAt = Phone.now() + Config.HEROES_AFTER;
                log("  hero abilities planned " + (int) Config.HEROES_AFTER + " s after the deployment");
            }
            launchSpells();
        }

        /** Moins de groupes visibles que de sorts : m autres points entre les poses et le centre. */
        List<int[]> fallbackPoints(String cameraView, int m) {
            double[] c = gridMap.center();
            double[] center = gridMap.screen(cameraView, c[0], c[1]);
            double cx = center[0], cy = center[1];
            List<int[]> base = deployedSet.get(cameraView);
            if (base == null || base.isEmpty()) base = Collections.singletonList(new int[]{(int) cx, (int) cy});
            List<int[]> points = new ArrayList<>();
            for (int[] p : redistribute(base, m, 0.0)) {
                for (double t : new double[]{0.4, 0.7, 0.0}) {
                    double x = p[0] + (cx - p[0]) * t, y = p[1] + (cy - p[1]) * t;
                    if (gridMap.free(zones, x, y)) {
                        points.add(new int[]{(int) x, (int) y});
                        break;
                    }
                }
            }
            return points;
        }

        /** Sorts une fois toutes les troupes posées, sur les groupes les plus nombreux : la moitié
         *  dans la vue bas, le reste dans la vue haut. */
        @SuppressWarnings("unchecked")
        /** Camera position after the deployment: the "bottom" view. */
        String currentView = "bas";

        void goTo(String cameraView) {
            if (cameraView.equals(currentView)) return;
            goToView(phone, cameraView, gridMap.w, gridMap.h);
            currentView = cameraView;
        }

        /** Each spell at its own time. Building spells (lightning, earthquake, freeze...) are cast once at
         *  their delay on their target picture. Support spells (rage, haste, healing...) go out in WAVES
         *  and ONLY on a troop group seen moving: nothing is thrown at random; with no troops in sight the
         *  spell is kept and retried at the next wave. */
        void launchSpells() {
            boolean unreadable = false;
            for (Card c : spells) if (c.number == null) unreadable = true;
            if (unreadable) {
                Screen e = captureBar();
                for (Card c : spells) {
                    if (c.number == null) {
                        Integer n = Digits.readCounter(e, c);
                        c.number = n != null && n != 0 ? n : 1;
                    }
                }
            }
            java.util.TreeMap<Double, List<Card>> targets = new java.util.TreeMap<>();
            List<Card> support = new ArrayList<>();
            for (Card c : spells) {
                if (!Cards.toNumber(c)) continue;
                String name = Spells.canonical(c.spell);
                if (Spells.onTroops(name)) support.add(c);
                else targets.computeIfAbsent(Spells.delay(name), k -> new ArrayList<>()).add(c);
            }
            if (support.isEmpty() && targets.isEmpty()) return;
            support.sort((x, y) -> Integer.compare(Spells.priority(Spells.canonical(x.spell)), Spells.priority(Spells.canonical(y.spell))));
            Map<Card, Integer> rest = new LinkedHashMap<>();
            for (Card c : support) rest.put(c, c.number);
            List<double[]> activeSpells = new ArrayList<>();      // x, y (bottom-view frame), end of effect, spell id
            while (true) {
                double now = Phone.now();
                boolean acted = false;
                java.util.Iterator<Map.Entry<Double, List<Card>>> it = targets.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<Double, List<Card>> e = it.next();
                    if (placeEnd + e.getKey() > now) break;
                    launchTargetSpells(e.getValue());
                    it.remove();
                    acted = true;
                }
                boolean timeLeft = Phone.now() - placeEnd < Config.SPELLS_MAX;
                List<Card> due = new ArrayList<>();
                for (Card c : support) {
                    if (rest.get(c) > 0 && placeEnd + Spells.delay(Spells.canonical(c.spell)) <= Phone.now()) due.add(c);
                }
                if (!due.isEmpty() && timeLeft) {
                    troopWave(due, rest, activeSpells);
                    phone.nap(Config.SPELLS_PAUSE);
                    acted = true;
                }
                boolean still = !targets.isEmpty();
                for (Card c : support) if (rest.get(c) > 0 && timeLeft) still = true;
                if (!still) break;
                if (!acted) phone.nap(0.3);
            }
            for (Map.Entry<Card, Integer> e : rest.entrySet()) {
                if (e.getValue() > 0) log("  " + Spells.canonical(e.getKey().spell) + ": " + e.getValue() + " kept (no troop group in range)");
            }
        }

        /** One wave of support spells: at most one spell per card, rage first, on the busiest troop group
         *  of the current view; the same spell never stacks on itself while its effect lasts. When nothing
         *  could be cast here, the camera goes to the other view for the next wave. */
        @SuppressWarnings("unchecked")
        void troopWave(List<Card> due, Map<Card, Integer> rest, List<double[]> activeSpells) {
            String cameraView = currentView;
            double dx = gridMap.offset[0] * gridMap.kx, dy = gridMap.offset[1] * gridMap.ky;
            double shiftX = cameraView.equals("haut") ? dx : 0, shiftY = cameraView.equals("haut") ? dy : 0;
            Object[] r = troopHotspots(phone, gridMap, cameraView, zones, 6, new ArrayList<>());
            Screen screen = (Screen) r[0];
            List<int[]> hotspots = (List<int[]>) r[1];
            if (!Cards.inBattle(screen, box)) throw new BattleOver();
            double now = Phone.now();
            activeSpells.removeIf(t -> t[2] <= now);
            double px = 1.5 * Config.SPELL_RADIUS * gridMap.cell[0] * 1.41 * gridMap.kx;
            double py = 1.5 * Config.SPELL_RADIUS * gridMap.cell[1] * 1.41 * gridMap.ky;
            int launchedOnes = 0;
            Map<String, List<int[]>> places = new LinkedHashMap<>();
            for (Card c : due) {
                if (rest.get(c) <= 0) continue;
                String name = Spells.canonical(c.spell);
                for (int[] f : hotspots) {                        // busiest group first
                    double bx = f[0] + shiftX, by = f[1] + shiftY;
                    boolean already = false;
                    for (double[] t : activeSpells) {
                        if ((int) t[3] == name.hashCode() && Math.abs(bx - t[0]) < px && Math.abs(by - t[1]) < py) already = true;
                    }
                    if (already) continue;                         // the same spell is already working here
                    int[] pt = new int[]{f[0], f[1]};
                    burst(phone, taps(c, new ArrayList<>(Collections.singletonList(pt))), box);
                    activeSpells.add(new double[]{bx, by, Phone.now() + Spells.duration(name), name.hashCode()});
                    places.computeIfAbsent(c.spell, x -> new ArrayList<>()).add(pt);
                    rest.put(c, rest.get(c) - 1);
                    launchedOnes++;
                    log("  " + (cameraView.equals("haut") ? "top" : "bottom") + " view: " + name + " on a troop group (" + rest.get(c) + " left)");
                    break;
                }
            }
            if (debug && !places.isEmpty()) saveImage(annotate(screen, cards, zones, new ArrayList<>(), places), "combat_" + sequence + "_sorts_" + cameraView);
            if (launchedOnes == 0) goTo(cameraView.equals("bas") ? "haut" : "bas");   // nobody here: look on the other side
        }

        /** Spells that go on a building: find it on the screen (templates/cibles/<spell>/), drop them there. */
        void launchTargetSpells(List<Card> group) {
            Map<Card, Integer> remaining = new java.util.LinkedHashMap<>();
            for (Card c : group) remaining.put(c, c.number == null || c.number <= 0 ? 1 : c.number);
            Map<Card, int[]> first = new HashMap<>();
            String[] order = currentView.equals("bas") ? new String[]{"bas", "haut"} : new String[]{"haut", "bas"};
            for (String cameraView : order) {
                boolean rest = false;
                for (int n : remaining.values()) if (n > 0) rest = true;
                if (!rest) break;
                goTo(cameraView);
                Screen screen = phone.capture();
                if (!Cards.inBattle(screen, box)) throw new BattleOver();
                List<int[]> taps = new ArrayList<>();
                for (Map.Entry<Card, Integer> e : remaining.entrySet()) {
                    Card c = e.getKey();
                    int n = e.getValue();
                    if (n <= 0) continue;
                    String name = Spells.canonical(c.spell);
                    List<int[]> targets = new ArrayList<>();
                    for (int[] p : Spells.targets(screen, name, 4)) if (gridMap.free(zones, p[0], p[1])) targets.add(p);
                    if (targets.isEmpty()) continue;
                    int perCount = Spells.perTarget(name);
                    List<int[]> pts = new ArrayList<>();
                    for (int[] p : targets) {
                        if (first.get(c) == null) first.put(c, p);
                        for (int k = 0; k < perCount && pts.size() < n; k++) pts.add(new int[]{p[0], p[1]});
                    }
                    log("  " + (cameraView.equals("haut") ? "top" : "bottom") + " view: " + pts.size() + " x " + name + " on " + targets.size() + " target(s)");
                    taps.addAll(taps(c, pts));
                    e.setValue(n - pts.size());
                }
                if (!taps.isEmpty()) burst(phone, taps, box);
            }
            for (Map.Entry<Card, Integer> e : remaining.entrySet()) {
                Card c = e.getKey();
                int n = e.getValue();
                if (n <= 0) continue;
                String name = Spells.canonical(c.spell);
                int[] p = first.get(c);
                boolean stackable = name.equals("lightning") || name.equals("earthquake");
                if (p != null && !stackable) {
                    log("  " + name + ": " + n + " kept (not stacked on one target)");
                    continue;
                }
                if (p == null) {
                    log("  " + name + ": no target found, " + n + " kept (put target pictures in templates/cibles/" + name + "/)");
                    continue;
                }
                List<int[]> pts = new ArrayList<>();
                for (int k = 0; k < n; k++) pts.add(new int[]{p[0], p[1]});
                log("  " + name + ": " + n + " more on the best target");
                burst(phone, taps(c, pts), box);
            }
        }
    }

    /** Pose toute l'armée. False si le combat s'est terminé avant la fin. */
    static boolean deploy(Phone phone, List<Card> cards, List<double[]> zones, int[] box, GridMap gridMap, boolean debug, int sequence) {
        try {
            new Deployment(phone, cards, zones, box, gridMap, debug, sequence).launch();
        } catch (BattleOver e) {
            return false;
        }
        return true;
    }

    // ── hero abilities, used a while after the deployment ──

    /** Hero cards still waiting for their ability tap, and when to tap them. */
    static int[][] heroesWaiting = null;
    static double heroAt = 0;

    // ── fin anticipée ──

    /** Appuie sur « Capituler » / « Terminer la bataille » puis confirme. */
    static boolean giveUp(Phone phone, int[] box, String reason) { return giveUp(phone, box, reason, false); }

    /** `reessai` : la fenêtre de confirmation est peut-être déjà ouverte (pas reconnue la première
     *  fois) : son bouton vert, s'il est là et immobile, est touché sans retoucher le rouge. */
    static boolean giveUp(Phone phone, int[] box, String reason, boolean retry) {
        Screen screen = phone.capture();
        if (retry) {
            int[] a = Cards.greenButton(screen);
            if (a != null) {
                phone.nap(0.15);
                screen = phone.capture();
                int[] b = Cards.greenButton(screen);
                if (b != null && Math.abs(a[0] - b[0]) <= 12 && Math.abs(a[1] - b[1]) <= 12) {
                    phone.touch(b);
                    log("  → confirm (" + reason + ")");
                    return true;
                }
            }
        }
        int[] b = Cards.redButton(screen);
        if (b == null) b = box;
        if (b == null) {
            log("  " + reason + ", but I can't see the Surrender / End Battle button");
            return false;
        }
        int[] already = Cards.greenButton(screen);
        log("  → " + reason + ": surrender / end battle");
        phone.touch(new int[]{b[0] + b[2] / 2, b[1] + b[3] / 2});
        boolean fast = phone.video();
        double end = Phone.now() + (fast ? 2.5 : 4.0);
        phone.nap(fast ? 0.15 : 0.9);
        int[] before = null;
        while (Phone.now() < end) {
            screen = phone.capture();
            Found t = Templates.locate(screen, "confirmer");
            int[] p = t != null ? t.point() : Cards.greenButton(screen);
            if (p != null && already != null && Math.abs(p[0] - already[0]) <= 12 && Math.abs(p[1] - already[1]) <= 12) p = null;
            if (p != null && before != null && Math.abs(p[0] - before[0]) <= 12 && Math.abs(p[1] - before[1]) <= 12) {
                phone.touch(p);
                log("  → confirm");
                return true;
            }
            before = p;
            phone.nap(fast ? 0.1 : 0.4);
        }
        String path = screen != null ? saveImage(screen.img(), "sans_confirmation") : null;
        log("  no confirmation window (direct end?)" + (path != null ? " (screenshot: " + path + ")" : ""));
        return true;
    }

    // ── vitesse du combat ──

    /** {"1x" ou "4x", Trouve} ou null si le bouton n'est pas à l'écran ou si la lecture est douteuse. */
    static Object[] readSpeed(Screen screen) {
        Found t1 = Templates.search(screen, "vitesse_1x"), t4 = Templates.search(screen, "vitesse_4x");
        double s1 = t1 != null && t1.valid ? t1.score : 0.0;
        double s4 = t4 != null && t4.valid ? t4.score : 0.0;
        if (Math.max(s1, s4) < Config.THRESHOLD || Math.abs(s1 - s4) < 0.06) return null;
        return s1 > s4 ? new Object[]{"1x", t1} : new Object[]{"4x", t4};
    }

    /** Bouton de vitesse : il apparaît quand il reste 1 min. Touché sur 1x, puis relu : resté sur 1x,
     *  il est retouché une seule fois, et c'est noté. Absent à VITESSE_MANQUE s : une ligne et une capture. */
    static final class SpeedInfo {
        final Phone phone;
        double nextOne = 0;
        int taps = 0;
        boolean signals = false;
        String state;

        SpeedInfo(Phone phone) { this.phone = phone; }

        String watch(double begin) {
            double t = Phone.now();
            if (begin == 0 || t - begin < Config.SPEED_AFTER || t < nextOne) return state;
            Screen screen = phone.capture();
            Object[] lu = readSpeed(screen);
            String e = lu == null ? null : (String) lu[0];
            if ("4x".equals(e) && taps > 0 && !"4x".equals(state))
                log("  speed ×4 confirmed" + (taps == 2 ? " (2nd tap)" : ""));
            if ("1x".equals(e) && taps < 2) {
                log(taps > 0 ? "  the speed button stayed on 1x: tapping it once more" : "  → speed ×4");
                phone.touch(((Found) lu[1]).point());
                taps++;
                nextOne = Phone.now() + 2.5;
            } else {
                if (!signals && "1x".equals(e)) {
                    signals = true;
                    log("  speed: still 1x after 2 taps, giving up");
                } else if (!signals && e == null && taps == 0 && t - begin >= Config.SPEED_MISSING) {
                    signals = true;
                    log("  speed button not found 1 min before the end: " + saveImage(screen.img(), "vitesse_absente"));
                }
                nextOne = Phone.now() + ("4x".equals(e) ? 15.0 : Config.SPEED_PERIOD);
            }
            state = e;
            return e;
        }
    }

    // ── le cycle ──

    static Screen waitNextVillage(Phone phone, Found button) {
        double begin = Phone.now();
        boolean gone = false;
        while (Phone.now() - begin < 45) {
            boolean visible = Templates.locate(phone.capture(), "suivant") != null;
            if (!visible) {
                gone = true;
            } else if (gone || Phone.now() - begin > 6) {
                phone.nap(0.3);
                return phone.capture();
            }
            phone.nap(0.1);
        }
        throw new Stuck("the next village didn't show up within 45 s");
    }

    /** {écran, butin, bouton Suivant} une fois l'écran du village posé (même lecture deux fois). */
    static Object[] readVillage(Phone phone, Screen screen, double delay) {
        double end = Phone.now() + delay;
        String before = null;
        while (true) {
            Digits.Loot loot = Digits.readLoot(screen);
            Found button = Templates.locate(screen, "suivant");
            String reading = loot + "|" + (button != null);
            if (loot != null && button != null && reading.equals(before)) return new Object[]{screen, loot, button};
            if (Phone.now() > end) return new Object[]{screen, loot, button};
            before = reading;
            phone.nap(0.15);
            screen = phone.capture();
        }
    }

    /** Passe au village suivant tant que le butin est trop faible. {écran, bouton Suivant}. */
    static Object[] chooseVillage(Phone phone, Screen screen) {
        Found button = null;
        for (int skipped = 0; skipped <= Config.FOLLOWERS_MAX; skipped++) {
            Object[] lu = readVillage(phone, screen, 2.5);
            screen = (Screen) lu[0];
            Digits.Loot loot = (Digits.Loot) lu[1];
            if (lu[2] != null) button = (Found) lu[2];
            if (button == null && SelfRepair.fix(phone, List.of("suivant"), false) != null) {
                screen = phone.capture();
                button = Templates.locate(screen, "suivant");
            }
            if (loot == null) {
                log("  loot unreadable: attacking this village");
                return new Object[]{screen, button};
            }
            log("  loot: " + loot);
            if (loot.sufficient()) return new Object[]{screen, button};
            if (skipped == Config.FOLLOWERS_MAX) {
                log("  " + Config.FOLLOWERS_MAX + " villages skipped in a row: attacking this one");
                return new Object[]{screen, button};
            }
            if (button == null) {
                log("  Next button not found: attacking this village");
                return new Object[]{screen, button};
            }
            log("  → next (not enough loot)");
            Controller.following();
            phone.touch(button.point());
            screen = waitNextVillage(phone, button);
        }
        return new Object[]{screen, button};
    }

    /** Attend l'écran de fin et renvoie le bouton « Rentrer » (null : déjà revenu au village).
     *  Capitule au bout de la durée max, ou quand les dégâts ne bougent plus. */
    static Found waitForEnd(Phone phone, int[] box, double delay, double duration, double begin) {
        double end = Phone.now() + delay;
        Screen screen = null;
        int trials = 0;
        boolean abandon = false, extended = false;
        double giveUpAt = 0;
        int giveUps = 0;
        SpeedInfo speed = new SpeedInfo(phone);
        Integer damage = null;
        double change = Phone.now(), nothingSince = 0;
        int[] seen = null;
        while (Phone.now() < end) {
            screen = phone.capture();
            double now = Phone.now();
            if (Cards.inBattle(screen, box)) {
                if (heroesWaiting != null && !abandon && now >= heroAt) {
                    phone.touch(heroesWaiting);
                    log("  → abilities of the " + heroesWaiting.length + " heroes (" + (int) Config.HEROES_AFTER + " s after the deployment)");
                    heroesWaiting = null;
                }
                if (abandon && giveUps < 3 && now - giveUpAt > 8) {
                    giveUps++;
                    giveUpAt = now;
                    giveUp(phone, box, "still in battle 8 s after surrendering", true);
                    continue;
                }
                if (begin > 0 && !abandon) {
                    Integer d = Digits.readDamage(screen);
                    if (d != null && !d.equals(damage)) {
                        damage = d;
                        change = now;
                    }
                    boolean almost = damage != null && damage >= Config.STAR_THRESHOLD && Digits.stars(screen) == 0;
                    if (almost && !extended) log("  " + damage + " % with no star yet: allowing more time for the victory bonus");
                    else if (extended && !almost) log("  star obtained (" + damage + " %)");
                    extended = almost;
                    double frozenLimit = Config.surrenderIfFrozen * (almost ? 2 : 1);
                    double limitValue = Config.duration > 0 ? Config.duration + (almost ? Config.STAR_BONUS : 0) : 0;
                    boolean frozen = frozenLimit > 0 && d != null && d.equals(damage) && now - change >= frozenLimit
                            && now - begin >= Config.SURRENDER_AFTER_MIN;
                    if (frozen || (limitValue > 0 && now - begin >= limitValue)) {
                        abandon = true;
                        giveUps = 1;
                        giveUpAt = now;
                        giveUp(phone, box, frozen ? "damage frozen at " + damage + " % for " + Math.round(now - change) + " s"
                                : damage != null ? "time limit reached (" + damage + " %)" : "time limit reached");
                        continue;
                    }
                }
                if (!abandon) speed.watch(begin);
                phone.nap(0.4);
                continue;
            }
            boolean complete = !Templates.known("rentrer_village") || trials % 4 == 3;
            trials++;
            Found t = Templates.locate(screen, "rentrer_village");
            if (t != null) {
                if (seen != null && Math.abs(seen[0] - t.x) <= 12 && Math.abs(seen[1] - t.y) <= 12) return t;
                seen = new int[]{t.x, t.y};
                phone.nap(0.1);
                continue;
            }
            seen = null;
            if (complete) {
                if (Chest.open(phone, screen)) continue;
                if (Templates.locate(screen, "combat") != null) return null;
                boolean popup = false;
                for (String name : Templates.popups()) {
                    Found p = Templates.locate(screen, name);
                    if (p != null) {
                        phone.touch(p.point());
                        popup = true;
                        break;
                    }
                }
                if (!popup) {
                    if (nothingSince == 0) nothingSince = now;
                    if (now - nothingSince >= SelfRepair.after) {
                        SelfRepair.fix(phone, List.of("rentrer_village"), true);
                        nothingSince = Phone.now() + 20;
                    }
                }
            }
            phone.nap(0.2);
        }
        throw new Stuck("no end screen after " + Math.round(delay) + " s", screen);
    }

    static void oneAttack(Phone phone, int sequence, boolean debug) {
        log("Attack #" + sequence);
        Controller.attack(sequence);

        Object[] r = Templates.waitFor(phone, new String[]{"terminer_bataille"}, 120,
                new String[]{"trouver_partie", "attaquer", "combat"}, 0.2, Templates.waiters("recherche_rentrer", 25.0));
        Screen screen = (Screen) r[0];
        Found red = (Found) r[1];
        int[] box = red.box;

        Object[] choice = chooseVillage(phone, screen);
        screen = (Screen) choice[0];
        Found following = (Found) choice[1];

        List<Card> cards = new ArrayList<>();
        String before = null;
        for (int trial = 0; trial < 4; trial++) {
            cards = Cards.detect(screen);
            Cards.analyze(screen, cards);
            List<String> l = new ArrayList<>();
            for (Card c : cards) l.add(c.describe());
            String reading = String.join(",", l);
            boolean troop = false, spellWithoutNumber = false;
            for (Card c : cards) {
                if (Cards.toNumber(c) && c.spell == null) troop = true;
                if (c.spell != null && c.number == null) spellWithoutNumber = true;
            }
            boolean complete = troop && !spellWithoutNumber;
            if ((complete && reading.equals(before)) || trial == 3) break;
            before = reading;
            phone.nap(0.15);
            screen = phone.capture();
        }
        boolean troop = false;
        for (Card c : cards) if (Cards.toNumber(c) && c.spell == null) troop = true;
        if (!troop) log("  no readable troop card in the bar");
        Cards.learn(screen, cards);
        int knownOnes = 0;
        for (Card c : cards) if (c.knownOne != null) knownOnes++;
        log("  bar: " + cards.size() + " cards, of which " + knownOnes + " recognised by their picture");
        List<double[]> zones = Cards.forbiddenZones(screen, cards, box, following != null ? following.box : null);
        if (debug || cards.isEmpty()) log("  analysis: " + saveImage(annotate(screen, cards, zones, new ArrayList<>(), null), "combat_" + sequence));
        if (cards.isEmpty()) {
            phone.touch(red.point());
            throw new BattleEnded("No card detected in the bar: empty army? Stopping.");
        }

        GridMap gridMap = new GridMap(screen.w, screen.h);
        double begin = Phone.now();
        heroesWaiting = null;
        if (!deploy(phone, cards, zones, box, gridMap, debug, sequence)) log("  battle ended before deployment finished");

        Found button = waitForEnd(phone, box, 300, Config.duration, begin);
        if (button != null) {
            phone.touch(button.point());
            log("  → go home");
        } else {
            log("  already back in the village");
        }
    }

    /** Après un blocage : tente de revenir à un écran connu. */
    static void recover(Phone phone, boolean builder) {
        try {
            Screen screen = phone.capture();
            if (Chest.open(phone, screen)) return;
            if (builder && Templates.locate(screen, "nuit/combat") != null) return;
            List<String> names = new ArrayList<>();
            if (builder) names.add("nuit/rentrer");
            names.add("rentrer_village");
            names.addAll(Templates.popups());
            for (String name : names) {
                Found t = Templates.locate(screen, name);
                if (t != null) {
                    log("  → " + name);
                    phone.touch(t.point());
                    phone.nap(2);
                    return;
                }
            }
        } catch (Stuck ignored) {
        }
    }

    static final String[] KNOWN_BUTTONS = {"combat", "trouver_partie", "attaquer", "terminer_bataille", "suivant",
            "rentrer_village", "recherche_rentrer", "nuit/combat", "nuit/trouver", "nuit/rentrer", "coffre", "continuer"};

    /** Chemin d'une capture si l'écran ne montre aucun bouton connu, deux fois à 3 s d'écart ;
     *  null si un bouton connu est là. */
    static String unknownScreen(Phone phone) {
        List<String> names = new ArrayList<>();
        for (String n : KNOWN_BUTTONS) if (Templates.exists(n)) names.add(n);
        names.addAll(Templates.popups());
        Screen screen = null;
        for (int trial = 0; trial < 2; trial++) {
            if (trial > 0) phone.nap(3);
            try {
                screen = phone.capture();
            } catch (Stuck b) {
                return null;
            }
            for (String n : names) if (Templates.locate(screen, n) != null) return null;
            if (BuilderBase.readBar(screen).valid()) return null;
        }
        String path = saveImage(screen.img(), "inconnu");
        return path != null ? path : "not saved";
    }

    /** Village principal (false) ou base des ouvriers (true), d'après les boutons à l'écran ;
     *  null si rien de reconnu en `delai` secondes. */
    static Boolean detectVillage(Phone phone, double delay) {
        String[] main = {"combat", "trouver_partie", "terminer_bataille", "suivant"};
        String[] builders = {"nuit/combat", "nuit/trouver"};
        double begin = Phone.now(), end = begin + delay, trialAt = begin + SelfRepair.after;
        while (Phone.now() < end) {
            Screen e = phone.capture();
            String bestOne = null;
            double score = -1;
            for (String[] group : new String[][]{main, builders}) {
                for (String name : group) {
                    Found t = Templates.locate(e, name);
                    if (t != null && t.score > score) {
                        score = t.score;
                        bestOne = name;
                    }
                }
            }
            if (bestOne != null) return bestOne.startsWith("nuit/");
            if (BuilderBase.readBar(e).valid()) return true;
            boolean popup = false;
            for (String name : Templates.popups()) {
                Found p = Templates.locate(e, name);
                if (p != null) {
                    phone.touch(p.point());
                    popup = true;
                    break;
                }
            }
            if (!popup && Phone.now() >= trialAt) {
                SelfRepair.fix(phone, List.of("combat", "nuit/combat"), true);
                trialAt = Phone.now() + 8;
                end = Math.max(end, Math.min(trialAt + 2, begin + delay + 30));
            }
            phone.nap(0.5);
        }
        return null;
    }

    /** `duree` : capitulation au bout de ce temps (0 : jamais ; toujours 0 en base des ouvriers). */
    static void loop(Phone phone, int maxAttacks, boolean debug, boolean builder, double duration) {
        List<String> missing = new ArrayList<>();
        for (String n : builder ? new String[]{"nuit/combat"} : Config.REQUIRED) {
            if (!Templates.exists(n)) missing.add("templates/" + n + ".png");
        }
        if (!builder && Digits.models().isEmpty()) missing.add("templates/glyphes/");
        if (!missing.isEmpty()) throw new BattleEnded("Missing: " + String.join(", ", missing));
        String capitule = duration > 0 ? ", surrenders after " + Math.round(duration) + " s" : "";
        log(builder ? "Builder Base" + capitule : "Main village: " + Digits.setLoot() + capitule);
        String version = phone.gameVersion(), checked = SelfRepair.checkedVersion();
        SelfRepair.after = 10.0;
        SelfRepair.relearned.clear();
        if (version != null && !checked.isEmpty() && !version.equals(checked)) {
            log("Clash of Clans was updated (" + checked + " → " + version + "): if a button changed "
                    + "its look, I relearn it on my own.");
            SelfRepair.after = 5.0;
        }
        int doneOnes = 0, failures = 0;
        boolean retried = false;
        while (maxAttacks == 0 || doneOnes < maxAttacks) {
            try {
                if (builder) BuilderBase.oneAttack(phone, doneOnes + 1, debug, duration);
                else oneAttack(phone, doneOnes + 1, debug);
                doneOnes++;
                Controller.doneOne(doneOnes);
                failures = 0;
                retried = false;
                if (version != null && !version.equals(checked)) {
                    checked = version;
                    SelfRepair.noteVersion(version);
                }
            } catch (Stuck e) {
                failures++;
                Controller.stuck();
                String path = e.screen != null ? saveImage(e.screen.img(), "bloque") : null;
                log("Blocked: " + e.getMessage() + (path != null ? " (screenshot: " + path + ")" : ""));
                if (failures >= 5) {
                    log("5 blocks in a row, stopping.");
                    break;
                }
                String unknown = unknownScreen(phone);
                if (unknown != null && !retried) {
                    // une fenêtre que le bot ne connaît pas (nouveautés, offre…) : Retour la ferme ;
                    // au village il ouvre « Quitter ? », que le deuxième Retour referme
                    retried = true;
                    for (int i = 0; i < 2 && unknown != null; i++) {
                        log("  unknown screen: trying the Back key");
                        phone.back();
                        phone.nap(2);
                        unknown = unknownScreen(phone);
                    }
                }
                if (unknown != null) {
                    throw new BattleEnded("Unknown screen: none of the bot's buttons are on screen (screenshot: " + unknown + "), and neither the "
                            + "Back key nor relearning the buttons was enough. If the game was just "
                            + "updated, a button may have changed too much. Stopping without restarting the game.");
                }
                if (failures >= 2) {
                    log("  2 blocks in a row: bringing the game back to the foreground");
                    if (!phone.relaunchGame()) log("  the game won't show up (screen locked?)");
                    continue;
                }
                recover(phone, builder);
            }
        }
        if (Config.debug && CaptureService.instance != null) log("  screen sharing: " + CaptureService.instance.summary());
        log("Done: " + doneOnes + " attack(s) finished."
                + (SelfRepair.relearned.isEmpty() ? "" : " Buttons relearned automatically: " + String.join(", ", SelfRepair.relearned) + "."));
    }

    // ── images de débogage ──

    static String saveImage(Img img, String name) {
        String hour = new SimpleDateFormat("HHmmss", Locale.US).format(new Date());
        File f = new File(Config.debugFolder(), name + "_" + hour + ".png");
        return img.writeOut(f) ? f.getPath() : null;
    }

    /** Rouge = zones interdites, bleu = cartes, vert = rangée du bord, rose/violet = sorts. */
    static Img annotate(Screen screen, List<Card> cards, List<double[]> zones, List<int[]> path, Map<String, List<int[]>> spells) {
        Mat img = screen.img().mat();
        try {
            int ep = Math.max(2, screen.w / 800);
            for (double[] z : zones) Imgproc.rectangle(img, new Point((int) z[0], (int) z[1]), new Point((int) z[2], (int) z[3]), new Scalar(0, 0, 255), ep);
            for (int i = 0; i < cards.size(); i++) {
                Card c = cards.get(i);
                Imgproc.rectangle(img, new Point(c.x0, c.y0), new Point(c.x1, c.y1), new Scalar(255, 140, 0), ep);
                Imgproc.putText(img, (i + 1) + " " + ascii(c.describe()), new Point(c.x0 + 2, c.y0 - 10), Imgproc.FONT_HERSHEY_SIMPLEX, 0.6, new Scalar(255, 140, 0), 2);
                int[] p = c.point();
                Imgproc.circle(img, new Point(p[0], p[1]), 9, new Scalar(255, 140, 0), -1);
            }
            for (int[] p : path) {
                Imgproc.circle(img, new Point(p[0], p[1]), 8, new Scalar(0, 230, 0), -1);
                Imgproc.circle(img, new Point(p[0], p[1]), 8, new Scalar(0, 0, 0), 2);
            }
            if (spells != null) for (Map.Entry<String, List<int[]>> e : spells.entrySet()) {
                Scalar color = e.getKey().equals("rage") ? new Scalar(200, 40, 150) : new Scalar(190, 80, 255);
                for (int[] p : e.getValue()) Imgproc.circle(img, new Point(p[0], p[1]), 34, color, 5);
            }
            return Img.de(img);
        } finally {
            img.release();
        }
    }

    private static String ascii(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("[^\\p{ASCII}]", "");
    }
}
