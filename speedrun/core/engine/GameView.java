package speedrun.core.engine;

import java.util.List;

import speedrun.core.model.Tile;

/**
 * What the engine can see of the game. The script implements it over PureApi; tests use a fake.
 * Every method is read on the client thread, once or more per tick.
 */
public interface GameView {
    /** The game's tick counter. */
    long tick();

    /** Wall-clock milliseconds, for display. */
    long wallMs();

    int varbit(int id);

    int varp(int id);

    /** The player's real world tile (outside instances: the plain tile), or null. */
    Tile playerTile();

    /** Inventory quantity (stack size summed). */
    int itemCount(String name);

    int itemCount(int id);

    boolean equipped(String name);

    boolean equipped(int id);

    /** Bank quantity from the last time the bank was seen, or -1 when the bank was never seen. */
    int bankCount(String name);

    int bankCount(int id);

    boolean bankOpen();

    /** The tile of the nearest NPC named name, or null when none is loaded. */
    default Tile npcTile(String name) {
        return null;
    }

    /** The tick of the latest game message containing text (case-insensitive), or -1 when none was seen. */
    default long messageTick(String text) {
        return -1;
    }

    /** The open dialogue's text without tags, or "". */
    default String dialogueText() {
        return "";
    }

    /** A shop's interface is open. */
    default boolean shopOpen() {
        return false;
    }

    int runEnergy();

    boolean staminaActive();

    boolean moving();

    boolean animating();

    boolean inCutscene();

    boolean inCombat();

    boolean dialogueOpen();

    /** The title above an options screen ("Select an Option", or a prompt such as a quest start's), else "". */
    default String dialogueTitle() {
        return "";
    }

    /** Option texts while an options screen is open, else empty. */
    List<String> dialogueOptions();

    boolean widgetVisible(int group, int child);

    /** The walker is walking a path. */
    boolean walking();

    /** The walker's last state name: IDLE, WALKING, ARRIVED, NO_PATH, STUCK, CANCELLED. */
    String walkerState();

    /**
     * The walker's active path in short ("34 tiles: 3077,3259 > 3070,3262 > ..."), or null while it
     * has none: logged once per walk so a review shows where each walk went.
     */
    default String walkerPath() {
        return null;
    }

    /** Run is switched on. */
    boolean runEnabled();

    /** On a Quest Speedrunning world. */
    boolean speedrunWorld();
}
