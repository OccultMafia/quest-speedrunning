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
3. Recompile and check:
   `sh tools/route-tool.sh compile guides/<slug>.html -o routes/<slug>.json --quest "<quest>"`,
   then `sh tools/route-tool.sh test` and `sh tools/route-tool.sh validate routes/<slug>.json`
   (no ERROR lines).
4. Commit `"<Quest> route: <what changed>"` and push. `resolve_incident` with the cause.
5. Tell the user: the cause, the fix, and to press **Reload route** if the run is stopped, or
   **Resume** (FAILED: Resume retries the step; Manual Advance skips it).
