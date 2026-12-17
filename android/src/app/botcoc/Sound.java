package app.botcoc;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;

/** Game sound muted while the bot plays ("media" volume muted), restored as soon as it stops,
 *  pauses or the game is hidden. A volume you had already muted is never restored.
 *  The mark in the settings is used after a crash: the service restores the sound when it comes back. */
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

    /** At service start: the sound had stayed muted (crash, service removed). */
    static synchronized void resume(Context c) {
        if (!AppSettings.prefs(c).getBoolean("soundMuted", false)) return;
        cutOff = true;
        cutOut(c, false);
    }
}
