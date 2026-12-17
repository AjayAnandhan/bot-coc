package app.botcoc;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/** Launching the bot from anywhere (app, adb command): turns on the accessibility service if
 *  it is off (no prompt: permission granted through adb), waits for it to be ready, then opens the
 *  screen sharing (no prompt: lifetime authorization) and starts the bot. */
final class Startup {
    private Startup() {}

    static void launch(Context c, Bundle trial, Runnable finished) {
        Context app = c.getApplicationContext();
        if (!AccessRestorer.ensure(app)) {
            BotLog.log("The Bot CoC accessibility service is off and the app isn't allowed to turn it back on.");
            if (finished != null) finished.run();
            return;
        }
        new Thread(() -> {
            try {
                for (int k = 0; k < 60 && BotService.instance == null; k++) Thread.sleep(100);
                BotService s = BotService.instance;
                if (s == null) {
                    BotLog.log("The accessibility service won't start.");
                    return;
                }
                if (CaptureService.active()) {
                    Controller.launch(app, trial);
                } else {
                    Intent ci = new Intent(s, ConsentActivity.class).putExtra("launch", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (trial != null) ci.putExtra("trial", trial);
                    s.startActivity(ci);
                }
            } catch (InterruptedException ignored) {
            } finally {
                if (finished != null) finished.run();
            }
        }, "startup").start();
    }
}
