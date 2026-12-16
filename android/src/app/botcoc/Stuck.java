package app.botcoc;

/** L'écran attendu n'est pas venu : le cycle repart de zéro. */
final class Stuck extends RuntimeException {
    final transient Screen screen;

    Stuck(String message, Screen screen) {
        super(message);
        this.screen = screen;
    }

    Stuck(String message) { this(message, null); }
}
