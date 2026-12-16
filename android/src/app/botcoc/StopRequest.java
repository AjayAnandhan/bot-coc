package app.botcoc;

/** Arrêt demandé (bouton, notification, volume bas) : remonte jusqu'à la boucle. */
final class StopRequest extends RuntimeException {
    StopRequest() { super("stop requested"); }
}
