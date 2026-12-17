package app.botcoc;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** After a game update, a redrawn button almost always stays in the same place.
 *  When nothing is recognized anymore, the bot looks at what is at the usual place of its
 *  buttons: if it still half-resembles one of them, it taps it, and if the screen that
 *  button usually opens arrives, it redoes its image by itself. Like repair() on the PC. */
final class SelfRepair {
    private SelfRepair() {}

    static final double FLOOR = 0.5;
    static double after = 10.0;      // s without recognizing anything before trying

    private static final Map<String, String[]> FOLLOW_UPS = new HashMap<>();
    // buttons that are not tapped to check them: redone when their usual neighbor is there
    private static final Map<String, String> WITNESSES = new HashMap<>();

    static {
        FOLLOW_UPS.put("battle", new String[]{"find_match", "attack", "end_battle", "search_return_home"});
        FOLLOW_UPS.put("find_match", new String[]{"attack", "end_battle", "search_return_home"});
        FOLLOW_UPS.put("attack", new String[]{"end_battle", "search_return_home"});
        FOLLOW_UPS.put("return_home", new String[]{"battle"});
        FOLLOW_UPS.put("builder/battle", new String[]{"builder/find"});
        FOLLOW_UPS.put("builder/find", new String[]{"bar"});
        FOLLOW_UPS.put("builder/return_home", new String[]{"builder/battle"});
        WITNESSES.put("end_battle", "next");
        WITNESSES.put("next", "end_battle");
    }

    private static final Map<String, Integer> trials = new HashMap<>();
    static final List<String> relearned = new ArrayList<>();

    private static File dataFile() { return new File(Config.templates(), "repairs.json"); }

    private static JSONObject read() {
        try {
            return new JSONObject(new String(Files.readAllBytes(dataFile().toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            return new JSONObject();
        }
    }

    private static void writeOut(JSONObject d) {
        try {
            Files.write(dataFile().toPath(), d.toString(1).getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JSONException ignored) {
        }
    }

    /** Game version at the last successful attack ("": never noted). */
    static String checkedVersion() { return read().optString("game", ""); }

    static void noteVersion(String version) {
        JSONObject d = read();
        try {
            d.put("game", version);
        } catch (JSONException ignored) {
        }
        writeOut(d);
    }

    private static boolean frozen(Screen before, Screen after, int[] box) {
        int x = (int) (box[0] * Config.DOWNSCALE), y = (int) (box[1] * Config.DOWNSCALE);
        int w = (int) (box[2] * Config.DOWNSCALE), h = (int) (box[3] * Config.DOWNSCALE);
        Img a = before.gray().crop(x, y, x + w, y + h), b = after.gray().crop(x, y, x + w, y + h);
        if (a.empty() || a.w != b.w || a.h != b.h) return false;
        long gap = 0;
        for (int i = 0; i < a.p.length; i++) gap += Math.abs((a.p[i] & 0xff) - (b.p[i] & 0xff));
        return (double) gap / a.p.length < 6;
    }

    /** Redoes a button's image from the screen; the old one is kept in templates/previous/. */
    private static void learn(Found c, Screen screen, String proof) {
        File f = new File(Config.templates(), c.name + ".png");
        File previous = new File(new File(Config.templates(), "previous"), c.name + ".png");
        try {
            previous.getParentFile().mkdirs();
            Files.copy(f.toPath(), previous.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
        }
        int[] b = c.box;
        if (!screen.zone(b[0], b[1], b[0] + b[2], b[1] + b[3]).writeOut(f)) return;
        Templates.forget(c.name);
        trials.remove(c.name);
        relearned.add(c.name);
        JSONObject d = read();
        try {
            JSONObject buttons = d.optJSONObject("buttons");
            if (buttons == null) {
                buttons = new JSONObject();
                d.put("buttons", buttons);
            }
            JSONObject v = new JSONObject();
            v.put("date", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()));
            v.put("similarity", Math.round(c.score * 100) / 100.0);
            v.put("proof", proof);
            buttons.put(c.name, v);
        } catch (JSONException ignored) {
        }
        writeOut(d);
        BotLog.log("  button '" + c.name + "' relearned automatically: it only looked "
                + Math.round(c.score * 100) + " % like its image (" + proof + ")");
    }

    /** Looks among `names` for a button that changed look without changing place and redoes its
     *  image, once sure it is really it: the screen it opens arrives after tapping it
     *  (FOLLOW_UPS), or its usual neighbor is on screen (WITNESSES). Touches nothing while a known
     *  button is displayed, nor if `touch` is false. Returns the name of the relearned button, else null. */
    static String fix(Phone phone, List<String> names, boolean touch) {
        List<String> knowns = new ArrayList<>();
        if (touch) {
            for (String n : Battle.KNOWN_BUTTONS) if (Templates.exists(n)) knowns.add(n);
            knowns.addAll(Templates.popups());
        } else {
            for (String n : names) if (WITNESSES.containsKey(n)) knowns.add(WITNESSES.get(n));
            if (knowns.isEmpty()) return null;
        }
        Screen screen;
        try {
            screen = phone.capture();
        } catch (Stuck b) {
            return null;
        }
        List<String> present = new ArrayList<>();
        for (String n : knowns) {
            Templates.everywhere(n);
            if (Templates.locate(screen, n) != null) present.add(n);
        }
        if (!touch && present.isEmpty()) return null;
        Found c = null;
        for (String name : names) {
            if (present.contains(name) || trials.getOrDefault(name, 0) >= 3) continue;
            Found a = Templates.damaged(screen, name, FLOOR);
            if (a == null) continue;
            String witness = WITNESSES.get(name);
            if (witness != null && present.contains(witness)) {
                phone.nap(0.5);
                if (frozen(screen, phone.capture(), a.box)) {
                    learn(a, screen, "'" + witness + "' is on screen");
                    return name;
                }
            } else if (touch && FOLLOW_UPS.containsKey(name) && present.isEmpty()) {
                if (c == null || a.score > c.score) c = a;
            }
        }
        if (c == null) return null;
        phone.nap(0.5);
        if (!frozen(screen, phone.capture(), c.box)) return null;     // an animation, not a button
        trials.merge(c.name, 1, Integer::sum);
        BotLog.log("  nothing known on screen, but what sits in the spot of '" + c.name + "' looks "
                + Math.round(c.score * 100) + " % like it: tapping it to see");
        phone.touch(c.point());
        double begin = Phone.now();
        while (Phone.now() - begin < 25) {
            phone.nap(0.4);
            Screen e;
            try {
                e = phone.capture();
            } catch (Stuck b) {
                return null;
            }
            Templates.everywhere(c.name);
            if (Templates.locate(e, c.name) != null) return null;  // recognized now: it was just hidden
            for (String n : FOLLOW_UPS.get(c.name)) {
                boolean la = n.equals("bar") ? BuilderBase.readBar(e).valid() : Templates.locate(e, n) != null;
                if (la) {
                    learn(c, screen, "tapping it did open '" + n + "'");
                    return c.name;
                }
            }
            if (Phone.now() - begin > 6 && frozen(screen, e, c.box)) break;   // tapping it did nothing
        }
        BotLog.log("  the expected screen didn't appear: keeping the old image of '" + c.name + "'");
        return null;
    }
}
