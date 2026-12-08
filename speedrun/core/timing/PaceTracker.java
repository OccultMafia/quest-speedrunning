package speedrun.core.timing;

import java.util.Arrays;

import speedrun.core.model.Route;

/**
 * Tracks one attempt's split times against the route's Diamond split targets, the PB and the
 * Sum of Best. All times are game ticks since the run started (the clock never pauses: the game
 * doesn't stop for the bot). Wall-clock time is kept alongside for display.
 */
public final class PaceTracker {

    public enum Pace {
        /** Projected finish at least {@link #BAND} ticks under the cutoff. */
        AHEAD,
        /** Within {@link #BAND} ticks of the cutoff. */
        ON_PACE,
        /** Projected over the cutoff, but the Sum of Best can still make it. */
        BEHIND,
        /** Even the best known segments can't make Diamond any more. */
        LOST,
        /** Past the cutoff. */
        MISSED,
        FINISHED_DIAMOND,
        FINISHED
    }

    public static final int BAND = 3;

    private final int cutoff;
    /** Cumulative Diamond target per split (route targets; missing ones filled evenly). */
    private final int[] targets;
    private final int[] actual;
    /** Splits whose target is a guess (estimated by the compiler or spread evenly), not a guide time. */
    private final boolean[] guessed;
    private int done;
    private long startTick = -1;
    private long startWallMs;
    private long finishTick = -1;
    private long finishWallMs;

    public PaceTracker(Route route) {
        this.cutoff = route.diamondCutoffTicks;
        int n = route.splits.size();
        targets = new int[n];
        guessed = new boolean[n];
        int prev = 0;
        for (int k = 0; k < n; k++) {
            Integer t = route.splits.get(k).targetTicks;
            guessed[k] = t == null || "estimated".equals(route.splits.get(k).targetSource);
            if (t == null) {
                // Spread what's left evenly over the splits without a target up to the next one.
                int next = cutoff;
                int gap = 1;
                for (int j = k + 1; j < n; j++) {
                    gap++;
                    if (route.splits.get(j).targetTicks != null) {
                        next = route.splits.get(j).targetTicks;
                        break;
                    }
                }
                t = prev + Math.max(0, next - prev) / gap;
            }
            targets[k] = t;
            prev = t;
        }
        actual = new int[n];
        Arrays.fill(actual, -1);
    }

    public void start(long tick, long wallMs) {
        startTick = tick;
        startWallMs = wallMs;
        finishTick = -1;
        done = 0;
        Arrays.fill(actual, -1);
    }

    public boolean started() {
        return startTick >= 0;
    }

    public boolean finished() {
        return finishTick >= 0;
    }

    public int elapsed(long tick) {
        if (startTick < 0) return 0;
        long end = finishTick >= 0 ? finishTick : tick;
        return (int) Math.max(0, end - startTick);
    }

    public long elapsedWallMs(long wallMs) {
        if (startTick < 0) return 0;
        return Math.max(0, (finishTick >= 0 ? finishWallMs : wallMs) - startWallMs);
    }

    /**
     * Moves the clock's zero to tick (the game's timer started) and keeps the splits already done:
     * they finished before the timer (pre-quest set-up), so each counts 0 ticks.
     */
    public void rebase(long tick, long wallMs) {
        startTick = tick;
        startWallMs = wallMs;
        for (int k = 0; k < done; k++) actual[k] = 0;
    }

    /** Marks split k done at tick; returns its segment ticks. Splits must finish in order. */
    public int completeSplit(int k, long tick) {
        if (k != done || k >= actual.length) return -1;
        actual[k] = elapsed(tick);
        done++;
        return segment(k);
    }

    public void finish(long tick, long wallMs) {
        if (finishTick < 0) {
            finishTick = tick;
            finishWallMs = wallMs;
        }
    }

    public int splitsDone() {
        return done;
    }

    public int splitCount() {
        return targets.length;
    }

    public int target(int k) {
        return targets[k];
    }

    public int targetSegment(int k) {
        return targets[k] - (k == 0 ? 0 : targets[k - 1]);
    }

