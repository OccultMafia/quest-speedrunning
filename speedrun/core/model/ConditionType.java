package speedrun.core.model;

/** State assertions used in step preconditions, verification and skip rules. */
public enum ConditionType {
    /** Varbit "id" compared with "value" by "op" (==, !=, >=, <=, >, <; default ==). */
    VARBIT("id", "value"),
    /** Varp "id" compared with "value" by "op". */
    VARP("id", "value"),
    /** Player within "radius" (default 0) of "tile" on its plane. */
    AT_TILE("tile"),
    /** Player inside the rectangle "x1".."x2" by "y1".."y2" (inclusive) on "plane" (default 0): one room of a puzzle. */
    AREA("x1", "y1", "x2", "y2"),
    /** Player in 64x64 region "region". */
    IN_REGION("region"),
    /** Player on "plane". */
    PLANE("plane"),
    /** Inventory holds "name|id" with quantity "op" "quantity" (default >= 1). */
    HAS_ITEM("name|id"),
    /** Inventory holds none of "name|id". */
    NOT_HAS_ITEM("name|id"),
    /** "name|id" is worn. */
    EQUIPPED("name|id"),
    /** Inventory, worn or (cached) bank holds "name|id" x "quantity". For setup checks. */
    OWNS_ITEM("name|id"),
    /** Run energy (0-100) "op" "value". */
    RUN_ENERGY("value"),
    /** Stamina effect active ("value" true, default) or not. */
    STAMINA(),
    /** A dialogue is open ("value" true, default) or not. */
    DIALOGUE_OPEN(),
    /** The open dialogue offers an option containing "text". */
    DIALOGUE_HAS_OPTION("text"),
    /** Widget "group"/"child" visible. */
    WIDGET_VISIBLE("group", "child"),
    /** Player idle: not moving or animating ("value" true, default). */
    IDLE(),
    /** In a cutscene ("value" true, default). */
    IN_CUTSCENE(),
    /** In combat ("value" true, default). */
    IN_COMBAT(),
    /**
     * NPC "name" stands right beside the player: north, south, east or west (not diagonal, which makes
     * a Talk-to step first). With "distance" n, any tile within n instead.
     */
    NPC_NEAR("name"),
    /**
     * A game message containing "text" (case-insensitive, tags stripped) arrived in the last "within"
     * ticks (default 10): for an effect the game keeps no var for, e.g. the piranhas dying.
     */
    CHAT("text"),
    /** The open dialogue's text contains "text" (case-insensitive): act on one exact line. */
    DIALOGUE_TEXT("text");

    private final String[] required;

    ConditionType(String... required) {
        this.required = required;
    }

    public String[] required() {
        return required.clone();
    }

    public static ConditionType parse(String s) {
        if (s == null) return null;
        try {
            return valueOf(s.trim().toUpperCase().replace('-', '_').replace(' ', '_'));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
