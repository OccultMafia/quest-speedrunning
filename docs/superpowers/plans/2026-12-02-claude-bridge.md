# Claude Bridge Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A reusable bridge that lets a Claude Code session watch any PureApi script cheaply: the script writes compact incident files when something goes wrong, answers live game queries, and dumps a game-cache index; a Claude Code plugin (MCP server + watcher + skill) consumes them. Quest Speedrunning is wired up as the first user.

**Architecture:** A new repo `~/.runelite/pureapi/claude-bridge/` holds a dependency-free Java package `claudebridge` (RuneLite API + JDK only, copied into each script folder) and a Claude Code plugin (stdlib-only Python MCP server over stdio, a polling watcher, commands, a skill). Script and Claude talk only through files under `~/.runelite/pureapi/claude-bridge/data/`, written atomically (tmp + rename). Quest Speedrunning adds a pure-core `IncidentWatch` (unit-tested with `FakeGame`) for its own triggers.

**Tech Stack:** Java 11 (RuneLite API 1.13.9, no PureApi in the bridge), Python 3 stdlib (`json`, `pathlib`, `unittest`), Claude Code plugin format (plugin.json, .mcp.json, commands, skills).

**Spec:** `docs/superpowers/specs/2026-12-02-claude-run-monitor-design.md`. Two refinements made while planning: the bridge uses only the RuneLite API (the PureApi jar isn't available outside the client), so a script passes its dialogue reader as `dialogue(Supplier<Map>)`; and script context is passed as `state(Supplier<Map>)`, evaluated only when needed, instead of a map every tick.

**Environment notes for the engineer:**
- Windows, Git Bash. Python is `python` (3.14). JDK on PATH (`javac`, `java`).
- RuneLite API jar: `~/.runelite/pureapi/lib/runelite-api-1.13.9.jar` (if the version changed, use the one in that folder).
- The game can't be run by you. In-game behaviour is verified by the user.
- Git identity is already configured (`OccultMafia`). Commit messages end with
  `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Quest Speedrunning tests: `sh tools/route-tool.sh test` from the script folder (currently 46 pass).

## File structure

```
~/.runelite/pureapi/claude-bridge/                 (new repo, public GitHub OccultMafia/claude-bridge)
  .gitignore
  README.md                                         overview, install, use from a script, tools
  .claude-plugin/marketplace.json                   local marketplace listing ./plugin
  java/claudebridge/Json.java                       JSON write + parse (no deps)
  java/claudebridge/GameSnapshot.java               player/items/dialogue/scene/widget maps (client thread)
  java/claudebridge/CacheDumper.java                tick-sliced item/npc/object definition dump
  java/claudebridge/ClaudeBridge.java               facade: folders, incidents, watchdog, requests
  java/claudebridge/VERSION                         "0.1.0"
  java/test/JsonTest.java                           single-file test for Json
  plugin/.claude-plugin/plugin.json
  plugin/.mcp.json
  plugin/server.py                                  MCP server
  plugin/watch.py                                   incident watcher
  plugin/commands/bridge-watch.md
  plugin/commands/bridge-install.md
  plugin/skills/bridge-incident/SKILL.md
  plugin/tests/test_server.py

Quest Speedrunning (this repo)
  speedrun/core/engine/Engine.java                  + stepEnteredTick(), ticksInStep()
  speedrun/core/engine/IncidentWatch.java           new: failed / no_answer / recovering / stuck
  speedrun/core/route/RouteCodec.java               + public stepToMap(Step)
  speedrun/core/test/SelfTests.java                 + incidents group
  claudebridge/*.java, claudebridge/VERSION         copied from the bridge repo
  Main.java                                         bridge wiring, incident check, dump command
  SpeedrunSidePanel.java                            "Dump game cache" button
  .claude/skills/speedrun-incident/SKILL.md         route-fix procedure
  README.md                                         Claude Bridge section
```

---

### Task 1: Create the claude-bridge repo

**Files:**
- Create: `~/.runelite/pureapi/claude-bridge/.gitignore`
- Create: `~/.runelite/pureapi/claude-bridge/README.md` (stub, filled in Task 9)

- [ ] **Step 1: Create the folder, .gitignore and stub README**

`.gitignore`:
```
.idea/
out/
*.iml
__pycache__/
*.pyc
```

`README.md`:
```markdown
# Claude Bridge

Lets a Claude Code session watch PureApi scripts and step in when something goes wrong.
(Full documentation follows.)
```

- [ ] **Step 2: Init, commit, create the GitHub repo and push**

```bash
cd ~/.runelite/pureapi/claude-bridge
git init -b master
git add .gitignore README.md
git commit -m "Initial commit: Claude Bridge" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
gh repo create OccultMafia/claude-bridge --public --source . --push
```
Expected: `gh` prints the repo URL; `git log --oneline` shows one commit.

---

### Task 2: Json (Java)

**Files:**
- Create: `java/claudebridge/Json.java`
- Test: `java/test/JsonTest.java`

- [ ] **Step 1: Write the failing test** (`java/test/JsonTest.java`)

```java
import claudebridge.Json;
import java.util.*;

public class JsonTest {
    static int fails;

    static void eq(Object want, Object got, String what) {
        if (!Objects.equals(want, got)) {
            fails++;
            System.out.println("FAIL " + what + ": want " + want + " got " + got);
        }
    }

    public static void main(String[] a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("s", "a\"b\\c\nd\t\u0001");
        m.put("n", 5);
        m.put("d", 1.5);
        m.put("b", true);
        m.put("z", null);
        m.put("l", Arrays.asList(1, "x"));
        m.put("arr", new int[] {3, 4});
        String w = Json.write(m);
        eq("{\"s\":\"a\\\"b\\\\c\\nd\\t\\u0001\",\"n\":5,\"d\":1.5,\"b\":true,\"z\":null,\"l\":[1,\"x\"],\"arr\":[3,4]}", w, "write");

        @SuppressWarnings("unchecked")
        Map<String, Object> p = (Map<String, Object>) Json.parse(w);
        eq("a\"b\\c\nd\t\u0001", p.get("s"), "parse string");
        eq(5L, p.get("n"), "parse long");
        eq(1.5, p.get("d"), "parse double");
        eq(true, p.get("b"), "parse bool");
        eq(true, p.containsKey("z") && p.get("z") == null, "parse null");
        eq(Arrays.asList(1L, "x"), p.get("l"), "parse list");
        eq("\u00e9", Json.parse("\"\\u00e9\""), "unicode escape");
        eq(new LinkedHashMap<>(), Json.parse(" { } "), "empty object");
        try {
            Json.parse("{\"a\":1} x");
            eq("error", "none", "trailing data rejected");
        } catch (IllegalArgumentException expected) {
        }
        try {
            Json.parse("{\"a\":");
            eq("error", "none", "truncated rejected");
        } catch (IllegalArgumentException expected) {
        }
        System.out.println(fails == 0 ? "JsonTest: all passed" : "JsonTest: " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
```

- [ ] **Step 2: Run it to see it fail**

```bash
cd ~/.runelite/pureapi/claude-bridge
mkdir -p out/test && javac -d out/test java/test/JsonTest.java
```
Expected: compile error `package claudebridge does not exist`.

- [ ] **Step 3: Write `java/claudebridge/Json.java`**

```java
package claudebridge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal JSON for the bridge: writes maps, lists, arrays, strings, numbers, booleans and null; parses the same. */
public final class Json {
    private Json() {
    }

    public static String write(Object v) {
        StringBuilder sb = new StringBuilder();
        write(sb, v);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String) {
            str(sb, (String) v);
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) sb.append("null");
            else sb.append(v);
        } else if (v instanceof Number || v instanceof Boolean) {
            sb.append(v);
        } else if (v instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                str(sb, String.valueOf(e.getKey()));
                sb.append(':');
                write(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof Iterable) {
            sb.append('[');
            boolean first = true;
            for (Object o : (Iterable<?>) v) {
                if (!first) sb.append(',');
                first = false;
                write(sb, o);
            }
            sb.append(']');
        } else if (v instanceof int[]) {
            List<Object> l = new ArrayList<>();
            for (int i : (int[]) v) l.add(i);
            write(sb, l);
        } else if (v instanceof Object[]) {
            write(sb, Arrays.asList((Object[]) v));
        } else {
            str(sb, v.toString());
        }
    }

    private static void str(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }

    /** Parses JSON text: objects become LinkedHashMap, arrays ArrayList, integers Long, other numbers Double. */
    public static Object parse(String s) {
        try {
            int[] p = {0};
            Object v = value(s, p);
            skip(s, p);
            if (p[0] != s.length()) throw new IllegalArgumentException("trailing data at " + p[0]);
            return v;
        } catch (IndexOutOfBoundsException e) {
            throw new IllegalArgumentException("unexpected end of JSON");
        }
    }

    private static void skip(String s, int[] p) {
        while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) p[0]++;
    }

    private static void expect(String s, int[] p, char c) {
        skip(s, p);
        if (s.charAt(p[0]) != c) throw new IllegalArgumentException("expected '" + c + "' at " + p[0]);
        p[0]++;
    }

    private static Object value(String s, int[] p) {
        skip(s, p);
        char c = s.charAt(p[0]);
        if (c == '{') {
            p[0]++;
            Map<String, Object> m = new LinkedHashMap<>();
            skip(s, p);
            if (s.charAt(p[0]) == '}') {
                p[0]++;
                return m;
            }
            while (true) {
                skip(s, p);
                String k = string(s, p);
                expect(s, p, ':');
                m.put(k, value(s, p));
                skip(s, p);
                char d = s.charAt(p[0]++);
                if (d == '}') return m;
                if (d != ',') throw new IllegalArgumentException("expected ',' or '}' at " + (p[0] - 1));
            }
        }
        if (c == '[') {
            p[0]++;
            List<Object> l = new ArrayList<>();
            skip(s, p);
            if (s.charAt(p[0]) == ']') {
                p[0]++;
                return l;
            }
            while (true) {
                l.add(value(s, p));
                skip(s, p);
                char d = s.charAt(p[0]++);
                if (d == ']') return l;
                if (d != ',') throw new IllegalArgumentException("expected ',' or ']' at " + (p[0] - 1));
            }
        }
        if (c == '"') return string(s, p);
        if (s.startsWith("true", p[0])) {
            p[0] += 4;
            return Boolean.TRUE;
        }
        if (s.startsWith("false", p[0])) {
            p[0] += 5;
            return Boolean.FALSE;
        }
        if (s.startsWith("null", p[0])) {
            p[0] += 4;
            return null;
        }
        int start = p[0];
        while (p[0] < s.length() && "+-0123456789.eE".indexOf(s.charAt(p[0])) >= 0) p[0]++;
        String n = s.substring(start, p[0]);
        if (n.isEmpty()) throw new IllegalArgumentException("unexpected '" + c + "' at " + start);
        try {
            if (n.matches("-?\\d+")) return Long.parseLong(n);
            return Double.parseDouble(n);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad number " + n);
        }
    }

    private static String string(String s, int[] p) {
        if (s.charAt(p[0]) != '"') throw new IllegalArgumentException("expected string at " + p[0]);
        p[0]++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            char c = s.charAt(p[0]++);
            if (c == '"') return sb.toString();
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            char e = s.charAt(p[0]++);
            switch (e) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    sb.append((char) Integer.parseInt(s.substring(p[0], p[0] + 4), 16));
                    p[0] += 4;
                    break;
                default: throw new IllegalArgumentException("bad escape \\" + e);
            }
        }
    }
}
```

- [ ] **Step 4: Run the test**

```bash
cd ~/.runelite/pureapi/claude-bridge
rm -rf out/test && mkdir -p out/test
javac -d out/test java/claudebridge/Json.java java/test/JsonTest.java && java -cp out/test JsonTest
```
Expected: `JsonTest: all passed`.

- [ ] **Step 5: Commit**

```bash
git add java/claudebridge/Json.java java/test/JsonTest.java
git commit -m "Json writer and parser for the bridge" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: GameSnapshot (Java)

