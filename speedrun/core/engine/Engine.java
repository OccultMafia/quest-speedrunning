package speedrun.core.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

import speedrun.core.model.Action;
import speedrun.core.model.ActionType;
import speedrun.core.model.Condition;
import speedrun.core.model.ConditionType;
import speedrun.core.model.ItemRequirement;
import speedrun.core.model.Route;
import speedrun.core.model.Step;
import speedrun.core.model.Tile;
import speedrun.core.timing.PaceTracker;
import speedrun.core.timing.RunRecords;
import speedrun.core.timing.Ticks;

/**
 * Runs a route one game tick at a time: look at the game, do at most one thing, return.
 *
 * <p>Per tick, for the active step, in order: route completion \u2192 step verified (advance) \u2192 skip
 * rule \u2192 dialogue (answer / spacebar) \u2192 busy (walking, animating, cutscene: wait) \u2192 action already
 * sent (settle, tick wait, timeout \u2192 RECOVERING) \u2192 recovery actions \u2192 preconditions (walk to a
 * required tile, else wait) \u2192 send the action. A step's action is retried up to
 * {@link Step#retries} times; then the run pauses as FAILED until Resume or Manual Advance.
 */
public final class Engine {

    public interface Listener {
        void onLog(String line);

        /** Something the user should notice (pace lost, failure, PB). */
        void onAlert(String text);
    }

    public static final class Options {
        /** Log actions instead of sending them; steps advance one tick after "sending". */
        public boolean dryRun;
        /** Abort the attempt as soon as Diamond is out of reach. */
        public boolean autoReset;
        /** Alert once when the run falls behind Diamond pace. */
        public boolean warnBehind = true;
        /** Withdraw missing inventory requirements from the bank during SETUP. */
        public boolean setupBanking = true;
        /** On a speedrun world, set up and reset runs through the game's speedrun panel (LAUNCH). */
        public boolean speedrunPanel = true;
        /** Ticks in combat before a non-combat step treats it as an interruption. */
        public int combatTicksBeforeRecover = 4;
        /** Ticks after sending an action before an empty-verify step may settle. */
        public int minTicksBeforeSettle = 2;
        /** Walks toward a step's target before it counts as a failed attempt. */
        public int maxWalksPerAttempt = 4;
        /**
         * Arrive delay: a dig clicked on the tick after arriving stalls the player a tick. Instead wait
         * that tick out, then dig and walk toward the next step's tile in the same tick (1 tick per dig).
         */
        public boolean digThenMove = true;
    }

    /** One line of the step's condition checklist. */
    public static final class Check {
        public final String label;
        public final boolean ok;

        Check(String label, boolean ok) {
            this.label = label;
            this.ok = ok;
        }
    }

    /** One step's timeline in an attempt, for run reviews (where the ticks went). */
    public static final class StepTiming {
        public final String stepId;
        public final long entered;
        /** First action sent, -1 when none was. */
        public long sent = -1;
        /** Completed, -1 while active. */
        public long done = -1;
        /** Ticks the player stood idle (no walk, movement, animation or dialogue) while the step was active. */
        public int deadTicks;
        public final int energyAtStart;
        /** Run energy when the step completed (-1 while active). */
        public int energyAtEnd = -1;
        /** Ticks the player moved with run switched off (walking costs double). */
        public int runOffTicks;

        StepTiming(String stepId, long entered, int energyAtStart) {
            this.stepId = stepId;
            this.entered = entered;
            this.energyAtStart = energyAtStart;
        }
    }

    /** A requirement's live status for the checklist. */
    public static final class ReqStatus {
        public final ItemRequirement req;
        public final int carried;
        /** Cached bank quantity, -1 when unknown. */
        public final int banked;
        public final boolean met;

        ReqStatus(ItemRequirement req, int carried, int banked, boolean met) {
            this.req = req;
            this.carried = carried;
            this.banked = banked;
            this.met = met;
        }
    }

    /** Varbit CURRENT_SPEEDRUN: non-zero while a speedrun's timer runs (0 after set up and reset). */
    public static final int CURRENT_SPEEDRUN_VARBIT = 13627;
    /** Ticks LAUNCH waits for a set up or reset to take effect before it tries again. */
    static final int LAUNCH_TIMEOUT_TICKS = 25;
    static final int LAUNCH_RETRIES = 2;
    /** Ticks between panel clicks (a click's effect shows a tick or two later). */
    static final int LAUNCH_SETTLE_TICKS = 2;
    /** Set up counts as done within this many tiles of step 1's tile. */
    static final int LAUNCH_NEAR_START = 15;
    /** The speedrun completion scroll (interface 781, QuestscrollSpeedrun) and its time text. */
    public static final int SPEEDRUN_SCROLL_GROUP = 781;
    public static final int SPEEDRUN_SCROLL_TIME = 10;
    /** Ticks the run may be over without its completion scroll before the attempt stops. */
    static final int SPEEDRUN_END_GRACE_TICKS = 10;

    private final Route route;
    private final List<Step> steps;
    private final PaceTracker pace;
    private final RunRecords records;
    private final Options opt;
    private Listener listener;

    private EngineState state = EngineState.IDLE;
    private boolean paused;
    /** Goes up each time the engine pauses (any reason, failures too). */
    private int pauseCount;
    private String pausedReason = "";
    private boolean stepOnce;
    private boolean resumed;
    private long now;

    // Active step.
    private int stepIndex = -1;
    private long stepStartTick;
    /** Tick the active step was entered (stepStartTick is reset by precondition waits). */
    private long stepEnteredTick;
    private boolean actionSent;
    private long actionSentTick;
    private boolean effectSeen;
    private int idleTicks;
    /** Ticks an object / ground item step has stood idle with its action out and no effect. */
    private int stallTicks;
    /** Idle ticks after an object / ground item click before it's clicked again. */
    static final int STALL_RETRY_TICKS = 4;
    /** Re-clicks per step after a stall; then the step's timeout and recovery take over. */
    static final int MAX_STALL_RECLICKS = 2;
    private int stallReclicks;
    /** Step during whose dialogue the spellbook was opened ahead of the next step's spell (once per step). */
    private int spellTabPrepStep = -1;
    private long waitUntil;
    /** Tick of the active step's last recovery (-1: none); timeouts count from it. */
    private long recoveredTick = -1;
    /** Ticks of the current timeout window the walker spent walking (not counted). */
    private int walkingTicks;
    private long walkingBase = Long.MIN_VALUE;
    /** Walking ticks a timeout window may skip (longer than any route walk). */
    public static final int MAX_UNCOUNTED_WALK_TICKS = 500;
    private int attempt;
    private boolean recovering;
    private int recoveryIndex;
    private int walks;
    /** PENDING results this attempt (a shop that never opens recovers). */
    private int pendings;
    static final int MAX_PENDINGS = 10;
    private int dialoguePtr;
    /** The option menu last answered and when: the same menu still showing a tick later is stale. */
    private List<String> answeredMenu;
    private long answeredTick;
    static final int MENU_SETTLE_TICKS = 3;
    private boolean dialogueSeen;
    private int combatTicks;
    private boolean combatRecovered;
    private String actionStatus = "";
    private String lastPreWait;

