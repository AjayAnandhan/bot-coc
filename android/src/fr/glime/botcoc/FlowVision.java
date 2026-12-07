package fr.glime.botcoc;

/** Pixel reading for the flows, on a BGR byte array (Img.p). No Android or OpenCV code, so it is tested
 *  on a plain JVM with real frames of the game.
 *  – a price: white text = enough resources, red text = not enough (what the game shows);
 *  – a resource bar: its coloured fill grows from the icon towards the left. */
final class FlowVision {
    private FlowVision() {}

    /** Length of a resource bar, in widths of its icon. */
    static final double BAR_LENGTH = 5.2;

    private static int b(byte[] p, int w, int x, int y) { return p[(y * w + x) * 3] & 0xff; }

    private static int g(byte[] p, int w, int x, int y) { return p[(y * w + x) * 3 + 1] & 0xff; }

    private static int r(byte[] p, int w, int x, int y) { return p[(y * w + x) * 3 + 2] & 0xff; }

    /** {white pixels, red pixels, red share or -1 when no text is there} inside the box. */
    static double[] price(byte[] p, int w, int h, int x0, int y0, int x1, int y1) {
        x0 = Math.max(0, x0);
        y0 = Math.max(0, y0);
        x1 = Math.min(w, x1);
        y1 = Math.min(h, y1);
        if (x1 <= x0 || y1 <= y0) return new double[]{0, 0, -1};
        int white = 0, red = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int B = b(p, w, x, y), G = g(p, w, x, y), R = r(p, w, x, y);
                if (B >= 200 && G >= 200 && R >= 200) white++;
                if (R >= 170 && R - Math.max(G, B) >= 45) red++;
            }
        }
        int total = white + red;
        double area = (double) (x1 - x0) * (y1 - y0);
        if (total < Math.max(8, area * 0.008)) return new double[]{white, red, -1};
        return new double[]{white, red, (double) red / total};
    }

    /** Share (0-1) of pixels whose grey level is at least level % of white. */
    static double brightShare(byte[] p, int w, int h, int x0, int y0, int x1, int y1, int level) {
        x0 = Math.max(0, x0);
        y0 = Math.max(0, y0);
        x1 = Math.min(w, x1);
        y1 = Math.min(h, y1);
        if (x1 <= x0 || y1 <= y0) return 0;
        double seuil = level * 2.55;
        long n = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                double grey = 0.114 * b(p, w, x, y) + 0.587 * g(p, w, x, y) + 0.299 * r(p, w, x, y);
                if (grey >= seuil) n++;
            }
        }
        return (double) n / ((double) (x1 - x0) * (y1 - y0));
    }

    private static boolean fill(String key, int R, int G, int B) {
        if (key.equals("gold")) return R >= 200 && G >= 160 && B <= 90;
        return R >= 170 && B >= 170 && G <= 130 && R - G >= 60;           // elixir
    }

    /** How full a bar is, 0-100, given where its icon was found (hx, hy, hw, hh). */
    static double barPercent(byte[] p, int w, int h, int hx, int hy, int hw, int hh, String key) {
        double length = BAR_LENGTH * hw;
        double best = 0;
        for (double fy : new double[]{0.78, 0.88}) {
            int row = Math.min(h - 1, (int) (hy + fy * hh));
            if (row < 0) continue;
            int left = Math.max(0, (int) (hx - length));
            int run = 0;
            for (int x = left; x < Math.min(hx, w); x++) {
                if (fill(key, r(p, w, x, row), g(p, w, x, row), b(p, w, x, row))) {
                    run++;
                    if (run >= 3) {
                        best = Math.max(best, Math.min(100.0, (hx - (x - 2)) / length * 100));
                        break;
                    }
                } else {
                    run = 0;
                }
            }
        }
        return best;
    }
}
