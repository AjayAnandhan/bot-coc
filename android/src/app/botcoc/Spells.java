package app.botcoc;

import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.Scalar;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** What each spell is for: where it goes and when. A spell is known by the file name of its card
 *  picture in templates/sorts/ (rage.png, lightning.png, foudre.png...).
 *
 *  - Support spells (rage, haste, healing, invisibility, clone) go on the troop groups.
 *  - Every other spell (lightning, earthquake, freeze, poison, jump...) goes on a building. The
 *    bot finds that building by matching the pictures in templates/cibles/<spell>/ (for lightning:
 *    templates/cibles/lightning/air_defense_1.png, air_defense_2.png...). No picture, no target:
 *    the spell is kept and the log says so. */
final class Spells {
    private Spells() {}

    /** Minimum match score for a target picture. */
    static final double TARGET_THRESHOLD = 0.70;

    /** Canonical English name of a spell, from its template name (French or English). */
    static String canonical(String spell) {
        if (spell == null) return "";
        String n = Normalizer.normalize(spell, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
        switch (n) {
            case "lightning": return "lightning";
            case "earthquake": return "earthquake";
            case "freeze": return "freeze";
            case "healing": return "healing";
            case "jump": return "jump";
            case "haste": return "haste";
            case "invisibility": return "invisibility";
            case "clone": return "clone";
            default: return n;
        }
    }

    /** True for the spells that go on the troops, false for the ones that go on a building. */
    static boolean onTroops(String canonical) {
        switch (canonical) {
            case "rage": case "haste": case "healing": case "invisibility": case "clone": return true;
            default: return false;
        }
    }

    /** Seconds after the end of the deployment before the spell is cast. */
    static double delay(String canonical) {
        switch (canonical) {
            case "lightning": return 2.5;       // before the air troops reach the air defenses
            case "earthquake": return 2.5;
            case "rage": case "haste": return 8.0;   // when the troops reach the defenses
            case "healing": return 15.0;             // once the troops are being shot
            case "freeze": return 10.0;
            default: return Config.SPELLS_AFTER;
        }
    }

    /** Seconds during which the same spell is not dropped again on the same troop group. */
    static double duration(String canonical) {
        switch (canonical) {
            case "rage": case "haste": return 14.0;
            case "healing": case "invisibility": return 10.0;
            case "clone": return 18.0;
            default: return 12.0;
        }
    }

    /** Casting priority of the support spells (rage first). */
    static int priority(String canonical) {
        switch (canonical) {
            case "rage": return 0;
            case "healing": return 1;
            case "haste": return 2;
            case "invisibility": return 3;
            case "clone": return 4;
            default: return 9;
        }
    }

    /** How many copies of the spell go on one building before moving to the next one. */
    static int perTarget(String canonical) {
        switch (canonical) {
            case "lightning": return 4;
            default: return 1;
        }
    }

    // ── target pictures ──

    private static final Map<String, List<Img>> models = new HashMap<>();

    private static synchronized List<Img> models(String canonical) {
        List<Img> l = models.get(canonical);
        if (l == null) {
            l = new ArrayList<>();
            File[] fs = new File(new File(Config.templates(), "targets"), canonical).listFiles();
            if (fs != null) {
                Arrays.sort(fs);
                for (File f : fs) {
                    if (!f.getName().endsWith(".png")) continue;
                    Img im = Img.read(f, false);
                    if (im != null && !im.empty()) l.add(im.gray());
                }
            }
            models.put(canonical, l);
        }
        return l;
    }

    static boolean hasTargets(String canonical) { return !models(canonical).isEmpty(); }

    static synchronized void forget() { models.clear(); }

    /** The best places for this spell on the screen: {x, y, score x 100}, best first, at most `max`,
     *  never two on the same building. Empty when no picture matches. */
    static List<int[]> targets(Screen screen, String canonical, int max) {
        List<int[]> foundFlags = new ArrayList<>();
        List<Img> ms = models(canonical);
        if (ms.isEmpty()) return foundFlags;
        Img gray = screen.gray().factor(0.5, Imgproc.INTER_AREA);
        Mat mg = gray.mat();
        try {
            for (Img m : ms) {
                for (double e : new double[]{0.8, 0.9, 1.0, 1.1, 1.25}) {
                    Img t = m.factor(0.5 * e, Imgproc.INTER_AREA);
                    if (t.empty() || t.h >= gray.h || t.w >= gray.w) continue;
                    Mat mt = t.mat(), res = new Mat();
                    try {
                        Imgproc.matchTemplate(mg, mt, res, Imgproc.TM_CCOEFF_NORMED);
                        for (int k = 0; k < max; k++) {
                            Core.MinMaxLocResult r = Core.minMaxLoc(res);
                            if (r.maxVal < TARGET_THRESHOLD) break;
                            int cx = (int) ((r.maxLoc.x + t.w / 2.0) * 2), cy = (int) ((r.maxLoc.y + t.h / 2.0) * 2);
                            foundFlags.add(new int[]{cx, cy, (int) Math.round(r.maxVal * 100)});
                            int dx = Math.max(t.w, 8), dy = Math.max(t.h, 8);
                            Imgproc.rectangle(res, new org.opencv.core.Point(r.maxLoc.x - dx, r.maxLoc.y - dy),
                                    new org.opencv.core.Point(r.maxLoc.x + dx, r.maxLoc.y + dy), new Scalar(-1), -1);
                        }
                    } finally {
                        mt.release();
                        res.release();
                    }
                }
            }
        } finally {
            mg.release();
        }
        foundFlags.sort((a, b) -> Integer.compare(b[2], a[2]));
        List<int[]> uniqueOnes = new ArrayList<>();
        for (int[] p : foundFlags) {
            boolean duplicate = false;
            for (int[] q : uniqueOnes) if (Math.hypot(p[0] - q[0], p[1] - q[1]) < 0.06 * screen.h) duplicate = true;
            if (!duplicate) uniqueOnes.add(p);
            if (uniqueOnes.size() >= max) break;
        }
        return uniqueOnes;
    }
}