    // Speedrun world (LAUNCH).
    /** This attempt was launched through the speedrun panel. */
    private boolean launched;
    /** The game's speedrun timer has started this attempt (CURRENT_SPEEDRUN turned non-zero). */
    private boolean officialStart;
    private long launchStartTick;
    private long launchSentTick = -1;
    /** The port reported this try's final click (set up or reset). */
    private boolean launchFinalSent;
    /** Reset pressed: launch clicks through the panel even when the run already looks set up. */
    private boolean forceLaunch;
    private int launchTries;
    /** Ticks CURRENT_SPEEDRUN has been 0 after the run's timer started (the run ended). */
    private int speedrunEndedTicks;
    /** Auto-reset stopped the attempt; the next tick starts a new one. */
    private boolean restartPending;

    private boolean alertedBehind;
    private boolean alertedLost;
    private String lastResult = "";

    private final List<Check> checks = new ArrayList<>();
    private final List<StepTiming> timings = new ArrayList<>();
    private int energy;
    /** Last tick the engine sent anything (action, dialogue answer, recovery). */
    private long actedTick = -1;
    /** The previous step was completed by gaining an item (e.g. a dig): its animation's effect is done. */
    private boolean prevDoneByItem;
    /** The last step was confirmed by a var (a lever flipped): its leftover animation doesn't hold the next click. */
    private boolean prevDoneByVar;
    /** The last step ended on its exact tile (radius-0 verify): the model's slide needn't hold the next action. */
    private boolean prevArrivedExact;
    /** This step's walker path was logged (once per step). */
    private boolean pathLogged;
    /** This step's approach walk was cut short to act mid-walk (once per step). */
    private boolean approachCut;
    /** This step's useInDialogue item went in with a continue already. */
    private boolean usedInDialogue;
    private final List<ReqStatus> reqs = new ArrayList<>();
    private final Deque<String> log = new ArrayDeque<>();

    public Engine(Route route, RunRecords records, Options options) {
        this.route = route;
        this.steps = route.allSteps();
        this.pace = new PaceTracker(route);
        this.records = records;
        this.opt = options == null ? new Options() : options;
        List<String> names = new ArrayList<>();
        for (speedrun.core.model.Split s : route.splits) names.add(s.name);
        records.alignTo(names);
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    // =============================================================== commands

    /**
     * Starts an attempt: on a speedrun world LAUNCH (set up or reset the run through the speedrun
     * panel) then SETUP; elsewhere SETUP (check requirements, bank for them). The clock starts at
     * step 1.
     */
    public void start(GameView g) {
        start(g, false);
    }

    /**
     * Like {@link #start(GameView)}; with reset, launch always goes through the speedrun panel (reset a
     * running speedrun, else Set Up again) instead of starting from a run that already looks set up.
     */
    public void start(GameView g, boolean reset) {
        now = g.tick();
        resetRun();
        forceLaunch = reset;
        launched = g.speedrunWorld() && opt.speedrunPanel && !opt.dryRun;
        if (launched) enterLaunch();
        else state = EngineState.SETUP;
        log("start: " + route.questName + (opt.dryRun ? " (dry run)" : "") + (launched ? " (speedrun panel)" : ""));
    }

    private void enterLaunch() {
        state = EngineState.LAUNCH;
        launchStartTick = now;
        launchSentTick = -1;
        launchFinalSent = false;
        launchTries = 0;
        actionStatus = "launch";
    }

    /**
     * Starts the clock at the first step whose outcome isn't proven yet (after the last step whose
     * verify or skip rule holds). The attempt is marked resumed: it doesn't count for PB.
     */
    public int resumeFromState(GameView g) {
        now = g.tick();
        energy = g.runEnergy();
        int at = 0;
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            boolean proven = (!s.verify.isEmpty() && Conditions.allHold(s.verify, g))
                    || (!s.skipIf.isEmpty() && Conditions.allHold(s.skipIf, g));
            if (proven) at = i + 1;
        }
        resetRun();
        // A resumed attempt on a speedrun world finishes by the completion scroll too.
        launched = g.speedrunWorld() && opt.speedrunPanel && !opt.dryRun;
        officialStart = launched && g.varbit(CURRENT_SPEEDRUN_VARBIT) != 0;
        if (at >= steps.size()) {
            state = EngineState.FINISHED;
            log("resume: every step is already done");
            return at;
        }
        resumed = true;
        // Splits before the resume point count as exactly on target; the clock is set so that
        // the split being resumed starts now (a partly done split is timed from its start).
        int split = route.splitOfStep(at);
        long startTick = now - (split == 0 ? 0 : pace.target(split - 1));
        pace.start(startTick, g.wallMs() - (now - startTick) * Ticks.MS_PER_TICK);
        for (int k = 0; k < split; k++) pace.completeSplit(k, startTick + pace.target(k));
        state = EngineState.WAITING_STATE;
        enterStep(at);
        log("resume from state at " + steps.get(at).stepId + " (split " + (split + 1) + ")");
        return at;
    }

    public void pause(String reason) {
        if (!isActive()) return;
        String r = reason == null ? "paused" : reason;
        if (!paused || !r.equals(pausedReason)) pauseCount++; // a new reason is a new pause
        paused = true;
        pausedReason = r;
        log("pause: " + pausedReason);
    }

    public void resume() {
        if (!paused) return;
        paused = false;
        if (state == EngineState.FAILED && stepIndex < 0 && launched) {
            enterLaunch(); // the launch failed: try it again
        } else if (state == EngineState.LAUNCH) {
            launchStartTick = now; // paused time doesn't use up the try
        } else if (state == EngineState.FAILED) {
            state = EngineState.WAITING_STATE;
            attempt = 0;
            recovering = false;
            actionSent = false;
        }
        if (stepIndex >= 0) recoveredTick = now; // paused time doesn't count toward the timeout
        log("resume");
    }

    /** Stops the attempt (counts as a reset when the clock was running). */
    public void stop(String reason) {
        restartPending = false;
        if (!isActive()) return; // IDLE, or FINISHED: keep the finished result
        log("stop: " + (reason == null ? "user" : reason));
        lastResult = reason == null ? "stopped" : reason;
        state = EngineState.IDLE;
        paused = false;
    }

    /** Pauses (if running) and lets exactly one tick of step logic run. */
    public void stepOnce() {
        if (!isActive()) return;
        if (!paused) pause("step-once");
        stepOnce = true;
    }

    /** Completes the active step as if verified. */
    public void manualAdvance(GameView g) {
        now = g.tick();
        energy = g.runEnergy();
        if (state == EngineState.SETUP || state == EngineState.LAUNCH || (state == EngineState.FAILED && stepIndex < 0)) {
            log("manual advance: " + (state == EngineState.SETUP ? "setup" : "launch") + " skipped");
            paused = false;
            pausedReason = "";
            beginRun(g, 0);
            return;
        }
        if (stepIndex < 0 || stepIndex >= steps.size() || !isActive()) return;
        if (state == EngineState.FAILED) {
            state = EngineState.WAITING_STATE;
            paused = false;
        }
        completeStep(g, "manual advance");
        if (pausedReason.startsWith("manual step")) paused = false;
    }

    // ================================================================== tick

