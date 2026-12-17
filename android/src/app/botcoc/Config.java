package app.botcoc;

import java.io.File;

/** Bot settings: the same values as bot_coc.py on the PC. */
final class Config {
    private Config() {}

    static final String GAME = "com.supercell.clashofclans";

    static final double THRESHOLD = 0.80;            // minimum confidence to recognize a button
    static final double POPUP_THRESHOLD = 0.92;      // popups/*.png: tapped as soon as they are seen
    static final double DOWNSCALE = 0.5;         // search at half resolution
    static final double[] SCALES = {1.0, 0.95, 1.05, 0.9, 1.1, 0.85, 1.15, 0.8, 1.2, 0.75, 1.25, 0.7, 1.3};

    static final int DARK_WEIGHT = 120;
    static final int FOLLOWERS_MAX = 30;

    static final long PRESS_MS = 20;             // duration of a tap
    static final long GAP_MS = 22;             // pause entre deux touches
    static final int PINCHES = 2;
    static final long PINCH_MS = 140;

    static final double[] BAR = {0.80, 1.0};
    static final double SPELLS_AFTER = 2.5;
    /** Home village: seconds after the deployment before the heroes' abilities are used. */
    static final double HEROES_AFTER = 30.0;
    /** Builder Base: false = never use the troops' (camps') abilities; the machine's ability still fires when its gauge is full. */
    static final boolean BUILDER_ABILITIES_TROOPS = false;
    static final double SPELL_RADIUS = 3.5;
    static final double SPELL_MIN_DENSITY = 0.06;     // was 0.02: a group must really be moving
    static final int SPELL_MOVE_THRESHOLD = 8;           // grey-level change that counts as "moving"
    static final double SPELLS_PAUSE = 2.5;           // s between two waves of support spells
    static final double SPELLS_MAX = 60.0;            // s after the deployment while support spells are still looked after
    static final int BURST = 40;
    static final int EXTRA = 2;

    static final double[][] FIXED_UI = {
            {0.00, 0.00, 0.18, 0.30},     // available loot, player name
            {0.80, 0.00, 1.00, 0.24},     // ressources
            {0.42, 0.00, 0.58, 0.14},     // chrono
            {0.84, 0.48, 1.00, 0.80}};    // "Next", damage, speed button

    static final String[] REQUIRED = {"battle", "find_match", "end_battle", "next", "return_home"};

    static final double SPEED_AFTER = 30.0;
    static final double SPEED_MISSING = 130.0;
    static final double SPEED_PERIOD = 0.5;
    static final double SURRENDER_AFTER_MIN = 20.0;
    static final int STAR_THRESHOLD = 46;
    static final double STAR_BONUS = 15.0;

    // set by the app at every launch
    static long minTotalLoot = 2_200_000;
    static long minGold = -1, minElixir = -1, minDark = -1;     // -1: no minimum for this resource
    static double surrenderIfFrozen = 6.0;                      // 0 : jamais
    static int attacks = 0;                                  // 0: endless
    static double duration = 0;                                  // 0: no limit
    static String village = "auto";                           // auto, principal, ouvriers
    static boolean debug = false;

    static File root = new File("/data/local/tmp/botcoc");

    private static boolean opencv = false;

    /** Loads OpenCV (once). */
    static synchronized void opencv() {
        if (opencv) return;
        System.loadLibrary("opencv_java4");
        opencv = true;
    }

    static File templates() { return new File(root, "templates"); }

    static File debugFolder() { return new File(root, "debug"); }
}
