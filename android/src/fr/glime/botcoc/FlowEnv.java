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

    /** Read the visible balance from the top-right HUD using the game's own digit templates. */
    @Override
    public long resourceAmount(String resource) {
        Img full = capture();
        int w = full.w, h = full.h;
        double y0, y1;
        if (resource.equals("gold")) { y0 = 0.025; y1 = 0.075; }
        else if (resource.equals("elixir")) { y0 = 0.095; y1 = 0.145; }
        else return -1;
        Img roi = full.crop((int)(0.78*w), (int)(y0*h), (int)(0.945*w), (int)(y1*h));
        Long value = Chiffres.lireNombre(roi, 0.032*h);
        return value == null ? -1 : value;
    }

    /** Tap the resource bar, compare the visible balance with the popup's Max value,
     *  then dismiss the popup so the next resource can be checked independently. */
    @Override
    public boolean storageFull(String resource) {
        if (!resource.equals("gold") && !resource.equals("elixir")) return false;
        Img before = capture();
        int w = before.w, h = before.h;
        double ay0 = resource.equals("gold") ? 0.025 : 0.095;
        double ay1 = resource.equals("gold") ? 0.075 : 0.145;
        Img balanceRoi = before.crop((int)(0.78*w), (int)(ay0*h), (int)(0.945*w), (int)(ay1*h));
        Long balance = Chiffres.lireNombre(balanceRoi, 0.032*h);
        if (balance == null) {
            Journal.log("[flow] " + resource + " balance unreadable; storage is not assumed full");
            return false;
        }

        // The resource bars are fixed in the HUD. Tapping the bar opens the native
        // information popup containing "Max" and the exact storage capacity.
        int tapX = (int)(w * 0.88);
        int tapY = (int)(h * (resource.equals("gold") ? 0.052 : 0.122));
        tel.toucher(new int[]{tapX, tapY});
        tel.dormir(0.35);
        boolean full = false;
        boolean popupOpened = false;
        try {
            Img popup = capture();
            // Confirm that the tap actually opened a popup before attempting to close it.
            // This avoids toggling the popup open when a HUD tap was missed.
            popupOpened = differ(before, popup, new double[]{70, 8, 96, 35});
            double py0 = resource.equals("gold") ? 0.080 : 0.150;
            double py1 = resource.equals("gold") ? 0.132 : 0.205;
            Img maxRoi = popup.crop((int)(w * 0.80), (int)(py0*h), (int)(w * 0.945), (int)(py1*h));
            Long maximum = Chiffres.lireNombre(maxRoi, 0.032*h);
            if (maximum == null || maximum <= 0) {
                Journal.log("[flow] " + resource + " storage maximum unreadable; storage is not assumed full");
            } else {
                Journal.log("[flow] " + resource + " storage: " + balance + " / " + maximum);
                full = balance.longValue() == maximum.longValue();
            }
        } finally {
            // Toggle the same HUD bar to dismiss its popup. This is necessary before
            // opening the other resource's popup; otherwise the first popup can cover
            // the second resource's balance and tap target. Only toggle when a visible
            // popup was detected, so a missed opening tap is not repeated accidentally.
            if (popupOpened) {
                tel.toucher(new int[]{tapX, tapY});
                tel.dormir(0.25);
            }
        }
        return full;
    }

    /** Read a number from the last screen capture (used for a wall's displayed price). */
    @Override
    public long amount(int x0, int y0, int x1, int y1, double textHeight) {
        if (last == null) return -1;
        int a = Math.max(0, Math.min(last.w, x0));
        int b = Math.max(0, Math.min(last.h, y0));
        int c = Math.max(a, Math.min(last.w, x1));
        int d = Math.max(b, Math.min(last.h, y1));
        Img roi = last.crop(a, b, c, d);
        Long value = Chiffres.lireNombre(roi, textHeight);
        return value == null ? -1 : value;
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