    public void tick(GameView g, ActionPort p) {
        now = g.tick();
        energy = g.runEnergy();
        if (restartPending && state == EngineState.IDLE) {
            restartPending = false;
            start(g); // auto-reset: the next attempt
            return;
        }
        if (!isActive()) return;
        // The game's speedrun timer started (even while paused): our clock's zero moves there.
        if (launched && !officialStart && stepIndex >= 0 && pace.started() && !pace.finished()
                && g.varbit(CURRENT_SPEEDRUN_VARBIT) != 0) officialStartSeen(g);
        if (launched && officialStart && !pace.finished() && stepIndex >= 0) {
            if (g.varbit(CURRENT_SPEEDRUN_VARBIT) == 0) {
                // The game ended the run (it resets the quest's own var): completed when its scroll shows.
                if (g.widgetVisible(SPEEDRUN_SCROLL_GROUP, SPEEDRUN_SCROLL_TIME)) {
                    paused = false;
                    stepOnce = false;
                    log("speedrun complete (completion scroll)");
                    finishRun(g);
                    return;
                }
                if (!g.dialogueOpen() && ++speedrunEndedTicks >= SPEEDRUN_END_GRACE_TICKS) {
                    log("the speedrun ended without its completion scroll (abandoned?)");
                    stop("speedrun ended");
                    return;
                }
            } else {
                speedrunEndedTicks = 0;
            }
        }
        if (paused) {
            // A manual step with verify conditions finishes on its own once they hold, so the
            // user only presses Manual Advance for steps the game can't confirm.
            if (pausedReason.startsWith("manual step") && !opt.dryRun && state != EngineState.SETUP
                    && state != EngineState.LAUNCH
                    && stepIndex >= 0 && stepIndex < steps.size()) {
                if (!route.completion.isEmpty() && Conditions.allHold(route.completion, g)) {
                    paused = false;
                    stepOnce = false;
                    log("quest complete");
                    finishRun(g);
                    return;
                }
                Step s = steps.get(stepIndex);
                if (!s.verify.isEmpty() && Conditions.allHold(s.verify, g)) {
                    paused = false;
                    stepOnce = false;
                    pausedReason = "";
                    completeStep(g, "verified (manual)");
                    return;
                }
            }
            if (!stepOnce) return;
            stepOnce = false;
        }
        if (state == EngineState.FAILED && stepIndex < 0) return; // a failed launch: Resume or Manual Advance
        if (state == EngineState.LAUNCH) {
            launchTick(g, p);
            return;
        }
        if (state == EngineState.SETUP) {
            setupTick(g, p);
            return;
        }
        // Pre-quest set-up before the game's timer counts nothing against Diamond.
        if (pace.started() && !pace.finished() && !(launched && !officialStart)) checkPace();
        if (!isActive()) return;
        int before = stepIndex;
        runTick(g, p);
        // A step finished this tick: start the next one now (e.g. dig on the tick the walk arrives).
        if (stepIndex != before && stepIndex >= 0 && stepIndex < steps.size() && isActive() && !paused
                && state != EngineState.FAILED) runTick(g, p);
        countDeadTick(g);
        updateChecks(g);
    }

    /**
     * A dead tick: the active step was entered earlier, nothing was sent this tick, and the player
     * stands idle (no walk, movement, animation or dialogue).
     */
    private void countDeadTick(GameView g) {
        StepTiming tm = timing();
        if (tm != null && (g.walking() || g.moving()) && !g.runEnabled()) tm.runOffTicks++;
        if (tm == null || tm.entered >= now || actedTick == now) return;
        if (g.walking() || g.moving() || g.animating() || g.dialogueOpen()) return;
        tm.deadTicks++;
    }

    /**
     * Speedrun world, before SETUP: one panel click per call until the port reports the final click
     * (DONE: "Set Up Speedrun" or "Yes, and reset it."), then nothing until the run is set up (no run
     * timer going, the requirements carried, the player near step 1) or the try times out. SETUP
     * then begins the run (and equips what must be worn).
     */
    private void launchTick(GameView g, ActionPort p) {
        updateReqs(g);
        int current = g.varbit(CURRENT_SPEEDRUN_VARBIT);
        boolean reqsMet = true;
        for (ReqStatus r : reqs) reqsMet &= r.carried >= r.req.quantity;
        if (current == 0 && !forceLaunch && reqsMet && nearStart(g) && !g.dialogueOpen()) {
            log("launch: run set up" + (launchSentTick < 0 ? " already" : " (" + (now - launchStartTick) + "t)"));
            p.perform(Action.of(ActionType.TAB, "name", "INVENTORY")); // ready for the route's item clicks
            state = EngineState.SETUP;
            actionStatus = "";
            setupTick(g, p);
            return;
        }
        if (now - launchStartTick > LAUNCH_TIMEOUT_TICKS) {
            launchTries++;
            if (launchTries > LAUNCH_RETRIES) {
                state = EngineState.FAILED;
                pauseCount++;
                paused = true;
                pausedReason = "launch failed: " + (actionStatus.isEmpty() ? "the run never got set up" : actionStatus)
                        + (current != 0 ? " (speedrun timer still running)" : !reqsMet ? " (items not given)" : " (not at the start)");
                actionStatus = pausedReason;
                log(pausedReason + " (Resume retries, Manual Advance starts anyway)");
                alert(pausedReason);
                return;
            }
            launchStartTick = now;
            launchFinalSent = false;
            log("launch: retry " + launchTries + "/" + LAUNCH_RETRIES);
        }
        if (g.moving() || g.walking() || g.animating()) {
            // Still moving (e.g. Reset pressed mid-run): wait without using up this try's time.
            launchStartTick++;
            actionStatus = "launch: waiting";
            return;
        }
        if (launchFinalSent) {
            // Set up or reset clicked: wait for it (or the timeout); a message box after it is clicked through.
            if (g.dialogueOpen() && g.dialogueOptions().isEmpty() && now - launchSentTick >= LAUNCH_SETTLE_TICKS) {
                p.continueDialogue();
                launchSentTick = now;
            }
            return;
        }
        if (launchSentTick >= 0 && now - launchSentTick < LAUNCH_SETTLE_TICKS) return;
        boolean reset = current != 0;
        ActionPort.Result r = p.perform(Action.of(reset ? ActionType.SPEEDRUN_RESET : ActionType.SPEEDRUN_SETUP,
                "quest", route.questName));
        launchSentTick = now;
        if (r == ActionPort.Result.DONE) {
            launchFinalSent = true;
            forceLaunch = false; // the panel's reset or Set Up is out: from here the usual "set up" check ends LAUNCH
        }
        actionStatus = "launch: " + (reset ? "reset" : "set up") + " " + r;
        log(actionStatus);
    }

    /** Every verify is an exact-tile check (radius 0): arriving there ends the walk. */
    private static boolean exactTile(Step s) {
        if (s.verify.isEmpty()) return false;
        for (Condition c : s.verify) {
            if (c.type != ConditionType.AT_TILE || c.integer("radius", 0) != 0) return false;
        }
        return true;
    }

    /** Every verify is an item gained: the step's animation already did its work once they hold. */
    private static boolean allItemGains(Step s) {
        for (Condition c : s.verify) if (c.type != ConditionType.HAS_ITEM) return false;
        return true;
    }