**Files:**
- Create: `java/claudebridge/GameSnapshot.java`

No unit test (needs a live `Client`); verified by compiling against the RuneLite API and in game.

- [ ] **Step 1: Write `java/claudebridge/GameSnapshot.java`**

```java
package claudebridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Player;
import net.runelite.api.Skill;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.TileObject;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.widgets.Widget;

/** Compact maps of the game state. Client thread only. Every entity is read in its own try. */
final class GameSnapshot {
    static final int SCENE_NPCS = 25;
    static final int SCENE_OBJECTS = 25;
    static final int SCENE_GROUND = 10;

    private final Client client;
    private volatile Supplier<Map<String, Object>> dialogue;

    GameSnapshot(Client client) {
        this.client = client;
    }

    void dialogue(Supplier<Map<String, Object>> d) {
        dialogue = d;
    }

    /** State plus the default scene (incidents). */
    Map<String, Object> full() {
        Map<String, Object> m = state();
        m.put("scene", scene(null, "all", 104, 0));
        return m;
    }

    /** Dialogue, player, inventory and equipment. */
    Map<String, Object> state() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dialogue", dialogue());
        m.put("player", player());
        m.put("inventory", items(InventoryID.INV));
        m.put("equipment", items(InventoryID.WORN));
        return m;
    }

    private Object dialogue() {
        Supplier<Map<String, Object>> d = dialogue;
        if (d == null) return null;
        try {
            return d.get();
        } catch (RuntimeException e) {
            return "error: " + e;
        }
    }

    Map<String, Object> player() {
        Player p = client.getLocalPlayer();
        if (p == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tile", tile(real(p.getLocalLocation(), p.getWorldLocation())));
        m.put("instance", client.isInInstancedRegion());
        m.put("runEnergy", client.getEnergy() / 100);
        m.put("hitpoints", client.getBoostedSkillLevel(Skill.HITPOINTS));
        m.put("animating", p.getAnimation() != -1);
        m.put("moving", p.getPoseAnimation() != p.getIdlePoseAnimation());
        m.put("interacting", p.getInteracting() == null ? null : p.getInteracting().getName());
        return m;
    }

    List<Object> items(int containerId) {
        List<Object> out = new ArrayList<>();
        ItemContainer c = client.getItemContainer(containerId);
        if (c == null) return out;
        for (Item it : c.getItems()) {
            if (it == null || it.getId() <= 0) continue;
            List<Object> row = new ArrayList<>();
            row.add(itemName(it.getId()));
            row.add(it.getId());
            row.add(it.getQuantity());
            out.add(row);
        }
        return out;
    }

    /**
     * Nearest NPCs, objects and ground items within radius tiles. name: case-insensitive
     * substring or null; kind: npc, object, ground or all; limit 0 uses the default caps.
     */
    Map<String, Object> scene(String name, String kind, int radius, int limit) {
        Map<String, Object> out = new LinkedHashMap<>();
        Player p = client.getLocalPlayer();
        if (p == null) {
            out.put("error", "not logged in");
            return out;
        }
        WorldView wv = client.getTopLevelWorldView();
        WorldPoint me = p.getWorldLocation();
        String needle = name == null || name.isEmpty() ? null : name.toLowerCase(Locale.ROOT);
        String k = kind == null || kind.isEmpty() ? "all" : kind.toLowerCase(Locale.ROOT);
        if (k.equals("all") || k.equals("npc")) {
            out.put("npcs", nearest(npcs(wv, me, needle, radius), limit > 0 ? limit : SCENE_NPCS));
        }
        if (k.equals("all") || k.equals("object") || k.equals("ground")) {
            List<Row> objects = new ArrayList<>();
            List<Row> ground = new ArrayList<>();
            sceneTiles(wv, me, needle, radius, k.equals("ground") ? null : objects, k.equals("object") ? null : ground);
            if (!k.equals("ground")) out.put("objects", nearest(objects, limit > 0 ? limit : SCENE_OBJECTS));
            if (!k.equals("object")) out.put("ground", nearest(ground, limit > 0 ? limit : SCENE_GROUND));
        }
        return out;
    }

    Map<String, Object> widget(int group, int child) {
        Map<String, Object> m = new LinkedHashMap<>();
        Widget w = client.getWidget(group, child);
        m.put("exists", w != null);
        if (w == null) return m;
        m.put("hidden", w.isHidden());
        m.put("text", w.getText());
        m.put("name", w.getName());
        m.put("actions", actions(w.getActions()));
        return m;
    }

    // ------------------------------------------------------------------ scene

    private static final class Row {
        final int dist;
        final Map<String, Object> m;

        Row(int dist, Map<String, Object> m) {
            this.dist = dist;
            this.m = m;
        }
    }

    private List<Row> npcs(WorldView wv, WorldPoint me, String needle, int radius) {
        List<Row> rows = new ArrayList<>();
        wv.npcs().stream().forEach(n -> {
            try {
                NPCComposition c = n.getTransformedComposition();
                if (c == null) c = n.getComposition();
                String nm = c != null ? c.getName() : n.getName();
                if (!matches(nm, needle)) return;
                int d = me.distanceTo(n.getWorldLocation());
                if (d > radius) return;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", n.getId());
                m.put("name", nm);
                m.put("actions", c == null ? Collections.emptyList() : actions(c.getActions()));
                m.put("tile", tile(real(n.getLocalLocation(), n.getWorldLocation())));
                m.put("distance", d);
                rows.add(new Row(d, m));
            } catch (RuntimeException ignored) {
                // skip this NPC
            }
        });
        return rows;
    }

    private void sceneTiles(WorldView wv, WorldPoint me, String needle, int radius, List<Row> objects, List<Row> ground) {
        Tile[][][] tiles = wv.getScene().getTiles();
        int plane = wv.getPlane();
        if (tiles == null || plane < 0 || plane >= tiles.length) return;
        Set<Long> seen = new HashSet<>();
        for (Tile[] col : tiles[plane]) {
            if (col == null) continue;
            for (Tile t : col) {
                if (t == null) continue;
                try {
                    WorldPoint tw = t.getWorldLocation();
                    int d = me.distanceTo(tw);
                    if (d > radius) continue;
                    if (objects != null) {
                        GameObject[] gos = t.getGameObjects();
                        if (gos != null) for (GameObject go : gos) object(go, me, needle, seen, objects);
                        object(t.getWallObject(), me, needle, seen, objects);
                        object(t.getDecorativeObject(), me, needle, seen, objects);
                        object(t.getGroundObject(), me, needle, seen, objects);
                    }
                    if (ground != null && t.getGroundItems() != null) {
                        for (TileItem ti : t.getGroundItems()) {
                            String nm = itemName(ti.getId());
                            if (!matches(nm, needle)) continue;
                            Map<String, Object> m = new LinkedHashMap<>();
                            m.put("id", ti.getId());
                            m.put("name", nm);
                            m.put("quantity", ti.getQuantity());
                            m.put("tile", tile(real(t.getLocalLocation(), tw)));
                            m.put("distance", d);
                            ground.add(new Row(d, m));
                        }
                    }
                } catch (RuntimeException ignored) {
                    // skip this tile
                }
            }
        }
    }

    private void object(TileObject o, WorldPoint me, String needle, Set<Long> seen, List<Row> out) {
        if (o == null) return;
        try {
            if (!seen.add(o.getHash())) return;
            ObjectComposition def = client.getObjectDefinition(o.getId());
            if (def == null) return;
            if (def.getImpostorIds() != null) {
                ObjectComposition imp = def.getImpostor();
                if (imp != null) def = imp;
            }
            String nm = def.getName();
            if (nm == null || nm.isEmpty() || nm.equals("null")) return;
            if (!matches(nm, needle)) return;
            int d = me.distanceTo(o.getWorldLocation());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.getId());
            m.put("name", nm);
            m.put("actions", actions(def.getActions()));
            m.put("tile", tile(real(o.getLocalLocation(), o.getWorldLocation())));
            m.put("distance", d);
            out.add(new Row(d, m));
        } catch (RuntimeException ignored) {
            // skip this object
        }
    }

    private static List<Object> nearest(List<Row> rows, int cap) {
        rows.sort(Comparator.comparingInt(r -> r.dist));
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < rows.size() && i < cap; i++) out.add(rows.get(i).m);
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private WorldPoint real(LocalPoint lp, WorldPoint wp) {
        if (lp != null && client.isInInstancedRegion()) {
            WorldPoint r = WorldPoint.fromLocalInstance(client, lp);
            if (r != null) return r;
        }
        return wp;
    }

    private String itemName(int id) {
        try {
            ItemComposition d = client.getItemDefinition(id);
            return d == null ? null : d.getName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean matches(String name, String needle) {
        return needle == null || (name != null && name.toLowerCase(Locale.ROOT).contains(needle));
    }

    static List<Object> tile(WorldPoint w) {
        if (w == null) return null;
        List<Object> l = new ArrayList<>();
        l.add(w.getX());
        l.add(w.getY());
        l.add(w.getPlane());
        return l;
    }

    static List<Object> actions(String[] a) {
        List<Object> out = new ArrayList<>();
        if (a == null) return out;
        for (String s : a) if (s != null && !s.isEmpty()) out.add(s);
        return out;
    }
}
```

- [ ] **Step 2: Compile against the RuneLite API**

```bash
cd ~/.runelite/pureapi/claude-bridge
rm -rf out/check && mkdir -p out/check
javac -d out/check -cp ~/.runelite/pureapi/lib/runelite-api-1.13.9.jar java/claudebridge/Json.java java/claudebridge/GameSnapshot.java
```
Expected: no errors (annotation-processing warnings about missing `javax.annotation` classes are fine). If a method doesn't exist in this API version, find the right one with `javap -p` on the class inside the jar and adjust.

