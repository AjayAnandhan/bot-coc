package app.botcoc;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Essais sans toucher au jeu, lancés par adb (app_process) sur des captures enregistrées :
 *  CLASSPATH=bot-coc.apk app_process / fr.glime.botcoc.Essai DOSSIER test IMAGE… */
public final class OfflineTest {
    private OfflineTest() {}

    public static void main(String[] a) {
        String folder = a[0];
        System.load(folder + "/libc++_shared.so");
        System.load(folder + "/libopencv_java4.so");
        Config.root = new File(folder);
        BotLog.console = true;
        String mode = a[1];
        if (mode.equals("reparation")) {
            repair(a);
            return;
        }
        for (int i = 2; i < a.length; i++) {
            File f = new File(a[i]);
            Img img = Img.read(f, true);
            if (img == null) {
                System.out.println("Unreadable image: " + f);
                continue;
            }
            System.out.println("== " + f.getName());
            Screen e = screen(img);
            if (mode.equals("test")) test(e, f.getName());
            if (mode.equals("chrono")) stopwatch(e);
            if (mode.equals("attente")) waiting(e);
            if (mode.equals("nuit")) builder(e);
        }
    }

    private static Screen screen(Img img) {
        return img.w > 1500 ? new Screen(img) : new Screen(img, img.w * 2, img.h * 2);
    }

    private static double ms(long t0) { return (System.nanoTime() - t0) / 1e6; }

    /** Essai DOSSIER reparation BOUTON AVANT APRES : rejoue le réapprentissage d'un bouton
     *  redessiné. AVANT = l'écran où il n'est plus reconnu, APRES = l'écran qu'il ouvre une fois
     *  touché. DOSSIER/templates doit contenir l'ancien modèle et un boutons.json avec sa place. */
    private static void repair(String[] a) {
        String button = a[2];
        Img before = Img.read(new File(a[3]), true), after = Img.read(new File(a[4]), true);
        if (before == null || after == null) {
            System.out.println("Unreadable images");
            return;
        }
        Phone wrong = new Phone() {
            private boolean tap = false;

            @Override
            Screen capture() { return screen(tap ? after : before); }

            @Override
            void touch(int[]... points) {
                tap = true;
                System.out.println("tapped at " + points[0][0] + ", " + points[0][1]);
            }

            @Override
            void slide(double x1, double y1, double x2, double y2, long ms, long holdMs) {}

            @Override
            boolean pinch(boolean zoomOut) { return true; }

            @Override
            int[] dimension() { return new int[]{before.w, before.h}; }
        };
        Found t = Templates.search(wrong.capture(), button);
        System.out.println(String.format(Locale.US, "before: %s score %.2f", button, t == null ? -1 : t.score));
        System.out.println("relearned: " + SelfRepair.fix(wrong, List.of(button), true));
        Templates.everywhere(button);
        t = Templates.search(screen(before), button);
        System.out.println(String.format(Locale.US, "after: %s score %.2f", button, t == null ? -1 : t.score));
    }

