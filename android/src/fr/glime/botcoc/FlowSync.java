package fr.glime.botcoc;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** The buttons of the built-in attack flows. A button image changed on a step of a built-in flow becomes the
 *  file the attack loop looks for (templates/KEY.png, the original kept as KEY.orig.png); a step put back to
 *  its original gets it back. Plain files and org.json only: tested on a plain JVM. */
final class FlowSync {
    private FlowSync() {}

    /** Applies the buttons; returns what it did (log lines) and fills `changed` with the keys whose file changed. */
    static List<String> apply(JSONArray flows, File images, File templates, Set<String> changed) {
        List<String> log = new ArrayList<>();
        for (int i = 0; flows != null && i < flows.length(); i++) {
            JSONObject f = flows.optJSONObject(i);
            JSONArray steps = f == null || !f.optBoolean("builtin") ? null : f.optJSONArray("steps");
            for (int k = 0; steps != null && k < steps.length(); k++) {
                JSONObject s = steps.optJSONObject(k);
                String key = s == null ? "" : s.optString("key");
                if (key.isEmpty() || key.contains("..")) continue;
                JSONObject im = s.optJSONObject("image");
                File dest = new File(templates, key + ".png"), backup = new File(templates, key + ".orig.png");
                try {
                    if (im != null && im.optString("kind").equals("file")) {
                        File src = new File(images, new File(im.optString("ref")).getName());
                        if (!src.isFile()) {
                            log.add("button image of \"" + key + "\" not found: " + src.getName());
                            continue;
                        }
                        if (dest.isFile() && !backup.exists()) Files.copy(dest.toPath(), backup.toPath());
                        if (!dest.isFile() || !same(src, dest)) {
                            if (dest.getParentFile() != null) dest.getParentFile().mkdirs();
                            Files.copy(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
                            changed.add(key);
                            log.add("button \"" + key + "\" now uses " + src.getName());
                        }
                    } else if (backup.exists()) {
                        Files.copy(backup.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        backup.delete();
                        changed.add(key);
                        log.add("button \"" + key + "\" back to the original image");
                    }
                } catch (IOException e) {
                    log.add("button \"" + key + "\": " + e.getMessage());
                }
            }
        }
        return log;
    }

    private static boolean same(File a, File b) throws IOException {
        return a.length() == b.length() && java.util.Arrays.equals(Files.readAllBytes(a.toPath()), Files.readAllBytes(b.toPath()));
    }
}
