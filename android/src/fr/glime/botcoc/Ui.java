package fr.glime.botcoc;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.function.Consumer;

/** Small view builders for the Automations screens, in the same black and violet style as the Bot
 *  page (MainActivity keeps its own private copies; this class is only used by the new screens). */
final class Ui {
    private Ui() {}

    static final int NOIR = 0xFF000000, CARTE = 0xFF0A0A0A, BORD = 0xFF3A0A55, VIOLET = 0xFF61008A;
    static final int VIOLET_CLAIR = 0xFFC79BE0, TEXTE = 0xFFEEEEEE, DOUX = 0xFF9A8AA6;
    static final int ROUGE = 0xFFFF6B6B, VERT = 0xFF7FD18B, BLANC = 0xFFFFFFFF;

    static int px(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable fond(Context c, int couleur, float rayonDp, int bord, boolean trait) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(couleur);
        g.setCornerRadius(px(c, rayonDp));
        if (trait) g.setStroke(Math.max(1, px(c, 1)), bord);
        return g;
    }

    static TextView texte(Context c, float sp, int couleur, boolean gras) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(couleur);
        if (gras) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView section(Context c, String s) {
        TextView t = texte(c, 12, DOUX, false);
        t.setText(s.toUpperCase(java.util.Locale.US));
        t.setLetterSpacing(0.08f);
        t.setPadding(px(4, c), 0, 0, 0);
        return t;
    }

    private static int px(int v, Context c) { return px(c, v); }

    static LinearLayout.LayoutParams lp(Context c, int w, int h, float topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h);
        l.topMargin = px(c, topDp);
        return l;
    }

    static LinearLayout colonne(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout ligne(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** A framed block. */
    static LinearLayout carte(Context c) {
        LinearLayout l = colonne(c);
        l.setBackground(fond(c, CARTE, 10, BORD, true));
        l.setPadding(px(c, 12), px(c, 10), px(c, 12), px(c, 12));
        return l;
    }

    /** Rounded button: filled violet (main) or outlined (secondary). */
    static TextView bouton(Context c, String s, boolean principal, Runnable clic) {
        TextView b = texte(c, 14, BLANC, principal);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setPadding(px(c, 14), px(c, 10), px(c, 14), px(c, 10));
        b.setMinHeight(px(c, 44));
        b.setBackground(fond(c, principal ? VIOLET : NOIR, 12, principal ? VIOLET : BORD, true));
        b.setOnClickListener(v -> clic.run());
        return b;
    }

    /** Same button but greyed and not clickable (features that come in the next phase). */
    static TextView boutonInactif(Context c, String s) {
        TextView b = bouton(c, s, false, () -> { });
        b.setEnabled(false);
        b.setClickable(false);
        b.setAlpha(0.45f);
        return b;
    }

    static TextView petitBouton(Context c, String s, int couleur, Runnable clic) {
        TextView b = texte(c, 13, couleur, false);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setPadding(px(c, 12), px(c, 8), px(c, 12), px(c, 8));
        b.setMinHeight(px(c, 40));
        b.setBackground(fond(c, NOIR, 10, BORD, true));
        b.setOnClickListener(v -> clic.run());
        return b;
    }

    static TextView puce(Context c, String s, int couleur) {
        TextView t = texte(c, 11, couleur, false);
        t.setText(s);
        t.setPadding(px(c, 8), px(c, 2), px(c, 8), px(c, 2));
        t.setBackground(fond(c, NOIR, 8, couleur, true));
        return t;
    }

    static Switch interrupteur(Context c, String s, boolean etat, Consumer<Boolean> change) {
        Switch w = new Switch(c);
        w.setText(s);
        w.setTextColor(TEXTE);
        w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        int[][] etats = {{android.R.attr.state_checked}, {}};
        w.setThumbTintList(new ColorStateList(etats, new int[]{BLANC, DOUX}));
        w.setTrackTintList(new ColorStateList(etats, new int[]{VIOLET, 0xFF2B1838}));
        w.setChecked(etat);
        w.setOnCheckedChangeListener((v, e) -> change.accept(e));
        return w;
    }

    /** A labelled text box; {@code change} gets the text after every edit. */
    static LinearLayout champ(Context c, String titre, String valeur, String indice, int type, Consumer<String> change) {
        LinearLayout bloc = colonne(c);
        if (titre != null) bloc.addView(texte(c, 12, DOUX, false), 0);
        if (titre != null) ((TextView) bloc.getChildAt(0)).setText(titre);
        EditText e = new EditText(c);
        e.setTextColor(BLANC);
        e.setHintTextColor(0xFF5F5068);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        e.setInputType(type);
        if ((type & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0) e.setSingleLine(true);
        else e.setMinLines(2);
        e.setPadding(px(c, 10), px(c, 8), px(c, 10), px(c, 8));
        e.setBackground(fond(c, CARTE, 8, VIOLET, true));
        e.setHint(indice);
        e.setText(valeur);
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable s) { change.accept(s.toString()); }
        });
        bloc.addView(e, lp(c, -1, -2, titre != null ? 4 : 0));
        return bloc;
    }

    static final int TEXTE_SIMPLE = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    static final int TEXTE_LONG = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    static final int NOMBRE = InputType.TYPE_CLASS_NUMBER;
    static final int DECIMAL = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    static final int DECIMAL_SIGNE = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED;

    /** A drop-down look-alike: shows the current choice, opens a list when tapped. */
    static LinearLayout choix(Context c, String titre, String[] libelles, String[] valeurs, String courant, Consumer<String> change) {
        LinearLayout bloc = colonne(c);
        if (titre != null) {
            TextView t = texte(c, 12, DOUX, false);
            t.setText(titre);
            bloc.addView(t);
        }
        int pos = 0;
        for (int i = 0; i < valeurs.length; i++) if (valeurs[i].equals(courant)) pos = i;
        TextView v = texte(c, 14, BLANC, false);
        v.setText(libelles.length == 0 ? "(nothing to choose)" : libelles[pos] + "  \u25BE");
        v.setPadding(px(c, 10), px(c, 10), px(c, 10), px(c, 10));
        v.setMinHeight(px(c, 44));
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setBackground(fond(c, CARTE, 8, VIOLET, true));
        final int actuel = pos;
        v.setOnClickListener(x -> {
            if (libelles.length == 0) return;
            new AlertDialog.Builder(c).setTitle(titre == null ? "Choose" : titre)
                    .setSingleChoiceItems(libelles, actuel, (d, which) -> {
                        d.dismiss();
                        change.accept(valeurs[which]);
                    }).setNegativeButton("Cancel", null).show();
        });
        bloc.addView(v, lp(c, -1, -2, titre != null ? 4 : 0));
        return bloc;
    }

    static View espace(Context c, int largeurDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(px(c, largeurDp), 1));
        return v;
    }
}
