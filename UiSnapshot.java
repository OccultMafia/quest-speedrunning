import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import speedrun.core.engine.Engine;
import speedrun.core.engine.EngineState;
import speedrun.core.model.Route;
import speedrun.core.model.Split;
import speedrun.core.model.Step;
import speedrun.core.quest.QuestInfo;
import speedrun.core.timing.PaceTracker;
import speedrun.core.timing.RunRecords;

/**
 * An immutable copy of everything the side panel shows, built on the client thread and read on
 * the Swing thread, so Swing never touches the engine.
 */
public final class UiSnapshot {

    public static final class SplitRow {
        public final String name;
        public final int targetTicks;
        public final boolean estimated;
        /** Cumulative ticks when done, else -1. */
        public final int actualTicks;
        /** Delta vs target (done: final; active: live); null when pending. */
        public final Integer delta;
        public final boolean done;
        public final boolean active;
        public final boolean bestSegment;

        SplitRow(String name, int targetTicks, boolean estimated, int actualTicks, Integer delta, boolean done,
                boolean active, boolean bestSegment) {
            this.name = name;
            this.targetTicks = targetTicks;
            this.estimated = estimated;
            this.actualTicks = actualTicks;
            this.delta = delta;
            this.done = done;
            this.active = active;
            this.bestSegment = bestSegment;
        }
    }

    public static final class Line {
        public final String text;
        public final boolean ok;
        public final String detail;

        Line(String text, boolean ok, String detail) {
            this.text = text;
            this.ok = ok;
            this.detail = detail;
        }
    }

    public QuestInfo quest;
    public String loadError;
    /** "user" (compiled in the client), "bundled", or null. */
    public String routeSource;
    public String routeVersion;
    public boolean hasEngine;

    public EngineState state = EngineState.IDLE;
    public boolean active;
    public boolean paused;
    public boolean resumed;

    // Pace.
    public boolean started;
    public boolean finished;
    public int elapsedTicks;
    public long elapsedMs;
    public int cutoffTicks;
    public PaceTracker.Pace pace;
    public int liveDelta;
    public Integer liveDeltaPb;
    public int projected;
    public int splitIndex;
    public int splitCount;
    public String splitName = "";
    public int splitElapsed;
    public int splitTarget;
    public final List<Integer> splitTargets = new ArrayList<>();

    // Step.
    public int stepIndex = -1;
    public int stepCount;
    public int attempt;
    public String instruction = "";
    public String status = "";
    public List<Line> checks = Collections.emptyList();

    public List<Line> requirements = Collections.emptyList();
    public List<SplitRow> splits = Collections.emptyList();

    // Stats.
    public int attempts;
    public int diamonds;
    public Integer pbTicks;
    public Integer sobTicks;
    public List<String> log = Collections.emptyList();

    public boolean dryRun;
    public boolean autoReset;

    static UiSnapshot of(Main main) {
        UiSnapshot s = new UiSnapshot();
        s.quest = main.questInfo();
        s.loadError = main.loadError();
        s.routeSource = main.routeSource();
        s.dryRun = main.config().dryRun();
        s.autoReset = main.config().autoReset();
        Engine e = main.engine();
        if (e == null) return s;
        s.hasEngine = true;
        Route r = e.route();
        s.routeVersion = r.routeVersion;
        s.state = e.state();
        s.active = e.isActive();
        s.paused = e.isPaused();
        s.resumed = e.isResumed();

        PaceTracker p = e.pace();
        RunRecords rec = e.records();
        long now = e.now();
        s.started = p.started();
        s.finished = p.finished();
        s.elapsedTicks = p.elapsed(now);
        s.elapsedMs = p.elapsedWallMs(main.view().wallMs());
        s.cutoffTicks = p.cutoff();
        s.pace = p.started() ? p.pace(now, rec) : null;
        s.liveDelta = p.started() ? p.liveDelta(now) : 0;
        s.liveDeltaPb = p.started() ? p.liveDeltaPb(now, rec) : null;
        s.projected = p.started() ? p.projectedFinish(now) : 0;
        s.splitCount = p.splitCount();
        for (int k = 0; k < p.splitCount(); k++) s.splitTargets.add(p.target(k));
        if (s.splitCount > 0) {
            s.splitIndex = Math.min(e.currentSplit(), s.splitCount - 1);
            s.splitName = r.splits.get(s.splitIndex).name;
            s.splitElapsed = p.started() ? p.activeSplitElapsed(now) : 0;
            s.splitTarget = p.targetSegment(s.splitIndex);
        }

        s.stepIndex = e.stepIndex();
        s.stepCount = e.stepCount();
        s.attempt = e.attempt();
        Step st = e.currentStep();
        s.instruction = st != null ? st.title()
                : e.rawState() == EngineState.LAUNCH ? "Setting up the speedrun"
                : e.rawState() == EngineState.SETUP ? "Checking requirements"
                : e.lastResult().isEmpty() ? "Press Start to begin" : e.lastResult();
        s.status = e.isPaused() && !e.pausedReason().isEmpty() ? e.pausedReason() : e.actionStatus();
        List<Line> checks = new ArrayList<>();
        for (Engine.Check c : e.checks()) checks.add(new Line(c.label, c.ok, null));
        s.checks = checks;

        List<Line> reqs = new ArrayList<>();
        for (Engine.ReqStatus q : e.requirements()) {
            String name = (q.req.name != null ? q.req.name : "#" + q.req.id) + ("teleport".equals(q.req.kind) ? " (tele)" : "");
            String detail;
            if ("equipped".equals(q.req.where)) detail = q.met ? "worn" : "not worn";
            else detail = q.carried + "/" + q.req.quantity + (q.banked >= 0 ? " \u00b7 bank " + q.banked : "");
            reqs.add(new Line(name, q.met, detail));
        }
        s.requirements = reqs;

        List<SplitRow> rows = new ArrayList<>();
        for (int k = 0; k < r.splits.size(); k++) {
            Split sp = r.splits.get(k);
            boolean done = p.actual(k) >= 0;
            boolean isActive = p.started() && !p.finished() && k == p.splitsDone();
            Integer delta = done ? Integer.valueOf(p.deltaVsTarget(k)) : isActive ? Integer.valueOf(p.liveDelta(now)) : null;
            Integer best = rec.bestSegment(k);
            boolean bestSeg = done && !e.isResumed() && best != null && p.segment(k) <= best;
            rows.add(new SplitRow(sp.name, p.target(k), "estimated".equals(sp.targetSource), p.actual(k), delta, done,
                    isActive, bestSeg));
        }
        s.splits = rows;

        s.attempts = rec.attempts;
        s.diamonds = rec.diamonds;
        s.pbTicks = rec.pbTicks;
        s.sobTicks = rec.sumOfBest();
        s.log = e.recentLog(4);
        return s;
    }
}
