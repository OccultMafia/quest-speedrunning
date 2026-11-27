package speedrun.core.route;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import speedrun.core.model.Action;
import speedrun.core.model.ActionType;
import speedrun.core.model.Condition;
import speedrun.core.model.ItemRequirement;
import speedrun.core.model.Params;
import speedrun.core.model.Route;
import speedrun.core.model.Split;
import speedrun.core.model.Step;
import speedrun.core.quest.QuestInfo;
import speedrun.core.quest.QuestRegistry;
import speedrun.core.timing.Ticks;

/** Checks a route's content. Errors stop the engine from running it; warnings are shown. */
public final class RouteValidator {

    public static final class Result {
        public final List<String> errors = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();

        public boolean ok() {
            return errors.isEmpty();
        }

        @Override
        public String toString() {
            StringBuilder b = new StringBuilder();
            for (String e : errors) b.append("ERROR   ").append(e).append('\n');
            for (String w : warnings) b.append("WARNING ").append(w).append('\n');
            if (errors.isEmpty() && warnings.isEmpty()) b.append("OK\n");
            return b.toString();
        }
    }

    private RouteValidator() {
    }

    public static Result validate(Route r) {
        Result res = new Result();
        if (r.schemaVersion != Route.SCHEMA_VERSION) {
            res.errors.add("schemaVersion " + r.schemaVersion + " (expected " + Route.SCHEMA_VERSION + ")");
        }
        if (blank(r.questName)) {
            res.errors.add("questName is missing");
        } else {
            QuestInfo q = QuestRegistry.find(r.questName);
            if (q == null) {
                res.warnings.add("quest \"" + r.questName + "\" is not in the Diamond registry");
            } else {
                if (!q.name.equals(r.questName)) {
                    res.warnings.add("questName \"" + r.questName + "\" differs from registry \"" + q.name + "\"");
                }
                if (r.diamondCutoffTicks != q.diamondTicks || r.diamondCutoffSeconds != q.diamondSeconds) {
                    res.errors.add("Diamond cutoff " + r.diamondCutoffSeconds + "s/" + r.diamondCutoffTicks
                            + "t differs from registry " + q.diamondSeconds + "s/" + q.diamondTicks + "t");
                }
            }
        }
        if (r.diamondCutoffTicks <= 0) {
            res.errors.add("diamondCutoffTicks must be positive");
        } else if (Ticks.fromSeconds(r.diamondCutoffSeconds) != r.diamondCutoffTicks) {
            res.errors.add("diamondCutoffTicks " + r.diamondCutoffTicks + " != round(" + r.diamondCutoffSeconds
                    + "s / 0.6) = " + Ticks.fromSeconds(r.diamondCutoffSeconds));
        }
        int prevRef = 0;
        for (String tier : new String[] {"platinum", "gold", "silver", "bronze"}) {
            Integer s = r.referenceSeconds.get(tier);
            if (s == null) continue;
            if (s < r.diamondCutoffSeconds) res.warnings.add(tier + " time is faster than Diamond");
            if (s < prevRef) res.warnings.add(tier + " time is faster than the tier above it");
            prevRef = s;
        }
        for (int k = 0; k < r.requirements.size(); k++) {
            ItemRequirement q = r.requirements.get(k);
            if (blank(q.name) && q.id == null) res.errors.add("requirement " + (k + 1) + " has no name or id");
            if (q.quantity < 1) res.errors.add("requirement " + label(q) + " quantity < 1");
            if (!"inventory".equals(q.where) && !"equipped".equals(q.where) && !"owned".equals(q.where)) {
                res.errors.add("requirement " + label(q) + " where=\"" + q.where + "\" (inventory|equipped|owned)");
            }
        }
        for (Condition c : r.completion) checkCondition(c, "completion", res);
        if (r.completion.isEmpty()) {
            res.warnings.add("no completion conditions: the run ends after the last step");
        }
        if (r.splits.isEmpty()) res.errors.add("route has no splits");

        Set<String> ids = new HashSet<>();
        int lastTarget = 0;
        int review = 0;
        for (int si = 0; si < r.splits.size(); si++) {
            Split s = r.splits.get(si);
            String sw = "split " + (si + 1) + (blank(s.name) ? "" : " \"" + s.name + "\"");
            if (blank(s.name)) res.errors.add(sw + " has no name");
            if (s.steps.isEmpty()) res.errors.add(sw + " has no steps");
            if (s.targetTicks == null) {
                res.warnings.add(sw + " has no Diamond target");
            } else {
                if (s.targetTicks < lastTarget) {
                    res.errors.add(sw + " target " + s.targetTicks + "t is before the previous split's " + lastTarget + "t");
                }
                lastTarget = s.targetTicks;
            }
            for (Step st : s.steps) {
                String where = "step " + (blank(st.stepId) ? "?" : st.stepId);
                if (blank(st.stepId)) res.errors.add("a step in " + sw + " has no stepId");
                else if (!ids.add(st.stepId)) res.errors.add("duplicate stepId " + st.stepId);
                if (st.action == null && st.verify.isEmpty()) {
                    res.errors.add(where + " has neither an action nor verify conditions");
                }
                if (st.action != null) checkAction(st.action, where, res);
                if (st.action != null && st.action.type == ActionType.WAIT_UNTIL && st.verify.isEmpty()) {
                    res.errors.add(where + " is WAIT_UNTIL with no verify conditions");
                }
                for (Condition c : st.pre) checkCondition(c, where + " precondition", res);
                for (Condition c : st.verify) checkCondition(c, where + " verify", res);
                for (Condition c : st.skipIf) checkCondition(c, where + " skipIf", res);
                for (Action a : st.recovery) checkAction(a, where + " recovery", res);
                if (st.timeoutTicks < 1) res.errors.add(where + " timeoutTicks < 1");
                if (st.retries < 0) res.errors.add(where + " retries < 0");
                if (st.targetTicks != null && s.targetTicks != null && st.targetTicks > s.targetTicks) {
                    res.warnings.add(where + " target is after its split's target");
                }
                if (st.needsReview || (st.action != null && st.action.type == ActionType.MANUAL)) review++;
            }
        }
        if (lastTarget > r.diamondCutoffTicks && r.diamondCutoffTicks > 0) {
            res.warnings.add("last split target " + lastTarget + "t is past the Diamond cutoff " + r.diamondCutoffTicks + "t");
        }
        if (review > 0) {
            res.warnings.add(review + " step(s) need review (MANUAL or needsReview): the engine pauses on MANUAL steps");
        }
        return res;
    }

