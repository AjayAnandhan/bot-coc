package fr.glime.botcoc;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/** The automation flows the user builds in the "Automations" page, kept in one JSON file
 *  (flows/flows.json in the app's files folder). Created from templates/flows_default.json the first
 *  time the app opens; every later start loads it again, so nothing has to be rebuilt.
 *  This class only reads and writes data: nothing here makes the bot run a flow yet.
 *  Pure Java + org.json on purpose, so it can be tested without a phone. */
final class FlowStore {
    static final int SCHEMA = 1;

    /** One kind of step: key stored in the file, short title, what it does, whether it needs an image. */
    static final class Action {
        final String key, title, hint;
        final boolean image;
        Action(String key, String title, String hint, boolean image) {
            this.key = key;
            this.title = title;
            this.hint = hint;
            this.image = image;
        }
    }

    static final Action[] ACTIONS = {
            new Action("tap_image", "Find an image and tap it", "Looks for a button on the screen and taps it.", true),
            new Action("wait_image", "Wait for an image", "Waits until a button or screen shows up.", true),
            new Action("if_image", "If an image is on screen", "Goes one way if the image is found, another way if not.", true),
            new Action("scroll_find", "Scroll until an image is found", "Scrolls a list until the image appears (e.g. the wall segments).", true),
            new Action("scroll_top", "Scroll a list back to the top", "Swipes the list down until it stops moving, so the next search starts from the first row.", false),
            new Action("check_amount", "Check if a resource is enough", "Brighter amount = enough, darker or red = not enough.", true),
            new Action("tap_point", "Tap a position", "Taps a fixed point, given as a percentage of the screen.", false),
            new Action("swipe", "Swipe", "Drags from one point to another.", false),
            new Action("wait", "Wait", "Pauses for a number of seconds.", false),
            new Action("back", "Press Back", "Presses the Android Back key.", false),
            new Action("run_flow", "Run another flow", "Runs a flow, then comes back here.", false),
            new Action("builtin", "Built-in routine", "A part of the original bot (troop deployment, battle watching...).", false),
            new Action("end", "Finish the flow", "Ends the flow here, as success or as failure.", false)};

    static final String[][] TRIGGERS = {
            {"manual", "Started by hand (Start on the Bot page)"},
            {"after_flow", "After another flow finishes"},
            {"storage_full", "When a storage is full"},
            {"unknown_screen", "When the screen is not recognised"},
            {"interval", "Every few minutes"}};

    static final String[][] REPEATS = {
            {"once", "Run once"},
            {"count", "Run a number of times"},
            {"until_fail", "Repeat until a step fails"},
            {"forever", "Repeat forever"},
            {"bot_attacks", "Follow the attack count of the Bot page"}};

    static final String[][] VILLAGES = {{"any", "Any village"}, {"home", "Home village"}, {"builder", "Builder Base"}};
    static final String[][] RESOURCES = {{"gold", "Gold"}, {"elixir", "Elixir"}, {"dark", "Dark Elixir"}};
    static final String[][] DIRECTIONS = {{"down", "Down"}, {"up", "Up"}, {"left", "Left"}, {"right", "Right"}};
    static final String[][] METHODS = {{"brightness", "Bright enough = affordable"}, {"red_text", "Not red = affordable"}};
    static final String[][] PICKS = {{"best", "The best match"}, {"top", "The top-most match"}, {"bottom", "The bottom-most match"},
            {"left", "The left-most match"}, {"right", "The right-most match"}};
    static final String[][] ROUTINES = {
            {"search_loot", "Search for a village with enough loot"},
            {"deploy_troops", "Deploy troops, heroes and siege machine"},
            {"cast_spells", "Cast spells"},
            {"watch_battle", "Watch the battle and end it"}};

    private final File file;
    private final JSONObject defaults;
    private JSONObject root;
    private boolean dirty;
    private static final Random AU_HASARD = new Random();

    private FlowStore(File file, JSONObject defaults) {
        this.file = file;
        this.defaults = defaults;
    }

    // ------------------------------------------------------------------ open / save

    /** Loads the flows file, or creates it with the default flows. A damaged file is kept aside as
     *  flows.json.bad-... and replaced, so the app never crashes on it. */
    static FlowStore open(File file, String defaultsJson) throws JSONException {
        FlowStore s = new FlowStore(file, new JSONObject(defaultsJson));
        s.load();
        return s;
    }

