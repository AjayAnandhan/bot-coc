package app.botcoc;

import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.util.Arrays;

/** 8-bit image (1 gray channel or 3 BGR channels) in a Java array: the garbage collector
 *  handles it. OpenCV only works on temporary copies, freed right away. */
final class Img {
    final int w, h, c;
    final byte[] p;

    Img(int w, int h, int c) { this(w, h, c, new byte[Math.max(0, w) * Math.max(0, h) * c]); }

    Img(int w, int h, int c, byte[] p) {
        this.w = Math.max(0, w);
        this.h = Math.max(0, h);
        this.c = c;
        this.p = p;
    }

    boolean empty() { return w == 0 || h == 0; }

    int dimension() { return w * h * c; }

    int v(int x, int y, int k) { return p[(y * w + x) * c + k] & 0xff; }

    int v(int x, int y) { return p[(y * w + x) * c] & 0xff; }

    /** The piece [y0:y1, x0:x1], bounds clamped to the image like numpy slices. */
    Img crop(int x0, int y0, int x1, int y1) {
        x0 = Math.max(0, Math.min(w, x0));
        x1 = Math.max(x0, Math.min(w, x1));
        y0 = Math.max(0, Math.min(h, y0));
        y1 = Math.max(y0, Math.min(h, y1));
        int nw = x1 - x0, nh = y1 - y0;
        Img r = new Img(nw, nh, c);
        for (int y = 0; y < nh; y++) {
            System.arraycopy(p, ((y0 + y) * w + x0) * c, r.p, y * nw * c, nw * c);
        }
        return r;
    }

    Mat mat() {
        Mat m = new Mat(h, w, c == 1 ? CvType.CV_8UC1 : CvType.CV_8UC3);
        if (!empty()) m.put(0, 0, p);
        return m;
    }

    static Img de(Mat m) {
        int c = m.channels();
        byte[] b = new byte[(int) m.total() * c];
        if (b.length > 0) {
            if (m.isContinuous()) {
                m.get(0, 0, b);
            } else {
                Mat copyOf = m.clone();
                copyOf.get(0, 0, b);
                copyOf.release();
            }
        }
        return new Img(m.cols(), m.rows(), c, b);
    }

    Img convert(int code) {
        if (empty()) return new Img(w, h, code == Imgproc.COLOR_BGR2GRAY ? 1 : 3);
        Mat a = mat(), b = new Mat();
        try {
            Imgproc.cvtColor(a, b, code);
            return de(b);
        } finally {
            a.release();
            b.release();
        }
    }

    Img gray() { return c == 1 ? this : convert(Imgproc.COLOR_BGR2GRAY); }

    Img hsv() { return convert(Imgproc.COLOR_BGR2HSV); }

    Img resizeTo(int nw, int nh, int interp) {
        Mat a = mat(), b = new Mat();
        try {
            Imgproc.resize(a, b, new Size(nw, nh), 0, 0, interp);
            return de(b);
        } finally {
            a.release();
            b.release();
        }
    }

    /** cv2.resize(img, None, fx=f, fy=f): same output-size computation as OpenCV. */
    Img factor(double f, int interp) {
        Mat a = mat(), b = new Mat();
        try {
            Imgproc.resize(a, b, new Size(0, 0), f, f, interp);
            return de(b);
        } finally {
            a.release();
            b.release();
        }
    }

    double[] average() {
        double[] s = new double[c];
        int n = w * h;
        if (n == 0) return s;
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < c; k++) s[k] += p[i * c + k] & 0xff;
        }
        for (int k = 0; k < c; k++) s[k] /= n;
        return s;
    }

    /** Standard deviation of all the values (channels merged), like img.std(). */
    double stdDev() {
        int n = p.length;
        if (n == 0) return 0;
        double s = 0, s2 = 0;
        for (byte b : p) {
            int v = b & 0xff;
            s += v;
            s2 += (double) v * v;
        }
        double m = s / n;
        return Math.sqrt(Math.max(0, s2 / n - m * m));
    }

    static Img read(File f, boolean color) {
        if (!f.isFile()) return null;
        Mat m = Imgcodecs.imread(f.getPath(), color ? Imgcodecs.IMREAD_COLOR : Imgcodecs.IMREAD_GRAYSCALE);
        try {
            return m.empty() ? null : de(m);
        } finally {
            m.release();
        }
    }

    boolean writeOut(File f) {
        f.getParentFile().mkdirs();
        Mat m = mat();
        try {
            return Imgcodecs.imwrite(f.getPath(), m);
        } finally {
            m.release();
        }
    }

    Img copyOf() { return new Img(w, h, c, p.clone()); }

    // ── small numpy-like computations ──

    static double median(double[] v) {
        if (v.length == 0) return Double.NaN;
        double[] t = v.clone();
        Arrays.sort(t);
        int n = t.length;
        return n % 2 == 1 ? t[n / 2] : (t[n / 2 - 1] + t[n / 2]) / 2.0;
    }

    static double median(java.util.List<? extends Number> v) {
        double[] t = new double[v.size()];
        for (int i = 0; i < t.length; i++) t[i] = v.get(i).doubleValue();
        return median(t);
    }

    /** Python's round(): to the nearest, and on a tie toward the even number. */
    static int roundShape(double x) { return (int) Math.rint(x); }

    /** Ranges [start, end) where a 1D mask is true. */
    static java.util.List<int[]> segments(boolean[] m) {
        java.util.List<int[]> r = new java.util.ArrayList<>();
        int begin = -1;
        for (int i = 0; i <= m.length; i++) {
            boolean v = i < m.length && m[i];
            if (v && begin < 0) begin = i;
            if (!v && begin >= 0) {
                r.add(new int[]{begin, i});
                begin = -1;
            }
        }
        return r;
    }
}
