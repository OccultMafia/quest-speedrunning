package speedrun.core.model;

/** An item (or teleport item) the run needs before the clock starts. */
public final class ItemRequirement {
    public String name;
    public Integer id;
    public int quantity = 1;
    /** "inventory" (must be carried at start), "equipped", or "owned" (bank is fine). */
    public String where = "inventory";
    /** "item" or "teleport", for the checklist's icon. */
    public String kind = "item";
    public String note;

    public ItemRequirement() {
    }

    public ItemRequirement(String name, int quantity, String where) {
        this.name = name;
        this.quantity = quantity;
        this.where = where;
    }

    /** The condition that tells whether this requirement is met. */
    public Condition condition() {
        ConditionType t;
        switch (where == null ? "inventory" : where) {
            case "equipped": t = ConditionType.EQUIPPED; break;
            case "owned": t = ConditionType.OWNS_ITEM; break;
            default: t = ConditionType.HAS_ITEM;
        }
        Condition c = new Condition(t);
        if (name != null) c.params.put("name", name);
        if (id != null) c.params.put("id", (long) id);
        c.params.put("quantity", (long) quantity);
        c.params.put("op", ">=");
        return c;
    }
}
