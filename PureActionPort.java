import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import net.runelite.api.NPC;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.widgets.Widget;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.util.Text;
import org.pureapps.api.Api;
import org.pureapps.api.Tabs;
import org.pureapps.api.models.PWidget;
import org.pureapps.api.util.Reachability;
import speedrun.core.engine.ActionPort;
import speedrun.core.model.Action;
import speedrun.core.model.ActionType;
import speedrun.core.model.Tile;

/**
 * {@link ActionPort} over PureApi: one click per call. Targets with a "tile" are walked to first
 * when the player is further than "near" tiles (default 12) from it.
 */
public final class PureActionPort implements ActionPort {
    /** Furthest a "direct=true" walk clicks: well inside the loaded scene and the server's path search. */
    private static final int DIRECT_MAX = 40;
    /** A direct click waits this long to get the player moving before the walker takes over. */
    private static final long DIRECT_CLICK_GAP_MS = 1500;
    private Action directAction;
    private long directClickMs;

    private final Api api;
    private final Consumer<String> log;
    private long lastShopClickMs;
    /** STYLE name=SWITCH: the style picked for that action. */
    private Action switchAction;
    private org.pureapps.api.data.AttackStyle switchTarget;
    private static final long SHOP_CLICK_GAP_MS = 1200;

    public PureActionPort(Api api, Consumer<String> log) {
        this.api = api;
        this.log = log;
    }