    private static void stopwatch(Screen screen) {
        long t0 = System.nanoTime();
        Img g = screen.gray();
        System.out.println(String.format(Locale.US, "gray: %.1f ms", ms(t0)));
        Img tpl = Img.read(new java.io.File(Config.templates(), "trouver_partie.png"), true).gray()
                .factor(Config.DOWNSCALE, org.opencv.imgproc.Imgproc.INTER_AREA);
        System.out.println("template " + tpl.w + "×" + tpl.h + ", gray screen " + g.w + "×" + g.h
                + ", OpenCV threads " + org.opencv.core.Core.getNumThreads());
        for (int k = 0; k < 3; k++) {
            t0 = System.nanoTime();
            org.opencv.core.Mat mg = g.mat(), mt = tpl.mat(), res = new org.opencv.core.Mat();
            double copyOf = ms(t0);
            t0 = System.nanoTime();
            org.opencv.imgproc.Imgproc.matchTemplate(mg, mt, res, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED);
            double mt1 = ms(t0);
            t0 = System.nanoTime();
            org.opencv.core.Core.minMaxLoc(res);
            double mm = ms(t0);
            Img g4 = screen.gray4(), t4 = tpl.factor(0.5, org.opencv.imgproc.Imgproc.INTER_AREA);
            org.opencv.core.Mat m4 = g4.mat(), mt4 = t4.mat(), r4 = new org.opencv.core.Mat();
            t0 = System.nanoTime();
            org.opencv.imgproc.Imgproc.matchTemplate(m4, mt4, r4, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED);
            double mt4ms = ms(t0);
            System.out.println(String.format(Locale.US, "copy %.1f ms · matchTemplate half %.1f ms · minMaxLoc %.1f ms · quarter %.1f ms",
                    copyOf, mt1, mm, mt4ms));
            mg.release(); mt.release(); res.release(); m4.release(); mt4.release(); r4.release();
        }
        for (int threads : new int[]{1, 4, 8}) {
            org.opencv.core.Core.setNumThreads(threads);
            org.opencv.core.Mat mg = g.mat(), mt = tpl.mat(), res = new org.opencv.core.Mat();
            org.opencv.imgproc.Imgproc.matchTemplate(mg, mt, res, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED);
            t0 = System.nanoTime();
            for (int k = 0; k < 3; k++) org.opencv.imgproc.Imgproc.matchTemplate(mg, mt, res, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED);
            System.out.println(String.format(Locale.US, "%d thread(s): %.1f ms", threads, ms(t0) / 3));
            mg.release(); mt.release(); res.release();
        }
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(4);
        org.opencv.core.Core.setNumThreads(1);
        t0 = System.nanoTime();
        java.util.List<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<>();
        for (int k = 0; k < 8; k++) fs.add(ex.submit(() -> {
            org.opencv.core.Mat mg = g.mat(), mt = tpl.mat(), res = new org.opencv.core.Mat();
            org.opencv.imgproc.Imgproc.matchTemplate(mg, mt, res, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED);
            mg.release(); mt.release(); res.release();
        }));
        for (java.util.concurrent.Future<?> f : fs) try { f.get(); } catch (Exception x) { }
        System.out.println(String.format(Locale.US, "8 comparisons on 4 single-core threads: %.1f ms total", ms(t0)));
        ex.shutdown();
        org.opencv.core.Core.setNumThreads(8);
        for (String n : new String[]{"trouver_partie", "suivant", "rentrer_village", "popups/ok"}) {
            Templates.forget();
            t0 = System.nanoTime();
            Found t = Templates.search(screen, n);
            System.out.println(String.format(Locale.US, "search %s (no memo): %.0f ms, score %.2f", n, ms(t0), t.score));
        }
    }

    /** Ce que coûte la boucle d'attente d'un écran (attendre()) quand les boutons sont absents. */
    private static void waiting(Screen screen) {
        Templates.forget();
        List<String> names = new ArrayList<>(List.of("terminer_bataille", "trouver_partie", "attaquer", "combat", "recherche_rentrer"));
        names.addAll(1, Templates.popups());
        double total = 0, worst = 0;
        long begin = System.nanoTime();
        int turns = 0;
        while ((System.nanoTime() - begin) / 1e9 < 35) {
            long t0 = System.nanoTime();
            for (String n : names) Templates.locate(screen, n);
            double d = ms(t0);
            total += d;
            worst = Math.max(worst, d);
            turns++;
            try { Thread.sleep(200); } catch (InterruptedException x) { return; }
        }
        System.out.println(String.format(Locale.US, "%d loops in 35 s: %.0f ms per loop on average, %.0f ms worst, compute %.0f %% of the time",
                turns, total / turns, worst, 100 * total / ((System.nanoTime() - begin) / 1e6)));
    }

