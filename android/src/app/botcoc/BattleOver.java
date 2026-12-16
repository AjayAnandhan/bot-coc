package app.botcoc;

/** Le bouton rouge a disparu : on ne touche plus rien. */
final class BattleOver extends RuntimeException {
    BattleOver() { super("end of battle"); }
}