    @Override
    public Result perform(Action a) {
        switch (a.type) {
            case WALK:
            case CLICK_TILE: {
                Tile t = a.tile();
                if (t == null) return Result.FAILED;
                if (distanceTo(t) <= a.integer("radius", 0)) return Result.DONE;
                if (distanceTo(t) <= 2) {
                    // The walker counts "within 1 tile" as there: step onto the exact tile with a game walk click.
                    log.accept("step onto " + t);
                    api.movement.walk(new WorldPoint(t.x, t.y, t.plane));
                    return Result.SENT;
                }
                return walkToward(a, t);
            }
            case NPC: {
                if (needsWalk(a) && !ready(a)) return walkToward(a, a.tile());
                String option = a.has("option") ? a.str("option") : "Talk-to";
                if ("attack".equalsIgnoreCase(option) && a.has("name") && fighting(a.str("name"))) {
                    log.accept("already fighting " + a.str("name"));
                    return Result.SENT;
                }
                boolean ok = a.has("id") ? api.npcs.interact(a.integer("id", -1), option)
                        : api.npcs.interact(a.str("name"), option);
                if (!ok && "attack".equalsIgnoreCase(option)) {
                    // Not attackable yet (Count Draynor still rising from his coffin, not even spawned):
                    // wait in place; walking off to the step's tile wastes the ticks he takes to rise.
                    log.accept(a.str("name") + " not attackable yet: waiting");
                    return Result.PENDING;
                }
                if (!ok && a.has("name") && !api.npcs.search().withName(a.str("name")).list().isEmpty()) {
                    // There but without the option yet: wait for it.
                    log.accept(a.str("name") + " has no " + option + " yet: waiting");
                    return Result.PENDING;
                }
                return ok ? Result.SENT : notFoundYet(a);
            }
            case OBJECT: {
                // Already in the wanted state (e.g. the cupboard shows Search: it's open): nothing to do.
                if (a.has("doneIf") && objectAtStepTile(a.str("name"), a.str("doneIf"), a.tile()) != null) {
                    log.accept(a.str("name") + " already offers " + a.str("doneIf") + ": " + a.str("option") + " not needed");
                    return Result.DONE;
                }
                if (needsWalk(a) && !ready(a)) return walkToward(a, a.tile());
                String option = a.str("option");
                boolean ok;
                net.runelite.api.TileObject at = a.has("id") ? null : objectAtStepTile(a.str("name"), option, a.tile());
                if (at != null) {
                    // The route's own object (e.g. the wheat outside the mill), not the one nearest the player.
                    ok = api.objects.interact(at, option);
                } else if (a.has("id") && a.tile() != null) {
                    // By id at the step's tile (walls too): e.g. one of the nine lever-puzzle doors, never a neighbour.
                    net.runelite.api.TileObject byId = objectByIdAt(a.integer("id", -1), a.tile());
                    ok = byId != null && api.objects.interact(byId, option);
                } else if (a.has("id")) {
                    ok = api.objects.interact(a.integer("id", -1), option);
                } else {
                    ok = api.objects.interact(a.str("name"), option) || api.walls.interact(a.str("name"), option);
                }
                return ok ? Result.SENT : notFoundYet(a);
            }
            case GROUND_ITEM: {
                if (needsWalk(a) && !ready(a)) return walkToward(a, a.tile());
                String option = a.has("option") ? a.str("option") : "Take";
                boolean ok;
                org.pureapps.api.models.GroundItem item = a.has("id") ? null : itemAtStepTile(a.str("name"), a.tile());
                if (item != null) {
                    // The route's own spawn (e.g. the egg at Fred's), not the one nearest the player.
                    ok = api.groundItems.interact(item, option);
                } else if (option.equalsIgnoreCase("Take")) {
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
                if (closeShopFirst()) return Result.PENDING;
                if (!inventoryShown()) return Result.WALKING; // tab switched: perform again next tick
                if (!api.inventory.contains(a.str("item"))) return Result.NOT_FOUND;
                if (a.has("thenWalk")) {
                    // Arrive delay: the dig and a move toward the next step in one tick, so the dig doesn't stall a tick.
                    Tile then = Tile.parse(a.str("thenWalk"));
                    WorldPoint toward = then == null ? null : toward(then);
                    if (toward != null && api.input.sameTick(
                            () -> api.inventory.interact(a.str("item"), a.str("option")),
                            () -> walkClick(toward))) {
                        log.accept(a.str("option") + " and move toward " + then + " in one tick");
                        return Result.SENT;
                    }
                    if (comboRetry(a)) {
                        log.accept(a.str("option") + " and move didn't fit in one tick: trying again next tick");
                        return Result.PENDING;
                    }
                    log.accept(a.str("option") + " and move didn't fit in one tick again: " + a.str("option") + " alone");
                }
                return api.inventory.interact(a.str("item"), a.str("option")) ? Result.SENT : Result.FAILED;
            case ITEM_ON_ITEM:
                if (closeShopFirst()) return Result.PENDING;
                if (!inventoryShown()) return Result.WALKING; // tab switched: perform again next tick
                return api.inventory.useOnItem(a.str("item"), a.str("target")) ? Result.SENT : Result.NOT_FOUND;
            case ITEM_ON_OBJECT: {
                if (!inventoryShown()) return Result.WALKING; // tab switched: perform again next tick
                if (needsWalk(a) && !ready(a)) return walkToward(a, a.tile());
                if (api.inventory.useOnObject(a.str("item"), a.str("target"))) return Result.SENT;
                if (a.bool("orNpc", false) && api.inventory.useOnNpc(a.str("item"), a.str("target"))) return Result.SENT;
                return Result.NOT_FOUND;
            }
            case ITEM_ON_NPC:
                if (!inventoryShown()) return Result.WALKING; // tab switched: perform again next tick
                if (needsWalk(a) && !ready(a)) return walkToward(a, a.tile());
                return api.inventory.useOnNpc(a.str("item"), a.str("target")) ? Result.SENT : notFoundYet(a);
            case EQUIP:
                if (api.equipment.isEquipped(a.str("item"))) return Result.DONE;
                if (closeShopFirst()) return Result.PENDING;
                if (!inventoryShown()) return Result.WALKING; // tab switched: perform again next tick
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
                    if (needsWalk(a) && !ready(a)) return walkToward(a, a.tile());
                    // PENDING: the engine performs the action again once the player is idle, and
                    // the shop is open by then, so the buy follows without waiting for a timeout.
                    // A Trade click still on its way (or the walk to the counter not begun) isn't sent again.
                    long ms = System.currentTimeMillis();
                    if (ms - lastShopClickMs < SHOP_CLICK_GAP_MS) return Result.PENDING;
                    NPC owner = nearestOwner(a.str("shop"));
                    if (owner == null || !api.shop.open(owner)) {
                        // Not clickable from here (not loaded or not reachable yet): walk toward the shop and retry.
                        Tile t = a.tile();
                        if (t != null && distanceTo(t) > 3) {
                            log.accept("shop: no " + a.str("shop") + " to click from here; walking toward " + t);
                            stepOffNow(t);
                            api.walker.walkTo(new WorldPoint(t.x, t.y, t.plane));
                            return Result.WALKING;
                        }
                        return Result.NOT_FOUND;
                    }
                    lastShopClickMs = ms;
                    return Result.PENDING;
                }
                if (a.str("item").contains("|")) return buyAll(a);
                if (!api.shop.contains(a.str("item")) || api.shop.stock(a.str("item")) <= 0) return Result.NOT_FOUND;
                if (a.has("thenWalk")) {
                    // The wiki's one-tick buy: buy, then click the ground toward the next step, in one tick.
                    Tile then = Tile.parse(a.str("thenWalk"));
                    WorldPoint toward = then == null ? null : toward(then);
                    if (toward != null && api.input.sameTick(
                            () -> api.shop.buy(a.str("item"), a.integer("quantity", 1)),
                            () -> walkClick(toward))) {
                        log.accept("buy " + a.str("item") + " and move toward " + then + " in one tick");
                        return Result.SENT;
                    }
                    if (comboRetry(a)) {
                        log.accept("buy and move didn't fit in one tick: trying again next tick");
                        return Result.PENDING;
                    }
                    log.accept("buy and move didn't fit in one tick again: buy alone");
                }
                return api.shop.buy(a.str("item"), a.integer("quantity", 1)) ? Result.SENT : Result.FAILED;
            }
            case SPELL: {
                String name = a.str("name");
                boolean home = name.toLowerCase(java.util.Locale.ROOT).contains("home teleport");
                if (home) {
                    // castHomeTeleport() returned true without casting: click the spellbook's own button.
                    Optional<PWidget> b = visible(InterfaceID.MagicSpellbook.TELEPORT_HOME_STANDARD);
                    if (!b.isPresent()) {
                        log.accept("opening the spellbook for " + name);
                        api.tabs.open(Tabs.Tab.MAGIC);
                        return Result.PENDING;
                    }
                    log.accept("spellbook: Cast " + name);
                    return api.widgets.interact(b.get().getWidget(), "Cast") ? Result.SENT : Result.FAILED;
                }
                return api.spells.cast(name) ? Result.SENT : Result.FAILED;
            }
            case PRAYER: {
                boolean on = a.bool("on", true);
                boolean ok = on ? api.prayers.activate(a.str("name")) : api.prayers.deactivate(a.str("name"));
                if (!ok) log.accept("prayer " + a.str("name") + " not clickable yet (tab switching?): trying next tick");
                return ok ? Result.SENT : Result.PENDING;
            }
            case STYLE: {
                org.pureapps.api.data.AttackStyle style;
                String styleName = a.str("name").trim().toUpperCase(java.util.Locale.ROOT);
                if (styleName.equals("SWITCH")) {
                    // Any other style (e.g. to cut a dialogue short): the first button that isn't selected now.
                    // Picked once per action, then held until it reads as selected.
                    org.pureapps.api.data.AttackStyle now = api.combat.currentAttackStyle();
                    if (switchTarget == null || switchAction != a) {
                        switchAction = a;
                        switchTarget = null;
                        for (org.pureapps.api.data.AttackStyle s : api.combat.attackStyles()) {
                            if (s != null && s != now) {
                                switchTarget = s;
                                break;
                            }
                        }
                        if (switchTarget == null) {
                            log.accept("no other attack style to switch to");
                            return Result.FAILED;
                        }
                        log.accept("style switch " + now + " -> " + switchTarget);
                    }
                    style = switchTarget;
                } else try {
                    style = org.pureapps.api.data.AttackStyle.valueOf(styleName);
                } catch (IllegalArgumentException e) {
                    log.accept("unknown attack style " + a.str("name"));
                    return Result.FAILED;
                }
                if (style == api.combat.currentAttackStyle()) {
                    if (styleName.equals("SWITCH")) {
                        // SENT, not DONE: the step still waits on its verify (the quest completing), and a
                        // retry or the next attempt picks a fresh target.
                        switchAction = null;
                        switchTarget = null;
                        return Result.SENT;
                    }
                    return Result.DONE;
                }
                // Not SENT: a click that only opened the combat tab would let the step settle unset.
                // PENDING calls this again next tick until the style reads as selected (DONE).
                // false also right after wielding (the weapon's styles aren't loaded yet): try next tick.
                if (!api.combat.setAttackStyle(style)) log.accept("no " + style + " button yet: trying next tick");
                return Result.PENDING;
            }
            case RETALIATE: {
                boolean on = a.bool("on", true);
                if (api.combat.isAutoRetaliate() == on) return Result.DONE;
                // PENDING like STYLE: the first click may only open the combat tab; called again next
                // tick until the setting reads back.
                if (!api.combat.setAutoRetaliate(on)) log.accept("auto-retaliate button not ready: trying next tick");
                return Result.PENDING;
            }
            case RUN: {
                boolean on = a.bool("on", true);
                if (api.run.isEnabled() == on) return Result.DONE;
                boolean ok = on ? api.run.enable() : api.run.disable();
                return ok ? Result.SENT : Result.FAILED;
            }
            case TAB: {
                Tabs.Tab tab;
                try {
                    tab = Tabs.Tab.valueOf(a.str("name"));
                } catch (RuntimeException e) {
                    return Result.FAILED;
                }
                if (api.tabs.isOpen(tab)) return Result.DONE;
                api.tabs.open(tab);
                return Result.SENT;
            }
            case SPEEDRUN_SETUP:
                return speedrunPanel(a.str("quest"), false);
            case SPEEDRUN_RESET:
                return speedrunPanel(a.str("quest"), true);
            case WAIT_TICKS:
            case WAIT_UNTIL:
            case MANUAL:
            default:
                return Result.DONE;
        }
    }

