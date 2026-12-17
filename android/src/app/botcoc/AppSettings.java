package app.botcoc;

import android.content.Context;
import android.content.SharedPreferences;

/** App settings (same default values as the PC app). */
final class AppSettings {
    private AppSettings() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }
}
