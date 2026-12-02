package speedrun.core.engine;

import speedrun.core.model.Action;

/** What the engine can do in the game. The script implements it over PureApi. */
public interface ActionPort {

    enum Result {
        /** The click/action was sent; check the game on a later tick. */
        SENT,
        /** The target is far: a walk toward it started. Perform the action again once it ends. */
        WALKING,
        /** Nothing to do: the action's effect already holds (e.g. run already on). */
        DONE,  // for SPEEDRUN_SETUP / SPEEDRUN_RESET: the final click ("Set Up Speedrun" / "Yes, and reset it.") was sent
        /**
         * An interaction that opens something (a shop) was clicked and the game is getting there:
         * perform again once idle. Unlike WALKING it doesn't use up the step's walks.
         */
        PENDING,
        /** The target (NPC, object, item, widget) wasn't found. */
        NOT_FOUND,
        /** The action could not be sent. */
        FAILED
    }

    Result perform(Action action);

    /**
     * The action's target can be clicked from here now (an NPC or shop owner loaded and reachable, an
     * object in reach): the engine then cuts the walk toward it short and acts mid-walk. Default: never.
     */
    default boolean ready(Action action) {
        return false;
    }

    /** Clicks "Click here to continue" (the spacebar skip). */
    boolean continueDialogue();

    boolean chooseOption(String text);

    /**
     * Picks the option and, in the same tick, walk-clicks toward tile (falls back to the answer alone).
     * Default: the answer alone.
     */
    default boolean chooseOptionAndMove(String text, speedrun.core.model.Tile tile) {
        return chooseOption(text);
    }

    /**
     * Uses item on NPC target and continues the dialogue (spacebar) in the same tick; false when they
     * didn't fit (nothing sent). Default: false.
     */
    default boolean continueAndUse(String item, String target) {
        return false;
    }

    /** 1-based option index. */
    boolean chooseOption(int index);

    void cancelWalk();
}