    /** Within LAUNCH_NEAR_START of step 1's tile (true when step 1 has none). */
    private boolean nearStart(GameView g) {
        if (steps.isEmpty() || steps.get(0).action == null) return true;
        speedrun.core.model.Tile t = steps.get(0).action.tile();
        if (t == null) return true;
        speedrun.core.model.Tile at = g.playerTile();
        // Ignore the floor: step 1 may be upstairs (Vampyre Slayer's cupboard) while the run starts below.
        return at != null && Math.max(Math.abs(at.x - t.x), Math.abs(at.y - t.y)) <= LAUNCH_NEAR_START;
    }

    /**
     * The game's speedrun timer started: our clock's zero moves there. Splits already done were
     * pre-quest set-up (the timer starts on the first quest action), so they count 0 ticks.
     */
    private void officialStartSeen(GameView g) {
        officialStart = true;
        int early = pace.elapsed(now);
        int before = pace.splitsDone();
        if (before == 0) pace.start(now, g.wallMs());
        else pace.rebase(now, g.wallMs());
        log("speedrun timer started: clock zeroed (" + early + "t after step 1 began"
                + (before == 0 ? "" : ", " + before + " set-up split(s) before it count 0t") + ")");
    }

    private void setupTick(GameView g, ActionPort p) {
        updateReqs(g);
        if (!route.completion.isEmpty() && Conditions.allHold(route.completion, g)) {
            actionStatus = "quest already complete";
            if (!pausedReason.equals(actionStatus)) {
                pause(actionStatus);
            }
            return;
        }
        List<ReqStatus> missing = new ArrayList<>();
        for (ReqStatus r : reqs) if (!r.met) missing.add(r);
        if (missing.isEmpty() || opt.dryRun) {
            if (g.bankOpen() && !opt.dryRun) {
                actionStatus = "closing bank";
                p.perform(Action.of(ActionType.BANK_CLOSE));
                return;
            }
            if (!missing.isEmpty()) log("dry run: ignoring " + missing.size() + " missing requirement(s)");
            beginRun(g, 0);
            return;
        }
        if (g.moving() || g.walking()) {
            actionStatus = "setup: walking";
            return;
        }
        ReqStatus first = missing.get(0);
        ItemRequirement q = first.req;
        String label = q.name != null ? q.name : "#" + q.id;
        if ("equipped".equals(q.where) && first.carried > 0) {
            actionStatus = "setup: equip " + label;
            p.perform(Action.of(ActionType.EQUIP, "item", label));
            return;
        }
        int short_ = q.quantity - first.carried;
        if (opt.setupBanking && !"owned".equals(q.where) && first.banked >= short_ && short_ > 0) {
            if (!g.bankOpen()) {
                actionStatus = "setup: opening bank for " + label;
                p.perform(Action.of(ActionType.BANK_OPEN));
            } else {
                actionStatus = "setup: withdraw " + short_ + " x " + label;
                p.perform(Action.of(ActionType.BANK_WITHDRAW, "item", label, "quantity", (long) short_));
            }
            return;
        }
        actionStatus = "setup: missing " + label + (first.banked < 0 ? " (bank not seen yet)" : "");
    }

    private void beginRun(GameView g, int at) {
        pace.start(now, g.wallMs());
        if (!opt.dryRun && !resumed) records.startAttempt();
        state = EngineState.WAITING_STATE;
        alertedBehind = false;
        alertedLost = false;
        enterStep(at);
        log("clock started (" + steps.size() + " steps, Diamond " + Ticks.clockOfSeconds(route.diamondCutoffSeconds) + ")");
    }

