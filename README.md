# Quest Speedrunning

A PureApi Scripter script that runs OSRS quest speedrun routes against Diamond Trophy cutoffs,
plus an offline compiler that turns step-by-step guide pages into route JSON.

> **Status: MVP.** The core (parser, schema, validator, timing, engine) is unit-tested (43 tests).
> The in-game layer compiles against the RuneLite and PureApi stubs but **has not run in the
> client yet**. The one bundled route (`routes/cooks-assistant.json`) was compiled from a
> *sample* guide whose tiles, dialogue answers and split times were written from memory. It
> demonstrates the pipeline and is **not a verified Diamond route**.

## Architecture

```
 guide page (.html / URL)                         Scripter (in client, sandboxed)
        |                                     +-------------------------------------+
        v                                     |  Main (Script)                      |
 tools/RouteTool.jtool  (offline, JDK 11+)    |   - settings page = controls        |
   GuideParser -> Route -> RouteValidator     |   - loads routes/<quest>.json       |
        |                                     |   - persists PB/SoB in config       |
        v                                     |        |                            |
 routes/<quest-slug>.json  ------------------>|  Engine (core, pure Java)          |
                                              |   reads GameView, acts via ActionPort
                                              |   PaceTracker + RunRecords          |
                                              |        |              |             |
                                              |  PureGameView   PureActionPort      |
                                              |  (PureApi reads) (PureApi clicks)   |
                                              |        |                            |
                                              |  SpeedrunPanel (overlay, 225-250px) |
                                              +-------------------------------------+
```

The core (`speedrun/core/**`) has no RuneLite or PureApi imports. That is why the same code runs
in the client, in the offline tool, and under the tests. The game layer is four small adapter
classes in the folder root.

### Why the panel is an overlay, and why the controls are on the settings page

A real RuneLite side panel (`PluginPanel` and a nav button) needs Swing and `client.ui`, which
the Scripter sandbox refuses, so this script would only run as **Trusted**. To stay sandboxed,
the panel is drawn on the canvas as a docked 225–250 px column (top-right; Alt-drag to move it).
The controls (quest dropdown, Start/Stop, Pause, Step-once, Manual advance, Resume-from-state,
Dry run, Auto-reset) are on the Scripter settings page. PureApi has a clickable `CanvasPanel`
that could put real buttons on the panel. It is the natural next step, but I haven't confirmed
that it passes the sandbox.

### Why the guide compiler runs offline

Fetching URLs and writing files is not allowed in sandboxed scripts. The compiler is the same
core `GuideParser`, driven by `tools/RouteTool.jtool`. The `.jtool` extension keeps the Scripter
from compiling it. Compiled routes ship as resources in `routes/` and load with `openResource`.

## File layout

```
Main.java              Script: controls, route loading, records, engine tick, status line
SpeedrunConfig.java    settings page (controls + options + hidden records store)
QuestChoice.java       quest dropdown enum (labels show the Diamond time)
PureGameView.java      GameView over PureApi (varbits, tile, items, dialogue, walker, ...)
PureActionPort.java    ActionPort over PureApi (walk, NPC/object/item/widget, bank, prayer, run)
SpeedrunPanel.java     the docked overlay panel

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
  timing/RunRecords.java      attempts, Diamonds, PB, best segments, SoB (persisted)
  engine/Engine.java          the state machine
  engine/GameView.java, ActionPort.java, Conditions.java, EngineState.java
  test/SelfTests.java, TestRunner.java, FakeGame.java    unit tests (no JUnit needed)

routes/cooks-assistant.json   compiled sample route
guides/cooks-assistant.sample.html   sample guide (input format reference)
tools/RouteTool.jtool, route-tool.sh, route-tool.ps1   offline compiler / validator / tests
```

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
      "timeoutTicks": 50, "retries": 3,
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
 IDLE --Start--> SETUP --requirements met (banks for missing ones)--> clock starts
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

The clock is game ticks since setup finished. It never pauses, because the game doesn't stop for
the bot. **Pace:** `AHEAD` / `ON PACE` (within 3 ticks) / `BEHIND` compare the projected finish
(elapsed time plus the remaining Diamond split segments) with the cutoff. `OUT OF REACH` means
that even the best known segments can't make Diamond, and `MISSED` means the run is past the
cutoff. **Resume from state** starts at the step after the last one whose `verify`/`skipIf`
already holds. It credits the earlier splits at their targets and doesn't count for PB.

## Side panel layout (top to bottom)

1. **Header:** quest name, Diamond time, state badge, and RUN / PAUSE / STOP and
   DRY RUN / AUTO-RESET chips that show what's switched on.
2. **Pace card:** big elapsed clock (m:ss.t), ticks out of the cutoff, a progress bar with split
   target marks, the pace badge, live delta vs Diamond (±ticks and seconds), delta vs PB,
   projected finish, and the active split timer against its target.
3. **Step card:** state badge, step n/N and try count, the instruction (wrapped), action status,
   and up to three ✓/✗ condition checks.
4. **Items & teleports:** each requirement with its carried/needed count and cached bank count.
5. **Splits:** a scrolling window (3–8 rows) that keeps the active split in view, with the
   target time (`~` when estimated) and a delta. Gold means a best segment.
6. **Footer:** attempts, Diamonds, PB, SoB, and the last 0–4 log lines.

## How to

### Launch the script
1. Open the Scripter and select **Quest Speedrunning**. It runs sandboxed; no trust is needed.
2. On its settings page, pick the **Quest**. The panel shows the route, or the reason it can't
   load one: no route file, or route errors (listed in the Scripter output).
3. Optional: turn on **Dry run** first. It walks the route through the panel without clicking.
4. Flip **Start / Stop** on. SETUP checks requirements and withdraws missing ones from the bank,
   then starts the clock. To start another attempt after one finishes, flip Start off and on.
5. Buttons marked *(flip)* act each time you change them, in either direction.

### Compile a new guide page
```sh
tools/route-tool.sh compile path/to/guide.html             # -> routes/<quest-slug>.json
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
In the client, flip **Run self-tests** on the settings page. The same 43 tests run and the
result goes to the Scripter output.

## Known limits (MVP)
- Not yet run in the client. Expect API details to need a pass once you paste the Scripter output.
- PB/SoB are stored with the config proxy's setter (`setRecords`). If the sandbox or the client
  refuses it, the output says so and records last only until the script stops.
- Auto-reset stops the attempt. It doesn't reset the quest in game.
- Natural-language recognition is heuristic. Directives are the deterministic path.
