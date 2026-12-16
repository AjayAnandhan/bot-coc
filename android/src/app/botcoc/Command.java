package app.botcoc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Commandes depuis le PC (adb, réservées au shell par la permission DUMP) :
 *  am broadcast -n fr.glime.botcoc/.Commande -a fr.glime.botcoc.LANCER [--ei attaques 1 --ez debug true]
 *  … ARRETER, CAPTURE (enregistre l'écran vu par le bot dans debug/). */
public final class Command extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (a == null) return;
        switch (a) {
            case "app.botcoc.STOP":
                Controller.halt();
                break;
            case "app.botcoc.LAUNCH":
                if (CaptureService.active() && BotService.instance != null) {
                    Controller.launch(c, i.getExtras());
                } else {
                    PendingResult waiting = goAsync();
                    Startup.launch(c, i.getExtras(), waiting::finish);
                }
                break;
            case "app.botcoc.LIGHT":
                if (BotService.instance != null) BotService.instance.lightTrial(i.getIntExtra("ms", 3000));
                break;
            case "app.botcoc.CAPTURE":
                PendingResult r = goAsync();
                new Thread(() -> {
                    CaptureService s = CaptureService.instance;
                    try {
                        Img img = s != null ? s.image(500) : null;
                        if (img == null) {
                            BotLog.log("Capture: no image (screen sharing closed?)");
                        } else {
                            BotLog.log("Capture: " + Battle.saveImage(img, "screen") + " (" + img.w + "×" + img.h + ")");
                        }
                    } finally {
                        if (s != null && !Controller.running()) s.standby(true);
                        r.finish();
                    }
                }).start();
                break;
            default:
        }
    }
}
