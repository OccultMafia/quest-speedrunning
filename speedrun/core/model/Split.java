package speedrun.core.model;

import java.util.ArrayList;
import java.util.List;

/** A named group of steps with one Diamond target (cumulative ticks from the run start). */
public final class Split {
    public String name;
    public Integer targetTicks;
    /** "guide" when the guide gave the time, "estimated" when the compiler spread the cutoff. */
    public String targetSource = "guide";
    public final List<Step> steps = new ArrayList<>();

    public Split() {
    }

    public Split(String name) {
        this.name = name;
    }
}
