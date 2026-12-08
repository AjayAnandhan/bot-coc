package fr.glime.botcoc;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

/** The Flows page: the list of automations and an editor for each one. Everything is saved to
 *  flows.json a moment after each change. */
public final class FlowsActivity extends Activity {
    private static final int NOIR = 0xFF000000, CARTE = 0xFF0A0A0A, BORD = 0xFF3A0A55, VIOLET = 0xFF61008A;
    private static final int VIOLET_CLAIR = 0xFFC79BE0, TEXTE = 0xFFEEEEEE, DOUX = 0xFF9A8AA6, CHAMP = 0xFF14001F;
    private static final int ROUGE = 0xFFFF6B6B, VERT = 0xFF7FD18B;
    private static final int REQ_IMAGE = 11, REQ_EXPORT = 12, REQ_IMPORT = 13;

    private float dp;
    private ScrollView defile;
    private LinearLayout col;
    private List<Flow> flows;
    private Flow courant;
    private List<String> listeImage;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable sauve = () -> FlowStore.sauver(this);

    // ── labels ──

    private static final String[] TRIG_V = {"loop", "attacks", "minutes", "image", "unknown", "manual"};
    private static final String[] TRIG_L = {"Repeat in a loop (the attack cycle)", "Every N attacks", "Every N minutes",
            "When a picture appears", "When the screen is unknown", "Only when I run it"};
    private static final String[] VIL_V = {"any", "principal", "ouvriers"};
    private static final String[] VIL_L = {"Any village", "Home village", "Builder Base"};
    private static final String[] ACT_V = {"tap", "scroll", "read", "compare", "check", "wait", "swipe", "back", "goto", "run", "routine", "stop"};
    private static final String[] ACT_L = {"Tap a button", "Scroll until found", "Read a number", "Compare two numbers", "Check resources (tag on the button)", "Wait",
            "Swipe", "Press Back", "Jump to a step", "Run another flow", "Built-in routine", "Stop the bot"};
    private static final String[] FAIL_V = {"skip", "end", "stop"};
    private static final String[] FAIL_L = {"Skip this step", "End this flow", "Stop the bot"};
    private static final String[] DIR_V = {"down", "up", "left", "right"};
    private static final String[] DIR_L = {"Down", "Up", "Left", "Right"};
    private static final String[] SIDE_V = {"right", "left", "inside", "above", "below"};
    private static final String[] SIDE_L = {"To the right of the picture", "To the left of the picture", "Inside the picture", "Above the picture", "Below the picture"};
    private static final String[] MODE_V = {"image", "text"};
    private static final String[] MODE_L = {"Picture of the button", "Picture of its name (text)"};
    private static final String[] ROU_V = {"attack_home", "attack_night"};
    private static final String[] ROU_L = {"Home village attack (loot check, troops, spells, battle)", "Builder Base attack"};

