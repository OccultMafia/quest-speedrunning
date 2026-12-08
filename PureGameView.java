import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.widgets.Widget;
import org.pureapps.api.Api;
import speedrun.core.engine.GameView;
import speedrun.core.model.Tile;

/** {@link GameView} over PureApi. Read on the client thread only. */
public final class PureGameView implements GameView {
    private final Api api;
    private final Client client;

    public PureGameView(Api api, Client client) {
        this.api = api;
        this.client = client;
    }

    @Override
    public long tick() {
        return client.getTickCount();
    }

    @Override
    public long wallMs() {
        return Instant.now().toEpochMilli();
    }

    @Override
    public boolean runEnabled() {
        return api.run.isEnabled();
    }

    @Override
    public boolean speedrunWorld() {
        return client.getWorldType().contains(net.runelite.api.WorldType.QUEST_SPEEDRUNNING);
    }

    @Override
    public int varbit(int id) {
        return id < 0 ? 0 : client.getVarbitValue(id);
    }

    @Override
    public int varp(int id) {
        return id < 0 ? 0 : client.getVarpValue(id);
    }

    @Override
    public Tile playerTile() {
        WorldPoint wp = api.player.realLocation();
        return wp == null ? null : new Tile(wp.getX(), wp.getY(), wp.getPlane());
    }

    @Override
    public int itemCount(String name) {
        return name == null ? 0 : api.inventory.quantity(name);
    }

    @Override
    public int itemCount(int id) {
        return api.inventory.quantity(id);
    }

    @Override
    public boolean equipped(String name) {
        return name != null && api.equipment.isEquipped(name);
    }

    @Override
    public boolean equipped(int id) {
        return api.equipment.isEquipped(id);
    }

    @Override
    public int bankCount(String name) {
        if (name == null || !api.bank.isCached()) return -1;
        return api.bank.cachedQuantity(name);
    }

    @Override
    public int bankCount(int id) {
        if (!api.bank.isCached()) return -1;
        return api.bank.cachedQuantity(id);
    }

    @Override
    public boolean bankOpen() {
        return api.bank.isOpen();
    }

    /** Recent game messages, newest last: tick and lower-cased text. */
    private final java.util.ArrayDeque<Object[]> messages = new java.util.ArrayDeque<>();

    /** Records a game message (client thread), keeping the last 40. */
    public void onMessage(String text) {
        if (text == null || text.isEmpty()) return;
        messages.addLast(new Object[] {(long) client.getTickCount(), text.toLowerCase(java.util.Locale.ROOT)});
        while (messages.size() > 40) messages.removeFirst();
    }

    @Override
    public String dialogueText() {
        String t = api.dialogue.getText();
        return t == null ? "" : t;
    }

    @Override
    public long messageTick(String text) {
        if (text == null) return -1;
        String t = text.toLowerCase(java.util.Locale.ROOT);
        java.util.Iterator<Object[]> it = messages.descendingIterator();
        while (it.hasNext()) {
            Object[] m = it.next();
            if (((String) m[1]).contains(t)) return (Long) m[0];
        }
        return -1;
    }

    @Override
    public Tile npcTile(String name) {
        WorldPoint me = api.player.realLocation();
        if (me == null || name == null) return null;
        net.runelite.api.NPC npc = api.npcs.search().withName(name).nearest().orElse(null);
        if (npc == null) return null;
        WorldPoint w = npc.getWorldLocation();
        return new Tile(w.getX(), w.getY(), w.getPlane());
    }

    @Override
    public String dialogueTitle() {
        String t = api.dialogue.hasOptions() ? api.dialogue.getOptionsTitle() : "";
        return t == null ? "" : t;
    }

    @Override
    public boolean shopOpen() {
        return api.shop.isOpen();
    }

    @Override
    public int runEnergy() {
        return api.run.energy();
    }

    @Override
    public boolean staminaActive() {
        return api.run.isStaminaActive();
    }

    @Override
    public boolean moving() {
        // From the server tile and the walk flag, not the model (which slides a tick behind): a walk is
        // over on the tick the true tile reaches its flag, so the next click needn't wait for the slide.
        // A move with no flag (a door's walk-through) still counts while the tile changes: clicks are lost then.
        net.runelite.api.Player me = client.getLocalPlayer();
        if (me == null) return false;
        WorldPoint now = me.getWorldLocation();
        int tick = client.getTickCount();
        net.runelite.api.coords.LocalPoint dest = client.getLocalDestinationLocation();
        WorldPoint destTile = dest == null ? null : WorldPoint.fromLocal(client, dest);
        if (tick != moveTick) {
            // Not read last tick (paused, launching): the remembered tile is stale, start afresh.
            boolean consecutive = tick == moveTick + 1;
            moveTick = tick;
            prevTile = consecutive ? curTile : now;
            curTile = now;
            prevHadDest = consecutive && hadDest;
            hadDest = destTile != null;
        }
        // A step of 1-2 tiles on the same floor; a climb or teleport (other floor, far jump) is not a move.
        boolean changed = prevTile != null && !prevTile.equals(now) && prevTile.getPlane() == now.getPlane()
                && prevTile.distanceTo(now) <= 2;
        // A flag counts only while the player is really on the way (one left beside an object never clears).
        if (destTile != null && !destTile.equals(now)) return changed || api.player.isMoving();
        return changed && !prevHadDest;
    }

    private int moveTick = -1;
    private WorldPoint prevTile;
    private WorldPoint curTile;
    private boolean prevHadDest;
    private boolean hadDest;

    @Override
    public boolean animating() {
        return api.player.isAnimating();
    }

    @Override
    public boolean inCutscene() {
        return api.player.inCutscene();
    }

    @Override
    public boolean inCombat() {
        return api.player.isInCombat();
    }

    @Override
    public boolean dialogueOpen() {
        return api.dialogue.isOpen();
    }

    @Override
    public List<String> dialogueOptions() {
        if (!api.dialogue.hasOptions()) return new ArrayList<>();
        List<String> o = api.dialogue.getOptions();
        return o == null ? new ArrayList<String>() : new ArrayList<>(o);
    }

    @Override
    public boolean widgetVisible(int group, int child) {
        if (group < 0 || child < 0) return false;
        Widget w = client.getWidget(group, child);
        return w != null && !w.isHidden();
    }

    @Override
    public boolean walking() {
        return api.walker.isWalking();
    }

    @Override
    public String walkerPath() {
        java.util.List<WorldPoint> path = api.walker.getActivePath();
        if (path == null || path.isEmpty()) return null;
        StringBuilder b = new StringBuilder().append(path.size()).append(" tiles:");
        int stride = Math.max(1, path.size() / 8);
        for (int i = 0; i < path.size(); i += stride) {
            WorldPoint p = path.get(i);
            b.append(i == 0 ? " " : " > ").append(p.getX()).append(',').append(p.getY());
        }
        WorldPoint last = path.get(path.size() - 1);
        b.append(" > ").append(last.getX()).append(',').append(last.getY());
        return b.toString();
    }

    @Override
    public String walkerState() {
        Object s = api.walker.getState();
        return s == null ? "IDLE" : s.toString();
    }
}
