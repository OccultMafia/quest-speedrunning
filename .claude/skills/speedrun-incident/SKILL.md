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
   **Check Quest Helper first.** A reference clone of Zoinkwiz/quest-helper (BSD-2) is at
   `~/.runelite/pureapi/quest-helper`; it's outside the scripts folder, so the Scripter never
   compiles it. Find the quest's class with
   `find ~/.runelite/pureapi/quest-helper -iname "<QuestName>.java"`. Then grep it for
   `WorldPoint`, `NpcID`, `ObjectID`, `ItemID`, `addDialogStep` and `steps.put` (the quest
   var's stages; the var is in `questinfo/QuestVarbits.java` / `QuestVarPlayer.java`). Its tiles,
   ids and dialogue answers are exact: prefer them over the wiki's prose. Update the clone with
   `git -C ~/.runelite/pureapi/quest-helper pull --depth 1`.
2. By trigger:
   - **failed / recovering:** the action didn't take effect. Check the name and option against
     the incident's `scene` and `query_scene(name=...)`; the object may be a wall (use the exact
     name and action listed). Check item names in `inventory`. A wrong tile: compare with the
     scene tile. A verify that can't hold: check it with `query_var` or the inventory.
   - **no_answer:** add the right answer from `dialogue.options` to the bullet with
     `[[options options="A|B"]]` (in the order they are asked).
   - **stuck:** read `engineLog`: a dialogue loop, a walk that never arrives (`walker NO_PATH` or
     `walker STUCK` in the log), or a fight; raise the step timeout with `[[step timeout=N]]` only when the step is
     genuinely long.
   - **review** (a finished run that missed Diamond): `extra` also has `totalTicks`,
     `diamondTicks`, `officialTime`, `splits` and `timeline`. Each timeline entry is one step:
     - `ticks`: the step's total ticks;
     - `toAction`: ticks from entering the step to its action going out;
     - `dead`: ticks the player stood idle (no walk, move, animation or dialogue) while the step was active;
     - `energy` / `energyEnd`: run energy at the step's start and end;
     - `runOff`: ticks the player moved with run switched off. These cost double: plan an
       energy-potion dose before that walk.
     Goal: zero ticks lost between actions. Rank the steps by `dead` and by `ticks` against the
     shortest possible. Shortest means tiles / 2 when running, 1 per tile when walking, plus each
     click's game tick. Fix the biggest losses first:
     - a click that can go out earlier: a larger `near=` so an NPC, object or shop is clicked from
       afar and the game paths, or `[[step leavedialogue=true]]` to walk away from chatter;
     - a step that waits on something it doesn't need;
     - a walk that should use a shorter path or a transport;
     - run energy too low for the next long walk: add a step drinking the energy potion early,
       during a walk;
     - a gap the engine causes for every route (say, a wait it shouldn't make). Fix that in the
       engine, with a test.
     Check tiles, ids and dialogue in Quest Helper. Report the ticks each change should save and
     what still separates the run from Diamond. Never claim a time you haven't seen in a run.
3. Recompile and check:
   `sh tools/route-tool.sh compile guides/<slug>.html -o routes/<slug>.json --quest "<quest>"`,
   then `sh tools/route-tool.sh test` and `sh tools/route-tool.sh validate routes/<slug>.json`
   (no ERROR lines).
4. Versions: compiling over an existing route bumps its `routeVersion` patch when the route changed
   (the compile prints `route changed: version a -> b`; `--version x.y.z` sets it). Every code
   change also bumps `version` in `@ScriptManifest` (Main.java). Name both in the reply.
   Commit `"<Quest> route: <what changed>"` and push. `resolve_incident` with the cause.
5. Tell the user: the cause, the fix, and what to press in the Quest Speedrunning side panel
   (buttons: Start, Pause/Resume, Stop, Step, Advance, From state; there is no "Reload route").
   Hot Reload restarts the script on every save, so a stopped run just needs **Start**; a FAILED
   run that wasn't restarted can **Resume** (retries the step) or **Advance** (skips it).