    // ============================================================ speedrun panel

    static final String SET_UP = "Set Up Speedrun";
    static final String ABANDON = "Abandon Speedrun";
    static final String RESET_OPTION = "Yes, and reset it.";
    static final String GET_STARTED = "Get Started";

    /**
     * One click toward setting up (reset false) or resetting the quest's speedrun: answer the
     * abandon menu, else click the panel's button, else open the panel (quest tab, then the quest).
     */
    private Result speedrunPanel(String quest, boolean reset) {
        if (quest == null) return Result.FAILED;
        String button = reset ? ABANDON : SET_UP;
        // A new account's first visit: the "Welcome to Speedrunning Worlds!" screen, then character
        // design. Both hide the side tabs, so the quest tab can't open until they're through.
        Optional<PWidget> getStarted = visible(InterfaceID.SpeedrunningIntro.BUTTON_2);
        if (getStarted.isPresent()) {
            List<String> as = actions(getStarted.get());
            String act = as.contains(GET_STARTED) ? GET_STARTED : as.isEmpty() ? null : as.get(0);
            if (act == null) return Result.NOT_FOUND;
            log.accept("speedrun panel: welcome screen -> " + act);
            return api.widgets.interact(getStarted.get().getWidget(), act) ? Result.SENT : Result.FAILED;
        }
        Optional<PWidget> confirm = visible(InterfaceID.PlayerDesign.CONFIRM);
        if (confirm.isPresent()) {
            List<String> as = actions(confirm.get());
            if (as.isEmpty()) return Result.NOT_FOUND;
            log.accept("speedrun panel: character design -> " + as.get(0));
            return api.widgets.interact(confirm.get().getWidget(), as.get(0)) ? Result.SENT : Result.FAILED;
        }
        if (api.dialogue.isOpen()) {
            String title = api.dialogue.hasOptions() ? strip(api.dialogue.getOptionsTitle()) : "";
            if (title.startsWith("Abandon your")) {
                String pick = reset ? RESET_OPTION : "No, I'll keep going.";
                log.accept("speedrun panel: \"" + title + "\" -> " + pick);
                if (!api.dialogue.chooseOption(pick)) return Result.FAILED;
                return reset ? Result.DONE : Result.SENT;
            }
            if (api.dialogue.hasOptions()) {
                // Another menu (e.g. the Cook's questions left from a stopped run): a walk click on the
                // player's own tile closes it, like clicking the ground.
                log.accept("speedrun panel: closing another menu (\"" + title + "\" " + api.dialogue.getOptions() + ")");
                return api.movement.walkInPlace() ? Result.SENT : Result.NOT_FOUND;
            }
            log.accept("speedrun panel: continuing a dialogue first");
            return api.dialogue.continueDialogue() ? Result.SENT : Result.FAILED;
        }
        Optional<PWidget> title = visible(InterfaceID.SpeedrunningPanel.TITLE);
        if (title.isPresent()) {
            String shown = strip(title.get().getText());
            if (!shown.equalsIgnoreCase(quest)) {
                // The panel shows another quest: pick ours from its list.
                Target entry = questEntry(quest, true);
                if (entry == null) {
                    log.accept("speedrun panel shows " + shown + "; " + quest + " not found in its list");
                    return Result.NOT_FOUND;
                }
                return click(entry, "speedrun panel: select " + quest);
            }
            Optional<PWidget> b = visible(InterfaceID.SpeedrunningPanel.START_ABANDON_BUTTON);
            List<String> actions = b.map(PureActionPort::actions).orElse(new ArrayList<>());
            if (!actions.contains(button)) {
                log.accept("speedrun panel: button shows " + actions + ", wanted " + button
                        + (reset && actions.contains(SET_UP) ? " (the running speedrun is another quest's: abandon it by hand)" : ""));
                return Result.NOT_FOUND;
            }
            log.accept("speedrun panel: " + button);
            if (!api.widgets.interact(b.get().getWidget(), button)) return Result.FAILED;
            return reset ? Result.SENT : Result.DONE; // reset still needs the menu answer
        }
        if (!api.tabs.isOpen(Tabs.Tab.QUESTS)) {
            log.accept("speedrun panel: opening the quest tab");
            api.tabs.open(Tabs.Tab.QUESTS);
            return Result.SENT;
        }
        Target entry = questEntry(quest, false);
        if (entry == null) {
            log.accept("speedrun panel: " + quest + " not found in the quest tab (open tab " + api.tabs.getOpen() + ")");
            return Result.NOT_FOUND;
        }
        return click(entry, "speedrun panel: open " + quest + " from the quest tab");
    }

