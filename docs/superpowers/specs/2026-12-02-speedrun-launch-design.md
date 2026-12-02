# Speedrun launch: set up, start, reset and finish through the game's speedrun panel

Date: 2026-12-02. Status: design, waiting for approval.

## Why

On a Quest Speedrunning world the game owns the run: it hands out the items, teleports to the start and
keeps the official time. The engine today starts with SETUP (bank for missing requirements) and its own
tick clock. On a speedrun world SETUP can't succeed (the items come from the game, not the bank), and our
clock can drift from the trophy clock.

## What the game does (checked live through Claude Bridge, X Marks the Spot)

| Moment | What happens | Signals |
|---|---|---|
| Panel | Quest tab → click the quest opens interface 779 (`SpeedrunningPanel`) | `TITLE` (779:20) = quest name; `START_ABANDON_BUTTON` (779:25) action "Set Up Speedrun"; `CURRENT_TIME_TEXT` (779:24) "-" |
| Set up | Press "Set Up Speedrun": no dialogue. Panel closes, player teleported to the quest start NPC (Veos, 3227,3241), inventory replaced with the quest's items (100 coins, Energy potion(4)) | No run var changes. `SPEEDRUN_ATTEMPTS` (varp 3366) +1 |
| Start | The timer starts on the first quest action (Veos's dialogue) | varbit `CURRENT_SPEEDRUN` 13627: 0 → 154; varp `CURRENT_SPEEDRUN_DBROW` 3449: -1 → 162; varp `CURRENT_SPEEDRUN_TIME` 3370: 0 → a fixed start stamp (148516; doesn't count up) |
| During | The panel shows the live time (`CURRENT_TIME_TEXT` "1:15.40", "1:17.00": not tick-aligned) and the button "Abandon Speedrun" | |
| Reset | "Abandon Speedrun" → options title "Abandon your X Marks the Spot speedrun?": "Yes, abandon it." / "Yes, and reset it." / "No, I'll keep going." | "Yes, and reset it." = set up again: teleport back, fresh items, all run vars back to 0 / -1 |
| Finish | Completion scroll interface 781 (`QuestscrollSpeedrun`) | `TIME_TEXT` (781:10), `BEST_TEXT` (781:12); best varp per quest (X Marks: `XMARKSTHESPOT_SPEEDRUN_BEST` 3675) |

Speedrun world: `WorldType.QUEST_SPEEDRUNNING` in `client.getWorldType()`.

Still unknown, to log on the first live run: the quest tab entry's widget and action that opens the panel
(found by text at runtime, see below), and whether "Abandon Speedrun" right after "Set Up Speedrun" (run set
up, timer not started) shows the same three options.

## Design

### Engine (core, tested with FakeGame)

- `GameView` gets `speedrunWorld()` and `currentSpeedrun()` (varbit 13627).
- New state **LAUNCH**, entered by `start()` when `speedrunWorld()` and not dry run; normal worlds keep
  SETUP as today.
  - `currentSpeedrun() != 0` (a run is going, e.g. a crashed attempt): action `SPEEDRUN_RESET`.
  - else: action `SPEEDRUN_SETUP`, once per attempt.
  - LAUNCH is done when the set-up/reset was seen to work (the route's requirements are met and the
    player is within 15 tiles of step 1's tile) and `currentSpeedrun() == 0`; then SETUP runs as today
    (its checks pass at once, no banking) and `beginRun` starts step 1.
  - A launch that hasn't worked after 25 ticks retries the action, up to 2 retries, then FAILS (an
    incident, like any step).
- **Clock start**: the pace clock's zero moves to the tick `currentSpeedrun()` first turns non-zero
  (the official start; usually during step 1's dialogue). Before that it shows the time since
  `beginRun`. On normal worlds nothing changes.
- **Auto-reset** on a speedrun world uses `SPEEDRUN_RESET` instead of only stopping, then starts the next
  attempt in LAUNCH (it is already set up).
- **Finish**: unchanged (completion conditions). Main then reads 781:10 if open and stores it as
  `officialTime` in `history.jsonl`, next to our tick time.

### Actions (`PureActionPort`, client side)

- `SPEEDRUN_SETUP`: if 779 isn't open, open it (quest tab, then the quest's entry: the widget in the quest
  tab whose text equals the quest name; its first action, logged), and check `TITLE` is the route's quest;
  then click "Set Up Speedrun" on 779:25. One click per call.
- `SPEEDRUN_RESET`: open 779 the same way, click "Abandon Speedrun", then choose "Yes, and reset it."
  when the options titled "Abandon your <quest> speedrun?" show. One click per call.
- Both refuse (return false, log why) when `TITLE` isn't the route's quest.

### Panel and settings

- New toggle **Use speedrun panel** (default on): off keeps SETUP even on speedrun worlds (for testing).
- Side panel shows the in-game PB (best varp, per quest in `QuestRegistry`) next to ours.
- `QuestRegistry` gains per quest: best varp id and trophy varbit id (from `VarPlayerID` / `VarbitID`
  `*_SPEEDRUN_BEST` / `*_SPEEDRUN_TROPHIES`). The `CURRENT_SPEEDRUN` value (154 for X Marks) is logged,
  not needed: only zero / non-zero matters.

### Claude Bridge

`bridgeState()` adds `speedrunWorld`, `currentSpeedrun` and the launch status, so an incident during
LAUNCH shows what the panel was doing.

## Tests (SelfTests, FakeGame)

- Speedrun world: start → LAUNCH sends SPEEDRUN_SETUP once; requirements given + near step 1 → SETUP →
  RUNNING with no bank actions.
- A run already going: LAUNCH sends SPEEDRUN_RESET.
- Launch never works: retries, then FAILED.
- Clock zero moves to the tick `currentSpeedrun` turns non-zero.
- Auto-reset on a speedrun world sends SPEEDRUN_RESET and goes back to LAUNCH.
- Normal world: unchanged (existing tests).

## Out of scope

Picking which quest to run from the panel's list (the route's quest decides); reading the live panel time
during a run; Platinum/Diamond trophy claiming at Eliza.