    private static String libelle(String[] vals, String[] libs, String v) {
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(v)) return libs[i];
        return v;
    }

    // ── life cycle ──

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        flows = FlowStore.charger(this);
        getWindow().setStatusBarColor(NOIR);
        getWindow().setNavigationBarColor(NOIR);
        defile = new ScrollView(this);
        defile.setBackgroundColor(NOIR);
        defile.setFillViewport(true);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(16), px(20), px(16), px(24));
        defile.addView(col, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(defile);
        afficher(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        sauverMaintenant();
    }

    /** Back from a flow goes to the list; from the list it leaves the page. (Android 16 no longer
     *  calls onBackPressed, so the callback is registered only while a flow is open.) */
    private final OnBackInvokedCallback retourListe = () -> {
        courant = null;
        afficher(false);
    };
    private boolean retourActif = false;

    private void majRetour() {
        boolean besoin = courant != null;
        if (besoin && !retourActif) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, retourListe);
            retourActif = true;
        } else if (!besoin && retourActif) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(retourListe);
            retourActif = false;
        }
    }

    private void touche() {
        main.removeCallbacks(sauve);
        main.postDelayed(sauve, 400);
    }

    private void sauverMaintenant() {
        main.removeCallbacks(sauve);
        FlowStore.sauver(this);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void confirmer(String message, String oui, Runnable action) {
        new AlertDialog.Builder(this).setMessage(message)
                .setPositiveButton(oui, (d, w) -> action.run())
                .setNegativeButton("Cancel", null).show();
    }

    // ── small widgets ──

    private int px(float v) { return Math.round(v * dp); }

    private static GradientDrawable fond(int couleur, float rayon, int bord, int epaisseur) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(couleur);
        g.setCornerRadius(rayon);
        if (epaisseur > 0) g.setStroke(epaisseur, bord);
        return g;
    }

    private TextView texte(String s, float sp, int couleur, boolean gras) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(couleur);
        if (gras) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView petit(String s) { return texte(s, 12, DOUX, false); }

    private LinearLayout.LayoutParams lp(int w, int h, float haut) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h);
        l.topMargin = px(haut);
        return l;
    }

    private LinearLayout.LayoutParams pleine(float haut) { return lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, haut); }

    private LinearLayout carte() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(12), px(10), px(12), px(12));
        c.setBackground(fond(CARTE, px(14), BORD, Math.max(1, px(1))));
        return c;
    }

    private LinearLayout ligne() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView bouton(String s, boolean primaire, Runnable r) {
        TextView b = texte(s, 14, primaire ? 0xFFFFFFFF : VIOLET_CLAIR, false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(px(12), px(8), px(12), px(8));
        b.setMinHeight(px(40));
        b.setBackground(fond(primaire ? VIOLET : NOIR, px(10), VIOLET, Math.max(1, px(1))));
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private View avecTitre(String titre, View v) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView t = petit(titre.toUpperCase(Locale.US));
        t.setLetterSpacing(0.06f);
        l.addView(t, pleine(10));
        l.addView(v, pleine(3));
        return l;
    }

    private EditText champ(String valeur, String indice, Consumer<String> change) {
        EditText e = new EditText(this);
        e.setText(valeur);
        e.setHint(indice);
        e.setSingleLine(true);
        e.setTextColor(TEXTE);
        e.setHintTextColor(DOUX);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        e.setPadding(px(10), px(8), px(10), px(8));
        e.setBackground(fond(CHAMP, px(8), BORD, Math.max(1, px(1))));
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                change.accept(s.toString());
                touche();
            }
        });
        return e;
    }

    private EditText nombre(double valeur, boolean decimal, double min, double max, DoubleConsumer change) {
        String init = decimal ? String.format(Locale.US, "%.1f", valeur).replaceAll("\\.0$", "") : String.valueOf((int) valeur);
        EditText e = champ(init, "", s -> {
            try {
                double v = Double.parseDouble(s.trim());
                change.accept(Math.max(min, Math.min(max, v)));
            } catch (NumberFormatException ignored) {
            }
        });
        e.setInputType(InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        e.setHint(String.format(Locale.US, "%s – %s", fmt(min), fmt(max)));
        return e;
    }

    private static String fmt(double v) { return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v); }

    /** A button that opens a list to choose from. */
    private TextView choisir(String[] vals, String[] libs, String courantV, Consumer<String> pick) {
        TextView b = texte(libelle(vals, libs, courantV) + "  ▾", 14, TEXTE, false);
        b.setPadding(px(10), px(10), px(10), px(10));
        b.setBackground(fond(CHAMP, px(8), BORD, Math.max(1, px(1))));
        b.setOnClickListener(v -> new AlertDialog.Builder(this).setItems(libs, (d, i) -> {
            pick.accept(vals[i]);
            touche();
            afficher(true);
        }).show());
        return b;
    }

    private Switch interrupteur(String label, boolean on, Consumer<Boolean> change) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextColor(TEXTE);
        s.setChecked(on);
        s.setOnCheckedChangeListener((CompoundButton v, boolean c) -> {
            change.accept(c);
            touche();
            afficher(true);
        });
        return s;
    }

    private View curseur(String titre, int min, int max, int val, IntConsumer change) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView t = petit(titre + ": " + val + " %");
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(val - min);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                t.setText(titre + ": " + (p + min) + " %");
                if (user) {
                    change.accept(p + min);
                    touche();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        l.addView(t, pleine(10));
        l.addView(sb, pleine(2));
        return l;
    }

    // ── screens ──

    private void afficher(boolean garderPosition) {
        final int y = garderPosition ? defile.getScrollY() : 0;
        col.removeAllViews();
        if (courant == null) liste(); else editeur();
        majRetour();
        defile.post(() -> defile.scrollTo(0, y));
    }

    private String declencheur(Flow f) {
        switch (f.trigger) {
            case "attacks": return "Every " + f.every + " attacks";
            case "minutes": return "Every " + f.mins + " min";
            default: return libelle(TRIG_V, TRIG_L, f.trigger);
        }
    }

    private void liste() {
        LinearLayout tete = ligne();
        TextView retour = bouton("‹ Back", false, this::finish);
        tete.addView(retour);
        TextView titre = texte("Flows", 20, TEXTE, true);
        titre.setPadding(px(14), 0, 0, 0);
        tete.addView(titre, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tete.addView(bouton("+ New flow", true, () -> {
            Flow f = new Flow();
            flows.add(f);
            courant = f;
            touche();
            afficher(false);
        }));
        col.addView(tete, pleine(0));
        TextView aide = petit("A flow is what the bot does and when. While the bot runs, changes (such as switching a flow off) apply after the current attack. "
                + "Pause a flow with its switch; the first enabled “Repeat in a loop” flow of a village is its attack cycle.");
        col.addView(aide, pleine(8));

        for (int i = 0; i < flows.size(); i++) {
            final int pos = i;
            Flow f = flows.get(i);
            LinearLayout c = carte();
            c.setAlpha(f.enabled ? 1f : 0.6f);
            LinearLayout h = ligne();
            TextView nom = texte(f.name.isEmpty() ? "Untitled" : f.name, 16, TEXTE, true);
            h.addView(nom, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Switch sw = new Switch(this);
            sw.setChecked(f.enabled);
            sw.setOnCheckedChangeListener((v, on) -> {
                f.enabled = on;
                touche();
                afficher(true);
            });
            h.addView(sw);
            c.addView(h);
            String village = libelle(VIL_V, VIL_L, f.village);
            c.addView(petit(declencheur(f) + "  ·  " + village + "  ·  " + f.steps.size() + " steps" + (f.builtin ? "  ·  default" : "")), pleine(4));
            if (f.manque() > 0) c.addView(texte("⚠ " + f.manque() + " step(s) still need a picture", 12, ROUGE, false), pleine(4));
            LinearLayout b = ligne();
            b.addView(bouton("Edit", true, () -> {
                courant = f;
                afficher(false);
            }));
            TextView haut = bouton("▲", false, () -> deplacer(flows, pos, -1));
            TextView bas = bouton("▼", false, () -> deplacer(flows, pos, 1));
            haut.setEnabled(pos > 0);
            bas.setEnabled(pos < flows.size() - 1);
            haut.setAlpha(pos > 0 ? 1f : 0.35f);
            bas.setAlpha(pos < flows.size() - 1 ? 1f : 0.35f);
            LinearLayout.LayoutParams m = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
            m.leftMargin = px(8);
            b.addView(haut, m);
            b.addView(bas, m);
            c.addView(b, pleine(8));
            col.addView(c, pleine(10));
        }
        if (flows.isEmpty()) col.addView(petit("No flows yet. Tap “+ New flow”, or “Restore default flows” below."), pleine(16));

        LinearLayout st = carte();
        st.addView(texte("Storage", 14, TEXTE, true));
        st.addView(petit("Every flow is saved in one file, flows.json, in the app's folder on this phone "
                + "(Android/data/" + getPackageName() + "/files/). It is loaded each time the app starts. "
                + "Pictures you add are kept in the same folder, so an export only carries the flows, not the pictures."), pleine(4));
        LinearLayout r1 = ligne();
        r1.addView(bouton("Export", false, this::exporter));
        LinearLayout.LayoutParams m = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        m.leftMargin = px(8);
        r1.addView(bouton("Import", false, this::importer), m);
        r1.addView(bouton("Restore default flows", false, () -> confirmer(
                "Restore the default flows? Every flow you changed or created is removed (your pictures stay on the phone).",
                "Restore", () -> {
                    FlowStore.reinitialiser(this);
                    courant = null;
                    afficher(false);
                })), m);
        st.addView(r1, pleine(8));
        col.addView(st, pleine(14));
    }

    private static <T> void deplacer(List<T> l, int i, int d) {
        int j = i + d;
        if (j < 0 || j >= l.size()) return;
        T t = l.get(i);
        l.set(i, l.get(j));
        l.set(j, t);
    }

    private void editeur() {
        final Flow f = courant;
        LinearLayout tete = ligne();
        tete.addView(bouton("‹ Flows", false, () -> {
            courant = null;
            afficher(false);
        }));
        TextView titre = texte("Edit flow", 20, TEXTE, true);
        titre.setPadding(px(14), 0, 0, 0);
        tete.addView(titre, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(tete, pleine(0));

        LinearLayout g = carte();
        g.addView(avecTitre("Flow name", champ(f.name, "Name", s -> f.name = s)));
        g.addView(avecTitre("Village", choisir(VIL_V, VIL_L, f.village, v -> f.village = v)));
        g.addView(avecTitre("Starts", choisir(TRIG_V, TRIG_L, f.trigger, v -> f.trigger = v)));
        switch (f.trigger) {
            case "attacks":
                g.addView(avecTitre("Run after every … attacks", nombre(f.every, false, 1, 999, v -> f.every = (int) v)));
                break;
            case "minutes":
                g.addView(avecTitre("Run every … minutes", nombre(f.mins, false, 1, 1440, v -> f.mins = (int) v)));
                break;
            case "image":
                g.addView(avecTitre("Don't run again for … minutes", nombre(f.mins, false, 1, 1440, v -> f.mins = (int) v)));
                g.addView(avecTitre("Starts when any of these pictures is on screen (e.g. the full-storage marker)", cible(f.watch, false, null)));
                break;
            case "loop":
                g.addView(avecTitre("Attacks (0 = use the Attacks setting of the main page)", nombre(f.repeat, false, 0, 999, v -> f.repeat = (int) v)));
                break;
            case "unknown":
                g.addView(petit("Runs when the bot is on a screen it does not know, before it gives up."), pleine(8));
                break;
            default:
                g.addView(petit("Runs only with “▶ Run once”, or from a “Run another flow” step."), pleine(8));
        }
        g.addView(interrupteur("Enabled (switch off to pause)", f.enabled, v -> f.enabled = v), pleine(12));
        LinearLayout acts = ligne();
        acts.addView(bouton("▶ Run once", true, () -> lancerUnique(f)));
        LinearLayout.LayoutParams m = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        m.leftMargin = px(8);
        acts.addView(bouton("Duplicate", false, () -> {
            Flow c = f.copie(true);
            c.name = f.name + " (copy)";
            c.builtin = false;
            flows.add(flows.indexOf(f) + 1, c);
            courant = c;
            touche();
            afficher(false);
        }), m);
        acts.addView(bouton("Delete", false, () -> confirmer("Delete the flow “" + f.name + "”?", "Delete", () -> {
            flows.remove(f);
            courant = null;
            for (Flow.Step s : f.steps) oublierImagesDe(s);
            for (String n : new ArrayList<>(f.watch.images)) FlowStore.oublierImage(n);
            touche();
            afficher(false);
        })), m);
        g.addView(acts, pleine(12));
        if (f.manque() > 0) g.addView(texte("⚠ " + f.manque() + " step(s) still need a picture: the flow is skipped until they have one.", 12, ROUGE, false), pleine(8));
        col.addView(g, pleine(12));

        LinearLayout hs = ligne();
        hs.addView(texte("Steps (" + f.steps.size() + ")", 16, TEXTE, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hs.addView(bouton("Collapse all", false, () -> {
            for (Flow.Step s : f.steps) s.open = false;
            afficher(true);
        }));
        hs.addView(bouton("+ Add step", true, () -> {
            for (Flow.Step s : f.steps) s.open = false;
            Flow.Step s = new Flow.Step();
            s.name = "New step";
            s.targets.add(new Flow.Target());
            s.open = true;
            f.steps.add(s);
            touche();
            afficher(false);
        }), m);
        col.addView(hs, pleine(18));
        for (int i = 0; i < f.steps.size(); i++) col.addView(etape(f, i), pleine(10));
        if (f.steps.isEmpty()) col.addView(petit("No steps yet. Tap “+ Add step”."), pleine(10));
    }

    private void oublierImagesDe(Flow.Step s) {
        for (Flow.Target t : s.targets) {
            for (String n : new ArrayList<>(t.images)) FlowStore.oublierImage(n);
            for (String n : new ArrayList<>(t.barImages)) FlowStore.oublierImage(n);
        }
    }

    private View etape(Flow f, int i) {
        final Flow.Step s = f.steps.get(i);
        LinearLayout c = carte();
        LinearLayout h = ligne();
        TextView num = texte(String.valueOf(i + 1), 14, 0xFFFFFFFF, true);
        num.setGravity(Gravity.CENTER);
        num.setBackground(fond(VIOLET, px(14), 0, 0));
        h.addView(num, new LinearLayout.LayoutParams(px(28), px(28)));
        EditText nom = champ(s.name, "Step name", v -> s.name = v);
        LinearLayout.LayoutParams ln = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ln.leftMargin = px(8);
        ln.rightMargin = px(8);
        h.addView(nom, ln);
        h.addView(bouton(s.open ? "▾" : "▸", false, () -> {
            s.open = !s.open;
            afficher(true);
        }));
        c.addView(h);
        if (!s.open) {
            String resume = libelle(ACT_V, ACT_L, s.action);
            if (!s.targets.isEmpty() && !s.targets.get(0).label.isEmpty() && (s.action.equals("tap") || s.action.equals("scroll"))) resume += " · " + s.targets.get(0).label;
            c.addView(petit(resume), pleine(4));
            if (s.manque()) c.addView(texte("⚠ needs a picture", 12, ROUGE, false), pleine(2));
            return c;
        }
        c.addView(avecTitre("What to do", choisir(ACT_V, ACT_L, s.action, v -> {
            s.action = v;
            if ((v.equals("tap") || v.equals("scroll") || v.equals("read")) && s.targets.isEmpty()) s.targets.add(new Flow.Target());
            if (v.equals("check")) while (s.targets.size() < 2) s.targets.add(new Flow.Target());
            if (v.equals("check") && s.thr < 30) s.thr = 80;
        })));
        corps(c, f, s);
        LinearLayout b = ligne();
        final int pos = i;
        TextView haut = bouton("▲", false, () -> {
            deplacer(f.steps, pos, -1);
            touche();
            afficher(true);
        });
        TextView bas = bouton("▼", false, () -> {
            deplacer(f.steps, pos, 1);
            touche();
            afficher(true);
        });
        haut.setAlpha(pos > 0 ? 1f : 0.35f);
        bas.setAlpha(pos < f.steps.size() - 1 ? 1f : 0.35f);
        haut.setEnabled(pos > 0);
        bas.setEnabled(pos < f.steps.size() - 1);
        LinearLayout.LayoutParams m = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        m.leftMargin = px(8);
        b.addView(haut);
        b.addView(bas, m);
        b.addView(bouton("Duplicate", false, () -> {
            Flow.Step copie = f.copie(true).steps.get(pos);
            copie.open = true;
            f.steps.add(pos + 1, copie);
            touche();
            afficher(true);
        }), m);
        b.addView(bouton("Remove", false, () -> confirmer("Remove step " + (pos + 1) + "?", "Remove", () -> {
            f.steps.remove(s);
            oublierImagesDe(s);
            touche();
            afficher(true);
        })), m);
        c.addView(b, pleine(12));
        return c;
    }

    /** "If it fails": skip it, end the flow, stop the bot, or go to one of the steps. */
    private View choisirEchec(Flow f, Flow.Step s) {
        List<String> v = new ArrayList<>(), l = new ArrayList<>();
        v.add("skip");
        l.add("Skip this step and continue");
        for (int i = 0; i < f.steps.size(); i++) {
            v.add(f.steps.get(i).id);
            String n = f.steps.get(i).name;
            l.add("Go to step " + (i + 1) + (n.isEmpty() ? "" : " – " + n));
        }
        v.add("end");
        l.add("End this flow");
        v.add("stop");
        l.add("Stop the bot");
        return choisir(v.toArray(new String[0]), l.toArray(new String[0]), s.onFail, x -> s.onFail = x);
    }

    private String[][] sauts(Flow f) {
        List<String> v = new ArrayList<>(), l = new ArrayList<>();
        v.add("next");
        l.add("Continue with the next step");
        for (int i = 0; i < f.steps.size(); i++) {
            v.add(f.steps.get(i).id);
            String n = f.steps.get(i).name;
            l.add("Go to step " + (i + 1) + (n.isEmpty() ? "" : " – " + n));
        }
        v.add("end");
        l.add("End this flow");
        v.add("stop");
        l.add("Stop the bot");
        return new String[][]{v.toArray(new String[0]), l.toArray(new String[0])};
    }

    private void corps(LinearLayout c, Flow f, Flow.Step s) {
        switch (s.action) {
            case "tap":
                c.addView(avecTitre("Find it by", choisir(MODE_V, MODE_L, s.mode, v -> s.mode = v)));
                if (s.mode.equals("text")) c.addView(petit("Add a picture of just the name (for example the word “Wall”), so the card's art and level do not matter."), pleine(6));
                c.addView(avecTitre("Target", cible(s.targets.get(0), false, null)));
                c.addView(avecTitre("Which one if several look the same (counted top to bottom, then left to right)", nombre(s.nth, false, 1, 99, v -> s.nth = (int) v)));
                c.addView(curseur("Match strictness", 50, 99, Math.max(50, s.thr), v -> s.thr = v));
                c.addView(avecTitre("Give up after … seconds", nombre(s.timeout, true, 1, 300, v -> s.timeout = v)));
                c.addView(avecTitre("Wait … seconds after the tap", nombre(s.wait, true, 0, 60, v -> s.wait = v)));
                c.addView(avecTitre("If it is not found", choisirEchec(f, s)));
                break;
            case "scroll":
                c.addView(avecTitre("Find it by", choisir(MODE_V, MODE_L, s.mode, v -> s.mode = v)));
                if (s.mode.equals("text")) c.addView(petit("Add a picture of just the name (for example the word “Wall”), so the card's art and level do not matter."), pleine(6));
                c.addView(avecTitre("Look for", cible(s.targets.get(0), false, null)));
                c.addView(avecTitre("Scroll toward", choisir(DIR_V, DIR_L, s.dir, v -> s.dir = v)));
                c.addView(avecTitre("At most … scrolls", nombre(s.max, false, 1, 200, v -> s.max = (int) v)));
                c.addView(avecTitre("Swipe starts at … % across", nombre(s.ax, false, 0, 100, v -> s.ax = (int) v)));
                c.addView(avecTitre("Swipe starts at … % down", nombre(s.ay, false, 0, 100, v -> s.ay = (int) v)));
                c.addView(avecTitre("Swipe length … % of the screen", nombre(s.dist, false, 5, 90, v -> s.dist = (int) v)));
                c.addView(interrupteur("Tap it once found", s.tapIt, v -> s.tapIt = v), pleine(10));
                if (s.tapIt) {
                    c.addView(avecTitre("Which one if several look the same", nombre(s.nth, false, 1, 99, v -> s.nth = (int) v)));
                    c.addView(avecTitre("Wait … seconds after the tap", nombre(s.wait, true, 0, 60, v -> s.wait = v)));
                }
                c.addView(curseur("Match strictness", 50, 99, Math.max(50, s.thr), v -> s.thr = v));
                c.addView(avecTitre("If it is not found", choisirEchec(f, s)));
                break;
            case "check":
                c.addView(petit("Reads the cost on each pay button and the amount you have of that resource, "
                        + "then pays with the first one you can afford. Add, for each resource: a picture of its pay button "
                        + "(for example the coin or drop on it, not the number) and a picture of its icon in the top bar. "
                        + "Both numbers must be on screen at the same time."), pleine(8));
                for (int i = 0; i < s.targets.size(); i++) {
                    final int k = i;
                    c.addView(optionPaiement(s, s.targets.get(i), i >= 2, () -> {
                        Flow.Target t = s.targets.get(k);
                        for (String n : new ArrayList<>(t.images)) FlowStore.oublierImage(n);
                        for (String n : new ArrayList<>(t.barImages)) FlowStore.oublierImage(n);
                        s.targets.remove(k);
                    }), pleine(8));
                }
                c.addView(bouton("+ Add another resource", false, () -> {
                    s.targets.add(new Flow.Target());
                    touche();
                    afficher(true);
                }), pleine(8));
                c.addView(avecTitre("Keep at least … in storage after paying (0 = spend freely)", nombre(s.reserve, false, 0, 2000000000, v -> s.reserve = (long) v)));
                c.addView(curseur("Match strictness", 50, 99, Math.max(50, s.thr), v -> s.thr = v));
                c.addView(interrupteur("Tap the button of the first resource I can afford", s.tapIt, v -> s.tapIt = v), pleine(10));
                c.addView(avecTitre("Wait up to … seconds for the buttons", nombre(s.timeout, true, 1, 300, v -> s.timeout = v)));
                c.addView(avecTitre("Wait … seconds after the tap", nombre(s.wait, true, 0, 60, v -> s.wait = v)));
                String[][] sj = sauts(f);
                c.addView(avecTitre("If I can afford one", choisir(sj[0], sj[1], s.yes, v -> s.yes = v)));
                c.addView(avecTitre("If I can afford none (or a number cannot be read)", choisir(sj[0], sj[1], s.no, v -> s.no = v)));
                break;
            case "read": {
                Flow.Target t0 = s.targets.get(0);
                c.addView(petit("Finds the picture, reads the number written beside it, and keeps it under a name so a “Compare two numbers” step can use it."), pleine(8));
                c.addView(avecTitre("Picture", cible(t0, false, null, false)));
                c.addView(avecTitre("The number is", choisir(SIDE_V, SIDE_L, t0.side, v -> t0.side = v)));
                c.addView(avecTitre("Keep the number as (a name, e.g. gold)", champ(s.var, "name", v -> s.var = v.trim())));
                c.addView(curseur("Match strictness", 50, 99, Math.max(50, s.thr), v -> s.thr = v));
                c.addView(avecTitre("Give up after … seconds", nombre(s.timeout, true, 1, 300, v -> s.timeout = v)));
                c.addView(avecTitre("If it cannot be read", choisirEchec(f, s)));
                break;
            }
            case "compare": {
                c.addView(petit("Is the first number (minus what you want to keep) at least the second? A number that was not read counts as “no”."), pleine(8));
                c.addView(avecTitre("The number you have (its name)", champ(s.var, "e.g. gold", v -> s.var = v.trim())));
                c.addView(avecTitre("must reach this number (its name)", champ(s.varB, "e.g. cost", v -> s.varB = v.trim())));
                c.addView(avecTitre("Keep at least … after paying", nombre(s.reserve, false, 0, 2000000000, v -> s.reserve = (long) v)));
                String[][] sjc = sauts(f);
                c.addView(avecTitre("If it is enough", choisir(sjc[0], sjc[1], s.yes, v -> s.yes = v)));
                c.addView(avecTitre("If it is not enough", choisir(sjc[0], sjc[1], s.no, v -> s.no = v)));
                break;
            }
            case "wait":
                c.addView(avecTitre("Wait … seconds", nombre(s.secs, true, 0, 600, v -> s.secs = v)));
                break;
            case "swipe":
                c.addView(avecTitre("Direction", choisir(DIR_V, DIR_L, s.dir, v -> s.dir = v)));
                c.addView(avecTitre("Swipes", nombre(s.max, false, 1, 50, v -> s.max = (int) v)));
                c.addView(avecTitre("Starts at … % across", nombre(s.ax, false, 0, 100, v -> s.ax = (int) v)));
                c.addView(avecTitre("Starts at … % down", nombre(s.ay, false, 0, 100, v -> s.ay = (int) v)));
                c.addView(avecTitre("Length … % of the screen", nombre(s.dist, false, 5, 90, v -> s.dist = (int) v)));
                c.addView(avecTitre("Wait … seconds after", nombre(s.wait, true, 0, 60, v -> s.wait = v)));
                break;
            case "back":
                c.addView(avecTitre("Wait … seconds after", nombre(s.wait, true, 0, 60, v -> s.wait = v)));
                break;
            case "goto": {
                String[][] sj2 = sauts(f);
                c.addView(avecTitre("Jump to", choisir(sj2[0], sj2[1], s.yes, v -> s.yes = v)));
                c.addView(petit("Careful with loops: a flow is cut after 400 steps."), pleine(6));
                break;
            }
            case "run": {
                List<String> v = new ArrayList<>(), l = new ArrayList<>();
                v.add("");
                l.add("– choose a flow –");
                for (Flow o : flows) {
                    if (o == f) continue;
                    v.add(o.id);
                    l.add(o.name);
                }
                c.addView(avecTitre("Flow to run", choisir(v.toArray(new String[0]), l.toArray(new String[0]), s.flow, x -> s.flow = x)));
                break;
            }
            case "routine":
                c.addView(avecTitre("Routine", choisir(ROU_V, ROU_L, s.routine, v -> s.routine = v)));
                c.addView(petit("Placing troops, casting spells and watching the battle is ready-made and cannot be taken apart. "
                        + "The buttons it uses are listed below: add your own pictures if the game changed their look."), pleine(8));
                for (Flow.Target t : s.targets) c.addView(cible(t, false, null), pleine(8));
                break;
            default:
                c.addView(petit("Stops the bot when this step is reached."), pleine(6));
        }
    }

    /** A named target with its pictures. `enlever` non-null adds a Remove button. */
    private View cible(Flow.Target t, boolean avecEnlever, Runnable enlever) {
        return cible(t, avecEnlever, enlever, true);
    }

    /** `legende` false hides the "Also used by the routines" note (check options). */
    private View cible(Flow.Target t, boolean avecEnlever, Runnable enlever, boolean legende) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(10), px(8), px(10), px(10));
        c.setBackground(fond(CHAMP, px(10), BORD, Math.max(1, px(1))));
        c.addView(champ(t.label, "Name (e.g. Gold button)", v -> t.label = v));
        if (legende && !t.slot.isEmpty()) c.addView(petit("Also used by the built-in routines (“" + t.slot + "”): the pictures below replace the app's own."), pleine(4));
        c.addView(rangeeImages(t.images), pleine(8));
        LinearLayout b = ligne();
        b.addView(bouton("+ Image", false, () -> choisirImage(t.images)));
        if (avecEnlever && enlever != null) {
            LinearLayout.LayoutParams m = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
            m.leftMargin = px(8);
            b.addView(bouton("Remove this button", false, () -> {
                enlever.run();
                touche();
                afficher(true);
            }), m);
        }
        c.addView(b, pleine(8));
        return c;
    }

    /** One resource of a "check" step: its button and cost, and where to read what you have. */
    private View optionPaiement(Flow.Step st, Flow.Target t, boolean avecEnlever, Runnable enlever) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(10), px(8), px(10), px(10));
        c.setBackground(fond(CHAMP, px(10), BORD, Math.max(1, px(1))));
        c.addView(champ(t.label, "Resource name (e.g. Gold)", v -> t.label = v));
        c.addView(avecTitre("Pay button picture", rangeeImages(t.images)));
        c.addView(bouton("+ Image", false, () -> choisirImage(t.images)), pleine(6));
        c.addView(avecTitre("The cost number is", choisir(SIDE_V, SIDE_L, t.side, v -> t.side = v)));
        c.addView(avecTitre("Top bar: picture of this resource's icon", rangeeImages(t.barImages)));
        c.addView(bouton("+ Image", false, () -> choisirImage(t.barImages)), pleine(6));
        c.addView(avecTitre("The amount you have is", choisir(SIDE_V, SIDE_L, t.barSide, v -> t.barSide = v)));
        if (!t.pret()) c.addView(texte("Needs both pictures", 12, ROUGE, false), pleine(6));
        if (avecEnlever) {
            c.addView(bouton("Remove this resource", false, () -> {
                enlever.run();
                touche();
                afficher(true);
            }), pleine(8));
        }
        return c;
    }

    /** The pictures of a list as a row of small previews, each with a remove link. */
    private View rangeeImages(List<String> liste) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        LinearLayout images = ligne();
        for (String nom : liste) images.addView(miniature(liste, nom));
        hs.addView(images);
        c.addView(hs);
        if (liste.isEmpty()) c.addView(texte("No picture yet", 12, ROUGE, false), pleine(2));
        return c;
    }

    private View miniature(List<String> liste, String nom) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(px(92), ViewGroup.LayoutParams.WRAP_CONTENT);
        m.rightMargin = px(8);
        v.setLayoutParams(m);
        ImageView im = new ImageView(this);
        im.setScaleType(ImageView.ScaleType.FIT_CENTER);
        im.setBackgroundColor(NOIR);
        Bitmap bm = apercu(nom);
        if (bm != null) im.setImageBitmap(bm);
        v.addView(im, new LinearLayout.LayoutParams(px(88), px(60)));
        String court = nom.substring(nom.lastIndexOf('/') + 1);
        TextView n = petit(bm == null ? court + " (missing)" : court);
        n.setSingleLine(true);
        n.setGravity(Gravity.CENTER);
        v.addView(n, pleine(2));
        TextView x = texte("✕ remove", 12, ROUGE, false);
        x.setPadding(px(4), px(6), px(4), px(6));
        x.setOnClickListener(w -> {
            liste.remove(nom);
            FlowStore.oublierImage(nom);
            touche();
            afficher(true);
        });
        v.addView(x);
        return v;
    }

    private Bitmap apercu(String nom) {
        try {
            File f = FlowStore.fichierImage(nom);
            if (!f.isFile()) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 200);
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ── pictures ──

    private void choisirImage(List<String> liste) {
        listeImage = liste;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(i, REQ_IMAGE);
        } catch (RuntimeException e) {
            toast("No app can pick a picture on this phone.");
        }
    }

    private static byte[] tout(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = i.read(b)) > 0) out.write(b, 0, n);
            return out.toByteArray();
        }
    }

    @Override
    protected void onActivityResult(int code, int resultat, Intent data) {
        super.onActivityResult(code, resultat, data);
        if (resultat != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (code == REQ_IMAGE) {
                byte[] octets = tout(getContentResolver().openInputStream(uri));
                Bitmap b = BitmapFactory.decodeByteArray(octets, 0, octets.length);
                if (b == null) {
                    toast("That file is not a picture.");
                    return;
                }
                recadrer(b);
            } else if (code == REQ_EXPORT) {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(FlowStore.ecrire(flows).getBytes(StandardCharsets.UTF_8));
                }
                toast("Flows exported.");
            } else if (code == REQ_IMPORT) {
                String json = new String(tout(getContentResolver().openInputStream(uri)), StandardCharsets.UTF_8);
                final int n = FlowStore.lire(json).size();       // throws if it is not a flows file
                confirmer("Replace all your flows with the " + n + " flow(s) of this file?", "Replace", () -> {
                    try {
                        FlowStore.remplacer(this, json);
                        courant = null;
                        afficher(false);
                    } catch (JSONException e) {
                        toast("Could not import: " + e.getMessage());
                    }
                });
            }
        } catch (IOException | JSONException | RuntimeException e) {
            toast("Failed: " + e.getMessage());
        }
    }

    /** Lets the user draw a box around the button on the picked screenshot, then saves that part. */
    private void recadrer(Bitmap b) {
        final List<String> cible = listeImage;
        if (cible == null) return;
        Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(NOIR);
        c.setPadding(px(10), px(24), px(10), px(10));
        c.addView(texte("Drag a box around the button, as tight as you can.", 14, TEXTE, false));
        CropView cv = new CropView(this);
        cv.setBitmap(b);
        c.addView(cv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout r = ligne();
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        m.leftMargin = px(6);
        r.addView(bouton("Cancel", false, d::dismiss), m);
        r.addView(bouton("Whole picture", false, () -> {
            ajouterImage(cible, b, Math.max(b.getWidth(), b.getHeight()));
            d.dismiss();
        }), m);
        r.addView(bouton("Use the box", true, () -> {
            Rect s = cv.selection();
            if (s == null) {
                toast("Draw a box on the button first.");
                return;
            }
            ajouterImage(cible, Bitmap.createBitmap(b, s.left, s.top, s.width(), s.height()), Math.max(b.getWidth(), b.getHeight()));
            d.dismiss();
        }), m);
        c.addView(r, pleine(8));
        d.setContentView(c);
        d.show();
    }

    private void ajouterImage(List<String> cible, Bitmap bmp, int refLong) {
        try {
            String nom = FlowStore.ajouterImage(this, bmp, refLong);
            cible.add(nom);
            touche();
            afficher(true);
        } catch (IOException e) {
            toast("Could not save the picture: " + e.getMessage());
        }
    }

    // ── export / import / run ──

    private void exporter() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "flows.json");
        startActivityForResult(i, REQ_EXPORT);
    }

    private void importer() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, REQ_IMPORT);
    }

    /** Starts the bot to run this one flow a single time (a quick way to test it). */
    private void lancerUnique(Flow f) {
        if (Controle.enMarche()) {
            toast("The bot is already running. Stop it first.");
            return;
        }
        if (f.manque() > 0) {
            toast("Add the missing pictures first.");
            return;
        }
        sauverMaintenant();
        if (!Acces.assurer(this)) {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return;
        }
        Bundle essai = new Bundle();
        essai.putString("flow", f.id);
        Intent jeu = getPackageManager().getLaunchIntentForPackage(Config.JEU);
        if (jeu != null) startActivity(jeu);
        Demarrage.lancer(this, essai, null);
    }
}