    private static void builder(Screen screen) {
        long t0 = System.nanoTime();
        for (String n : new String[]{"nuit/combat", "nuit/trouver", "rentrer_village"}) {
            Found t = Templates.search(screen, n);
            System.out.println(String.format(Locale.US, "  %-18s %s", n, t == null ? "no file" : String.format(Locale.US, "score %.2f", t.score)));
        }
        BuilderBase.Bar bar = BuilderBase.readBar(screen);
        List<String> l = new ArrayList<>();
        for (BuilderBase.BuilderCard c : bar.cards) l.add(c.describe() + " " + BuilderBase.stateInEnglish(c.state) + (c.gauge != null ? " " + c.gauge : "") + " x=" + c.x0);
        System.out.println("Bar: " + (bar.valid() ? "valide" : "not a battle bar") + " : " + String.join(", ", l));
        if (bar.valid()) {
            List<double[]> zones = BuilderBase.zones(screen, bar);
            long t1 = System.nanoTime();
            BuilderBase.Base base = BuilderBase.diamond(screen, zones);
            System.out.println(String.format(Locale.US, "diamond in %.0f ms", ms(t1)));
            if (base == null) {
                System.out.println("Enemy base not found");
            } else {
                List<int[]> ring = BuilderBase.ring(base, BuilderBase.MARGINS[0], zones, screen.w, screen.h, true);
                System.out.println(String.format(Locale.US, "Base: U %.0f…%.0f V %.0f…%.0f, tile %.1f px, edges %s, %d deploy points",
                        base.U0, base.U1, base.V0, base.V1, base.b, base.allowed, ring.size()));
                Battle.saveImage(BuilderBase.annotate(screen, bar, zones, base, ring), "test_nuit");
            }
        }
        System.out.println(String.format(Locale.US, "(%.0f ms)", ms(t0)));
    }

    private static void test(Screen screen, String name) {
        long t0 = System.nanoTime();
        System.out.println("Screen: " + screen.w + "×" + screen.h);
        List<Found> foundFlags = new ArrayList<>();
        List<String> names = new ArrayList<>(List.of(Config.REQUIRED));
        names.add("attaquer");
        names.addAll(Templates.popups());
        for (String n : names) {
            Found t = Templates.search(screen, n);
            if (t == null) {
                System.out.println(String.format("  %-18s no file templates/%s.png", n, n));
                continue;
            }
            boolean seen = t.score >= Templates.threshold(n) && t.valid;
            String state = seen ? "VU    " : t.score >= Templates.threshold(n) ? "rejected" : "absent";
            System.out.println(String.format(Locale.US, "  %-18s %s  score %.2f", n, state, t.score)
                    + (state.equals("rejected") ? "  (similar shape but wrong colour)" : ""));
            if (seen) foundFlags.add(t);
        }
        Found red = null;
        for (Found t : foundFlags) if (t.name.equals("terminer_bataille")) red = t;
        if (red != null) {
            Digits.Loot loot = Digits.readLoot(screen);
            System.out.println("Loot: " + (loot != null ? loot + "  → " + (loot.sufficient() ? "attaque" : "Suivant") : "illisible"));
            List<Card> cards = Cards.detect(screen);
            Cards.analyze(screen, cards);
            List<String> d = new ArrayList<>();
            int knownOnes = 0;
            for (Card c : cards) {
                d.add(c.describe());
                if (c.knownOne != null) knownOnes++;
            }
            System.out.println("Bar: " + cards.size() + " cards: " + String.join(", ", d) + "  (" + knownOnes + " recognised by their picture)");
            Integer deg = Digits.readDamage(screen);
            System.out.println("Damage: " + deg + " · stars: " + Digits.stars(screen)
                    + " · red button: " + java.util.Arrays.toString(Cards.redButton(screen)));
        } else {
            System.out.println("Not on a village scouting screen: loot and bar not analysed.");
        }
        Object[] v = Battle.readSpeed(screen);
        System.out.println("Speed button: " + (v != null ? v[0] : "absent"));
        int[] green = Cards.greenButton(screen);
        System.out.println("Green button: " + java.util.Arrays.toString(green));
        System.out.println(String.format(Locale.US, "(%.0f ms)", (System.nanoTime() - t0) / 1e6));
    }
}
