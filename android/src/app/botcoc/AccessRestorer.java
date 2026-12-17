package app.botcoc;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.text.TextUtils;

/** The Bot CoC accessibility service: turned back on by itself if it was removed (the
 *  WRITE_SECURE_SETTINGS permission is granted through adb), without touching other apps' services. */
final class AccessRestorer {
    private AccessRestorer() {}

    static String me(Context c) { return new ComponentName(c, BotService.class).flattenToString(); }

    static boolean active(Context c) {
        String items = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(items)) return false;
        ComponentName me = new ComponentName(c, BotService.class);
        for (String s : items.split(":")) if (me.equals(ComponentName.unflattenFromString(s.trim()))) return true;
        return false;
    }

    /** true if the service is in the list (already, or added just now). */
    static boolean ensure(Context c) {
        if (active(c)) return true;
        if (c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return false;
        try {
            ContentResolver cr = c.getContentResolver();
            String cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String followUp = TextUtils.isEmpty(cur) ? me(c) : cur + ":" + me(c);
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, followUp);
            if (Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            }
            BotLog.log("Bot CoC accessibility service re-enabled.");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