    private void runTick(GameView g, ActionPort p) {
        if (stepIndex < 0 || stepIndex >= steps.size()) return;
        Step s = steps.get(stepIndex);

        // Quest complete: the run is done whatever step we're on.
        if (!route.completion.isEmpty() && Conditions.allHold(route.completion, g) && !opt.dryRun) {
            log("quest complete");
            finishRun(g);
            return;
        }
        if (!s.verify.isEmpty() && Conditions.allHold(s.verify, g) && !opt.dryRun) {
            // Arrived (true tile): stop the walker now, so the next step's action isn't held by it.
            if (s.action != null && s.action.type.isWalk() && g.walking() && exactTile(s)) p.cancelWalk();
            completeStep(g, actionSent ? "verified" : "already done");
            return;
        }
        if (!actionSent && !s.skipIf.isEmpty() && Conditions.allHold(s.skipIf, g)) {
            completeStep(g, "skipped");
            return;
        }
        if (opt.dryRun) {
            dryRunTick(g, s);
            return;
        }

        // Dialogue first: it blocks everything else (unless the step walks away from leftover chatter).
        // leaveDialogue only covers chatter left before the action goes out: the action's own dialogue is continued.
        // A menu is left too when the step has no answers of its own (e.g. the Cook's "Where do I find...").
        // While the step's preconditions don't hold yet, the dialogue is continued (e.g. a style click
        // that cuts the chatter short only once the right NPC is talking).
        if (g.dialogueOpen() && !(s.leaveDialogue && !actionSent && Conditions.firstFailing(s.pre, g) == null
                && (g.dialogueOptions().isEmpty() || s.dialogueOptions.isEmpty()))) {
            handleDialogue(g, p, s);
            return;
        }

        // An async walk is done once the walker is on its way: the next steps (equips, prayers) run while it walks.
        if (actionSent && s.asyncWalk && s.action != null && s.action.type.isWalk() && (g.walking() || g.moving())) {
            completeStep(g, "walking on");
            return;
        }

        // Busy: let the game finish what it's doing.
        // Predictive: an inventory action (dig, use, equip) isn't held by the model still sliding onto
        // the true tile, and a walk isn't held by the last step's finished animation (e.g. a dig).
        boolean fresh = !actionSent && s.action != null;
        boolean inventoryOnly = fresh && (s.action.type == ActionType.ITEM || s.action.type == ActionType.ITEM_ON_ITEM
                || s.action.type == ActionType.EQUIP || s.action.type == ActionType.SPELL);
        // After a step ended by gaining an item (a dig), a walk or inventory action needn't wait out its animation.
        // An NPC/object action far from its tile starts with a walk too (e.g. the casket used on Veos after the last dig).
        boolean walkAction = fresh && (s.action.type.isWalk() || inventoryOnly || s.action.walksFirst(g.playerTile()))
                && prevDoneByItem;
        // A walk after a dig isn't held by the move clicked with the dig (digThenMove): the walker takes over.
        // Approach: the walker toward an NPC/object/shop action is cut short once its target can be clicked
        // (the port's ready): the action goes out mid-walk and the game paths the rest without a stop.
        // Moving counts only after a step that ended by gaining an item (our own dig/buy + move):
        // a click while the last action's move or animation still plays (grain into the hopper) is lost.
        boolean approach = fresh && !approachCut && (g.walking() || (g.moving() && prevDoneByItem)) && approachable(s.action)
                && Conditions.firstFailing(s.pre, g) == null && p.ready(s.action);
        if (approach) {
            approachCut = true;
            p.cancelWalk();
            log("clickable mid-walk: " + s.action.describe());
        }
        // A shop that opened is bought from at once, not after the model's last slide onto the counter tile.
        boolean shopReady = fresh && s.action.type == ActionType.BUY && g.shopOpen();
        // A step marked walking (equip, prayer, style during an async walk) isn't held by the walk.
        boolean walking = !approach && !s.whileWalking && (g.walking()
                || (g.moving() && !inventoryOnly && !walkAction && !shopReady && !(fresh && prevArrivedExact)));
        if (walking || (s.waitForAnimation && g.animating() && !walkAction && !(fresh && prevDoneByVar)) || (s.waitForCutscene && g.inCutscene())) {
            if (g.walking() && !pathLogged) {
                String path = g.walkerPath();
                if (path != null) {
                    pathLogged = true;
                    log("path " + path);
                }
            }
            effectSeen = true;
            idleTicks = 0;
            stallTicks = 0;
            state = walking ? EngineState.PATHING : EngineState.WAITING_STATE;
            actionStatus = walking ? "walking" : g.inCutscene() ? "cutscene" : "animating";
            checkTimeout(g, s);
            return;
        }

        // Combat interruption on a step that isn't a fight.
        boolean combatStep = s.action != null && s.action.type == ActionType.NPC
                && "attack".equalsIgnoreCase(s.action.str("option"));
        combatTicks = g.inCombat() ? combatTicks + 1 : 0;
        if (!combatStep && !combatRecovered && combatTicks >= opt.combatTicksBeforeRecover) {
            combatRecovered = true;
            enterRecovery("interrupted by combat");
            return;
        }

        if (recovering) {
            if (recoveryIndex < s.recovery.size()) {
                Action a = s.recovery.get(recoveryIndex++);
                ActionPort.Result r = p.perform(a);
                actedTick = now;
                state = EngineState.RECOVERING;
                actionStatus = "recovery " + recoveryIndex + "/" + s.recovery.size() + ": " + a.describe() + " " + r;
                log(actionStatus);
                return;
            }
            recovering = false;
            actionSent = false;
        }

        if (actionSent) {
            afterAction(g, s);
            return;
        }

        // Preconditions.
        Condition failing = Conditions.firstFailing(s.pre, g);
        if (failing != null) {
            if (failing.type == ConditionType.AT_TILE && failing.tile() != null) {
                if (walks >= opt.maxWalksPerAttempt) {
                    enterRecovery("can't reach " + failing.tile());
                    return;
                }
                walks++;
                Action w = new Action(ActionType.WALK);
                w.setTile(failing.tile());
                ActionPort.Result r = p.perform(w);
                actedTick = now;
                state = EngineState.PATHING;
                actionStatus = "walking to precondition tile " + failing.tile() + " (" + r + ")";
                if (r == ActionPort.Result.FAILED || r == ActionPort.Result.NOT_FOUND) enterRecovery("no path to " + failing.tile());
                return;
            }
            state = EngineState.WAITING_STATE;
            String why = "waiting for " + failing.describe();
            if (!why.equals(lastPreWait)) log(why);
            lastPreWait = why;
            actionStatus = why;
            if (timedOut(g, s)) {
                stepStartTick = now;
                enterRecovery("precondition " + failing.describe() + " never held");
            }
            return;
        }

        if (s.delayTicks > 0 && now - stepEnteredTick < s.delayTicks) {
            state = EngineState.WAITING_STATE;
            actionStatus = "delay: " + (s.delayTicks - (now - stepEnteredTick)) + "t";
            return;
        }
        Tile then = moveWithTile(s);
        boolean dig = s.action != null && s.action.type == ActionType.ITEM;
        if (then != null && dig && now == stepEnteredTick) {
            // Arrived this tick: a dig clicked now stalls a tick (arrivedelay). Dig and move together next tick.
            state = EngineState.WAITING_STATE;
            actionStatus = "arrive delay: dig with the move to " + then + " next tick";
            return;
        }
        sendAction(g, p, s, then);
    }

    /** The step's verify includes a varbit or varp check (the server applied its effect). */
    private static boolean verifiedByVar(Step s) {
        for (Condition c : s.verify) {
            if (c.type == ConditionType.VARBIT || c.type == ConditionType.VARP) return true;
        }
        return false;
    }

    /** An interaction a walk can be cut short for (not a walk or inventory action). */
    private static boolean approachable(Action a) {
        switch (a.type) {
            case NPC:
            case OBJECT:
            case GROUND_ITEM:
            case ITEM_ON_NPC:
            case ITEM_ON_OBJECT:
            case BUY:
                return true;
            default:
                return false;
        }
    }

    /** The next step's tile when this step is a dig or shop buy to send with a move toward it (digThenMove), else null. */
    private Tile moveWithTile(Step s) {
        if (!opt.digThenMove || s.action == null || stepIndex + 1 >= steps.size()) return null;
        boolean dig = s.action.type == ActionType.ITEM && "dig".equalsIgnoreCase(s.action.str("option"));
        // A shop buy goes with the move too: the wiki's one-tick spade (buy, then click the ground the same tick).
        if (!dig && s.action.type != ActionType.BUY) return null;
        return nextTileAfter(stepIndex);
    }

    /** The tile of the first step after index i that has one, past inventory-only steps; null otherwise. */
    private Tile nextTileAfter(int i) {
        for (int k = i + 1; k < steps.size(); k++) {
            Action next = steps.get(k).action;
            if (next == null) return null;
            // A teleport moves the player anyway: a walk click before it is a wasted click (and can start a run).
            if (next.type == ActionType.SPELL) return null;
            if (next.type == ActionType.ITEM && next.str("option") != null
                    && next.str("option").toLowerCase(Locale.ROOT).contains("teleport")) return null;
            // Another buy: the shop stays open for it.
            if (next.type == ActionType.BUY) return null;
            if (next.type == ActionType.ITEM || next.type == ActionType.ITEM_ON_ITEM || next.type == ActionType.EQUIP
                    || next.type == ActionType.STYLE || next.type == ActionType.PRAYER) continue;
            return next.tile();
        }
        return null;
    }

