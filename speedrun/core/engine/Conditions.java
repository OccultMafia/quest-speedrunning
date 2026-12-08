package speedrun.core.engine;

import java.util.List;
import java.util.Locale;

import speedrun.core.model.Condition;
import speedrun.core.model.Tile;

/** Evaluates conditions against a {@link GameView}. */
public final class Conditions {
    private Conditions() {
    }

    public static boolean allHold(List<Condition> cs, GameView g) {
        for (Condition c : cs) {
            if (!holds(c, g)) return false;
        }
        return true;
    }

    /** The first condition that doesn't hold, or null. */
    public static Condition firstFailing(List<Condition> cs, GameView g) {
        for (Condition c : cs) {
            if (!holds(c, g)) return c;
        }
        return null;
    }

    public static boolean holds(Condition c, GameView g) {
        if (c.type == null) return false;
        boolean want = c.bool("value", true);
        switch (c.type) {
            case VARBIT:
                return c.compare(g.varbit(c.integer("id", -1)), c.integer("value", 0));
            case VARP:
                return c.compare(g.varp(c.integer("id", -1)), c.integer("value", 0));
            case AT_TILE: {
                Tile at = g.playerTile();
                Tile t = c.tile();
                return at != null && t != null && at.distanceTo(t) <= c.integer("radius", 0);
            }
            case AREA: {
                Tile at = g.playerTile();
                if (at == null || at.plane != c.integer("plane", 0)) return false;
                int x1 = Math.min(c.integer("x1", 0), c.integer("x2", 0)), x2 = Math.max(c.integer("x1", 0), c.integer("x2", 0));
                int y1 = Math.min(c.integer("y1", 0), c.integer("y2", 0)), y2 = Math.max(c.integer("y1", 0), c.integer("y2", 0));
                return at.x >= x1 && at.x <= x2 && at.y >= y1 && at.y <= y2;
            }
            case IN_REGION: {
                Tile at = g.playerTile();
                return at != null && at.regionId() == c.integer("region", -1);
            }
            case PLANE: {
                Tile at = g.playerTile();
                return at != null && at.plane == c.integer("plane", -1);
            }
            case HAS_ITEM: {
                int n = c.has("id") ? g.itemCount(c.integer("id", -1)) : g.itemCount(c.str("name"));
                if (c.has("op")) return c.compare(n, c.integer("quantity", 1));
                return n >= c.integer("quantity", 1);
            }
            case NOT_HAS_ITEM: {
                int n = c.has("id") ? g.itemCount(c.integer("id", -1)) : g.itemCount(c.str("name"));
                return n == 0;
            }
            case EQUIPPED:
                return c.has("id") ? g.equipped(c.integer("id", -1)) : g.equipped(c.str("name"));
            case OWNS_ITEM:
                return owned(c, g) >= c.integer("quantity", 1);
            case RUN_ENERGY:
                return c.compare(g.runEnergy(), c.integer("value", 0));
            case STAMINA:
                return g.staminaActive() == want;
            case DIALOGUE_OPEN:
                return g.dialogueOpen() == want;
            case DIALOGUE_HAS_OPTION: {
                String t = c.str("text");
                if (t == null) return false;
                for (String o : g.dialogueOptions()) {
                    if (o.toLowerCase(Locale.ROOT).contains(t.toLowerCase(Locale.ROOT))) return true;
                }
                return false;
            }
            case WIDGET_VISIBLE:
                return g.widgetVisible(c.integer("group", -1), c.integer("child", -1)) == want;
            case IDLE:
                return (!g.moving() && !g.animating()) == want;
            case IN_CUTSCENE:
                return g.inCutscene() == want;
            case IN_COMBAT:
                return g.inCombat() == want;
            case NPC_NEAR: {
                Tile at = g.playerTile();
                Tile npc = g.npcTile(c.str("name"));
                if (at == null || npc == null || at.plane != npc.plane) return false;
                int dx = Math.abs(at.x - npc.x), dy = Math.abs(at.y - npc.y);
                if (c.has("distance")) return Math.max(dx, dy) <= c.integer("distance", 1);
                return dx + dy == 1;
            }
            case DIALOGUE_TEXT: {
                String t = c.str("text");
                String now = g.dialogueOpen() ? g.dialogueText() : "";
                return t != null && !t.isEmpty() && now != null
                        && now.toLowerCase(Locale.ROOT).contains(t.toLowerCase(Locale.ROOT));
            }
            case CHAT: {
                String t = c.str("text");
                if (t == null || t.isEmpty()) return false;
                long at = g.messageTick(t);
                return at >= 0 && g.tick() - at <= c.integer("within", 10);
            }
            default:
                return false;
        }
    }

    /** Inventory + worn + cached bank quantity. */
    public static int owned(Condition c, GameView g) {
        boolean byId = c.has("id");
        int id = c.integer("id", -1);
        String name = c.str("name");
        int n = byId ? g.itemCount(id) : g.itemCount(name);
        if (byId ? g.equipped(id) : g.equipped(name)) n++;
        int bank = byId ? g.bankCount(id) : g.bankCount(name);
        if (bank > 0) n += bank;
        return n;
    }
}
