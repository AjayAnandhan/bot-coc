package fr.glime.botcoc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Runs the steps of one flow: taps, scrolls, waits, resource checks, jumps. The attack itself
 *  (placing troops, spells, watching the battle) stays in Combat and Nuit and is started by a
 *  "routine" step. Every step writes one line to the log saying what it did, or why it was
 *  SKIPPED or FAILED. */
final class FlowRunner {
    private FlowRunner() {}

    /** What a routine step needs to know. */
    static final class Ctx {
        final boolean nuit;
        final int numero;
        final boolean debug;
        final double duree;

        Ctx(boolean nuit, int numero, boolean debug, double duree) {
            this.nuit = nuit;
            this.numero = numero;
            this.debug = debug;
            this.duree = duree;
        }
    }

    private static final int MAX_PAS = 1500;      // a flow that jumps back forever is cut here

    /** What the step that just ran did, in words, for the log. Starts with SKIPPED or FAILED when
     *  the step did not do its job. (The bot runs on a single thread.) */
    private static String note = null;
    /** How many matches the last search saw (to say "only 2 on screen, #3 wanted"). */
    private static int vusDernier = 0;
    /** Numbers read by "read" steps, by name, for "compare" steps (cleared when a flow starts). */
    private static final Map<String, Long> nombres = new HashMap<>();
    /** Long side of the screen in pixels, so pictures cut from another screen size can be resized. */
    private static int ecranLong = 0;

    static void log(String m) { Journal.log(m); }

    private static void note(String n) { note = n; }