    /** A widget to click and its action. */
    private static final class Target {
        final Widget widget;
        final String action;

        Target(Widget widget, String action) {
            this.widget = widget;
            this.action = action;
        }
    }

    /**
     * The clickable entry for the quest: a visible widget whose text is the quest's name, in the
     * panel or outside it, with an action of its own or on one of its parents (a list row is often a
     * plain text widget inside a clickable one). When none is clickable, logs every match.
     */
    private Target questEntry(String quest, boolean inPanel) {
        int panel = InterfaceID.SPEEDRUNNING_PANEL;
        List<Widget> named = api.widgets.query().visible().textContains(quest).list();
        List<String> seen = new ArrayList<>();
        for (Widget w : named) {
            if (!strip(w.getText()).equalsIgnoreCase(quest)) continue;
            if (((w.getId() >>> 16) == panel) != inPanel) continue;
            Widget at = w;
            for (int up = 0; at != null && up <= 3; up++, at = at.getParent()) {
                List<String> as = actions(at.getActions());
                if (!as.isEmpty()) return new Target(at, as.get(0));
            }
            seen.add(describe(w));
        }
        log.accept("speedrun panel: widgets showing " + quest + ": " + (seen.isEmpty() ? "none" : String.join(", ", seen))
                + " (none clickable)");
        return null;
    }