    private void sendAction(GameView g, ActionPort p, Step s, Tile thenWalk) {
        Action a = s.action;
        if (a == null || a.type == ActionType.WAIT_UNTIL) {
            actionSent = true;
            actionSentTick = now;
            state = EngineState.WAITING_STATE;
            actionStatus = "waiting for " + describe(s.verify);
            return;
        }
        switch (a.type) {
            case MANUAL:
                actionSent = true;
                actionSentTick = now;
                actionStatus = "manual step: do it yourself, then Manual Advance";
                pause("manual step: " + s.title());
                return;
            case WAIT_TICKS:
                actionSent = true;
                actionSentTick = now;
                effectSeen = true;
                waitUntil = now + a.integer("ticks", 1);
                state = EngineState.WAITING_STATE;
                actionStatus = "waiting " + a.integer("ticks", 1) + "t";
                return;
            case DIALOGUE:
                // Handled when the dialogue opens; until then wait (with the step's timeout).
                actionSent = true;
                actionSentTick = now;
                state = EngineState.WAITING_STATE;
                actionStatus = "waiting for dialogue";
                return;
            default:
                break;
        }
        Action send = a;
        if (thenWalk != null) {
            send = new Action(a.type);
            send.params.putAll(a.params);
            send.with("thenWalk", thenWalk.toString());
        }
        ActionPort.Result r = p.perform(send);
        actedTick = now;
        // An approach cut the walk for this action: say why the click didn't go out (it then waits for the player to stop).
        if (approachCut && r != ActionPort.Result.SENT && r != ActionPort.Result.DONE) log("approach click " + r + ": " + a.describe());
        StepTiming tm = timing();
        if (tm != null && tm.sent < 0 && r != ActionPort.Result.NOT_FOUND && r != ActionPort.Result.FAILED) tm.sent = now;
        switch (r) {
            case SENT:
                actionSent = true;
                actionSentTick = now;
                prevDoneByVar = false; // a retry of this step waits out its own animation
                effectSeen = false;
                idleTicks = 0;
                stallTicks = 0;
                state = a.type.isWalk() ? EngineState.PATHING : EngineState.INTERACTING;
                actionStatus = "sent " + a.describe() + (attempt > 0 ? " (retry " + attempt + ")" : "");
                log(actionStatus);
                return;
            case WALKING:
                walks++;
                state = EngineState.PATHING;
                actionStatus = "walking toward " + a.target();
                if (walks > opt.maxWalksPerAttempt) enterRecovery("still not near " + a.target() + " after " + (walks - 1) + " walks");
                return;
            case PENDING:
                pendings++;
                state = EngineState.INTERACTING;
                actionStatus = "opening " + a.target();
                if (pendings > MAX_PENDINGS) enterRecovery(a.target() + " never opened");
                return;
            case DONE:
                completeStep(g, "already done");
                return;
            case NOT_FOUND:
                enterRecovery(a.target() + " not found");
                return;
            default:
                enterRecovery("could not send " + a.describe());
        }
    }

    private void afterAction(GameView g, Step s) {
        Action a = s.action;
        state = EngineState.WAITING_STATE;
        if (a != null && a.type == ActionType.WAIT_TICKS) {
            if (now >= waitUntil) completeStep(g, "waited");
            else actionStatus = "waiting " + (waitUntil - now) + "t";
            return;
        }
        if (a != null && a.type.isWalk()) {
            String ws = g.walkerState();
            if ("NO_PATH".equals(ws) || "STUCK".equals(ws)) {
                enterRecovery("walker " + ws);
                return;
            }
        }
        if (s.verify.isEmpty()) {
            boolean expectsDialogue = !s.dialogueOptions.isEmpty() || (a != null && (a.type == ActionType.DIALOGUE
                    || (a.type == ActionType.NPC && "talk-to".equalsIgnoreCase(a.str("option") == null ? "talk-to" : a.str("option")))));
            idleTicks++;
            boolean longEnough = effectSeen || now - actionSentTick >= opt.minTicksBeforeSettle + 1;
            if (expectsDialogue && !dialogueSeen) {
                actionStatus = "waiting for dialogue";
            } else if (idleTicks >= s.settleTicks && longEnough && now - actionSentTick >= opt.minTicksBeforeSettle) {
                completeStep(g, "settled");
                return;
            } else {
                actionStatus = "settling";
            }
        } else {
            actionStatus = "verifying " + describe(s.verify);
            // A door or ground item click that walked the player up but did nothing (door 1 stood shut
            // for 9t once): with the player idle that long and no effect, click again instead of
            // waiting out the whole timeout.
            if (a != null && (a.type == ActionType.OBJECT || a.type == ActionType.GROUND_ITEM)
                    && s.timeoutTicks > 2 * STALL_RETRY_TICKS) { // a short timeout already retries soon
                if (g.walking() || g.moving() || g.animating() || g.dialogueOpen() || g.inCombat() || g.inCutscene()) {
                    stallTicks = 0;
                } else if (++stallTicks >= STALL_RETRY_TICKS && now - actionSentTick >= STALL_RETRY_TICKS
                        && stallReclicks < MAX_STALL_RECLICKS) {
                    // Its own small budget, not the step's retries: a truly stuck step still runs out its
                    // timeout and recovery as before (so auto-reset and Resume behave the same).
                    stallReclicks++;
                    log("idle " + stallTicks + "t after " + a.describe() + " with no effect: clicking again");
                    actionSent = false;
                    stallTicks = 0;
                    return;
                }
            }
        }
        checkTimeout(g, s);
    }

    /**
     * Times out from the action (or the step start, or the last recovery when no action is out).
     * Ticks the walker spends walking don't count: a long walk isn't a stuck step, and a broken walk
     * shows as the walker's NO_PATH / STUCK.
     */
    private void checkTimeout(GameView g, Step s) {
        if (timedOut(g, s)) enterRecovery("timeout after " + s.timeoutTicks + "t");
    }

    /**
     * The step's timeout window ran out: counted from the action (or the step start), the last
     * recovery or the last Resume, whichever is latest, without ticks the walker spent walking (up to
     * MAX_UNCOUNTED_WALK_TICKS, so a walker that never stops still times out).
     */
    private boolean timedOut(GameView g, Step s) {
        long since = Math.max(actionSent ? actionSentTick : stepStartTick, recoveredTick);
        if (since != walkingBase) { // a new timeout window: its walking starts at 0
            walkingBase = since;
            walkingTicks = 0;
        }
        if (g.walking() && walkingTicks < MAX_UNCOUNTED_WALK_TICKS) {
            walkingTicks++;
            return false;
        }
        return now - since - walkingTicks > s.timeoutTicks;
    }

    private void dryRunTick(GameView g, Step s) {
        if (!actionSent) {
            actionSent = true;
            actionSentTick = now;
            state = s.action != null && s.action.type.isWalk() ? EngineState.PATHING : EngineState.INTERACTING;
            actionStatus = "[dry] would " + (s.action == null ? "wait for " + describe(s.verify) : s.action.describe());
            if (!s.dialogueOptions.isEmpty()) actionStatus += " | dialogue " + s.dialogueOptions;
            log(actionStatus);
            return;
        }
        completeStep(g, "dry run");
    }

    private static boolean isCombatTabAction(Action a) {
        return a != null && (a.type == ActionType.STYLE || a.type == ActionType.RETALIATE);
    }

