package speedrun.core.engine;

import java.util.HashSet;
import java.util.Set;
import speedrun.core.model.ActionType;
import speedrun.core.model.Step;

/**
 * Decides when a running attempt needs Claude. Call check() after every engine tick, and
 * sent(incident) once the incident was written: until then check() offers it again each tick
 * (the bridge may throttle it), and once sent it isn't offered again.
 *
 * <ul>
 *   <li>failed and no_answer: once per engine pause, so the same problem after a Resume is
 *       reported again;</li>
 *   <li>recovering: once per step visit, at its first recovery (or a launch's first retry), so a
 *       stuck step is reported after one timeout rather than at the final failure;</li>
 *   <li>stuck: once per run of unpaused ticks above the limit; paused time doesn't count, and the
 *       clock restarts after each pause.</li>
 * </ul>
 */
public final class IncidentWatch {
    public static final int STUCK_MIN_TICKS = 200;
    /** Largest tick gap counted between two checks (a break or a lagging client isn't "stuck"). */
    static final long MAX_GAP_TICKS = 2;

    public static final class Incident {
        public final String trigger;
        public final String summary;
        final String key;

        Incident(String trigger, String key, String summary) {
            this.trigger = trigger;
            this.key = key;
            this.summary = summary;
        }
    }

    private final Set<String> sent = new HashSet<>();
    private String visit;
    private int seenPauses;
    private long activeTicks;
    private long lastNow;

    /** Forgets everything; call when an attempt starts. */
    public void reset() {
        sent.clear();
        visit = null;
    }

    /** Marks an incident from check() as written, so it isn't offered again. */
    public void sent(Incident inc) {
        if (inc != null) sent.add(inc.key);
    }

    public Incident check(Engine e) {
        if (e == null || !e.isActive()) return null;
        Step s = e.currentStep();
        if (s == null) {
            // Before step 1: a failed launch (speedrun panel), or its first retry.
            if (e.rawState() == EngineState.FAILED) return offer("failed", "launch#" + e.pauseCount(), e.pausedReason());
            if (e.rawState() == EngineState.LAUNCH && e.launchTries() >= 1) {
                return offer("recovering", "launch@" + e.stepEnteredTick(), "launch retry " + e.launchTries() + ": " + e.actionStatus());
            }
            return null;
        }
        if (!e.isRunning()) return null;
        String v = s.stepId + "@" + e.stepEnteredTick();
        boolean paused = e.isPaused();
        int pauses = e.pauseCount();
        if (!v.equals(visit)) {
            visit = v;
            activeTicks = paused ? 0 : e.ticksInStep();
        } else if (paused || pauses != seenPauses) {
            activeTicks = 0; // paused now, or paused and resumed since the last check
        } else {
            activeTicks += Math.max(0, Math.min(MAX_GAP_TICKS, e.now() - lastNow));
        }
        seenPauses = pauses;
        lastNow = e.now();

        String episode = v + "#" + pauses;
        if (e.rawState() == EngineState.FAILED) {
            return offer("failed", episode, e.pausedReason());
        }
        if (paused && e.pausedReason().startsWith("dialogue has no scripted answer")) {
            return offer("no_answer", episode, "step " + s.stepId + ": dialogue has no scripted answer");
        }
        if (e.rawState() == EngineState.RECOVERING && e.attempt() >= 1) {
            return offer("recovering", v, "step " + s.stepId + " recovering (attempt " + e.attempt()
                    + "/" + s.retries + "): " + e.actionStatus());
        }
        boolean manual = s.action != null && s.action.type == ActionType.MANUAL;
        long limit = Math.max(2L * s.timeoutTicks, STUCK_MIN_TICKS);
        if (!manual && !paused && activeTicks > limit) {
            return offer("stuck", episode, "step " + s.stepId + " running " + activeTicks + " ticks (limit " + limit + ")");
        }
        return null;
    }

    private Incident offer(String trigger, String key, String summary) {
        String k = trigger + ":" + key;
        return sent.contains(k) ? null : new Incident(trigger, k, summary);
    }
}
