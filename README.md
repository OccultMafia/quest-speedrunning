# Quest Speedrunning

A PureApi Scripter script that runs OSRS quest speedrun routes against Diamond Trophy cutoffs,
with a docked RuneLite side panel and a compiler that turns step-by-step guide pages into route
JSON (in the client or offline).

> **Needs Trusted.** Mark the script Trusted on its Scripter page: it uses a Swing side panel,
> files and the network.
>
> **Status: MVP.** The core (parser, schema, validator, timing, engine) is unit-tested (45 tests).
> The in-game layer compiles against the RuneLite and PureApi jars but **has not run in the
> client yet**. All 15 bundled routes (`routes/*.json`) were compiled from the OSRS Wiki speedrun
> guides in `guides/`, annotated with `[[...]]` directives. Their NPC tiles, option names and item
> checks are untested in game, and split times are estimates, so none is a verified Diamond route
> yet. A MANUAL step that has verify checks completes by itself once they hold; the rest need
> Manual Advance.

## Architecture

```
 guide page (URL / .html)
   |  side panel "Compile URL / file"  (background thread)
   |  or tools/route-tool (offline, JDK 11+)
   v
 GuideParser -> Route -> RouteValidator -> ~/.runelite/pureapi/quest-speedrun/routes/<slug>.json
                                           (or bundled routes/<slug>.json in the script)
 +---------------------------------------- client thread ---------------------------------+
 |  Main (Script): loads the route, runs commands, saves records/history (I/O thread)      |
 |    Engine (core, pure Java) -- GameView: PureGameView   ActionPort: PureActionPort     |
 |    PaceTracker + RunRecords                                                            |
 |    -> publishes a UiSnapshot after every tick and every command                        |
 +----------------------------------------------------------------------------------------+
        ^ Cmd (clientThread.invokeLater)          | UiSnapshot (volatile)
 +------|--------------------- Swing thread -------v-------------------------------------+
 |  SpeedrunSidePanel (RuneLite sidebar, 225 px): buttons, pace, step, items, splits, log |
 +----------------------------------------------------------------------------------------+
 SpeedrunOverlay: optional compact copy of the panel on the game canvas (off by default)
```

The core (`speedrun/core/**`) has no RuneLite or PureApi imports. That is why the same code runs
in the client, in the offline tool, and under the tests. The engine only ever runs on the client
thread. Swing reads an immutable snapshot and sends commands back, so the two threads never share
mutable engine state.

### Files outside the script folder

Everything the script writes goes to `~/.runelite/pureapi/quest-speedrun/`. Writing inside the
script folder would trigger the Scripter's hot reload and restart the script mid-run.

| File | Contents |
|---|---|
| `records.json` | attempts, Diamonds, PB and split times, best segments (SoB) per quest |
| `history.jsonl` | one line per attempt that started its clock: time, result, ticks, splits |
| `routes/<slug>.json` | routes compiled in the client; preferred over the bundled route |

Records from v0.1 (kept in a hidden config key) move to `records.json` on the first start.

## File layout

```
Main.java               Script: commands, route loading, compiling, records/history, engine tick
SpeedrunSidePanel.java  the docked RuneLite side panel (Swing)
UiSnapshot.java         immutable panel state, built on the client thread
DataStore.java          records.json / history.jsonl / user routes, written on an I/O thread
SpeedrunOverlay.java    optional canvas overlay
SpeedrunConfig.java     options (quest, dry run, auto-reset, alerts, banking, overlay)
QuestChoice.java        quest dropdown enum (labels show the Diamond time)
PureGameView.java       GameView over PureApi (varbits, tile, items, dialogue, walker, ...)
PureActionPort.java     ActionPort over PureApi (walk, NPC/object/item/widget, bank, prayer, run)

speedrun/core/
  json/Json.java              dependency-free JSON read/write + UTF-8 decode
  model/                      Route, Split, Step, Action(Type), Condition(Type), ItemRequirement, Tile
  route/RouteCodec.java       JSON <-> model (versioned: schema "osrs-quest-route" v1)
  route/RouteValidator.java   content checks (errors block running; warnings are shown)
  guide/Html.java             HTML -> text blocks (headings, li, p, table rows)
  guide/StepRecognizer.java   instruction text -> steps (phrases + [[directives]])
  guide/GuideParser.java      blocks -> Route (splits, requirements, times, estimates)
  quest/QuestRegistry.java    the 15 quests + Diamond cutoffs
  timing/Ticks.java           tick/second/clock math (1 tick = 0.6 s, round to nearest)
  timing/PaceTracker.java     split times, deltas, projection, pace state
  timing/RunRecords.java      attempts, Diamonds, PB, best segments, SoB
  engine/Engine.java          the state machine
  engine/GameView.java, ActionPort.java, Conditions.java, EngineState.java
  test/SelfTests.java, TestRunner.java, FakeGame.java    unit tests (no JUnit needed)

routes/cooks-assistant.json          bundled sample route
guides/cooks-assistant.sample.html   sample guide (input format reference)
tools/RouteTool.jtool, route-tool.sh, route-tool.ps1   offline compiler / validator / tests
```

