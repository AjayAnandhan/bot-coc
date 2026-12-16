package app.botcoc;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Journal du bot : écran (pastille, appli), fichier journal.txt et sortie standard. */
final class BotLog {
    private BotLog() {}

    interface Listener { void line(String line); }

    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static final List<Listener> listeners = new ArrayList<>();
    private static Writer dataFile;
    static boolean console = false;

    static synchronized void open(File f) {
        dismiss();
        try {
            f.getParentFile().mkdirs();
            dataFile = new java.io.OutputStreamWriter(new java.io.FileOutputStream(f, false), StandardCharsets.UTF_8);
        } catch (IOException e) {
            dataFile = null;
        }
        lines.clear();
    }

    static synchronized void dismiss() {
        if (dataFile != null) {
            try { dataFile.close(); } catch (IOException ignored) {}
            dataFile = null;
        }
    }

    static String hour() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    static void log(String message) {
        String l = hour() + " " + message;
        List<Listener> copyOf;
        synchronized (BotLog.class) {
            lines.addLast(l);
            while (lines.size() > 300) lines.removeFirst();
            if (dataFile != null) {
                try { dataFile.write(l + "\n"); dataFile.flush(); } catch (IOException ignored) {}
            }
            copyOf = new ArrayList<>(listeners);
        }
        if (console) System.out.println(l);
        for (Listener e : copyOf) e.line(l);
    }

    static synchronized List<String> lastOnes(int n) {
        List<String> all = new ArrayList<>(lines);
        return all.subList(Math.max(0, all.size() - n), all.size());
    }

    static synchronized void listenTo(Listener e) { listeners.add(e); }

    static synchronized void forget(Listener e) { listeners.remove(e); }
}