    private Result click(Target t, String what) {
        log.accept(what + " (" + describe(t.widget) + ", action " + t.action + ")");
        return api.widgets.interact(t.widget, t.action) ? Result.SENT : Result.FAILED;
    }

    private static String describe(Widget w) {
        return "widget " + (w.getId() >>> 16) + ":" + (w.getId() & 0xFFFF)
                + (w.getIndex() >= 0 ? "[" + w.getIndex() + "]" : "") + " type " + w.getType()
                + " actions " + actions(w.getActions());
    }

    /** The visible static widget with this id (its dynamic children share the id: skip them). */
    private Optional<PWidget> visible(int componentId) {
        return api.widgets.query().id(componentId).visible().filter(w -> w.getIndex() < 0).first();
    }

    private static String strip(String s) {
        return s == null ? "" : Text.removeTags(s).trim();
    }

    private static List<String> actions(PWidget w) {
        return actions(w.getActions());
    }

    private static List<String> actions(String[] as) {
        List<String> out = new ArrayList<>();
        if (as != null) for (String s : as) if (s != null && !s.isEmpty()) out.add(strip(s));
        return out;
    }

    /**
     * A shop is open: its panel replaces the inventory (Sell/Value only, no Empty or Use), so close it
     * and click the item next tick. True when it closed one.
     */
    private boolean closeShopFirst() {
        if (!api.shop.isOpen()) return false;
        log.accept("closing the shop first: its panel has no item actions");
        api.shop.close();
        return true;
    }

