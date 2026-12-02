# Claude Bridge: design

Date: 2026-12-02. Status: approved in chat, awaiting spec review.

## Goal

Let a Claude Code session watch any PureApi script at near-zero token cost and step in only when
something goes wrong. Claude gets a compact incident report, can query the live game and a local
index of the game cache, fixes the script or its data, commits, and tells the user what to do next
(for Quest Speedrunning: press Resume). Claude never controls a run itself (no resume, advance or
clicks).

Quest Speedrunning is the first user; every part except its own triggers and route-fix skill is
script-agnostic.

## Decisions

- Wake-up: an open Claude Code session runs a watcher under the Monitor tool; nothing is spent
  until an incident file appears.
- Autonomy: Claude fixes and commits; the user resumes or restarts the script.
- Reusable: a separate project, `~/.runelite/pureapi/claude-bridge/` (beside `scripts/`, so the
  Scripter doesn't compile it as a script), own git repo and public GitHub repo `claude-bridge`.
- Game cache: read through the running client's definitions (no cache library), dumped once to
  TSV files shared by all scripts.
- Scripts using the bridge must be **Trusted** (files, I/O thread).

## Project layout

```
claude-bridge/
  java/claudebridge/          the in-game package, copied into each script folder
    ClaudeBridge.java         facade: folders, incidents, requests, watchdog
    GameSnapshot.java         player / inventory / dialogue / scene maps (client thread)
    CacheDumper.java          tick-sliced definition dump
    Json.java                 small JSON writer (no dependencies)
    VERSION                   bridge version, checked by /bridge-install
  plugin/                     the Claude Code plugin
    .claude-plugin/plugin.json
    .mcp.json                 -> python server.py
    server.py                 stdlib-only MCP server (stdio JSON-RPC)
    watch.py                  prints one line per new unresolved incident
    commands/bridge-watch.md      starts watch.py under Monitor
    commands/bridge-install.md    copies java/claudebridge into a script folder
    skills/bridge-incident/SKILL.md
    tests/test_server.py      against fixtures in tests/fixtures
  README.md
```

Plain script folders can't share classes, so each script carries a copy of
`claudebridge/` (a subfolder compiles as a package). `/bridge-install <script>` copies it and
reports when a script's copy is older than `VERSION`.

## 1. In-game package (`claudebridge`)

### Use from a script

```java
private ClaudeBridge bridge;

@Override public void onStart() {
    bridge = new ClaudeBridge("quest-speedrunning", client, msg -> log("{}", msg)) // script id, kebab-case
            .noProgressTicks(200)             // optional watchdog, default 200; 0 turns it off
            .dialogue(this::dialogue)         // optional: Map of speaker/text/options (RuneLite API only in the bridge)
            .state(this::state);              // optional: script context, read when needed
}
@Override public void onLoop() {
    bridge.tick();                            // requests, watchdog, cache dump; never blocks
    ...
    bridge.progress();                        // whenever the script gets somewhere
    bridge.incident("failed", "Step s02-10 failed: NPC not found", extra); // script's own triggers
}
@Override public void onStop() { bridge.close(); }
```

`bridge.error(throwable)` records an exception the script caught; `close()` writes a `crash`
incident when the script stops while an error is recorded. `extra` is a `Map<String, Object>` of
script-specific context (for Quest Speedrunning: route, step JSON, engine state, log lines).
`bridge.log(line)` keeps the last 30 lines for incidents. Incident files are named
`yyyyMMdd-HHmmss-SSS-<trigger>.json`.

### Folders

`~/.runelite/pureapi/claude-bridge/data/<script>/` with `incidents/`, `requests/`, `responses/`;
the shared index in `~/.runelite/pureapi/claude-bridge/data/cache/`. Every file is written to
`<name>.tmp` then renamed, so readers never see a partial file.

### Incidents

Built-in triggers (any script):

| Trigger | Condition |
|---|---|
| `no_progress` | `progress()` not called for `noProgressTicks` ticks while the script runs (paused by the break handler doesn't count) |
| `crash` | the script stops with an error recorded by `error(e)` |

A script adds its own with `incident(trigger, summary, extra)`. The bridge writes at most one
incident per trigger per 100 ticks, and the watchdog fires once until `progress()` is called again.

`incidents/<yyyyMMdd-HHmmss>-<trigger>.json`, target 3-6 KB:

- `script`, `trigger`, `summary`, `time`, `extra`
- `log`: last 30 `bridge.log` lines
- `dialogue`: open dialogue's speaker, text and options (or null)
- `player`: tile (real world tile inside instances), plane, run energy, hitpoints,
  animating/moving/interacting
- `inventory`, `equipment`: `[name, id, quantity]`
- `scene`: the 25 nearest NPCs, 25 nearest objects (all kinds incl. walls) and 10 nearest ground
  items, each `{id, name, actions, tile, distance}`
- `resolved`: false (the MCP tool sets it true with a note)

### Live queries

Claude writes `requests/<id>.json` (`{"type": ..., ...}`); the bridge polls the folder on its own
I/O thread every 600 ms, hands one request per tick to the client thread from `tick()`, and writes
`responses/<id>.json` (`{"ok": true, "data": ...}` or `{"ok": false, "error": ...}`), then deletes
the request. Request types:

- `scene`: `name` (substring, case-insensitive, optional), `kind` (npc/object/ground/all),
  `radius` (default 15), `limit` (default 20)
- `var`: `varbit` or `varp` id
- `state`: player, inventory, equipment, dialogue, script `extra` from the latest
  `bridge.state(map)` call
- `widget`: `group`, `child`: exists, hidden, text, name, actions
- `dump_cache`: starts the cache dump

Requests older than 30 s are dropped unanswered.

### Cache dump

Started by a `dump_cache` request or `bridge.dumpCache()` (a script may put it on a button). It
walks item, NPC and object ids through `client.getItemDefinition` / `getNpcDefinition` /
`getObjectDefinition`, 2,000 ids per tick on the client thread, writing on the I/O thread:

- `cache/items.tsv`: id, name, inventory actions, members, noted/placeholder flags
- `cache/npcs.tsv`: id, name, actions, combat level
- `cache/objects.tsv`: id, name, actions, size
- `cache/meta.json`: client revision, dump time, row counts

Rows named "null" with no actions are skipped. A dump is redone when the client revision changes.

## 2. Claude Code plugin

MCP tools (compact JSON; `script` is optional and defaults to the newest incident's script):

- `latest_incident(script)`, `list_incidents(script, limit)`, `resolve_incident(file, note)`
- `query_scene(name, kind, radius, limit, script)`, `query_var(varbit|varp, script)`,
  `game_state(script)`, `query_widget(group, child, script)`, `dump_cache(script)`: write a
  request, wait up to 5 s, else `{"error": "client not running or script stopped"}`
- `cache_search(kind, pattern, limit)`: regex over the TSV files, max 30 rows
- `cache_get(kind, id)`

Data root from `CLAUDE_BRIDGE_DIR`, default `~/.runelite/pureapi/claude-bridge/data`.

`watch.py`: polls every script's `incidents/` every 2 s and prints
`INCIDENT <script> <file> <trigger> <summary>` for each new unresolved file.

`bridge-incident` skill: read the incident, check names/options/ids against `query_scene` and
`cache_search`, find the script folder (`~/.runelite/pureapi/scripts/<name>`), apply the fix, run
the script's own checks if it has any, commit and push, `resolve_incident`, then tell the user
what changed and what to do next. A script can add a project skill with its own fix procedure;
the generic skill defers to it.

Installation: the plugin folder is added as a local plugin (local marketplace or
`--plugin-dir`); the README documents both.

## 3. Quest Speedrunning integration

- Copies `claudebridge/`, creates the bridge in `onStart`, calls `tick()` in `onLoop`, `progress()`
  when a step completes, `log()` for engine log lines, and `state(...)` each tick with route,
  step and engine state.
- Its triggers live in a pure core class `speedrun/core/engine/IncidentWatch.java`, unit-tested
  with `FakeGame`, at most one incident per step attempt:

| Trigger | Condition |
|---|---|
| `failed` | engine enters FAILED |
| `no_answer` | pause "dialogue has no scripted answer" |
| `recovering` | a step enters recovery for the 2nd time |
| `stuck` | the active non-manual step has run for the longer of 2x its timeout and 200 ticks without completing |

  Manual-step pauses are expected and are not incidents. The default step timeout is 25 ticks
  (15 s) of no visible effect, so `stuck` fires after 2 minutes on a default step. The bridge's
  generic `no_progress` watchdog is off for this script (`noProgressTicks(0)`), since manual
  steps can take any time.
- A side panel button "Dump game cache".
- A project skill `.claude/skills/speedrun-incident/SKILL.md`: change the step's `[[...]]`
  directive in `guides/<slug>.html` (or the route JSON for a user route), recompile with
  `tools/route-tool.sh compile`, run `tools/route-tool.sh test`, commit, push, and tell the user to
  press Resume. Engine-code causes are reported, not patched mid-run.

## 4. Errors and testing

- Bridge failures (I/O errors, malformed requests, a missing folder) are logged and never stop
  the script; every snapshot catches per-entity exceptions and skips that entity.
- `tests/test_server.py`: incident listing/resolving, cache search, query timeout with no client.
- Quest Speedrunning self-tests: `IncidentWatch` triggers and the one-per-attempt throttle.
- In-game behaviour (snapshots, requests, cache dump) is verified by the user running it.

## Out of scope

Claude resuming or advancing runs, sending clicks, reading the cache files directly, and sharing
one bridge instance between scripts running at the same time.
