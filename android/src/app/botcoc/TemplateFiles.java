package app.botcoc;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.zip.CRC32;

/** Copie les modèles du bot (templates/ du PC, dans l'appli) vers les fichiers de l'appli, sans
 *  écraser ce que le bot a appris sur le téléphone (bords de la carte, place des boutons). À
 *  chaque nouvelle version de l'appli, les modèles que l'appli apporte changés sont remplacés :
 *  sinon un bouton refait sur le PC n'arriverait jamais sur le téléphone. Un modèle que l'appli
 *  n'a pas changé reste tel qu'il est sur le téléphone, même si le bot l'a réappris tout seul. */
final class TemplateFiles {
    private TemplateFiles() {}

    private static final List<String> LEARNED = Arrays.asList("boutons.json", "carte.json");

    static synchronized void install(Context c) {
        Config.root = c.getExternalFilesDir(null);
        AssetManager am = c.getAssets();
        File mark = new File(Config.templates(), ".version");
        File tracked = new File(Config.templates(), ".installes");
        String version = version(c);
        boolean newer = !version.equals(read(mark));
        Properties installed = new Properties();        // empreinte de chaque modèle de l'appli déjà copié
        try (InputStream in = new FileInputStream(tracked)) {
            installed.load(in);
        } catch (IOException ignored) {
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(am.open("liste.txt"), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) {
                l = l.trim();
                if (l.startsWith("./")) l = l.substring(2);
                if (l.isEmpty()) continue;
                File f = new File(Config.templates(), l);
                if (f.exists() && (!newer || LEARNED.contains(l))) continue;
                byte[] content = asset(am, "templates/" + l);
                CRC32 crc = new CRC32();
                crc.update(content);
                String fingerprint = content.length + "-" + crc.getValue();
                boolean unchanged = fingerprint.equals(installed.getProperty(l));
                installed.setProperty(l, fingerprint);
                if (f.exists() && (unchanged || Arrays.equals(content, Files.readAllBytes(f.toPath())))) continue;
                f.getParentFile().mkdirs();
                Files.write(f.toPath(), content);
            }
            if (newer) {
                Files.write(mark.toPath(), version.getBytes(StandardCharsets.UTF_8));
                try (OutputStream out = new FileOutputStream(tracked)) {
                    installed.store(out, null);
                }
            }
        } catch (IOException e) {
            BotLog.log("Bot templates unreadable: " + e.getMessage());
        }
        Config.debugFolder().mkdirs();
    }

    private static String version(Context c) {
        try {
            return String.valueOf(c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode());
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    private static String read(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static byte[] asset(AssetManager am, String name) throws IOException {
        try (InputStream in = am.open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toByteArray();
        }
    }
}
