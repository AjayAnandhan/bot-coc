package fr.glime.botcoc;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;

/** Export / import of the flows as ONE .json file. The button images used by the steps travel inside the
 *  file (base64), so a backup restores everything on another phone. Plain files and org.json only. */
final class FlowBackup {
    private FlowBackup() {}

    static final String FORMAT = "botcoc-flows";
    static final int VERSION = 1;
    private static final long MAX_IMAGE = 8L * 1024 * 1024;

    /** The whole backup as text: every flow plus the images they use. */
    static String export(FlowStore s, File images) throws JSONException, IOException {
        JSONArray flows;
        synchronized (s) {
            flows = FlowStore.copy(s.flows());
        }
        JSONObject assets = new JSONObject();
        for (int i = 0; i < flows.length(); i++) {
            JSONArray steps = flows.getJSONObject(i).optJSONArray("steps");
            for (int k = 0; steps != null && k < steps.length(); k++) {
                JSONObject im = steps.getJSONObject(k).optJSONObject("image");
                if (im == null || !"file".equals(im.optString("kind"))) continue;
                String name = new File(im.optString("ref")).getName();
                File f = new File(images, name);
                if (!safeName(name) || assets.has(name) || !f.isFile() || f.length() > MAX_IMAGE) continue;
                assets.put(name, Base64.getEncoder().encodeToString(Files.readAllBytes(f.toPath())));
            }
        }
        JSONObject root = new JSONObject();
        root.put("format", FORMAT);
        root.put("version", VERSION);
        root.put("exported", System.currentTimeMillis());
        root.put("flows", flows);
        root.put("assets", assets);
        return root.toString(1);
    }

    /** Reads and checks a backup; throws JSONException with a readable message if it is not one. */
    static JSONObject parse(String text) throws JSONException {
        JSONObject root = new JSONObject(text);
        if (!FORMAT.equals(root.optString("format"))) throw new JSONException("this is not a Bot CoC flows file");
        if (root.optInt("version", 0) > VERSION) throw new JSONException("this file comes from a newer version of the app");
        JSONArray flows = root.optJSONArray("flows");
        if (flows == null || flows.length() == 0) throw new JSONException("the file has no flows");
        return root;
    }

    /** Puts the backup into the store: a flow with the same id replaces the one you have, the others are
     *  added. Returns how many flows were imported. */
    static int apply(FlowStore s, JSONObject backup, File images) throws JSONException, IOException {
        JSONObject assets = backup.optJSONObject("assets");
        if (assets != null) {
            images.mkdirs();
            JSONArray names = assets.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String name = names.getString(i);
                if (!safeName(name)) continue;
                byte[] data;
                try {
                    data = Base64.getDecoder().decode(assets.getString(name));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (data.length == 0 || data.length > MAX_IMAGE) continue;
                Files.write(new File(images, name).toPath(), data);
            }
        }
        return s.importFlows(backup.getJSONArray("flows"));
    }

    private static boolean safeName(String n) {
        return n != null && n.matches("[A-Za-z0-9_.\\-]{1,160}") && !n.contains("..") && !n.startsWith(".");
    }
}
