package app.botcoc;

/** The expected screen did not come: the cycle starts over. */
final class Stuck extends RuntimeException {
    final transient Screen screen;

    Stuck(String message, Screen screen) {
        super(message);
        this.screen = screen;
    }

    Stuck(String message) { this(message, null); }
}