    /** Cumulative ticks at split k, or -1 when not done. */
    public int actual(int k) {
        return actual[k];
    }

    /** Segment ticks of split k, or -1 when not done. */
    public int segment(int k) {
        if (actual[k] < 0) return -1;
        return actual[k] - (k == 0 ? 0 : actual[k - 1]);
    }

    public int[] cumulative() {
        return actual.clone();
    }

    /** Completed split k vs its Diamond target (positive = behind). */
    public int deltaVsTarget(int k) {
        return actual[k] < 0 ? 0 : actual[k] - targets[k];
    }

    /** Completed split k vs the PB's split, or null with no PB split. */
    public Integer deltaVsPb(int k, RunRecords rec) {
        Integer pb = rec == null ? null : rec.pbAt(k);
        if (pb == null || actual[k] < 0) return null;
        return actual[k] - pb;
    }

    /** Ticks into the active split. */
    public int activeSplitElapsed(long tick) {
        int base = done == 0 ? 0 : actual[done - 1];
        return Math.max(0, elapsed(tick) - base);
    }

    /**
     * Live delta vs the Diamond target: the last completed split's delta, or how far the active
     * split already overran its target, whichever is worse.
     */
    public int liveDelta(long tick) {
        int last = done == 0 ? 0 : deltaVsTarget(done - 1);
        if (done >= targets.length) return last;
        int over = elapsed(tick) - targets[done];
        return Math.max(last, over);
    }

    /** Live delta vs the PB (same rule as {@link #liveDelta}), or null without PB splits. */
    public Integer liveDeltaPb(long tick, RunRecords rec) {
        if (rec == null || rec.pbTicks == null) return null;
        Integer last = done == 0 ? Integer.valueOf(0) : deltaVsPb(done - 1, rec);
        if (last == null) return null;
        if (done >= targets.length) return last;
        Integer pbNext = rec.pbAt(done);
        if (pbNext == null) return last;
        return Math.max(last, elapsed(tick) - pbNext);
    }

    /** Projected finish if the remaining splits go exactly to their targets' segments. */
    public int projectedFinish(long tick) {
        if (done >= targets.length) return elapsed(tick);
        int el = elapsed(tick);
        int remainingActive = Math.max(0, targetSegment(done) - activeSplitElapsed(tick));
        int rest = 0;
        for (int k = done + 1; k < targets.length; k++) rest += targetSegment(k);
        return el + remainingActive + rest;
    }

    /**
     * Best possible finish: the remaining segments at their best known times. A segment with no
     * record counts its guide target, or nothing when that target is only a guess: estimated
     * targets fill the cutoff exactly, so treating them as a floor would call the run lost as
     * soon as it fell one tick behind.
     */
    public int bestPossibleFinish(long tick, RunRecords rec) {
        if (done >= targets.length) return elapsed(tick);
        int el = elapsed(tick);
        int bestActive = best(done, rec);
        int remainingActive = Math.max(0, bestActive - activeSplitElapsed(tick));
        int rest = 0;
        for (int k = done + 1; k < targets.length; k++) rest += best(k, rec);
        return el + remainingActive + rest;
    }

    private int best(int k, RunRecords rec) {
        Integer b = rec == null ? null : rec.bestSegment(k);
        int t = guessed[k] ? 0 : targetSegment(k);
        return b == null ? t : guessed[k] ? b : Math.min(b, t);
    }

    public Pace pace(long tick, RunRecords rec) {
        int el = elapsed(tick);
        if (finished()) return el <= cutoff ? Pace.FINISHED_DIAMOND : Pace.FINISHED;
        if (el > cutoff) return Pace.MISSED;
        if (bestPossibleFinish(tick, rec) > cutoff) return Pace.LOST;
        int lead = cutoff - projectedFinish(tick);
        int delta = liveDelta(tick);
        if (lead >= BAND && delta <= 0) return Pace.AHEAD;
        if (lead < -BAND || delta > BAND) return Pace.BEHIND;
        return Pace.ON_PACE;
    }

    public int cutoff() {
        return cutoff;
    }
}