    /**
     * The inventory tab shows, else one click opens it (false): an item click sent while another tab
     * shows (e.g. the quest tab the speedrun panel was opened from) does nothing.
     */
    private boolean inventoryShown() {
        // A bank or shop shows its own inventory panel (the side tab may read as closed behind it).
        if (api.tabs.isOpen(Tabs.Tab.INVENTORY) || api.bank.isOpen() || api.shop.isOpen()) return true;
        log.accept("opening the inventory tab first");
        api.tabs.open(Tabs.Tab.INVENTORY);
        return false;
    }

    /** The nearest reachable NPC among "A|B" names (any shop owner will do), or null. */
    private NPC nearestOwner(String names) {
        WorldPoint me = api.player.realLocation();
        NPC best = null;
        int bestDist = Integer.MAX_VALUE;
        for (String n : names.split("\\|")) {
            NPC npc = api.npcs.search().withName(n.trim()).nearestReachable().orElse(null);
            // nearestReachable falls back to an unreachable one (behind a wall): skip it, so the walk fallback runs.
            if (npc == null || !Reachability.canReach(npc)) continue;
            int d = me == null ? 0 : me.distanceTo(npc.getWorldLocation());
            if (d < bestDist) {
                bestDist = d;
                best = npc;
            }
        }
        return best;
    }

    /**
     * A dig or buy and its move didn't fit in one tick: true for the first two failures for this target
     * (try the pair again next tick, 1 tick lost each), then false (send it alone).
     */
    private boolean comboRetry(Action a) {
        String key = a.type + " " + a.str("item") + " " + a.str("thenWalk");
        long ms = System.currentTimeMillis();
        if (!key.equals(comboFailKey) || ms - comboFailMs > 2500) comboFails = 0;
        comboFailKey = key;
        comboFailMs = ms;
        // Two tries more: a shop that just opened hasn't drawn its Buy buttons on its first tick.
        return ++comboFails <= 2;
    }

    private String comboFailKey;
    private long comboFailMs;
    private int comboFails;

    @Override
    public boolean ready(Action a) {
        Tile t = a.tile();
        switch (a.type) {
            case BUY:
                return !api.shop.isOpen() && a.has("shop") && nearestOwner(a.str("shop")) != null;
            case NPC:
            case ITEM_ON_NPC: {
                String name = a.type == ActionType.NPC ? a.str("name") : a.str("target");
                if (name == null) return t != null && distanceTo(t) <= Action.DEFAULT_NEAR;
                NPC npc = api.npcs.search().withName(name).nearestReachable().orElse(null);
                WorldPoint me = api.player.realLocation();
                return npc != null && me != null && Reachability.canReach(npc)
                        && me.distanceTo(npc.getWorldLocation()) <= READY_MAX;
            }
            default:
                return t != null && distanceTo(t) <= Math.min(a.integer("near", Action.DEFAULT_NEAR), Action.DEFAULT_NEAR);
        }
    }

    /** Furthest an NPC is clicked from mid-walk (the game then paths the rest). */
    private static final int READY_MAX = 20;

    /** Furthest tile a move sent with a dig clicks toward (the walker takes over at once). */
    private static final int TOWARD_MAX = 20;

    /** t itself when within TOWARD_MAX tiles on this plane, else the point TOWARD_MAX tiles along the line to it; null off-plane. */
    private static final int UNDERGROUND_Y = 6400;
    private static final int UNDERGROUND_DY = 6400;

    private WorldPoint toward(Tile t) {
        WorldPoint me = api.player.realLocation();
        if (me == null || me.getPlane() != t.plane) return null;
        // An underground tile lies 6400 tiles north of the surface above it (Draynor Manor's basement at
        // y 9771 is under y 3371): head for the surface tile, not due north.
        int ty = t.y >= UNDERGROUND_Y && me.getY() < UNDERGROUND_Y ? t.y - UNDERGROUND_DY : t.y;
        if (ty != t.y) t = new Tile(t.x, ty, t.plane);
        int dx = t.x - me.getX(), dy = t.y - me.getY();
        int d = Math.max(Math.abs(dx), Math.abs(dy));
        if (d <= TOWARD_MAX) return new WorldPoint(t.x, t.y, t.plane);
        return new WorldPoint(me.getX() + dx * TOWARD_MAX / d, me.getY() + dy * TOWARD_MAX / d, t.plane);
    }

