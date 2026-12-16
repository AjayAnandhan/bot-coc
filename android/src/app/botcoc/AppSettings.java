package app.botcoc;

import android.content.Context;
import android.content.SharedPreferences;

/** Réglages de l'appli (mêmes valeurs par défaut que l'appli du PC). */
final class AppSettings {
    private AppSettings() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }
}
