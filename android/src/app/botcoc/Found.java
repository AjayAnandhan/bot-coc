package app.botcoc;

/** Un bouton trouvé : centre et boîte en pixels de l'écran. */
final class Found {
    final String name;
    final int x, y;
    final int[] box;      // x, y, largeur, hauteur
    final double score;
    boolean valid = true;  // false : bon score en gris, mais couleur ou contraste différents

    Found(String name, int x, int y, int[] box, double score) {
        this.name = name;
        this.x = x;
        this.y = y;
        this.box = box;
        this.score = score;
    }

    int[] point() { return new int[]{x, y}; }
}
