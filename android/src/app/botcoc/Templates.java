package app.botcoc;

import org.json.JSONArray;
import org.json.JSONObject;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Reconnaissance des boutons (templates/*.png), comme locateCenterOnScreen. La taille et la
 *  place de chaque bouton trouvé sont retenues dans templates/boutons.json. */
final class Templates {
    private Templates() {}

    private static final class Model {
        final Img gray;
        final double[] color;
        final double contrast;
        final long dimension;

        Model(Img gray, double[] color, double contrast, long dimension) {
            this.gray = gray;
            this.color = color;
            this.contrast = contrast;
            this.dimension = dimension;
        }
    }

    private static final Map<String, Model> models = new HashMap<>();
    private static final Map<String, Boolean> absentOnes = new HashMap<>();
    private static final Map<String, Double> knownScale = new HashMap<>();
    private static final Map<String, int[]> knownZone = new HashMap<>();
    private static final Map<String, Double> lastSearch = new HashMap<>();
    private static final Map<String, Double> lastComplete = new HashMap<>();
    private static final Map<String, Double> lastAll = new HashMap<>();
    private static boolean memoLoaded = false;
    private static List<String> popups;

    static synchronized void forget() {
        models.clear();
        absentOnes.clear();
        knownScale.clear();
        knownZone.clear();
        lastSearch.clear();
        lastComplete.clear();
        lastAll.clear();
        memoLoaded = false;
        popups = null;
    }

    /** Le fichier de ce bouton vient d'être refait : ce qui en était retenu est oublié. */
    static synchronized void forget(String name) {
        models.remove(name);
        absentOnes.remove(name);
        knownScale.remove(name);
        knownZone.remove(name);
        lastSearch.remove(name);
        lastComplete.remove(name);
        lastAll.remove(name);
    }

    /** La prochaine recherche de ce bouton se fera sur tout l'écran, pas seulement à sa place. */
    static synchronized void everywhere(String name) { lastSearch.remove(name); }

    private static File dataFile(String name) { return new File(Config.templates(), name + ".png"); }

    private static File memo() { return new File(Config.templates(), "boutons.json"); }

    private static synchronized Model load(String name) {
        if (models.containsKey(name)) return models.get(name);
        if (absentOnes.containsKey(name)) return null;
        File f = dataFile(name);
        Img img = Img.read(f, true);
        if (img == null) {
            absentOnes.put(name, true);
            return null;
        }
        Img gray = img.gray().factor(Config.DOWNSCALE, Imgproc.INTER_AREA);
        Model m = new Model(gray, img.average(), img.stdDev(), f.length());
        models.put(name, m);
        return m;
    }

    static boolean exists(String name) { return load(name) != null; }

    /** On sait déjà où se trouve ce bouton (vu lors d'une session précédente). */
    static synchronized boolean known(String name) {
        loadMemo();
        return knownZone.containsKey(name);
    }

    /** Reprend la taille et la place des boutons des sessions précédentes (le fichier du PC
     *  marche aussi : seule la taille du template doit correspondre). */
    private static synchronized void loadMemo() {
        if (memoLoaded) return;
        memoLoaded = true;
        try {
            JSONObject d = new JSONObject(new String(Files.readAllBytes(memo().toPath()), StandardCharsets.UTF_8));
            if (d.optDouble("reduction", -1) != Config.DOWNSCALE) return;
            JSONObject b = d.getJSONObject("boutons");
            for (java.util.Iterator<String> it = b.keys(); it.hasNext(); ) {
                String name = it.next();
                JSONObject v = b.getJSONObject(name);
                JSONArray sig = v.optJSONArray("fichier");
                File f = dataFile(name);
                if (sig == null || !f.isFile() || sig.getLong(0) != f.length()) continue;
                JSONArray z = v.getJSONArray("zone");
                knownScale.putIfAbsent(name, v.getDouble("echelle"));
                knownZone.putIfAbsent(name, new int[]{z.getInt(0), z.getInt(1), z.getInt(2), z.getInt(3)});
            }
        } catch (Exception ignored) {
        }
    }

    private static synchronized void remember(String name, double e, int[] zone) {
        int[] old = knownZone.get(name);
        knownScale.put(name, e);
        knownZone.put(name, zone.clone());
        if (old != null) {
            int gap = 0;
            for (int i = 0; i < 4; i++) gap = Math.max(gap, Math.abs(old[i] - zone[i]));
            if (gap <= 3) return;
        }
        try {
            JSONObject buttons = new JSONObject();
            for (Map.Entry<String, int[]> z : new TreeMap<>(knownZone).entrySet()) {
                String n = z.getKey();
                if (!knownScale.containsKey(n)) continue;
                JSONObject v = new JSONObject();
                v.put("echelle", knownScale.get(n));
                v.put("zone", new JSONArray(Arrays.stream(z.getValue()).boxed().toArray()));
                File f = dataFile(n);
                v.put("fichier", new JSONArray(new long[]{f.length(), f.lastModified() / 1000}));
                buttons.put(n, v);
            }
            JSONObject d = new JSONObject();
            d.put("reduction", Config.DOWNSCALE);
            d.put("boutons", buttons);
            Files.write(memo().toPath(), d.toString(1).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    /** Contrôle après la recherche en gris : même couleur moyenne et même contraste. */
    private static boolean resembles(Screen screen, String name, int[] box) {
        Model m = load(name);
        int x = box[0], y = box[1], w = box[2], h = box[3];
        Img zone = screen.zone(Math.max(0, x), Math.max(0, y), x + w, y + h);
        if (zone.empty()) return false;
        double[] avg = zone.average();
        double gap = 0;
        for (int k = 0; k < 3; k++) gap = Math.max(gap, Math.abs(avg[k] - m.color[k]));
        return gap < 40 && zone.stdDev() > 0.5 * m.contrast;
    }

    static synchronized List<String> popups() {
        if (popups == null) {
            popups = new ArrayList<>();
            File[] fs = new File(Config.templates(), "popups").listFiles();
            if (fs != null) {
                Arrays.sort(fs);
                for (File f : fs) {
                    if (f.getName().endsWith(".png")) popups.add("popups/" + f.getName().substring(0, f.getName().length() - 4));
                }
            }
        }
        return popups;
    }

    /** matchTemplate du template à l'échelle e : les `pics` meilleurs emplacements
     *  {score, x, y, largeur, hauteur} (en demi-résolution), du plus fort au plus faible. */
    private static List<double[]> compare(Img gray, Img tpl, double e, int peaks) {
        List<double[]> output = new ArrayList<>();
        Mat g = gray.mat(), t0 = tpl.mat(), t = t0, res = new Mat();
        try {
            if (e != 1.0) {
                t = new Mat();
                Imgproc.resize(t0, t, new Size(0, 0), e, e, e < 1 ? Imgproc.INTER_AREA : Imgproc.INTER_LINEAR);
            }
            int th = t.rows(), tw = t.cols();
            if (Math.min(th, tw) < 6 || th > g.rows() || tw > g.cols()) return output;
            Imgproc.matchTemplate(g, t, res, Imgproc.TM_CCOEFF_NORMED);
            for (int i = 0; i < peaks; i++) {
                Core.MinMaxLocResult r = Core.minMaxLoc(res);
                int x = (int) r.maxLoc.x, y = (int) r.maxLoc.y;
                output.add(new double[]{r.maxVal, x, y, tw, th, e});
                Imgproc.rectangle(res, new Point(x - tw / 2, y - th / 2), new Point(x + tw / 2, y + th / 2),
                        new Scalar(-1.0), -1);
            }
            return output;
        } finally {
            g.release();
            t0.release();
            if (t != t0) t.release();
            res.release();
        }
    }

    /** Même résultat que comparer() sur tout l'écran, ~5 fois plus vite : premier passage au
     *  quart de la résolution, puis le score exact en demi-résolution autour des meilleurs
     *  endroits seulement. */
    private static List<double[]> compareFast(Screen screen, Img tpl, double e, int peaks) {
        Img g = screen.gray();
        Mat t0 = tpl.mat(), t = new Mat(), t4 = new Mat(), res = new Mat(), g4 = null;
        try {
            if (e != 1.0) Imgproc.resize(t0, t, new Size(0, 0), e, e, e < 1 ? Imgproc.INTER_AREA : Imgproc.INTER_LINEAR);
            else t0.copyTo(t);
            int th = t.rows(), tw = t.cols();
            if (Math.min(th, tw) < 6 || th > g.h || tw > g.w) return new ArrayList<>();
            if (Math.min(th, tw) < 20) return compare(g, tpl, e, peaks);
            Imgproc.resize(t, t4, new Size(0, 0), 0.5, 0.5, Imgproc.INTER_AREA);
            g4 = screen.gray4().mat();
            if (t4.rows() > g4.rows() || t4.cols() > g4.cols()) return compare(g, tpl, e, peaks);
            Imgproc.matchTemplate(g4, t4, res, Imgproc.TM_CCOEFF_NORMED);
            int tw4 = t4.cols(), th4 = t4.rows(), m = 5;
            List<double[]> output = new ArrayList<>();
            for (int i = 0; i < peaks + 1; i++) {
                Core.MinMaxLocResult r = Core.minMaxLoc(res);
                int x4 = (int) r.maxLoc.x, y4 = (int) r.maxLoc.y;
                Imgproc.rectangle(res, new Point(x4 - tw4 / 2, y4 - th4 / 2), new Point(x4 + tw4 / 2, y4 + th4 / 2),
                        new Scalar(-1.0), -1);
                int xa = Math.max(0, 2 * x4 - m), ya = Math.max(0, 2 * y4 - m);
                Img win = g.crop(xa, ya, Math.min(g.w, 2 * x4 + tw + m), Math.min(g.h, 2 * y4 + th + m));
                if (win.w < tw || win.h < th) continue;
                Mat mf = win.mat(), rf = new Mat();
                try {
                    Imgproc.matchTemplate(mf, t, rf, Imgproc.TM_CCOEFF_NORMED);
                    Core.MinMaxLocResult r2 = Core.minMaxLoc(rf);
                    output.add(new double[]{r2.maxVal, xa + r2.maxLoc.x, ya + r2.maxLoc.y, tw, th, e});
                } finally {
                    mf.release();
                    rf.release();
                }
            }
            output.sort((a, b) -> Double.compare(b[0], a[0]));
            List<double[]> distinctOnes = new ArrayList<>();
            for (double[] c : output) {
                boolean double_ = false;
                for (double[] d : distinctOnes) {
                    if (Math.abs(c[1] - d[1]) < tw / 2.0 && Math.abs(c[2] - d[2]) < th / 2.0) double_ = true;
                }
                if (!double_ && distinctOnes.size() < peaks) distinctOnes.add(c);
            }
            return distinctOnes;
        } finally {
            t0.release();
            t.release();
            t4.release();
            res.release();
            if (g4 != null) g4.release();
        }
    }

    private static Found found(String name, double score, double x, double y, double tw, double th) {
        double k = 1 / Config.DOWNSCALE;
        return new Found(name, (int) ((x + tw / 2) * k), (int) ((y + th / 2) * k),
                new int[]{(int) (x * k), (int) (y * k), (int) (tw * k), (int) (th * k)}, score);
    }

    static double threshold(String name) {
        // Lower threshold specifically for the English Find a Match button.
        if ("trouver_partie".equals(name)) return 0.65;
        return name.startsWith("popups/") ? Config.POPUP_THRESHOLD : Config.THRESHOLD;
    }

    /** Meilleure correspondance d'un template (null si pas de fichier), même sous le seuil.
     *  D'abord là où le bouton était la dernière fois, puis tout l'écran, à plusieurs tailles
     *  tant que la bonne n'est pas connue. */
    static Found search(Screen screen, String name) {
        Model m = load(name);
        if (m == null) return null;
        loadMemo();
        Img tpl = m.gray, g = screen.gray();
        double threshold = threshold(name);
        Found near = null;
        int[] knownOne;
        Double knownE;
        synchronized (Templates.class) {
            knownOne = knownZone.get(name);
            knownE = knownScale.get(name);
        }
        if (knownOne != null && knownE != null) {
            int x = knownOne[0], y = knownOne[1], tw = knownOne[2], th = knownOne[3];
            int mx = tw / 2 + 4, my = th / 2 + 4;
            int xa = Math.max(0, x - mx), ya = Math.max(0, y - my);
            for (double[] r : compare(g.crop(xa, ya, x + tw + mx, y + th + my), tpl, knownE, 1)) {
                Found t = found(name, r[0], r[1] + xa, r[2] + ya, r[3], r[4]);
                if (t.score >= threshold) {
                    t.valid = resembles(screen, name, t.box);
                    if (t.valid) {
                        remember(name, knownE, new int[]{(int) r[1] + xa, (int) r[2] + ya, (int) r[3], (int) r[4]});
                        return t;
                    }
                }
                near = t;
            }
        }
        double now = Phone.now();
        List<Double> scales = new ArrayList<>();
        synchronized (Templates.class) {
            double last = lastSearch.getOrDefault(name, -99.0);
            if (now - last < 3.0) {
                if (near != null) return near;
                Found nothing = new Found(name, 0, 0, new int[]{0, 0, 0, 0}, 0.0);
                nothing.valid = false;
                return nothing;
            }
            lastSearch.put(name, now);
            if (knownScale.containsKey(name)) {
                // un bouton connu apparaît à sa place (vérifiée à chaque fois, quelques ms) : sur tout
                // l'écran, la taille retenue et la normale toutes les 3 s, les tailles voisines toutes
                // les 15 s (une image prise pendant l'animation d'ouverture d'un menu est 5 % plus
                // grosse), toutes les tailles toutes les 60 s
                double e0 = knownScale.get(name);
                scales.add(e0);
                if (e0 != 1.0) scales.add(1.0);
                if (now - lastAll.getOrDefault(name, -99.0) > 60.0) {
                    lastAll.put(name, now);
                    lastComplete.put(name, now);
                    for (double e : Config.SCALES) if (!scales.contains(e)) scales.add(e);
                } else if (now - lastComplete.getOrDefault(name, -99.0) > 15.0) {
                    lastComplete.put(name, now);
                    for (double d : new double[]{-0.05, -0.025, 0.025, 0.05}) scales.add(e0 + d);
                }
            } else {
                for (double e : Config.SCALES) scales.add(e);
            }
        }
        Found bestOne = null;
        double bestE = 0;
        boolean refined = false;
        boolean withKnown = knownE != null || knownScale.containsKey(name);
        boolean refinable = scales.size() >= Config.SCALES.length;
        boolean first = withKnown;
        while (!scales.isEmpty()) {
            List<Double> batch = new ArrayList<>(first ? scales.subList(0, 1) : scales);
            scales.removeAll(batch);
            first = false;
            List<List<double[]>> results = inParallel(screen, tpl, batch);
            for (int q = 0; q < batch.size(); q++) {
                double e = batch.get(q);
                for (double[] r : results.get(q)) {
                    Found t = found(name, r[0], r[1], r[2], r[3], r[4]);
                    if (t.score >= threshold) {
                        t.valid = resembles(screen, name, t.box);
                        if (t.valid) {
                            remember(name, e, new int[]{(int) r[1], (int) r[2], (int) r[3], (int) r[4]});
                            return t;
                        }
                    }
                    if (bestOne == null || stronger(t, bestOne)) {
                        bestOne = t;
                        bestE = e;
                    }
                }
            }
            if (scales.isEmpty() && refinable && !refined && bestOne != null && bestOne.score >= 0.6) {
                refined = true;
                scales.add(bestE - 0.025);
                scales.add(bestE + 0.025);
                if (withKnown) {
                    scales.add(bestE - 0.05);
                    scales.add(bestE + 0.05);
                }
            }
        }
        return bestOne;
    }

    /** OpenCV ne compare que sur un cœur à la fois : les tailles sont essayées sur 4 cœurs. */
    private static final java.util.concurrent.ExecutorService THREADS = java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "recherche");
        t.setDaemon(true);
        return t;
    });

    private static List<List<double[]>> inParallel(Screen screen, Img tpl, List<Double> scales) {
        screen.gray4();
        List<java.util.concurrent.Future<List<double[]>>> fs = new ArrayList<>();
        for (double e : scales) fs.add(THREADS.submit(() -> compareFast(screen, tpl, e, 3)));
        List<List<double[]>> r = new ArrayList<>();
        try {
            for (java.util.concurrent.Future<List<double[]>> f : fs) r.add(f.get());
        } catch (InterruptedException e) {
            for (java.util.concurrent.Future<List<double[]>> f : fs) f.cancel(false);
            Thread.currentThread().interrupt();
            throw new StopRequest();
        } catch (java.util.concurrent.ExecutionException e) {
            throw new RuntimeException(e.getCause());
        }
        return r;
    }

    private static boolean stronger(Found a, Found b) {
        if (a.valid != b.valid) return a.valid;
        return a.score > b.score;
    }

    /** Le bouton s'il est à l'écran, sinon null. */
    static Found locate(Screen screen, String name) {
        Found t = search(screen, name);
        return t != null && t.valid && t.score >= threshold(name) ? t : null;
    }

    /** Ce qu'il y a à la place habituelle d'un bouton, si ça lui ressemble à moitié sans être
     *  lui : au-dessus du seuil, c'est le même dessin assombri (derrière une fenêtre) ou grisé,
     *  pas un bouton redessiné. null sinon, ou si sa place n'est pas connue. */
    static Found damaged(Screen screen, String name, double floor) {
        Model m = load(name);
        if (m == null) return null;
        loadMemo();
        int[] z;
        double e0;
        synchronized (Templates.class) {
            z = knownZone.get(name);
            if (z == null) return null;
            e0 = knownScale.getOrDefault(name, 1.0);
        }
        int mx = z[2] / 3, my = z[3] / 3;
        int xa = Math.max(0, z[0] - mx), ya = Math.max(0, z[1] - my);
        Img window = screen.gray().crop(xa, ya, z[0] + z[2] + mx, z[1] + z[3] + my);
        double[] bestOne = null;
        for (double k : new double[]{1.0, 0.95, 1.05, 0.9, 1.1}) {
            for (double[] r : compare(window, m.gray, e0 * k, 1)) {
                if (bestOne == null || r[0] > bestOne[0]) bestOne = r;
            }
        }
        if (bestOne == null || bestOne[0] < floor || bestOne[0] >= threshold(name)) return null;
        Found t = found(name, bestOne[0], bestOne[1] + xa, bestOne[2] + ya, bestOne[3], bestOne[4]);
        int[] b = t.box;
        if (screen.zone(b[0], b[1], b[0] + b[2], b[1] + b[3]).stdDev() < 0.3 * m.contrast) return null;
        return t;
    }

    /** Capture en boucle jusqu'à voir l'un des `cibles`. En attendant, touche les popups puis les
     *  boutons `enRoute` (dans cet ordre), une fois l'écran posé (bouton vu deux fois de suite au
     *  même endroit). `patients` : boutons touchés seulement s'ils restent affichés tant de
     *  secondes. Renvoie {écran, bouton trouvé}. */
    static Object[] waitFor(Phone phone, String[] targets, double delay, String[] onTheWay, double step,
                             Map<String, Double> waiters) {
        double end = Phone.now() + delay;
        Map<String, Double> lastTap = new HashMap<>();
        Screen screen = null;
        Map<String, int[]> seenOnes = new HashMap<>();
        Map<String, Double> since = new HashMap<>();
        List<String> repairable = new ArrayList<>(Arrays.asList(targets));
        if (onTheWay != null) repairable.addAll(Arrays.asList(onTheWay));
        double nothingSince = Phone.now(), witnessA = 0, trialAt = 0;
        while (Phone.now() < end) {
            screen = phone.capture();
            for (String name : targets) {
                Found t = locate(screen, name);
                if (t != null) return new Object[]{screen, t};
            }
            if (Chest.open(phone, screen)) continue;       // a chest to open comes first
            Map<String, int[]> newOnes = new HashMap<>();
            List<String> order = new ArrayList<>(popups());
            if (onTheWay != null) order.addAll(Arrays.asList(onTheWay));
            for (String name : order) {
                Found t = locate(screen, name);
                if (t == null) continue;
                newOnes.put(name, new int[]{t.x, t.y});
                if (isSamePlace(seenOnes, name, t, 12) && Phone.now() - lastTap.getOrDefault(name, 0.0) > 2.5) {
                    BotLog.log("  → " + name);
                    phone.touch(t.point());
                    lastTap.put(name, Phone.now());
                }
                break;
            }
            boolean known = !newOnes.isEmpty();
            seenOnes = newOnes;
            if (waiters != null) {
                for (Map.Entry<String, Double> p : waiters.entrySet()) {
                    String name = p.getKey();
                    Found t = locate(screen, name);
                    if (t == null) {
                        since.remove(name);
                    } else {
                        known = true;
                        since.putIfAbsent(name, Phone.now());
                        if (Phone.now() - since.get(name) >= p.getValue()) {
                            BotLog.log("  → " + name + " (displayed for " + Math.round(p.getValue()) + " s)");
                            phone.touch(t.point());
                            lastTap.put(name, Phone.now());
                            since.remove(name);
                        }
                    }
                }
            }
            double now = Phone.now();
            if (known) {
                nothingSince = now;
            } else if (now - nothingSince >= 3 && now >= witnessA) {
                SelfRepair.fix(phone, Arrays.asList(targets), false);
                witnessA = Phone.now() + 3;
            }
            // après un bouton touché, l'écran suivant peut mettre du temps (recherche d'adversaire)
            double tap = -99;
            for (double v : lastTap.values()) tap = Math.max(tap, v);
            if (!known && now - nothingSince >= SelfRepair.after && now >= Math.max(trialAt, tap + 30)) {
                SelfRepair.fix(phone, repairable, true);
                trialAt = Phone.now() + 20;
            }
            phone.nap(step);
        }
        throw new Stuck("'" + String.join(" / ", targets) + "' did not appear within " + Math.round(delay) + " s", screen);
    }

    static Map<String, Double> waiters(String name, double seconds) {
        Map<String, Double> m = new LinkedHashMap<>();
        m.put(name, seconds);
        return m;
    }

    /** Le bouton était-il déjà au même endroit au tour précédent (écran immobile) ? */
    static boolean isSamePlace(Map<String, int[]> seenOnes, String name, Found t, int tolerance) {
        int[] p = seenOnes.get(name);
        return p != null && Math.abs(p[0] - t.x) <= tolerance && Math.abs(p[1] - t.y) <= tolerance;
    }
}
