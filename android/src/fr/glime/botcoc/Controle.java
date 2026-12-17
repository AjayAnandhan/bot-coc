package fr.glime.botcoc;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/** Lance et arrête le bot dans son propre fil ; tient les compteurs affichés par la pastille. */
final class Controle {
    private Controle() {}

    enum Etat { ARRETE, MARCHE, PAUSE, BLOQUE }

    interface Ecouteur { void change(); }

    static volatile boolean arret = false;
    static volatile Etat etat = Etat.ARRETE;
    static volatile int attaque = 0, total = 0, faites = 0, suivants = 0, blocages = 0, totalAttaquesSession = 0;
    static volatile boolean arretDemande = false;
    /** Pause demandée par l'utilisateur (pastille, appli, notification) : le bot garde tout (compteurs,
     *  fil, chronos) et s'arrête au prochain point de contrôle. */
    static volatile boolean pause = false;
    private static long debutPauseNs = 0, totalPauseNs = 0;
    static volatile String derniereFin = null;
    private static Thread fil;
    private static volatile String fluxSeul;      // id of a flow started alone from the Automations page
    private static final List<Ecouteur> ecouteurs = new ArrayList<>();

    static synchronized void ecouter(Ecouteur e) { ecouteurs.add(e); }

    static synchronized void oublier(Ecouteur e) { ecouteurs.remove(e); }

    static void prevenir() {
        List<Ecouteur> copie;
        synchronized (Controle.class) { copie = new ArrayList<>(ecouteurs); }
        for (Ecouteur e : copie) e.change();
    }

    static void verifier() {
        if (arret || Thread.currentThread().isInterrupted()) throw new Arret();
        if (pause) attendrePause();
    }

    /** Bloque le fil du bot tant que la pause dure ; un arrêt la lève tout de suite. */
    private static void attendrePause() {
        try {
            while (pause && !arret) Thread.sleep(150);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Arret();
        }
        if (arret || Thread.currentThread().isInterrupted()) throw new Arret();
    }

    /** Temps passé en pause (s) : Tel.maintenant() le retire, donc les chronos du combat (durée max,
     *  écran figé, sorts, attentes) s'arrêtent pendant la pause au lieu de la compter. */
    static synchronized double decalage() {
        long ns = totalPauseNs;
        if (debutPauseNs != 0) ns += System.nanoTime() - debutPauseNs;
        return ns / 1e9;
    }

    /** Met le bot en pause ou le reprend, sans toucher aux compteurs. */
    static void pause(boolean oui) {
        synchronized (Controle.class) {
            if (!enMarche() || pause == oui) return;
            if (oui) {
                debutPauseNs = System.nanoTime();
                pause = true;
            } else {
                finPause();
            }
        }
        Journal.log(oui ? "Paused by you." : "Resumed.");
        if (oui) etat(Etat.PAUSE);
        else if (etat == Etat.PAUSE) etat(Etat.MARCHE);
        prevenir();
    }

    static void basculerPause() { pause(!pause); }

    /** Ferme la pause en cours en gardant le temps écoulé. */
    private static synchronized void finPause() {
        if (debutPauseNs != 0) totalPauseNs += System.nanoTime() - debutPauseNs;
        debutPauseNs = 0;
        pause = false;
    }

    static synchronized boolean enMarche() { return fil != null && fil.isAlive(); }

    static void etat(Etat e) {
        if (pause && e == Etat.MARCHE) e = Etat.PAUSE;
        if (etat != e) {
            etat = e;
            prevenir();
        }
    }

    static void attaque(int n) {
        attaque = n;
        if (etat != Etat.PAUSE) etat = Etat.MARCHE;
        prevenir();
    }

   
    static void attaqueTerminee(int n) {
        faites = n;
        totalAttaquesSession++;
        prevenir();
    }

    static void suivant() { suivants++; prevenir(); }

    static void bloque() {
        blocages++;
        etat = Etat.BLOQUE;
        prevenir();
    }

    /** Lit les réglages de l'appli dans Config. */
    static void appliquer(Context c) {
        SharedPreferences p = Reglages.prefs(c);
        Config.village = p.getString("village", "auto");
        Config.attaques = p.getInt("attaques", 14);
        Config.duree = p.getInt("duree", 29);
        Config.capitulerSiFige = p.getInt("fige", 6);
        boolean parRessource = p.getBoolean("parRessource", false);
        Config.minOr = Config.minElixir = Config.minNoir = -1;
        if (parRessource) {
            Config.butinMinTotal = 0;
            if (p.getBoolean("avecOr", true)) Config.minOr = Math.round(p.getFloat("butinOr", 1.0f) * 1_000_000);
            if (p.getBoolean("avecElixir", false)) Config.minElixir = Math.round(p.getFloat("butinElixir", 1.0f) * 1_000_000);
            if (p.getBoolean("avecNoir", true)) Config.minNoir = p.getInt("butinNoir", 8000);
        } else {
            Config.butinMinTotal = Math.round(p.getFloat("butin", 2.2f) * 1_000_000);
        }
        Config.debug = p.getBoolean("debug", false);
    }

