package fr.glime.botcoc;

import android.content.Context;

/** Glue between the bot (Controle / Combat) and the flow runner: one runner per bot run, working on a
 *  snapshot of the flows taken when the bot starts. */
final class FlowRuntime {
    private FlowRuntime() {}

    private static Context app;
    private static volatile FlowRunner runner;
    private static volatile boolean forceAttack;      // a built-in attack flow started by hand ignores its Enabled switch

    static void init(Context c) {
        app = c.getApplicationContext();
        FlowLog.start();
    }

    /** Called when the bot thread starts. */
    static void begin(Tel tel, boolean night) {
        if (app == null) return;
        try {
            FlowStore snap = FlowsActivity.magasin(app).snapshot();
            java.util.Set<String> changed = new java.util.HashSet<>();
            for (String m : FlowSync.apply(snap.flows(), FlowsActivity.imagesDossier(app), Config.templates(), changed)) Journal.log("[flow] " + m);
            for (String k : changed) Gabarits.oublier(k);            // the attack loop reloads those buttons
            runner = new FlowRunner(new FlowEnv(tel, FlowsActivity.imagesDossier(app)), snap, night);
            runner.setForceAttack(forceAttack);
            forceAttack = false;
        } catch (RuntimeException e) {
            Journal.log("[flow] flows not loaded: " + e.getMessage());
            runner = null;
        }
    }

    static void end() { runner = null; }

    static void forceAttack() { forceAttack = true; }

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

    /** How many attacks make one run of the attack flow (its Repeat setting; 0 = no limit). */
    static int batchSize(boolean night, int botPageCount) {
        FlowRunner r = runner;
        return r == null ? botPageCount : r.batchSize(night, botPageCount);
    }

    /** A batch of attacks is done: runs what follows. True = attack again, false = stop the bot. */
    static boolean afterBatch(boolean night) {
        FlowRunner r = runner;
        if (r == null) return false;
        try {
            return r.afterBatch(night);
        } catch (Arret a) {
            throw a;
        } catch (RuntimeException e) {
            Journal.log("[flow] error: " + e);
            return false;
        }
    }

    /** A flow asked to stop the bot when it finished. */
    static boolean stopRequested() {
        FlowRunner r = runner;
        return r != null && r.stopRequested();
    }

    /** False when the Enabled switch of the attack flow of this village is off. */
    static boolean attackOn(boolean night) {
        FlowRunner r = runner;
        return r == null || r.attackOn(night);
    }

    /** The attack flow is off: waits and lets the triggers run. */
    static void idle() {
        FlowRunner r = runner;
        if (r == null) return;
        try {
            r.idle();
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
