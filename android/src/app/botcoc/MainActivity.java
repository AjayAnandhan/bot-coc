package app.botcoc;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;

/** L'écran de l'appli, comme celle du PC : village, curseurs, butin, Lancer/Arrêter, compteurs,
 *  journal (ou état actuel). */
public final class MainActivity extends Activity {
    private static final int BLACK = 0xFF000000, CARD_BG = 0xFF0A0A0A, BORDER = 0xFF3A0A55, PURPLE = 0xFF61008A;
    private static final int LIGHT_PURPLE = 0xFFC79BE0, TEXT = 0xFFEEEEEE, SOFT = 0xFF9A8AA6;
    private static final int RED = 0xFFFF6B6B, GREEN = 0xFF7FD18B, LOG_GRAY = 0xFFBDBDBD;

    private SharedPreferences prefs;
    private float dp;
    private final List<Runnable> updates = new ArrayList<>();
    private final List<View> adjustable = new ArrayList<>();
    private TextView alert, button, number, word, smalls, logTitle, phase, detail, botLog;
    private ScrollView scrollLog;
    private LinearLayout stateView;
    private String phaseText = "Ready", detailText = "Choose your settings, then start the bot.";
    private final Controller.Listener listener = () -> runOnUiThread(this::update);
    private final BotLog.Listener logListener = l -> runOnUiThread(() -> {
        trackPhase(l);
        updateLog();
    });

    private int px(float v) { return Math.round(v * dp); }

    private static GradientDrawable background(int color, float radius, int edge, int thickness) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (thickness > 0) g.setStroke(thickness, edge);
        return g;
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView title(String s) {
        TextView t = text(12, SOFT, false);
        t.setText(s.toUpperCase(Locale.US));
        t.setLetterSpacing(0.08f);
        t.setPadding(px(10), 0, 0, 0);
        return t;
    }

    private LinearLayout.LayoutParams margin(int widthPx, int heightPx, float top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(widthPx, heightPx);
        l.topMargin = px(top);
        return l;
    }

    /** Bouton arrondi qui reste enfoncé (village, ressources). */
    private TextView choice(String s, Supplier<Boolean> tick, Runnable click) {
        TextView b = text(14, 0xFFFFFFFF, false);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(v -> {
            click.run();
            updateAll();
        });
        updates.add(() -> {
            boolean c = tick.get();
            b.setBackground(background(c ? PURPLE : BLACK, px(14), c ? PURPLE : BORDER, Math.max(1, px(1))));
            b.setAlpha(b.isEnabled() ? 1f : 0.5f);
        });
        adjustable.add(b);
        return b;
    }

    private Switch toggle(String s, Supplier<Boolean> tick, java.util.function.Consumer<Boolean> change) {
        Switch w = new Switch(this);
        w.setText(s);
        w.setTextColor(TEXT);
        w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        int[][] states = {{android.R.attr.state_checked}, {}};
        w.setThumbTintList(new ColorStateList(states, new int[]{0xFFFFFFFF, 0xFF9A8AA6}));
        w.setTrackTintList(new ColorStateList(states, new int[]{PURPLE, 0xFF2B1838}));
        w.setChecked(tick.get());
        w.setOnCheckedChangeListener((v, c) -> {
            change.accept(c);
            updateAll();
        });
        return w;
    }