    private void handleDialogue(GameView g, ActionPort p, Step s) {
        state = EngineState.DIALOGUE;
        if (!dialogueSeen) log("dialogue open" + (g.dialogueOptions().isEmpty() ? "" : ": " + g.dialogueOptions()));
        dialogueSeen = true;
        actedTick = now;
        effectSeen = true;
        idleTicks = 0;
        stallTicks = 0;
        if (actionSent) actionSentTick = now; // long dialogues don't time out
        // The next step casts a spell (Home Teleport after Harlow's stake): open the spellbook during the
        // chatter (a tab switch doesn't close a dialogue), so the cast goes out on the tick the step ends.
        if (spellTabPrepStep != stepIndex) {
            Action next = stepIndex + 1 < steps.size() ? steps.get(stepIndex + 1).action : null;
            if (next != null && next.type == ActionType.SPELL) {
                spellTabPrepStep = stepIndex;
                p.perform(Action.of(ActionType.TAB, "name", "MAGIC"));
                log("spellbook opened ahead for " + next.describe());
            } else {
                // A style or retaliate click (Oddenstein's hand-over is cut short by one): open the combat
                // tab during the chatter, so the button click itself goes out on the tick it's due.
                Action style = isCombatTabAction(s.action) && !actionSent ? s.action
                        : isCombatTabAction(next) ? next : null;
                if (style != null) {
                    spellTabPrepStep = stepIndex;
                    p.perform(Action.of(ActionType.TAB, "name", "COMBAT"));
                    log("combat tab opened ahead for " + style.describe());
                }
            }
        }
        if (s.action != null && s.action.type == ActionType.DIALOGUE && !actionSent) {
            actionSent = true;
            actionSentTick = now; // not the previous step's action time
        }
        List<String> opts = g.dialogueOptions();
        if (opts.isEmpty()) {
            if (s.spaceSkip) {
                String use = s.useInDialogue;
                String npc = s.action == null ? null : s.action.has("name") ? s.action.str("name") : s.action.str("target");
                if (use != null && !usedInDialogue && npc != null && g.itemCount(use) > 0 && p.continueAndUse(use, npc)) {
                    usedInDialogue = true;
                    actionStatus = "dialogue: continue + use " + use + " on " + npc;
                    log(actionStatus);
                    return;
                }
                p.continueDialogue();
                actionStatus = "dialogue: continue";
                log("dialogue: continue");
            } else {
                actionStatus = "dialogue: waiting (no spacebar skip)";
            }
            return;
        }
        if (opts.equals(answeredMenu) && now - answeredTick < MENU_SETTLE_TICKS) {
            actionStatus = "dialogue: waiting for the answer to land";
            return;
        }
        List<String> wants = new ArrayList<>(s.dialogueOptions);
        if (s.action != null && s.action.type == ActionType.DIALOGUE) {
            wants.addAll(s.action.strings("options"));
            if (s.action.has("index")) wants.add("#" + s.action.integer("index", 1));
        }
        // In order from the pointer, then any text answer again (menus that repeat).
        for (int pass = 0; pass < 2; pass++) {
            for (int k = pass == 0 ? dialoguePtr : 0; k < wants.size(); k++) {
                String w = wants.get(k);
                if (w.startsWith("#")) {
                    if (pass == 1) continue;
                    int idx = parseIndex(w);
                    if (idx >= 1 && idx <= opts.size()) {
                        p.chooseOption(idx);
                        answered(opts);
                        dialoguePtr = k + 1;
                        actionStatus = "dialogue: option " + idx + " (" + opts.get(idx - 1) + ")";
                        log(actionStatus);
                        return;
                    }
                    continue;
                }
                String hit = findOption(opts, w);
                if (hit != null && s.moveOn != null && findOption(java.util.Collections.singletonList(hit), s.moveOn) != null
                        && (s.moveOnTitle == null || g.dialogueTitle().toLowerCase(Locale.ROOT)
                                .contains(s.moveOnTitle.toLowerCase(Locale.ROOT)))) {
                    Tile next = nextTileAfter(stepIndex);
                    if (next != null) {
                        // The quest-starting answer and the run to the next step leave in one tick.
                        p.chooseOptionAndMove(hit, next);
                        answered(opts);
                        log("dialogue: \"" + hit + "\" and move toward " + next);
                        completeStep(g, "answered, moving on");
                        prevDoneByItem = true; // already moving: the next action isn't held by it
                        return;
                    }
                }
                if (hit != null) {
                    p.chooseOption(hit);
                    answered(opts);
                    if (pass == 0) dialoguePtr = k + 1;
                    actionStatus = "dialogue: \"" + hit + "\"";
                    log(actionStatus);
                    return;
                }
            }
        }
        actionStatus = "dialogue: no answer for " + opts;
        pause("dialogue has no scripted answer: pick one, then Resume");
    }

    private void answered(List<String> menu) {
        answeredMenu = new ArrayList<>(menu);
        answeredTick = now;
    }

    private static String findOption(List<String> opts, String want) {
        String w = want.toLowerCase(Locale.ROOT).trim();
        for (String o : opts) if (o.toLowerCase(Locale.ROOT).trim().equals(w)) return o;
        for (String o : opts) if (o.toLowerCase(Locale.ROOT).contains(w)) return o;
        return null;
    }