    private static String fmt(double v) { return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v); }

    /** Where a jump leads, in words. */
    static String vers(Flow f, String saut) {
        if (saut == null || saut.equals("next")) return "continuing with the next step";
        if (saut.equals("end")) return "ending this flow";
        if (saut.equals("stop")) return "stopping the bot";
        int j = f.indexOf(saut);
        return j < 0 ? "continuing (the step to go to was deleted)" : "going to step " + (j + 1) + " '" + f.steps.get(j).name + "'";
    }

    static void run(Tel tel, Flow f, Ctx ctx, int profondeur) {
        if (profondeur > 3) {
            log("Flow '" + f.name + "' NOT run: flows call each other more than 3 levels deep");
            return;
        }
        if (profondeur == 0) {
            int[] z = tel.taille();
            ecranLong = Math.max(z[0], z[1]);
            nombres.clear();
            FlowEngine.adapterEcran(ecranLong);
        }
        int total = f.steps.size();
        log("Flow '" + f.name + "' started (" + total + " step" + (total == 1 ? "" : "s") + ")");
        int i = 0, pas = 0, faits = 0, sautes = 0;
        String bilan = "finished";
        try {
            while (i >= 0 && i < total) {
                Controle.verifier();
                if (++pas > MAX_PAS) {
                    bilan = "CUT after " + MAX_PAS + " steps (a jump that never ends?)";
                    break;
                }
                Flow.Step s = f.steps.get(i);
                note = null;
                String saut = executer(tel, f, s, ctx, profondeur);
                String n = note != null ? note : "done";
                String nom = s.name.isEmpty() ? s.action : s.name;
                log("  step " + (i + 1) + "/" + total + " '" + nom + "': " + n);
                if (n.startsWith("SKIPPED")) sautes++;
                else faits++;
                if (saut == null || saut.equals("next")) {
                    i++;
                } else if (saut.equals("end")) {
                    bilan = "ended at step " + (i + 1);
                    break;
                } else if (saut.equals("stop")) {
                    log("Flow '" + f.name + "' STOPPED THE BOT at step " + (i + 1) + ": " + faits + " step(s) done, " + sautes + " skipped");
                    throw new Combat.Fin("Stopped by the flow '" + f.name + "' (step " + (i + 1) + ").");
                } else {
                    int j = f.indexOf(saut);
                    if (j < 0) {
                        log("  the step to go to was deleted: continuing with the next step");
                        i++;
                    } else {
                        i = j;
                    }
                }
            }
        } catch (RuntimeException e) {
            if (!(e instanceof Combat.Fin)) {
                log("Flow '" + f.name + "' INTERRUPTED at step " + (i + 1) + " (" + e.getMessage() + "): " + faits + " step(s) done, " + sautes + " skipped");
            }
            throw e;
        }
        log("Flow '" + f.name + "' " + bilan + ": " + faits + " step(s) done, " + sautes + " skipped");
    }

    /** Returns "next" (or null), "end", "stop", or the id of the step to jump to. */
    private static String executer(Tel tel, Flow f, Flow.Step s, Ctx ctx, int profondeur) {
        switch (s.action) {
            case "tap": return tap(tel, f, s);
            case "scroll": return defiler(tel, f, s);
            case "read": return lireNombre(tel, f, s);
            case "compare": return comparer(f, s);
            case "check": return verifier(tel, f, s);
            case "wait":
                tel.dormir(s.secs);
                note("waited " + fmt(s.secs) + " s");
                return "next";
            case "swipe":
                for (int k = 0; k < s.max; k++) {
                    glisser(tel, s);
                    tel.dormir(0.6);
                }
                tel.dormir(s.wait);
                note("swiped " + s.dir + " " + s.max + " time(s)");
                return "next";
            case "back":
                tel.retour();
                tel.dormir(Math.max(0.5, s.wait));
                note("pressed the Back key");
                return "next";
            case "goto":
                note(vers(f, s.yes));
                return s.yes;
            case "run":
                Flow autre = FlowEngine.trouver(s.flow);
                if (autre == null) {
                    note("SKIPPED – the flow to run was not found (deleted?)");
                } else {
                    run(tel, autre, ctx, profondeur + 1);
                    note("ran flow '" + autre.name + "'");
                }
                return "next";
            case "routine":
                log("    starting the built-in " + (s.routine.equals("attack_night") ? "Builder Base" : "home village") + " attack");
                if (s.routine.equals("attack_night")) Nuit.uneAttaque(tel, ctx.numero, ctx.debug, ctx.duree);
                else Combat.uneAttaque(tel, ctx.numero, ctx.debug);
                note("built-in attack finished");
                return "next";
            case "stop":
                note("stopping the bot");
                return "stop";
            default:
                note("SKIPPED – unknown action '" + s.action + "'");
                return "next";
        }
    }

    // ── looking at the screen ──

    /** The picture names of a target, plus every pop-up picture for the "popups" button. */
    static List<String> noms(Flow.Target t) {
        Set<String> l = new LinkedHashSet<>(mapper(t.images));
        if (t.slot.equals("popups")) l.addAll(Gabarits.popups());
        return new ArrayList<>(l);
    }

    /** The pictures to look for on this screen (resized copies for pictures cut from another size). */
    static List<String> mapper(List<String> images) {
        List<String> l = new ArrayList<>();
        for (String n : images) l.add(FlowStore.pourEcran(n, ecranLong));
        return l;
    }

    /** Several matches in reading order: top to bottom, and left to right on the same row. */
    static List<Trouve> ordonner(List<Trouve> l) {
        List<Trouve> par = new ArrayList<>(l);
        par.sort(Comparator.comparingInt(t -> t.y));
        List<Trouve> sortie = new ArrayList<>();
        int i = 0;
        while (i < par.size()) {
            int y0 = par.get(i).y, h = Math.max(1, par.get(i).boite[3]);
            List<Trouve> ligne = new ArrayList<>();
            while (i < par.size() && Math.abs(par.get(i).y - y0) <= h * 0.6) ligne.add(par.get(i++));
            ligne.sort(Comparator.comparingInt(t -> t.x));
            sortie.addAll(ligne);
        }
        return sortie;
    }

    /** All matches of a target on this screen, in reading order, without the same place twice. */
    private static List<Trouve> voir(Ecran e, Flow.Target t, double seuil, boolean couleur) {
        List<Trouve> tous = new ArrayList<>();
        for (String nom : noms(t)) {
            for (Trouve c : Gabarits.toutes(e, nom, seuil, couleur)) {
                boolean doublon = false;
                for (Trouve d : tous) {
                    if (Math.abs(d.x - c.x) < c.boite[2] / 2 && Math.abs(d.y - c.y) < c.boite[3] / 2) {
                        doublon = true;
                        break;
                    }
                }
                if (!doublon) tous.add(c);
            }
        }
        return ordonner(tous);
    }

    private static Trouve cherche(Ecran e, Flow.Step s, Flow.Target t) {
        List<Trouve> l = voir(e, t, s.thr / 100.0, true);
        vusDernier = l.size();
        return l.size() >= s.nth ? l.get(s.nth - 1) : null;
    }

    /** Waits up to `delai` seconds for the target; null if it never showed. */
    private static Trouve attendre(Tel tel, Flow.Step s, Flow.Target t, double delai) {
        double fin = Tel.maintenant() + delai;
        vusDernier = 0;
        while (true) {
            Controle.verifier();
            Trouve r = cherche(tel.capture(), s, t);
            if (r != null) return r;
            if (Tel.maintenant() >= fin) return null;
            tel.dormir(0.4);
        }
    }

    private static String nomCible(Flow.Target t) { return t.label.isEmpty() ? "picture" : t.label; }

    /** The step could not do its job: says so in the log, then does what the step is set to do. */
    private static String echec(Flow f, Flow.Step s, String raison) {
        if (!Flow.FAILS.contains(s.onFail) && f.indexOf(s.onFail) >= 0) {
            note("FAILED – " + raison + " → " + vers(f, s.onFail) + " (the step is set to go there)");
            return s.onFail;
        }
        if (s.onFail.equals("end")) {
            note("FAILED – " + raison + " → ending this flow (the step is set to end the flow)");
            return "end";
        }
        if (s.onFail.equals("stop")) {
            note("FAILED – " + raison + " → stopping the bot (the step is set to stop the bot)");
            return "stop";
        }
        note("SKIPPED – " + raison + " (the step is set to skip)");
        return "next";
    }

    private static String pasTrouve(Flow.Step s, Flow.Target t, String apres) {
        String plus = vusDernier > 0 && vusDernier < s.nth
                ? ": only " + vusDernier + " match(es) on screen but #" + s.nth + " was wanted"
                : " (looked for " + noms(t).size() + " picture(s), match at least " + s.thr + " %)";
        return "'" + nomCible(t) + "' not found " + apres + plus;
    }

    // ── actions ──

    private static String tap(Tel tel, Flow f, Flow.Step s) {
        Flow.Target t = s.targets.isEmpty() ? new Flow.Target() : s.targets.get(0);
        if (noms(t).isEmpty()) return echec(f, s, "no picture set for '" + nomCible(t) + "' yet");
        Trouve r = attendre(tel, s, t, s.timeout);
        if (r == null) return echec(f, s, pasTrouve(s, t, "after " + fmt(s.timeout) + " s"));
        tel.toucher(r.point());
        tel.dormir(s.wait);
        note("tapped '" + nomCible(t) + "' at (" + r.x + ", " + r.y + "), match " + Math.round(r.score * 100) + " %");
        return "next";
    }

    private static void glisser(Tel tel, Flow.Step s) {
        int[] z = tel.taille();
        double cx = z[0] * s.ax / 100.0, cy = z[1] * s.ay / 100.0;
        double dx = 0, dy = 0;
        // "down" shows what is further down: the finger goes up
        double d = (s.dist / 100.0) * (s.dir.equals("left") || s.dir.equals("right") ? z[0] : z[1]);
        switch (s.dir) {
            case "down": dy = -d; break;
            case "up": dy = d; break;
            case "right": dx = -d; break;
            default: dx = d; break;
        }
        // slow, and held still at the end, so the list stops where the finger stops instead of flinging past the target
        tel.glisser(cx - dx / 2, cy - dy / 2, cx + dx / 2, cy + dy / 2, 550, 250);
    }

    private static String defiler(Tel tel, Flow f, Flow.Step s) {
        Flow.Target t = s.targets.isEmpty() ? new Flow.Target() : s.targets.get(0);
        if (noms(t).isEmpty()) return echec(f, s, "no picture set for '" + nomCible(t) + "' yet");
        vusDernier = 0;
        for (int k = 0; k <= s.max; k++) {
            Controle.verifier();
            Trouve r = cherche(tel.capture(), s, t);
            if (r != null) {
                String vu = "found '" + nomCible(t) + "' after " + k + " scroll(s)";
                if (s.tapIt) {
                    tel.toucher(r.point());
                    tel.dormir(s.wait);
                    note(vu + ", tapped it at (" + r.x + ", " + r.y + "), match " + Math.round(r.score * 100) + " %");
                } else {
                    note(vu);
                }
                return "next";
            }
            if (k < s.max) {
                glisser(tel, s);
                tel.dormir(0.7);
            }
        }
        return echec(f, s, pasTrouve(s, t, "after " + s.max + " scroll(s)"));
    }

    private static String nomNombre(String n) { return n.isEmpty() ? "number" : n; }

    /** Finds the picture, reads the number beside it, and keeps it under the step's name. */
    private static String lireNombre(Tel tel, Flow f, Flow.Step s) {
        Flow.Target t = s.targets.isEmpty() ? new Flow.Target() : s.targets.get(0);
        String nom = nomNombre(s.var);
        if (noms(t).isEmpty()) return echec(f, s, "no picture set for '" + nomCible(t) + "' yet");
        double fin = Tel.maintenant() + s.timeout;
        vusDernier = 0;
        Ecran e;
        Trouve r;
        while (true) {
            Controle.verifier();
            e = tel.capture();
            r = cherche(e, s, t);
            if (r != null || Tel.maintenant() >= fin) break;
            tel.dormir(0.4);
        }
        nombres.remove(nom);
        if (r == null) return echec(f, s, pasTrouve(s, t, "after " + fmt(s.timeout) + " s") + ", so '" + nom + "' was not read");
        Long n = Chiffres.lireAutour(e, r.boite, t.side, s.strict ? 240 : Blancs.V_MIN);
        if (n == null) {
            boolean rouge = Chiffres.estRouge(e, r.boite, t.side);
            return echec(f, s, "found '" + nomCible(t) + "' but no number could be read " + t.side + " of it, so '" + nom + "' was not read"
                    + (rouge ? " (it is written in red: the game shows a price you cannot pay that way)" : ""));
        }
        nombres.put(nom, n);
        note("read " + nom + " = " + Chiffres.espaces(n) + " (" + t.side + " of '" + nomCible(t) + "')");
        return "next";
    }

    /** "yes" if the first number, less the reserve, reaches the second. A number that was not read counts as "no". */
    private static String comparer(Flow f, Flow.Step s) {
        String a = nomNombre(s.var), b = nomNombre(s.varB);
        Long va = nombres.get(a), vb = nombres.get(b);
        if (va == null || vb == null) {
            note("cannot compare: '" + (va == null ? a : b) + "' was not read → " + vers(f, s.no));
            return s.no;
        }
        boolean ok = va - s.reserve >= vb;
        note(a + " " + Chiffres.espaces(va) + (s.reserve > 0 ? " (keeping " + Chiffres.espaces(s.reserve) + ")" : "") + " vs " + b + " " + Chiffres.espaces(vb)
                + " → " + (ok ? "enough" : "not enough") + " → " + vers(f, ok ? s.yes : s.no));
        return ok ? s.yes : s.no;
    }

    /** What was read for one pay option. */
    private static final class Lecture {
        final Flow.Target option;
        Trouve bouton;       // the pay button on screen, null if not there
        Long cout;           // the cost written on it
        Long dispo;          // what you have, read next to the resource icon of the top bar

        Lecture(Flow.Target option) { this.option = option; }

        boolean assez(long reserve) { return bouton != null && cout != null && dispo != null && dispo - reserve >= cout; }
    }

    private static Trouve meilleur(Ecran e, List<String> images, double seuil) {
        Trouve m = null;
        for (String nom : images) {
            for (Trouve c : Gabarits.toutes(e, nom, seuil, false)) if (m == null || c.score > m.score) m = c;
        }
        return m;
    }

    private static List<Lecture> lire(Ecran e, Flow.Step s) {
        double seuil = s.thr / 100.0;
        List<Lecture> l = new ArrayList<>();
        for (Flow.Target t : s.targets) {
            if (!t.pret()) continue;
            Lecture r = new Lecture(t);
            r.bouton = meilleur(e, mapper(t.images), seuil);
            if (r.bouton != null) {
                r.cout = Chiffres.lireAutour(e, r.bouton.boite, t.side);
                Trouve barre = meilleur(e, mapper(t.barImages), seuil);
                if (barre != null) r.dispo = Chiffres.lireAutour(e, barre.boite, t.barSide);
            }
            l.add(r);
        }
        return l;
    }

    /** Reads the cost on each pay button and what you have of that resource; pays with the first
     *  resource you can afford. A number that cannot be read counts as "cannot afford". */
    private static String verifier(Tel tel, Flow f, Flow.Step s) {
        double fin = Tel.maintenant() + s.timeout;
        List<Lecture> lectures = new ArrayList<>();
        boolean deuxieme = false;
        while (true) {
            Controle.verifier();
            lectures = lire(tel.capture(), s);
            boolean vu = false;
            for (Lecture r : lectures) if (r.bouton != null) vu = true;
            if (vu && !deuxieme) {          // the window may still be sliding in: read a second time
                deuxieme = true;
                tel.dormir(0.5);
                continue;
            }
            if (vu || Tel.maintenant() >= fin) break;
            tel.dormir(0.4);
        }
        Lecture choisie = null;
        for (Lecture r : lectures) {
            String nom = r.option.label.isEmpty() ? "option" : r.option.label;
            if (r.bouton == null) {
                log("    " + nom + ": its pay button is not on screen");
            } else if (r.cout == null) {
                log("    " + nom + ": cannot read the cost (check the button picture and the “cost number is” side)");
            } else if (r.dispo == null) {
                log("    " + nom + ": cost " + Chiffres.espaces(r.cout) + ", but cannot read what you have (is the top bar visible, and its picture right?)");
            } else {
                boolean ok = r.assez(s.reserve);
                log("    " + nom + ": you have " + Chiffres.espaces(r.dispo) + " · cost " + Chiffres.espaces(r.cout)
                        + (s.reserve > 0 ? " · keep " + Chiffres.espaces(s.reserve) : "") + (ok ? " → can upgrade" : " → not enough"));
                if (ok && choisie == null) choisie = r;
            }
        }
        if (lectures.isEmpty()) {
            note("SKIPPED – no pay option has both its pictures yet (button + top-bar icon), so nothing was checked → " + vers(f, s.no));
            return s.no;
        }
        if (choisie == null) {
            note("can afford nothing → " + vers(f, s.no));
            return s.no;
        }
        String nomChoisi = choisie.option.label.isEmpty() ? "option" : choisie.option.label;
        if (s.tapIt) {
            tel.toucher(choisie.bouton.point());
            tel.dormir(s.wait);
            note("can afford " + nomChoisi + ": tapped its button at (" + choisie.bouton.x + ", " + choisie.bouton.y + ") → " + vers(f, s.yes));
        } else {
            note("can afford " + nomChoisi + " (not tapped: the step is set not to) → " + vers(f, s.yes));
        }
        return s.yes;
    }
}
