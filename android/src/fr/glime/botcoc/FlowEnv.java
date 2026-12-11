package fr.glime.botcoc;

import org.json.JSONObject;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The phone, as the flow runner sees it: looks for images with the bot's own template matching
 *  (Gabarits.comparer), reads prices and bars with FlowVision, taps and swipes through the accessibility
 *  service. */
final class FlowEnv implements FlowRunner.Env {
    private static final double[] SCALES = {1.0, 0.93, 1.07, 0.86, 1.15, 0.8, 1.25};
    private static final double COLOUR_TOLERANCE = 60;

    private final Tel tel;
    private final File images;
    private final Map<String, Img> cache = new HashMap<>();
    private final Set<String> missing = new HashSet<>();
    private Img last;

    FlowEnv(Tel tel, File imagesFolder) {
        this.tel = tel;
        this.images = imagesFolder;
    }

    private Img template(JSONObject image) {
        if (image == null) return null;
        String kind = image.optString("kind"), ref = image.optString("ref");
        if (kind.equals("none") || ref.isEmpty()) return null;
        String key = kind + ":" + ref;
        if (cache.containsKey(key)) return cache.get(key);
        File f = kind.equals("builtin") ? new File(Config.templates(), ref + ".png") : new File(images, new File(ref).getName());
        Img img = f.isFile() ? Img.lire(f, true) : null;
        if (img == null && missing.add(key)) Journal.log("[flow] image file missing or unreadable: " + f.getPath());
        if (img != null) cache.put(key, img);
        return img;
    }

    private Img capture() {
        Img full = tel.capture().img();
        if (full.c != 3) throw new IllegalStateException("capture is not a colour image");
        last = full;
        return full;
    }

    @Override
    public List<double[]> find(JSONObject image, double[] zone, double match) {
        List<double[]> out = new ArrayList<>();
        Img tpl = template(image);
        Img full = capture();
        if (tpl == null) return out;
        int srcH = image.optInt("srcH", 0);
        double hint = srcH > 0 ? (double) full.h / srcH : 1.0;
        int x0 = (int) (full.w * zone[0] / 100), y0 = (int) (full.h * zone[1] / 100);
        int x1 = (int) (full.w * zone[2] / 100), y1 = (int) (full.h * zone[3] / 100);
        Img sub = full.crop(x0, y0, x1, y1);
        if (sub.vide()) return out;
        double red = sub.w > 700 ? 0.5 : 1.0;                    // half resolution on wide zones, like the bot
        Img g = sub.gris();
        if (red != 1.0) g = g.facteur(red, Imgproc.INTER_AREA);
        Img tg = tpl.gris();
        double bestE = -1, bestScore = -1;
        for (double k : SCALES) {
            double e = hint * k * red;
            List<double[]> r = Gabarits.comparer(g, tg, e, 1);
            if (!r.isEmpty() && r.get(0)[0] > bestScore) {
                bestScore = r.get(0)[0];
                bestE = e;
            }
        }
        if (bestE < 0 || bestScore < match) return out;
        double[] colour = tpl.moyenne();
        for (double[] p : Gabarits.comparer(g, tg, bestE, 12)) {
            if (p[0] < match) break;
            int X = (int) (p[1] / red) + x0, Y = (int) (p[2] / red) + y0, W = (int) (p[3] / red), H = (int) (p[4] / red);
            Img area = full.crop(X, Y, X + W, Y + H);
            if (!area.vide()) {
                double[] m = area.moyenne();
                double d = 0;
                for (int k = 0; k < 3; k++) d = Math.max(d, Math.abs(m[k] - colour[k]));
                if (d > COLOUR_TOLERANCE) continue;               // same shape, other colours (gold coin vs elixir drop)
            }
            out.add(new double[]{X, Y, W, H, p[0]});
        }
        return out;
    }

    @Override
    public double[] price(int x0, int y0, int x1, int y1) {
        if (last == null) return new double[]{0, 0, -1};
        return FlowVision.price(last.p, last.w, last.h, x0, y0, x1, y1);
    }

