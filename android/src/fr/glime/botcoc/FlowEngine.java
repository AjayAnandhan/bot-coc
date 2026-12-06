package fr.glime.botcoc;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Decides which flow runs and when. A copy of the flows is taken at each start, so editing
 *  them on the Flows page while the bot runs is safe (it takes effect at the next start).
 *   - "loop" flows are the attack cycle (one run = one attack);
 *   - "attacks", "minutes" and "image" flows run between two attacks, when they are due;
 *   - "unknown" flows run when the bot finds itself on a screen it does not know;
 *   - "manual" flows only run when started by hand or by a "run another flow" step. */
final class FlowEngine {
    private FlowEngine() {}

    private static List<Flow> flows = new ArrayList<>();
    private static final Map<String, Double> derniere = new HashMap<>();       // flow id -> time of its last run
    private static final Map<String, Integer> derniereAttaque = new HashMap<>(); // flow id -> attack count at its last run
    private static final Set<String> signales = new HashSet<>();
    private static double debut = 0;

    /** Set by the "Run once" button: the only flow to run (null: the normal attack loop). */
    static volatile String seul = null;

    static synchronized void charger(Context c) {
        flows = new ArrayList<>();
        for (Flow f : FlowStore.charger(c)) flows.add(f.copie(false));
        derniere.clear();
        derniereAttaque.clear();
        signales.clear();
        debut = Tel.maintenant();
        Gabarits.definirRemplacements(remplacements(flows));
        Journal.log("Flows loaded (" + flows.size() + "):");
        for (Flow f : flows) Journal.log("  " + resume(f));
    }

    static String declencheur(Flow f) {
        switch (f.trigger) {
            case "loop": return "attack loop";
            case "attacks": return "every " + f.every + " attack(s)";
            case "minutes": return "every " + f.mins + " min";
            case "image": return "when its picture appears (not again for " + f.mins + " min)";
            case "unknown": return "on an unknown screen";
            default: return "manual only";
        }
    }

    /** One line about a flow for the log: on/off, name, start, village, missing pictures. */
    static String resume(Flow f) {
        String village = f.village.equals("principal") ? "home village" : f.village.equals("ouvriers") ? "Builder Base" : "any village";
        return (f.enabled ? "ON " : "OFF") + " '" + f.name + "' · " + declencheur(f) + " · " + village
                + (f.enabled ? "" : " · paused, not used")
                + (f.manque() > 0 ? " · WARNING: " + f.manque() + " step(s) still need pictures" : "");
    }

    /** Pictures the user set on buttons that the built-in routines also use (their "slot"). */
    static Map<String, List<String>> remplacements(List<Flow> liste) {
        Map<String, Set<String>> m = new HashMap<>();
        for (Flow f : liste) {
            if (!f.enabled) continue;
            for (Flow.Step s : f.steps) {
                for (Flow.Target t : s.targets) {
                    if (t.slot.isEmpty() || t.images.isEmpty()) continue;
                    Set<String> l = m.get(t.slot);
                    if (l == null) {
                        l = new LinkedHashSet<>();
                        m.put(t.slot, l);
                    }
                    l.addAll(t.images);
                }
            }
        }
        Map<String, List<String>> sortie = new HashMap<>();
        for (Map.Entry<String, Set<String>> e : m.entrySet()) sortie.put(e.getKey(), new ArrayList<>(e.getValue()));
        return sortie;
    }

    static synchronized Flow trouver(String id) {
        for (Flow f : flows) if (f.id.equals(id)) return f;
        return null;
    }

    private static boolean villageOk(Flow f, boolean nuit) {
        return f.village.equals("any") || f.village.equals(nuit ? "ouvriers" : "principal");
    }

    /** The attack flow for this village: an enabled "loop" flow, the one made for it first. */
    static synchronized Flow boucle(boolean nuit) {
        Flow general = null;
        for (Flow f : flows) {
            if (!f.enabled || !f.trigger.equals("loop")) continue;
            if (f.village.equals(nuit ? "ouvriers" : "principal")) return f;
            if (f.village.equals("any") && general == null) general = f;
        }
        return general;
    }

    /** Number of attacks: the flow's own "repeats" if it has one, else the main page setting. */
    static int attaques(int reglage, boolean nuit) {
        Flow f = boucle(nuit);
        return f != null && f.repeat > 0 ? f.repeat : reglage;
    }

    /** One pass of the attack flow = one attack. */
    static void iteration(Tel tel, boolean nuit, int numero, boolean debug, double duree) {
        Flow f = boucle(nuit);
        String ou = nuit ? "the Builder Base" : "the main village";
        if (f == null) throw new Combat.Fin("No attack flow is enabled for " + ou + ": turn one on, or create one with the \"Repeat in a loop\" start, on the Flows page.");
        if (!f.aRoutine()) throw new Combat.Fin("The flow '" + f.name + "' has no \"Built-in routine\" step, so it would never attack. Add one on the Flows page.");
        FlowRunner.run(tel, f, new FlowRunner.Ctx(nuit, numero, debug, duree), 0);
    }