    /**
     * The walker clicks only once its path is worked out (2 to 3 ticks): get moving now with a game walk
     * click toward t (in the loaded scene); the walker's own clicks take over.
     */
    private void stepOffNow(Tile t) {
        if (distanceTo(t) > 40) return;
        WorldPoint w = toward(t);
        if (w != null) api.movement.walk(w);
    }

    private boolean walkClick(WorldPoint wp) {
        api.movement.walk(wp);
        return true;
    }

    /** How far from a step's tile its named object or ground item may be to count as the route's own. */
    private static final int AT_TILE_SLACK = 3;

    /** The object named name (with option) nearest the step's tile, within AT_TILE_SLACK of it; null when none. */
    private net.runelite.api.TileObject objectAtStepTile(String name, String option, Tile t) {
        if (name == null || t == null) return null;
        WorldPoint wp = new WorldPoint(t.x, t.y, t.plane);
        org.pureapps.api.query.AnyObjectQuery q = api.objects.searchAll().withName(name);
        if (option != null) q = q.withAction(option);
        return q.stream()
                .filter(o -> o.getWorldLocation().getPlane() == t.plane && o.getWorldLocation().distanceTo(wp) <= AT_TILE_SLACK)
                .min(java.util.Comparator.comparingInt(o -> o.getWorldLocation().distanceTo(wp)))
                .orElse(null);
    }

    /** The tile object (any kind, walls too) with this id nearest the step's tile, within AT_TILE_SLACK; null when none. */
    private net.runelite.api.TileObject objectByIdAt(int id, Tile t) {
        WorldPoint wp = new WorldPoint(t.x, t.y, t.plane);
        return api.objects.searchAll().stream()
                .filter(o -> o.getId() == id && o.getWorldLocation().getPlane() == t.plane
                        && o.getWorldLocation().distanceTo(wp) <= AT_TILE_SLACK)
                .min(java.util.Comparator.comparingInt(o -> o.getWorldLocation().distanceTo(wp)))
                .orElse(null);
    }

    /** The takeable ground item named name nearest the step's tile, within AT_TILE_SLACK of it; null when none. */
    private org.pureapps.api.models.GroundItem itemAtStepTile(String name, Tile t) {
        if (name == null || t == null) return null;
        WorldPoint wp = new WorldPoint(t.x, t.y, t.plane);
        return api.groundItems.search().withName(name).takeable().stream()
                .filter(g -> g.getWorldPoint().getPlane() == t.plane && g.getWorldPoint().distanceTo(wp) <= AT_TILE_SLACK)
                .min(java.util.Comparator.comparingInt(g -> g.getWorldPoint().distanceTo(wp)))
                .orElse(null);
    }

    /**
     * The target wasn't clickable: while still more than 3 tiles from the action's tile (an action sent
     * mid-walk, the NPC not loaded yet) walk on and try again, else NOT_FOUND.
     */
    /**
     * BUY with item "A|B": buys every listed item not yet carried in one tick (one trade, all clicks
     * together); if they don't fit in a tick, the first missing one alone. DONE once all are carried.
     */
    private Result buyAll(Action a) {
        int qty = a.integer("quantity", 1);
        List<String> missing = new ArrayList<>();
        for (String raw : a.str("item").split("\\|")) {
            String item = raw.trim();
            if (item.isEmpty() || api.inventory.contains(item)) continue;
            if (!api.shop.contains(item) || api.shop.stock(item) <= 0) {
                log.accept("shop has no " + item);
                return Result.NOT_FOUND;
            }
            missing.add(item);
        }
        if (missing.isEmpty()) return Result.DONE;
        if (missing.size() > 1) {
            List<java.util.function.BooleanSupplier> buys = new ArrayList<>();
            for (String item : missing) buys.add(() -> api.shop.buy(item, qty));
            if (api.input.sameTick(buys.toArray(new java.util.function.BooleanSupplier[0]))) {
                log.accept("buy " + missing + " in one tick");
                return Result.SENT;
            }
            log.accept("buys " + missing + " didn't fit in one tick: " + missing.get(0) + " first");
        }
        return api.shop.buy(missing.get(0), qty) ? Result.PENDING : Result.FAILED;
    }

