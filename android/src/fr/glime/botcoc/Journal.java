package fr.glime.botcoc;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The bot's log: shown in the app, kept in journal.txt and printed to the console.
 *  It always holds the LAST 100 lines, and keeps them when the bot or the app is restarted: the
 *  file is read back when it is opened, and new lines are added to it, never started over. */
final class Journal {
    private Journal() {}

    interface Ecouteur { void ligne(String ligne); }

    /** Number of lines kept. */
    static final int MAX = 100;
    /** The file may grow this many lines past MAX before it is cut back to the last MAX. */
    private static final int MARGE = 50;

    private static final ArrayDeque<String> lignes = new ArrayDeque<>();
    private static final List<Ecouteur> ecouteurs = new ArrayList<>();
    private static File cible;
    private static Writer fichier;
    private static int ajoutees = 0;
    private static String dateDerniere = "";
    static boolean console = false;

    /** Opens journal.txt: reads the last lines already in it, then adds to it. Calling it again
     *  for the same file does nothing (the history is kept). */
    static synchronized void ouvrir(File f) {
        if (f.equals(cible) && fichier != null) return;
        fermer();
        cible = f;
        if (lignes.isEmpty()) lireFichier(f);
        reecrire();
    }

    private static void lireFichier(File f) {
        try {
            if (!f.isFile()) return;
            List<String> lues = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            for (int i = Math.max(0, lues.size() - MAX); i < lues.size(); i++) lignes.addLast(lues.get(i));
        } catch (IOException | RuntimeException e) {
            lignes.clear();       // an unreadable file is replaced by the lines that follow
        }
    }

    /** Writes exactly the last MAX lines to the file and keeps it open for the next ones. */
    private static void reecrire() {
        if (cible == null) return;
        try {
            if (fichier != null) {
                try { fichier.close(); } catch (IOException ignored) {}
                fichier = null;
            }
            cible.getParentFile().mkdirs();
            Writer w = new OutputStreamWriter(new FileOutputStream(cible, false), StandardCharsets.UTF_8);
            for (String l : lignes) w.write(l + "\n");
            w.flush();
            fichier = w;
            ajoutees = 0;
        } catch (IOException e) {
            fichier = null;
        }
    }

    static synchronized void fermer() {
        if (fichier != null) {
            try { fichier.close(); } catch (IOException ignored) {}
            fichier = null;
        }
    }

    /** Forgets everything in memory and closes the file (for tests). */
    static synchronized void reinitialiser() {
        fermer();
        lignes.clear();
        cible = null;
        ajoutees = 0;
        dateDerniere = "";
    }

    static String heure() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    private static void ajouter(String l, List<String> neuves) {
        lignes.addLast(l);
        while (lignes.size() > MAX) lignes.removeFirst();
        neuves.add(l);
        if (fichier != null) {
            try {
                fichier.write(l + "\n");
                fichier.flush();
                if (++ajoutees >= MARGE) reecrire();
            } catch (IOException e) {
                fichier = null;
            }
        }
    }

    /** One line in the log. A message is always one line (line breaks become " | "). */
    static void log(String message) {
        String propre = String.valueOf(message).replace("\r", "").replace("\n", " | ");
        Date maintenant = new Date();
        List<String> neuves = new ArrayList<>();
        List<Ecouteur> copie;
        synchronized (Journal.class) {
            String jour = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(maintenant);
            if (!jour.equals(dateDerniere)) {
                dateDerniere = jour;
                ajouter("--- " + jour + " ---", neuves);
            }
            ajouter(new SimpleDateFormat("HH:mm:ss", Locale.US).format(maintenant) + " " + propre, neuves);
            copie = new ArrayList<>(ecouteurs);
        }
        for (String l : neuves) {
            if (console) System.out.println(l);
            for (Ecouteur e : copie) e.ligne(l);
        }
    }

    static synchronized List<String> dernieres(int n) {
        List<String> tout = new ArrayList<>(lignes);
        return tout.subList(Math.max(0, tout.size() - n), tout.size());
    }

    static synchronized void ecouter(Ecouteur e) { ecouteurs.add(e); }

    static synchronized void oublier(Ecouteur e) { ecouteurs.remove(e); }
}
