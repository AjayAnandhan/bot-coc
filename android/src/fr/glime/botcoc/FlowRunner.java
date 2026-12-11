package fr.glime.botcoc;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Runs the flows built on the Automations page: steps with images, links between steps, repeats and
 *  triggers (a storage is full, every N minutes, an unknown screen, another flow).
 *
 *  Everything the runner needs from the phone goes through {@link Env} (looking for an image, reading a
 *  price, tapping, swiping...), so this class has no Android or OpenCV code and is tested on a plain JVM.
 *  A stop request is an {@link Arret} thrown by {@code Env.sleep}/{@code find}: it is never caught here.
 *  Every log line starts with "[flow]" so the Automations page can show them (last 100). */
final class FlowRunner {
    /** What the phone offers. {@code find} takes a capture and remembers it: price/brightShare read it. */
    interface Env {
        /** Every place of the screen (inside zone, in %) that looks like the step's image: {x, y, w, h, score}, best first. */
        List<double[]> find(JSONObject image, double[] zone, double match);

        /** On the last capture: {white pixels, red pixels, red share or -1 when no text is there}. */
        double[] price(int x0, int y0, int x1, int y1);

        /** On the last capture: share of pixels brighter than level (0-100). */
        double brightShare(int x0, int y0, int x1, int y1, int level);

        /** Taps the resource bar of the village and reads what the game shows: {amount in the bar, capacity (the
         *  "Max" of the pop-up)}; null when the bar or the pop-up cannot be read. */
        long[] storage(String resource);

        /** The amount of gold or elixir written in the bar at the top right of the last capture; -1 if unreadable. */
        long balance(String resource);

        /** The price of a build-list row (label found at h): {cost, currency: 1 gold, 2 elixir, 0 unknown}; null if unreadable. */
        double[] rowCost(double[] h);

        /** A small picture of a build-list row (label found at h), to recognise the same row after the list moved. */
        byte[] rowImage(double[] h);

        void tap(int x, int y);

        /** Swipes and says whether the screen changed inside zone (in %). */
        boolean swipe(double x1, double y1, double x2, double y2, int ms, double[] zone);

        void back();

        int[] size();

        /** Waits; throws Arret when a stop is requested. */
        void sleep(double seconds);

        /** Seconds, never goes back. */
        double now();

        void log(String line);
    }

    static final int MAX_STEPS = 400;
    static final double RED_SHARE_MAX = 0.50;      // white text ~0-35 % red pixels, red text 70-100 %

    private final Env env;
    private final FlowStore store;
    private boolean night;
    private final Map<String, Double> lastEnd = new HashMap<>();
    private double lastUnknown = -1e9;
    private boolean saidNone;
    private JSONObject curFlow;           // the flow being run (gold reserve)
    private final List<byte[]> tried = new ArrayList<>();      // rows tapped during this run of the flow
    private int rowCurrency;              // currency of the list row tapped last: 1 gold, 2 elixir, 0 unknown
    private final java.util.Set<String> told = new java.util.HashSet<>();
    private boolean saidIdle;
    private boolean forceAttack;
    private boolean stopBot;                 // a flow finished with "stop the bot"

    FlowRunner(Env env, FlowStore store, boolean night) {
        this.env = env;
        this.store = store;
        this.night = night;
    }

    void setNight(boolean night) { this.night = night; }

    void setForceAttack(boolean on) { forceAttack = on; }

    boolean stopRequested() { return stopBot; }

    private void say(String s) { env.log("[flow] " + s); }

    // ------------------------------------------------------------------ running a flow

    /** Runs one flow (with its repeat rule); returns "success", "fail" or "done". */
    String run(JSONObject flow, String reason, int depth) {
        String name = flow.optString("name", "?");
        say("start: " + name + " (" + reason + ")");
        double t0 = env.now();
        JSONObject rep = flow.optJSONObject("repeat");
        String mode = rep == null ? "once" : rep.optString("mode", "once");
        int count = rep == null ? 1 : rep.optInt("count", 1);
        double max = flow.optDouble("maxMinutes", 0) * 60;
        int times = 0;
        String res;
        while (true) {
            res = once(flow, depth, t0, max);
            times++;
            if (!res.equals("success") || mode.equals("once") || mode.equals("bot_attacks")) break;
            if (mode.equals("count") && times >= count) break;
            if (max > 0 && env.now() - t0 > max) {
                say("time limit reached (" + flow.optInt("maxMinutes") + " min)");
                break;
            }
        }
        lastEnd.put(flow.optString("id"), env.now());
        say(String.format(Locale.US, "end: %s: %s after %d run(s), %.0f s", name, res, times, env.now() - t0));
        return res;
    }

