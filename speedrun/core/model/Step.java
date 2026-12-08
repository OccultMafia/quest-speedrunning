package speedrun.core.model;

import java.util.ArrayList;
import java.util.List;

/**
 * One route step: guard it with {@link #pre}, perform {@link #action}, then advance once every
 * {@link #verify} condition holds. {@link #skipIf} skips a step whose outcome already holds.
 */
public final class Step {
    public String stepId;
    /** Instruction shown in the panel. */
    public String description;
    /** The guide text this step was compiled from (kept for review). */
    public String sourceText;
    /** Diamond target: cumulative ticks from the run start at which this step should be done. */
    public Integer targetTicks;

    public final List<Condition> pre = new ArrayList<>();
    public Action action;
    public final List<Condition> verify = new ArrayList<>();
    public final List<Condition> skipIf = new ArrayList<>();

    /** Dialogue options to pick while this step runs, in preference order (text match). */
    public final List<String> dialogueOptions = new ArrayList<>();
    /** Continue ("spacebar") through dialogue screens with no matching option. */
    public boolean spaceSkip = true;
    /**
     * Walk away from a leftover dialogue (no options) instead of continuing it: the step's action
     * (a walk or another click) closes it. E.g. the chatter after a quest is accepted; an options menu
     * too when this step has no dialogue answers of its own. Only until
     * the action is sent: the dialogue the action itself opens is continued as usual.
     */
    public boolean leaveDialogue;
    /**
     * A dialogue answer (e.g. the "Yes." that starts the quest) sent together with a walk click toward
     * the next step's tile in one tick; picking it ends the step, leaving the chatter after it.
     */
    public String moveOn;
    /** moveOn fires only on a menu whose title contains this (e.g. "quest": the quest-start prompt), when set. */
    public String moveOnTitle;
    /**
     * An item used on the step's NPC together with a dialogue continue (spacebar) in one tick, on the
     * step's first plain dialogue line: the Cook takes two ingredients in the same tick.
     */
    public String useInDialogue;
    /** Hold new actions while the player animates / is in a cutscene. */
    public boolean waitForAnimation = true;
    public boolean waitForCutscene = true;
    /** Ticks the player must be idle after the action before an empty-verify step completes. */
    public int settleTicks = 1;
    /**
     * Send the action exactly this many ticks after the step begins (with animation=false: e.g. the
     * hopper controls 2 ticks after the grain, where 1 tick is too early and the animation's end 1 late).
     */
    public int delayTicks;
    /** A walk that completes as soon as it starts: the walker keeps going while the next steps run. */
    public boolean asyncWalk;
    /** The action goes out while the player walks (an equip, prayer or style click doesn't stop a walk). */
    public boolean whileWalking;
    /** Ticks with no visible effect after which the step's action is retried (25t = 15s). */
    public int timeoutTicks = 25;
    /** Retries before the engine fails the run and pauses. */
    public int retries = 3;
    /** Actions run in order while RECOVERING (after a timeout or failed precondition). */
    public final List<Action> recovery = new ArrayList<>();
    /** Set by the guide compiler when the step could not be fully automated. */
    public boolean needsReview;

    public String title() {
        if (description != null && !description.isEmpty()) return description;
        return action == null ? stepId : action.describe();
    }
}
