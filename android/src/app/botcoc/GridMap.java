package app.botcoc;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** La carte vue dans les deux positions fixes de la caméra (dézoom maximal, en butée). Une case
 *  (i, j) : i va du bord haut-droite (i0) au bord bas-gauche (i1), j du bord haut-gauche (j0) au
 *  bord bas-droite (j1). En vue haut : point = sommet + i·(-a, b) + j·(a, b) ; la vue bas est la
 *  vue haut décalée. Bords gardés dans templates/carte.json. */
final class GridMap {
    static final String[] KEYS = {"i0", "j0", "i1", "j1"};

    static String edgeName(String key) {
        switch (key) {
            case "i0": return "top-right";
            case "j0": return "top-left";
            case "i1": return "bottom-left";
            default: return "bottom-right";
        }
    }

    final int w, h;
    final double kx, ky;
    double[] refScreen = {2340, 1080};
    double[] apex = {1170.0, 115.0};
    double[] cell = {21.2, 15.84};
    double[] phase = {0.0, 0.43};
    double[] bottomOffset = {-70.0, -614.0};
    final JSONObject edges = new JSONObject();
    final JSONObject foundFlags = new JSONObject();
    final List<double[]> measuredOffsets = new ArrayList<>();
    double[] offset;
    private JSONObject raw = new JSONObject();

    private static File dataFile() { return new File(Config.templates(), "carte.json"); }

    private static double[] array(JSONArray a, double[] fallback) {
        if (a == null || a.length() < 2) return fallback;
        return new double[]{a.optDouble(0, fallback[0]), a.optDouble(1, fallback[1])};
    }

    GridMap(int w, int h) {
        this.w = w;
        this.h = h;
        try {
            edges.put("i0", -1.5).put("j0", -2.07).put("i1", 42.5).put("j1", 41.93);
            for (String k : KEYS) foundFlags.put(k, false);
        } catch (Exception ignored) {
        }
        File f = dataFile();
        if (f.isFile()) {
            try {
                JSONObject lu = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                raw = lu;
                refScreen = array(lu.optJSONArray("ecran"), refScreen);
                apex = array(lu.optJSONArray("sommet"), apex);
                cell = array(lu.optJSONArray("case"), cell);
                phase = array(lu.optJSONArray("phase"), phase);
                bottomOffset = array(lu.optJSONArray("decalage_bas"), bottomOffset);
                JSONObject b = lu.optJSONObject("bords");
                if (b != null) for (Iterator<String> it = b.keys(); it.hasNext(); ) {
                    String k = it.next();
                    edges.put(k, b.getDouble(k));
                }
                JSONObject t = lu.optJSONObject("trouves");
                if (t != null) for (Iterator<String> it = t.keys(); it.hasNext(); ) {
                    String k = it.next();
                    foundFlags.put(k, t.getBoolean(k));
                }
                JSONArray m = lu.optJSONArray("decalages_mesures");
                if (m != null) for (int i = 0; i < m.length(); i++) {
                    JSONArray p = m.getJSONArray(i);
                    measuredOffsets.add(new double[]{p.getDouble(0), p.getDouble(1)});
                }
            } catch (Exception e) {
                BotLog.log("  templates/carte.json unreadable: starting again from the measured values");
            }
        }
        kx = w / refScreen[0];
        ky = h / refScreen[1];
        offset = bottomOffset.clone();
    }

    double edge(String key) { return edges.optDouble(key); }

    boolean found(String key) { return foundFlags.optBoolean(key); }

