package fr.glime.botcoc;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /** Version of the flows file format and of the default flows: raised when a new default flow is added. */
    static final int VERSION = 3;

    static int versionDe(String json) {
        try {
            String t = json.trim();
            return t.startsWith("{") ? new JSONObject(t).optInt("version", 1) : 1;
        } catch (JSONException e) {
            return 1;
        }
    }

    static String ecrire(List<Flow> l) throws JSONException {
        JSONArray a = new JSONArray();
        for (Flow f : l) a.put(f.toJson());
        JSONObject o = new JSONObject();
        o.put("version", VERSION);
        o.put("flows", a);
        return o.toString(2);
    }

    // ── file ──

    static String contenu(File f) throws IOException { return texte(Files.newInputStream(f.toPath())); }

    private static String texte(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = i.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String texteDefaut(Context c) throws IOException { return texte(c.getAssets().open(DEFAUT)); }

    private static List<Flow> parDefaut(Context c) {
        try {
            return lire(texteDefaut(c));
        } catch (IOException | JSONException e) {
            Journal.log("Default flows unreadable: " + e.getMessage());
            return new ArrayList<>();
        }
    }

    /** An older flows.json: adds the default flows it does not have yet (never touches yours), and
     *  drops the empty "Wall upgrade" placeholder of the first version if it was never filled in. */
    private static boolean mettreAJour(Context c) {
        boolean change = false;
        for (int i = flows.size() - 1; i >= 0; i--) {
            Flow f = flows.get(i);
            if (f.id.equals("default-walls") && f.manque() > 0) {
                flows.remove(i);
                Journal.log("Removed the empty first-version flow '" + f.name + "' (replaced by a complete one)");
                change = true;
            }
        }
        // version 3: the wall upgrade starts when the storage is full (not every N attacks) and tries every wall
        // card; the old picture-triggered "full storage" flows are removed
        for (int i = flows.size() - 1; i >= 0; i--) {
            Flow f = flows.get(i);
            String n = f.name.toLowerCase(java.util.Locale.ROOT);
            boolean ancien = f.id.equals("default-walls-build")
                    || (f.trigger.equals("image") && (n.contains("storage") || n.contains("full") || n.contains("plein")));
            if (ancien) {
                flows.remove(i);
                Journal.log("Removed the old flow '" + f.name + "' (replaced by the storage-capacity check)");
                change = true;
            }
        }
        for (Flow d : parDefaut(c)) {
            boolean la = false;
            for (Flow f : flows) if (f.id.equals(d.id)) la = true;
            if (!la) {
                flows.add(d);
                Journal.log("Added the new default flow '" + d.name + "'");
                change = true;
            }
        }
        return change;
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
                String txt = texte(Files.newInputStream(f.toPath()));
                flows.addAll(lire(txt));
                if (versionDe(txt) < VERSION) {
                    mettreAJour(c);
                    ecrireApres = true;
                }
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

    /** A picture whose name ends in _r1296 was cut from a screen whose long side was 1296 pixels. */
    private static final Pattern REF = Pattern.compile("_r(\\d{3,5})$");
    /** The pictures a user added with the crop tool: flows/<8 characters>[_r<size>]. */
    private static final Pattern UTILISATEUR = Pattern.compile("^flows/[0-9a-f]{8}(_r\\d{3,5})?$");
    private static final Map<String, String> echelles = new HashMap<>();

    /** The size (long side, in pixels) of the screen the picture was cut from, or 0 if it does not say. */
    static int refDe(String nom) {
        Matcher m = REF.matcher(nom);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /** How much to resize a picture cut from a screen of `ref` pixels for a screen of `longueur` pixels. */
    static double facteur(int ref, int longueur) { return ref <= 0 || longueur <= 0 ? 1.0 : (double) longueur / ref; }

    /** The name of the picture to look for on a screen whose long side is `longueur` pixels: the
     *  picture itself when it already has the right size, else a resized copy (made once). */
    static synchronized String pourEcran(String nom, int longueur) {
        int ref = refDe(nom);
        double k = facteur(ref, longueur);
        if (ref == 0 || Math.abs(k - 1.0) <= 0.03) return nom;
        String cle = nom + "@" + longueur;
        String connu = echelles.get(cle);
        if (connu != null) return connu;
        String neuf = DOSSIER_IMAGES + "/_x" + longueur + "/" + nom.replace('/', '_');
        File sortie = new File(Config.templates(), neuf + ".png");
        File source = fichierImage(nom);
        try {
            if (!sortie.isFile() || sortie.lastModified() < source.lastModified()) {
                Bitmap b = BitmapFactory.decodeFile(source.getPath());
                if (b == null) return nom;
                Bitmap r = Bitmap.createScaledBitmap(b, Math.max(2, (int) Math.round(b.getWidth() * k)), Math.max(2, (int) Math.round(b.getHeight() * k)), true);
                sortie.getParentFile().mkdirs();
                try (OutputStream out = Files.newOutputStream(sortie.toPath())) {
                    if (!r.compress(Bitmap.CompressFormat.PNG, 100, out)) return nom;
                }
            }
        } catch (IOException | RuntimeException e) {
            Journal.log("Could not resize picture " + nom + ": " + e.getMessage());
            return nom;
        }
        echelles.put(cle, neuf);
        return neuf;
    }

    /** Saves a cut-out picture. `refLong` = the long side of the screenshot it was cut from. */
    static String ajouterImage(Context c, Bitmap bmp, int refLong) throws IOException {
        Config.racine = racine(c);
        String nom = DOSSIER_IMAGES + "/" + Flow.newId() + (refLong > 0 ? "_r" + refLong : "");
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
        if (!UTILISATEUR.matcher(nom).matches() || utilisee(nom)) return;
        File f = new File(Config.templates(), nom + ".png");
        if (f.isFile() && !f.delete()) Journal.log("Could not delete " + f.getName());
        Gabarits.oublier(nom);
    }

    static File fichierImage(String nom) { return new File(Config.templates(), nom + ".png"); }
}