    /** Démarre le bot (le partage d'écran et le service d'accessibilité doivent être prêts). */
    static synchronized boolean lancer(Context c) { return lancer(c, null); }

    /** `essai` : réglages à changer pour ce lancement seulement (commande adb). */
    static synchronized boolean lancer(Context c, android.os.Bundle essai) {
        if (enMarche()) return false;
        appliquer(c);
        FlowRuntime.init(c);
        fluxSeul = essai != null ? essai.getString("flux") : null;
        if ("home-attack".equals(fluxSeul) || "night-attack".equals(fluxSeul)) {
            // a built-in flow started by hand = the real attack loop of that village (Bot page settings)
            Config.village = "home-attack".equals(fluxSeul) ? "principal" : "ouvriers";
            fluxSeul = null;
            FlowRuntime.forceAttack();
        }
        if (essai != null) {
            if (essai.containsKey("attaques")) Config.attaques = essai.getInt("attaques");
            if (essai.containsKey("duree")) Config.duree = essai.getInt("duree");
            if (essai.containsKey("fige")) Config.capitulerSiFige = essai.getInt("fige");
            if (essai.containsKey("debug")) Config.debug = essai.getBoolean("debug");
            if (essai.containsKey("village")) Config.village = essai.getString("village");
        }
        arret = false;
        arretDemande = false;
        finPause();
        derniereFin = null;
        attaque = faites = suivants = blocages = totalAttaquesSession = 0;
        total = Config.attaques;
        etat = Etat.MARCHE;
        Journal.ouvrir(new File(Config.debugDossier(), "journal.txt"));
        fil = new Thread(Controle::tourner, "bot");
        fil.start();
        prevenir();
        return true;
    }

    static synchronized void arreter() {
        if (fil == null || !fil.isAlive()) return;
        arret = true;
        arretDemande = true;
        fil.interrupt();
    }

    private static void tourner() {
        String fin = null;
        try {
            TelAndroid tel = new TelAndroid();
            tel.preparer();
            if (fluxSeul != null) {                  // a flow started by hand: run it alone, then stop
                FlowRuntime.begin(tel, false);
                String r = FlowRuntime.runAlone(fluxSeul);
                fin = "Flow finished: " + r;
                Journal.log(fin);
                return;
            }
            boolean nuit = Config.village.equals("ouvriers");
            if (Config.village.equals("auto")) {
                Boolean n = Combat.detecterVillage(tel, 30);
                if (n == null) {
                    fin = "Village not recognised: open the main village, then start again.";
                    Journal.log(fin);
                    return;
                }
                Journal.log("Village detected: " + (n ? "Builder Base" : "main village"));
                nuit = n;
            }
            double duree = nuit ? 0 : Config.duree;     // base des ouvriers : combat jusqu'au bout
            FlowRuntime.begin(tel, nuit);
            while (true) {                           // a run of attacks, then what the attack flow says comes next
                int lot = FlowRuntime.batchSize(nuit, Config.attaques);
                total = lot;
                boolean fini = Combat.boucle(tel, lot, Config.debug, nuit, duree);
                if (!fini || !FlowRuntime.afterBatch(nuit)) break;
            }
            fin = "Done: " + faites + " attack(s) finished.";
        } catch (Arret a) {
            Journal.log("Stop requested.");
        } catch (Combat.Fin f) {
            fin = f.getMessage();
            Journal.log(fin);
        } catch (Bloque b) {
            fin = "Blocked: " + b.getMessage();
            Journal.log(fin);
        } catch (Throwable t) {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            fin = "Error: " + t;
            Journal.log(fin);
            for (String l : sw.toString().split("\n")) {
                if (l.contains("fr.glime")) Journal.log("    " + l.trim());
            }
        } finally {
            derniereFin = arretDemande ? null : fin;
            FlowRuntime.end();
            fluxSeul = null;
            synchronized (Controle.class) { fil = null; }
            finPause();
            etat = Etat.ARRETE;
            prevenir();
        }
    }
}
