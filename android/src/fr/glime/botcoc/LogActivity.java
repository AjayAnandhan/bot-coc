package fr.glime.botcoc;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** The whole log on one scrollable page: the last 100 lines, kept after restarts. Lines that
 *  were SKIPPED or FAILED, and errors, are coloured. New lines appear live. */
public final class LogActivity extends Activity {
    private static final int NOIR = 0xFF000000, BORD = 0xFF3A0A55, VIOLET = 0xFF61008A, VIOLET_CLAIR = 0xFFC79BE0;
    private static final int TEXTE = 0xFFEEEEEE, DOUX = 0xFF9A8AA6;

    private float dp;
    private ScrollView defile;
    private TextView texte;
    private TextView sousTitre;
    private final Journal.Ecouteur ecouteur = l -> runOnUiThread(this::afficher);

    private int px(float v) { return Math.round(v * dp); }

    private TextView bouton(String s, Runnable r) {
        TextView b = new TextView(this);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTextColor(VIOLET_CLAIR);
        b.setGravity(Gravity.CENTER);
        b.setPadding(px(12), px(8), px(12), px(8));
        b.setMinHeight(px(40));
        GradientDrawable g = new GradientDrawable();
        g.setColor(NOIR);
        g.setCornerRadius(px(10));
        g.setStroke(Math.max(1, px(1)), VIOLET);
        b.setBackground(g);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        getWindow().setStatusBarColor(NOIR);
        getWindow().setNavigationBarColor(NOIR);
        LinearLayout racine = new LinearLayout(this);
        racine.setOrientation(LinearLayout.VERTICAL);
        racine.setBackgroundColor(NOIR);
        racine.setPadding(px(12), px(20), px(12), px(12));

        LinearLayout tete = new LinearLayout(this);
        tete.setGravity(Gravity.CENTER_VERTICAL);
        tete.addView(bouton("‹ Back", this::finish));
        TextView titre = new TextView(this);
        titre.setText("Bot log");
        titre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        titre.setTextColor(TEXTE);
        titre.setTypeface(Typeface.DEFAULT_BOLD);
        titre.setPadding(px(12), 0, 0, 0);
        tete.addView(titre, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tete.addView(bouton("Copy all", this::copier));
        racine.addView(tete, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sousTitre = new TextView(this);
        sousTitre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sousTitre.setTextColor(DOUX);
        sousTitre.setPadding(0, px(8), 0, px(8));
        racine.addView(sousTitre, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        defile = new LogScroll(this);
        GradientDrawable cadre = new GradientDrawable();
        cadre.setColor(NOIR);
        cadre.setCornerRadius(px(6));
        cadre.setStroke(Math.max(1, px(1)), BORD);
        defile.setBackground(cadre);
        defile.setPadding(px(8), px(8), px(8), px(8));
        texte = new TextView(this);
        texte.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        texte.setTypeface(Typeface.MONOSPACE);
        texte.setTextColor(TEXTE);
        texte.setTextIsSelectable(false);       // selecting text fights with scrolling: use "Copy all"
        defile.addView(texte, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        racine.addView(defile, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bas = new LinearLayout(this);
        bas.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        m.rightMargin = px(8);
        bas.addView(bouton("▲ Top", () -> defile.fullScroll(View.FOCUS_UP)), m);
        bas.addView(bouton("▼ Latest", () -> defile.fullScroll(View.FOCUS_DOWN)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams mb = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mb.topMargin = px(8);
        racine.addView(bas, mb);
        setContentView(racine);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Journal.ecouter(ecouteur);
        afficher();
        defile.post(() -> defile.fullScroll(View.FOCUS_DOWN));
    }

    @Override
    protected void onPause() {
        super.onPause();
        Journal.oublier(ecouteur);
    }

    private boolean enBas() {
        View contenu = defile.getChildAt(0);
        if (contenu == null) return true;
        return contenu.getBottom() - (defile.getHeight() + defile.getScrollY()) < px(48);
    }

    private void afficher() {
        List<String> lignes = Journal.dernieres(Journal.MAX);
        final boolean suivre = enBas();
        final int y = defile.getScrollY();
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (String l : lignes) {
            if (sb.length() > 0) sb.append('\n');
            int d = sb.length();
            sb.append(l);
            sb.setSpan(new ForegroundColorSpan(MainActivity.couleurDe(l)), d, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (lignes.isEmpty()) sb.append("Nothing logged yet. Start the bot and its steps will appear here.");
        texte.setText(sb);
        sousTitre.setText("Last " + Journal.MAX + " lines, kept after restarts (" + lignes.size() + " now). "
                + "Orange = a step was SKIPPED, red = FAILED or an error.");
        if (suivre) defile.post(() -> defile.fullScroll(View.FOCUS_DOWN));
        else defile.post(() -> defile.scrollTo(0, y));      // a new line must not move what you are reading
    }

    private void copier() {
        StringBuilder sb = new StringBuilder();
        for (String l : Journal.dernieres(Journal.MAX)) sb.append(l).append('\n');
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(ClipData.newPlainText("Bot CoC log", sb.toString()));
        Toast.makeText(this, "Log copied. Paste it wherever you need.", Toast.LENGTH_LONG).show();
    }
}