    private String once(JSONObject flow, int depth, double t0, double max) {
        JSONArray steps = flow.optJSONArray("steps");
        int n = steps == null ? 0 : steps.length();
        curFlow = flow;
        tried.clear();
        told.clear();
        rowCurrency = 0;
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < n; i++) index.put(steps.optJSONObject(i).optString("id"), i);
        int i = 0, done = 0;
        while (i < n) {
            JSONObject s = steps.optJSONObject(i);
            if (s == null || !s.optBoolean("enabled", true)) {
                i++;
                continue;
            }
            if (++done > MAX_STEPS) {
                say("too many steps in one run (a loop?): stopped");
                return "fail";
            }
            if (max > 0 && env.now() - t0 > max) {
                say("time limit reached (" + flow.optInt("maxMinutes") + " min)");
                return "fail";
            }
            String[] end = new String[1];
            boolean ok = step(flow, s, i, n, depth, end);
            if (end[0] != null) return end[0];
            env.sleep(Math.max(0, s.optInt("waitAfter", 0)) / 1000.0);
            String target = ok ? s.optString("ok", "next") : s.optString("fail", "stop");
            if (target.equals("next")) {
                i++;
            } else if (target.equals("stop")) {
                return ok ? "success" : "fail";
            } else if (target.startsWith("step:") && index.containsKey(target.substring(5))) {
                i = index.get(target.substring(5));
            } else if (target.startsWith("flow:")) {
                JSONObject other = store.flow(target.substring(5));
                if (other != null && depth < 4) run(other, "from " + flow.optString("name"), depth + 1);
                i++;
            } else {
                i++;
            }
        }
        return "success";
    }

    /** Does one step: its outcome, or fills end[0] for an "end" step. A stop request goes through. */
    private boolean step(JSONObject flow, JSONObject s, int i, int n, int depth, String[] end) {
        String a = s.optString("action");
        String head = flow.optString("name") + " " + (i + 1) + "/" + n + " \"" + s.optString("name") + "\"";
        try {
            switch (a) {
                case "tap_image": {
                    double[] h = pick(waitFor(s), s.optString("pick", "best"));
                    if (h == null) {
                        say(head + ": image not found");
                        return false;
                    }
                    int x = (int) Math.round(h[0] + h[2] / 2 + s.optDouble("offX", 0) * h[2]);
                    int y = (int) Math.round(h[1] + h[3] / 2 + s.optDouble("offY", 0) * h[2]);
                    env.tap(x, y);
                    say(String.format(Locale.US, "%s: tapped (%d, %d) score %.2f", head, x, y, h[4]));
                    return true;
                }
                case "wait_image":
                case "if_image": {
                    boolean found = !waitFor(s).isEmpty();
                    say(head + ": image " + (found ? "found" : "not found"));
                    return found;
                }
                case "scroll_find":
                    return scroll(s, head);
                case "scroll_top":
                    return scrollTop(s, head);
                case "check_amount":
                    return check(s, head);
                case "tap_point": {
                    int[] sz = env.size();
                    int x = sz[0] * s.optInt("x", 50) / 100, y = sz[1] * s.optInt("y", 50) / 100;
                    env.tap(x, y);
                    say(head + ": tapped (" + x + ", " + y + ")");
                    return true;
                }
                case "swipe": {
                    int[] sz = env.size();
                    env.swipe(sz[0] * s.optInt("x", 50) / 100.0, sz[1] * s.optInt("y", 50) / 100.0,
                            sz[0] * s.optInt("x2", 50) / 100.0, sz[1] * s.optInt("y2", 30) / 100.0, s.optInt("swipeMs", 400), zone(s));
                    say(head + ": swiped");
                    return true;
                }
                case "wait":
                    env.sleep(s.optDouble("seconds", 1));
                    say(head + ": waited " + s.optDouble("seconds", 1) + " s");
                    return true;
                case "back":
                    env.back();
                    say(head + ": Back key");
                    return true;
                case "run_flow": {
                    JSONObject other = store.flow(s.optString("flow"));
                    if (other == null || depth >= 4) {
                        say(head + ": no flow to run");
                        return false;
                    }
                    String r = run(other, "from " + flow.optString("name"), depth + 1);
                    return r.equals("success") || r.equals("done");
                }
                case "builtin":
                    say(head + ": built-in routine, only available in the attack loop (skipped)");
                    return true;
                case "end": {
                    String r = s.optString("result", "success");
                    say(head + ": finished (" + r + ")");
                    end[0] = r;
                    return true;
                }
                default:
                    say(head + ": unknown action " + a);
                    return false;
            }
        } catch (Arret stop) {
            throw stop;
        } catch (RuntimeException e) {          // a bad step must not stop the whole bot
            say(head + ": error " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------ the steps that look at the screen

    private static double[] zone(JSONObject s) {
        JSONArray z = s.optJSONArray("zone");
        double[] r = {0, 0, 100, 100};
        for (int i = 0; z != null && i < 4 && i < z.length(); i++) r[i] = z.optDouble(i, r[i]);
        return r;
    }

    private List<double[]> look(JSONObject s) {
        return env.find(s.optJSONObject("image"), zone(s), s.optDouble("match", 0.8));
    }

    /** Looks for the step's image for up to `timeout` seconds (once at least). */
    private List<double[]> waitFor(JSONObject s) {
        double end = env.now() + s.optDouble("timeout", 10);
        while (true) {
            List<double[]> hits = look(s);
            if (!hits.isEmpty() || env.now() >= end) return hits;
            env.sleep(0.35);
        }
    }

    static double[] pick(List<double[]> hits, String how) {
        double[] best = null;
        for (double[] h : hits) {
            if (best == null) {
                best = h;
                continue;
            }
            boolean better;
            switch (how) {
                case "top": better = h[1] < best[1] || (h[1] == best[1] && h[4] > best[4]); break;
                case "bottom": better = h[1] > best[1] || (h[1] == best[1] && h[4] > best[4]); break;
                case "left": better = h[0] < best[0] || (h[0] == best[0] && h[4] > best[4]); break;
                case "right": better = h[0] > best[0] || (h[0] == best[0] && h[4] > best[4]); break;
                default: better = h[4] > best[4];
            }
            if (better) best = h;
        }
        return best;
    }

    /** The cost text of a list row sits right of / under the row label. */
    private double[] rowPrice(double[] h) {
        return env.price((int) (h[0] + 0.9 * h[2]), (int) (h[1] + 0.95 * h[3]), (int) (h[0] + 6.0 * h[2]), (int) (h[1] + 2.15 * h[3]));
    }

    private boolean scroll(JSONObject s, String head) {
        JSONObject im = s.optJSONObject("image");
        if (im == null || im.optString("kind").equals("none")) {
            say(head + ": no image");
            return false;
        }
        int[] sz = env.size();
        String dir = s.optString("direction", "down");
        double len = s.optDouble("scrollPct", 30) / 100.0;
        double ax = s.optDouble("areaX", 50) / 100.0, ay = s.optDouble("areaY", 50) / 100.0;
        int max = s.optInt("maxScrolls", 12);
        double[] zone = zone(s);
        saidNone = false;
        double[] h = seek(s, head);
        int n = 0;
        for (int way = 0; way < 2 && h == null; way++) {          // first the chosen way, then back the other way
            boolean toEnd = way == 0;
            while (h == null && n < max * 2) {
                n++;
                double x1 = sz[0] * ax, x2 = x1, y1 = sz[1] * ay, y2 = y1;
                if (dir.equals("down") || dir.equals("up")) {
                    int sgn = (dir.equals("down")) == toEnd ? 1 : -1;
                    y1 = sz[1] * (ay + sgn * len / 2);
                    y2 = sz[1] * (ay - sgn * len / 2);
                } else {
                    int sgn = (dir.equals("right")) == toEnd ? 1 : -1;
                    x1 = sz[0] * (ax + sgn * len / 2);
                    x2 = sz[0] * (ax - sgn * len / 2);
                }
                if (!env.swipe(x1, y1, x2, y2, 450, zone)) break;   // the list does not move any more: end reached
                h = seek(s, head);
            }
        }
        if (h == null) {
            say(head + ": not found after " + n + " scroll(s)");
            return false;
        }
        say(String.format(Locale.US, "%s: found after %d scroll(s) at (%d, %d) score %.2f", head, n,
                (int) (h[0] + h[2] / 2), (int) (h[1] + h[3] / 2), h[4]));
        if (s.optBoolean("affordableOnly") || s.optBoolean("skipTried")) {
            double[] c = env.rowCost(h);
            rowCurrency = c == null ? 0 : (int) c[1];
            tried.add(env.rowImage(h));
        }
        if (s.optBoolean("tapFound")) {
            env.tap((int) (h[0] + h[2] / 2), (int) (h[1] + h[3] / 2));
            say(head + ": tapped it");
        }
        return true;
    }

    /** Swipes the list back to its very top (stops when the screen no longer moves): the next search then sees every
     *  row, whatever place the game left the list at. */
    private boolean scrollTop(JSONObject s, String head) {
        int[] sz = env.size();
        double len = s.optDouble("scrollPct", 30) / 100.0;
        double ax = s.optDouble("areaX", 50) / 100.0, ay = s.optDouble("areaY", 50) / 100.0;
        int max = s.optInt("maxScrolls", 12) * 4, n = 0;
        double[] zone = zone(s);
        boolean vertical = !s.optString("direction", "down").equals("left") && !s.optString("direction", "down").equals("right");
        while (n < max) {
            n++;
            boolean moved = vertical
                    ? env.swipe(sz[0] * ax, sz[1] * (ay - len / 2), sz[0] * ax, sz[1] * (ay + len / 2), 300, zone)
                    : env.swipe(sz[0] * (ax - len / 2), sz[1] * ay, sz[0] * (ax + len / 2), sz[1] * ay, 300, zone);
            if (!moved) break;
        }
        say(head + ": back at the top after " + n + " swipe(s)");
        return true;
    }

    /** Two captures of the same row (the highlight of a tapped row differs a little) are close; two rows are not. */
    static boolean sameRow(byte[] a, byte[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) return false;
        long d = 0;
        for (int i = 0; i < a.length; i++) d += Math.abs((a[i] & 0xff) - (b[i] & 0xff));
        return (double) d / a.length < 14;
    }

    private boolean wasTried(double[] h) {
        byte[] img = env.rowImage(h);
        for (byte[] t : tried) if (sameRow(img, t)) return true;
        return false;
    }

    private void sayOnce(String line) {
        if (told.add(line)) say(line);
    }

    /** One look at the screen for a scroll step: the chosen match, skipping the rows already tried, the rows whose
     *  price is red when asked, and the gold rows that would leave less than the reserve in the bank. */
    private double[] seek(JSONObject s, String head) {
        List<double[]> hits = look(s);
        if (s.optBoolean("skipTried") && !tried.isEmpty()) {
            List<double[]> fresh = new ArrayList<>();
            for (double[] h : hits) if (!wasTried(h)) fresh.add(h);
            hits = fresh;
        }
        if (s.optBoolean("affordableOnly")) {
            long keep = curFlow == null ? 0 : curFlow.optLong("keepGold", 0);
            long gold = -2;
            List<double[]> good = new ArrayList<>();
            for (double[] h : hits) {
                double share = rowPrice(h)[2];
                if (!(share >= 0 && share <= RED_SHARE_MAX)) continue;
                if (keep > 0) {
                    double[] c = env.rowCost(h);
                    int cur = c == null ? 0 : (int) c[1];
                    if (cur != 2) {                                  // gold, or not sure: the reserve must be proved
                        if (gold == -2) gold = env.balance("gold");
                        if (c == null || c[0] <= 0 || gold < 0) {
                            sayOnce(head + ": a row's gold price or the gold amount is unreadable, row left alone");
                            continue;
                        }
                        if (gold - c[0] < keep) {
                            sayOnce(String.format(Locale.US, "%s: row costing %d gold skipped (%d gold in the bank, %d must stay)",
                                    head, (long) c[0], gold, keep));
                            continue;
                        }
                    }
                }
                good.add(h);
            }
            if (!hits.isEmpty() && good.isEmpty() && !saidNone) {
                say(head + ": " + hits.size() + " row(s) seen, none usable");
                saidNone = true;
            }
            hits = good;
        }
        return pick(hits, s.optString("pick", "best"));
    }

    private boolean check(JSONObject s, String head) {
        double[] h = pick(waitFor(s), s.optString("pick", "best"));
        String name = s.optString("resource", "gold");
        if (s.optBoolean("requireRow")) {                       // only the currency of the row that was tapped
            int want = name.equals("gold") ? 1 : name.equals("elixir") ? 2 : -1;
            if (rowCurrency != want) {
                say(head + ": the row tapped is not paid in " + name + ", skipped");
                return false;
            }
        }
        if (h == null) {
            say(head + ": image not found, taken as not enough");
            return false;
        }
        int x0 = (int) (h[0] - s.optDouble("textSpan", 5.2) * h[2]), y0 = (int) h[1], x1 = (int) h[0], y1 = (int) (h[1] + h[3]);
        if (s.optString("method").equals("brightness")) {
            double part = env.brightShare(x0, y0, x1, y1, s.optInt("brightness", 55));
            boolean ok = part >= 0.03;
            say(String.format(Locale.US, "%s: %s brightness %.1f%% -> %s", head, name, part * 100, ok ? "enough" : "not enough"));
            return ok;
        }
        double[] p = env.price(x0, y0, x1, y1);
        if (p[2] < 0) {
            say(head + ": " + name + " price not readable, taken as not enough");
            return false;
        }
        boolean ok = p[2] <= RED_SHARE_MAX;
        say(String.format(Locale.US, "%s: %s price %s (%.0f%% red, %d white / %d red px) -> %s", head, name, ok ? "white" : "red", p[2] * 100,
                (int) p[0], (int) p[1], ok ? "enough" : "not enough"));
        return ok;
    }

    // ------------------------------------------------------------------ attack on/off

    /** The Enabled switch of the two built-in attack flows: off means the bot does not attack. */
    boolean attackOn(boolean night) {
        if (forceAttack) return true;
        JSONObject f = store.flow(night ? "night-attack" : "home-attack");
        return f == null || f.optBoolean("enabled", true);
    }

    /** The attack flow is off: only the automations run (the triggers are checked every 10 s). */
    void idle() {
        if (!saidIdle) {
            say("attack flow is switched off: only the automations run");
            saidIdle = true;
        }
        afterAttack();
        env.sleep(10);
    }

    // ------------------------------------------------------------------ triggers

    private boolean villageOk(JSONObject f) {
        String v = f.optString("village", "any");
        return v.equals("any") || v.equals("builder") == night;
    }

    /** Called between two attacks, in the village: starts the flows whose trigger is true. */
    void afterAttack() {
        double now = env.now();
        JSONArray flows = store.flows();
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < flows.length(); i++) if (flows.optJSONObject(i) != null) list.add(flows.optJSONObject(i));
        for (JSONObject f : list) {
            if (!f.optBoolean("enabled", true) || !villageOk(f)) continue;
            JSONObject t = f.optJSONObject("trigger");
            String kind = t == null ? "" : t.optString("type");
            if (!kind.equals("storage_full") && !kind.equals("interval")) continue;
            double wait = kind.equals("storage_full") ? f.optDouble("cooldown", 0) * 60 : Math.max(60, t.optDouble("minutes", 30) * 60);
            Double last = lastEnd.get(f.optString("id"));
            if (last != null && now - last < wait) continue;
            String reason = null;
            if (kind.equals("storage_full")) {
                JSONArray res = t.optJSONArray("resources");
                for (int i = 0; res != null && i < res.length() && reason == null; i++) {
                    String r = res.optString(i);
                    long[] st = env.storage(r);
                    if (st == null || st[1] <= 0) {
                        say(r + " storage: amount or capacity not readable");
                        continue;
                    }
                    say(String.format(Locale.US, "%s storage: %,d / %,d", r, st[0], st[1]));
                    if (st[0] >= st[1]) reason = r + " storage full";
                }
            } else {
                reason = "every " + t.optInt("minutes", 30) + " min";
            }
            if (reason != null) runAndFollow(f, reason);
        }
    }

    private void runAndFollow(JSONObject f, String reason) {
        run(f, reason, 0);
        java.util.Set<String> ran = new java.util.HashSet<>();
        ran.add(f.optString("id"));
        if (finish(f, ran, 0).equals("stop")) {
            stopBot = true;
            say("stopping the bot (flow \"" + f.optString("name") + "\" is set to stop when finished)");
        }
    }

    // ------------------------------------------------------------------ what comes after a flow

    static boolean isAttackFlow(JSONObject f) {
        String id = f == null ? "" : f.optString("id");
        return id.equals("home-attack") || id.equals("night-attack");
    }

    private JSONObject attackFlow(boolean night) { return store.flow(night ? "night-attack" : "home-attack"); }

    /** Runs what follows a flow that has just ended: the flows set to follow it, then the flow named in
     *  "When it is finished". Returns "resume" (go back to attacking) or "stop" (stop the bot).
     *  `ran` keeps a flow from running twice when it is both a follower and the named flow. */
    private String finish(JSONObject f, java.util.Set<String> ran, int depth) {
        String fin = f.optString("onFinish", isAttackFlow(f) ? "stop" : "resume");
        String decision = fin.equals("stop") ? "stop" : "resume";
        if (depth >= 4) return decision;
        JSONArray flows = store.flows();
        for (int i = 0; i < flows.length(); i++) {
            JSONObject g = flows.optJSONObject(i);
            JSONObject t = g == null ? null : g.optJSONObject("trigger");
            if (g == null || t == null || !g.optBoolean("enabled", true) || !t.optString("type").equals("after_flow")
                    || !t.optString("flow").equals(f.optString("id")) || !villageOk(g) || isAttackFlow(g) || !ran.add(g.optString("id"))) continue;
            run(g, "after " + f.optString("name"), depth + 1);
            if (finish(g, ran, depth + 1).equals("stop")) decision = "stop";
        }
        if (fin.startsWith("flow:")) {
            JSONObject target = store.flow(fin.substring(5));
            if (target != null && !isAttackFlow(target) && ran.add(target.optString("id"))) {
                run(target, "after " + f.optString("name"), depth + 1);
                decision = finish(target, ran, depth + 1);
            }                                       // a built-in attack flow as target means "go back to attacking"
        }
        return decision;
    }

    // ------------------------------------------------------------------ the batches of attacks

    /** How many attacks make one run of the built-in attack flow (0 = no limit): its Repeat setting. */
    int batchSize(boolean night, int botPageCount) {
        JSONObject f = attackFlow(night);
        JSONObject rep = f == null ? null : f.optJSONObject("repeat");
        String mode = rep == null ? "bot_attacks" : rep.optString("mode", "bot_attacks");
        switch (mode) {
            case "once": return 1;
            case "count": return Math.max(1, rep.optInt("count", 1));
            case "forever":
            case "until_fail": return 0;
            default: return botPageCount;          // follow the attack count of the Bot page
        }
    }

    /** A batch of attacks is done: runs what follows. True = attack again, false = stop the bot. */
    boolean afterBatch(boolean night) {
        JSONObject a = attackFlow(night);
        if (a == null) return false;
        say("end: " + a.optString("name") + " (attacks done)");
        java.util.Set<String> ran = new java.util.HashSet<>();
        ran.add(a.optString("id"));
        boolean again = finish(a, ran, 0).equals("resume") && !stopBot;
        if (again) say("back to attacking");
        return again;
    }

    /** The screen is not recognised: runs the flows made for that (at most once a minute). True if one ran. */
    boolean unknownScreen() {
        if (env.now() - lastUnknown < 60) return false;
        boolean ran = false;
        JSONArray flows = store.flows();
        for (int i = 0; i < flows.length(); i++) {
            JSONObject f = flows.optJSONObject(i);
            JSONObject t = f == null ? null : f.optJSONObject("trigger");
            if (f != null && f.optBoolean("enabled", true) && t != null && t.optString("type").equals("unknown_screen") && villageOk(f)) {
                lastUnknown = env.now();
                run(f, "unknown screen", 0);
                ran = true;
            }
        }
        return ran;
    }

    /** A flow started by hand from the app. */
    String runAlone(String id) {
        JSONObject f = store.flow(id);
        if (f == null) {
            say("no flow with id " + id);
            return "fail";
        }
        return run(f, "started by hand", 0);
    }
}
