package speedrun.core.timing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Personal Best and Sum of Best for one quest route. Split data is kept per split name list, so a
 * route whose splits change starts its split records afresh (the PB total stays).
 */
public final class RunRecords {
    public int attempts;
    public int completions;
    public int diamonds;
    /** PB total ticks, or null. */
    public Integer pbTicks;
    /** Cumulative ticks at each split of the PB run (null entries when unknown). */
    public Integer[] pbSplits;
    /** Best segment ticks per split, from any attempt (finished or not). */
    public Integer[] bestSegments;
    public List<String> splitNames = new ArrayList<>();

    public RunRecords() {
        this(new ArrayList<String>());
    }

    public RunRecords(List<String> splitNames) {
        this.splitNames = new ArrayList<>(splitNames);
        pbSplits = new Integer[splitNames.size()];
        bestSegments = new Integer[splitNames.size()];
    }

    /** Fits the records to a route's split names, dropping split data that no longer lines up. */
    public void alignTo(List<String> names) {
        if (names.equals(splitNames)) return;
        splitNames = new ArrayList<>(names);
        pbSplits = new Integer[names.size()];
        bestSegments = new Integer[names.size()];
    }

    public void startAttempt() {
        attempts++;
    }

    /** Records a finished segment; returns true when it is a new best segment. */
    public boolean recordSegment(int split, int segmentTicks) {
        if (split < 0 || split >= bestSegments.length || segmentTicks < 0) return false;
        if (bestSegments[split] == null || segmentTicks < bestSegments[split]) {
            bestSegments[split] = segmentTicks;
            return true;
        }
        return false;
    }

    /**
     * Records a finished run with cumulative split ticks. Returns true when it is a new PB.
     */
    public boolean finish(int[] cumulative, int totalTicks, int diamondCutoffTicks) {
        completions++;
        if (totalTicks <= diamondCutoffTicks) diamonds++;
        if (pbTicks == null || totalTicks < pbTicks) {
            pbTicks = totalTicks;
            pbSplits = new Integer[splitNames.size()];
            for (int k = 0; k < pbSplits.length && k < cumulative.length; k++) pbSplits[k] = cumulative[k];
            return true;
        }
        return false;
    }

    /** Sum of Best, or null while any split has no best segment. */
    public Integer sumOfBest() {
        if (bestSegments.length == 0) return null;
        int sum = 0;
        for (Integer s : bestSegments) {
            if (s == null) return null;
            sum += s;
        }
        return sum;
    }

    public Integer pbAt(int split) {
        return split >= 0 && split < pbSplits.length ? pbSplits[split] : null;
    }

    public Integer bestSegment(int split) {
        return split >= 0 && split < bestSegments.length ? bestSegments[split] : null;
    }

    // ------------------------------------------------------------ persistence

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("attempts", (long) attempts);
        m.put("completions", (long) completions);
        m.put("diamonds", (long) diamonds);
        if (pbTicks != null) m.put("pbTicks", (long) pbTicks);
        m.put("splitNames", new ArrayList<Object>(splitNames));
        m.put("pbSplits", toList(pbSplits));
        m.put("bestSegments", toList(bestSegments));
        return m;
    }

    @SuppressWarnings("unchecked")
    public static RunRecords fromMap(Map<String, Object> m) {
        List<String> names = new ArrayList<>();
        Object n = m.get("splitNames");
        if (n instanceof List) for (Object o : (List<Object>) n) names.add(String.valueOf(o));
        RunRecords r = new RunRecords(names);
        r.attempts = num(m.get("attempts"), 0);
        r.completions = num(m.get("completions"), 0);
        r.diamonds = num(m.get("diamonds"), 0);
        r.pbTicks = m.get("pbTicks") == null ? null : num(m.get("pbTicks"), 0);
        fill(r.pbSplits, m.get("pbSplits"));
        fill(r.bestSegments, m.get("bestSegments"));
        return r;
    }

    private static List<Object> toList(Integer[] a) {
        List<Object> l = new ArrayList<>();
        for (Integer i : a) l.add(i == null ? null : (Object) (long) i);
        return l;
    }

    private static void fill(Integer[] into, Object src) {
        if (!(src instanceof List)) return;
        List<?> l = (List<?>) src;
        for (int k = 0; k < into.length && k < l.size(); k++) {
            into[k] = l.get(k) == null ? null : num(l.get(k), 0);
        }
    }

    private static int num(Object o, int def) {
        return o instanceof Number ? ((Number) o).intValue() : def;
    }
}