    @Override
    public double brightShare(int x0, int y0, int x1, int y1, int level) {
        if (last == null) return 0;
        return FlowVision.brightShare(last.p, last.w, last.h, x0, y0, x1, y1, level);
    }

    private double[] hudIcon(String resource) {
        String ref = resource.equals("gold") ? "flows/hud_coin" : resource.equals("elixir") ? "flows/hud_drop" : null;
        if (ref == null) return null;
        try {
            JSONObject im = new JSONObject().put("kind", "builtin").put("ref", ref).put("srcH", 592);
            List<double[]> hits = find(im, new double[]{50, 0, 100, 30}, 0.72);
            return hits.isEmpty() ? null : hits.get(0);
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    /** The number written left of the icon of a resource bar (white digits, right-aligned), or -1. */
    private long hudAmount(Img shot, double[] h) {
        Img roi = shot.crop((int) (h[0] - 5.2 * h[2]), (int) h[1], (int) h[0], (int) (h[1] + h[3]));
        Long v = Chiffres.lireNombreDroite(roi, 0.55 * h[3], 165);
        return v == null ? -1 : v;
    }

    /** True when the beige panel that opens under a bar is on the screen: about 47 % of the strip under the bar is
     *  beige with the pop-up open, 0 without it. */
    private boolean panelOpen(Img shot, double[] h) {
        Img roi = shot.crop((int) (h[0] - 5.2 * h[2]), (int) (h[1] + 0.6 * h[3]), (int) h[0], (int) (h[1] + 1.85 * h[3]));
        if (roi.vide()) return false;
        Img hsv = roi.hsv();
        int beige = 0, n = roi.w * roi.h;
        for (int i = 0; i < n; i++) {
            int hue = hsv.p[i * 3] & 0xff, sat = hsv.p[i * 3 + 1] & 0xff, val = hsv.p[i * 3 + 2] & 0xff;
            if (hue >= 12 && hue <= 28 && sat >= 15 && sat <= 95 && val >= 190 && val <= 235) beige++;
        }
        return beige >= 0.25 * n;
    }

    /** The "Max" line of the pop-up that opens under a bar when it is tapped: white digits on a beige panel; -1 if
     *  the panel is not open (what is written there is then another line, the elixir bar for instance). */
    private long popupMax(Img shot, double[] h) {
        if (!panelOpen(shot, h)) return -1;
        Img roi = shot.crop((int) (h[0] - 5.2 * h[2]), (int) (h[1] + 0.6 * h[3]), (int) h[0], (int) (h[1] + 1.85 * h[3]));
        Long v = Chiffres.lireNombreDroite(roi, 0.55 * h[3], 238);
        return v == null ? -1 : v;
    }

    /** Waits for a panel left open by an earlier tap to go away by itself (a few seconds); taps the bar once if it stays. */
    private Img closePanel(double[] h) {
        Img shot = last;
        for (int i = 0; i < 3 && panelOpen(shot, h); i++) {
            tel.dormir(1.0);
            shot = capture();
        }
        if (panelOpen(shot, h)) {
            tap((int) (h[0] - 2.0 * h[2]), (int) (h[1] + h[3] / 2));
            tel.dormir(0.7);
            shot = capture();
        }
        return shot;
    }

    @Override
    public long balance(String resource) {
        double[] h = hudIcon(resource);
        return h == null ? -1 : hudAmount(last, h);
    }

    @Override
    public long[] storage(String resource) {
        double[] h = hudIcon(resource);
        if (h == null) return null;
        if (panelOpen(last, h)) {                    // the panel of the other bar still covers the amount
            closePanel(h);
            h = hudIcon(resource);
            if (h == null) return null;
        }
        long amount = hudAmount(last, h);
        if (amount < 0) return null;
        tap((int) (h[0] - 2.0 * h[2]), (int) (h[1] + h[3] / 2));        // the bar opens a small panel: Max, production, treasury
        tel.dormir(0.9);
        long max = popupMax(capture(), h);
        closePanel(h);
        if (max < amount) return null;                                   // misread (the amount cannot be above the capacity)
        return new long[]{amount, max};
    }

    /** Where the build list keeps the price of a row, as fractions of the screen (the list sits at the right edge). */
    private static final double PRICE_X0 = 0.80, ICON_X0 = 0.94, ICON_X1 = 0.975, PRICE_DY0 = 0.012, PRICE_DY1 = 0.058;

    @Override
    public double[] rowCost(double[] row) {
        Img shot = last;
        if (shot == null) return null;
        int cy = (int) (row[1] + row[3] / 2);
        int y0 = cy + (int) (PRICE_DY0 * shot.h), y1 = cy + (int) (PRICE_DY1 * shot.h);
        int ix0 = (int) (ICON_X0 * shot.w), ix1 = (int) (ICON_X1 * shot.w);
        int gold = 0, elixir = 0, left = Integer.MAX_VALUE;
        for (int y = Math.max(0, y0); y < Math.min(shot.h, y1); y++) {
            for (int x = ix0; x < Math.min(shot.w, ix1); x++) {
                int i = (y * shot.w + x) * 3, b = shot.p[i] & 0xff, g = shot.p[i + 1] & 0xff, r = shot.p[i + 2] & 0xff;
                if (r >= 200 && g >= 150 && b <= 90) {
                    gold++;
                    left = Math.min(left, x);
                } else if (r >= 150 && b >= 150 && g <= 120 && r - g >= 50) {
                    elixir++;
                    left = Math.min(left, x);
                }
            }
        }
        int min = Math.max(6, (int) (0.00002 * shot.w * shot.h));
        int currency = gold >= min && gold > elixir ? 1 : elixir >= min && elixir > gold ? 2 : 0;
        int px1 = left == Integer.MAX_VALUE ? ix0 : Math.max(ix0 - (int) (0.01 * shot.w), left - 2);
        Img roi = shot.crop((int) (PRICE_X0 * shot.w), y0, Math.min(px1, ix0), y1);
        Long cost = Chiffres.lireNombreDroite(roi, 0.8 * row[3], 165);
        return cost == null ? null : new double[]{cost, currency};
    }

    @Override
    public byte[] rowImage(double[] row) {
        Img shot = last;
        if (shot == null) return new byte[0];
        int cy = (int) (row[1] + row[3] / 2);
        Img g = shot.crop((int) (0.76 * shot.w), cy - (int) (0.03 * shot.h), (int) (0.975 * shot.w), cy + (int) (0.06 * shot.h))
                .gris().redim(40, 10, Imgproc.INTER_AREA);
        return g.p;
    }

    @Override
    public void tap(int x, int y) { tel.toucher(new int[]{x, y}); }

    @Override
    public boolean swipe(double x1, double y1, double x2, double y2, int ms, double[] zone) {
        Img before = capture();
        tel.glisser(x1, y1, x2, y2, ms, 350);
        tel.dormir(0.5);
        Img after = capture();
        return differ(before, after, zone);
    }

    /** True when the zone looks different on the two captures. */
    private static boolean differ(Img a, Img b, double[] zone) {
        int x0 = (int) (a.w * zone[0] / 100), y0 = (int) (a.h * zone[1] / 100), x1 = (int) (a.w * zone[2] / 100), y1 = (int) (a.h * zone[3] / 100);
        Img ga = a.crop(x0, y0, x1, y1).gris().redim(48, 48, Imgproc.INTER_AREA);
        Img gb = b.crop(x0, y0, x1, y1).gris().redim(48, 48, Imgproc.INTER_AREA);
        long sum = 0;
        for (int i = 0; i < ga.p.length; i++) sum += Math.abs((ga.p[i] & 0xff) - (gb.p[i] & 0xff));
        return (double) sum / ga.p.length > 2.5;
    }

    @Override
    public void back() { tel.retour(); }

    @Override
    public int[] size() { return tel.taille(); }

    @Override
    public void sleep(double seconds) { tel.dormir(seconds); }

    @Override
    public double now() { return Tel.maintenant(); }

    @Override
    public void log(String line) { Journal.log(line); }
}
