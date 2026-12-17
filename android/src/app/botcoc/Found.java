package app.botcoc;

/** A button found: center and box in screen pixels. */
final class Found {
    final String name;
    final int x, y;
    final int[] box;      // x, y, largeur, hauteur
    final double score;
    boolean valid = true;  // false: good score in gray, but different color or contrast

    Found(String name, int x, int y, int[] box, double score) {
        this.name = name;
        this.x = x;
        this.y = y;
        this.box = box;
        this.score = score;
    }

    int[] point() { return new int[]{x, y}; }
}