- [ ] **Step 3: Commit**

```bash
git add java/claudebridge/GameSnapshot.java
git commit -m "GameSnapshot: player, items, dialogue, scene and widget maps" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: CacheDumper (Java)

**Files:**
- Create: `java/claudebridge/CacheDumper.java`

- [ ] **Step 1: Write `java/claudebridge/CacheDumper.java`**

```java
package claudebridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.NPCComposition;
import net.runelite.api.ObjectComposition;

/**
 * Dumps item, NPC and object definitions to TSV files, PER_TICK ids per tick on the client
 * thread; files are written on the I/O executor. A kind ends after GAP ids in a row with no
 * definition, or at MAX_ID.
 */
final class CacheDumper {
    static final int PER_TICK = 2000;
    static final int GAP = 10000;
    static final int MAX_ID = 200000;

    enum Kind {
        ITEMS("id\tname\tactions\tmembers\tnoted\tplaceholder"),
        NPCS("id\tname\tactions\tcombat\tsize"),
        OBJECTS("id\tname\tactions\tsize");

        final String header;

        Kind(String header) {
            this.header = header;
        }

        String file() {
            return name().toLowerCase(Locale.ROOT) + ".tsv";
        }
    }

    private final Client client;
    private final Path dir;
    private final Executor io;
    private final Consumer<String> say;
    private final Map<String, Object> counts = new LinkedHashMap<>();
    private volatile boolean wantStart;
    private boolean running;
    private Kind kind;
    private int id;
    private int gap;
    private int rows;
    private StringBuilder buf;

    CacheDumper(Client client, Path dir, Executor io, Consumer<String> say) {
        this.client = client;
        this.dir = dir;
        this.io = io;
        this.say = say;
    }

    boolean running() {
        return running;
    }

    String progress() {
        return running ? kind.name().toLowerCase(Locale.ROOT) + " id " + id : "idle";
    }

    /** Client thread. */
    void start() {
        if (running) return;
        running = true;
        counts.clear();
        kind = Kind.ITEMS;
        begin();
        say.accept("cache dump started");
    }

    /** Client thread: starts a dump on a later tick when meta.json is missing or from another revision. */
    void startIfStale() {
        int rev = client.getRevision();
        io.execute(() -> {
            try {
                Path meta = dir.resolve("meta.json");
                if (!Files.isRegularFile(meta)) {
                    wantStart = true;
                    return;
                }
                Object m = Json.parse(new String(Files.readAllBytes(meta), StandardCharsets.UTF_8));
                Object r = m instanceof Map ? ((Map<?, ?>) m).get("revision") : null;
                if (!(r instanceof Number) || ((Number) r).intValue() != rev) wantStart = true;
            } catch (IOException | IllegalArgumentException e) {
                wantStart = true;
            }
        });
    }

    void cancel() {
        running = false;
    }

    /** Client thread, once per tick. */
    void tick() {
        if (wantStart) {
            wantStart = false;
            start();
        }
        if (!running) return;
        for (int n = 0; n < PER_TICK; n++) {
            String row = row(kind, id);
            if (row != null) {
                buf.append(row).append('\n');
                rows++;
                gap = 0;
            } else {
                gap++;
            }
            id++;
            if (gap >= GAP || id >= MAX_ID) {
                finishKind();
                return;
            }
        }
    }

    private void begin() {
        id = 0;
        gap = 0;
        rows = 0;
        buf = new StringBuilder(kind.header).append('\n');
    }

    private void finishKind() {
        String text = buf.toString();
        Path f = dir.resolve(kind.file());
        io.execute(() -> write(f, text));
        counts.put(kind.name().toLowerCase(Locale.ROOT), rows);
        if (kind.ordinal() + 1 < Kind.values().length) {
            kind = Kind.values()[kind.ordinal() + 1];
            begin();
            return;
        }
        running = false;
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("revision", client.getRevision());
        meta.put("time", LocalDateTime.now().toString());
        meta.put("counts", new LinkedHashMap<>(counts));
        String json = Json.write(meta);
        io.execute(() -> write(dir.resolve("meta.json"), json));
        say.accept("cache dump done: " + counts);
    }

    private void write(Path f, String text) {
        try {
            ClaudeBridge.writeAtomic(f, text);
        } catch (IOException e) {
            say.accept("cache write failed " + f + ": " + e);
        }
    }

