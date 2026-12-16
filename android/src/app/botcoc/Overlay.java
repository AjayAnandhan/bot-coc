package app.botcoc;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** La pastille en haut au centre (étoile, « 3 / 14 », point d'état) et le panneau qui s'ouvre
 *  quand on la touche : bouton Lancer/Arrêter, compteurs, 5 dernières lignes du journal. */
final class Overlay {
    static final int BLACK = 0xFF000000, BORDER = 0xFF3A0A55, STAR_COLOR = 0xFFD7A6F0, PURPLE = 0xFF61008A;
    static final int TEXT = 0xFFEEEEEE, SOFT = 0xFF9A8AA6, LOG_NAME = 0xFFC8A6DD, LINE = 0xFF2B1838;
    static final int GREEN = 0xFF7FD18B, ORANGE = 0xFFE0A83A, RED = 0xFFFF6B6B, GRAY = 0xFF5F5068, MAUVE = 0xFFC79BE0;
    private static final long CLOSE_MS = 6000;

    private final BotService service;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private final float dp;

    private LinearLayout pill;
    private TextView count;
    private View point;
    private WindowManager.LayoutParams lpPill;
    private LinearLayout panel;
    private WindowManager.LayoutParams lpPanel;
    private TextView big, details, button, botLog;
    private boolean gameVisible = false, panelOpen = false, pillShown = false, panelShown = false;
    private long closeOutside = 0;
    private volatile long gestureEnd = 0;
    private final Runnable dismiss = this::closePanel;
    private static final long UNUSED_SHARE_MS = 120_000;
    private final Runnable stopSharing = this::stopUnusedSharing;
    private boolean plannedCut = false;
    static volatile boolean panelVisible = false;
    /** Luminosité demandée par la pastille pendant le bot (choix « écran au minimum »). */
    private static final float BOT_LIGHT = 0.01f;
    private volatile long lightTrialUntil = 0;
    private final Controller.Listener controlListener = () -> main.post(this::update);
    private final BotLog.Listener logListener = l -> main.post(this::updateLog);

    Overlay(BotService service) {
        this.service = service;
        this.wm = service.getSystemService(WindowManager.class);
        this.prefs = AppSettings.prefs(service);
        this.dp = service.getResources().getDisplayMetrics().density;
        construct();
        Controller.listenTo(controlListener);
        BotLog.listenTo(logListener);
        update();
        main.postDelayed(this::verifyGame, 1000);
    }

    /** Le jeu était peut-être déjà ouvert avant le service : on regarde la fenêtre active. */
    private void verifyGame() {
        gameVisible = service.gameInForeground();
        updateVisibility();
    }

    private int px(float v) { return Math.round(v * dp); }

    private static GradientDrawable background(int color, float radius, int edge, float thickness) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (thickness > 0) g.setStroke(Math.max(1, Math.round(thickness)), edge);
        return g;
    }

    /** L'étoile à quatre branches de l'appli du PC. */
    static final class Star extends View {
        private final Paint paintObj = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Star(Context c, int color) {
            super(c);
            paintObj.setColor(color);
            path.moveTo(12, 0);
            path.cubicTo(12.75f, 6.6f, 17.4f, 11.25f, 24, 12);
            path.cubicTo(17.4f, 12.75f, 12.75f, 17.4f, 12, 24);
            path.cubicTo(11.25f, 17.4f, 6.6f, 12.75f, 0, 12);
            path.cubicTo(6.6f, 11.25f, 11.25f, 6.6f, 12, 0);
            path.close();
        }

        @Override
        protected void onDraw(Canvas c) {
            float k = Math.min(getWidth(), getHeight()) / 24f;
            c.save();
            c.translate((getWidth() - 24 * k) / 2, (getHeight() - 24 * k) / 2);
            c.scale(k, k);
            c.drawPath(path, paintObj);
            c.restore();
        }
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(service);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void construct() {
        pill = new LinearLayout(service);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(px(11), px(6), px(11), px(6));
        pill.setBackground(background(BLACK, px(99), BORDER, dp));
        pill.addView(new Star(service, STAR_COLOR), new LinearLayout.LayoutParams(px(15), px(15)));
        count = text(14, TEXT, true);
        LinearLayout.LayoutParams lc = new LinearLayout.LayoutParams(-2, -2);
        lc.leftMargin = px(7);
        lc.rightMargin = px(7);
        pill.addView(count, lc);
        point = new View(service);
        point.setBackground(background(GRAY, px(4), 0, 0));
        pill.addView(point, new LinearLayout.LayoutParams(px(8), px(8)));
        pill.setOnTouchListener(new Slider());

        lpPill = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        lpPill.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lpPill.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lpPill.x = prefs.getInt("pastilleX", 0);
        lpPill.y = prefs.getInt("pastilleY", px(6));
        lpPill.setTitle("Bot CoC");

        panel = new LinearLayout(service);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(px(12), px(12), px(12), px(12));
        panel.setBackground(background(BLACK, px(16), BORDER, dp));
        LinearLayout head = new LinearLayout(service);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(new Star(service, STAR_COLOR), new LinearLayout.LayoutParams(px(13), px(13)));
        TextView title = text(13, TEXT, true);
        title.setText("Bot CoC");
        LinearLayout.LayoutParams lt = new LinearLayout.LayoutParams(-2, -2);
        lt.leftMargin = px(8);
        head.addView(title, lt);
        panel.addView(head);
        LinearLayout line = new LinearLayout(service);
        line.setGravity(Gravity.BOTTOM);
        big = text(30, TEXT, true);
        details = text(12, SOFT, false);
        LinearLayout.LayoutParams ld = new LinearLayout.LayoutParams(-2, -2);
        ld.leftMargin = px(5);
        ld.bottomMargin = px(3);
        line.addView(big);
        line.addView(details, ld);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
        ll.topMargin = px(10);
        panel.addView(line, ll);
        button = text(13, Color.WHITE, true);
        button.setGravity(Gravity.CENTER);
        button.setLetterSpacing(0.02f);
        button.setBackground(background(PURPLE, px(14), 0, 0));
        button.setOnClickListener(v -> press());
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(-1, px(34));
        lb.topMargin = px(10);
        lb.bottomMargin = px(8);
        panel.addView(button, lb);
        View lineItem = new View(service);
        lineItem.setBackgroundColor(LINE);
        panel.addView(lineItem, new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(dp))));
        botLog = text(11, LOG_NAME, false);
        botLog.setTypeface(Typeface.MONOSPACE);
        botLog.setLineSpacing(0, 1.2f);
        botLog.setMaxLines(5);
        botLog.setSingleLine(false);
        LinearLayout.LayoutParams lj = new LinearLayout.LayoutParams(-1, -2);
        lj.topMargin = px(6);
        panel.addView(botLog, lj);
        panel.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_OUTSIDE) {
                if (System.currentTimeMillis() > gestureEnd + 250) {
                    closePanel();
                    closeOutside = System.currentTimeMillis();
                }
                return true;
            }
            restartTimer();
            return false;
        });

        lpPanel = new WindowManager.LayoutParams(px(300), -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        lpPanel.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lpPanel.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lpPanel.setTitle("Bot CoC panel");
    }

    /** Glisser la pastille la déplace ; la toucher ouvre ou ferme le panneau. */
    private final class Slider implements View.OnTouchListener {
        float x0, y0;
        int px0, py0;
        boolean swipes;
        final int threshold = ViewConfiguration.get(service).getScaledTouchSlop();

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    px0 = lpPill.x;
                    py0 = lpPill.y;
                    swipes = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (!swipes && Math.hypot(dx, dy) > threshold) swipes = true;
                    if (swipes) {
                        lpPill.x = px0 + Math.round(dx);
                        lpPill.y = Math.max(0, py0 + Math.round(dy));
                        if (pillShown) wm.updateViewLayout(pill, lpPill);
                        if (panelShown) placePanel();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (swipes) {
                        prefs.edit().putInt("pastilleX", lpPill.x).putInt("pastilleY", lpPill.y).apply();
                    } else if (panelOpen) {
                        closePanel();
                    } else if (System.currentTimeMillis() - closeOutside > 400) {
                        openPanel();
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    private void placePanel() {
        lpPanel.x = lpPill.x;
        lpPanel.y = lpPill.y + Math.max(pill.getHeight(), px(30)) + px(6);
        if (panelShown) wm.updateViewLayout(panel, lpPanel);
    }

    private void openPanel() {
        panelOpen = true;
        updateVisibility();
        restartTimer();
    }

    private void closePanel() {
        panelOpen = false;
        main.removeCallbacks(dismiss);
        updateVisibility();
    }

    private void restartTimer() {
        main.removeCallbacks(dismiss);
        main.postDelayed(dismiss, CLOSE_MS);
    }

    private void press() {
        restartTimer();
        if (Controller.running()) {
            Controller.halt();
        } else if (CaptureService.active()) {
            Controller.launch(service);
        } else {
            Intent i = new Intent(service, ConsentActivity.class).putExtra("lancer", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            service.startActivity(i);
        }
    }

    /** Ni jeu à l'écran ni bot depuis 2 min : on rend le partage d'écran et on coupe le service
     *  d'accessibilité (tous deux se rallument sans question au prochain lancement). */
    private void stopUnusedSharing() {
        plannedCut = false;
        if (Controller.running() || gameVisible) return;
        if (CaptureService.active()) {
            service.startService(new Intent(service, CaptureService.class).setAction(CaptureService.CLOSE));
        }
        service.cutOut();
    }

    /** Essai depuis le PC : écran au minimum pendant `ms`. */
    void lightTrial(long ms) {
        main.post(() -> {
            lightTrialUntil = System.currentTimeMillis() + ms;
            updateVisibility();
            main.postDelayed(this::updateVisibility, ms + 50);
        });
    }

    void gameInForeground(boolean visible) {
        main.post(() -> {
            gameVisible = visible;
            updateVisibility();
        });
    }

    private void updateVisibility() {
        if (!gameVisible && !Controller.running()) gameVisible = service.gameInForeground();
        boolean show = gameVisible || Controller.running();
        try {
            if (show && !pillShown) {
                wm.addView(pill, lpPill);
                pillShown = true;
            } else if (!show && pillShown) {
                wm.removeView(pill);
                pillShown = false;
            }
            if (show) {
                main.removeCallbacks(stopSharing);
                plannedCut = false;
            } else if (!plannedCut) {
                main.postDelayed(stopSharing, UNUSED_SHARE_MS);
                plannedCut = true;
            }
            boolean panelWanted = show && panelOpen;
            panelVisible = panelWanted;
            if (panelWanted && !panelShown) {
                placePanel();
                wm.addView(panel, lpPanel);
                panelShown = true;
                updateLog();
            } else if (!panelWanted && panelShown) {
                wm.removeView(panel);
                panelShown = false;
            }
            int f = lpPill.flags;
            if (Controller.running()) f |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            else f &= ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            // écran au minimum tant que le bot joue ; normal à l'arrêt, panneau ouvert ou jeu caché
            boolean dark = (Controller.running() && gameVisible && !panelOpen) || System.currentTimeMillis() < lightTrialUntil;
            float light = dark ? BOT_LIGHT : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            if (f != lpPill.flags || light != lpPill.screenBrightness) {
                lpPill.flags = f;
                lpPill.screenBrightness = light;
                if (pillShown) wm.updateViewLayout(pill, lpPill);
            }
            Sound.cutOut(service, Controller.running() && gameVisible);
        } catch (RuntimeException ignored) {
        }
    }

    private void update() {
        boolean on = Controller.running();
        int n = on ? Controller.attack : Controller.doneOnes;
        String total = Controller.total > 0 ? String.valueOf(Controller.total) : on ? "∞" : String.valueOf(prefs.getInt("attaques", 14));
        count.setText(n + " / " + total);
        int color;
        switch (Controller.state) {
            case RUNNING: color = GREEN; break;
            case PAUSE: color = ORANGE; break;
            case STUCK: color = RED; break;
            default: color = GRAY;
        }
        ((GradientDrawable) point.getBackground()).setColor(color);
        big.setText(String.valueOf(n));
        int b = Controller.stalls;
        details.setText("/ " + total + " attacks · " + Controller.followers + " Next · " + b + " block" + (b > 1 ? "s" : ""));
        button.setText(on ? "Stop" : "Start");
        updateVisibility();
    }

    static int colorOf(String l) {
        if (l.matches(".*(Blocked|can't place|Error).*")) return RED;
        if (l.matches(".*(Done:|checked: everything is deployed|Main village:|Builder Base).*")) return GREEN;
        if (l.matches(".*(Attack #|→).*")) return MAUVE;
        return LOG_NAME;
    }

    private void updateLog() {
        if (!panelShown) return;
        List<String> lines = BotLog.lastOnes(5);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (String l : lines) {
            String t = l.replaceFirst("^\\d\\d:\\d\\d:\\d\\d\\s+", "").trim();
            if (sb.length() > 0) sb.append('\n');
            int begin = sb.length();
            sb.append(t);
            sb.setSpan(new ForegroundColorSpan(colorOf(t)), begin, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        botLog.setText(sb);
    }

    /** Pendant un geste du bot qui passe sur la pastille ou le panneau : ils laissent passer les
     *  touches. Renvoie de quoi les rendre à nouveau touchables. */
    Runnable letPass(float[] zone, long durationMs) {
        gestureEnd = System.currentTimeMillis() + durationMs;
        if (Looper.myLooper() == Looper.getMainLooper()) return null;
        boolean[] change = {false};
        CountDownLatch done = new CountDownLatch(1);
        main.post(() -> {
            try {
                change[0] = makePassable(true, zone);
            } finally {
                done.countDown();
            }
        });
        try {
            done.await(500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StopRequest();
        }
        if (!change[0]) return null;
        return () -> main.post(() -> makePassable(false, null));
    }

    private boolean tap(View v, float[] z) {
        int[] o = new int[2];
        v.getLocationOnScreen(o);
        int m = px(8);
        return !(z[2] < o[0] - m || z[0] > o[0] + v.getWidth() + m || z[3] < o[1] - m || z[1] > o[1] + v.getHeight() + m);
    }

    private boolean makePassable(boolean yes, float[] zone) {
        boolean change = false;
        int flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            if (pillShown && (!yes || tap(pill, zone))) {
                int f = yes ? lpPill.flags | flag : lpPill.flags & ~flag;
                if (f != lpPill.flags) {
                    lpPill.flags = f;
                    wm.updateViewLayout(pill, lpPill);
                    change = true;
                }
            }
            if (panelShown && (!yes || tap(panel, zone))) {
                int f = yes ? lpPanel.flags | flag : lpPanel.flags & ~flag;
                if (f != lpPanel.flags) {
                    lpPanel.flags = f;
                    wm.updateViewLayout(panel, lpPanel);
                    change = true;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return change;
    }

    void takeOut() {
        Controller.forget(controlListener);
        BotLog.forget(logListener);
        main.post(() -> {
            try {
                if (pillShown) wm.removeView(pill);
                if (panelShown) wm.removeView(panel);
            } catch (RuntimeException ignored) {
            }
            pillShown = panelShown = false;
        });
    }
}
