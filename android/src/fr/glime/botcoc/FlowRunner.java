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

        /** A fresh look at the HUD: {gold, elixir} as written on the bars; -1 unreadable, -2 bar not on the screen. */
        long[] hud();

        /** The same, on the last capture (no new one). */
        long[] hudLast();

        /** Where to tap to open the information panel of a resource bar (last capture); null when it is not seen. */
        int[] barPoint(String resource);

        /** A fresh look: the capacity ("Max.") of the information panel under the bar; -1 unreadable, -2 no panel. */
        long panel(String resource);

        /** On the last capture: {price or -1, red 1 / white 0 / unknown -1} of the Build-list row whose label is h. */
        long[] rowPrice(double[] h);

        /** On the last capture: {price or -1, currency 1 gold / 2 elixir / 0 unknown} on the Confirm button h. */
        long[] dialogPrice(double[] h);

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
    static final double CAPACITY_MAX_AGE = 3600;   // a capacity read in the game stays valid this long (seconds)
    static final double CAPACITY_SKIP = 0.90;      // below this share of the known capacity a storage cannot be full

    private final Env env;
    private final FlowStore store;
    private boolean night;
    private final Map<String, Double> lastEnd = new HashMap<>();
    private double lastUnknown = -1e9;
    private boolean saidNone;
    private double lastRow = -1;          // y of the list row tapped last (to continue below it)
    private JSONObject current;           // the flow being run (its goldReserve is read by the steps)
    private long price = -1;              // price of the list row picked last, read on the screen (-1 = unknown)
    private long[] amounts = {-1, -1};    // gold, elixir read on the HUD when that row was picked
    private final Map<String, double[]> capacity = new HashMap<>();    // resource -> {capacity read in the game, when}
    private java.util.Set<String> fullSet = new java.util.HashSet<>(); // the resources found full by the last storage check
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
        lastRow = -1;
        current = flow;
        price = -1;
        amounts = new long[]{-1, -1};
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
        Map<String, long[]> infos = new HashMap<>();                 // row position -> {price, gold, elixir} read for it
        double[] h = seek(s, head, infos);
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
                h = seek(s, head, infos);
            }
        }
        if (h == null) {
            say(head + ": not found after " + n + " scroll(s)");
            return false;
        }
        say(String.format(Locale.US, "%s: found after %d scroll(s) at (%d, %d) score %.2f", head, n,
                (int) (h[0] + h[2] / 2), (int) (h[1] + h[3] / 2), h[4]));
        lastRow = h[1] + h[3] / 2;
        if (s.optBoolean("affordableOnly")) {
            long[] inf = infos.get((int) h[0] + "," + (int) h[1]);
            price = inf == null ? -1 : inf[0];
            amounts = inf == null ? new long[]{-1, -1} : new long[]{inf[1], inf[2]};
            say(String.format(Locale.US, "%s: price %s, gold %s, elixir %s, reserve %d gold", head, price < 0 ? "?" : String.valueOf(price),
                    amounts[0] < 0 ? "?" : String.valueOf(amounts[0]), amounts[1] < 0 ? "?" : String.valueOf(amounts[1]), reserve()));
        }
        if (s.optBoolean("tapFound")) {
            env.tap((int) (h[0] + h[2] / 2), (int) (h[1] + h[3] / 2));
            say(head + ": tapped it");
        }
        return true;
    }

    /** One look at the screen for a scroll step: the chosen match, skipping rows whose price is red when asked. */
    private double[] seek(JSONObject s, String head, Map<String, long[]> infos) {
        List<double[]> hits = look(s);
        if (s.optBoolean("affordableOnly")) {
            long[] hud = env.hudLast();
            long res = reserve();
            List<double[]> good = new ArrayList<>();
            for (double[] h : hits) {
                long[] rp = env.rowPrice(h);
                long p = rp[0] >= 0 && rp[0] % 1000 == 0 ? rp[0] : -1;       // prices are round numbers: else a misread
                boolean ok;
                if (p >= 0 && (hud[0] >= 0 || hud[1] >= 0)) {                // decided on the numbers
                    boolean[] pay = canPay(p, hud, res);
                    ok = pay[0] || pay[1];
                } else {                                                      // numbers unreadable: the colour of the price
                    double share = rowPrice(h)[2];
                    ok = share >= 0 && share <= RED_SHARE_MAX;
                }
                infos.put((int) h[0] + "," + (int) h[1], new long[]{p, hud[0], hud[1]});
                if (ok) good.add(h);
            }
            if (!hits.isEmpty() && good.isEmpty() && !saidNone) {
                say(head + ": " + hits.size() + " row(s) seen, none affordable");
                saidNone = true;
            }
            hits = good;
        }
        if (s.optBoolean("afterLast") && lastRow >= 0) {            // only the rows below the one tried before
            List<double[]> below = new ArrayList<>();
            for (double[] h : hits) if (h[1] + h[3] / 2 > lastRow + 0.4 * h[3]) below.add(h);
            hits = below;
        }
        return pick(hits, s.optString("pick", "best"));
    }

    private long reserve() {
        return current == null ? 0 : Math.max(0, current.optLong("goldReserve", 0));
    }

    /** {with gold, with elixir}: gold must keep `reserve` after paying, elixir has no reserve. */
    private static boolean[] canPay(long p, long[] hud, long reserve) {
        return new boolean[]{hud[0] >= 0 && hud[0] - p >= reserve, hud[1] >= 0 && hud[1] >= p};
    }

    private boolean check(JSONObject s, String head) {
        String method = s.optString("method");
        if (method.equals("numbers")) return checkNumbers(s, head);
        if (method.equals("confirm_price")) return checkConfirm(s, head);
        return checkColour(s, head);
    }

    /** check_amount "numbers": can the resource pay the price of the row picked (with the gold reserve)? */
    private boolean checkNumbers(JSONObject s, String head) {
        String name = s.optString("resource", "gold");
        int i = name.equals("gold") ? 0 : 1;
        long[] hud = env.hud();
        if (hud[0] < 0 && hud[1] < 0) hud = amounts;
        amounts = hud;
        long res = name.equals("gold") ? reserve() : 0;
        if (hud[i] < 0 || (i == 0 && res > 0 && hud[0] < 0)) {
            say(head + ": " + name + " amount not readable -> not enough");
            return false;
        }
        if (price < 0) {                       // price unknown: the colour decides, the dialog checks the reserve
            say(head + ": price not read, using the colour of the button");
            return checkColour(s, head);
        }
        boolean ok = hud[i] - price >= res;
        if (i == 0 && ok && s.optBoolean("preferFull", true) && fullSet.contains("elixir") && !fullSet.contains("gold") && hud[1] >= price) {
            say(head + ": elixir is the full storage and can pay: elixir first");
            return false;
        }
        say(String.format(Locale.US, "%s: %s %,d - price %,d = %,d (keep %,d) -> %s", head, name, hud[i], price, hud[i] - price, res, ok ? "enough" : "not enough"));
        return ok;
    }

    /** check_amount "confirm_price": the price written on the Confirm button of the dialog, against the reserve. */
    private boolean checkConfirm(JSONObject s, String head) {
        double[] h = pick(waitFor(s), "best");
        if (h == null) {
            say(head + ": confirm button not found -> not confirmed");
            return false;
        }
        long[] dp = env.dialogPrice(h);
        long p = dp[0] >= 0 && dp[0] % 1000 == 0 ? dp[0] : price;
        long res = reserve();
        String cur = dp[1] == 1 ? "gold" : dp[1] == 2 ? "elixir" : "?";
        String ps = p < 0 ? "?" : String.valueOf(p);
        if (dp[1] == 2 || res <= 0) {
            say(head + ": dialog price " + ps + " in " + cur + " -> confirm");
            return true;
        }
        long gold = amounts[0];                // the dialog hides the HUD: the amount read before
        boolean ok = p >= 0 && gold >= 0 && gold - p >= res;
        say(String.format(Locale.US, "%s: dialog price %s in %s, gold %s, keep %,d -> %s", head, ps, cur, gold < 0 ? "?" : String.valueOf(gold), res, ok ? "confirm" : "REFUSED"));
        return ok;
    }

    private boolean checkColour(JSONObject s, String head) {
        double[] h = pick(waitFor(s), s.optString("pick", "best"));
        String name = s.optString("resource", "gold");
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
                List<String> full = new ArrayList<>();
                for (int i = 0; res != null && i < res.length(); i++) {
                    String name = res.optString(i);
                    if (!name.equals("gold") && !name.equals("elixir")) continue;
                    Boolean plein = storage(name, t.optDouble("percent", 100));
                    if (plein != null && plein) full.add(name);
                }
                if (!full.isEmpty()) {
                    fullSet = new java.util.HashSet<>(full);
                    reason = String.join(" and ", full) + " storage full";
                }
            } else {
                reason = "every " + t.optInt("minutes", 30) + " min";
            }
            if (reason != null) runAndFollow(f, reason);
        }
    }

    /** Is the storage of this resource full? The amount on the HUD is compared with the capacity the game shows (the
     *  "Max." line of the panel that opens when the bar is tapped). null when something could not be read. */
    private Boolean storage(String resource, double percent) {
        int i = resource.equals("gold") ? 0 : 1;
        long amount = -2;
        for (int attempt = 0; attempt < 3; attempt++) {             // the HUD can be hidden for a moment
            amount = env.hud()[i];
            if (amount != -2) break;
            env.sleep(0.7);
        }
        if (amount == -2) {
            say(resource + ": resource bar not found on the screen (is the village shown?)");
            return null;
        }
        if (amount < 0) {
            say(resource + ": amount not readable on the bar");
            return null;
        }
        double[] known = capacity.get(resource);
        if (known != null && env.now() - known[1] < CAPACITY_MAX_AGE && amount < CAPACITY_SKIP * known[0]) {
            say(String.format(Locale.US, "%s: %,d / %,d (%.0f%%)", resource, amount, (long) known[0], amount * 100.0 / known[0]));
            return false;                                           // a capacity only grows: it cannot be full
        }
        int[] bar = env.barPoint(resource);
        if (bar == null) {
            say(resource + ": bar position not found, cannot open its info panel");
            return null;
        }
        int[] sz = env.size();
        env.tap(bar[0], bar[1]);                                    // the panel with Max. opens under the bar
        long cap = -2;
        for (int attempt = 0; attempt < 4; attempt++) {
            env.sleep(0.7);
            cap = env.panel(resource);
            if (cap != -2) break;
        }
        if (cap < 0) say(resource + ": capacity not readable (the info panel did not open or is unclear)");
        for (int attempt = 0; attempt < 2; attempt++) {             // close the panel: tap the bar again, then an empty spot
            if (env.panel(resource) == -2) break;
            if (attempt == 0) env.tap(bar[0], bar[1]);
            else env.tap((int) (sz[0] * 0.5), (int) (sz[1] * 0.04));
            env.sleep(0.6);
        }
        if (cap < 0) return null;
        if (cap < amount) {
            say(String.format(Locale.US, "%s: capacity %,d is below the amount %,d: misread, ignored", resource, cap, amount));
            return null;
        }
        capacity.put(resource, new double[]{cap, env.now()});
        boolean full = amount >= cap * percent / 100.0;
        say(String.format(Locale.US, "%s: %,d / %,d (%.0f%%)%s", resource, amount, cap, amount * 100.0 / cap, full ? " -> FULL" : ""));
        return full;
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