    /** Un réglage : titre, case où taper la valeur, curseur à étoile. */
    private LinearLayout setting(String name, Supplier<String> value, Supplier<Double> position, double min, double max,
                                 double step, DoubleConsumer moved, Supplier<Boolean> visible) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, 0, px(10), 0);
        TextView t = title(name);
        line.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        EditText input = new EditText(this);
        input.setTextColor(0xFFFFFFFF);
        input.setTypeface(Typeface.DEFAULT_BOLD);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setPadding(px(8), px(6), px(8), px(6));
        input.setSelectAllOnFocus(true);
        input.setOnFocusChangeListener((v, f) -> input.setBackground(background(CARD_BG, px(6), f ? 0xFFD7A6F0 : PURPLE, Math.max(1, px(1)))));
        input.setBackground(background(CARD_BG, px(6), PURPLE, Math.max(1, px(1))));
        Runnable validate = () -> {
            String s = input.getText().toString().replace(",", ".").replaceAll("\\s", "");
            try {
                moved.accept(Math.max(min, Double.parseDouble(s)));
            } catch (NumberFormatException ignored) {
            }
            input.clearFocus();
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
            updateAll();
        };
        input.setOnEditorActionListener((v, a, e) -> {
            validate.run();
            return true;
        });
        line.addView(input, new LinearLayout.LayoutParams(px(96), -2));
        block.addView(line);
        SliderView g = new SliderView(this);
        g.bounds(min, max, step);
        g.listenTo(v -> {
            moved.accept(v);
            updateAll();
        });
        block.addView(g, margin(-1, -2, 12));
        adjustable.add(input);
        adjustable.add(g);
        updates.add(() -> {
            block.setVisibility(visible.get() ? View.VISIBLE : View.GONE);
            if (!input.hasFocus()) input.setText(value.get());
            g.value(position.get());
        });
        return block;
    }

    private static String millions(double v) { return String.format(Locale.US, "%.1f M", v); }

    private boolean builders() { return prefs.getString("village", "auto").equals("ouvriers"); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        prefs = AppSettings.prefs(this);
        Config.opencv();
        TemplateFiles.install(this);
        getWindow().setStatusBarColor(BLACK);
        getWindow().setNavigationBarColor(BLACK);

        ScrollView scrolls = new ScrollView(this);
        scrolls.setBackgroundColor(BLACK);
        scrolls.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(16), px(20), px(16), px(16));
        scrolls.addView(col);

        alert = text(13, RED, false);
        alert.setPadding(px(10), 0, px(10), px(12));
        alert.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        col.addView(alert);

        col.addView(title("Village"));
        col.addView(choice("Auto", () -> prefs.getString("village", "auto").equals("auto"),
                () -> prefs.edit().putString("village", "auto").apply()), margin(-1, px(40), 8));
        LinearLayout villages = new LinearLayout(this);
        villages.addView(choice("Main", () -> prefs.getString("village", "auto").equals("principal"),
                () -> prefs.edit().putString("village", "principal").apply()), new LinearLayout.LayoutParams(0, px(40), 1));
        View e1 = new View(this);
        villages.addView(e1, new LinearLayout.LayoutParams(px(6), 1));
        villages.addView(choice("Builder", this::builders,
                () -> prefs.edit().putString("village", "ouvriers").apply()), new LinearLayout.LayoutParams(0, px(40), 1));
        col.addView(villages, margin(-1, -2, 6));

        col.addView(setting("Attacks", () -> prefs.getInt("attaques", 14) == 0 ? "endless" : String.valueOf(prefs.getInt("attaques", 14)),
                () -> (double) prefs.getInt("attaques", 14), 0, 60, 1,
                v -> prefs.edit().putInt("attaques", (int) Math.round(v)).apply(), () -> true), margin(-1, -2, 16));
        col.addView(setting("Max battle duration", () -> prefs.getInt("duree", 29) == 0 ? "no limit" : prefs.getInt("duree", 29) + " s",
                () -> (double) prefs.getInt("duree", 29), 0, 180, 1,
                v -> prefs.edit().putInt("duree", (int) Math.round(v)).apply(), () -> !builders()), margin(-1, -2, 14));
        col.addView(setting("Surrender with no damage after", () -> prefs.getInt("fige", 6) == 0 ? "never" : prefs.getInt("fige", 6) + " s",
                () -> (double) prefs.getInt("fige", 6), 0, 60, 1,
                v -> prefs.edit().putInt("fige", (int) Math.round(v)).apply(), () -> !builders()), margin(-1, -2, 14));

        LinearLayout loot = new LinearLayout(this);
        loot.setGravity(Gravity.CENTER_VERTICAL);
        loot.addView(title("Minimum loot"), new LinearLayout.LayoutParams(0, -2, 1));
        Switch perResource = toggle("Per resource", () -> prefs.getBoolean("parRessource", false),
                c -> prefs.edit().putBoolean("parRessource", c).apply());
        loot.addView(perResource);
        adjustable.add(perResource);
        updates.add(() -> loot.setVisibility(builders() ? View.GONE : View.VISIBLE));
        col.addView(loot, margin(-1, -2, 14));

        col.addView(setting("Total", () -> millions(prefs.getFloat("butin", 2.2f)), () -> (double) prefs.getFloat("butin", 2.2f), 0, 6, 0.1,
                v -> prefs.edit().putFloat("butin", (float) (Math.round(v * 10) / 10.0)).apply(),
                () -> !builders() && !prefs.getBoolean("parRessource", false)), margin(-1, -2, 8));
        LinearLayout resources = new LinearLayout(this);
        String[][] r = {{"Gold", "avecOr", "1"}, {"Elixir", "avecElixir", "0"}, {"Dark", "avecNoir", "1"}};
        for (int i = 0; i < r.length; i++) {
            String key = r[i][1];
            boolean fallback = r[i][2].equals("1");
            if (i > 0) resources.addView(new View(this), new LinearLayout.LayoutParams(px(6), 1));
            resources.addView(choice(r[i][0], () -> prefs.getBoolean(key, fallback),
                    () -> prefs.edit().putBoolean(key, !prefs.getBoolean(key, fallback)).apply()), new LinearLayout.LayoutParams(0, px(40), 1));
        }
        updates.add(() -> resources.setVisibility(!builders() && prefs.getBoolean("parRessource", false) ? View.VISIBLE : View.GONE));
        col.addView(resources, margin(-1, -2, 8));
        col.addView(setting("Gold", () -> millions(prefs.getFloat("butinOr", 1f)), () -> (double) prefs.getFloat("butinOr", 1f), 0, 3, 0.1,
                v -> prefs.edit().putFloat("butinOr", (float) (Math.round(v * 10) / 10.0)).apply(),
                () -> !builders() && prefs.getBoolean("parRessource", false) && prefs.getBoolean("avecOr", true)), margin(-1, -2, 12));
        col.addView(setting("Elixir", () -> millions(prefs.getFloat("butinElixir", 1f)), () -> (double) prefs.getFloat("butinElixir", 1f), 0, 3, 0.1,
                v -> prefs.edit().putFloat("butinElixir", (float) (Math.round(v * 10) / 10.0)).apply(),
                () -> !builders() && prefs.getBoolean("parRessource", false) && prefs.getBoolean("avecElixir", false)), margin(-1, -2, 12));
        col.addView(setting("Dark", () -> Digits.spaces(prefs.getInt("butinNoir", 8000)), () -> (double) prefs.getInt("butinNoir", 8000), 0, 20000, 500,
                v -> prefs.edit().putInt("butinNoir", (int) Math.round(v)).apply(),
                () -> !builders() && prefs.getBoolean("parRessource", false) && prefs.getBoolean("avecNoir", true)), margin(-1, -2, 12));

        button = text(16, 0xFFFFFFFF, true);
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(v -> press());
        col.addView(button, margin(-1, px(48), 22));

        LinearLayout counters = new LinearLayout(this);
        counters.setOrientation(LinearLayout.VERTICAL);
        counters.setGravity(Gravity.CENTER_HORIZONTAL);
        counters.setPadding(0, px(10), 0, px(10));
        counters.setBackground(background(CARD_BG, px(6), BORDER, Math.max(1, px(1))));
        number = text(40, 0xFFFFFFFF, true);
        word = text(14, LIGHT_PURPLE, false);
        smalls = text(12, SOFT, false);
        smalls.setPadding(0, px(4), 0, 0);
        counters.addView(number);
        counters.addView(word);
        counters.addView(smalls);
        col.addView(counters, margin(-1, -2, 10));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        logTitle = title("Status");
        head.addView(logTitle, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(toggle("History", () -> prefs.getBoolean("historique", false),
                c -> prefs.edit().putBoolean("historique", c).apply()));
        col.addView(head, margin(-1, -2, 16));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(background(BLACK, px(6), BORDER, Math.max(1, px(1))));
        box.setPadding(px(8), px(8), px(8), px(8));
        scrollLog = new ScrollView(this);
        botLog = text(11, LOG_GRAY, false);
        botLog.setTypeface(Typeface.MONOSPACE);
        scrollLog.addView(botLog);
        box.addView(scrollLog, new LinearLayout.LayoutParams(-1, px(300)));
        stateView = new LinearLayout(this);
        stateView.setOrientation(LinearLayout.VERTICAL);
        stateView.setGravity(Gravity.CENTER);
        phase = text(22, 0xFFFFFFFF, true);
        phase.setGravity(Gravity.CENTER);
        detail = text(13, SOFT, false);
        detail.setTypeface(Typeface.MONOSPACE);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(px(8), px(10), px(8), 0);
        stateView.addView(phase);
        stateView.addView(detail);
        box.addView(stateView, new LinearLayout.LayoutParams(-1, px(180)));
        col.addView(box, margin(-1, -2, 6));

        setContentView(scrolls);
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Controller.listenTo(listener);
        BotLog.listenTo(logListener);
        for (String l : BotLog.lastOnes(40)) trackPhase(l);
        update();
        updateLog();
    }

    @Override
    protected void onPause() {
        Controller.forget(listener);
        BotLog.forget(logListener);
        super.onPause();
    }

    private boolean accessibilityEnabled() { return AccessRestorer.ensure(this); }

    private void updateAll() {
        boolean free = !Controller.running();
        for (View v : adjustable) v.setEnabled(free);
        for (Runnable r : updates) r.run();
    }

    private void update() {
        boolean on = Controller.running();
        boolean a = accessibilityEnabled();
        alert.setVisibility(a ? View.GONE : View.VISIBLE);
        alert.setText("The Bot CoC accessibility service is off: tap here to turn it on.");
        button.setText(on ? "■  Stop" : "▶  Start");
        button.setTextColor(on ? LIGHT_PURPLE : 0xFFFFFFFF);
        button.setBackground(background(on ? BLACK : PURPLE, px(14), PURPLE, on ? px(2) : 0));
        int n = on ? Controller.attack : Controller.doneOnes;
        number.setText(String.valueOf(n));
        word.setText(n > 1 ? "attacks" : "attack");
        int b = Controller.stalls;
        smalls.setText(Controller.followers + " Next · " + b + (b > 1 ? " blocks" : " block"));
        updateAll();
        updateLog();
    }

    private static int colorOf(String l) {
        if (l.matches(".*(Blocked|can't place|Error).*")) return RED;
        if (l.matches(".*(Done:|checked: everything is deployed|Main village:|Builder Base).*")) return GREEN;
        if (l.matches(".*(Attack #|→).*")) return LIGHT_PURPLE;
        return LOG_GRAY;
    }

    /** L'état actuel en une phrase, d'après la dernière ligne du journal (comme sur le PC). */
    private void trackPhase(String l) {
        String t = l.replaceFirst("^\\d\\d:\\d\\d:\\d\\d\\s+", "").trim();
        if (t.isEmpty()) return;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^Attack #(\\d+)").matcher(t);
        if (m.find()) phaseText = "Attack " + m.group(1) + ": looking for a village";
        else if (t.startsWith("Village detected")) {
            String v = t.replace("Village detected: ", "");
            phaseText = v.isEmpty() ? v : Character.toUpperCase(v.charAt(0)) + v.substring(1);
        } else if (t.contains("→ next")) phaseText = "Next village (not enough loot)";
        else if (t.startsWith("butin")) phaseText = "Village found";
        else if (t.matches("^(bar|army|top view|bottom view:.*taps|still missing|checked).*")) phaseText = "Deploying troops";
        else if (t.matches(".*(spells on|no visible troops).*")) phaseText = "Spells cast, battle in progress";
        else if (t.contains("abilities")) phaseText = "Battle in progress";
        else if (t.contains("speed ×4")) phaseText = "Battle in progress (×4)";
        else if (t.matches(".*(surrender|→ confirm).*")) phaseText = "Surrendering";
        else if (t.matches(".*(→ go home|already back).*")) phaseText = "Returning to the village";
        else if (t.startsWith("Blocked")) phaseText = "Blocked, retrying";
        else if (t.contains("game hidden")) phaseText = "Paused: the game is hidden";
        else if (t.contains("foreground")) phaseText = "Back in the game";
        else if (t.startsWith("Done:")) phaseText = "Finished";
        else if (t.startsWith("Stop requested")) phaseText = "Stopped";
        else if (t.matches(".*→ (combat|trouver|attaquer).*")) phaseText = "Looking for a village";
        detailText = t;
    }

    private void updateLog() {
        boolean history = prefs.getBoolean("historique", false);
        logTitle.setText((history ? "Log" : "Status").toUpperCase(Locale.US));
        scrollLog.setVisibility(history ? View.VISIBLE : View.GONE);
        stateView.setVisibility(history ? View.GONE : View.VISIBLE);
        phase.setText(phaseText);
        phase.setTextColor(phaseText.contains("Blocked") ? RED : phaseText.equals("Finished") ? GREEN : 0xFFFFFFFF);
        detail.setText(detailText);
        if (!history) return;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (String l : BotLog.lastOnes(300)) {
            if (sb.length() > 0) sb.append('\n');
            int d = sb.length();
            sb.append(l);
            sb.setSpan(new ForegroundColorSpan(colorOf(l)), d, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        botLog.setText(sb);
        scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
    }

    private void press() {
        if (Controller.running()) {
            Controller.halt();
            return;
        }
        if (!accessibilityEnabled()) {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return;
        }
        phaseText = "Starting";
        detailText = "";
        Intent game = getPackageManager().getLaunchIntentForPackage(Config.GAME);
        if (game != null) startActivity(game);
        Startup.launch(this, null, null);
    }
}
