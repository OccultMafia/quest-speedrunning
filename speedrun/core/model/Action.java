package speedrun.core.model;

/** One atomic automation action: a type plus its parameters (see {@link ActionType}). */
public final class Action extends Params {
    public ActionType type;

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