## Claude Bridge

The script reports problems to a Claude Code session through
[Claude Bridge](https://github.com/OccultMafia/claude-bridge) (package `claudebridge/`, a copy;
update it with `/bridge-install "Quest Speedrunning"`). Needs Trusted mode.

- An incident is written when a step FAILS, a dialogue has no scripted answer, a step needs
  recovery a second time, or a non-manual step runs longer than the larger of twice its timeout
  and 200 unpaused ticks. Manual steps never raise one. A problem that comes back after Resume is
  reported again.
- Files: `~/.runelite/pureapi/claude-bridge/data/quest-speedrunning/`.
- **Dump game cache** (side panel) indexes item, NPC and object definitions for Claude (about
  30 s; redone automatically after a game update).
- In Claude Code run `/bridge-watch`; Claude fixes the route and tells you when to Resume.

## Route JSON schema (v1)

```jsonc
{
  "schema": "osrs-quest-route", "schemaVersion": 1, "routeVersion": "0.1.0",
  "questName": "Cook's Assistant", "difficulty": "Novice", "length": "Very Short",
  "diamondCutoffSeconds": 105, "diamondCutoffTicks": 175,          // must match the registry
  "referenceTimes": { "platinum": 120, "gold": 150, "silver": 200, "bronze": 300 },   // optional, seconds
  "source": { "url": "...", "title": "...", "compiler": "GuideParser 1.0", "compiledAt": "..." },
  "requirements": [ { "name": "Pot", "id": 1931, "quantity": 1, "where": "inventory|equipped|owned", "kind": "item|teleport" } ],
  "completion": [ { "type": "VARP", "id": 29, "value": 2 } ],      // all hold -> run finished
  "splits": [ {
    "name": "Milk", "targetTicks": 53,                             // cumulative Diamond target (or "targetSeconds")
    "targetSource": "guide|estimated",
    "steps": [ {
      "stepId": "s02-02", "description": "Use the bucket on the dairy cow", "targetTicks": 50,
      "preconditions": [ { "type": "AT_TILE", "tile": [3254, 3275, 0], "radius": 3 } ],
      "action": { "type": "ITEM_ON_OBJECT", "item": "Bucket", "target": "Dairy cow", "orNpc": true },
      "verify":  [ { "type": "HAS_ITEM", "name": "Bucket of milk" } ],
      "skipIf":  [ ],
      "dialogue": { "options": ["What's wrong?", "#2"], "spaceSkip": true },  // text or "#index", in order
      "wait": { "animation": true, "cutscene": true, "settleTicks": 1 },
      "timeoutTicks": 25, "retries": 3,
      "recovery": [ { "type": "WALK", "tile": [3254, 3275, 0] } ],
      "needsReview": false, "sourceText": "original guide line"
    } ]
  } ]
}
```

