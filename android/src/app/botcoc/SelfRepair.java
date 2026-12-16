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

/** Après une mise à jour du jeu, un bouton redessiné reste presque toujours à la même place.
 *  Quand plus rien n'est reconnu, le bot regarde ce qu'il y a à la place habituelle de ses
 *  boutons : si ça ressemble encore à moitié à l'un d'eux, il le touche, et si l'écran que ce
 *  bouton ouvre d'habitude arrive, il refait son image tout seul. Comme reparer() sur le PC. */
final class SelfRepair {
    private SelfRepair() {}

    static final double FLOOR = 0.5;
    static double after = 10.0;      // s sans rien reconnaître avant d'essayer

    private static final Map<String, String[]> FOLLOW_UPS = new HashMap<>();
    // boutons qu'on ne touche pas pour les vérifier : refaits quand leur voisin habituel est là
    private static final Map<String, String> WITNESSES = new HashMap<>();

    static {
        FOLLOW_UPS.put("combat", new String[]{"trouver_partie", "attaquer", "terminer_bataille", "recherche_rentrer"});
        FOLLOW_UPS.put("trouver_partie", new String[]{"attaquer", "terminer_bataille", "recherche_rentrer"});
        FOLLOW_UPS.put("attaquer", new String[]{"terminer_bataille", "recherche_rentrer"});
        FOLLOW_UPS.put("rentrer_village", new String[]{"combat"});
        FOLLOW_UPS.put("nuit/combat", new String[]{"nuit/trouver"});
        FOLLOW_UPS.put("nuit/trouver", new String[]{"barre"});
        FOLLOW_UPS.put("nuit/rentrer", new String[]{"nuit/combat"});
        WITNESSES.put("terminer_bataille", "suivant");
        WITNESSES.put("suivant", "terminer_bataille");
    }

    private static final Map<String, Integer> trials = new HashMap<>();
    static final List<String> relearned = new ArrayList<>();

    private static File dataFile() { return new File(Config.templates(), "reparations.json"); }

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

    /** Version du jeu à la dernière attaque réussie ("" : jamais notée). */
    static String checkedVersion() { return read().optString("jeu", ""); }

    static void noteVersion(String version) {
        JSONObject d = read();
        try {
            d.put("jeu", version);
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

    /** Refait l'image d'un bouton d'après l'écran ; l'ancienne est gardée dans templates/anciens/. */
    private static void learn(Found c, Screen screen, String proof) {
        File f = new File(Config.templates(), c.name + ".png");
        File previous = new File(new File(Config.templates(), "anciens"), c.name + ".png");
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
            JSONObject buttons = d.optJSONObject("boutons");
            if (buttons == null) {
                buttons = new JSONObject();
                d.put("boutons", buttons);
            }
            JSONObject v = new JSONObject();
            v.put("date", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()));
            v.put("ressemblance", Math.round(c.score * 100) / 100.0);
            v.put("preuve", proof);
            buttons.put(c.name, v);
        } catch (JSONException ignored) {
        }
        writeOut(d);
        BotLog.log("  button '" + c.name + "' relearned automatically: it only looked "
                + Math.round(c.score * 100) + " % like its image (" + proof + ")");
    }

    /** Cherche parmi `noms` un bouton qui a changé d'allure sans changer de place et refait son
     *  image, une fois sûr que c'est bien lui : l'écran qu'il ouvre arrive après l'avoir touché
     *  (SUITES), ou son voisin habituel est à l'écran (TEMOINS). Ne touche rien tant qu'un bouton
     *  connu est affiché, ni si `toucher` est faux. Renvoie le nom du bouton réappris, sinon null. */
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
        if (!frozen(screen, phone.capture(), c.box)) return null;     // une animation, pas un bouton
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
            if (Templates.locate(e, c.name) != null) return null;  // reconnu maintenant : il était juste caché
            for (String n : FOLLOW_UPS.get(c.name)) {
                boolean la = n.equals("barre") ? BuilderBase.readBar(e).valid() : Templates.locate(e, n) != null;
                if (la) {
                    learn(c, screen, "tapping it did open '" + n + "'");
                    return c.name;
                }
            }
            if (Phone.now() - begin > 6 && frozen(screen, e, c.box)) break;   // le toucher n'a rien fait
        }
        BotLog.log("  the expected screen didn't appear: keeping the old image of '" + c.name + "'");
        return null;
    }
}
