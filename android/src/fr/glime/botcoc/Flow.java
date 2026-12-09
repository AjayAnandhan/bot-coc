package fr.glime.botcoc;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** One automation: when it starts, and an ordered list of steps. Stored in flows.json. */
final class Flow {
    static final List<String> TRIGGERS = Arrays.asList("loop", "attacks", "minutes", "image", "unknown", "manual");
    static final List<String> VILLAGES = Arrays.asList("any", "principal", "ouvriers");
    static final List<String> ACTIONS = Arrays.asList("tap", "scroll", "read", "compare", "check", "wait", "swipe", "back", "goto", "run", "routine", "stop");
    /** What a step does when it cannot do its job; any other value is the id of a step to go to. */
    static final List<String> FAILS = Arrays.asList("skip", "end", "stop");
    static final List<String> DIRS = Arrays.asList("down", "up", "left", "right");
    static final List<String> MODES = Arrays.asList("image", "text");
    static final List<String> ROUTINES = Arrays.asList("attack_home", "attack_night");
    static final List<String> SIDES = Arrays.asList("right", "left", "inside", "above", "below");

    String id = newId();
    String name = "New flow";
    String village = "any";
    String trigger = "manual";
    boolean enabled = true;
    boolean builtin = false;
    int every = 3;        // trigger "attacks": every N attacks
    int mins = 30;        // trigger "minutes": every N minutes; trigger "image": cool-down in minutes
    int repeat = 0;       // trigger "loop": number of attacks, 0 = use the Attacks setting of the main page
    Target watch = new Target();   // trigger "image": the pictures that start the flow
    final List<Step> steps = new ArrayList<>();

    static String newId() { return UUID.randomUUID().toString().substring(0, 8); }

    static int borne(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    static double borne(double v, double min, double max) {
        if (Double.isNaN(v)) return min;
        return Math.max(min, Math.min(max, v));
    }

    static String choix(String v, List<String> permis, String defaut) { return permis.contains(v) ? v : defaut; }

    /** What to look for on screen: a name and one or several pictures (any of them is a match). */
    static final class Target {
        String label = "";
        /** Name of a button used by the built-in routines ("" for none): the pictures listed here replace theirs. */
        String slot = "";
        final List<String> images = new ArrayList<>();
        // "check" steps only: the number is read next to the button picture (cost) and next to the
        // resource icon of the top bar (what you have).
        String side = "right";                          // where the cost number is: right / left of the picture, or inside it
        final List<String> barImages = new ArrayList<>(); // the resource icon in the top bar (coin, drop)
        String barSide = "left";                        // where the amount you have is, relative to that icon

        /** A pay option that can be read: it has a button picture and a resource-bar picture. */
        boolean pret() { return !images.isEmpty() && !barImages.isEmpty(); }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("label", label);
            o.put("slot", slot);
            JSONArray a = new JSONArray();
            for (String s : images) a.put(s);
            o.put("images", a);
            o.put("side", side);
            JSONArray b = new JSONArray();
            for (String s : barImages) b.put(s);
            o.put("barImages", b);
            o.put("barSide", barSide);
            return o;
        }

        static Target fromJson(JSONObject o) {
            Target t = new Target();
            if (o == null) return t;
            t.label = o.optString("label", "");
            t.slot = o.optString("slot", "");
            JSONArray a = o.optJSONArray("images");
            if (a != null) {
                for (int i = 0; i < a.length(); i++) {
                    String s = a.optString(i, "");
                    if (!s.isEmpty() && !t.images.contains(s)) t.images.add(s);
                }
            }
            t.side = choix(o.optString("side", "right"), SIDES, "right");
            JSONArray b = o.optJSONArray("barImages");
            if (b != null) {
                for (int i = 0; i < b.length(); i++) {
                    String s = b.optString(i, "");
                    if (!s.isEmpty() && !t.barImages.contains(s)) t.barImages.add(s);
                }
            }
            t.barSide = choix(o.optString("barSide", "left"), SIDES, "left");
            return t;
        }
    }

    /** One thing to do. Only the fields of its action are used. */
    static final class Step {
        String id = newId();
        String name = "";
        String action = "tap";
        String mode = "image";      // "image": pictures of the button; "text": picture of its name
        int nth = 1;                // which match when several are on screen (top to bottom, left to right)
        int thr = 80;               // match strictness %, for finding pictures
        double timeout = 10;        // seconds to wait for the target
        double wait = 1;            // seconds to wait after the step
        String onFail = "skip";     // skip, end, stop
        String dir = "down";
        int max = 15;               // scroll: most swipes; swipe: number of swipes
        int ax = 50, ay = 50;       // swipe/scroll start point, % of the screen
        int dist = 30;              // swipe length, % of the screen
        boolean tapIt = true;       // scroll: tap once found; check: tap the button of the resource you can afford
        String yes = "next";        // check: when you can afford one; goto: where to jump
        String no = "end";          // check: when you can afford none
        String flow = "";           // run: id of the flow to run
        double secs = 2;            // wait: seconds
        long reserve = 0;           // check/compare: keep at least this much after paying
        boolean strict = false;     // read: only pure-white digits count (numbers on the light pop-up panel)
        String var = "";            // read: name the number is stored under; compare: the number you have
        String varB = "";           // compare: the number it must reach (the cost)
        String routine = "attack_home";
        final List<Target> targets = new ArrayList<>();
        boolean open = false;       // editor only, not saved

