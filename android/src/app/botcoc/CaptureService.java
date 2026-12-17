package app.botcoc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.view.WindowManager;

import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

/** Screen sharing: a fresh image of the screen on demand, at half size (1170×540).
 *  As long as nobody asks for an image, the sharing copies nothing. */
public final class CaptureService extends Service {
    static final String START = "app.botcoc.START";
    static final String STOP = "app.botcoc.STOP";
    static final String CLOSE = "app.botcoc.CLOSE";
    private static final String CHANNEL = "bot";
    private static final String CHANNEL_END = "end";
    private static final int NOTIF = 1, NOTIF_END = 2;

    static volatile CaptureService instance;

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread thread;
    private Handler handler;
    private final Object lock = new Object();
    private long images = 0;
    private int widthPx, heightPx;
    private boolean asleep = false;
    private Img last;
    private long requests = 0, wakeups = 0, totalWaiting = 0;
    private final Controller.Listener listener = this::updateNotification;
    private Controller.State previousState = Controller.State.STOPPED;

    static boolean active() {
        CaptureService s = instance;
        return s != null && s.display != null;
    }

    /** Real size of the screen, in landscape. */
    static int[] screenSize(Context c) {
        WindowManager wm = c.getSystemService(WindowManager.class);
        android.graphics.Rect b = wm.getMaximumWindowMetrics().getBounds();
        return new int[]{Math.max(b.width(), b.height()), Math.min(b.width(), b.height())};
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        Config.opencv();
        TemplateFiles.install(this);
        AccessRestorer.ensure(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Bot running", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_END, "Bot finished", NotificationManager.IMPORTANCE_DEFAULT));
        thread = new HandlerThread("capture");
        thread.start();
        handler = new Handler(thread.getLooper());
        Controller.listenTo(listener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (STOP.equals(action)) {
            Controller.halt();
            return START_NOT_STICKY;
        }
        if (CLOSE.equals(action)) {
            Controller.halt();
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIF, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        if (START.equals(action) && display == null) {
            int code = intent.getIntExtra("code", 0);
            Intent data = intent.getParcelableExtra("data", Intent.class);
            if (!startUp(code, data)) {
                BotLog.log("Screen sharing refused.");
                stopSelf();
                return START_NOT_STICKY;
            }
            instance = this;
            if (!intent.getBooleanExtra("launch", false)) standby(true);
        }
        if (intent != null && intent.getBooleanExtra("launch", false) && display != null) {
            Controller.launch(this, intent.getBundleExtra("trial"));
        }
        return START_NOT_STICKY;
    }

    private boolean startUp(int code, Intent data) {
        if (data == null) return false;
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        projection = mpm.getMediaProjection(code, data);
        if (projection == null) return false;
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                BotLog.log("Screen sharing stopped.");
                Controller.halt();
                dismiss();
                stopSelf();
            }
        }, handler);
        int[] t = screenSize(this);
        widthPx = t[0] / 2;
        heightPx = t[1] / 2;
        reader = ImageReader.newInstance(widthPx, heightPx, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(r -> {
            synchronized (lock) {
                images++;
                lock.notifyAll();
            }
        }, handler);
        display = projection.createVirtualDisplay("botcoc", widthPx, heightPx, 225,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, handler);
        return display != null;
    }

    /** An image that arrived after the call (older ones are dropped), in half-size BGR; null if
     *  nothing arrives within `delayMs` (screen off, sharing cut). If the screen does not change, the
     *  last image is still the right one. */
    /** Bot stopped: no image is produced anymore (no computation or wake-up); the next
     *  image request turns the sharing back on. */
    void standby(boolean yes) {
        synchronized (lock) {
            if (display == null || reader == null || yes == asleep) return;
            display.setSurface(yes ? null : reader.getSurface());
            asleep = yes;
        }
    }

    String summary() {
        synchronized (lock) {
            return requests == 0 ? "no image" : String.format(java.util.Locale.US,
                    "%d images, average wait %.0f ms, %d wake-ups", requests, (double) totalWaiting / requests, wakeups);
        }
    }

    Img image(long delayMs) {
        long t0 = System.currentTimeMillis();
        try {
            return awaitImage(delayMs);
        } finally {
            synchronized (lock) {
                requests++;
                totalWaiting += System.currentTimeMillis() - t0;
            }
        }
    }

    private Img awaitImage(long delayMs) {
        synchronized (lock) {
            if (reader == null) return null;
            if (asleep) {
                display.setSurface(reader.getSurface());
                asleep = false;
                wakeups++;
                delayMs = Math.max(delayMs, 600);
            }
            Image keeps = null;
            try {
                while (true) {
                    Image im;
                    try {
                        im = reader.acquireNextImage();
                    } catch (IllegalStateException e) {
                        break;
                    }
                    if (im == null) break;
                    if (keeps != null) keeps.close();
                    keeps = im;
                }
                long cameraViews = images;
                long end = System.currentTimeMillis() + delayMs;
                Image fresh = null;
                while (System.currentTimeMillis() < end) {
                    try {
                        lock.wait(Math.max(1, end - System.currentTimeMillis()));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new StopRequest();
                    }
                    if (images != cameraViews) {
                        try {
                            fresh = reader.acquireLatestImage();
                        } catch (IllegalStateException e) {
                            fresh = null;
                        }
                        if (fresh != null) break;
                    }
                }
                Image chosen = fresh != null ? fresh : keeps;
                if (chosen == null) return last;      // nothing new: the screen has not changed
                try {
                    last = convert(chosen);
                    return last;
                } finally {
                    if (fresh != null) fresh.close();
                }
            } finally {
                if (keeps != null) keeps.close();
            }
        }
    }

    private static Img convert(Image im) {
        Image.Plane gridMap = im.getPlanes()[0];
        int w = im.getWidth(), h = im.getHeight();
        Mat rgba = new Mat(h, w, CvType.CV_8UC4, gridMap.getBuffer(), gridMap.getRowStride());
        Mat bgr = new Mat();
        try {
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR);
            return Img.de(bgr);
        } finally {
            rgba.release();
            bgr.release();
        }
    }