    /** Whether a between-attacks flow is due. `maintenant` and `debutOuDerniere` are in seconds. */
    static boolean estDu(Flow f, int faites, double maintenant, Double derniereFois, Integer derniereAttaqueFois, double depart) {
        switch (f.trigger) {
            case "attacks":
                return faites > 0 && faites % Math.max(1, f.every) == 0
                        && (derniereAttaqueFois == null || derniereAttaqueFois != faites);
            case "minutes":
                return maintenant - (derniereFois != null ? derniereFois : depart) >= f.mins * 60.0;
            default:
                return false;
        }
    }

    private static boolean imageVue(Tel tel, Flow f, double maintenant) {
        Double d = derniere.get(f.id);
        if (d != null && maintenant - d < f.mins * 60.0) return false;     // cool-down
        if (f.watch.images.isEmpty()) return false;
        Ecran e = tel.capture();
        for (String nom : f.watch.images) {
            if (Gabarits.localiser(e, nom) != null) return true;
        }
        return false;
    }

    private static List<Flow> copie() {
        synchronized (FlowEngine.class) { return new ArrayList<>(flows); }
    }

    /** Between two attacks: runs the flows that are due, then makes sure the village is showing.
     *  The log always says what was decided, even when nothing was due. */
    static void entreAttaques(Tel tel, boolean nuit, int faites, boolean debug, double duree) {
        List<String> attente = new ArrayList<>();      // flows checked and not due, with why
        boolean aucunLance = true;
        for (Flow f : copie()) {
            if (!f.enabled || !villageOk(f, nuit)) continue;
            if (!(f.trigger.equals("attacks") || f.trigger.equals("minutes") || f.trigger.equals("image"))) continue;
            if (f.manque() > 0) {
                if (signales.add(f.id)) Journal.log("Flow '" + f.name + "' SKIPPED for this whole run: " + f.manque() + " step(s) still need pictures (open Flows and add them)");
                attente.add("'" + f.name + "' skipped (needs pictures)");
                continue;
            }
            double maintenant = Tel.maintenant();
            boolean du = f.trigger.equals("image")
                    ? imageVue(tel, f, maintenant)
                    : estDu(f, faites, maintenant, derniere.get(f.id), derniereAttaque.get(f.id), debut);
            if (!du) {
                if (f.trigger.equals("attacks")) {
                    int reste = Math.max(1, f.every) - (faites % Math.max(1, f.every));
                    attente.add("'" + f.name + "' runs in " + reste + " attack(s)");
                } else if (f.trigger.equals("minutes")) {
                    Double d = derniere.get(f.id);
                    long reste = Math.max(0, Math.round(f.mins - (maintenant - (d != null ? d : debut)) / 60.0));
                    attente.add("'" + f.name + "' runs in about " + reste + " min");
                } else {
                    attente.add("'" + f.name + "' is watching for its picture (not seen)");
                }
                continue;
            }
            aucunLance = false;
            derniere.put(f.id, maintenant);
            derniereAttaque.put(f.id, faites);
            Journal.log("Between attacks: '" + f.name + "' is due (" + (f.trigger.equals("attacks") ? faites + " attack(s) done, it runs every " + f.every
                    : f.trigger.equals("minutes") ? "every " + f.mins + " min" : "its picture is on screen") + ")");
            FlowRunner.run(tel, f, new FlowRunner.Ctx(nuit, faites + 1, debug, duree), 0);
            versVillage(tel, nuit);
            Journal.log("Back to attacking");
        }
        if (aucunLance) {
            Journal.log(attente.isEmpty() ? "Between attacks: no extra flow is enabled for this village"
                    : "Between attacks: nothing due · " + String.join(" · ", attente));
        }
    }

    /** The bot is on a screen it does not know: runs the "unknown screen" flows. false if there is none. */
    static boolean inconnu(Tel tel, boolean nuit) {
        boolean lance = false;
        for (Flow f : copie()) {
            if (!f.enabled || !f.trigger.equals("unknown") || !villageOk(f, nuit)) continue;
            FlowRunner.run(tel, f, new FlowRunner.Ctx(nuit, 0, false, 0), 0);
            lance = true;
        }
        return lance;
    }

    /** After a flow: if the village button is not on screen, press Back (at most 3 times). */
    static void versVillage(Tel tel, boolean nuit) {
        String bouton = nuit ? "nuit/combat" : "combat";
        for (int i = 0; i < 3; i++) {
            if (Gabarits.localiser(tel.capture(), bouton) != null) return;
            Journal.log("  the village is not showing: pressing Back (" + (i + 1) + " of 3)");
            tel.retour();
            tel.dormir(1.5);
        }
    }

    /** "Run once": the chosen flow, one time. */
    static void executerSeul(Tel tel) {
        String id = seul;
        seul = null;
        Flow f = id == null ? null : trouver(id);
        if (f == null) throw new Combat.Fin("The flow to run was not found.");
        boolean nuit = f.village.equals("ouvriers");
        FlowRunner.run(tel, f, new FlowRunner.Ctx(nuit, 1, Config.debug, nuit ? 0 : Config.duree), 0);
        Journal.log("Flow finished: " + f.name);
    }
}
