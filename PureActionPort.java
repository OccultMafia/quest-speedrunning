import net.runelite.api.coords.WorldPoint;
import org.pureapps.api.Api;
import speedrun.core.engine.ActionPort;
import speedrun.core.model.Action;
import speedrun.core.model.Tile;

/**
 * {@link ActionPort} over PureApi: one click per call. Targets with a "tile" are walked to first
 * when the player is further than "near" tiles (default 12) from it.
 */
public final class PureActionPort implements ActionPort {
    private static final int DEFAULT_NEAR = 12;

    private final Api api;

    public PureActionPort(Api api) {
        this.api = api;
    }

    @Override
    public Result perform(Action a) {
        switch (a.type) {
            case WALK:
            case CLICK_TILE: {
                Tile t = a.tile();
                if (t == null) return Result.FAILED;
                if (distanceTo(t) <= a.integer("radius", 0)) return Result.DONE;
                api.walker.walkTo(new WorldPoint(t.x, t.y, t.plane));
                return Result.SENT;
            }
            case NPC: {
                if (walkNear(a)) return Result.WALKING;
                String option = a.has("option") ? a.str("option") : "Talk-to";
                boolean ok = a.has("id") ? api.npcs.interact(a.integer("id", -1), option)
                        : api.npcs.interact(a.str("name"), option);
                return ok ? Result.SENT : Result.NOT_FOUND;
            }
            case OBJECT: {
                if (walkNear(a)) return Result.WALKING;
                String option = a.str("option");
                boolean ok;
                if (a.has("id")) {
                    ok = api.objects.interact(a.integer("id", -1), option);
                } else {
                    ok = api.objects.interact(a.str("name"), option) || api.walls.interact(a.str("name"), option);
                }
                return ok ? Result.SENT : Result.NOT_FOUND;
            }
            case GROUND_ITEM: {
                if (walkNear(a)) return Result.WALKING;
                String option = a.has("option") ? a.str("option") : "Take";
                boolean ok;
                if (option.equalsIgnoreCase("Take")) {
                    ok = a.has("id") ? api.groundItems.pickUp(a.integer("id", -1)) : api.groundItems.pickUp(a.str("name"));
                } else {
                    ok = api.groundItems.interact(a.str("name"), option);
                }
                return ok ? Result.SENT : Result.NOT_FOUND;
            }
            case DIALOGUE:
                if (!api.dialogue.isOpen()) return Result.DONE;
                return api.dialogue.continueDialogue() ? Result.SENT : Result.FAILED;
            case WIDGET: {
                boolean ok = a.has("name") ? api.widgets.interact(a.str("name"), a.str("option"))
                        : api.widgets.interact(a.str("option"));
                return ok ? Result.SENT : Result.NOT_FOUND;
            }
            case ITEM:
                if (!api.inventory.contains(a.str("item"))) return Result.NOT_FOUND;
                return api.inventory.interact(a.str("item"), a.str("option")) ? Result.SENT : Result.FAILED;
            case ITEM_ON_ITEM:
                return api.inventory.useOnItem(a.str("item"), a.str("target")) ? Result.SENT : Result.NOT_FOUND;
            case ITEM_ON_OBJECT: {
                if (walkNear(a)) return Result.WALKING;
                if (api.inventory.useOnObject(a.str("item"), a.str("target"))) return Result.SENT;
                if (a.bool("orNpc", false) && api.inventory.useOnNpc(a.str("item"), a.str("target"))) return Result.SENT;
                return Result.NOT_FOUND;
            }
            case ITEM_ON_NPC:
                if (walkNear(a)) return Result.WALKING;
                return api.inventory.useOnNpc(a.str("item"), a.str("target")) ? Result.SENT : Result.NOT_FOUND;
            case EQUIP:
                if (api.equipment.isEquipped(a.str("item"))) return Result.DONE;
                return api.inventory.equip(a.str("item")) ? Result.SENT : Result.NOT_FOUND;
            case BANK_OPEN:
                if (api.bank.isOpen()) return Result.DONE;
                if (api.bank.open()) return Result.SENT;
                api.bank.openClosest();
                return Result.WALKING;
            case BANK_CLOSE:
                if (!api.bank.isOpen()) return Result.DONE;
                return api.bank.close() ? Result.SENT : Result.FAILED;
            case BANK_WITHDRAW:
                if (!api.bank.isOpen()) return Result.FAILED;
                return api.bank.withdraw(a.str("item"), a.integer("quantity", 1)) ? Result.SENT : Result.NOT_FOUND;
            case BANK_DEPOSIT:
                if (!api.bank.isOpen()) return Result.FAILED;
                if ("*".equals(a.str("item"))) return api.bank.depositInventory() ? Result.SENT : Result.FAILED;
                return api.bank.depositAll(a.str("item")) ? Result.SENT : Result.NOT_FOUND;
            case BUY: {
                if (!api.shop.isOpen()) {
                    if (!a.has("shop")) return Result.FAILED;
                    if (walkNear(a)) return Result.WALKING;
                    // WALKING: the engine performs the action again once the player is idle, and
                    // the shop is open by then, so the buy follows without waiting for a timeout.
                    return api.shop.open(a.str("shop")) ? Result.WALKING : Result.NOT_FOUND;
                }
                if (!api.shop.contains(a.str("item")) || api.shop.stock(a.str("item")) <= 0) return Result.NOT_FOUND;
                return api.shop.buy(a.str("item"), a.integer("quantity", 1)) ? Result.SENT : Result.FAILED;
            }
            case PRAYER: {
                boolean on = a.bool("on", true);
                boolean ok = on ? api.prayers.activate(a.str("name")) : api.prayers.deactivate(a.str("name"));
                return ok ? Result.SENT : Result.FAILED;
            }
            case RUN: {
                boolean on = a.bool("on", true);
                if (api.run.isEnabled() == on) return Result.DONE;
                boolean ok = on ? api.run.enable() : api.run.disable();
                return ok ? Result.SENT : Result.FAILED;
            }
            case WAIT_TICKS:
            case WAIT_UNTIL:
            case MANUAL:
            default:
                return Result.DONE;
        }
    }

    /** Starts a walk toward the action's tile when it's further than "near"; true when walking. */
    private boolean walkNear(Action a) {
        Tile t = a.tile();
        if (t == null) return false;
        if (distanceTo(t) <= a.integer("near", DEFAULT_NEAR)) return false;
        api.walker.walkTo(new WorldPoint(t.x, t.y, t.plane));
        return true;
    }

    private int distanceTo(Tile t) {
        WorldPoint wp = api.player.realLocation();
        if (wp == null) return Integer.MAX_VALUE;
        return new Tile(wp.getX(), wp.getY(), wp.getPlane()).distanceTo(t);
    }

    @Override
    public boolean continueDialogue() {
        return api.dialogue.continueDialogue();
    }

    @Override
    public boolean chooseOption(String text) {
        return api.dialogue.chooseOption(text);
    }

    @Override
    public boolean chooseOption(int index) {
        return api.dialogue.chooseOption(index);
    }

    @Override
    public void cancelWalk() {
        api.walker.cancel();
    }
}
