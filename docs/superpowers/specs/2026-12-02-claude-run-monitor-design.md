# Claude run monitor: design

Date: 2026-12-02. Status: approved in chat, awaiting spec review.

## Goal

Let a Claude Code session watch speedrun attempts at near-zero token cost and step in only when
something goes wrong. When it does, Claude gets a compact incident report, can query the live game
and a local index of the game cache, fixes the route, commits, and tells the user to press Resume.
Claude never controls the run itself (no resume, advance or clicks).

## Decisions

- Wake-up: an open Claude Code session runs a watcher under the Monitor tool; nothing is spent
  until an incident file appears.
- Autonomy: Claude fixes the guide annotation / route, recompiles, tests, commits and pushes. The
  user resumes the run.
- Claude side: a local Claude Code plugin in this repo with a stdlib-only Python MCP server, a
  watcher, a `/speedrun-watch` command and a `speedrun-incident` skill.
- Game cache: read through the running client's definitions (no cache library), dumped once to
  TSV files Claude can search offline.
- The script needs **Trusted** mode (files, I/O thread), as it already does.

## 1. Bridge (in the script)

Folder: `~/.runelite/pureapi/quest-speedrun/claude/` with `incidents/`, `requests/`,
`responses/`, `cache/`. Every file is written to `<name>.tmp` then renamed, so readers never see a
partial file.

### Incidents

Triggers (at most one incident per step attempt):

| Trigger | Condition |
|---|---|
| `failed` | engine enters FAILED |
| `no_answer` | pause "dialogue has no scripted answer" |
| `recovering` | a step enters recovery for the 2nd time |
| `stuck` | the active non-manual step has run longer than 2x its timeout, or 200 ticks, without completing |

Manual-step pauses are expected and are not incidents.

`incidents/<yyyyMMdd-HHmmss>-<stepId>.json`, target 3-6 KB:

- `trigger`, `time`, `quest`, `routeSlug`, `routeSource` (bundled/user), `guideFile`
- `step`: the step's route JSON, its `sourceText`, index, split name
- `engine`: state, paused reason, action status, attempt, ticks in step
- `log`: last 30 engine log lines
- `dialogue`: open dialogue's speaker, text and options (or null)
- `player`: tile (real world tile inside instances), plane, run energy, hitpoints, animating/moving
- `inventory`, `equipment`: `[name, id, quantity]`
- `scene`: the 25 nearest NPCs, 25 nearest objects (all kinds incl. walls) and 10 nearest ground
  items, each `{id, name, actions, tile, distance}`; names/actions from the definitions
- `resolved`: false (the MCP tool sets it true with a note)

### Live queries

Claude writes `requests/<id>.json` (`{"type": ..., ...}`); the script polls the folder on its I/O
thread every 600 ms, hands one request per tick to the client thread, and writes
`responses/<id>.json` (`{"ok": true, "data": ...}` or `{"ok": false, "error": ...}`), then deletes
the request. Request types:

- `scene`: `name` (substring, case-insensitive, optional), `kind` (npc/object/ground/all),
  `radius` (default 15), `limit` (default 20)
- `var`: `varbit` or `varp` id
- `state`: player, inventory, equipment, dialogue, engine (as in an incident, without scene)
- `widget`: `group`, `child`: text, actions, visible

Requests older than 30 s are dropped unanswered.

### Cache dump

Side panel button "Dump game cache" (and the request type `dump_cache`). It walks item, NPC and
object ids through `client.getItemDefinition` / `getNpcDefinition` / `getObjectDefinition`, 2,000
ids per tick on the client thread, buffering rows and writing on the I/O thread:

- `cache/items.tsv`: id, name, inventory actions, members, noted/placeholder flags
- `cache/npcs.tsv`: id, name, actions, combat level
- `cache/objects.tsv`: id, name, actions, size
- `cache/meta.json`: client revision, dump time, row counts

Rows with name "null" and no actions are skipped. Progress is shown in the panel.

### Code layout

- `ClaudeBridge.java` (new): folders, incident writing, request polling, responses. Uses
  `DataStore`'s I/O thread.
- `GameSnapshot.java` (new): builds the incident/state/scene maps on the client thread.
- `CacheDumper.java` (new): the tick-sliced dump.
- `speedrun/core/engine/IncidentWatch.java` (new, pure core): decides when an incident fires from
  engine state each tick, so it is unit-testable with `FakeGame`.
- `Main.java`, `SpeedrunSidePanel.java`: wiring and the dump button.

## 2. Claude Code plugin (`claude-plugin/`)

```
claude-plugin/
  .claude-plugin/plugin.json
  .mcp.json                     -> python server.py
  server.py                     stdlib-only MCP (stdio JSON-RPC)
  watch.py                      prints one line per new unresolved incident
  commands/speedrun-watch.md    starts watch.py under Monitor
  skills/speedrun-incident/SKILL.md
  tests/test_server.py          against sample files in tests/fixtures
```

MCP tools (all return compact JSON):

- `latest_incident()`, `list_incidents(limit)`, `resolve_incident(file, note)`
- `query_scene(name, kind, radius, limit)`, `query_var(varbit|varp)`, `game_state()`,
  `query_widget(group, child)`: write a request, wait up to 5 s for the response, else
  `{"error": "client not running or script stopped"}`
- `cache_search(kind, pattern, limit)`: regex over the TSV files, max 30 rows
- `cache_get(kind, id)`

The data folder comes from `QS_DATA_DIR`, default `~/.runelite/pureapi/quest-speedrun`.

`watch.py`: polls `incidents/` every 2 s, prints `INCIDENT <file> <trigger> <quest> <stepId>` for
each new unresolved file, and keeps running.

Skill workflow: read the incident, check the failing names/options/ids against `scene` and
`cache_search`, change the step's `[[...]]` directive in `guides/<slug>.html` (or the route JSON
for a user route), recompile with `tools/route-tool.sh compile`, run `tools/route-tool.sh test`,
commit and push, `resolve_incident`, then tell the user what changed and to press Resume. If the
cause is in engine code, report it instead of patching mid-run.

Installation: add the folder as a local plugin (`/plugin` local marketplace or `--plugin-dir`);
the README documents both.

## 3. Errors and testing

- Bridge failures (I/O errors, malformed requests) are logged and never stop the script.
- Snapshots catch per-entity exceptions and skip that entity.
- Core self-tests: `IncidentWatch` triggers and the one-per-attempt throttle (FakeGame).
- `tests/test_server.py`: incident listing/resolving, cache search, query timeout with no client.
- In-game behaviour (snapshots, requests, cache dump) is verified by the user running it.

## Out of scope

Claude resuming or advancing runs, sending clicks, reading the cache files directly, and
monitoring scripts other than Quest Speedrunning.