    private static int parseIndex(String w) {
        try {
            return Integer.parseInt(w.substring(1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void enterRecovery(String reason) {
        Step s = steps.get(stepIndex);
        attempt++;
        recoveredTick = now; // the next timeout counts from here
        pendings = 0;
        actionSent = false;
        walks = 0;
        idleTicks = 0;
        stallTicks = 0;
        if (attempt > s.retries) {
            state = EngineState.FAILED;
            pauseCount++;
            paused = true;
            pausedReason = "step " + s.stepId + " failed: " + reason;
            actionStatus = pausedReason;
            log(pausedReason + " (Resume retries, Manual Advance skips)");
            alert(pausedReason);
            return;
        }
        recovering = true;
        recoveryIndex = 0;
        state = EngineState.RECOVERING;
        actionStatus = "recovering (" + attempt + "/" + s.retries + "): " + reason;
        log(actionStatus);
    }

    private void completeStep(GameView g, String how) {
        Step s = steps.get(stepIndex);
        StepTiming tm = timing();
        if (tm != null) {
            tm.done = now;
            tm.energyAtEnd = energy;
        }
        prevDoneByItem = !s.verify.isEmpty() && how.startsWith("verified") && allItemGains(s);
        prevDoneByVar = how.startsWith("verified") && verifiedByVar(s);
        prevArrivedExact = how.startsWith("verified") && exactTile(s);
        int split = route.splitOfStep(stepIndex);
        log("done " + s.stepId + " (" + how + ", " + (now - stepStartTick) + "t)");
        boolean lastOfSplit = stepIndex == route.firstStepOfSplit(split) + route.splits.get(split).steps.size() - 1;
        if (lastOfSplit) {
            int seg = pace.completeSplit(split, now);
            if (seg >= 0) {
                int delta = pace.deltaVsTarget(split);
                // A split done before the game's timer started (pre-quest set-up) costs nothing: record 0t.
                if (launched && !officialStart) seg = 0;
                boolean best = !opt.dryRun && !resumed && records.recordSegment(split, seg);
                log("split " + route.splits.get(split).name + " " + Ticks.clock(pace.actual(split)) + " "
                        + Ticks.deltaShort(delta) + (best ? " (best segment)" : ""));
            }
        }
        if (stepIndex + 1 >= steps.size()) {
            if (!route.completion.isEmpty() && !Conditions.allHold(route.completion, g) && !opt.dryRun) {
                log("warning: last step done but the quest's completion check doesn't hold");
            }
            finishRun(g);
            return;
        }
        enterStep(stepIndex + 1);
    }

    private void finishRun(GameView g) {
        // Close any splits left open (quest completed early).
        for (int k = pace.splitsDone(); k < pace.splitCount(); k++) pace.completeSplit(k, now);
        pace.finish(now, g.wallMs());
        int total = pace.elapsed(now);
        boolean diamond = total <= route.diamondCutoffTicks;
        boolean pb = false;
        if (!opt.dryRun && !resumed) pb = records.finish(pace.cumulative(), total, route.diamondCutoffTicks);
        state = EngineState.FINISHED;
        paused = false;
        lastResult = "finished " + Ticks.clock(total) + (diamond ? " DIAMOND" : "") + (pb ? " PB" : "");
        log(lastResult + " (" + total + "t)");
        alert(route.questName + ": " + lastResult);
    }

    private void checkPace() {
        PaceTracker.Pace pc = pace.pace(now, records);
        if (pc == PaceTracker.Pace.LOST || pc == PaceTracker.Pace.MISSED) {
            if (opt.autoReset && !opt.dryRun) {
                alert("auto-reset: Diamond is out of reach (" + pc + ")");
                boolean again = launched;
                stop("auto-reset (" + pc.name().toLowerCase(Locale.ROOT) + ")");
                if (again) {
                    restartPending = true; // next tick: a new attempt, reset through the speedrun panel
                    log("auto-reset: the next attempt resets the run through the speedrun panel");
                }
                return;
            }
            if (!alertedLost) {
                alertedLost = true;
                alert("Diamond out of reach (" + pc + ")");
            }
        } else if (pc == PaceTracker.Pace.BEHIND && opt.warnBehind && !alertedBehind) {
            alertedBehind = true;
            alert("behind Diamond pace " + Ticks.deltaShort(pace.liveDelta(now)));
        }
    }

    private void enterStep(int i) {
        stepIndex = i;
        if (i >= 0 && i < steps.size()) timings.add(new StepTiming(steps.get(i).stepId, now, energy));
        stepStartTick = now;
        recoveredTick = -1;
        stepEnteredTick = now;
        actionSent = false;
        effectSeen = false;
        idleTicks = 0;
        stallTicks = 0;
        stallReclicks = 0;
        attempt = 0;
        recovering = false;
        recoveryIndex = 0;
        walks = 0;
        pendings = 0;
        dialoguePtr = 0;
        // answeredMenu is kept: a step that completes on its answer's tick can leave that menu showing.
        dialogueSeen = false;
        pathLogged = false;
        approachCut = false;
        usedInDialogue = false;
        combatTicks = 0;
        combatRecovered = false;
        lastPreWait = null;
        actionStatus = "";
    }

    private void resetRun() {
        paused = false;
        pausedReason = "";
        stepOnce = false;
        resumed = false;
        launched = false;
        officialStart = false;
        speedrunEndedTicks = 0;
        spellTabPrepStep = -1;
        timings.clear();
        prevDoneByItem = false;
        prevDoneByVar = false;
        prevArrivedExact = false;
        stepIndex = -1;
        checks.clear();
        lastResult = "";
        pace.start(-1, 0);
        enterStep(-1);
    }

    private void updateChecks(GameView g) {
        checks.clear();
        if (stepIndex < 0 || stepIndex >= steps.size()) return;
        Step s = steps.get(stepIndex);
        for (Condition c : s.pre) checks.add(new Check("pre " + c.describe(), Conditions.holds(c, g)));
        for (Condition c : s.verify) checks.add(new Check(c.describe(), Conditions.holds(c, g)));
    }

    /** Refreshes the requirement checklist (call any time; SETUP calls it every tick). */
    public void updateReqs(GameView g) {
        reqs.clear();
        for (ItemRequirement q : route.requirements) {
            Condition c = q.condition();
            int carried = q.id != null ? g.itemCount(q.id) : g.itemCount(q.name);
            if (q.id != null ? g.equipped(q.id) : g.equipped(q.name)) carried++;
            int banked = q.id != null ? g.bankCount(q.id) : g.bankCount(q.name);
            reqs.add(new ReqStatus(q, carried, banked, Conditions.holds(c, g)));
        }
    }

    private static String describe(List<Condition> cs) {
        if (cs.isEmpty()) return "-";
        StringBuilder b = new StringBuilder();
        for (Condition c : cs) {
            if (b.length() > 0) b.append(" & ");
            b.append(c.describe());
        }
        return b.toString();
    }

    private void log(String text) {
        long t = pace.started() ? pace.elapsed(now) : 0;
        String line = "[" + Ticks.clock(t) + " " + t + "t] " + text;
        log.addLast(line);
        while (log.size() > 250) log.removeFirst();
        if (listener != null) listener.onLog(line);
    }

    private void alert(String text) {
        if (listener != null) listener.onAlert(text);
    }

    // ================================================================ getters

    public boolean isActive() {
        return state != EngineState.IDLE && state != EngineState.FINISHED;
    }

    /** True while the clock runs (after LAUNCH and SETUP, before the finish). */
    public boolean isRunning() {
        return isActive() && pace.started();
    }

    /** This attempt's step timelines, in order (a step visited twice shows twice). */
    public List<StepTiming> stepTimings() {
        return new ArrayList<>(timings);
    }

    private StepTiming timing() {
        if (timings.isEmpty()) return null;
        StepTiming t = timings.get(timings.size() - 1);
        return t.done < 0 ? t : null;
    }

    /** Retries LAUNCH has used this try (0 on the first try). */
    public int launchTries() {
        return launchTries;
    }

    /** This attempt was launched through the speedrun panel. */
    public boolean isLaunched() {
        return launched;
    }

    /** The game's speedrun timer started this attempt. */
    public boolean officialStart() {
        return officialStart;
    }

    /** The badge: PAUSED while paused (FAILED stays FAILED). */
    public EngineState state() {
        if (state == EngineState.FAILED) return EngineState.FAILED;
        return paused ? EngineState.PAUSED : state;
    }

    public EngineState rawState() {
        return state;
    }

    public boolean isPaused() {
        return paused;
    }

    public String pausedReason() {
        return pausedReason;
    }

    public Route route() {
        return route;
    }

    public PaceTracker pace() {
        return pace;
    }

    public RunRecords records() {
        return records;
    }

    public Options options() {
        return opt;
    }

    public int stepIndex() {
        return stepIndex;
    }

    public int stepCount() {
        return steps.size();
    }

    public Step currentStep() {
        return stepIndex >= 0 && stepIndex < steps.size() ? steps.get(stepIndex) : null;
    }

    public int currentSplit() {
        return stepIndex < 0 ? (pace.splitsDone() >= route.splits.size() ? route.splits.size() - 1 : 0)
                : route.splitOfStep(stepIndex);
    }

    public int attempt() {
        return attempt;
    }

    public String actionStatus() {
        return actionStatus;
    }

    public String lastResult() {
        return lastResult;
    }

    public boolean isResumed() {
        return resumed;
    }

    public List<Check> checks() {
        return new ArrayList<>(checks);
    }

    public List<ReqStatus> requirements() {
        return new ArrayList<>(reqs);
    }

    public long now() {
        return now;
    }

    /** How many times the engine has paused so far; a new pause is a new number. */
    public int pauseCount() {
        return pauseCount;
    }

    public long stepEnteredTick() {
        return stepEnteredTick;
    }

    /** Ticks since the active step was entered. */
    public long ticksInStep() {
        return stepIndex < 0 ? 0 : now - stepEnteredTick;
    }

    /** The last n log lines, oldest first. */
    public List<String> recentLog(int n) {
        List<String> out = new ArrayList<>();
        Iterator<String> it = log.descendingIterator();
        while (it.hasNext() && out.size() < n) out.add(0, it.next());
        return out;
    }
}