        boolean manque() {
            switch (action) {
                case "tap":
                case "scroll":
                case "read":
                    return targets.isEmpty() || targets.get(0).images.isEmpty();
                case "check":
                    for (Target t : targets) if (t.pret()) return false;
                    return true;
                default:
                    return false;
            }
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("action", action);
            o.put("mode", mode);
            o.put("nth", nth);
            o.put("thr", thr);
            o.put("timeout", timeout);
            o.put("wait", wait);
            o.put("onFail", onFail);
            o.put("dir", dir);
            o.put("max", max);
            o.put("ax", ax);
            o.put("ay", ay);
            o.put("dist", dist);
            o.put("tapIt", tapIt);
            o.put("yes", yes);
            o.put("no", no);
            o.put("flow", flow);
            o.put("secs", secs);
            o.put("reserve", reserve);
            o.put("var", var);
            o.put("varB", varB);
            o.put("routine", routine);
            o.put("strict", strict);
            JSONArray a = new JSONArray();
            for (Target t : targets) a.put(t.toJson());
            o.put("targets", a);
            return o;
        }

        static Step fromJson(JSONObject o) {
            Step s = new Step();
            if (o == null) return s;
            String id = o.optString("id", "");
            if (!id.isEmpty()) s.id = id;
            s.name = o.optString("name", "");
            s.action = choix(o.optString("action", "tap"), ACTIONS, "tap");
            s.mode = choix(o.optString("mode", "image"), MODES, "image");
            s.nth = borne(o.optInt("nth", 1), 1, 99);
            s.thr = borne(o.optInt("thr", 80), 30, 99);
            s.timeout = borne(o.optDouble("timeout", 10), 1, 300);
            s.wait = borne(o.optDouble("wait", 1), 0, 60);
            String f = o.optString("onFail", "skip");
            s.onFail = f.isEmpty() || f.equals("next") || f.equals("retry") ? "skip" : f;
            s.var = o.optString("var", "").trim();
            s.varB = o.optString("varB", "").trim();
            s.dir = choix(o.optString("dir", "down"), DIRS, "down");
            s.max = borne(o.optInt("max", 15), 1, 200);
            s.ax = borne(o.optInt("ax", 50), 0, 100);
            s.ay = borne(o.optInt("ay", 50), 0, 100);
            s.dist = borne(o.optInt("dist", 30), 5, 90);
            s.tapIt = o.optBoolean("tapIt", true);
            s.yes = o.optString("yes", "next");
            s.no = o.optString("no", "end");
            s.flow = o.optString("flow", "");
            s.secs = borne(o.optDouble("secs", 2), 0, 600);
            s.reserve = Math.max(0, Math.min(2_000_000_000L, Math.round(o.optDouble("reserve", 0))));
            s.routine = choix(o.optString("routine", "attack_home"), ROUTINES, "attack_home");
            s.strict = o.optBoolean("strict", false);
            JSONArray a = o.optJSONArray("targets");
            if (a != null) for (int i = 0; i < a.length(); i++) s.targets.add(Target.fromJson(a.optJSONObject(i)));
            if (s.targets.isEmpty() && (s.action.equals("tap") || s.action.equals("scroll") || s.action.equals("read"))) s.targets.add(new Target());
            if (s.action.equals("check")) while (s.targets.size() < 2) s.targets.add(new Target());
            return s;
        }
    }

    /** Steps that still need a picture before the flow can work. */
    int manque() {
        int n = trigger.equals("image") && watch.images.isEmpty() ? 1 : 0;
        for (Step s : steps) if (s.manque()) n++;
        return n;
    }

    int indexOf(String stepId) {
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).id.equals(stepId)) return i;
        return -1;
    }

    boolean aRoutine() {
        for (Step s : steps) if (s.action.equals("routine")) return true;
        return false;
    }

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("village", village);
        o.put("trigger", trigger);
        o.put("enabled", enabled);
        o.put("builtin", builtin);
        o.put("every", every);
        o.put("mins", mins);
        o.put("repeat", repeat);
        o.put("watch", watch.toJson());
        JSONArray a = new JSONArray();
        for (Step s : steps) a.put(s.toJson());
        o.put("steps", a);
        return o;
    }

    static Flow fromJson(JSONObject o) {
        Flow f = new Flow();
        if (o == null) return f;
        String id = o.optString("id", "");
        if (!id.isEmpty()) f.id = id;
        f.name = o.optString("name", "New flow");
        f.village = choix(o.optString("village", "any"), VILLAGES, "any");
        f.trigger = choix(o.optString("trigger", "manual"), TRIGGERS, "manual");
        f.enabled = o.optBoolean("enabled", true);
        f.builtin = o.optBoolean("builtin", false);
        f.every = borne(o.optInt("every", 3), 1, 999);
        f.mins = borne(o.optInt("mins", 30), 1, 1440);
        f.repeat = borne(o.optInt("repeat", 0), 0, 999);
        f.watch = Target.fromJson(o.optJSONObject("watch"));
        JSONArray a = o.optJSONArray("steps");
        if (a != null) for (int i = 0; i < a.length(); i++) f.steps.add(Step.fromJson(a.optJSONObject(i)));
        return f;
    }

    /** A deep copy; with `newIds`, the flow and its steps get fresh ids (and "jump to" targets follow). */
    Flow copie(boolean newIds) {
        try {
            Flow c = fromJson(toJson());
            if (newIds) {
                c.id = newId();
                for (int i = 0; i < c.steps.size(); i++) {
                    String old = steps.get(i).id, neuf = newId();
                    c.steps.get(i).id = neuf;
                    for (Step s : c.steps) {
                        if (s.yes.equals(old)) s.yes = neuf;
                        if (s.no.equals(old)) s.no = neuf;
                        if (s.onFail.equals(old)) s.onFail = neuf;
                    }
                }
            }
            return c;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
