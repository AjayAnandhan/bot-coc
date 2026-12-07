package fr.glime.botcoc;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** "Automations" page: the list of flows (built-in attack loops and the ones you made), with a switch
 *  to turn each on or off, and "New flow". Tap a flow to edit it. For now this only edits the saved
 *  flows: running them comes in the next phase. */
public final class FlowsActivity extends Activity {
    private static FlowStore magasin;
    private LinearLayout liste;
    private TextView boutonStop;
    private FlowLogView journal;
    private final Controle.Ecouteur ecouteurBot = () -> runOnUiThread(this::majStop);

    /** One store for the whole app, opened on first use (creates flows.json with the defaults). */
    static synchronized FlowStore magasin(Context c) {
        if (magasin == null) {
            Context app = c.getApplicationContext();
            File base = app.getExternalFilesDir(null);
            if (base == null) base = app.getFilesDir();
            try {
                magasin = FlowStore.open(new File(new File(base, "flows"), "flows.json"), defauts(app));
            } catch (JSONException | IOException e) {
                throw new IllegalStateException("flows_default.json is unreadable: " + e.getMessage(), e);
            }
        }
        return magasin;
    }

    /** Folder holding the images picked for steps. */
    static File imagesDossier(Context c) {
        Context app = c.getApplicationContext();
        File base = app.getExternalFilesDir(null);
        if (base == null) base = app.getFilesDir();
        File d = new File(new File(base, "flows"), "images");
        d.mkdirs();
        return d;
    }

    /** A button image shipped with the bot (templates/NAME.png), shown as a preview. */
    static File modeleIntegre(Context c, String nom) {
        Context app = c.getApplicationContext();
        File base = app.getExternalFilesDir(null);
        if (base == null) base = app.getFilesDir();
        return new File(new File(base, "templates"), nom + ".png");
    }

