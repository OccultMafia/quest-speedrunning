package speedrun.core.model;

/** One state assertion: a type plus its parameters (see {@link ConditionType}). */
public final class Condition extends Params {
    public ConditionType type;

    public Condition() {
    }

    public Condition(ConditionType type) {
        this.type = type;
    }

    public static Condition of(ConditionType type, Object... keyValues) {
        Condition c = new Condition(type);
        for (int k = 0; k + 1 < keyValues.length; k += 2) {
            c.params.put(String.valueOf(keyValues[k]), keyValues[k + 1]);
        }
        return c;
    }

    public String op() {
        String op = str("op");
        return op == null ? "==" : op.trim();
    }

    /** Compares an actual value with "value" by "op". */
    public boolean compare(long actual, long expected) {
        switch (op()) {
            case "!=": return actual != expected;
            case ">=": return actual >= expected;
            case "<=": return actual <= expected;
            case ">": return actual > expected;
            case "<": return actual < expected;
            default: return actual == expected;
        }
    }

    public String describe() {
        StringBuilder b = new StringBuilder(type == null ? "?" : type.name());
        switch (type == null ? ConditionType.IDLE : type) {
            case VARBIT:
            case VARP:
                b.append(' ').append(str("id")).append(' ').append(op()).append(' ').append(str("value"));
                break;
            case AT_TILE:
                b.append(' ').append(tile()).append(" r").append(integer("radius", 0));
                break;
            case AREA:
                b.append(' ').append(str("x1")).append(',').append(str("y1")).append('-')
                        .append(str("x2")).append(',').append(str("y2"));
                break;
            case HAS_ITEM:
            case OWNS_ITEM:
                b.append(' ').append(target()).append(" x").append(integer("quantity", 1));
                break;
            case CHAT:
            case DIALOGUE_TEXT:
                b.append(" \"").append(str("text")).append('"');
                break;
            default:
                String t = target();
                if (!t.isEmpty()) b.append(' ').append(t);
                if (has("value")) b.append(' ').append(op()).append(' ').append(str("value"));
        }
        return b.toString();
    }
}