**Actions:** `WALK`/`CLICK_TILE` (tile), `NPC` (name|id, option, tile?), `OBJECT` (name|id,
option, tile?; falls back to wall objects), `GROUND_ITEM` (name|id, tile?), `DIALOGUE`,
`WIDGET` (option, name?), `ITEM` (item, option), `ITEM_ON_ITEM` / `ITEM_ON_OBJECT` /
`ITEM_ON_NPC` (item, target), `EQUIP`, `BANK_OPEN` / `BANK_CLOSE` / `BANK_WITHDRAW` /
`BANK_DEPOSIT`, `PRAYER` (name, on), `RUN` (on), `WAIT_TICKS` (ticks), `WAIT_UNTIL` (verify
only), `MANUAL` (pauses for you). Targets with a `tile` are walked to first when you are more
than `near` tiles away (default 12).

**Conditions** (`op`: `== != >= <= > <`, default `==`): `VARBIT`, `VARP` (id, value),
`AT_TILE` (tile, radius), `IN_REGION`, `PLANE`, `HAS_ITEM` / `NOT_HAS_ITEM` / `EQUIPPED` /
`OWNS_ITEM` (name|id, quantity), `RUN_ENERGY`, `STAMINA`, `DIALOGUE_OPEN`,
`DIALOGUE_HAS_OPTION` (text), `WIDGET_VISIBLE` (group, child), `IDLE`, `IN_CUTSCENE`, `IN_COMBAT`.

## Execution state machine

```
 IDLE --Start--> [LAUNCH] --> SETUP --requirements met (banks for missing ones)--> clock starts
                                                    |
       +--------------------------------------------v-----------------------------+
       |  each tick, active step:                                                  |
       |   completion holds -------------------------------------------> FINISHED  |
       |   verify holds -> next step (split boundary records split/segment)        |
       |   skipIf holds  -> next step                                              |
       |   dialogue open -> DIALOGUE (option by text/#index, else spacebar)        |
       |   walking / animating / cutscene -> PATHING / WAITING_STATE               |
       |   combat on a non-combat step -> RECOVERING (once)                        |
       |   action sent -> WAITING_STATE (verify, settle, WAIT_TICKS); timeout ->   |
       |                  RECOVERING                                               |
       |   precondition fails: AT_TILE -> walk (PATHING), else wait then RECOVERING|
       |   send action -> INTERACTING / PATHING; NOT_FOUND/FAILED -> RECOVERING    |
       |   RECOVERING: run step.recovery actions, then retry; > retries -> FAILED  |
       +---------------------------------------------------------------------------+
 PAUSED: user Pause, MANUAL step, unscripted dialogue option; FAILED: out of retries.
 Resume continues (FAILED: retries afresh); Manual advance completes the active step.
 Diamond lost (MISSED / OUT OF REACH): alert once, or with Auto-reset the attempt stops.
```

**Speedrun worlds** (`WorldType.QUEST_SPEEDRUNNING`, setting *Use speedrun panel*, on by default): LAUNCH
comes first. It presses **Set Up Speedrun** in the speedrun panel (quest tab, then the quest), which
teleports to the start and hands out the quest's items. If the game's run timer is already going
(varbit `CURRENT_SPEEDRUN` 13627 non-zero), it presses **Abandon Speedrun** and then **Yes, and reset it.**
LAUNCH is done once the timer isn't running, the requirements are carried and the player is near step 1.
SETUP then finds everything in place, so there's no banking. If the launch hasn't worked after
3 x 25 ticks, it FAILS (Resume tries again; Manual Advance starts anyway). The clock's zero moves to the
tick the game's timer starts (`CURRENT_SPEEDRUN` turns non-zero, during step 1's dialogue). Auto-reset
starts the next attempt with a panel reset. The completion scroll's time goes into the history as
`officialTime`. See `docs/superpowers/specs/2026-12-02-speedrun-launch-design.md`.

The clock is game ticks since setup finished. It never pauses, because the game doesn't stop for
the bot. **Pace:** `AHEAD` / `ON PACE` (within 3 ticks) / `BEHIND` compare the projected finish
(elapsed time plus the remaining Diamond split segments) with the cutoff. `OUT OF REACH` means
that even the best known segments can't make Diamond, and `MISSED` means the run is past the
cutoff. **Resume from state** starts at the step after the last one whose `verify`/`skipIf`
already holds. It credits the earlier splits at their targets and doesn't count for PB.

## Side panel layout (top to bottom)

The panel is a RuneLite sidebar tab (the diamond icon). It opens when the script starts.

