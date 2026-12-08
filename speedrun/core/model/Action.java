package speedrun.core.model;

/** One atomic automation action: a type plus its parameters (see {@link ActionType}). */
public final class Action extends Params {
    /** Targets with a "tile" are walked to first when the player is further than "near" tiles (this default). */
    public static final int DEFAULT_NEAR = 12;

    public ActionType type;

    /**
     * A non-walk action that starts with a walk toward its "tile" (the player is further than
     * "near" from it), so the last step's finished animation needn't hold it.
     */
    public boolean walksFirst(Tile player) {
        if (type == null || type.isWalk()) return false;
        Tile t = tile();
        if (t == null || player == null) return false;
        // Another floor (Oddenstein two floors up from the rubber tube): the walker gets there first.
        if (player.plane != t.plane) return true;
        return player.distanceTo(t) > integer("near", DEFAULT_NEAR);
    }

    public Action() {
    }

    public Action(ActionType type) {
        this.type = type;
    }

    public static Action of(ActionType type, Object... keyValues) {
        Action a = new Action(type);
        for (int k = 0; k + 1 < keyValues.length; k += 2) {
            a.params.put(String.valueOf(keyValues[k]), keyValues[k + 1]);
        }
        return a;
    }

    public Action with(String key, Object value) {
        params.put(key, value);
        return this;
    }

    public String describe() {
        StringBuilder b = new StringBuilder(type == null ? "?" : type.name());
        String opt = str("option");
        String item = str("item");
        String target = has("target") ? str("target") : target();
        if (item != null) b.append(' ').append(item);
        if (opt != null) b.append(' ').append(opt);
        if (target != null && !target.isEmpty()) b.append(item != null ? " -> " : " ").append(target);
        Tile t = tile();
        if (t != null) b.append(" @").append(t);
        if (type == ActionType.WAIT_TICKS) b.append(' ').append(integer("ticks", 0)).append('t');
        return b.toString();
    }
}
