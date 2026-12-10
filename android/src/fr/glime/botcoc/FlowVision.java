package fr.glime.botcoc;

/** Pixel reading for the flows, on a BGR byte array (Img.p). No Android or OpenCV code, so it is tested
 *  on a plain JVM with real frames of the game.
 *  – a price: white text = enough resources, red text = not enough (what the game shows);
 *  – storage fullness is read from the game's exact amount/Max popup, not bar fill. */
final class FlowVision {
    private FlowVision() {}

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
}
