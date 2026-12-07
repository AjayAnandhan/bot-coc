package fr.glime.botcoc;

import android.content.Context;

/** Glue between the bot (Controle / Combat) and the flow runner: one runner per bot run, working on a
 *  snapshot of the flows taken when the bot starts. */
final class FlowRuntime {
    private FlowRuntime() {}

    private static Context app;
    private static volatile FlowRunner runner;

    static void init(Context c) {
        app = c.getApplicationContext();
        FlowLog.start();
    }

    /** Called when the bot thread starts. */
    static void begin(Tel tel, boolean night) {
        if (app == null) return;
        try {
            FlowStore snap = FlowsActivity.magasin(app).snapshot();
            runner = new FlowRunner(new FlowEnv(tel, FlowsActivity.imagesDossier(app)), snap, night);
        } catch (RuntimeException e) {
            Journal.log("[flow] flows not loaded: " + e.getMessage());
            runner = null;
        }
    }

    static void end() { runner = null; }

    /** Between two attacks: a storage is full? every N minutes? */
    static void afterAttack() {
        FlowRunner r = runner;
        if (r == null) return;
        try {
            r.afterAttack();
        } catch (Arret a) {
            throw a;
        } catch (RuntimeException e) {
            Journal.log("[flow] error: " + e);
        }
    }

    /** The screen is not recognised: true when a flow made for that ran. */
    static boolean unknownScreen() {
        FlowRunner r = runner;
        if (r == null) return false;
        try {
            return r.unknownScreen();
        } catch (Arret a) {
            throw a;
        } catch (RuntimeException e) {
            Journal.log("[flow] error: " + e);
            return false;
        }
    }

    /** A flow started by hand: runs it alone. */
    static String runAlone(String id) {
        FlowRunner r = runner;
        return r == null ? "fail" : r.runAlone(id);
    }
}