1. **Header:** quest dropdown (each entry shows its Diamond time; locked during a run), the
   route's version and source (`user` or `bundled`), **Start / Pause (Resume) / Stop**,
   **Step / Advance / From state**, and **Dry run** and **Auto-reset** toggles. The toggles
   write the same settings as the Scripter settings page.
2. **Pace card:** big elapsed clock (m:ss.t), ticks out of the cutoff, a progress bar with split
   target marks, the pace badge, live delta vs Diamond (±ticks and seconds), delta vs PB,
   projected finish, and the active split timer against its target.
3. **Step card:** state badge, step n/N and try count, the instruction (wrapped), action status,
   and the step's ✓/✗ condition checks.
4. **Items & teleports:** each requirement with its carried/needed count and cached bank count.
5. **Splits:** a scrolling list that keeps the active split in view, with the target time (`~`
   when estimated) and a delta. Gold means a best segment.
6. **Footer:** attempts, Diamonds, PB, SoB, and the last 4 log lines (hover for the full line).
7. **Compile a guide:** URL field, **Compile URL**, **Compile file...**, the result, and
   **Self-tests**.

## How to

### Launch the script
1. In the Scripter, select **Quest Speedrunning** and mark it **Trusted**. Then start it.
2. Open the **Quest Speedrun** side panel and pick a quest. The header shows the route it loaded,
   or why it couldn't load one: no route yet, or route errors (listed in the Scripter output).
3. Optional: tick **Dry run** first. It walks the route through the panel without clicking.
4. Press **Start**. SETUP checks requirements and withdraws missing ones from the bank, then
   starts the clock. **From state** starts at the first step the game state doesn't prove done.
   **Step** pauses and runs one tick, and **Advance** marks the active step done (use it after a
   MANUAL step you did yourself).

### Compile a guide in the client
Paste the guide's URL and press **Compile URL**, or press **Compile file...** to pick a saved
page. The route is saved to `~/.runelite/pureapi/quest-speedrun/routes/` and loads right away
when it's for the selected quest. If the page doesn't name a registered quest, it's compiled for
the selected one. Compiling is disabled during a run.

### Compile offline (command line)
```sh
tools/route-tool.sh compile path/to/guide.html             # -> routes/<quest-slug>.json (bundled)
tools/route-tool.sh compile https://example.com/guide --quest "Demon Slayer"
tools/route-tool.sh validate routes/*.json
```
(PowerShell: `.\tools\route-tool.ps1 ...`.) Then read the validator's warnings. Steps the
compiler didn't recognise become `MANUAL` (`needsReview: true`), and the engine pauses on them.
Fix them in the guide copy with directives and recompile, so the guide stays the source of truth:

```
[[npc name="Cook" option=Talk-to tile=3208,3214,0]]   any action type, any params
[[verify varp id=29 op=>= value=1]]   [[pre at_tile tile=3254,3275,0 radius=3]]   [[skip ...]]
[[dialogue options="Yes|No"]]   [[step id=x timeout=30 retries=2 settle=2 time=0:42 ticks=70]]
[[recover walk tile=3254,3275,0]]       [[completion varp id=29 value=2]]  (page level)
```
A block made only of modifiers (verify, pre, step, ...) keeps the action recognised from its
text. A `data-route="[[...]]"` attribute on an `li` works too.

I haven't seen your guide pages yet. The parser handles the common shapes: headings as splits,
ordered lists or tables as steps, and times like `(0:25)`, `@ 0:25` or `[42t]`. Send me one real
guide and I'll tune the recogniser to its exact markup.

### Run the tests
```sh
tools/route-tool.sh test        # add -v to list every test
```
In the client, press **Self-tests** on the side panel. The same 43 tests run and the result
goes to the Scripter output.

## Known limits (MVP)
- Not yet run in the client. Expect API details to need a pass once you paste the Scripter output.
- The side panel is 225 px, RuneLite's fixed sidebar width. The optional canvas overlay can be
  set from 225 to 250 px.
- Auto-reset stops the attempt. It doesn't reset the quest in game.
- Natural-language recognition is heuristic. Directives are the deterministic path.
