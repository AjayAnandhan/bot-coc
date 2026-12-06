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
    static volatile int attaque = 0, total = 0, faites = 0, suivants = 0, blocages = 0;
    private static volatile long debutMs = 0;
    static volatile boolean arretDemande = false;
    static volatile String derniereFin = null;
    private static Thread fil;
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
    }

    static synchronized boolean enMarche() { return fil != null && fil.isAlive(); }

    static void etat(Etat e) {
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

    static void faite(int n) { faites = n; prevenir(); }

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
        Journal.ouvrir(new File(Config.debugDossier(), "journal.txt"));
        debutMs = System.currentTimeMillis();
        Journal.log("===== BOT STARTED =====");
        FlowEngine.charger(c);          // writes the state of every flow to the log
        FlowEngine.seul = essai != null ? essai.getString("flow") : null;
        if (essai != null) {
            if (essai.containsKey("attaques")) Config.attaques = essai.getInt("attaques");
            if (essai.containsKey("duree")) Config.duree = essai.getInt("duree");
            if (essai.containsKey("fige")) Config.capitulerSiFige = essai.getInt("fige");
            if (essai.containsKey("debug")) Config.debug = essai.getBoolean("debug");
            if (essai.containsKey("village")) Config.village = essai.getString("village");
        }
        arret = false;
        arretDemande = false;
        derniereFin = null;
        attaque = faites = suivants = blocages = 0;
        total = Config.attaques;
        etat = Etat.MARCHE;
        Journal.log("Settings: village=" + Config.village + " · attacks=" + (Config.attaques == 0 ? "endless" : String.valueOf(Config.attaques))
                + " · surrender after=" + (Config.duree > 0 ? Math.round(Config.duree) + " s" : "never")
                + " · surrender if frozen=" + (Config.capitulerSiFige > 0 ? Config.capitulerSiFige + " s" : "never")
                + " · debug=" + (Config.debug ? "on" : "off"));
        Journal.log("Mode: " + (FlowEngine.seul != null ? "run one flow once" : "attack loop (flows decide what happens between attacks)"));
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
            Journal.log("Screen sharing is on and the game is in front: ready");
            if (FlowEngine.seul != null) {
                FlowEngine.executerSeul(tel);
                fin = "Done: the flow finished.";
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
            Combat.boucle(tel, FlowEngine.attaques(Config.attaques, nuit), Config.debug, nuit, duree);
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
            long secondes = Math.max(0, (System.currentTimeMillis() - debutMs) / 1000);
            Journal.log("===== BOT STOPPED: " + (arretDemande ? "you stopped it (Stop button, notification or volume-down)" : fin != null ? fin : "ended")
                    + " · ran " + (secondes / 60) + " min " + (secondes % 60) + " s · " + faites + " attack(s) done · "
                    + suivants + " village(s) skipped · " + blocages + " block(s) =====");
            derniereFin = arretDemande ? null : fin;
            synchronized (Controle.class) { fil = null; }
            etat = Etat.ARRETE;
            prevenir();
        }
    }
}