    /** The player is attacking, or being attacked by, an NPC named name. */
    private boolean fighting(String name) {
        net.runelite.api.Player me = api.player.get();
        if (me == null) return false;
        net.runelite.api.Actor t = me.getInteracting();
        if (t instanceof NPC && name.equalsIgnoreCase(Text.removeTags(t.getName() == null ? "" : t.getName()))) return true;
        for (NPC n : api.npcs.search().withName(name).list()) {
            if (n.getInteracting() == me) return true;
        }
        return false;
    }

    private Result notFoundYet(Action a) {
        Tile t = a.tile();
        if (t == null || distanceTo(t) <= 3) return Result.NOT_FOUND;
        log.accept(a.target() + " not clickable yet; walking on to " + t);
        api.walker.walkTo(new WorldPoint(t.x, t.y, t.plane));
        return Result.WALKING;
    }

    /**
     * The action has a tile further than its "near": walk toward it first, unless its target is already
     * clickable from here (ready), when the click goes out and the game paths the rest.
     */
    private boolean needsWalk(Action a) {
        Tile t = a.tile();
        return t != null && distanceTo(t) > a.integer("near", Action.DEFAULT_NEAR);
    }

    /**
     * Walks toward t. With "direct=true" and t within DIRECT_MAX tiles, the first call sends one game
     * walk click: the server paths the shortest way, without the web walker's detours (it goes round
     * danger areas such as Draynor's for low-level players). Later calls while that click is on its way
     * return PENDING; a call after it (the player idle, still not there: a closed gate stopped it) falls
     * back to the walker. Returns WALKING for a walker walk, SENT for a WALK action's direct click.
     */
    private Result walkToward(Action a, Tile t) {
        WorldPoint wp = new WorldPoint(t.x, t.y, t.plane);
        if (a.bool("direct", false) && distanceTo(t) <= DIRECT_MAX) {
            long ms = System.currentTimeMillis();
            if (directAction != a) {
                directAction = a;
                directClickMs = ms;
                log.accept("direct walk click to " + t);
                api.movement.walk(wp);
                return a.type.isWalk() ? Result.SENT : Result.PENDING;
            }
            if (ms - directClickMs < DIRECT_CLICK_GAP_MS) return Result.PENDING;
            log.accept("direct walk to " + t + " stopped short; using the walker");
        }
        if (!a.type.isWalk()) stepOffNow(t);
        api.walker.walkTo(wp);
        return a.type.isWalk() ? Result.SENT : Result.WALKING;
    }

    private int distanceTo(Tile t) {
        WorldPoint wp = api.player.realLocation();
        if (wp == null) return Integer.MAX_VALUE;
        return new Tile(wp.getX(), wp.getY(), wp.getPlane()).distanceTo(t);
    }

    @Override
    public boolean continueDialogue() {
        // "Click here to continue": the spacebar, a key press with no cursor travel to the button.
        if (api.dialogue.canContinue()) {
            api.keyboard.type(" ");
            return true;
        }
        return api.dialogue.continueDialogue();
    }

    @Override
    public boolean chooseOption(String text) {
        return api.dialogue.chooseOption(text);
    }

    @Override
    public boolean continueAndUse(String item, String target) {
        if (!api.inventory.contains(item)) return false;
        if (api.input.sameTick(() -> api.inventory.useOnNpc(item, target), this::pressSpace)) {
            log.accept("use " + item + " on " + target + " and continue in one tick");
            return true;
        }
        log.accept("use " + item + " + continue didn't fit in one tick: continuing alone");
        return false;
    }

    private boolean pressSpace() {
        api.keyboard.type(" ");
        return true;
    }

    @Override
    public boolean chooseOptionAndMove(String text, Tile t) {
        WorldPoint w = toward(t);
        if (w != null && api.input.sameTick(() -> api.dialogue.chooseOption(text), () -> walkClick(w))) {
            log.accept("\"" + text + "\" and move toward " + t + " in one tick");
            return true;
        }
        log.accept("\"" + text + "\" and move didn't fit in one tick: answer alone");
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
