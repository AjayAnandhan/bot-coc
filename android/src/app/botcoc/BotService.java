package app.botcoc;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Path;
import android.media.AudioManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Service d'accessibilité : les doigts du bot (touches, glissements, pincements), la pastille
 *  par-dessus le jeu, et l'arrêt par un appui long sur volume bas. */
public final class BotService extends AccessibilityService {
    static volatile BotService instance;

    private static final int MAX_LINES = 20;
    private static final long LONG_PRESS_MS = 800;

    private Handler main;
    private HandlerThread gestureThread;
    private Handler gestures;
    private Overlay overlay;
    private volatile String foreground = "";
    private volatile long verified = 0;
    private volatile Boolean announcement = null;
    private final Runnable reread = () -> {
        verified = 0;
        foreground();
    };
    /** Écran rallumé, téléphone déverrouillé : le jeu revient souvent sans aucun événement. */
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            main.removeCallbacks(reread);
            main.postDelayed(reread, 400);
            main.postDelayed(reread, 1500);
        }
    };
    private boolean heldVolume = false, longVolume = false;
    private final Runnable volumeStop = () -> {
        longVolume = true;
        if (Controller.running()) {
            BotLog.log("Volume-down held: stopping.");
            Controller.halt();
            vibrate();
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        Config.opencv();
        main = new Handler(Looper.getMainLooper());
        gestureThread = new HandlerThread("gestures");
        gestureThread.start();
        gestures = new Handler(gestureThread.getLooper());
        overlay = new Overlay(this);
        instance = this;
        Config.root = getExternalFilesDir(null);
        TemplateFiles.install(this);
        Sound.resume(this);
        IntentFilter f = new IntentFilter(Intent.ACTION_USER_PRESENT);
        f.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screen, f, Context.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
        String p = e.getPackageName().toString();
        if (p.equals(getPackageName())) return;
        foreground = p;
        verified = System.currentTimeMillis();
        main.removeCallbacks(reread);
        if (p.equals(Config.GAME)) announce(true);
        // bandeau de notification, volet, verrouillage… : la fenêtre active n'a pas forcément
        // changé, on la relit un peu après au lieu de croire le jeu caché
        else main.postDelayed(reread, 400);
    }

    /** Prévient la pastille quand le jeu apparaît ou disparaît. */
    private void announce(boolean game) {
        Overlay o = overlay;
        if (o == null || Boolean.valueOf(game).equals(announcement)) return;
        announcement = game;
        o.gameInForeground(game);
    }

    @Override
    public void onInterrupt() {}

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        Controller.halt();
        Sound.cutOut(this, false);
        try {
            unregisterReceiver(screen);
        } catch (RuntimeException ignored) {
        }
        main.removeCallbacks(reread);
        if (overlay != null) overlay.takeOut();
        overlay = null;
        if (gestureThread != null) gestureThread.quitSafely();
        return super.onUnbind(intent);
    }

    /** Appli au premier plan. Les changements d'appli arrivent par les événements ; la fenêtre
     *  active (question posée au jeu lui-même) n'est revérifiée que toutes les 3 s quand c'est le
     *  jeu, toutes les 0,4 s sinon (le jeu peut revenir sans événement, après le volet des
     *  notifications par exemple). */
    String foreground() {
        long t = System.currentTimeMillis();
        if (t - verified > (Config.GAME.equals(foreground) ? 3000 : 400)) {
            verified = t;
            AccessibilityNodeInfo root = null;
            try {
                root = getRootInActiveWindow();
                if (root != null && root.getPackageName() != null) {
                    String p = root.getPackageName().toString();
                    if (!p.equals(getPackageName())) foreground = p;
                }
            } catch (RuntimeException ignored) {
            }
            announce(Config.GAME.equals(foreground));
        }
        return foreground;
    }

    boolean gameInForeground() { return Config.GAME.equals(foreground()); }

    // ── volume bas : appui long = arrêt du bot ──

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        if (!Controller.running() && !heldVolume) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0 && !heldVolume) {
                heldVolume = true;
                longVolume = false;
                main.postDelayed(volumeStop, LONG_PRESS_MS);
            }
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_UP) {
            main.removeCallbacks(volumeStop);
            if (heldVolume && !longVolume) {
                AudioManager am = getSystemService(AudioManager.class);
                am.adjustSuggestedStreamVolume(AudioManager.ADJUST_LOWER, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
            }
            heldVolume = false;
            return true;
        }
        return true;
    }

    private void vibrate() {
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null) v.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    // ── gestes ──

    private static float bound(double v, int max) { return (float) Math.max(0, Math.min(max - 1, v)); }

    /** Envoie un geste et attend sa fin ; false s'il a été annulé. */
    private boolean dispatch(GestureDescription g, long duration, float[] zone) {
        CountDownLatch finished = new CountDownLatch(1);
        boolean[] ok = {false};
        Runnable putBack = overlay != null ? overlay.letPass(zone, duration) : null;
        try {
            boolean gone = dispatchGesture(g, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription d) {
                    ok[0] = true;
                    finished.countDown();
                }

                @Override
                public void onCancelled(GestureDescription d) { finished.countDown(); }
            }, gestures);
            if (!gone) return false;
            if (!finished.await(duration + 3000, TimeUnit.MILLISECONDS)) return false;
            return ok[0];
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StopRequest();
        } finally {
            if (putBack != null) putBack.run();
        }
    }

    private static float[] box(List<float[]> pts) {
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (float[] p : pts) {
            b[0] = Math.min(b[0], p[0]);
            b[1] = Math.min(b[1], p[1]);
            b[2] = Math.max(b[2], p[0]);
            b[3] = Math.max(b[3], p[1]);
        }
        return b;
    }

    /** Touches les unes après les autres, par gestes de 20 traits au plus. */
    void touch(int[][] points, int w, int h) { touch(points, w, h, Config.GAP_MS); }

    void touch(int[][] points, int w, int h, long gap) {
        for (int k = 0; k < points.length; k += MAX_LINES) {
            Controller.verify();
            GestureDescription.Builder b = new GestureDescription.Builder();
            List<float[]> pts = new ArrayList<>();
            int n = Math.min(MAX_LINES, points.length - k);
            for (int i = 0; i < n; i++) {
                float x = bound(points[k + i][0], w), y = bound(points[k + i][1], h);
                Path p = new Path();
                p.moveTo(x, y);
                b.addStroke(new GestureDescription.StrokeDescription(p, i * (Config.PRESS_MS + gap), Config.PRESS_MS));
                pts.add(new float[]{x, y});
            }
            long duration = n * (Config.PRESS_MS + gap);
            dispatch(b.build(), duration, box(pts));
            if (n > 0) waitFor(gap);
        }
    }

    void slide(double x1, double y1, double x2, double y2, long ms, long holdMs, int w, int h) {
        Controller.verify();
        Path p = new Path();
        p.moveTo(bound(x1, w), bound(y1, h));
        p.lineTo(bound(x2, w), bound(y2, h));
        GestureDescription.StrokeDescription lineItem = new GestureDescription.StrokeDescription(p, 0, Math.max(1, ms), holdMs > 0);
        List<float[]> pts = new ArrayList<>();
        pts.add(new float[]{bound(x1, w), bound(y1, h)});
        pts.add(new float[]{bound(x2, w), bound(y2, h)});
        dispatch(new GestureDescription.Builder().addStroke(lineItem).build(), ms, box(pts));
        if (holdMs > 0) {
            Path q = new Path();
            q.moveTo(bound(x2, w), bound(y2, h));
            dispatch(new GestureDescription.Builder().addStroke(lineItem.continueStroke(q, 0, holdMs, false)).build(), holdMs, box(pts));
        }
    }

    /** Pincement : un doigt fixe au centre, l'autre qui s'en rapproche (dézoom) ou s'en éloigne. */
    boolean pinch(boolean zoomOut, int w, int h) {
        Controller.verify();
        float fx = bound(0.50 * w, w), fy = bound(0.45 * h, h);
        float farX = bound(0.88 * w, w), pressX = bound(0.56 * w, w);
        float dx = zoomOut ? farX : pressX, ax = zoomOut ? pressX : farX;
        Path fixed = new Path();
        fixed.moveTo(fx, fy);
        Path mobile = new Path();
        mobile.moveTo(dx, fy);
        mobile.lineTo(ax, fy);
        long d = Config.PINCH_MS;
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(fixed, 0, d + 50))
                .addStroke(new GestureDescription.StrokeDescription(mobile, 0, d))
                .build();
        List<float[]> pts = new ArrayList<>();
        pts.add(new float[]{fx, fy});
        pts.add(new float[]{dx, fy});
        pts.add(new float[]{ax, fy});
        return dispatch(g, d + 50, box(pts));
    }

    private static void waitFor(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StopRequest();
        }
    }

    /** Ramène Clash of Clans au premier plan. */
    boolean openGame() {
        Intent i = getPackageManager().getLaunchIntentForPackage(Config.GAME);
        if (i == null) return false;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        return true;
    }

    void home() { performGlobalAction(GLOBAL_ACTION_HOME); }

    void back() { performGlobalAction(GLOBAL_ACTION_BACK); }

    String gameVersion() {
        try {
            return getPackageManager().getPackageInfo(Config.GAME, 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** Plus de jeu ni de bot depuis 2 min : le service se coupe lui-même (rien ne reste allumé ;
     *  il sera rallumé au prochain lancement). */
    void cutOut() {
        BotLog.log("Accessibility service turned off (2 min without the game or the bot).");
        disableSelf();
    }

    void lightTrial(long ms) { if (overlay != null) overlay.lightTrial(ms); }

    void onMain(Runnable r) { main.post(r); }
}