    private String row(Kind k, int i) {
        try {
            switch (k) {
                case ITEMS: {
                    ItemComposition d = client.getItemDefinition(i);
                    if (d == null || empty(d.getName(), d.getInventoryActions())) return null;
                    return i + "\t" + clean(d.getName()) + "\t" + join(d.getInventoryActions()) + "\t" + d.isMembers()
                            + "\t" + (d.getNote() != -1) + "\t" + (d.getPlaceholderTemplateId() != -1);
                }
                case NPCS: {
                    NPCComposition d = client.getNpcDefinition(i);
                    if (d == null || empty(d.getName(), d.getActions())) return null;
                    return i + "\t" + clean(d.getName()) + "\t" + join(d.getActions()) + "\t" + d.getCombatLevel()
                            + "\t" + d.getSize();
                }
                default: {
                    ObjectComposition d = client.getObjectDefinition(i);
                    if (d == null || empty(d.getName(), d.getActions())) return null;
                    return i + "\t" + clean(d.getName()) + "\t" + join(d.getActions()) + "\t" + d.getSizeX() + "x" + d.getSizeY();
                }
            }
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean empty(String name, String[] actions) {
        boolean noName = name == null || name.isEmpty() || name.equals("null");
        return noName && join(actions).isEmpty();
    }

    private static String join(String[] a) {
        if (a == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String s : a) {
            if (s == null || s.isEmpty()) continue;
            if (sb.length() > 0) sb.append('|');
            sb.append(clean(s));
        }
        return sb.toString();
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}
```

- [ ] **Step 2: Commit** (it compiles together with ClaudeBridge in Task 5, which defines `writeAtomic`)

```bash
git add java/claudebridge/CacheDumper.java
git commit -m "CacheDumper: tick-sliced item/npc/object definition dump" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: ClaudeBridge facade (Java)

**Files:**
- Create: `java/claudebridge/ClaudeBridge.java`
- Create: `java/claudebridge/VERSION`

- [ ] **Step 1: Write `java/claudebridge/VERSION`**

```
0.1.0
```

- [ ] **Step 2: Write `java/claudebridge/ClaudeBridge.java`**

```java
package claudebridge;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.runelite.api.Client;

/**
 * Lets a Claude Code session watch a script: incident files when something goes wrong, live
 * queries answered on the client thread, and a shared index of the game cache. Create it in
 * onStart, call tick() once per onLoop, close() in onStop. The script must be Trusted.
 * Data: ~/.runelite/pureapi/claude-bridge/data/&lt;script&gt;/ and data/cache/.
 */
public final class ClaudeBridge {
    public static final String VERSION = "0.1.0";
    static final int LOG_LINES = 30;
    static final int THROTTLE_TICKS = 100;
    static final long REQUEST_MAX_AGE_MS = 30_000;

    private final String script;
    private final Client client;
    private final Consumer<String> out;
    private final Path dir;
    private final Path incidents;
    private final Path requests;
    private final Path responses;
    private final ScheduledExecutorService io;
    private final GameSnapshot snap;
    private final CacheDumper dumper;
    private final Deque<String> logLines = new ArrayDeque<>();
    private final Map<String, Integer> lastIncident = new HashMap<>();
    private final ConcurrentLinkedQueue<Request> pending = new ConcurrentLinkedQueue<>();
    private final Set<String> queued = ConcurrentHashMap.newKeySet();

    private volatile Supplier<Map<String, Object>> state;
    private volatile boolean closed;
    private int ticks;
    private int lastProgress;
    private int noProgressTicks = 200;
    private boolean watchdogFired;
    private boolean revisionChecked;
    private Throwable lastError;

    private static final class Request {
        final String id;
        final Map<String, Object> body;

        Request(String id, Map<String, Object> body) {
            this.id = id;
            this.body = body;
        }
    }

    /** script: an id for the script, e.g. "quest-speedrunning"; log: where bridge messages go. */
    public ClaudeBridge(String script, Client client, Consumer<String> log) {
        this.script = script.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-");
        this.client = client;
        this.out = log;
        Path root = defaultRoot();
        this.dir = root.resolve(this.script);
        this.incidents = dir.resolve("incidents");
        this.requests = dir.resolve("requests");
        this.responses = dir.resolve("responses");
        Path cache = root.resolve("cache");
        this.snap = new GameSnapshot(client);
        this.io = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "claude-bridge-io");
            t.setDaemon(true);
            return t;
        });
        this.dumper = new CacheDumper(client, cache, io, this::say);
        io.execute(() -> {
            try {
                for (Path p : new Path[] {incidents, requests, responses, cache}) Files.createDirectories(p);
            } catch (IOException e) {
                say("can't create " + dir + ": " + e);
            }
        });
        io.scheduleWithFixedDelay(this::pollRequests, 600, 600, TimeUnit.MILLISECONDS);
        say("bridge " + VERSION + " for " + this.script + " at " + dir);
    }

    static Path defaultRoot() {
        return Paths.get(System.getProperty("user.home"), ".runelite", "pureapi", "claude-bridge", "data");
    }

    // ------------------------------------------------------------------ configuration

    /** Ticks without progress() before a no_progress incident; 0 turns the watchdog off. Default 200. */
    public ClaudeBridge noProgressTicks(int t) {
        noProgressTicks = Math.max(0, t);
        return this;
    }

    /** Reads the open dialogue (client thread), e.g. speaker, text and options; null when none is open. */
    public ClaudeBridge dialogue(Supplier<Map<String, Object>> d) {
        snap.dialogue(d);
        return this;
    }

    /** Script context for incidents' "extra" default and the state query (client thread). */
    public ClaudeBridge state(Supplier<Map<String, Object>> s) {
        state = s;
        return this;
    }

    // ------------------------------------------------------------------ script calls

    /** Marks progress: resets the no_progress watchdog. */
    public void progress() {
        lastProgress = ticks;
        watchdogFired = false;
    }

    /** Records an error; close() then writes a crash incident with its stack trace. */
    public void error(Throwable t) {
        lastError = t;
    }

    /** Keeps the line for incidents (last 30). Any thread. */
    public void log(String line) {
        synchronized (logLines) {
            logLines.addLast(line);
            while (logLines.size() > LOG_LINES) logLines.removeFirst();
        }
    }

    /** Starts the cache dump (client thread). */
    public void dumpCache() {
        dumper.start();
    }

    public boolean dumping() {
        return dumper.running();
    }

    public String dumpProgress() {
        return dumper.progress();
    }

    /** Once per onLoop (client thread). Never blocks. */
    public void tick() {
        if (closed) return;
        ticks++;
        try {
            if (!revisionChecked && client.getLocalPlayer() != null) {
                revisionChecked = true;
                dumper.startIfStale();
            }
            if (noProgressTicks > 0 && !watchdogFired && ticks - lastProgress >= noProgressTicks) {
                watchdogFired = true;
                incident("no_progress", "no progress for " + (ticks - lastProgress) + " ticks", null);
            }
            Request r = pending.poll();
            if (r != null) answer(r);
            dumper.tick();
        } catch (RuntimeException e) {
            say("tick failed: " + e);
        }
    }

    /**
     * Writes an incident (client thread). extra: script context; null uses the state supplier.
     * At most one per trigger per 100 ticks. Returns whether it was written.
     */
    public boolean incident(String trigger, String summary, Map<String, Object> extra) {
        if (closed) return false;
        Integer last = lastIncident.get(trigger);
        if (last != null && ticks - last < THROTTLE_TICKS) return false;
        lastIncident.put(trigger, ticks);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("script", script);
        m.put("trigger", trigger);
        m.put("summary", summary);
        m.put("time", LocalDateTime.now().toString());
        m.put("extra", extra != null ? extra : extra());
        synchronized (logLines) {
            m.put("log", new ArrayList<>(logLines));
        }
        try {
            m.putAll(snap.full());
        } catch (RuntimeException e) {
            m.put("snapshotError", e.toString());
        }
        m.put("resolved", false);
        String name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-" + trigger + ".json";
        String json = Json.write(m);
        io.execute(() -> write(incidents.resolve(name), json));
        say("incident " + trigger + ": " + summary + " -> " + name);
        return true;
    }

    /** onStop (client thread): writes a crash incident if an error was recorded, then stops the I/O thread. */
    public void close() {
        if (closed) return;
        if (lastError != null) {
            lastIncident.remove("crash");
            Map<String, Object> extra = new LinkedHashMap<>();
            Map<String, Object> ctx = extra();
            if (ctx != null) extra.putAll(ctx);
            StringWriter sw = new StringWriter();
            lastError.printStackTrace(new PrintWriter(sw));
            String trace = sw.toString();
            extra.put("stackTrace", trace.length() > 4000 ? trace.substring(0, 4000) : trace);
            incident("crash", String.valueOf(lastError), extra);
        }
        closed = true;
        dumper.cancel();
        io.shutdown();
    }

    // ------------------------------------------------------------------ requests

    private void pollRequests() {
        if (closed) return;
        long now = System.currentTimeMillis();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(requests, "*.json")) {
            for (Path p : ds) {
                String id = p.getFileName().toString().replaceFirst("\\.json$", "");
                if (queued.contains(id)) continue;
                try {
                    if (now - Files.getLastModifiedTime(p).toMillis() > REQUEST_MAX_AGE_MS) {
                        Files.deleteIfExists(p);
                        continue;
                    }
                    Object body = Json.parse(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                    Files.deleteIfExists(p);
                    if (!(body instanceof Map)) {
                        write(responses.resolve(id + ".json"), Json.write(error("request must be a JSON object")));
                        continue;
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> b = (Map<String, Object>) body;
                    queued.add(id);
                    pending.add(new Request(id, b));
                } catch (IOException | IllegalArgumentException e) {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                        // nothing to do
                    }
                    write(responses.resolve(id + ".json"), Json.write(error("bad request: " + e.getMessage())));
                }
            }
        } catch (NoSuchFileException e) {
            // folders not created yet
        } catch (IOException | RuntimeException e) {
            say("request poll failed: " + e);
        }
    }

    /** Client thread. */
    private void answer(Request r) {
        queued.remove(r.id);
        Map<String, Object> res;
        try {
            Object data = handle(r.body);
            res = new LinkedHashMap<>();
            res.put("ok", true);
            res.put("data", data);
        } catch (RuntimeException e) {
            res = error(e.toString());
        }
        String json = Json.write(res);
        io.execute(() -> write(responses.resolve(r.id + ".json"), json));
    }

    private Object handle(Map<String, Object> b) {
        String type = str(b.get("type"));
        switch (type) {
            case "scene":
                return snap.scene(str(b.get("name")), str(b.get("kind")), num(b.get("radius"), 15), num(b.get("limit"), 20));
            case "var": {
                Map<String, Object> m = new LinkedHashMap<>();
                if (b.get("varbit") != null) {
                    int id = num(b.get("varbit"), -1);
                    m.put("varbit", id);
                    m.put("value", client.getVarbitValue(id));
                } else if (b.get("varp") != null) {
                    int id = num(b.get("varp"), -1);
                    m.put("varp", id);
                    m.put("value", client.getVarpValue(id));
                } else {
                    throw new IllegalArgumentException("var needs varbit or varp");
                }
                return m;
            }
            case "state": {
                Map<String, Object> m = snap.state();
                m.put("extra", extra());
                synchronized (logLines) {
                    m.put("log", new ArrayList<>(logLines));
                }
                m.put("cacheDump", dumper.progress());
                return m;
            }
            case "widget":
                return snap.widget(num(b.get("group"), -1), num(b.get("child"), -1));
            case "dump_cache": {
                dumper.start();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("started", true);
                return m;
            }
            case "ping": {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("script", script);
                m.put("version", VERSION);
                m.put("ticks", ticks);
                return m;
            }
            default:
                throw new IllegalArgumentException("unknown request type: " + type);
        }
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> extra() {
        Supplier<Map<String, Object>> s = state;
        if (s == null) return null;
        try {
            return s.get();
        } catch (RuntimeException e) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("stateError", e.toString());
            return m;
        }
    }

    private static Map<String, Object> error(String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("error", msg);
        return m;
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static int num(Object o, int def) {
        if (o instanceof Number) return ((Number) o).intValue();
        try {
            return o == null ? def : Integer.parseInt(o.toString().trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void write(Path f, String text) {
        try {
            writeAtomic(f, text);
        } catch (IOException e) {
            say("write failed " + f + ": " + e);
        }
    }

    /** Writes f.tmp then renames it over f, so readers never see a partial file. */
    static void writeAtomic(Path f, String text) throws IOException {
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.write(tmp, text.getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void say(String msg) {
        try {
            out.accept("[claude-bridge] " + msg);
        } catch (RuntimeException ignored) {
            // logging must never stop the script
        }
    }
}
```

- [ ] **Step 3: Compile the whole package against the RuneLite API**

```bash
cd ~/.runelite/pureapi/claude-bridge
rm -rf out/check && mkdir -p out/check
javac -d out/check -cp ~/.runelite/pureapi/lib/runelite-api-1.13.9.jar java/claudebridge/*.java
```
Expected: no errors.

- [ ] **Step 4: Re-run the Json test** (unchanged, guards against accidental edits)

```bash
rm -rf out/test && mkdir -p out/test
javac -d out/test java/claudebridge/Json.java java/test/JsonTest.java && java -cp out/test JsonTest
```
Expected: `JsonTest: all passed`.

- [ ] **Step 5: Commit and push**

```bash
git add java/claudebridge/ClaudeBridge.java java/claudebridge/VERSION
git commit -m "ClaudeBridge: incidents, watchdog, live requests, cache dump wiring" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
git push
```

---

### Task 6: MCP server (Python)

**Files:**
- Create: `plugin/server.py`
- Test: `plugin/tests/test_server.py`

- [ ] **Step 1: Write the failing tests** (`plugin/tests/test_server.py`)

```python
import io
import json
import os
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import server  # noqa: E402
import watch  # noqa: E402


def put(path, obj, mtime=None):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(obj), encoding="utf-8")
    if mtime is not None:
        os.utime(path, (mtime, mtime))


class BridgeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        os.environ["CLAUDE_BRIDGE_DIR"] = str(self.root)
        self.inc = self.root / "demo" / "incidents"

    def tearDown(self):
        os.environ.pop("CLAUDE_BRIDGE_DIR", None)
        self.tmp.cleanup()

    def two_incidents(self):
        put(self.inc / "20261202-100000-failed.json",
            {"script": "demo", "trigger": "failed", "summary": "step a", "resolved": False}, 1000)
        put(self.inc / "20261202-100100-stuck.json",
            {"script": "demo", "trigger": "stuck", "summary": "step b", "resolved": True}, 2000)

    def test_latest_skips_resolved(self):
        self.two_incidents()
        d = server.latest_incident()
        self.assertEqual("failed", d["trigger"])
        self.assertTrue(d["file"].endswith("failed.json"))
        self.assertEqual("stuck", server.latest_incident(include_resolved=True)["trigger"])

    def test_list_newest_first(self):
        self.two_incidents()
        rows = server.list_incidents()
        self.assertEqual(["stuck", "failed"], [r["trigger"] for r in rows])
        self.assertEqual(1, len(server.list_incidents(limit=1)))

    def test_resolve(self):
        self.two_incidents()
        server.resolve_incident("20261202-100000-failed", "fixed the NPC name")
        d = json.loads((self.inc / "20261202-100000-failed.json").read_text(encoding="utf-8"))
        self.assertTrue(d["resolved"])
        self.assertEqual("fixed the NPC name", d["resolvedNote"])
        self.assertEqual({"none": True}, server.latest_incident())

    def test_default_script_needs_a_script(self):
        with self.assertRaises(server.ToolError):
            server.default_script(None)
        (self.root / "a").mkdir()
        (self.root / "b").mkdir()
        with self.assertRaises(server.ToolError):
            server.default_script(None)
        self.assertEqual("x", server.default_script("x"))

    def test_query_timeout_removes_request(self):
        (self.root / "demo").mkdir()
        with self.assertRaises(server.ToolError) as cm:
            server.query("demo", {"type": "ping"}, timeout=0.3)
        self.assertIn("client not running", str(cm.exception))
        self.assertEqual([], list((self.root / "demo" / "requests").glob("*.json")))

    def test_query_answered(self):
        req_dir = self.root / "demo" / "requests"
        res_dir = self.root / "demo" / "responses"
        req_dir.mkdir(parents=True)

        def fake_client():
            for _ in range(50):
                reqs = list(req_dir.glob("*.json"))
                if reqs:
                    body = json.loads(reqs[0].read_text(encoding="utf-8"))
                    reqs[0].unlink()
                    put(res_dir / reqs[0].name, {"ok": True, "data": {"echo": body["type"]}})
                    return
                time.sleep(0.05)

        t = threading.Thread(target=fake_client)
        t.start()
        self.assertEqual({"echo": "ping"}, server.query("demo", {"type": "ping"}, timeout=3))
        t.join()
        self.assertEqual([], list(res_dir.glob("*.json")))

    def test_query_error_response(self):
        req_dir = self.root / "demo" / "requests"
        res_dir = self.root / "demo" / "responses"
        req_dir.mkdir(parents=True)

        def fake_client():
            for _ in range(50):
                reqs = list(req_dir.glob("*.json"))
                if reqs:
                    reqs[0].unlink()
                    put(res_dir / reqs[0].name, {"ok": False, "error": "unknown request type: x"})
                    return
                time.sleep(0.05)

        t = threading.Thread(target=fake_client)
        t.start()
        with self.assertRaises(server.ToolError) as cm:
            server.query("demo", {"type": "x"}, timeout=3)
        t.join()
        self.assertIn("unknown request type", str(cm.exception))

    def test_cache_search_and_get(self):
        f = self.root / "cache" / "items.tsv"
        f.parent.mkdir(parents=True)
        f.write_text("id\tname\tactions\tmembers\tnoted\tplaceholder\n"
                     "1265\tBronze pickaxe\tWield|Drop\tfalse\tfalse\tfalse\n"
                     "1267\tIron pickaxe\tWield|Drop\tfalse\tfalse\tfalse\n"
                     "1351\tBronze axe\tWield|Drop\tfalse\tfalse\tfalse\n", encoding="utf-8")
        rows = server.cache_search("item", "pickaxe")
        self.assertEqual(["1265", "1267"], [r["id"] for r in rows])
        self.assertEqual(1, len(server.cache_search("items", "pickaxe", limit=1)))
        self.assertEqual("Bronze axe", server.cache_get("item", 1351)["name"])
        with self.assertRaises(server.ToolError):
            server.cache_search("spell", "x")
        with self.assertRaises(server.ToolError):
            server.cache_search("npc", "x")  # no npcs.tsv yet
        with self.assertRaises(server.ToolError):
            server.cache_search("item", "(")  # bad regex

    def test_mcp_roundtrip(self):
        self.two_incidents()
        init = server.handle({"jsonrpc": "2.0", "id": 1, "method": "initialize",
                              "params": {"protocolVersion": "2025-06-18"}})
        self.assertEqual("2025-06-18", init["result"]["protocolVersion"])
        self.assertIsNone(server.handle({"jsonrpc": "2.0", "method": "notifications/initialized"}))
        names = [t["name"] for t in server.handle({"jsonrpc": "2.0", "id": 2, "method": "tools/list"})["result"]["tools"]]
        self.assertIn("latest_incident", names)
        self.assertIn("cache_search", names)
        call = server.handle({"jsonrpc": "2.0", "id": 3, "method": "tools/call",
                              "params": {"name": "latest_incident", "arguments": {}}})
        self.assertEqual("failed", json.loads(call["result"]["content"][0]["text"])["trigger"])
        bad = server.handle({"jsonrpc": "2.0", "id": 4, "method": "tools/call",
                             "params": {"name": "cache_search", "arguments": {"kind": "spell", "pattern": "x"}}})
        self.assertTrue(bad["result"]["isError"])
        self.assertEqual(-32601, server.handle({"jsonrpc": "2.0", "id": 5, "method": "nope"})["error"]["code"])

    def test_watch_scan_reports_new_unresolved_once(self):
        self.two_incidents()
        seen, out = set(), io.StringIO()
        watch.scan(seen, out)
        lines = out.getvalue().splitlines()
        self.assertEqual(1, len(lines))
        self.assertTrue(lines[0].startswith("INCIDENT demo "))
        self.assertIn("failed", lines[0])
        watch.scan(seen, out)
        self.assertEqual(1, len(out.getvalue().splitlines()))


if __name__ == "__main__":
    unittest.main()
```

- [ ] **Step 2: Run them to see them fail**

```bash
cd ~/.runelite/pureapi/claude-bridge/plugin
python -m unittest discover -s tests -v
```
Expected: `ModuleNotFoundError: No module named 'server'`.

- [ ] **Step 3: Write `plugin/server.py`**

```python
#!/usr/bin/env python3
"""Claude Bridge MCP server: stdio JSON-RPC 2.0, Python stdlib only.

Reads incidents and the cache index written by the claudebridge Java package, and sends live
queries to a running script through request/response files.
"""
import json
import os
import re
import sys
import time
import uuid
from pathlib import Path

VERSION = "0.1.0"
PROTOCOL = "2025-06-18"
QUERY_TIMEOUT = 5.0
KINDS = {"item": "items", "items": "items", "npc": "npcs", "npcs": "npcs",
         "object": "objects", "objects": "objects"}


class ToolError(Exception):
    pass


def root():
    env = os.environ.get("CLAUDE_BRIDGE_DIR")
    return Path(env) if env else Path.home() / ".runelite" / "pureapi" / "claude-bridge" / "data"


def scripts():
    r = root()
    if not r.is_dir():
        return []
    return sorted(p.name for p in r.iterdir() if p.is_dir() and p.name != "cache")


def incident_files(script=None):
    files = []
    for s in ([script] if script else scripts()):
        d = root() / s / "incidents"
        if d.is_dir():
            files.extend(d.glob("*.json"))
    return sorted(files, key=lambda p: (p.stat().st_mtime, p.name))


def load(p):
    return json.loads(Path(p).read_text(encoding="utf-8"))


def write_atomic(p, obj):
    p = Path(p)
    p.parent.mkdir(parents=True, exist_ok=True)
    tmp = p.with_name(p.name + ".tmp")
    tmp.write_text(json.dumps(obj, separators=(",", ":")), encoding="utf-8")
    os.replace(tmp, p)


def default_script(script):
    if script:
        return script
    files = incident_files()
    if files:
        return files[-1].parent.parent.name
    s = scripts()
    if len(s) == 1:
        return s[0]
    raise ToolError("pass script: one of " + ", ".join(s) if s else "no script has used the bridge yet")


# ---------------------------------------------------------------- incidents

def latest_incident(script=None, include_resolved=False):
    for p in reversed(incident_files(script)):
        d = load(p)
        if include_resolved or not d.get("resolved"):
            d["file"] = str(p)
            return d
    return {"none": True}


def list_incidents(script=None, limit=10):
    out = []
    for p in reversed(incident_files(script)):
        d = load(p)
        out.append({"file": str(p), "script": d.get("script"), "trigger": d.get("trigger"),
                    "summary": d.get("summary"), "time": d.get("time"), "resolved": d.get("resolved", False)})
        if len(out) >= int(limit):
            break
    return out


def find_incident(file):
    p = Path(file)
    if p.is_file():
        return p
    for q in incident_files():
        if q.name == file or q.stem == file:
            return q
    raise ToolError("no incident " + str(file))


def resolve_incident(file, note=""):
    p = find_incident(file)
    d = load(p)
    d["resolved"] = True
    d["resolvedNote"] = note
    d["resolvedAt"] = time.strftime("%Y-%m-%dT%H:%M:%S")
    write_atomic(p, d)
    return {"resolved": str(p)}


# ---------------------------------------------------------------- live queries

def query(script, body, timeout=None):
    s = default_script(script)
    base = root() / s
    rid = uuid.uuid4().hex[:12]
    req = base / "requests" / (rid + ".json")
    res = base / "responses" / (rid + ".json")
    write_atomic(req, body)
    wait = QUERY_TIMEOUT if timeout is None else timeout
    deadline = time.time() + wait
    while time.time() < deadline:
        if res.is_file():
            try:
                data = load(res)
            except (ValueError, OSError):
                time.sleep(0.05)
                continue
            res.unlink(missing_ok=True)
            if not data.get("ok"):
                raise ToolError(data.get("error", "request failed"))
            return data.get("data")
        time.sleep(0.05)
    req.unlink(missing_ok=True)
    raise ToolError("client not running or script stopped (no answer from %s in %gs)" % (s, wait))


def query_scene(name=None, kind="all", radius=15, limit=20, script=None):
    return query(script, {"type": "scene", "name": name or "", "kind": kind, "radius": radius, "limit": limit})


def query_var(varbit=None, varp=None, script=None):
    if varbit is None and varp is None:
        raise ToolError("pass varbit or varp")
    body = {"type": "var"}
    if varbit is not None:
        body["varbit"] = varbit
    else:
        body["varp"] = varp
    return query(script, body)


def game_state(script=None):
    return query(script, {"type": "state"})


def query_widget(group, child, script=None):
    return query(script, {"type": "widget", "group": group, "child": child})


def dump_cache(script=None):
    return query(script, {"type": "dump_cache"})


# ---------------------------------------------------------------- cache index

def cache_file(kind):
    k = KINDS.get(str(kind).lower())
    if not k:
        raise ToolError("kind is item, npc or object")
    f = root() / "cache" / (k + ".tsv")
    if not f.is_file():
        raise ToolError("no cache index yet: run dump_cache with the game open")
    return f


def rows(f):
    with f.open(encoding="utf-8") as fh:
        header = fh.readline().rstrip("\n").split("\t")
        for line in fh:
            yield dict(zip(header, line.rstrip("\n").split("\t")))


def cache_search(kind, pattern, limit=30):
    f = cache_file(kind)
    try:
        rx = re.compile(pattern, re.I)
    except re.error as e:
        raise ToolError("bad pattern: %s" % e)
    cap = max(1, min(int(limit), 30))
    out = []
    for r in rows(f):
        if rx.search(r.get("name", "")) or rx.search(r.get("actions", "")):
            out.append(r)
            if len(out) >= cap:
                break
    return out


def cache_get(kind, id):
    want = str(int(id))
    for r in rows(cache_file(kind)):
        if r.get("id") == want:
            return r
    raise ToolError("no %s with id %s" % (kind, want))


# ---------------------------------------------------------------- MCP

def _schema(props, required=()):
    return {"type": "object", "properties": props, "required": list(required)}


S = {"type": "string"}
I = {"type": "integer"}
B = {"type": "boolean"}
SCRIPT = {"type": "string", "description": "script id, e.g. quest-speedrunning; default: newest incident's"}

TOOLS = [
    {"name": "latest_incident", "description": "Newest unresolved incident (compact JSON: trigger, summary, extra, log, dialogue, player, inventory, equipment, scene).",
     "inputSchema": _schema({"script": SCRIPT, "include_resolved": B})},
    {"name": "list_incidents", "description": "Incident summaries, newest first.",
     "inputSchema": _schema({"script": SCRIPT, "limit": I})},
    {"name": "resolve_incident", "description": "Mark an incident resolved with a one-line note (file path or name).",
     "inputSchema": _schema({"file": S, "note": S}, ["file"])},
    {"name": "query_scene", "description": "Live: nearest NPCs/objects/ground items (id, name, actions, tile, distance). kind: npc, object, ground or all.",
     "inputSchema": _schema({"name": S, "kind": S, "radius": I, "limit": I, "script": SCRIPT})},
    {"name": "query_var", "description": "Live: a varbit or varp value.",
     "inputSchema": _schema({"varbit": I, "varp": I, "script": SCRIPT})},
    {"name": "game_state", "description": "Live: player, inventory, equipment, dialogue, script state and recent log.",
     "inputSchema": _schema({"script": SCRIPT})},
    {"name": "query_widget", "description": "Live: a widget's text, actions and visibility.",
     "inputSchema": _schema({"group": I, "child": I, "script": SCRIPT}, ["group", "child"])},
    {"name": "dump_cache", "description": "Live: start dumping item/NPC/object definitions to the cache index (takes ~30 s in game).",
     "inputSchema": _schema({"script": SCRIPT})},
    {"name": "cache_search", "description": "Search the cache index by regex on name or actions. kind: item, npc or object. Max 30 rows.",
     "inputSchema": _schema({"kind": S, "pattern": S, "limit": I}, ["kind", "pattern"])},
    {"name": "cache_get", "description": "One cache index row by id.",
     "inputSchema": _schema({"kind": S, "id": I}, ["kind", "id"])},
]

FUNCS = {
    "latest_incident": latest_incident, "list_incidents": list_incidents, "resolve_incident": resolve_incident,
    "query_scene": query_scene, "query_var": query_var, "game_state": game_state, "query_widget": query_widget,
    "dump_cache": dump_cache, "cache_search": cache_search, "cache_get": cache_get,
}


def _result(mid, result):
    return {"jsonrpc": "2.0", "id": mid, "result": result}


def _error(mid, code, message):
    return {"jsonrpc": "2.0", "id": mid, "error": {"code": code, "message": message}}


def handle(msg):
    method = msg.get("method")
    mid = msg.get("id")
    if method == "initialize":
        version = (msg.get("params") or {}).get("protocolVersion", PROTOCOL)
        return _result(mid, {"protocolVersion": version, "capabilities": {"tools": {}},
                             "serverInfo": {"name": "claude-bridge", "version": VERSION}})
    if method == "tools/list":
        return _result(mid, {"tools": TOOLS})
    if method == "tools/call":
        params = msg.get("params") or {}
        fn = FUNCS.get(params.get("name"))
        if fn is None:
            return _error(mid, -32602, "unknown tool %s" % params.get("name"))
        try:
            data = fn(**(params.get("arguments") or {}))
            text = json.dumps(data, separators=(",", ":"))
            return _result(mid, {"content": [{"type": "text", "text": text}]})
        except (ToolError, TypeError, ValueError, OSError) as e:
            return _result(mid, {"content": [{"type": "text", "text": str(e)}], "isError": True})
    if method == "ping":
        return _result(mid, {})
    if mid is None:
        return None  # notification
    return _error(mid, -32601, "method not found: %s" % method)


def main():
    sys.stdin.reconfigure(encoding="utf-8")
    sys.stdout.reconfigure(encoding="utf-8")
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except ValueError:
            continue
        reply = handle(msg)
        if reply is not None:
            sys.stdout.write(json.dumps(reply) + "\n")
            sys.stdout.flush()


if __name__ == "__main__":
    main()
```

- [ ] **Step 4: Write `plugin/watch.py`** (the tests import it)

```python
#!/usr/bin/env python3
"""Prints one line per new unresolved Claude Bridge incident, for the Monitor tool."""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import server  # noqa: E402


def scan(seen, out):
    for p in server.incident_files():
        if p in seen:
            continue
        try:
            d = server.load(p)
        except (ValueError, OSError):
            continue
        seen.add(p)
        if d.get("resolved"):
            continue
        summary = (d.get("summary") or "").replace("\n", " ")[:200]
        out.write("INCIDENT %s %s %s %s\n" % (d.get("script"), p, d.get("trigger"), summary))
        out.flush()


def main(interval=2.0):
    sys.stdout.reconfigure(encoding="utf-8")
    print("watching " + str(server.root()), flush=True)
    seen = set()
    while True:
        scan(seen, sys.stdout)
        time.sleep(interval)


if __name__ == "__main__":
    main()
```

- [ ] **Step 5: Run the tests**

```bash
cd ~/.runelite/pureapi/claude-bridge/plugin
python -m unittest discover -s tests -v
```
Expected: `Ran 11 tests ... OK`.

- [ ] **Step 6: Smoke-test the stdio loop**

```bash
cd ~/.runelite/pureapi/claude-bridge/plugin
printf '%s\n' '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}' '{"jsonrpc":"2.0","id":2,"method":"tools/list"}' | python server.py
```
Expected: two JSON lines; the second lists 10 tools.

- [ ] **Step 7: Commit and push**

```bash
cd ~/.runelite/pureapi/claude-bridge
git add plugin/server.py plugin/watch.py plugin/tests/test_server.py
git commit -m "MCP server and incident watcher" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
git push
```

---

### Task 7: Plugin manifest, commands and skill

**Files:**
- Create: `plugin/.claude-plugin/plugin.json`
- Create: `plugin/.mcp.json`
- Create: `plugin/commands/bridge-watch.md`
- Create: `plugin/commands/bridge-install.md`
- Create: `plugin/skills/bridge-incident/SKILL.md`
- Create: `.claude-plugin/marketplace.json` (repo root)

- [ ] **Step 1: `plugin/.claude-plugin/plugin.json`**

```json
{
  "name": "claude-bridge",
  "version": "0.1.0",
  "description": "Watch PureApi scripts: incidents, live game queries and a game cache index for Claude.",
  "author": { "name": "OccultMafia" }
}
```

- [ ] **Step 2: `plugin/.mcp.json`**

```json
{
  "mcpServers": {
    "claude-bridge": {
      "command": "python",
      "args": ["${CLAUDE_PLUGIN_ROOT}/server.py"]
    }
  }
}
```

- [ ] **Step 3: `.claude-plugin/marketplace.json`** (repo root)

```json
{
  "name": "claude-bridge",
  "owner": { "name": "OccultMafia" },
  "plugins": [
    {
      "name": "claude-bridge",
      "source": "./plugin",
      "description": "Watch PureApi scripts and step in when something goes wrong."
    }
  ]
}
```

- [ ] **Step 4: `plugin/commands/bridge-watch.md`**

```markdown
---
description: Watch PureApi scripts for Claude Bridge incidents and handle each one as it arrives
---

Start the incident watcher with the Monitor tool, as a persistent monitor (it runs until the
session ends):

    python "${CLAUDE_PLUGIN_ROOT}/watch.py"

The first line, `watching <folder>`, is startup output. Every later line has the form
`INCIDENT <script> <file> <trigger> <summary>`: a script went wrong. For each one, use the
`bridge-incident` skill to handle it.

Between incidents do nothing and write nothing: waiting costs no tokens. Tell the user in one line
that the watcher is running.
```

- [ ] **Step 5: `plugin/commands/bridge-install.md`**

```markdown
---
description: Copy or update the Claude Bridge Java package in a PureApi script folder
argument-hint: <script folder name>
---

Install or update the `claudebridge` package in the PureApi script folder "$ARGUMENTS".

1. Source: `${CLAUDE_PLUGIN_ROOT}/../java/claudebridge/` (read its `VERSION`). Target:
   `~/.runelite/pureapi/scripts/$ARGUMENTS/claudebridge/`. If the script folder doesn't exist,
   list the folders in `~/.runelite/pureapi/scripts/` and ask which one.
2. If the target's `VERSION` equals the source's, say it is up to date and stop. Otherwise copy
   every file from the source over the target and report `old -> new` (or `new install`).
3. If no `.java` file in the script folder creates `new ClaudeBridge(`, show the wiring from the
   "Use from a script" section of `${CLAUDE_PLUGIN_ROOT}/../README.md`, adapted to that script's
   main class (its `onStart`, `onLoop`, `onStop`), and offer to add it. The script must be marked
   Trusted on its Scripter page.
4. If the script folder is a git repository, commit `Update claudebridge to <version>` and push.
```

- [ ] **Step 6: `plugin/skills/bridge-incident/SKILL.md`**

```markdown
---
name: bridge-incident
description: Handle a Claude Bridge incident from a PureApi script - an INCIDENT line from the bridge watcher, or the user asking why a bridged script failed or got stuck. Reads the compact incident, checks names and ids against the live game and the cache index, fixes the script, commits, resolves the incident and tells the user what to do next.
---

# Handling a Claude Bridge incident

Tokens matter. Use the claude-bridge MCP tools; never Read or cat incident folders, cache TSV
files or whole logs.

1. **Read it.** `latest_incident` (or `list_incidents` and the file from the INCIDENT line). Note
   `trigger`, `summary`, `extra` (script context), `log`, `dialogue`, `player`, `inventory`,
   `scene`.
2. **Find the script.** The folder under `~/.runelite/pureapi/scripts/` whose code has
   `new ClaudeBridge("<script>"`. If it has a project skill for incidents (a
   `.claude/skills/*incident*/SKILL.md`), follow that skill from here instead.
3. **Diagnose.** Compare what the script tried with what the game shows:
   - wrong NPC, object or item name, or a wrong action: the incident's `scene`, then
     `query_scene(name=...)` and `cache_search(kind, pattern)`;
   - a wrong varbit or varp: `query_var`;
   - an unexpected dialogue: `dialogue.options` in the incident or `game_state`.
   Live tools need the game open with the script running. If they report "client not running",
   work from the incident alone.
4. **Fix the smallest thing that explains it.** With Hot Reload on, every save recompiles and
   restarts the script: finish a change before saving files that depend on each other.
5. **Check.** Run the script's own tests or checks if its README or AGENTS.md lists any.
6. **Commit and push** with a message that names the cause, following the user's git rules.
7. **Resolve.** `resolve_incident(file, note)` with a one-line cause and fix.
8. **Report** in 2 to 4 lines: the cause, the fix, and what the user should do now (for example
   press Resume). Don't claim it works in game: you can't run the game.

If the incident doesn't show the cause, say what you checked and ask for what would settle it (the
Scripter output, a screenshot, or the user doing the step by hand while you query the scene).
```

- [ ] **Step 7: Validate the JSON files and commit**

```bash
cd ~/.runelite/pureapi/claude-bridge
python -c "import json;[json.load(open(f)) for f in ['plugin/.claude-plugin/plugin.json','plugin/.mcp.json','.claude-plugin/marketplace.json']];print('json ok')"
git add plugin/.claude-plugin plugin/.mcp.json plugin/commands plugin/skills .claude-plugin
git commit -m "Plugin manifest, local marketplace, watch/install commands, incident skill" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
git push
```
Expected: `json ok`.

---

### Task 8: Quest Speedrunning: IncidentWatch (TDD in the core)

Work in `~/.runelite/pureapi/scripts/Quest Speedrunning`.

**Files:**
- Modify: `speedrun/core/engine/Engine.java` (field near `stepStartTick` at line ~99; `enterStep` at line ~709; getters near `now()` at line ~864)
- Create: `speedrun/core/engine/IncidentWatch.java`
- Modify: `speedrun/core/test/SelfTests.java` (new group, registered where the other groups are)

- [ ] **Step 1: Look at the test helpers you'll use**

Read `speedrun/core/test/SelfTests.java` around `static void ticks(Engine e, FakeGame g, int n)`
(~line 676), `engine(...)` and `engineRoute()` (~line 637), and how groups are registered (search
for `pace(t);` or `engine(t);` in `main`/`runAll`). Read `speedrun/core/test/FakeGame.java` for the
fields `dialogue`, `options`, `calls` and `give(...)`.

- [ ] **Step 2: Write the failing tests**: add this group to `SelfTests.java` and register it
next to `engine(t);`:

```java
    static void incidents(TestRunner t) {
        t.group("incidents");
        t.test("failed and recovering fire once each", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords()); // egg step: timeout 5, retries 2, never verified
            IncidentWatch w = new IncidentWatch();
            List<String> got = new ArrayList<>();
            for (int i = 0; i < 120; i++) {
                ticks(e, g, 1);
                IncidentWatch.Incident inc = w.check(e);
                if (inc != null) got.add(inc.trigger);
            }
            eq(EngineState.FAILED, e.state(), "egg step failed");
            eq(Arrays.asList("recovering", "failed"), got, "one recovering, then one failed");
        });
        t.test("no scripted answer fires no_answer", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.give("Egg", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            ticks(e, g, 3);
            g.dialogue = true;
            g.options.addAll(Arrays.asList("Sell me a cake", "Goodbye"));
            e.route().splits.get(1).steps.get(0).dialogueOptions.clear();
            ticks(e, g, 2);
            ok(e.isPaused(), "paused on the menu");
            IncidentWatch.Incident inc = w.check(e);
            eq("no_answer", inc == null ? null : inc.trigger, "no_answer");
            ok(w.check(e) == null, "only once");
        });
        t.test("stuck after the longer of 2x timeout and 200 ticks; not on manual steps", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.give("Egg", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            ticks(e, g, 3);
            g.dialogue = true; // endless spacebar dialogue: the step never times out or completes
            String first = null;
            long at = -1;
            for (int i = 0; i < 260 && first == null; i++) {
                ticks(e, g, 1);
                IncidentWatch.Incident inc = w.check(e);
                if (inc != null) {
                    first = inc.trigger;
                    at = e.ticksInStep();
                }
            }
            eq("stuck", first, "stuck fires");
            ok(at > IncidentWatch.STUCK_MIN_TICKS && at <= IncidentWatch.STUCK_MIN_TICKS + 2, "at ~200 ticks: " + at);

            Route m = engineRoute();
            m.splits.get(0).steps.get(0).action = new Action(ActionType.MANUAL);
            m.splits.get(0).steps.get(0).verify.clear();
            FakeGame g2 = new FakeGame();
            g2.give("Pot", 1);
            Engine e2 = engine(m, g2, new RunRecords());
            IncidentWatch w2 = new IncidentWatch();
            boolean any = false;
            for (int i = 0; i < 400; i++) {
                ticks(e2, g2, 1);
                if (w2.check(e2) != null) any = true;
            }
            ok(!any, "a manual step waiting for the user is not an incident");
        });
    }
```

Add `import speedrun.core.engine.IncidentWatch;` if `SelfTests` doesn't already import
`speedrun.core.engine.*`, and `java.util.List`/`ArrayList` if missing.

- [ ] **Step 3: Run the tests to see them fail**

```bash
cd "C:/Users/Lenny/.runelite/pureapi/scripts/Quest Speedrunning" && sh tools/route-tool.sh test 2>&1 | tail -5
```
Expected: compile error, `cannot find symbol: class IncidentWatch`.

- [ ] **Step 4: Add the step clock to `Engine.java`**

Next to `private long stepStartTick;`:
```java
    /** Tick the active step was entered (stepStartTick is reset by precondition waits). */
    private long stepEnteredTick;
```
In `enterStep(int i)`, after `stepStartTick = now;`:
```java
        stepEnteredTick = now;
```
Next to `public long now()`:
```java
    public long stepEnteredTick() {
        return stepEnteredTick;
    }

    /** Ticks since the active step was entered. */
    public long ticksInStep() {
        return stepIndex < 0 ? 0 : now - stepEnteredTick;
    }
```

- [ ] **Step 5: Write `speedrun/core/engine/IncidentWatch.java`**

```java
package speedrun.core.engine;

import java.util.HashSet;
import java.util.Set;
import speedrun.core.model.ActionType;
import speedrun.core.model.Step;

/**
 * Decides when a running attempt needs Claude. Each trigger fires at most once per step visit
 * (failed and no_answer once per attempt of that visit). Call check() after every engine tick.
 */
public final class IncidentWatch {
    public static final int STUCK_MIN_TICKS = 200;

    public static final class Incident {
        public final String trigger;
        public final String summary;

        Incident(String trigger, String summary) {
            this.trigger = trigger;
            this.summary = summary;
        }
    }

    private final Set<String> fired = new HashSet<>();

    public void reset() {
        fired.clear();
    }

    public Incident check(Engine e) {
        if (e == null || !e.isRunning()) return null;
        Step s = e.currentStep();
        if (s == null) return null;
        String visit = s.stepId + "@" + e.stepEnteredTick();
        if (e.rawState() == EngineState.FAILED) {
            return fire("failed", visit + "#" + e.attempt(), "step " + s.stepId + " failed: " + e.pausedReason());
        }
        if (e.isPaused() && e.pausedReason().startsWith("dialogue has no scripted answer")) {
            return fire("no_answer", visit + "#" + e.attempt(), "step " + s.stepId + ": dialogue has no scripted answer");
        }
        if (e.rawState() == EngineState.RECOVERING && e.attempt() >= 2) {
            return fire("recovering", visit, "step " + s.stepId + " recovering again (attempt " + e.attempt()
                    + "/" + s.retries + "): " + e.actionStatus());
        }
        boolean manual = s.action != null && s.action.type == ActionType.MANUAL;
        long limit = Math.max(2L * s.timeoutTicks, STUCK_MIN_TICKS);
        if (!manual && !e.isPaused() && e.ticksInStep() > limit) {
            return fire("stuck", visit, "step " + s.stepId + " running " + e.ticksInStep() + " ticks (limit " + limit + ")");
        }
        return null;
    }

    private Incident fire(String trigger, String key, String summary) {
        return fired.add(trigger + ":" + key) ? new Incident(trigger, summary) : null;
    }
}
```

- [ ] **Step 6: Run the tests**

```bash
sh tools/route-tool.sh test 2>&1 | tail -5
```
Expected: `49 passed, 0 failed`. If "failed and recovering" lists different triggers, print
`got` and the engine log (`e.recentLog(40)`) and check: `isRunning()` must be true while FAILED
(it is `isActive() && state != SETUP`; FAILED is active), and RECOVERING must be visible after
`ticks(...)` for at least one check. If recovery finishes within the same tick, check `attempt()`
on the PATHING/WAITING tick instead: change the condition to `e.attempt() >= 2 && e.rawState() !=
EngineState.FAILED` and re-run.

- [ ] **Step 7: Commit**

```bash
git add speedrun/core/engine/Engine.java speedrun/core/engine/IncidentWatch.java speedrun/core/test/SelfTests.java
git commit -m "IncidentWatch: failed, no_answer, recovering and stuck triggers" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 9: Quest Speedrunning: bridge wiring

**Files:**
- Create: `claudebridge/` (copy of `~/.runelite/pureapi/claude-bridge/java/claudebridge/`)
- Modify: `speedrun/core/route/RouteCodec.java` (public `stepToMap`)
- Modify: `Main.java`
- Modify: `SpeedrunSidePanel.java`

- [ ] **Step 1: Copy the package**

```bash
cd "C:/Users/Lenny/.runelite/pureapi/scripts/Quest Speedrunning"
mkdir -p claudebridge && cp ~/.runelite/pureapi/claude-bridge/java/claudebridge/* claudebridge/
ls claudebridge
```
Expected: `CacheDumper.java ClaudeBridge.java GameSnapshot.java Json.java VERSION`.

- [ ] **Step 2: Expose a step's JSON in `RouteCodec.java`**: after `public static Map<String, Object> toMap(Route r)`, add:

```java
    /** One step as route JSON (for incident reports). */
    public static Map<String, Object> stepToMap(Step s) {
        return step(s);
    }
```

- [ ] **Step 3: Wire `Main.java`**

Imports (with the others):
```java
import claudebridge.ClaudeBridge;
import speedrun.core.engine.IncidentWatch;
import speedrun.core.route.RouteCodec;
import speedrun.core.model.Step;
```
(skip any already imported).

Add `DUMP_CACHE` to `enum Cmd { ... SELF_TESTS }` → `..., SELF_TESTS, DUMP_CACHE }`.

Fields, after `private DataStore store;`:
```java
    private ClaudeBridge bridge;
    private final IncidentWatch incidents = new IncidentWatch();
```

In `onStart()`, right after `store = new DataStore(...)`:
```java
        bridge = new ClaudeBridge("quest-speedrunning", client, msg -> log("{}", msg))
                .noProgressTicks(0) // manual steps can take any time; IncidentWatch covers stuck steps
                .dialogue(this::dialogueSnapshot)
                .state(this::bridgeState);
```

Replace the body of `onLoop()` with a guarded version that ticks the bridge and checks incidents:
```java
    @Override
    public void onLoop() {
        try {
            bridge.tick();
            if ((engine == null || !engine.isActive()) && config.quest() != loadedQuest) loadRoute();
            if (engine != null) {
                syncOptions();
                engine.tick(view, port);
                if (!engine.isActive()) engine.updateReqs(view); // live checklist before Start
                afterTick();
                checkIncident();
                status(engine.state() + (engine.currentStep() != null ? ": " + engine.currentStep().title() : ""));
            } else {
                status(loadError == null ? "Idle" : loadError);
            }
            publish();
        } catch (RuntimeException ex) {
            if (bridge != null) bridge.error(ex);
            throw ex;
        }
    }
```

At the end of `onStop()`:
```java
        if (bridge != null) bridge.close();
```

In `handle(Cmd cmd)`, before `default:`:
```java
            case DUMP_CACHE:
                if (bridge != null) bridge.dumpCache();
                break;
```

In the engine listener's `onLog(String line)` (in the method that builds the `Engine`), after
`log("{}", line);`:
```java
                if (bridge != null) bridge.log(line);
```

New private methods (near `questInfo()`):
```java
    private void checkIncident() {
        IncidentWatch.Incident inc = incidents.check(engine);
        if (inc != null) bridge.incident(inc.trigger, inc.summary, bridgeState());
    }

    /** Script context for Claude Bridge incidents and state queries (client thread). */
    private Map<String, Object> bridgeState() {
        Map<String, Object> m = new LinkedHashMap<>();
        QuestInfo q = questInfo();
        m.put("quest", route == null ? null : route.questName);
        m.put("routeSlug", q == null ? null : q.slug());
        m.put("routeSource", routeSource);
        m.put("guideFile", q == null ? null : "guides/" + q.slug() + ".html");
        m.put("loadError", loadError);
        if (engine != null) {
            Map<String, Object> en = new LinkedHashMap<>();
            en.put("state", String.valueOf(engine.state()));
            en.put("pausedReason", engine.pausedReason());
            en.put("actionStatus", engine.actionStatus());
            en.put("attempt", engine.attempt());
            en.put("stepIndex", engine.stepIndex());
            en.put("stepCount", engine.stepCount());
            en.put("ticksInStep", engine.ticksInStep());
            m.put("engine", en);
            Step s = engine.currentStep();
            if (s != null && route != null) {
                m.put("step", RouteCodec.stepToMap(s));
                m.put("split", route.splits.get(engine.currentSplit()).name);
            }
            m.put("engineLog", engine.recentLog(30));
        }
        return m;
    }

    /** The open dialogue for Claude Bridge (client thread); null when none is open. */
    private Map<String, Object> dialogueSnapshot() {
        if (!api.dialogue.isOpen()) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("speaker", api.dialogue.getSpeaker());
        m.put("text", api.dialogue.getText());
        m.put("optionsTitle", api.dialogue.getOptionsTitle());
        m.put("options", api.dialogue.hasOptions() ? api.dialogue.getOptions() : new ArrayList<String>());
        return m;
    }
```
Add `java.util.ArrayList`, `java.util.LinkedHashMap` and `java.util.Map` imports if missing.

- [ ] **Step 4: Add the panel button in `SpeedrunSidePanel.java`**

Field, next to `selfTests`:
```java
    private final JButton dumpCache = button("Dump game cache");
```
Listener, next to `selfTests.addActionListener(...)`:
```java
        dumpCache.setToolTipText("Index item, NPC and object definitions for Claude (about 30 s)");
        dumpCache.addActionListener(e -> main.command(Main.Cmd.DUMP_CACHE));
```
Replace `p.add(grid(1, selfTests));` with:
```java
        p.add(grid(2, selfTests, dumpCache));
```

- [ ] **Step 5: Run the core tests and validate routes** (the in-client compile happens on save
with Hot Reload; the core must still pass)

```bash
sh tools/route-tool.sh test 2>&1 | tail -1
sh tools/route-tool.sh validate routes/*.json 2>&1 | grep -c ERROR
```
Expected: `49 passed, 0 failed` and `0`.

- [ ] **Step 6: Commit and push**

```bash
git add claudebridge speedrun/core/route/RouteCodec.java Main.java SpeedrunSidePanel.java
git commit -m "Wire Claude Bridge: incidents from IncidentWatch, live queries, cache dump button" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
git push
```

---

### Task 10: Quest Speedrunning: project skill and README

**Files:**
- Create: `.claude/skills/speedrun-incident/SKILL.md`
- Modify: `README.md` (new section before the route schema section)

- [ ] **Step 1: `.claude/skills/speedrun-incident/SKILL.md`**

```markdown
---
name: speedrun-incident
description: Fix a Quest Speedrunning route after a Claude Bridge incident (failed, no_answer, recovering, stuck). Used by bridge-incident for the quest-speedrunning script.
---

# Fixing a speedrun route from an incident

The incident's `extra` has `quest`, `routeSlug`, `routeSource`, `guideFile`, `engine`
(state, pausedReason, actionStatus, attempt, ticksInStep), `step` (the route JSON of the step,
with `sourceText`), `split` and `engineLog`.

1. Find the bullet: search `guides/<routeSlug>.html` for the step's directive (copy a distinctive
   part of `step.sourceText`, e.g. the `[[npc name=...` text). If `routeSource` is `user`, the
   route was compiled in the client: fix `~/.runelite/pureapi/quest-speedrun/routes/<slug>.json`
   instead and tell the user, since the bundled guide may need the same fix.
2. By trigger:
   - **failed / recovering:** the action didn't take effect. Check the name and option against
     the incident's `scene` and `query_scene(name=...)`; the object may be a wall (use the exact
     name and action listed). Check item names in `inventory`. A wrong tile: compare with the
     scene tile. A verify that can't hold: check it with `query_var` or the inventory.
   - **no_answer:** add the right answer from `dialogue.options` to the bullet with
     `[[options options="A|B"]]` (in the order they are asked).
   - **stuck:** read `engineLog`: a dialogue loop, a walk that never arrives (`walkerState` in
     the log), or a fight; raise the step timeout with `[[step timeout=N]]` only when the step is
     genuinely long.
3. Recompile and check:
   `sh tools/route-tool.sh compile guides/<slug>.html -o routes/<slug>.json --quest "<quest>"`,
   then `sh tools/route-tool.sh test` and `sh tools/route-tool.sh validate routes/<slug>.json`
   (no ERROR lines).
4. Commit `"<Quest> route: <what changed>"` and push. `resolve_incident` with the cause.
5. Tell the user: the cause, the fix, and to press **Reload route** if the run is stopped, or
   **Resume** (FAILED: Resume retries the step; Manual Advance skips it).
```

- [ ] **Step 2: README section** (insert before `## Route JSON schema (v1)`):

```markdown
## Claude Bridge

The script reports problems to a Claude Code session through
[Claude Bridge](https://github.com/OccultMafia/claude-bridge) (package `claudebridge/`, a copy;
update it with `/bridge-install "Quest Speedrunning"`). Needs Trusted mode.

- An incident is written when a step FAILS, a dialogue has no scripted answer, a step needs
  recovery a second time, or a non-manual step runs longer than the larger of twice its timeout
  and 200 ticks. Manual steps never raise one.
- Files: `~/.runelite/pureapi/claude-bridge/data/quest-speedrunning/`.
- **Dump game cache** (side panel) indexes item, NPC and object definitions for Claude (about
  30 s; redone automatically after a game update).
- In Claude Code run `/bridge-watch`; Claude fixes the route and tells you when to Resume.
```

- [ ] **Step 3: Commit and push**

```bash
git add .claude/skills/speedrun-incident/SKILL.md README.md
git commit -m "Speedrun incident skill and Claude Bridge README section" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
git push
```

---

### Task 11: Bridge README and install

**Files:**
- Modify: `~/.runelite/pureapi/claude-bridge/README.md`

- [ ] **Step 1: Write the README**

````markdown
# Claude Bridge

Lets a Claude Code session watch PureApi scripts at almost no token cost and step in when
something goes wrong. A script writes a compact incident file; a watcher wakes Claude; Claude reads
the incident, queries the live game and a game-cache index through MCP tools, fixes the script and
tells you what to do.

## Parts

- `java/claudebridge/`: the in-game package (RuneLite API only). Copied into each script folder.
- `plugin/`: the Claude Code plugin: MCP server (`server.py`), watcher (`watch.py`),
  `/bridge-watch`, `/bridge-install`, and the `bridge-incident` skill.

## Install the plugin

In Claude Code:

```
/plugin marketplace add C:\Users\Lenny\.runelite\pureapi\claude-bridge
/plugin install claude-bridge@claude-bridge
```

Or for one session: `claude --plugin-dir C:\Users\Lenny\.runelite\pureapi\claude-bridge\plugin`.
Needs Python 3 on PATH as `python`.

## Use from a script

Copy the package with `/bridge-install "<Script folder>"`, mark the script **Trusted**, then:

```java
import claudebridge.ClaudeBridge;

private ClaudeBridge bridge;

@Override public void onStart() {
    bridge = new ClaudeBridge("my-script", client, msg -> log("{}", msg))
            .noProgressTicks(200)                     // 0 turns the watchdog off
            .dialogue(this::dialogue)                 // optional: Map of speaker/text/options, or null
            .state(this::state);                      // optional: Map of script context
}
@Override public void onLoop() {
    try {
        bridge.tick();                                // first, every tick
        // ... the script's work; call bridge.progress() when it gets somewhere
        // and bridge.incident("trigger", "summary", null) on its own problems
    } catch (RuntimeException e) {
        bridge.error(e);                              // close() then writes a crash incident
        throw e;
    }
}
@Override public void onStop() { bridge.close(); }
```

With PureApi, a dialogue supplier looks like:

```java
private Map<String, Object> dialogue() {
    if (!api.dialogue.isOpen()) return null;
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("speaker", api.dialogue.getSpeaker());
    m.put("text", api.dialogue.getText());
    m.put("options", api.dialogue.hasOptions() ? api.dialogue.getOptions() : new ArrayList<String>());
    return m;
}
```

## Watch

In a Claude Code session: `/bridge-watch`. It waits for free until an incident arrives.

## Data

`~/.runelite/pureapi/claude-bridge/data/` (override with `CLAUDE_BRIDGE_DIR` for the plugin):

- `<script>/incidents/*.json`: one per problem, 3 to 6 KB.
- `<script>/requests`, `<script>/responses`: live queries (answered on the client thread, one per
  tick, dropped after 30 s).
- `cache/items.tsv`, `npcs.tsv`, `objects.tsv`, `meta.json`: the definition index, dumped on the
  first login after a game update or on request.

## MCP tools

`latest_incident`, `list_incidents`, `resolve_incident`, `query_scene`, `query_var`, `game_state`,
`query_widget`, `dump_cache`, `cache_search`, `cache_get`.

## Tests

```
cd plugin && python -m unittest discover -s tests -v
javac -d out/test java/claudebridge/Json.java java/test/JsonTest.java && java -cp out/test JsonTest
javac -d out/check -cp ~/.runelite/pureapi/lib/runelite-api-<version>.jar java/claudebridge/*.java
```
````

- [ ] **Step 2: Commit and push**

```bash
cd ~/.runelite/pureapi/claude-bridge
git add README.md
git commit -m "README: install, use from a script, data layout, tools" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
git push
```

- [ ] **Step 3: Hand the install to the user** (plugin installs are user actions): tell them to
run the two `/plugin` commands above, restart Claude Code if asked, then `/bridge-watch`, and to
save any Quest Speedrunning file (or toggle the script) so Hot Reload picks up the wiring. The
first login after that dumps the cache automatically (watch the Scripter output for
`[claude-bridge] cache dump done`).

---

### Task 12: Independent review

- [ ] **Step 1:** Spawn a reviewer agent (per the user's global rules) with both repos' diffs since
the plan started: the Java package (threading: client-thread-only reads, I/O on the executor,
atomic writes, throttles), the MCP server (protocol, timeouts, error paths), the watcher, the
Quest Speedrunning wiring (onLoop/onStop, null bridge before onStart finishes, the listener), and
`IncidentWatch`. Ask for concrete bugs with file:line.
- [ ] **Step 2:** Fix confirmed findings (re-running the relevant tests), commit, push, and report
to the user what was found and fixed.
