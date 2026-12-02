package speedrun.core.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A compiled, versioned quest speedrun route. JSON form: see README.md. */
public final class Route {
    public static final String SCHEMA = "osrs-quest-route";
    public static final int SCHEMA_VERSION = 1;

    public int schemaVersion = SCHEMA_VERSION;
    public String routeVersion = "0.1.0";

    /** "0.1.3" -> "0.1.4"; a version whose last part isn't a number gets ".1" added. */
    public static String nextPatch(String version) {
        if (version == null || version.isEmpty()) return "0.1.0";
        String[] parts = version.split("\\.");
        try {
            parts[parts.length - 1] = String.valueOf(Integer.parseInt(parts[parts.length - 1]) + 1);
            return String.join(".", parts);
        } catch (NumberFormatException e) {
            return version + ".1";
        }
    }
    public String questName;
    public String difficulty;
    public String length;
    public int diamondCutoffSeconds;
    public int diamondCutoffTicks;
    /** Optional seconds for "bronze", "silver", "gold", "platinum". */
    public final Map<String, Integer> referenceSeconds = new LinkedHashMap<>();
    /** Where the route came from: url, title, compiledAt, compiler. */
    public final Map<String, Object> source = new LinkedHashMap<>();
    public final List<ItemRequirement> requirements = new ArrayList<>();
    /** Conditions that hold once the quest is complete (ends the run when all hold). */
    public final List<Condition> completion = new ArrayList<>();
    public final List<Split> splits = new ArrayList<>();
    /** Free-text notes, e.g. what still needs review. */
    public final List<String> notes = new ArrayList<>();

    public int stepCount() {
        int n = 0;
        for (Split s : splits) n += s.steps.size();
        return n;
    }

    /** Steps in order across all splits. */
    public List<Step> allSteps() {
        List<Step> out = new ArrayList<>();
        for (Split s : splits) out.addAll(s.steps);
        return out;
    }

    /** Index of the split that contains the flat step index, or -1. */
    public int splitOfStep(int stepIndex) {
        int n = 0;
        for (int k = 0; k < splits.size(); k++) {
            n += splits.get(k).steps.size();
            if (stepIndex < n) return k;
        }
        return -1;
    }

    /** Flat index of the first step of split k. */
    public int firstStepOfSplit(int k) {
        int n = 0;
        for (int j = 0; j < k && j < splits.size(); j++) n += splits.get(j).steps.size();
        return n;
    }
}
