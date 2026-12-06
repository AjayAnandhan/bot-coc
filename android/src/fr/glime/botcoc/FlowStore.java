package fr.glime.botcoc;

import android.content.Context;
import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Keeps every flow in one file on the phone (flows.json, next to the templates folder). The file
 *  is created from the assets (flows.default.json) when it does not exist yet, and loaded again
 *  at every start, so nothing has to be set up again after a reinstall or an update. */
final class FlowStore {
    private FlowStore() {}

    static final String FICHIER = "flows.json";
    static final String DEFAUT = "flows.default.json";
    static final String DOSSIER_IMAGES = "flows";

    private static final List<Flow> flows = new ArrayList<>();
    private static boolean charge = false;

    static File racine(Context c) {
        File d = c.getExternalFilesDir(null);
        return d != null ? d : c.getFilesDir();
    }

    static File fichier(Context c) { return new File(racine(c), FICHIER); }

    // ── JSON <-> flows (no Android needed) ──

    /** Reads {"flows": [...]} or a bare list. Throws if the text is not a valid flows file. */
    static List<Flow> lire(String json) throws JSONException {
        String t = json.trim();
        JSONArray a;
        if (t.startsWith("[")) {
            a = new JSONArray(t);
        } else {
            a = new JSONObject(t).getJSONArray("flows");
        }
        List<Flow> l = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) throw new JSONException("flow " + (i + 1) + " is not an object");
            l.add(Flow.fromJson(o));
        }
        return l;
    }

    static String ecrire(List<Flow> l) throws JSONException {
        JSONArray a = new JSONArray();
        for (Flow f : l) a.put(f.toJson());
        JSONObject o = new JSONObject();
        o.put("version", 1);
        o.put("flows", a);
        return o.toString(2);
    }

    // ── file ──

    private static String texte(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = i.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static List<Flow> parDefaut(Context c) {
        try {
            return lire(texte(c.getAssets().open(DEFAUT)));
        } catch (IOException | JSONException e) {
            Journal.log("Default flows unreadable: " + e.getMessage());
            return new ArrayList<>();
        }
    }

    /** The flows, loaded once per process (call `recharger` to read the file again). */
    static synchronized List<Flow> charger(Context c) {
        Config.racine = racine(c);
        if (charge) return flows;
        recharger(c);
        return flows;
    }

    static synchronized void recharger(Context c) {
        Config.racine = racine(c);
        flows.clear();
        File f = fichier(c);
        boolean ecrireApres = false;
        if (!f.isFile()) {
            flows.addAll(parDefaut(c));
            ecrireApres = true;
        } else {
            try {
                flows.addAll(lire(texte(Files.newInputStream(f.toPath()))));
            } catch (IOException | JSONException | RuntimeException e) {
                // keep what could not be read, and start again from the defaults
                File mauvais = new File(f.getParentFile(), "flows.unreadable.json");
                try {
                    Files.move(f.toPath(), mauvais.toPath(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                }
                Journal.log("flows.json was unreadable (" + e.getMessage() + "): kept as flows.unreadable.json, defaults restored.");
                flows.clear();
                flows.addAll(parDefaut(c));
                ecrireApres = true;
            }
        }
        charge = true;
        if (ecrireApres) sauver(c);
    }

    /** Writes the file (to a temporary file first, so a crash never leaves half a file). */
    static synchronized boolean sauver(Context c) {
        try {
            File f = fichier(c);
            f.getParentFile().mkdirs();
            File tmp = new File(f.getParentFile(), FICHIER + ".tmp");
            Files.write(tmp.toPath(), ecrire(flows).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException | JSONException e) {
            Journal.log("Could not save flows.json: " + e.getMessage());
            return false;
        }
    }

    /** Back to the flows shipped with the app. */
    static synchronized void reinitialiser(Context c) {
        flows.clear();
        flows.addAll(parDefaut(c));
        charge = true;
        sauver(c);
    }

    /** Replaces every flow with those of `json` (import). Throws if it is not a flows file. */
    static synchronized void remplacer(Context c, String json) throws JSONException {
        List<Flow> l = lire(json);
        flows.clear();
        flows.addAll(l);
        charge = true;
        sauver(c);
    }

    // ── pictures added by the user (templates/flows/<id>.png, found by the bot like any button) ──

    static String ajouterImage(Context c, Bitmap bmp) throws IOException {
        Config.racine = racine(c);
        String nom = DOSSIER_IMAGES + "/" + Flow.newId();
        File f = new File(Config.templates(), nom + ".png");
        f.getParentFile().mkdirs();
        try (OutputStream out = Files.newOutputStream(f.toPath())) {
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("could not write the picture");
        }
        return nom;
    }

    static boolean utilisee(String nom) {
        synchronized (FlowStore.class) {
            for (Flow f : flows) {
                if (f.watch.images.contains(nom)) return true;
                for (Flow.Step s : f.steps) for (Flow.Target t : s.targets) if (t.images.contains(nom) || t.barImages.contains(nom)) return true;
            }
        }
        return false;
    }

    /** Deletes a picture of the user once no flow uses it any more (the app's own pictures are never deleted). */
    static void oublierImage(String nom) {
        if (!nom.startsWith(DOSSIER_IMAGES + "/") || utilisee(nom)) return;
        File f = new File(Config.templates(), nom + ".png");
        if (f.isFile() && !f.delete()) Journal.log("Could not delete " + f.getName());
        Gabarits.oublier(nom);
    }

    static File fichierImage(String nom) { return new File(Config.templates(), nom + ".png"); }
}
