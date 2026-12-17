package app.botcoc;

/** Stop requested (button, notification, volume down): goes back up to the loop. */
final class StopRequest extends RuntimeException {
    StopRequest() { super("stop requested"); }
}
