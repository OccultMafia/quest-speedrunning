package speedrun.core.test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import speedrun.core.engine.ActionPort;
import speedrun.core.engine.GameView;
import speedrun.core.model.Action;
import speedrun.core.model.Tile;

/** A scriptable game for engine tests: a {@link GameView} and an {@link ActionPort} in one. */
public final class FakeGame implements GameView, ActionPort {
    public long tick = 1000;
    public final Map<Integer, Integer> varbits = new HashMap<>();
    public final Map<Integer, Integer> varps = new HashMap<>();
    public Tile tile = new Tile(3222, 3218, 0);
    public final Map<String, Integer> inventory = new HashMap<>();
    public final Set<String> worn = new HashSet<>();
    /** null = bank never seen. */
    public Map<String, Integer> bank;
    public boolean bankOpen;
    public boolean shopOpen;
    public int energy = 100;
    public boolean stamina;
    public boolean moving;
    public boolean animating;
    public boolean cutscene;
    public boolean combat;
    public boolean dialogue;
    public final List<String> options = new ArrayList<>();
    public boolean walking;
    public String walkerState = "IDLE";
    public boolean speedrunWorld;
    public String title = "";
    public final Map<String, Tile> npcs = new HashMap<>();
    public boolean runOn = true;
    /** The open dialogue's text. */
    public String dialogueText = "";
    @Override public String dialogueText() { return dialogueText; }
    /** Game messages seen: lower-cased text to the tick it last arrived. */
    public final Map<String, Long> messages = new HashMap<>();
    /** "group:child" of widgets that show. */
    public final Set<String> visibleWidgets = new HashSet<>();

    /** What perform() answers; by action type name, else SENT. */
    public final Map<String, Result> results = new HashMap<>();
    /** Every call made through the port, as text. */
    public final List<String> calls = new ArrayList<>();
    /** Every action performed, as sent (with any params the engine added). */
    public final List<speedrun.core.model.Action> performed = new ArrayList<>();

    public void advance() {
        tick++;
    }

    // ---------------------------------------------------------------- view

    @Override public long tick() { return tick; }
    @Override public long wallMs() { return tick * 600; }
    @Override public int varbit(int id) { return varbits.getOrDefault(id, 0); }
    @Override public int varp(int id) { return varps.getOrDefault(id, 0); }
    @Override public Tile playerTile() { return tile; }
    @Override public int itemCount(String name) { return name == null ? 0 : inventory.getOrDefault(name.toLowerCase(), 0); }
    @Override public int itemCount(int id) { return inventory.getOrDefault("#" + id, 0); }
    @Override public boolean equipped(String name) { return name != null && worn.contains(name.toLowerCase()); }
    @Override public boolean equipped(int id) { return worn.contains("#" + id); }
    @Override public int bankCount(String name) { return bank == null ? -1 : bank.getOrDefault(name.toLowerCase(), 0); }
    @Override public int bankCount(int id) { return bank == null ? -1 : bank.getOrDefault("#" + id, 0); }
    @Override public boolean bankOpen() { return bankOpen; }
    @Override public boolean shopOpen() { return shopOpen; }
    @Override public int runEnergy() { return energy; }
    @Override public boolean staminaActive() { return stamina; }
    @Override public boolean moving() { return moving; }
    @Override public boolean animating() { return animating; }
    @Override public boolean inCutscene() { return cutscene; }
    @Override public boolean inCombat() { return combat; }
    @Override public boolean dialogueOpen() { return dialogue; }
    @Override public List<String> dialogueOptions() { return dialogue ? new ArrayList<>(options) : new ArrayList<String>(); }
    @Override public boolean widgetVisible(int group, int child) { return visibleWidgets.contains(group + ":" + child); }
    @Override public boolean walking() { return walking; }
    @Override public String walkerState() { return walkerState; }
    @Override public boolean speedrunWorld() { return speedrunWorld; }
    @Override public Tile npcTile(String name) { return npcs.get(name); }
    @Override public long messageTick(String text) {
        long best = -1;
        for (Map.Entry<String, Long> m : messages.entrySet()) {
            if (m.getKey().contains(text.toLowerCase(java.util.Locale.ROOT))) best = Math.max(best, m.getValue());
        }
        return best;
    }
    @Override public String dialogueTitle() { return dialogue && !options.isEmpty() ? title : ""; }
    @Override public boolean runEnabled() { return runOn; }

    // ---------------------------------------------------------------- port

    @Override
    public Result perform(Action action) {
        calls.add(action.describe());
        performed.add(action);
        Result r = results.get(action.type.name());
        return r == null ? Result.SENT : r;
    }

    @Override
    public boolean continueDialogue() {
        calls.add("CONTINUE");
        return true;
    }

    @Override
    public boolean chooseOption(String text) {
        calls.add("OPTION " + text);
        return true;
    }

    @Override
    public boolean chooseOption(int index) {
        calls.add("OPTION #" + index);
        return true;
    }

    /** What ready() answers. */
    public boolean ready;

    @Override
    public boolean ready(Action action) {
        return ready;
    }

    @Override
    public void cancelWalk() {
        calls.add("CANCEL_WALK");
    }

    public void give(String item, int qty) {
        inventory.put(item.toLowerCase(), qty);
    }
}
