package app.botcoc;

import org.opencv.imgproc.Imgproc;

/** Une capture. Celle du partage d'écran arrive à la moitié de la taille de l'écran : l'image
 *  pleine taille n'est fabriquée qu'au premier accès à img(), gris() sort de la petite et
 *  zone() n'agrandit que le morceau demandé. Coordonnées toujours en pixels de l'écran. */
final class Screen {
    final int w, h;
    private final Img small;
    private Img img, gray, gray4;

    Screen(Img fullSize) {
        this.img = fullSize;
        this.small = null;
        this.w = fullSize.w;
        this.h = fullSize.h;
    }

    Screen(Img small, int w, int h) {
        this.small = small;
        this.w = w;
        this.h = h;
    }

    synchronized Img img() {
        if (img == null) img = small.resizeTo(w, h, Imgproc.INTER_LINEAR);
        return img;
    }

    synchronized Img gray() {
        if (gray == null) {
            Img p = small;
            if (p != null && p.w == Img.roundShape(w * Config.DOWNSCALE) && p.h == Img.roundShape(h * Config.DOWNSCALE)) {
                gray = p.gray();
            } else {
                gray = img().gray().factor(Config.DOWNSCALE, Imgproc.INTER_AREA);
            }
        }
        return gray;
    }

    /** Le gris réduit encore de moitié (quart de l'écran) : premier passage des recherches. */
    synchronized Img gray4() {
        if (gray4 == null) gray4 = gray().factor(0.5, Imgproc.INTER_AREA);
        return gray4;
    }

    Img zone(double fx0, double fy0, double fx1, double fy1) {
        int x0 = Math.max(0, (int) fx0), y0 = Math.max(0, (int) fy0);
        int x1 = Math.min(w, (int) fx1), y1 = Math.min(h, (int) fy1);
        Img already;
        synchronized (this) { already = img; }
        if (already != null || small == null || x1 <= x0 || y1 <= y0) {
            return img().crop(x0, y0, x1, y1);
        }
        double kx = (double) small.w / w, ky = (double) small.h / h;
        int a = Math.max(0, (int) (x0 * kx) - 1), b = Math.max(0, (int) (y0 * ky) - 1);
        int c = Math.min(small.w, (int) Math.ceil(x1 * kx) + 1);
        int d = Math.min(small.h, (int) Math.ceil(y1 * ky) + 1);
        Img large = small.crop(a, b, c, d).resizeTo(Img.roundShape((c - a) / kx), Img.roundShape((d - b) / ky), Imgproc.INTER_LINEAR);
        int ox = x0 - Img.roundShape(a / kx), oy = y0 - Img.roundShape(b / ky);
        return large.crop(ox, oy, ox + (x1 - x0), oy + (y1 - y0));
    }
}