    private static String defauts(Context c) throws IOException {
        try (InputStream in = c.getAssets().open("templates/flows_default.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.NOIR);
        getWindow().setNavigationBarColor(Ui.NOIR);
        ScrollView defile = new ScrollView(this);
        defile.setBackgroundColor(Ui.NOIR);
        defile.setFillViewport(true);
        liste = Ui.colonne(this);
        liste.setPadding(Ui.px(this, 16), Ui.px(this, 20), Ui.px(this, 16), Ui.px(this, 24));
        defile.addView(liste);
        setContentView(defile);
    }

    @Override
    protected void onResume() {
        super.onResume();
        afficher();
        Controle.ecouter(ecouteurBot);
        majStop();
    }

    @Override
    protected void onPause() {
        Controle.oublier(ecouteurBot);
        if (journal != null) journal.stop();
        if (magasin != null) magasin.save();
        super.onPause();
    }

    private void majStop() {
        if (boutonStop != null) boutonStop.setVisibility(Controle.enMarche() ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private void afficher() {
        FlowStore s;
        try {
            s = magasin(this);
        } catch (RuntimeException e) {
            liste.removeAllViews();
            TextView t = Ui.texte(this, 14, Ui.ROUGE, false);
            t.setText("Could not open the flows: " + e.getMessage());
            liste.addView(t);
            return;
        }
        liste.removeAllViews();

        LinearLayout tete = Ui.ligne(this);
        TextView retour = Ui.petitBouton(this, "\u2190", Ui.BLANC, this::finish);
        tete.addView(retour);
        TextView titre = Ui.texte(this, 22, Ui.BLANC, true);
        titre.setText("Automations");
        titre.setPadding(Ui.px(this, 12), 0, 0, 0);
        tete.addView(titre, new LinearLayout.LayoutParams(0, -2, 1));
        tete.addView(Ui.bouton(this, "+ New flow", true, this::nouveau));
        liste.addView(tete);

        boutonStop = Ui.bouton(this, "\u25A0  Stop the bot (and any running flow)", false, Controle::arreter);
        boutonStop.setTextColor(Ui.ROUGE);
        boutonStop.setBackground(Ui.fond(this, Ui.NOIR, 12, Ui.ROUGE, true));
        liste.addView(boutonStop, Ui.lp(this, -1, -2, 12));
        majStop();

        TextView aide = Ui.texte(this, 13, Ui.DOUX, false);
        aide.setText("A flow is a list of steps the bot follows: find a button, tap it, scroll, check a resource... "
                + "The attack loops below are built in: you can change their buttons but not remove them. "
                + "Everything is saved on this phone and loaded each time you open the app.");
        aide.setPadding(Ui.px(this, 4), Ui.px(this, 12), Ui.px(this, 4), Ui.px(this, 4));
        liste.addView(aide);

        JSONArray flows = s.flows();
        for (int i = 0; i < flows.length(); i++) {
            JSONObject f = flows.optJSONObject(i);
            if (f != null) liste.addView(carte(s, f), Ui.lp(this, -1, -2, 12));
        }

        LinearLayout bas = Ui.ligne(this);
        bas.addView(Ui.petitBouton(this, "Restore built-in flows", Ui.VIOLET_CLAIR, this::restaurer),
                new LinearLayout.LayoutParams(0, -2, 1));
        bas.addView(Ui.espace(this, 8));
        TextView sauve = Ui.boutonInactif(this, "Backup / restore (soon)");
        sauve.setTextSize(13);
        bas.addView(sauve, new LinearLayout.LayoutParams(0, -2, 1));
        liste.addView(bas, Ui.lp(this, -1, -2, 20));

        if (journal != null) journal.stop();
        journal = new FlowLogView(this);
        liste.addView(journal.view, Ui.lp(this, -1, -2, 20));
        journal.start();
    }

    private LinearLayout carte(FlowStore s, JSONObject f) {
        LinearLayout c = Ui.carte(this);
        LinearLayout haut = Ui.ligne(this);
        LinearLayout texte = Ui.colonne(this);
        TextView nom = Ui.texte(this, 16, Ui.BLANC, true);
        nom.setText(f.optString("name"));
        texte.addView(nom);
        TextView quand = Ui.texte(this, 12, Ui.DOUX, false);
        int n = f.optJSONArray("steps") == null ? 0 : f.optJSONArray("steps").length();
        quand.setText(s.triggerSummary(f) + "  \u00B7  " + n + (n == 1 ? " step" : " steps"));
        texte.addView(quand);
        haut.addView(texte, new LinearLayout.LayoutParams(0, -2, 1));
        final String id = f.optString("id");
        haut.addView(Ui.interrupteur(this, "", f.optBoolean("enabled", true), on -> {
            JSONObject x = s.flow(id);
            if (x == null) return;
            try {
                x.put("enabled", on);
            } catch (JSONException ignored) {
            }
            s.save();
        }));
        c.addView(haut);

        LinearLayout puces = Ui.ligne(this);
        if (f.optBoolean("builtin")) puces.addView(Ui.puce(this, "Built-in", Ui.VIOLET_CLAIR));
        if (!f.optString("village").equals("any")) {
            puces.addView(Ui.espace(this, 6));
            puces.addView(Ui.puce(this, FlowStore.label(FlowStore.VILLAGES, f.optString("village")), Ui.DOUX));
        }
        List<String> pb = s.problems(f);
        if (!pb.isEmpty()) {
            puces.addView(Ui.espace(this, 6));
            puces.addView(Ui.puce(this, "\u26A0 " + pb.size() + (pb.size() == 1 ? " thing to fill in" : " things to fill in"), Ui.ROUGE));
        }
        if (puces.getChildCount() > 0) c.addView(puces, Ui.lp(this, -2, -2, 8));
        c.setOnClickListener(v -> {
            Intent i = new Intent(this, FlowEditorActivity.class);
            i.putExtra(FlowEditorActivity.EXTRA_ID, id);
            startActivity(i);
        });
        return c;
    }

    private void nouveau() {
        FlowStore s = magasin(this);
        JSONArray t = s.templates();
        int n = t == null ? 0 : t.length();
        String[] libelles = new String[n], cles = new String[n];
        for (int i = 0; i < n; i++) {
            JSONObject m = t.optJSONObject(i);
            libelles[i] = m == null ? "" : m.optString("title") + "\n" + m.optString("hint");
            cles[i] = m == null ? "" : m.optString("key");
        }
        new AlertDialog.Builder(this).setTitle("New flow")
                .setItems(libelles, (d, which) -> {
                    JSONObject f = s.addFromTemplate(cles[which]);
                    if (f == null) {
                        Toast.makeText(this, "Could not create the flow.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Intent i = new Intent(this, FlowEditorActivity.class);
                    i.putExtra(FlowEditorActivity.EXTRA_ID, f.optString("id"));
                    startActivity(i);
                }).setNegativeButton("Cancel", null).show();
    }

    private void restaurer() {
        new AlertDialog.Builder(this).setTitle("Restore built-in flows?")
                .setMessage("The Home village and Builder Base attack flows go back to their original steps and buttons. Flows you made are not touched.")
                .setPositiveButton("Restore", (d, w) -> {
                    magasin(this).restoreAllBuiltins();
                    afficher();
                }).setNegativeButton("Cancel", null).show();
    }
}
