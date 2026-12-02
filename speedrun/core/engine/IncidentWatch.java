package speedrun.core.engine;

import java.util.HashSet;
import java.util.Set;
import speedrun.core.model.ActionType;
import speedrun.core.model.Step;

/**
 * Decides when a running attempt needs Claude. Each trigger fires at most once per step visit
 * (failed and no_answer once per attempt of that visit). Call check() after every engine tick.
 */
public final class IncidentWatch {
    public static final int STUCK_MIN_TICKS = 200;

    public static final class Incident {
        public final String trigger;
        public final String summary;

        Incident(String trigger, String summary) {
            this.trigger = trigger;
            this.summary = summary;
        }
    }

    private final Set<String> fired = new HashSet<>();

    public void reset() {
        fired.clear();
    }

    public Incident check(Engine e) {
        if (e == null || !e.isRunning()) return null;
        Step s = e.currentStep();
        if (s == null) return null;
        String visit = s.stepId + "@" + e.stepEnteredTick();
        if (e.rawState() == EngineState.FAILED) {
            return fire("failed", visit + "#" + e.attempt(), "step " + s.stepId + " failed: " + e.pausedReason());
        }
        if (e.isPaused() && e.pausedReason().startsWith("dialogue has no scripted answer")) {
            return fire("no_answer", visit + "#" + e.attempt(), "step " + s.stepId + ": dialogue has no scripted answer");
        }
        if (e.rawState() == EngineState.RECOVERING && e.attempt() >= 2) {
            return fire("recovering", visit, "step " + s.stepId + " recovering again (attempt " + e.attempt()
                    + "/" + s.retries + "): " + e.actionStatus());
        }
        boolean manual = s.action != null && s.action.type == ActionType.MANUAL;
        long limit = Math.max(2L * s.timeoutTicks, STUCK_MIN_TICKS);
        if (!manual && !e.isPaused() && e.ticksInStep() > limit) {
            return fire("stuck", visit, "step " + s.stepId + " running " + e.ticksInStep() + " ticks (limit " + limit + ")");
        }
        return null;
    }

    private Incident fire(String trigger, String key, String summary) {
        return fired.add(trigger + ":" + key) ? new Incident(trigger, summary) : null;
    }
}
