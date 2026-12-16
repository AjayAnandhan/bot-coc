package app.botcoc;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;

/** Son du jeu coupé pendant que le bot joue (volume « média » muet), remis dès qu'il s'arrête,
 *  se met en pause ou que le jeu est caché. Un volume que tu avais déjà coupé n'est jamais remis.
 *  La marque dans les réglages sert après un plantage : le service remet le son en revenant. */
final class Sound {
    private Sound() {}

    private static boolean cutOff = false;

    static synchronized void cutOut(Context c, boolean yes) {
        if (yes == cutOff) return;
        AudioManager am = c.getSystemService(AudioManager.class);
        SharedPreferences p = AppSettings.prefs(c);
        try {
            if (yes) {
                if (am.isStreamMute(AudioManager.STREAM_MUSIC)) return;
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
                p.edit().putBoolean("soundMuted", true).apply();
            } else {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
                p.edit().remove("soundMuted").apply();
            }
            cutOff = yes;
        } catch (RuntimeException e) {
            BotLog.log("Sound: " + e.getMessage());
        }
    }

    /** Au démarrage du service : le son était resté coupé (plantage, service retiré). */
    static synchronized void resume(Context c) {
        if (!AppSettings.prefs(c).getBoolean("soundMuted", false)) return;
        cutOff = true;
        cutOut(c, false);
    }
}
