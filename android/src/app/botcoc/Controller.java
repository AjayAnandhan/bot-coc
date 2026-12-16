package app.botcoc;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/** Lance et arrête le bot dans son propre fil ; tient les compteurs affichés par la pastille. */
final class Controller {
    private Controller() {}

    enum State { STOPPED, RUNNING, PAUSE, STUCK }

    interface Listener { void change(); }

    static volatile boolean stopFlag = false;
    static volatile State state = State.STOPPED;
    static volatile int attack = 0, total = 0, doneOnes = 0, followers = 0, stalls = 0;
    static volatile boolean stopRequested = false;
    static volatile String lastEnd = null;
    private static Thread thread;
    private static final List<Listener> listeners = new ArrayList<>();

    static synchronized void listenTo(Listener e) { listeners.add(e); }

    static synchronized void forget(Listener e) { listeners.remove(e); }

    static void notifyUser() {
        List<Listener> copyOf;
        synchronized (Controller.class) { copyOf = new ArrayList<>(listeners); }
        for (Listener e : copyOf) e.change();
    }

    static void verify() {
        if (stopFlag || Thread.currentThread().isInterrupted()) throw new StopRequest();
    }

    static synchronized boolean running() { return thread != null && thread.isAlive(); }

    static void state(State e) {
        if (state != e) {
            state = e;
            notifyUser();
        }
    }

    static void attack(int n) {
        attack = n;
        if (state != State.PAUSE) state = State.RUNNING;
        notifyUser();
    }

    static void doneOne(int n) { doneOnes = n; notifyUser(); }

    static void following() { followers++; notifyUser(); }

    static void stuck() {
        stalls++;
        state = State.STUCK;
        notifyUser();
    }

    /** Lit les réglages de l'appli dans Config. */
    static void applyChanges(Context c) {
        SharedPreferences p = AppSettings.prefs(c);
        Config.village = p.getString("village", "auto");
        Config.attacks = p.getInt("attacks", 14);
        Config.duration = p.getInt("duration", 29);
        Config.surrenderIfFrozen = p.getInt("frozen", 6);
        boolean perResource = p.getBoolean("perResource", false);
        Config.minGold = Config.minElixir = Config.minDark = -1;
        if (perResource) {
            Config.minTotalLoot = 0;
            if (p.getBoolean("useGold", true)) Config.minGold = Math.round(p.getFloat("lootGold", 1.0f) * 1_000_000);
            if (p.getBoolean("useElixir", false)) Config.minElixir = Math.round(p.getFloat("lootElixir", 1.0f) * 1_000_000);
            if (p.getBoolean("useDark", true)) Config.minDark = p.getInt("lootDark", 8000);
        } else {
            Config.minTotalLoot = Math.round(p.getFloat("loot", 2.2f) * 1_000_000);
        }
        Config.debug = p.getBoolean("debug", false);
    }

    /** Démarre le bot (le partage d'écran et le service d'accessibilité doivent être prêts). */
    static synchronized boolean launch(Context c) { return launch(c, null); }

    /** `essai` : réglages à changer pour ce lancement seulement (commande adb). */
    static synchronized boolean launch(Context c, android.os.Bundle trial) {
        if (running()) return false;
        applyChanges(c);
        if (trial != null) {
            if (trial.containsKey("attacks")) Config.attacks = trial.getInt("attacks");
            if (trial.containsKey("duration")) Config.duration = trial.getInt("duration");
            if (trial.containsKey("frozen")) Config.surrenderIfFrozen = trial.getInt("frozen");
            if (trial.containsKey("debug")) Config.debug = trial.getBoolean("debug");
            if (trial.containsKey("village")) Config.village = trial.getString("village");
        }
        stopFlag = false;
        stopRequested = false;
        lastEnd = null;
        attack = doneOnes = followers = stalls = 0;
        total = Config.attacks;
        state = State.RUNNING;
        BotLog.open(new File(Config.debugFolder(), "log.txt"));
        thread = new Thread(Controller::turnAround, "bot");
        thread.start();
        notifyUser();
        return true;
    }

    static synchronized void halt() {
        if (thread == null || !thread.isAlive()) return;
        stopFlag = true;
        stopRequested = true;
        thread.interrupt();
    }

    private static void turnAround() {
        String end = null;
        try {
            AndroidPhone phone = new AndroidPhone();
            phone.prepare();
            boolean builder = Config.village.equals("builder");
            if (Config.village.equals("auto")) {
                Boolean n = Battle.detectVillage(phone, 30);
                if (n == null) {
                    end = "Village not recognised: open the main village, then start again.";
                    BotLog.log(end);
                    return;
                }
                BotLog.log("Village detected: " + (n ? "Builder Base" : "main village"));
                builder = n;
            }
            double duration = builder ? 0 : Config.duration;     // base des ouvriers : combat jusqu'au bout
            Battle.loop(phone, Config.attacks, Config.debug, builder, duration);
            end = "Done: " + doneOnes + " attack(s) finished.";
        } catch (StopRequest a) {
            BotLog.log("Stop requested.");
        } catch (Battle.BattleEnded f) {
            end = f.getMessage();
            BotLog.log(end);
        } catch (Stuck b) {
            end = "Blocked: " + b.getMessage();
            BotLog.log(end);
        } catch (Throwable t) {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            end = "Error: " + t;
            BotLog.log(end);
            for (String l : sw.toString().split("\n")) {
                if (l.contains("app.botcoc")) BotLog.log("    " + l.trim());
            }
        } finally {
            lastEnd = stopRequested ? null : end;
            synchronized (Controller.class) { thread = null; }
            state = State.STOPPED;
            notifyUser();
        }
    }
}