    private void dismiss() {
        synchronized (lock) {
            if (display != null) display.release();
            display = null;
            if (reader != null) reader.close();
            reader = null;
            last = null;
        }
        if (projection != null) {
            MediaProjection p = projection;
            projection = null;
            try { p.stop(); } catch (RuntimeException ignored) {}
        }
    }

    @Override
    public void onDestroy() {
        Controller.forget(listener);
        Controller.halt();
        dismiss();
        instance = null;
        thread.quitSafely();
        super.onDestroy();
    }

    // ── notifications ──

    private PendingIntent action(String action) {
        Intent i = new Intent(this, CaptureService.class).setAction(action);
        return PendingIntent.getService(this, action.hashCode(), i, PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification() {
        boolean on = Controller.running();
        String title = on ? "Bot CoC: attack " + Controller.attack + (Controller.total > 0 ? " / " + Controller.total : "") : "Bot CoC ready";
        String text = on ? Controller.followers + " Next · " + Controller.stalls + " block" + (Controller.stalls > 1 ? "s" : "")
                : "Screen sharing open: start the bot from the floating pill";
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.icon)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE));
        if (on) {
            b.addAction(new Notification.Action.Builder(null, "Stop", action(STOP)).build());
        } else {
            b.addAction(new Notification.Action.Builder(null, "Close", action(CLOSE)).build());
        }
        return b.build();
    }

    private void updateNotification() {
        if (!Controller.running()) standby(true);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (instance == this) nm.notify(NOTIF, notification());
        Controller.State e = Controller.state;
        if (e == Controller.State.STOPPED && previousState != Controller.State.STOPPED && Controller.lastEnd != null) {
            Notification end = new Notification.Builder(this, CHANNEL_END)
                    .setSmallIcon(R.drawable.icon)
                    .setContentTitle("Bot CoC stopped")
                    .setContentText(Controller.lastEnd)
                    .setStyle(new Notification.BigTextStyle().bigText(Controller.lastEnd))
                    .setAutoCancel(true)
                    .build();
            nm.notify(NOTIF_END, end);
        }
        previousState = e;
    }
}
