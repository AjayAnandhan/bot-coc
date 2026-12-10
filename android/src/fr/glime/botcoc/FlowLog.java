package fr.glime.botcoc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** The last 100 lines the flow engine wrote (every "[flow]" line of the journal), for the Automations page. */
final class FlowLog {
    private FlowLog() {}

    static final int MAX = 100;
    private static final ArrayDeque<String> ring = new ArrayDeque<>();
    private static final List<Runnable> listeners = new ArrayList<>();
    private static boolean started;

    /** Starts collecting (once): the engine writes through Journal, we keep what is tagged "[flow]". */
    static synchronized void start() {
        if (started) return;
        started = true;
        Journal.ecouter(FlowLog::journal);
    }

    private static void journal(String line) {
        int i = line.indexOf("[flow] ");
        if (i < 0) return;
        add(line.substring(0, i) + line.substring(i + 7));
    }

    static void add(String line) {
        List<Runnable> copy;
        synchronized (FlowLog.class) {
            ring.addLast(line);
            while (ring.size() > MAX) ring.removeFirst();
            copy = new ArrayList<>(listeners);
        }
        for (Runnable r : copy) r.run();
    }

    static synchronized List<String> lines() { return new ArrayList<>(ring); }

    static synchronized void clear() { ring.clear(); }

    static synchronized void listen(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }

    static synchronized void forget(Runnable r) { listeners.remove(r); }
}
