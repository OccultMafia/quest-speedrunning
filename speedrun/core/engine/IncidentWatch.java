package speedrun.core.engine;

import java.util.HashSet;
import java.util.Set;
import speedrun.core.model.ActionType;
import speedrun.core.model.Step;

/**
 * Decides when a running attempt needs Claude. Call check() after every engine tick.
 *
 * <ul>
 *   <li>failed and no_answer fire once per pause of a step visit, so the same problem after a
 *       Resume is reported again;</li>
 *   <li>recovering fires once per step visit;</li>
 *   <li>stuck fires once per run of unpaused ticks: paused time doesn't count, and the clock
 *       restarts after each pause.</li>
 * </ul>
 */
public final class IncidentWatch {
    public static final int STUCK_MIN_TICKS = 200;
    /** Largest tick gap counted between two checks (a break or a lagging client isn't "stuck"). */
    static final long MAX_GAP_TICKS = 2;

    public static final class Incident {
        public final String trigger;
        public final String summary;

        Incident(String trigger, String summary) {
            this.trigger = trigger;
            this.summary = summary;
        }
    }

    private final Set<String> fired = new HashSet<>();
    private String visit;
    private int pauses;
    private boolean wasPaused;
    private long activeTicks;
    private long lastNow;

    /** Forgets everything; call when an attempt starts. */
    public void reset() {
        fired.clear();
        visit = null;
    }

    public Incident check(Engine e) {
        if (e == null || !e.isRunning()) return null;
        Step s = e.currentStep();
        if (s == null) return null;
        String v = s.stepId + "@" + e.stepEnteredTick();
        boolean paused = e.isPaused();
        if (!v.equals(visit)) {
            visit = v;
            pauses = paused ? 1 : 0;
            wasPaused = paused;
            activeTicks = paused ? 0 : e.ticksInStep();
            lastNow = e.now();
        } else {
            if (paused && !wasPaused) pauses++;
            if (!paused && !wasPaused) activeTicks += Math.max(0, Math.min(MAX_GAP_TICKS, e.now() - lastNow));
            if (!paused && wasPaused) activeTicks = 0;
            wasPaused = paused;
            lastNow = e.now();
        }
        String episode = v + "#" + pauses;
        if (e.rawState() == EngineState.FAILED) {
            return fire("failed", episode, e.pausedReason());
        }
        if (paused && e.pausedReason().startsWith("dialogue has no scripted answer")) {
            return fire("no_answer", episode, "step " + s.stepId + ": dialogue has no scripted answer");
        }
        if (e.rawState() == EngineState.RECOVERING && e.attempt() >= 2) {
            return fire("recovering", v, "step " + s.stepId + " recovering again (attempt " + e.attempt()
                    + "/" + s.retries + "): " + e.actionStatus());
        }
        boolean manual = s.action != null && s.action.type == ActionType.MANUAL;
        long limit = Math.max(2L * s.timeoutTicks, STUCK_MIN_TICKS);
        if (!manual && !paused && activeTicks > limit) {
            return fire("stuck", episode, "step " + s.stepId + " running " + activeTicks + " ticks (limit " + limit + ")");
        }
        return null;
    }

    private Incident fire(String trigger, String key, String summary) {
        return fired.add(trigger + ":" + key) ? new Incident(trigger, summary) : null;
    }
}
