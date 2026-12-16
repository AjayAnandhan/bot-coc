package app.botcoc;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

/** Demande « Partager l'écran avec Bot CoC ? », puis démarre le partage (et le bot). */
public final class ConsentActivity extends Activity {
    private boolean launch;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        launch = getIntent().getBooleanExtra("launch", false);
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        startActivityForResult(mpm.createScreenCaptureIntent(), 1);
    }

    @Override
    protected void onActivityResult(int query, int result, Intent data) {
        if (result == RESULT_OK && data != null) {
            Intent i = new Intent(this, CaptureService.class).setAction(CaptureService.START)
                    .putExtra("code", result).putExtra("data", data).putExtra("launch", launch);
            android.os.Bundle trial = getIntent().getBundleExtra("trial");
            if (trial != null) i.putExtra("trial", trial);
            startForegroundService(i);
        }
        finish();
    }
}