    private void load() {
        JSONObject r = null;
        if (file.exists()) {
            try {
                r = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            } catch (IOException | JSONException e) {
                File bad = new File(file.getParentFile(), file.getName() + ".bad-" + System.currentTimeMillis());
                try {
                    Files.move(file.toPath(), bad.toPath(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                }
            }
        }
        boolean cree = r == null;
        if (cree) {
            r = new JSONObject();
            try {
                r.put("schema", SCHEMA);
                r.put("flows", copy(defaults.getJSONArray("flows")));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }
        root = r;
        sanitize();
        boolean ajoute = seed();
        boolean migre = migrate();
        if (cree || dirty || ajoute || migre) save();
    }

    /** Ready-made flows that are not built-in (like the wall upgrade) are added once: a flow you delete
     *  stays deleted, and files from an earlier version get the new ones. */
    private boolean seed() {
        boolean change = false;
        try {
            JSONArray vus = root.optJSONArray("seeded");
            Set<String> deja = new HashSet<>();
            for (int i = 0; vus != null && i < vus.length(); i++) deja.add(vus.optString(i));
            JSONArray d = defaults.optJSONArray("flows");
            for (int i = 0; d != null && i < d.length(); i++) {
                JSONObject m = d.optJSONObject(i);
                if (m == null || deja.contains(m.optString("id"))) continue;
                if (flow(m.optString("id")) == null) flows().put(copy(m));
                deja.add(m.optString("id"));
                change = true;
            }
            if (change) {
                root.put("seeded", new JSONArray(deja));
                sanitize();
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return change;
    }

    /** A ready-made flow that was corrected (higher "rev" in the defaults) replaces the older copy saved on the phone;
     *  the Enabled switch is kept. Flows without a "rev" in the defaults are never touched. */
    private boolean migrate() {
        boolean change = false;
        try {
            JSONArray d = defaults.optJSONArray("flows"), fl = flows();
            for (int i = 0; d != null && i < d.length(); i++) {
                JSONObject m = d.optJSONObject(i);
                if (m == null || m.optInt("rev", 0) <= 0) continue;
                for (int k = 0; k < fl.length(); k++) {
                    JSONObject f = fl.optJSONObject(k);
                    if (f == null || !f.optString("id").equals(m.optString("id")) || f.optInt("rev", 0) >= m.optInt("rev")) continue;
                    JSONObject neuf = copy(m);
                    neuf.put("enabled", f.optBoolean("enabled", true));
                    fl.put(k, neuf);
                    change = true;
                }
            }
            if (change) sanitize();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return change;
    }

    /** Writes the file (temporary file, then rename: a crash never leaves half a file). */
    synchronized void save() {
        if (file == null) return;               // a snapshot lives in memory only
        try {
            File dossier = file.getParentFile();
            if (dossier != null) dossier.mkdirs();
            File tmp = new File(dossier, file.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(root.toString(1).getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException | JSONException e) {
            dirty = true;
        }
    }

    synchronized boolean enAttente() { return dirty; }

    synchronized void marquer() { dirty = true; }

    /** A copy kept in memory only: the bot runs on it, so editing a flow while the bot runs cannot break the run. */
    synchronized FlowStore snapshot() {
        FlowStore s = new FlowStore(null, defaults);
        s.root = copy(root);
        return s;
    }

    // ------------------------------------------------------------------ flows

    synchronized JSONArray flows() { return root.optJSONArray("flows"); }

    synchronized int count() { return flows().length(); }

    synchronized JSONObject flow(String id) {
        JSONArray a = flows();
        for (int i = 0; i < a.length(); i++) {
            JSONObject f = a.optJSONObject(i);
            if (f != null && f.optString("id").equals(id)) return f;
        }
        return null;
    }

    synchronized int indexOf(String id) {
        JSONArray a = flows();
        for (int i = 0; i < a.length(); i++) {
            JSONObject f = a.optJSONObject(i);
            if (f != null && f.optString("id").equals(id)) return i;
        }
        return -1;
    }

    /** Templates offered by "New flow": {key, title, hint, flow}. */
    JSONArray templates() { return defaults.optJSONArray("templates"); }

    /** Adds a flow built from a template; returns it (already saved). */
    synchronized JSONObject addFromTemplate(String key) {
        JSONArray t = templates();
        for (int i = 0; t != null && i < t.length(); i++) {
            JSONObject m = t.optJSONObject(i);
            if (m != null && m.optString("key").equals(key)) return ajouter(copy(m.optJSONObject("flow")), false);
        }
        return null;
    }

    /** A copy of an existing flow, placed just after it. */
    synchronized JSONObject duplicate(String id) {
        JSONObject f = flow(id);
        if (f == null) return null;
        JSONObject c = copy(f);
        try {
            c.put("name", f.optString("name") + " (copy)");
        } catch (JSONException ignored) {
        }
        JSONObject nouveau = ajouter(c, false);
        if (nouveau != null) deplacerA(nouveau.optString("id"), indexOf(id) + 1);
        return nouveau;
    }

    private JSONObject ajouter(JSONObject f, boolean builtin) {
        if (f == null) return null;
        try {
            f.put("id", nouvelId("f"));
            f.put("builtin", builtin);
            flows().put(f);
            sanitize();
            save();
            return f;
        } catch (JSONException e) {
            return null;
        }
    }

    /** Removes a custom flow (built-in flows cannot be removed, only restored) and every link to it. */
    synchronized boolean remove(String id) {
        JSONObject f = flow(id);
        if (f == null || f.optBoolean("builtin")) return false;
        JSONArray a = flows(), neuf = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != f) neuf.put(a.opt(i));
        try {
            root.put("flows", neuf);
        } catch (JSONException e) {
            return false;
        }
        sanitize();
        save();
        return true;
    }

    synchronized void move(String id, int delta) {
        int i = indexOf(id);
        if (i >= 0) deplacerA(id, i + delta);
    }

    private void deplacerA(String id, int vers) {
        List<Object> l = new ArrayList<>();
        JSONArray a = flows();
        for (int i = 0; i < a.length(); i++) l.add(a.opt(i));
        int de = indexOf(id);
        if (de < 0) return;
        vers = Math.max(0, Math.min(l.size() - 1, vers));
        if (vers == de) return;
        Object o = l.remove(de);
        l.add(vers, o);
        JSONArray neuf = new JSONArray();
        for (Object x : l) neuf.put(x);
        try {
            root.put("flows", neuf);
        } catch (JSONException ignored) {
            return;
        }
        save();
    }

    /** Puts a built-in flow back to its original steps and settings (keeps its place in the list). */
    synchronized boolean restoreBuiltin(String id) {
        JSONObject d = defaultFlow(id);
        int i = indexOf(id);
        if (d == null || i < 0) return false;
        try {
            flows().put(i, copy(d));
        } catch (JSONException e) {
            return false;
        }
        sanitize();
        save();
        return true;
    }

    /** Restores every built-in flow and brings back any that was lost; custom flows are untouched. */
    synchronized void restoreAllBuiltins() {
        JSONArray d = defaults.optJSONArray("flows");
        for (int i = 0; d != null && i < d.length(); i++) {
            JSONObject m = d.optJSONObject(i);
            if (m == null || !m.optBoolean("builtin")) continue;
            String id = m.optString("id");
            if (flow(id) != null) {
                restoreBuiltin(id);
            } else {
                try {
                    flows().put(i <= flows().length() ? Math.min(i, flows().length()) : flows().length(), copy(m));
                } catch (JSONException ignored) {
                }
            }
        }
        sanitize();
        save();
    }

    private JSONObject defaultFlow(String id) {
        JSONArray d = defaults.optJSONArray("flows");
        for (int i = 0; d != null && i < d.length(); i++) {
            JSONObject m = d.optJSONObject(i);
            if (m != null && m.optString("id").equals(id)) return m;
        }
        return null;
    }

    // ------------------------------------------------------------------ steps

    synchronized JSONArray steps(JSONObject flow) { return flow.optJSONArray("steps"); }

    synchronized JSONObject step(JSONObject flow, String stepId) {
        JSONArray a = steps(flow);
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null && s.optString("id").equals(stepId)) return s;
        }
        return null;
    }

    synchronized int stepIndex(JSONObject flow, String stepId) {
        JSONArray a = steps(flow);
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null && s.optString("id").equals(stepId)) return i;
        }
        return -1;
    }

    /** New step at the end (or after step {@code apres}), with this action and sensible defaults. */
    synchronized JSONObject addStep(JSONObject flow, String action, int position) {
        JSONArray a = steps(flow);
        JSONObject s = newStep(flow, action);
        int p = position < 0 || position > a.length() ? a.length() : position;
        insert(flow, p, s);
        sanitize();
        save();
        return s;
    }

    synchronized JSONObject duplicateStep(JSONObject flow, String stepId) {
        JSONObject s = step(flow, stepId);
        if (s == null) return null;
        JSONObject c = copy(s);
        try {
            c.put("id", freeStepId(flow));
            c.put("name", s.optString("name") + " (copy)");
        } catch (JSONException e) {
            return null;
        }
        insert(flow, stepIndex(flow, stepId) + 1, c);
        sanitize();
        save();
        return c;
    }

    /** Removes a step; any "go to this step" link to it becomes "next step". */
    synchronized void removeStep(JSONObject flow, String stepId) {
        JSONArray a = steps(flow), neuf = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null && !s.optString("id").equals(stepId)) neuf.put(s);
        }
        try {
            flow.put("steps", neuf);
        } catch (JSONException ignored) {
            return;
        }
        sanitize();
        save();
    }

    synchronized void moveStep(JSONObject flow, String stepId, int delta) {
        int de = stepIndex(flow, stepId);
        if (de < 0) return;
        List<Object> l = new ArrayList<>();
        JSONArray a = steps(flow);
        for (int i = 0; i < a.length(); i++) l.add(a.opt(i));
        int vers = Math.max(0, Math.min(l.size() - 1, de + delta));
        if (vers == de) return;
        Object o = l.remove(de);
        l.add(vers, o);
        JSONArray neuf = new JSONArray();
        for (Object x : l) neuf.put(x);
        try {
            flow.put("steps", neuf);
        } catch (JSONException ignored) {
            return;
        }
        save();
    }

    private void insert(JSONObject flow, int position, JSONObject s) {
        List<Object> l = new ArrayList<>();
        JSONArray a = steps(flow);
        for (int i = 0; i < a.length(); i++) l.add(a.opt(i));
        l.add(Math.max(0, Math.min(l.size(), position)), s);
        JSONArray neuf = new JSONArray();
        for (Object x : l) neuf.put(x);
        try {
            flow.put("steps", neuf);
        } catch (JSONException ignored) {
        }
    }

    private JSONObject newStep(JSONObject flow, String action) {
        JSONObject s = new JSONObject();
        try {
            s.put("id", freeStepId(flow));
            s.put("action", action);
            s.put("name", titleOf(action));
            fillStep(s);
        } catch (JSONException ignored) {
        }
        return s;
    }

    private String freeStepId(JSONObject flow) {
        Set<String> pris = new HashSet<>();
        JSONArray a = steps(flow);
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null) pris.add(s.optString("id"));
        }
        int n = 1;
        while (pris.contains("s" + n)) n++;
        return "s" + n;
    }

    // ------------------------------------------------------------------ labels, checks

    static Action action(String key) {
        for (Action a : ACTIONS) if (a.key.equals(key)) return a;
        return ACTIONS[0];
    }

    static String titleOf(String key) { return action(key).title; }

    static String label(String[][] table, String key) {
        for (String[] r : table) if (r[0].equals(key)) return r[1];
        return table[0][1];
    }

    /** One line saying when the flow runs. */
    synchronized String triggerSummary(JSONObject f) {
        JSONObject t = f.optJSONObject("trigger");
        if (t == null) return "Started by hand";
        switch (t.optString("type")) {
            case "after_flow": {
                JSONObject o = flow(t.optString("flow"));
                return o == null ? "After another flow (not chosen)" : "After \u201c" + o.optString("name") + "\u201d";
            }
            case "storage_full":
                return "When " + resourcesText(t.optJSONArray("resources")) + " storage is full (amount = capacity)";
            case "unknown_screen":
                return "When the screen is unknown for " + t.optInt("seconds", 20) + " s";
            case "interval":
                return "Every " + t.optInt("minutes", 30) + " min";
            default:
                return "Started by hand";
        }
    }

    static String resourcesText(JSONArray r) {
        List<String> l = new ArrayList<>();
        for (int i = 0; r != null && i < r.length(); i++) l.add(label(RESOURCES, r.optString(i)).toLowerCase(Locale.US));
        return l.isEmpty() ? "no resource" : String.join(" or ", l);
    }

    /** What still has to be filled in before this flow could run (shown as warnings). */
    synchronized List<String> problems(JSONObject f) {
        List<String> p = new ArrayList<>();
        JSONArray a = steps(f);
        if (a.length() == 0) p.add("The flow has no step.");
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null || !s.optBoolean("enabled", true)) continue;
            Action ac = action(s.optString("action"));
            JSONObject im = s.optJSONObject("image");
            boolean sans = im == null || im.optString("kind").equals("none") || im.optString("ref").isEmpty();
            String nom = "Step " + (i + 1);
            if (ac.image && sans) p.add(nom + " needs an image.");
            if (ac.key.equals("run_flow") && flow(s.optString("flow")) == null) p.add(nom + ": choose the flow to run.");
        }
        JSONObject t = f.optJSONObject("trigger");
        if (t != null && t.optString("type").equals("after_flow") && flow(t.optString("flow")) == null)
            p.add("Choose which flow this one follows.");
        if (t != null && t.optString("type").equals("storage_full")
                && (t.optJSONArray("resources") == null || t.optJSONArray("resources").length() == 0))
            p.add("Choose at least one resource for the trigger.");
        return p;
    }

    // ------------------------------------------------------------------ clean-up on load / after edits

    /** Makes the data safe whatever is in the file: missing fields get defaults, numbers are kept in
     *  range, ids are unique, and links to steps or flows that no longer exist are repaired. */
    synchronized void sanitize() {
        try {
            if (root.optJSONArray("flows") == null) root.put("flows", new JSONArray());
            root.put("schema", SCHEMA);
            JSONArray a = flows();
            JSONArray propre = new JSONArray();
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject f = a.optJSONObject(i);
                if (f == null) continue;
                String id = f.optString("id");
                if (id.isEmpty() || !ids.add(id)) {
                    id = nouvelId("f");
                    ids.add(id);
                    f.put("id", id);
                }
                fillFlow(f);
                fillKeys(f);
                propre.put(f);
            }
            root.put("flows", propre);
            // the built-in flows must exist: they are the ones the bot really runs
            JSONArray d = defaults.optJSONArray("flows");
            for (int i = 0; d != null && i < d.length(); i++) {
                JSONObject m = d.optJSONObject(i);
                if (m != null && m.optBoolean("builtin") && flow(m.optString("id")) == null) {
                    propre.put(copy(m));
                    ids.add(m.optString("id"));
                }
            }
            for (int i = 0; i < propre.length(); i++) fixLinks(propre.getJSONObject(i), ids);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void fillFlow(JSONObject f) throws JSONException {
        if (f.optString("name").trim().isEmpty()) f.put("name", "Untitled flow");
        f.put("note", f.optString("note", ""));
        if (!f.has("builtin")) f.put("builtin", false);
        if (!f.has("enabled")) f.put("enabled", true);
        f.put("village", pick(f.optString("village"), VILLAGES));
        JSONObject t = f.optJSONObject("trigger");
        if (t == null) {
            t = new JSONObject();
            f.put("trigger", t);
        }
        if (t.optString("type").equals("amount")) t.put("type", "storage_full");     // older files
        t.put("type", pick(t.optString("type"), TRIGGERS));
        t.put("flow", t.optString("flow", ""));
        JSONArray r = t.optJSONArray("resources");
        JSONArray rn = new JSONArray();
        Set<String> vus = new HashSet<>();
        for (int i = 0; r != null && i < r.length(); i++) {
            String k = r.optString(i);
            if ((k.equals("gold") || k.equals("elixir")) && vus.add(k)) rn.put(k);     // the bars the bot can read
        }
        if (r == null) {
            rn.put("gold");
            rn.put("elixir");
        }
        t.put("resources", rn);
        t.remove("amount");
        t.remove("percent");                                    // the bot now compares the amount with the capacity the game shows
        t.put("minutes", clamp(t.optInt("minutes", 30), 1, 1440));
        t.put("seconds", clamp(t.optInt("seconds", 20), 1, 3600));
        JSONObject rp = f.optJSONObject("repeat");
        if (rp == null) {
            rp = new JSONObject();
            f.put("repeat", rp);
        }
        rp.put("mode", pick(rp.optString("mode"), REPEATS));
        rp.put("count", clamp(rp.optInt("count", 1), 1, 9999));
        if (!f.has("pauseOthers")) f.put("pauseOthers", true);
        String fin = f.optString("onFinish", "resume");
        f.put("onFinish", fin.isEmpty() ? "resume" : fin);
        f.put("maxMinutes", clamp(f.optInt("maxMinutes", 0), 0, 1440));
        f.put("cooldown", clamp(f.optInt("cooldown", 0), 0, 1440));
        f.put("keepGold", Math.max(0, Math.min(1_000_000_000L, f.optLong("keepGold", 0))));
        f.put("rev", Math.max(0, f.optInt("rev", 0)));
        JSONArray st = f.optJSONArray("steps");
        if (st == null) {
            st = new JSONArray();
            f.put("steps", st);
        }
        JSONArray propres = new JSONArray();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < st.length(); i++) {
            JSONObject s = st.optJSONObject(i);
            if (s == null) continue;
            String id = s.optString("id");
            if (id.isEmpty() || !ids.add(id)) {
                int n = 1;
                while (ids.contains("s" + n)) n++;
                id = "s" + n;
                ids.add(id);
                s.put("id", id);
            }
            fillStep(s);
            propres.put(s);
        }
        f.put("steps", propres);
    }

    /** Built-in flows: each step that uses a button of the attack loop remembers its original name (key), so a
     *  button you replace is the one the loop looks for. Older files get the keys here. */
    private void fillKeys(JSONObject f) throws JSONException {
        if (!f.optBoolean("builtin")) return;
        JSONObject d = defaultFlow(f.optString("id"));
        if (d == null) return;
        JSONArray st = f.optJSONArray("steps"), ds = d.optJSONArray("steps");
        for (int i = 0; st != null && i < st.length(); i++) {
            JSONObject s = st.getJSONObject(i);
            if (!s.optString("key").isEmpty()) continue;
            for (int k = 0; ds != null && k < ds.length(); k++) {
                JSONObject x = ds.getJSONObject(k);
                if (x.optString("id").equals(s.optString("id")) && !x.optString("key").isEmpty()) s.put("key", x.optString("key"));
            }
        }
    }

    private void fillStep(JSONObject s) throws JSONException {
        String ac = s.optString("action");
        boolean connu = false;
        for (Action a : ACTIONS) connu |= a.key.equals(ac);
        if (!connu) s.put("action", "tap_image");
        if (s.optString("name").trim().isEmpty()) s.put("name", titleOf(s.optString("action")));
        if (!s.has("enabled")) s.put("enabled", true);
        JSONObject im = s.optJSONObject("image");
        if (im == null) im = new JSONObject();
        String kind = im.optString("kind", "none");
        if (!kind.equals("builtin") && !kind.equals("file")) kind = "none";
        if (im.optString("ref").isEmpty()) kind = "none";
        im.put("kind", kind);
        im.put("ref", kind.equals("none") ? "" : im.optString("ref"));
        if (kind.equals("builtin") && im.optInt("srcH", 0) > 0) im.put("srcH", clamp(im.optInt("srcH", 0), 100, 8000));
        else im.remove("srcH");
        s.put("image", im);
        s.put("match", Math.max(0.5, Math.min(1.0, s.optDouble("match", 0.80))));
        s.put("timeout", clamp(s.optInt("timeout", 10), 0, 600));
        s.put("retries", clamp(s.optInt("retries", 2), 0, 20));
        s.put("waitAfter", clamp(s.optInt("waitAfter", 500), 0, 60000));
        s.put("ok", s.optString("ok", "next").isEmpty() ? "next" : s.optString("ok", "next"));
        s.put("fail", s.optString("fail", "stop").isEmpty() ? "stop" : s.optString("fail", "stop"));
        s.put("direction", pick(s.optString("direction"), DIRECTIONS));
        s.put("maxScrolls", clamp(s.optInt("maxScrolls", 12), 1, 100));
        s.put("tapFound", s.optBoolean("tapFound", false));
        s.put("resource", pick(s.optString("resource"), RESOURCES));
        s.put("method", pick(s.optString("method"), METHODS));
        s.put("brightness", clamp(s.optInt("brightness", 55), 0, 100));
        s.put("x", clamp(s.optInt("x", 50), 0, 100));
        s.put("y", clamp(s.optInt("y", 50), 0, 100));
        s.put("x2", clamp(s.optInt("x2", 50), 0, 100));
        s.put("y2", clamp(s.optInt("y2", 30), 0, 100));
        s.put("swipeMs", clamp(s.optInt("swipeMs", 400), 50, 5000));
        s.put("seconds", Math.max(0, Math.min(3600, s.optDouble("seconds", 1))));
        s.put("flow", s.optString("flow", ""));
        s.put("routine", pick(s.optString("routine"), ROUTINES));
        String res = s.optString("result");
        s.put("result", res.equals("fail") || res.equals("done") ? res : "success");
        JSONArray z = s.optJSONArray("zone");
        int[] zz = {0, 0, 100, 100};
        for (int i = 0; z != null && i < 4 && i < z.length(); i++) zz[i] = clamp((int) Math.round(z.optDouble(i, zz[i])), 0, 100);
        if (zz[2] - zz[0] < 2 || zz[3] - zz[1] < 2) zz = new int[]{0, 0, 100, 100};
        s.put("zone", new JSONArray().put(zz[0]).put(zz[1]).put(zz[2]).put(zz[3]));
        s.put("offX", Math.max(-20, Math.min(20, s.optDouble("offX", 0))));
        s.put("offY", Math.max(-20, Math.min(20, s.optDouble("offY", 0))));
        s.put("areaX", clamp(s.optInt("areaX", 50), 0, 100));
        s.put("areaY", clamp(s.optInt("areaY", 50), 0, 100));
        s.put("scrollPct", clamp(s.optInt("scrollPct", 30), 5, 90));
        s.put("pick", pick(s.optString("pick"), PICKS));
        s.put("affordableOnly", s.optBoolean("affordableOnly", false));
        s.put("skipTried", s.optBoolean("skipTried", false));
        s.put("requireRow", s.optBoolean("requireRow", false));
        s.remove("afterLast");                                  // replaced by skipTried (a screen position is lost when the list scrolls)
        s.put("key", s.optString("key", ""));
        s.put("textSpan", Math.max(1, Math.min(12, s.optDouble("textSpan", 5.2))));
    }

    /** "step:xx" and "flow:xx" links must point to something that exists. */
    private void fixLinks(JSONObject f, Set<String> flowIds) throws JSONException {
        Set<String> steps = new HashSet<>();
        JSONArray a = f.getJSONArray("steps");
        for (int i = 0; i < a.length(); i++) steps.add(a.getJSONObject(i).optString("id"));
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.getJSONObject(i);
            s.put("ok", validLink(s.optString("ok"), steps, flowIds, f.optString("id"), "next"));
            s.put("fail", validLink(s.optString("fail"), steps, flowIds, f.optString("id"), "stop"));
            if (!s.optString("flow").isEmpty() && (!flowIds.contains(s.optString("flow")) || s.optString("flow").equals(f.optString("id"))))
                s.put("flow", "");
        }
        JSONObject t = f.getJSONObject("trigger");
        if (!t.optString("flow").isEmpty() && (!flowIds.contains(t.optString("flow")) || t.optString("flow").equals(f.optString("id"))))
            t.put("flow", "");
        String fin = f.optString("onFinish");
        if (!fin.equals("resume") && !fin.equals("stop")) {
            String cible = fin.startsWith("flow:") ? fin.substring(5) : "";
            f.put("onFinish", flowIds.contains(cible) && !cible.equals(f.optString("id")) ? fin : "resume");
        }
    }

    private static String validLink(String l, Set<String> steps, Set<String> flows, String self, String defaut) {
        if (l.equals("next") || l.equals("stop")) return l;
        if (l.startsWith("step:") && steps.contains(l.substring(5))) return l;
        if (l.startsWith("flow:") && flows.contains(l.substring(5)) && !l.substring(5).equals(self)) return l;
        return defaut;
    }

    // ------------------------------------------------------------------ small helpers

    private static boolean isKey(String[][] table, String k) {
        for (String[] r : table) if (r[0].equals(k)) return true;
        return false;
    }

    private static String pick(String k, String[][] table) { return isKey(table, k) ? k : table[0][0]; }

    static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    private String nouvelId(String prefixe) {
        String id;
        do {
            id = prefixe + Long.toString(System.currentTimeMillis(), 36) + Integer.toString(AU_HASARD.nextInt(1296), 36);
        } while (flow(id) != null);
        return id;
    }

    static JSONObject copy(JSONObject o) {
        try {
            return new JSONObject(o.toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static JSONArray copy(JSONArray a) {
        try {
            return new JSONArray(a.toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
