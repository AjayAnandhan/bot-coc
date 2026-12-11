package fr.glime.botcoc;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Editor of one flow: its name and trigger, how it repeats, and its steps (what to do, which image
 *  to look for, what happens next). Every change is saved on the spot to flows.json. Nothing here makes
 *  the bot run the flow yet. */
public final class FlowEditorActivity extends Activity {
    static final String EXTRA_ID = "flow";
    private static final int DEMANDE_IMAGE = 41;
    private static final long MAX_PIXELS = 12_000_000L;

    private FlowStore s;
    private String id;
    private ScrollView defile;
    private LinearLayout col;
    private final Set<String> ouvertes = new HashSet<>();
    private String etapeImage = "";
    private final Set<String> avancees = new HashSet<>();      // steps whose advanced options are shown
    private TextView boutonLancer;
    private FlowLogView journal;
    private final Controle.Ecouteur ecouteurBot = () -> runOnUiThread(this::majLancer);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable sauver = () -> {
        if (s != null) s.save();
    };

    private JSONObject flow() { return s.flow(id); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.NOIR);
        getWindow().setNavigationBarColor(Ui.NOIR);
        id = getIntent().getStringExtra(EXTRA_ID);
        try {
            s = FlowsActivity.magasin(this);
        } catch (RuntimeException e) {
            finish();
            return;
        }
        if (id == null || flow() == null) {
            finish();
            return;
        }
        if (b != null) {
            etapeImage = b.getString("etapeImage", "");
            ArrayList<String> o = b.getStringArrayList("ouvertes");
            if (o != null) ouvertes.addAll(o);
        } else {
            JSONArray st = s.steps(flow());
            if (st.length() == 1) ouvertes.add(st.optJSONObject(0).optString("id"));
        }
        defile = new ScrollView(this);
        defile.setBackgroundColor(Ui.NOIR);
        defile.setFillViewport(true);
        defile.setDescendantFocusability(ScrollView.FOCUS_BEFORE_DESCENDANTS);
        col = Ui.colonne(this);
        col.setPadding(Ui.px(this, 16), Ui.px(this, 20), Ui.px(this, 16), Ui.px(this, 28));
        defile.addView(col);
        setContentView(defile);
        afficher();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("etapeImage", etapeImage);
        out.putStringArrayList("ouvertes", new ArrayList<>(ouvertes));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Controle.ecouter(ecouteurBot);
        if (journal != null) journal.start();
        majLancer();
    }

    @Override
    protected void onPause() {
        Controle.oublier(ecouteurBot);
        if (journal != null) journal.stop();
        main.removeCallbacks(sauver);
        if (s != null) s.save();
        super.onPause();
    }

    // ------------------------------------------------------------------ small helpers

    private void ecrire(JSONObject o, String cle, Object v) {
        try {
            o.put(cle, v);
        } catch (JSONException ignored) {
        }
        s.marquer();
        main.removeCallbacks(sauver);
        main.postDelayed(sauver, 500);
    }

    private static int entier(String t, int defaut) {
        try {
            return Integer.parseInt(t.trim());
        } catch (NumberFormatException e) {
            return defaut;
        }
    }

    private static long longue(String t, long defaut) {
        try {
            return Long.parseLong(t.trim());
        } catch (NumberFormatException e) {
            return defaut;
        }
    }

    private static double reel(String t, double defaut) {
        try {
            return Double.parseDouble(t.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return defaut;
        }
    }

    /** Rebuilds the whole page from the data, keeping the scroll position. */
    private void afficher() {
        int y = defile.getScrollY();
        col.removeAllViews();
        JSONObject f = flow();
        if (f == null) {
            finish();
            return;
        }
        entete(f);
        problemes(f);
        general(f);
        quand(f);
        repetition(f);
        etapes(f);
        pied();
        defile.post(() -> defile.scrollTo(0, y));
    }

    private void bloc(String titre, LinearLayout contenu) {
        col.addView(Ui.section(this, titre), Ui.lp(this, -1, -2, 22));
        col.addView(contenu, Ui.lp(this, -1, -2, 8));
    }

    private LinearLayout.LayoutParams haut(float dp) { return Ui.lp(this, -1, -2, dp); }

    // ------------------------------------------------------------------ header and menu

    private void entete(JSONObject f) {
        LinearLayout tete = Ui.ligne(this);
        tete.addView(Ui.petitBouton(this, "\u2190", Ui.BLANC, this::finish));
        TextView t = Ui.texte(this, 20, Ui.BLANC, true);
        t.setText(f.optBoolean("builtin") ? "Built-in flow" : "Flow");
        t.setPadding(Ui.px(this, 12), 0, 0, 0);
        tete.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        tete.addView(Ui.petitBouton(this, "More \u22EF", Ui.BLANC, () -> menu(f)));
        col.addView(tete);
    }

    private void menu(JSONObject f) {
        boolean integre = f.optBoolean("builtin");
        List<String> l = new ArrayList<>();
        l.add("Duplicate this flow");
        l.add("Move up in the list");
        l.add("Move down in the list");
        l.add(integre ? "Restore the original steps" : "Delete this flow");
        new AlertDialog.Builder(this).setItems(l.toArray(new String[0]), (d, which) -> {
            switch (which) {
                case 0: {
                    JSONObject n = s.duplicate(id);
                    if (n == null) {
                        Toast.makeText(this, "Could not duplicate the flow.", Toast.LENGTH_SHORT).show();
                        break;
                    }
                    Intent i = new Intent(this, FlowEditorActivity.class);
                    i.putExtra(EXTRA_ID, n.optString("id"));
                    startActivity(i);
                    break;
                }
                case 1:
                    s.move(id, -1);
                    Toast.makeText(this, "Moved up.", Toast.LENGTH_SHORT).show();
                    break;
                case 2:
                    s.move(id, 1);
                    Toast.makeText(this, "Moved down.", Toast.LENGTH_SHORT).show();
                    break;
                default:
                    if (integre) {
                        confirmer("Restore the original steps?", "This flow goes back to its original steps and buttons.", "Restore", () -> {
                            s.restoreBuiltin(id);
                            ouvertes.clear();
                            afficher();
                        });
                    } else {
                        confirmer("Delete this flow?", "\u201C" + f.optString("name") + "\u201D will be removed. Flows that used it will forget it.", "Delete", () -> {
                            s.remove(id);
                            finish();
                        });
                    }
            }
        }).setNegativeButton("Cancel", null).show();
    }

    private void confirmer(String titre, String message, String bouton, Runnable oui) {
        new AlertDialog.Builder(this).setTitle(titre).setMessage(message)
                .setPositiveButton(bouton, (d, w) -> oui.run()).setNegativeButton("Cancel", null).show();
    }

    private void problemes(JSONObject f) {
        List<String> p = s.problems(f);
        if (p.isEmpty()) return;
        LinearLayout c = Ui.colonne(this);
        c.setBackground(Ui.fond(this, Ui.NOIR, 10, Ui.ROUGE, true));
        c.setPadding(Ui.px(this, 12), Ui.px(this, 8), Ui.px(this, 12), Ui.px(this, 8));
        TextView t = Ui.texte(this, 13, Ui.ROUGE, false);
        StringBuilder sb = new StringBuilder("To fill in before this flow can run:");
        for (String x : p) sb.append("\n\u2022 ").append(x);
        t.setText(sb);
        c.addView(t);
        col.addView(c, haut(14));
    }

    // ------------------------------------------------------------------ general / trigger / repeat

    private void general(JSONObject f) {
        LinearLayout c = Ui.carte(this);
        c.addView(Ui.champ(this, "Name", f.optString("name"), "Flow name", Ui.TEXTE_SIMPLE, v -> ecrire(f, "name", v)));
        c.addView(Ui.champ(this, "Note (optional)", f.optString("note"), "What this flow is for", Ui.TEXTE_LONG, v -> ecrire(f, "note", v)), haut(10));
        if (f.optBoolean("builtin")) {
            TextView b = Ui.texte(this, 12, Ui.VIOLET_CLAIR, false);
            b.setText("Built-in attack flow: the steps run the original code of the bot. Replacing a button image on a step changes the button the loop looks for; "
                    + "the other options of those steps are not used. Switching the flow off stops the bot from attacking in this village (the automations keep running).");
            c.addView(b, haut(8));
        }
        c.addView(Ui.interrupteur(this, "Enabled", f.optBoolean("enabled", true), on -> ecrire(f, "enabled", on)), haut(10));
        c.addView(Ui.choix(this, "Village", labels(FlowStore.VILLAGES), keys(FlowStore.VILLAGES), f.optString("village"), v -> {
            ecrire(f, "village", v);
            afficher();
        }), haut(10));
        bloc("General", c);
    }

    private void quand(JSONObject f) {
        JSONObject t = f.optJSONObject("trigger");
        LinearLayout c = Ui.carte(this);
        c.addView(Ui.choix(this, "Start this flow", labels(FlowStore.TRIGGERS), keys(FlowStore.TRIGGERS), t.optString("type"), v -> {
            ecrire(t, "type", v);
            afficher();
        }));
        String type = t.optString("type");
        if (type.equals("after_flow")) {
            c.addView(choixFlow("Runs after", t.optString("flow"), true, v -> {
                ecrire(t, "flow", v);
                afficher();
            }), haut(10));
        }
        if (type.equals("storage_full")) {
            TextView r = Ui.texte(this, 12, Ui.DOUX, false);
            r.setText("Storage (any of them)");
            c.addView(r, haut(10));
            for (String[] res : FlowStore.RESOURCES) {
                if (res[0].equals("dark")) continue;                     // the bot reads the gold and elixir bars
                c.addView(Ui.interrupteur(this, res[1], contient(t.optJSONArray("resources"), res[0]), on -> {
                    basculer(t, res[0], on);
                    afficher();
                }), haut(2));
            }
            c.addView(Ui.champ(this, "Counts as full from (% of the capacity, 100 = exactly full)", String.valueOf(t.optInt("percent", 100)), "100", Ui.NOMBRE,
                    v -> ecrire(t, "percent", FlowStore.clamp(entier(v, 100), 50, 100))), haut(10));
            TextView h = Ui.texte(this, 12, Ui.DOUX, false);
            h.setText("After every attack the bot reads the amount on the gold and elixir bars, then taps the bar to read the capacity (the Max. line) the game shows. Full means the amount reaches the capacity.");
            c.addView(h, haut(6));
        }
        if (type.equals("unknown_screen")) {
            c.addView(Ui.champ(this, "Screen not recognised for (seconds)", String.valueOf(t.optInt("seconds", 20)), "20", Ui.NOMBRE,
                    v -> ecrire(t, "seconds", FlowStore.clamp(entier(v, 20), 1, 3600))), haut(10));
        }
        if (type.equals("interval")) {
            c.addView(Ui.champ(this, "Every (minutes)", String.valueOf(t.optInt("minutes", 30)), "30", Ui.NOMBRE,
                    v -> ecrire(t, "minutes", FlowStore.clamp(entier(v, 30), 1, 1440))), haut(10));
        }
        if (!type.equals("manual")) {
            c.addView(Ui.interrupteur(this, "Pause the other flows while this one runs", f.optBoolean("pauseOthers", true),
                    on -> ecrire(f, "pauseOthers", on)), haut(12));
            c.addView(Ui.champ(this, "Wait this long before it can start again (minutes, 0 = no wait)", String.valueOf(f.optInt("cooldown")), "0", Ui.NOMBRE,
                    v -> ecrire(f, "cooldown", FlowStore.clamp(entier(v, 0), 0, 1440))), haut(10));
        }
        c.addView(Ui.champ(this, "Gold to keep in reserve (0 = none): steps that spend gold leave at least this much", String.valueOf(f.optLong("goldReserve")), "0", Ui.NOMBRE,
                v -> ecrire(f, "goldReserve", Math.max(0L, Math.min(1_000_000_000L, longue(v, 0))))), haut(10));
        c.addView(Ui.champ(this, "Stop it after (minutes, 0 = no limit)", String.valueOf(f.optInt("maxMinutes")), "0", Ui.NOMBRE,
                v -> ecrire(f, "maxMinutes", FlowStore.clamp(entier(v, 0), 0, 1440))), haut(10));
        bloc("When to run", c);
    }

    private void repetition(JSONObject f) {
        JSONObject r = f.optJSONObject("repeat");
        LinearLayout c = Ui.carte(this);
        c.addView(Ui.choix(this, "Repeat", labels(FlowStore.REPEATS), keys(FlowStore.REPEATS), r.optString("mode"), v -> {
            ecrire(r, "mode", v);
            afficher();
        }));
        if (r.optString("mode").equals("count")) {
            c.addView(Ui.champ(this, f.optBoolean("builtin") ? "Number of attacks" : "Number of times", String.valueOf(r.optInt("count", 1)), "1", Ui.NOMBRE,
                    v -> ecrire(r, "count", FlowStore.clamp(entier(v, 1), 1, 9999))), haut(10));
        }
        List<String> lib = new ArrayList<>(), val = new ArrayList<>();
        lib.add("Go back to what the bot was doing");
        val.add("resume");
        lib.add("Stop the bot");
        val.add("stop");
        JSONArray fl = s.flows();
        for (int i = 0; i < fl.length(); i++) {
            JSONObject o = fl.optJSONObject(i);
            if (o != null && !o.optString("id").equals(id)) {
                lib.add("Run flow: " + o.optString("name"));
                val.add("flow:" + o.optString("id"));
            }
        }
        c.addView(Ui.choix(this, "When it is finished", lib.toArray(new String[0]), val.toArray(new String[0]),
                f.optString("onFinish", "resume"), v -> {
                    ecrire(f, "onFinish", v);
                    afficher();
                }), haut(10));
        if (f.optBoolean("builtin")) {
            TextView b = Ui.texte(this, 12, Ui.VIOLET_CLAIR, false);
            b.setText("For this attack flow, \u201CRepeat\u201D is how many attacks make one run (\u201CFollow the attack count of the Bot page\u201D uses the number set on the Bot page). "
                    + "When the run is done, the flows set to follow it start, then the flow chosen in \u201CWhen it is finished\u201D; "
                    + "\u201CGo back to what the bot was doing\u201D starts another run of attacks, \u201CStop the bot\u201D ends it.");
            c.addView(b, haut(10));
        }
        bloc("Repeat and finish", c);
    }

    private LinearLayout choixFlow(String titre, String courant, boolean vide, java.util.function.Consumer<String> change) {
        List<String> lib = new ArrayList<>(), val = new ArrayList<>();
        if (vide) {
            lib.add("Choose a flow\u2026");
            val.add("");
        }
        JSONArray fl = s.flows();
        for (int i = 0; i < fl.length(); i++) {
            JSONObject o = fl.optJSONObject(i);
            if (o != null && !o.optString("id").equals(id)) {
                lib.add(o.optString("name"));
                val.add(o.optString("id"));
            }
        }
        return Ui.choix(this, titre, lib.toArray(new String[0]), val.toArray(new String[0]), courant, change);
    }

    private static boolean contient(JSONArray a, String k) {
        for (int i = 0; a != null && i < a.length(); i++) if (a.optString(i).equals(k)) return true;
        return false;
    }

    private void basculer(JSONObject t, String k, boolean on) {
        JSONArray a = t.optJSONArray("resources"), n = new JSONArray();
        for (int i = 0; a != null && i < a.length(); i++) if (!a.optString(i).equals(k)) n.put(a.optString(i));
        if (on) n.put(k);
        ecrire(t, "resources", n);
    }

    private static String[] labels(String[][] t) {
        String[] r = new String[t.length];
        for (int i = 0; i < t.length; i++) r[i] = t[i][1];
        return r;
    }

    private static String[] keys(String[][] t) {
        String[] r = new String[t.length];
        for (int i = 0; i < t.length; i++) r[i] = t[i][0];
        return r;
    }

    // ------------------------------------------------------------------ steps

    private void etapes(JSONObject f) {
        JSONArray a = s.steps(f);
        col.addView(Ui.section(this, "Steps (" + a.length() + ")"), Ui.lp(this, -1, -2, 22));
        for (int i = 0; i < a.length(); i++) {
            JSONObject st = a.optJSONObject(i);
            if (st != null) col.addView(carteEtape(f, st, i), haut(8));
        }
        col.addView(Ui.bouton(this, "+ Add step", true, () -> ajouterEtape(f)), haut(12));
    }

    private void ajouterEtape(JSONObject f) {
        String[] lib = new String[FlowStore.ACTIONS.length];
        for (int i = 0; i < lib.length; i++) lib[i] = FlowStore.ACTIONS[i].title + "\n" + FlowStore.ACTIONS[i].hint;
        new AlertDialog.Builder(this).setTitle("What should this step do?").setItems(lib, (d, which) -> {
            JSONObject n = s.addStep(f, FlowStore.ACTIONS[which].key, -1);
            ouvertes.add(n.optString("id"));
            afficher();
            defile.post(() -> defile.fullScroll(View.FOCUS_DOWN));
        }).setNegativeButton("Cancel", null).show();
    }

    private String resume(JSONObject st) {
        FlowStore.Action ac = FlowStore.action(st.optString("action"));
        String d;
        switch (ac.key) {
            case "tap_point":
                d = st.optInt("x") + "%, " + st.optInt("y") + "%";
                break;
            case "swipe":
                d = st.optInt("x") + "%," + st.optInt("y") + "% \u2192 " + st.optInt("x2") + "%," + st.optInt("y2") + "%";
                break;
            case "wait":
                d = st.optDouble("seconds") + " s";
                break;
            case "run_flow": {
                JSONObject o = s.flow(st.optString("flow"));
                d = o == null ? "no flow chosen" : o.optString("name");
                break;
            }
            case "builtin":
                d = FlowStore.label(FlowStore.ROUTINES, st.optString("routine"));
                break;
            case "end":
                d = st.optString("result").equals("fail") ? "as failure" : st.optString("result").equals("done") ? "done: stop repeating" : "as success";
                break;
            case "back":
                d = "";
                break;
            case "check_amount":
                d = FlowStore.label(FlowStore.RESOURCES, st.optString("resource")) + " \u00B7 " + imageNom(st);
                break;
            default:
                d = ac.image ? imageNom(st) : "";
        }
        return d.isEmpty() ? ac.title : ac.title + "  \u00B7  " + d;
    }

    private String imageNom(JSONObject st) {
        JSONObject im = st.optJSONObject("image");
        if (im == null || im.optString("kind").equals("none")) return "no image";
        if (im.optString("kind").equals("builtin")) return "built-in \u201C" + im.optString("ref") + "\u201D";
        return im.optString("ref");
    }

    private LinearLayout carteEtape(JSONObject f, JSONObject st, int index) {
        final String sid = st.optString("id");
        boolean ouverte = ouvertes.contains(sid);
        boolean actif = st.optBoolean("enabled", true);
        LinearLayout c = Ui.carte(this);
        c.setAlpha(actif ? 1f : 0.55f);
        LinearLayout tete = Ui.ligne(this);
        TextView n = Ui.texte(this, 13, Ui.BLANC, true);
        n.setText(String.valueOf(index + 1));
        n.setGravity(Gravity.CENTER);
        n.setBackground(Ui.fond(this, Ui.VIOLET, 14, Ui.VIOLET, false));
        tete.addView(n, new LinearLayout.LayoutParams(Ui.px(this, 28), Ui.px(this, 28)));
        LinearLayout t = Ui.colonne(this);
        t.setPadding(Ui.px(this, 10), 0, Ui.px(this, 6), 0);
        TextView nom = Ui.texte(this, 15, Ui.BLANC, true);
        nom.setText(st.optString("name"));
        t.addView(nom);
        TextView sous = Ui.texte(this, 12, Ui.DOUX, false);
        sous.setText(resume(st));
        t.addView(sous);
        tete.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        FlowStore.Action ac = FlowStore.action(st.optString("action"));
        JSONObject im = st.optJSONObject("image");
        boolean sans = ac.image && actif && (im == null || im.optString("kind").equals("none"));
        if (sans) {
            TextView w = Ui.texte(this, 16, Ui.ROUGE, true);
            w.setText("\u26A0 ");
            tete.addView(w);
        }
        TextView fleche = Ui.texte(this, 16, Ui.VIOLET_CLAIR, false);
        fleche.setText(ouverte ? "\u25B4" : "\u25BE");
        tete.addView(fleche);
        tete.setOnClickListener(v -> {
            if (!ouvertes.remove(sid)) ouvertes.add(sid);
            afficher();
        });
        c.addView(tete);
        if (!ouverte) return c;

        c.addView(Ui.champ(this, "Step name", st.optString("name"), "Step name", Ui.TEXTE_SIMPLE, v -> ecrire(st, "name", v)), haut(12));
        String[] ak = new String[FlowStore.ACTIONS.length], al = new String[ak.length];
        for (int i = 0; i < ak.length; i++) {
            ak[i] = FlowStore.ACTIONS[i].key;
            al[i] = FlowStore.ACTIONS[i].title;
        }
        c.addView(Ui.choix(this, "What to do", al, ak, ac.key, v -> {
            ecrire(st, "action", v);
            afficher();
        }), haut(10));
        champsAction(c, f, st, ac.key);
        if (ac.image || ac.key.equals("scroll_find")) options(c, st, ac.key);
        if (!ac.key.equals("end")) {
            c.addView(Ui.champ(this, "Wait after this step (milliseconds)", String.valueOf(st.optInt("waitAfter")), "500", Ui.NOMBRE,
                    v -> ecrire(st, "waitAfter", FlowStore.clamp(entier(v, 500), 0, 60000))), haut(10));
            boolean detecte = ac.key.equals("tap_image") || ac.key.equals("wait_image") || ac.key.equals("if_image")
                    || ac.key.equals("scroll_find") || ac.key.equals("check_amount") || ac.key.equals("run_flow") || ac.key.equals("builtin");
            String okTitre = ac.key.equals("if_image") ? "If the image is found" : ac.key.equals("check_amount") ? "If there is enough (bright)" : detecte ? "If it worked" : "Then";
            String koTitre = ac.key.equals("if_image") ? "If the image is not found" : ac.key.equals("check_amount") ? "If not enough (dark)" : "If it failed";
            c.addView(cible(f, st, "ok", okTitre), haut(10));
            if (detecte) c.addView(cible(f, st, "fail", koTitre), haut(10));
        }
        c.addView(Ui.interrupteur(this, "Step enabled", actif, on -> {
            ecrire(st, "enabled", on);
            afficher();
        }), haut(12));

        LinearLayout rang = Ui.ligne(this);
        rang.addView(Ui.petitBouton(this, "\u25B2 Up", Ui.BLANC, () -> {
            s.moveStep(f, sid, -1);
            afficher();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        rang.addView(Ui.espace(this, 6));
        rang.addView(Ui.petitBouton(this, "\u25BC Down", Ui.BLANC, () -> {
            s.moveStep(f, sid, 1);
            afficher();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        rang.addView(Ui.espace(this, 6));
        rang.addView(Ui.petitBouton(this, "Copy", Ui.BLANC, () -> {
            JSONObject n2 = s.duplicateStep(f, sid);
            if (n2 != null) ouvertes.add(n2.optString("id"));
            afficher();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        rang.addView(Ui.espace(this, 6));
        rang.addView(Ui.petitBouton(this, "Delete", Ui.ROUGE, () -> confirmer("Delete this step?",
                "\u201C" + st.optString("name") + "\u201D will be removed. Steps that jumped to it will go to the next step instead.", "Delete", () -> {
                    s.removeStep(f, sid);
                    ouvertes.remove(sid);
                    afficher();
                })), new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(rang, haut(12));
        return c;
    }

    /** "What happens next" picker: next step, stop, another step of this flow, or another flow. */
    private LinearLayout cible(JSONObject f, JSONObject st, String cle, String titre) {
        List<String> lib = new ArrayList<>(), val = new ArrayList<>();
        lib.add("Continue with the next step");
        val.add("next");
        lib.add("Stop this flow");
        val.add("stop");
        JSONArray a = s.steps(f);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !o.optString("id").equals(st.optString("id"))) {
                lib.add("Go to step " + (i + 1) + ": " + o.optString("name"));
                val.add("step:" + o.optString("id"));
            }
        }
        JSONArray fl = s.flows();
        for (int i = 0; i < fl.length(); i++) {
            JSONObject o = fl.optJSONObject(i);
            if (o != null && !o.optString("id").equals(id)) {
                lib.add("Run flow: " + o.optString("name"));
                val.add("flow:" + o.optString("id"));
            }
        }
        return Ui.choix(this, titre, lib.toArray(new String[0]), val.toArray(new String[0]), st.optString(cle), v -> {
            ecrire(st, cle, v);
            afficher();
        });
    }

    private void champsAction(LinearLayout c, JSONObject f, JSONObject st, String action) {
        switch (action) {
            case "tap_image":
                champImage(c, st, "Button to find and tap");
                curseurMatch(c, st);
                delai(c, st, "Give up after (seconds)", "timeout");
                break;
            case "wait_image":
                champImage(c, st, "Wait until this shows up");
                curseurMatch(c, st);
                delai(c, st, "Give up after (seconds)", "timeout");
                break;
            case "if_image":
                champImage(c, st, "Is this on the screen?");
                curseurMatch(c, st);
                delai(c, st, "Look for it for (seconds)", "timeout");
                break;
            case "scroll_find":
                champImage(c, st, "Scroll until this is found");
                c.addView(Ui.choix(this, "Scroll direction", labels(FlowStore.DIRECTIONS), keys(FlowStore.DIRECTIONS), st.optString("direction"),
                        v -> ecrire(st, "direction", v)), haut(10));
                nombre(c, st, "Scroll at most (times)", "maxScrolls", 1, 100);
                curseurMatch(c, st);
                c.addView(Ui.interrupteur(this, "Tap it once found", st.optBoolean("tapFound"), on -> ecrire(st, "tapFound", on)), haut(10));
                c.addView(Ui.interrupteur(this, "Continue below the row tapped before (try the next row down)", st.optBoolean("afterLast"),
                        on -> ecrire(st, "afterLast", on)), haut(6));
                c.addView(Ui.interrupteur(this, "Only rows that can be paid (prices read; the gold reserve of the flow is kept)", st.optBoolean("affordableOnly"),
                        on -> ecrire(st, "affordableOnly", on)), haut(6));
                break;
            case "check_amount":
                champImage(c, st, "Button or amount to look at");
                c.addView(Ui.choix(this, "Resource used by this button", labels(FlowStore.RESOURCES), keys(FlowStore.RESOURCES),
                        st.optString("resource"), v -> {
                            ecrire(st, "resource", v);
                            afficher();
                        }), haut(10));
                c.addView(Ui.choix(this, "How to tell it is affordable", labels(FlowStore.METHODS), keys(FlowStore.METHODS),
                        st.optString("method"), v -> {
                            ecrire(st, "method", v);
                            afficher();
                        }), haut(10));
                if (st.optString("method").equals("brightness")) curseur(c, st, "Brightness level that counts as bright", "brightness", 0, 100, "");
                if (st.optString("method").equals("numbers") && st.optString("resource").equals("gold"))
                    c.addView(Ui.interrupteur(this, "Use the other resource first when it is the full storage and can pay", st.optBoolean("preferFull", true),
                            on -> ecrire(st, "preferFull", on)), haut(6));
                curseurMatch(c, st);
                TextView h = Ui.texte(this, 12, Ui.DOUX, false);
                h.setText("The bot finds this image (the coin or drop next to a price), then reads the price text to its left: white means you have enough, red means you do not (the game\u2019s own colours). The brightness method is for other buttons that grey out. The Amounts method uses the price read in the list and the amounts on the resource bars; the Confirm dialog method checks the price written on the dialog before the upgrade is confirmed.");
                c.addView(h, haut(8));
                break;
            case "tap_point":
                nombre(c, st, "Across (% of the screen width)", "x", 0, 100);
                nombre(c, st, "Down (% of the screen height)", "y", 0, 100);
                c.addView(Ui.boutonInactif(this, "Pick the point on the screen (soon)"), haut(10));
                break;
            case "swipe":
                nombre(c, st, "From across (%)", "x", 0, 100);
                nombre(c, st, "From down (%)", "y", 0, 100);
                nombre(c, st, "To across (%)", "x2", 0, 100);
                nombre(c, st, "To down (%)", "y2", 0, 100);
                nombre(c, st, "Swipe time (milliseconds)", "swipeMs", 50, 5000);
                break;
            case "wait":
                c.addView(Ui.champ(this, "Seconds to wait", String.valueOf(st.optDouble("seconds", 1)), "1", Ui.DECIMAL,
                        v -> ecrire(st, "seconds", Math.max(0, Math.min(3600, reel(v, 1))))), haut(10));
                break;
            case "run_flow":
                c.addView(choixFlow("Flow to run", st.optString("flow"), true, v -> {
                    ecrire(st, "flow", v);
                    afficher();
                }), haut(10));
                break;
            case "builtin": {
                TextView r = Ui.texte(this, 13, Ui.VIOLET_CLAIR, false);
                r.setText(FlowStore.label(FlowStore.ROUTINES, st.optString("routine"))
                        + "\nThis part of the original bot keeps working as before and follows the settings of the Bot page.");
                c.addView(r, haut(10));
                String ro = st.optString("routine");
                if (ro.equals("search_loot")) champImage(c, st, "Button used to skip a village (\u201CNext\u201D)");
                if (ro.equals("watch_battle")) champImage(c, st, "Button used to end the battle");
                if (ro.equals("watch_battle")) delai(c, st, "Longest wait (seconds)", "timeout");
                break;
            }
            case "end":
                c.addView(Ui.choix(this, "Finish as", new String[]{"Success (run again if the flow repeats)", "Done (stop repeating)", "Failure"}, new String[]{"success", "done", "fail"},
                        st.optString("result"), v -> ecrire(st, "result", v)), haut(10));
                break;
            default:
        }
    }

    private void nombre(LinearLayout c, JSONObject st, String titre, String cle, int min, int max) {
        c.addView(Ui.champ(this, titre, String.valueOf(st.optInt(cle)), "", Ui.NOMBRE,
                v -> ecrire(st, cle, FlowStore.clamp(entier(v, min), min, max))), haut(10));
    }

    private void delai(LinearLayout c, JSONObject st, String titre, String cle) { nombre(c, st, titre, cle, 0, 600); }

    private void curseurMatch(LinearLayout c, JSONObject st) {
        TextView t = Ui.texte(this, 12, Ui.DOUX, false);
        t.setText("How closely it must match: " + Math.round(st.optDouble("match", 0.8) * 100) + " %");
        c.addView(t, haut(10));
        Glissiere g = new Glissiere(this);
        g.bornes(50, 100, 1);
        g.valeur(Math.round(st.optDouble("match", 0.8) * 100));
        g.ecouter(v -> {
            ecrire(st, "match", v / 100.0);
            t.setText("How closely it must match: " + Math.round(v) + " %");
        });
        c.addView(g, haut(4));
    }

    private void curseur(LinearLayout c, JSONObject st, String titre, String cle, int min, int max, String unite) {
        TextView t = Ui.texte(this, 12, Ui.DOUX, false);
        t.setText(titre + ": " + st.optInt(cle) + unite);
        c.addView(t, haut(10));
        Glissiere g = new Glissiere(this);
        g.bornes(min, max, 1);
        g.valeur(st.optInt(cle));
        g.ecouter(v -> {
            ecrire(st, cle, (int) Math.round(v));
            t.setText(titre + ": " + Math.round(v) + unite);
        });
        c.addView(g, haut(4));
    }

    /** Advanced options of the steps that look at the screen: where to look, which match, where to tap. */
    private void options(LinearLayout c, JSONObject st, String action) {
        final String sid = st.optString("id");
        boolean ouvert = avancees.contains(sid);
        c.addView(Ui.petitBouton(this, ouvert ? "Advanced options \u25B4" : "Advanced options \u25BE", Ui.VIOLET_CLAIR, () -> {
            if (!avancees.remove(sid)) avancees.add(sid);
            afficher();
        }), haut(12));
        if (!ouvert) return;
        TextView z = Ui.texte(this, 12, Ui.DOUX, false);
        z.setText("Look only in this part of the screen (% of its width and height)");
        c.addView(z, haut(10));
        LinearLayout l1 = Ui.ligne(this), l2 = Ui.ligne(this);
        l1.addView(zoneChamp("Left", st, 0), new LinearLayout.LayoutParams(0, -2, 1));
        l1.addView(Ui.espace(this, 8));
        l1.addView(zoneChamp("Top", st, 1), new LinearLayout.LayoutParams(0, -2, 1));
        l2.addView(zoneChamp("Right", st, 2), new LinearLayout.LayoutParams(0, -2, 1));
        l2.addView(Ui.espace(this, 8));
        l2.addView(zoneChamp("Bottom", st, 3), new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(l1, haut(4));
        c.addView(l2, haut(6));
        c.addView(Ui.choix(this, "If it appears several times, use", labels(FlowStore.PICKS), keys(FlowStore.PICKS), st.optString("pick"),
                v -> ecrire(st, "pick", v)), haut(10));
        if (action.equals("tap_image")) {
            c.addView(Ui.champ(this, "Tap this far from the image centre, across (in image widths, negative = left)", String.valueOf(st.optDouble("offX", 0)), "0", Ui.DECIMAL_SIGNE,
                    v -> ecrire(st, "offX", Math.max(-20, Math.min(20, reel(v, 0))))), haut(10));
            c.addView(Ui.champ(this, "Tap this far from the image centre, down (in image widths)", String.valueOf(st.optDouble("offY", 0)), "0", Ui.DECIMAL_SIGNE,
                    v -> ecrire(st, "offY", Math.max(-20, Math.min(20, reel(v, 0))))), haut(10));
        }
        if (action.equals("scroll_find")) {
            nombre(c, st, "Scroll in the list centred at, across (% of the screen)", "areaX", 0, 100);
            nombre(c, st, "Scroll in the list centred at, down (%)", "areaY", 0, 100);
            nombre(c, st, "Length of each scroll (% of the screen)", "scrollPct", 5, 90);
        }
        if (action.equals("check_amount")) {
            c.addView(Ui.champ(this, "Price text width (in image widths, left of the image)", String.valueOf(st.optDouble("textSpan", 5.2)), "5.2", Ui.DECIMAL,
                    v -> ecrire(st, "textSpan", Math.max(1, Math.min(12, reel(v, 5.2))))), haut(10));
        }
    }

    private LinearLayout zoneChamp(String titre, JSONObject st, int i) {
        JSONArray z = st.optJSONArray("zone");
        int v = z == null ? (i < 2 ? 0 : 100) : z.optInt(i, i < 2 ? 0 : 100);
        return Ui.champ(this, titre, String.valueOf(v), "", Ui.NOMBRE, x -> {
            JSONArray n = new JSONArray();
            JSONArray old = st.optJSONArray("zone");
            for (int k = 0; k < 4; k++) n.put(k == i ? FlowStore.clamp(entier(x, v), 0, 100) : (old == null ? (k < 2 ? 0 : 100) : old.optInt(k, k < 2 ? 0 : 100)));
            ecrire(st, "zone", n);
        });
    }

    // ------------------------------------------------------------------ images

    private void champImage(LinearLayout c, JSONObject st, String titre) {
        TextView t = Ui.texte(this, 12, Ui.DOUX, false);
        t.setText(titre);
        c.addView(t, haut(12));
        LinearLayout r = Ui.ligne(this);
        JSONObject im = st.optJSONObject("image");
        String kind = im == null ? "none" : im.optString("kind");
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setBackground(Ui.fond(this, Ui.NOIR, 8, Ui.BORD, true));
        v.setPadding(Ui.px(this, 4), Ui.px(this, 4), Ui.px(this, 4), Ui.px(this, 4));
        File fichier = null;
        if (kind.equals("file")) fichier = new File(FlowsActivity.imagesDossier(this), new File(im.optString("ref")).getName());
        else if (kind.equals("builtin")) fichier = FlowsActivity.modeleIntegre(this, im.optString("ref"));
        Bitmap bm = fichier == null ? null : miniature(fichier);
        if (bm != null) v.setImageBitmap(bm);
        r.addView(v, new LinearLayout.LayoutParams(Ui.px(this, 96), Ui.px(this, 72)));
        LinearLayout d = Ui.colonne(this);
        d.setPadding(Ui.px(this, 10), 0, 0, 0);
        TextView nom = Ui.texte(this, 13, kind.equals("none") ? Ui.ROUGE : Ui.TEXTE, false);
        nom.setText(kind.equals("none") ? "No image yet" : bm == null && kind.equals("builtin") ? imageNom(st) + " (no preview)"
                : bm == null ? imageNom(st) + " (file missing)" : imageNom(st));
        d.addView(nom);
        LinearLayout b = Ui.ligne(this);
        b.addView(Ui.petitBouton(this, kind.equals("none") ? "Choose image" : "Change", Ui.VIOLET_CLAIR, () -> {
            etapeImage = st.optString("id");
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            try {
                startActivityForResult(Intent.createChooser(i, "Choose the button image"), DEMANDE_IMAGE);
            } catch (RuntimeException e) {
                Toast.makeText(this, "No app available to pick an image.", Toast.LENGTH_SHORT).show();
            }
        }));
        if (!kind.equals("none")) {
            b.addView(Ui.espace(this, 6));
            b.addView(Ui.petitBouton(this, "Clear", Ui.ROUGE, () -> {
                effacerImage(st);
                afficher();
            }));
        }
        d.addView(b, haut(6));
        TextView cap = Ui.boutonInactif(this, "Capture from game screen (soon)");
        cap.setTextSize(12);
        d.addView(cap, haut(6));
        r.addView(d, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(r, haut(6));
    }

    private void effacerImage(JSONObject st) {
        JSONObject im = st.optJSONObject("image");
        if (im != null && im.optString("kind").equals("file")) {
            File f = new File(FlowsActivity.imagesDossier(this), new File(im.optString("ref")).getName());
            if (!utiliseAilleurs(f.getName(), st)) f.delete();
        }
        JSONObject neuf = new JSONObject();
        try {
            neuf.put("kind", "none").put("ref", "");
        } catch (JSONException ignored) {
        }
        ecrire(st, "image", neuf);
    }

    /** True when another step (in any flow) still uses this picked image file. */
    private boolean utiliseAilleurs(String nom, JSONObject sauf) {
        JSONArray fl = s.flows();
        for (int i = 0; i < fl.length(); i++) {
            JSONObject f = fl.optJSONObject(i);
            JSONArray a = f == null ? null : f.optJSONArray("steps");
            for (int j = 0; a != null && j < a.length(); j++) {
                JSONObject o = a.optJSONObject(j);
                if (o == null || o == sauf) continue;
                JSONObject im = o.optJSONObject("image");
                if (im != null && im.optString("kind").equals("file") && new File(im.optString("ref")).getName().equals(nom)) return true;
            }
        }
        return false;
    }

    private static Bitmap miniature(File f) {
        if (!f.isFile()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int echelle = 1;
        while (o.outWidth / echelle > 600 || o.outHeight / echelle > 600) echelle *= 2;
        BitmapFactory.Options p = new BitmapFactory.Options();
        p.inSampleSize = echelle;
        return BitmapFactory.decodeFile(f.getPath(), p);
    }

    @Override
    protected void onActivityResult(int requete, int resultat, Intent data) {
        super.onActivityResult(requete, resultat, data);
        if (requete != DEMANDE_IMAGE || resultat != RESULT_OK || data == null || data.getData() == null || s == null) return;
        JSONObject f = flow();
        JSONObject st = f == null ? null : s.step(f, etapeImage);
        if (st == null) {
            Toast.makeText(this, "That step no longer exists.", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = data.getData();
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("unreadable");
                BitmapFactory.decodeStream(in, null, o);
            }
            if (o.outWidth <= 0 || o.outHeight <= 0) {
                Toast.makeText(this, "That file is not an image the app can read.", Toast.LENGTH_LONG).show();
                return;
            }
            if ((long) o.outWidth * o.outHeight > MAX_PIXELS) {
                Toast.makeText(this, "That image is too large.", Toast.LENGTH_LONG).show();
                return;
            }
            Bitmap bm;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("unreadable");
                bm = BitmapFactory.decodeStream(in);
            }
            if (bm == null) {
                Toast.makeText(this, "That file is not an image the app can read.", Toast.LENGTH_LONG).show();
                return;
            }
            String nom = id + "_" + st.optString("id") + "_" + System.currentTimeMillis() + ".png";
            File sortie = new File(FlowsActivity.imagesDossier(this), nom);
            try (FileOutputStream out = new FileOutputStream(sortie)) {
                if (!bm.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("write failed");
            }
            bm.recycle();
            effacerImage(st);
            JSONObject neuf = new JSONObject();
            neuf.put("kind", "file").put("ref", nom);
            ecrire(st, "image", neuf);
            s.save();
            afficher();
        } catch (IOException | JSONException | RuntimeException e) {
            Toast.makeText(this, "Could not add the image: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ footer

    private void pied() {
        boutonLancer = Ui.bouton(this, "\u25B6  Run this flow now", true, this::lancerOuArreter);
        col.addView(boutonLancer, haut(24));
        majLancer();
        TextView note = Ui.texte(this, 12, Ui.DOUX, false);
        JSONObject cur = flow();
        note.setText(cur != null && cur.optBoolean("builtin")
                ? "Starts the built-in attack loop of this village with the settings of the Bot page (number of attacks, loot, duration), even if the flow is switched off. "
                + "The button images above are the ones the loop looks for. The Stop button (or the notification) stops it at any moment."
                : "Runs only this flow, once the bot has screen access. The Stop button (or the notification) stops it at any moment. "
                + "Changes made while the bot runs apply the next time it starts.");
        col.addView(note, haut(8));
        if (journal != null) journal.stop();
        journal = new FlowLogView(this);
        col.addView(journal.view, haut(16));
        journal.start();
        TextView t = Ui.texte(this, 12, Ui.DOUX, false);
        t.setText("Changes are saved automatically on this phone.");
        t.setGravity(Gravity.CENTER);
        col.addView(t, haut(12));
    }

    private void majLancer() {
        if (boutonLancer == null) return;
        boolean marche = Controle.enMarche();
        boutonLancer.setText(marche ? "\u25A0  Stop the bot" : "\u25B6  Run this flow now");
        boutonLancer.setBackground(Ui.fond(this, marche ? Ui.ROUGE : Ui.VIOLET, 12, marche ? Ui.ROUGE : Ui.VIOLET, true));
    }

    private void lancerOuArreter() {
        if (Controle.enMarche()) {
            Controle.arreter();
            return;
        }
        JSONObject f = flow();
        if (f == null) return;
        List<String> p = s.problems(f);
        if (!p.isEmpty()) {
            Toast.makeText(this, p.get(0) + " Fill it in first.", Toast.LENGTH_LONG).show();
            return;
        }
        s.save();
        Bundle essai = new Bundle();
        essai.putString("flux", id);
        Demarrage.lancer(this, essai, null);
    }
}