    private static void checkAction(Action a, String where, Result res) {
        if (a.type == null) {
            res.errors.add(where + ": action has no type");
            return;
        }
        checkRequired(a, a.type.required(), where + " " + a.type, res);
        if (a.has("tile") && a.tile() == null) res.errors.add(where + " " + a.type + ": bad tile " + a.str("tile"));
        if (a.type == ActionType.WAIT_TICKS && a.integer("ticks", 0) < 1) {
            res.errors.add(where + " WAIT_TICKS needs ticks >= 1");
        }
        if (a.type == ActionType.DIALOGUE && a.has("index") && a.integer("index", 0) < 1) {
            res.errors.add(where + " DIALOGUE index is 1-based");
        }
        if ((a.type == ActionType.NPC || a.type == ActionType.OBJECT || a.type == ActionType.GROUND_ITEM)
                && !a.has("tile")) {
            res.warnings.add(where + " " + a.type + " " + a.target() + " has no tile: it must already be nearby");
        }
    }

    private static void checkCondition(Condition c, String where, Result res) {
        if (c.type == null) {
            res.errors.add(where + ": condition has no type");
            return;
        }
        checkRequired(c, c.type.required(), where + " " + c.type, res);
        String op = c.op();
        if (!op.matches("==|!=|>=|<=|>|<")) res.errors.add(where + " " + c.type + ": bad op " + op);
        if (c.has("tile") && c.tile() == null) res.errors.add(where + " " + c.type + ": bad tile");
    }

    private static void checkRequired(Params p, String[] groups, String where, Result res) {
        for (String g : groups) {
            boolean any = false;
            for (String k : g.split("\\|")) {
                if (k.equals("tile") ? p.tile() != null : p.has(k)) any = true;
            }
            if (!any) res.errors.add(where + " needs " + g.replace("|", " or "));
        }
    }

    private static String label(ItemRequirement q) {
        return q.name != null ? q.name : "#" + q.id;
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