    void saveImage() {
        try {
            JSONObject d = raw;
            d.put("ecran", new JSONArray(refScreen));
            d.put("sommet", new JSONArray(apex));
            d.put("case", new JSONArray(cell));
            d.put("phase", new JSONArray(phase));
            d.put("decalage_bas", new JSONArray(bottomOffset));
            d.put("bords", edges);
            d.put("trouves", foundFlags);
            JSONArray m = new JSONArray();
            for (double[] p : measuredOffsets) m.put(new JSONArray(p));
            d.put("decalages_mesures", m);
            Files.write(dataFile().toPath(), d.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    /** Une mesure de la vue bas : utilisée pour ce combat, et gardée (les 9 dernières) pour que
     *  la position habituelle soit leur médiane. */
    void noteOffset(double[] measure) {
        offset = new double[]{Math.round(measure[0] * 10) / 10.0, Math.round(measure[1] * 10) / 10.0};
        while (measuredOffsets.size() > 8) measuredOffsets.remove(0);
        measuredOffsets.add(offset.clone());
        double[] xs = new double[measuredOffsets.size()], ys = new double[measuredOffsets.size()];
        for (int i = 0; i < xs.length; i++) {
            xs[i] = measuredOffsets.get(i)[0];
            ys[i] = measuredOffsets.get(i)[1];
        }
        bottomOffset = new double[]{Img.median(xs), Img.median(ys)};
        saveImage();
    }

    double[] screen(String cameraView, double i, double j) {
        double a = cell[0], b = cell[1];
        double x = apex[0] - a * i + a * j, y = apex[1] + b * i + b * j;
        if (cameraView.equals("bas")) {
            x += offset[0];
            y += offset[1];
        }
        return new double[]{x * kx, y * ky};
    }

    boolean free(List<double[]> zones, double x, double y) {
        if (!(0.01 * w < x && x < 0.99 * w && 0 < y && y < h)) return false;
        for (double[] z : zones) if (z[0] <= x && x <= z[2] && z[1] <= y && y <= z[3]) return false;
        return true;
    }

    double[] center() {
        return new double[]{(edge("i0") + edge("i1")) / 2, (edge("j0") + edge("j1")) / 2};
    }

    static List<Double> stepsOf(double begin, double end, double step) {
        int n = (int) Math.floor((end - begin) / step + 1e-9) + 1;
        List<Double> r = new ArrayList<>();
        for (int k = 0; k < Math.max(0, n); k++) r.add(begin + k * step);
        return r;
    }

    /** Cases le long des deux bords visibles dans cette vue, à « retrait » cases du bord. */
    List<double[]> rowIndex(String cameraView, double inset) {
        List<double[]> cells = new ArrayList<>();
        if (cameraView.equals("haut")) {
            double j = edge("j0") + inset;
            for (double i : stepsOf(edge("i1") - 0.5, edge("i0") + inset, -1)) cells.add(new double[]{i, j});
            double i = edge("i0") + inset;
            for (double jj : stepsOf(edge("j0") + inset + 1, edge("j1") - 0.5, 1)) cells.add(new double[]{i, jj});
        } else {
            double i = edge("i1") - inset;
            for (double jj : stepsOf(edge("j0") + 0.5, edge("j1") - inset, 1)) cells.add(new double[]{i, jj});
            double j = edge("j1") - inset;
            for (double ii : stepsOf(edge("i1") - inset - 1, edge("i0") + 0.5, -1)) cells.add(new double[]{ii, j});
        }
        return cells;
    }

    /** Points d'écran de la rangée du bord, hors boutons et affichages. */
    List<int[]> path(String cameraView, List<double[]> zones, double inset) {
        List<int[]> points = new ArrayList<>();
        for (double[] c : rowIndex(cameraView, inset)) {
            double[] p = screen(cameraView, c[0], c[1]);
            if (free(zones, p[0], p[1])) points.add(new int[]{Img.roundShape(p[0]), Img.roundShape(p[1])});
        }
        return points;
    }

    /** Cases à essayer pour trouver un bord, de l'extérieur de la carte vers l'intérieur. */
    List<double[]> probes(String key, int position) {
        double pi = phase[0], pj = phase[1];
        List<double[]> r = new ArrayList<>();
        switch (key) {
            case "i0": for (int k = -4; k < 2; k++) r.add(new double[]{pi + k, pj + position}); break;
            case "j0": for (int k = -4; k < 2; k++) r.add(new double[]{pi + position, pj + k}); break;
            case "i1": for (int k = 46; k > 40; k--) r.add(new double[]{pi + k, pj + position}); break;
            default: for (int k = 46; k > 40; k--) r.add(new double[]{pi + position, pj + k}); break;
        }
        return r;
    }

    /** La première case acceptée (en venant de l'extérieur) est la rangée du bord. */
    void setEdge(String key, double[] cell) {
        try {
            double value = key.charAt(0) == 'i' ? cell[0] : cell[1];
            edges.put(key, key.endsWith("0") ? value - 0.5 : value + 0.5);
            foundFlags.put(key, true);
            for (String[] pair : new String[][]{{"i0", "i1"}, {"j0", "j1"}}) {
                String a0 = pair[0], a1 = pair[1];
                if (found(a0) && found(a1)) {
                    if (edge(a1) - edge(a0) < 43.5) {
                        double b0 = edge(a0), b1 = edge(a1);
                        edges.put(a0, Math.min(b0, b1 - 44));
                        edges.put(a1, Math.max(b1, b0 + 44));
                    }
                } else if (found(a0)) {
                    edges.put(a1, edge(a0) + 44);
                } else if (found(a1)) {
                    edges.put(a0, edge(a1) - 44);
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Un bord trouvé donne le bord opposé (44 cases plus loin). True si tout est connu. */
    boolean completeEdges() {
        try {
            for (String[] pair : new String[][]{{"i0", "i1"}, {"j0", "j1"}}) {
                if (found(pair[0]) || found(pair[1])) {
                    foundFlags.put(pair[0], true);
                    foundFlags.put(pair[1], true);
                }
            }
        } catch (Exception ignored) {
        }
        for (String k : KEYS) if (!found(k)) return false;
        return true;
    }
}
