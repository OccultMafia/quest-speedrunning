package speedrun.core.model;

/**
 * The atomic actions a step can perform. Each lists the parameter groups it needs: every group
 * must have at least one of its keys (e.g. {"name|id"} means a name or an id).
 */
public enum ActionType {
    /** Web-walk to "tile" (doors, stairs and transports handled by the walker). */
    WALK("tile"),
    /** Walk-click a nearby tile ("tile"), no web-walking. Same walker call, short range expected. */
    CLICK_TILE("tile"),
    /** Interact with an NPC: "name|id", "option" (default Talk-to), optional "tile" to walk near first. */
    NPC("name|id"),
    /** Interact with a game object or wall object (door): "name|id", "option", optional "tile". */
    OBJECT("name|id", "option"),
    /** Take a ground item: "name|id", optional "option" (default Take), optional "tile". */
    GROUND_ITEM("name|id"),
    /** Answer the open dialogue: "options" (texts, in preference order) or "index" (1-based), else continue. */
    DIALOGUE(),
    /** Click a widget by its action ("option"), optionally "name" for the widget's text/target. */
    WIDGET("option"),
    /** Inventory item action ("item", "option"), e.g. Read, Dig with a spade, Drink. */
    ITEM("item", "option"),
    /** Use "item" on inventory item "target". */
    ITEM_ON_ITEM("item", "target"),
    /** Use "item" on game object "target". */
    ITEM_ON_OBJECT("item", "target"),
    /** Use "item" on NPC "target". */
    ITEM_ON_NPC("item", "target"),
    /** Equip "item". */
    EQUIP("item"),
    /** Open the nearest bank. */
    BANK_OPEN(),
    /** Close the bank. */
    BANK_CLOSE(),
    /** Withdraw "item" x "quantity" (bank must be open). */
    BANK_WITHDRAW("item"),
    /** Deposit "item" (or everything when "item" is "*"). */
    BANK_DEPOSIT("item"),
    /**
     * Buy "item" x "quantity" (default 1) from a shop. When no shop is open, trades "shop" (the
     * owner's NPC name; walks near "tile" first) to open it.
     */
    BUY("item"),
    /** Cast spell "name" from the spellbook (e.g. "Lumbridge Home Teleport"). */
    SPELL("name"),
    /** Turn prayer "name" on ("on": true) or off. */
    PRAYER("name"),
    /** Select attack style "name" (AttackStyle constant, e.g. RAPID, ACCURATE) for the wielded weapon. */
    STYLE("name"),
    /** Turn run on ("on": true, default) or off. */
    RUN(),
    /** Turn auto-retaliate on ("on": true, default) or off (e.g. to grab an item past an aggressive monster). */
    RETALIATE(),
    /** Speedrun panel: "Set Up Speedrun" for the quest (one click per call). Engine-only. */
    SPEEDRUN_SETUP("quest"),
    /** Speedrun panel: "Abandon Speedrun", then "Yes, and reset it." (one click per call). Engine-only. */
    SPEEDRUN_RESET("quest"),
    /** Opens a side tab by name (Tabs.Tab constant, e.g. INVENTORY); DONE when it's already open. Engine-only. */
    TAB("name"),
    /** Do nothing for "ticks" ticks. */
    WAIT_TICKS("ticks"),
    /** Do nothing; the step completes when its verify conditions hold. */
    WAIT_UNTIL(),
    /** Not automatable (yet): the engine pauses until Manual Advance. Guide compiler fallback. */
    MANUAL();

    private final String[] required;

    ActionType(String... required) {
        this.required = required;
    }

    public String[] required() {
        return required.clone();
    }

    public boolean isWalk() {
        return this == WALK || this == CLICK_TILE;
    }

    public static ActionType parse(String s) {
        if (s == null) return null;
        try {
            return valueOf(s.trim().toUpperCase().replace('-', '_').replace(' ', '_'));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
