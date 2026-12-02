package speedrun.core.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A typed view over a JSON parameter map, shared by {@link Action} and {@link Condition}. */
public abstract class Params {
    public final Map<String, Object> params = new LinkedHashMap<>();

    public boolean has(String key) {
        return params.get(key) != null;
    }

    public String str(String key) {
        Object v = params.get(key);
        return v == null ? null : String.valueOf(v);
    }

    public Integer integer(String key) {
        Object v = params.get(key);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try {
                return Integer.parseInt(((String) v).trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    public int integer(String key, int def) {
        Integer v = integer(key);
        return v == null ? def : v;
    }

    public boolean bool(String key, boolean def) {
        Object v = params.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return Boolean.parseBoolean((String) v);
        return def;
    }

    public List<String> strings(String key) {
        Object v = params.get(key);
        List<String> out = new ArrayList<>();
        if (v instanceof List) {
            for (Object o : (List<?>) v) out.add(String.valueOf(o));
        } else if (v != null) {
            out.add(String.valueOf(v));
        }
        return out;
    }

    /** {"tile": [x, y, plane]}, {"tile": "x,y,p"} or top-level x/y/plane keys. */
    public Tile tile() {
        Object t = params.get("tile");
        if (t instanceof List) {
            List<?> l = (List<?>) t;
            if (l.size() >= 2 && l.get(0) instanceof Number && l.get(1) instanceof Number) {
                int plane = l.size() > 2 && l.get(2) instanceof Number ? ((Number) l.get(2)).intValue() : 0;
                return new Tile(((Number) l.get(0)).intValue(), ((Number) l.get(1)).intValue(), plane);
            }
            return null;
        }
        if (t instanceof String) return Tile.parse((String) t);
        Integer x = integer("x");
        Integer y = integer("y");
        if (x != null && y != null) return new Tile(x, y, integer("plane", 0));
        return null;
    }

    public void setTile(Tile tile) {
        List<Object> l = new ArrayList<>();
        l.add((long) tile.x);
        l.add((long) tile.y);
        l.add((long) tile.plane);
        params.put("tile", l);
    }

    /** "name" (or "id" when no name) for logs. */
    public String target() {
        if (has("name")) return str("name");
        if (has("id")) return "#" + str("id");
        if (has("shop")) return str("shop"); // BUY: status lines name the shopkeeper
        return "";
    }
}
