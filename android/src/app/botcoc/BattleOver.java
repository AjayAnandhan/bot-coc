package app.botcoc;

/** The red button is gone: nothing is touched anymore. */
final class BattleOver extends RuntimeException {
    BattleOver() { super("end of battle"); }
}
