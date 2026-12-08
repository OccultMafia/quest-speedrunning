package speedrun.core.route;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import speedrun.core.json.Json;
import speedrun.core.json.JsonException;
import speedrun.core.model.Action;
import speedrun.core.model.ActionType;
import speedrun.core.model.Condition;
import speedrun.core.model.ConditionType;
import speedrun.core.model.ItemRequirement;
import speedrun.core.model.Route;
import speedrun.core.model.Split;
import speedrun.core.model.Step;

/**
 * Reads and writes route JSON. Reading is lenient about missing optional fields and strict about
 * shape (a wrong type throws {@link JsonException}); {@link RouteValidator} checks the content.
 */
public final class RouteCodec {
    private RouteCodec() {
    }

    // ------------------------------------------------------------------ read

    public static Route read(String json) {
        return fromMap(Json.parseObject(json));
    }

    public static Route fromMap(Map<String, Object> m) {
        Route r = new Route();
        Object schema = m.get("schema");
        if (schema != null && !Route.SCHEMA.equals(schema)) {
            throw new JsonException("not a route file (schema \"" + schema + "\")");
        }
        r.schemaVersion = intOr(m.get("schemaVersion"), Route.SCHEMA_VERSION);
        if (r.schemaVersion > Route.SCHEMA_VERSION) {
            throw new JsonException("route schemaVersion " + r.schemaVersion + " is newer than this script ("
                    + Route.SCHEMA_VERSION + ")");
        }
        r.routeVersion = strOr(m.get("routeVersion"), r.routeVersion);
        r.questName = strOr(m.get("questName"), null);
        r.difficulty = strOr(m.get("difficulty"), null);
        r.length = strOr(m.get("length"), null);
        r.diamondCutoffSeconds = intOr(m.get("diamondCutoffSeconds"), 0);
        r.diamondCutoffTicks = intOr(m.get("diamondCutoffTicks"), 0);
        for (Map.Entry<String, Object> e : map(m.get("referenceTimes"), "referenceTimes").entrySet()) {
            r.referenceSeconds.put(e.getKey(), intOr(e.getValue(), 0));
        }
        r.source.putAll(map(m.get("source"), "source"));
        for (Object o : list(m.get("requirements"), "requirements")) {
            r.requirements.add(requirement(map(o, "requirement")));
        }
        for (Object o : list(m.get("completion"), "completion")) {
            r.completion.add(condition(map(o, "completion condition")));
        }
        for (Object o : list(m.get("notes"), "notes")) {
            r.notes.add(String.valueOf(o));
        }
        for (Object o : list(m.get("splits"), "splits")) {
            r.splits.add(split(map(o, "split")));
        }
        return r;
    }

    private static ItemRequirement requirement(Map<String, Object> m) {
        ItemRequirement q = new ItemRequirement();
        q.name = strOr(m.get("name"), null);
        q.id = m.get("id") == null ? null : intOr(m.get("id"), 0);
        q.quantity = intOr(m.get("quantity"), 1);
        q.where = strOr(m.get("where"), "inventory");
        q.kind = strOr(m.get("kind"), "item");
        q.note = strOr(m.get("note"), null);
        return q;
    }

    private static Split split(Map<String, Object> m) {
        Split s = new Split(strOr(m.get("name"), null));
        s.targetTicks = m.get("targetTicks") == null ? null : intOr(m.get("targetTicks"), 0);
        if (s.targetTicks == null && m.get("targetSeconds") != null) {
            s.targetTicks = speedrun.core.timing.Ticks.fromSeconds(dbl(m.get("targetSeconds")));
        }
        s.targetSource = strOr(m.get("targetSource"), "guide");
        for (Object o : list(m.get("steps"), "steps")) {
            s.steps.add(step(map(o, "step")));
        }
        return s;
    }

    private static Step step(Map<String, Object> m) {
        Step s = new Step();
        s.stepId = strOr(m.get("stepId"), null);
        s.description = strOr(m.get("description"), null);
        s.sourceText = strOr(m.get("sourceText"), null);
        s.targetTicks = m.get("targetTicks") == null ? null : intOr(m.get("targetTicks"), 0);
        if (s.targetTicks == null && m.get("targetSeconds") != null) {
            s.targetTicks = speedrun.core.timing.Ticks.fromSeconds(dbl(m.get("targetSeconds")));
        }
        for (Object o : list(m.get("preconditions"), "preconditions")) s.pre.add(condition(map(o, "precondition")));
        if (m.get("action") != null) s.action = action(map(m.get("action"), "action"));
        for (Object o : list(m.get("verify"), "verify")) s.verify.add(condition(map(o, "verify condition")));
        for (Object o : list(m.get("skipIf"), "skipIf")) s.skipIf.add(condition(map(o, "skipIf condition")));
        Map<String, Object> d = map(m.get("dialogue"), "dialogue");
        for (Object o : list(d.get("options"), "dialogue.options")) s.dialogueOptions.add(String.valueOf(o));
        s.spaceSkip = boolOr(d.get("spaceSkip"), true);
        s.leaveDialogue = boolOr(d.get("leave"), false);
        if (d.get("moveOn") != null) s.moveOn = String.valueOf(d.get("moveOn"));
        if (d.get("moveOnTitle") != null) s.moveOnTitle = String.valueOf(d.get("moveOnTitle"));
        if (d.get("useInDialogue") != null) s.useInDialogue = String.valueOf(d.get("useInDialogue"));
        Map<String, Object> w = map(m.get("wait"), "wait");
        s.waitForAnimation = boolOr(w.get("animation"), true);
        s.waitForCutscene = boolOr(w.get("cutscene"), true);
        s.settleTicks = intOr(w.get("settleTicks"), s.settleTicks);
        s.delayTicks = intOr(w.get("delayTicks"), s.delayTicks);
        s.asyncWalk = boolOr(w.get("asyncWalk"), false);
        s.whileWalking = boolOr(w.get("whileWalking"), false);
        s.timeoutTicks = intOr(m.get("timeoutTicks"), s.timeoutTicks);
        s.retries = intOr(m.get("retries"), s.retries);
        for (Object o : list(m.get("recovery"), "recovery")) s.recovery.add(action(map(o, "recovery action")));
        s.needsReview = boolOr(m.get("needsReview"), false);
        return s;
    }

    private static Action action(Map<String, Object> m) {
        Action a = new Action();
        String t = strOr(m.get("type"), null);
        a.type = ActionType.parse(t);
        if (a.type == null) throw new JsonException("unknown action type \"" + t + "\"");
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (!e.getKey().equals("type")) a.params.put(e.getKey(), e.getValue());
        }
        return a;
    }

    private static Condition condition(Map<String, Object> m) {
        Condition c = new Condition();
        String t = strOr(m.get("type"), null);
        c.type = ConditionType.parse(t);
        if (c.type == null) throw new JsonException("unknown condition type \"" + t + "\"");
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (!e.getKey().equals("type")) c.params.put(e.getKey(), e.getValue());
        }
        return c;
    }

    // ----------------------------------------------------------------- write

    public static String write(Route r) {
        return Json.write(toMap(r));
    }

    public static Map<String, Object> toMap(Route r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", Route.SCHEMA);
        m.put("schemaVersion", (long) r.schemaVersion);
        m.put("routeVersion", r.routeVersion);
        m.put("questName", r.questName);
        putIf(m, "difficulty", r.difficulty);
        putIf(m, "length", r.length);
        m.put("diamondCutoffSeconds", (long) r.diamondCutoffSeconds);
        m.put("diamondCutoffTicks", (long) r.diamondCutoffTicks);
        if (!r.referenceSeconds.isEmpty()) {
            Map<String, Object> ref = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> e : r.referenceSeconds.entrySet()) ref.put(e.getKey(), (long) e.getValue());
            m.put("referenceTimes", ref);
        }
        if (!r.source.isEmpty()) m.put("source", new LinkedHashMap<>(r.source));
        if (!r.notes.isEmpty()) m.put("notes", new ArrayList<Object>(r.notes));
        List<Object> reqs = new ArrayList<>();
        for (ItemRequirement q : r.requirements) {
            Map<String, Object> qm = new LinkedHashMap<>();
            putIf(qm, "name", q.name);
            if (q.id != null) qm.put("id", (long) q.id);
            qm.put("quantity", (long) q.quantity);
            qm.put("where", q.where);
            if (!"item".equals(q.kind)) qm.put("kind", q.kind);
            putIf(qm, "note", q.note);
            reqs.add(qm);
        }
        m.put("requirements", reqs);
        m.put("completion", conditions(r.completion));
        List<Object> splits = new ArrayList<>();
        for (Split s : r.splits) {
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("name", s.name);
            if (s.targetTicks != null) sm.put("targetTicks", (long) s.targetTicks);
            if (!"guide".equals(s.targetSource)) sm.put("targetSource", s.targetSource);
            List<Object> steps = new ArrayList<>();
            for (Step st : s.steps) steps.add(step(st));
            sm.put("steps", steps);
            splits.add(sm);
        }
        m.put("splits", splits);
        return m;
    }

    /** One step as route JSON (for incident reports). */
    public static Map<String, Object> stepToMap(Step s) {
        return step(s);
    }

    private static Map<String, Object> step(Step s) {
        Step def = new Step();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stepId", s.stepId);
        putIf(m, "description", s.description);
        if (s.targetTicks != null) m.put("targetTicks", (long) s.targetTicks);
        if (!s.pre.isEmpty()) m.put("preconditions", conditions(s.pre));
        if (s.action != null) m.put("action", action(s.action));
        if (!s.verify.isEmpty()) m.put("verify", conditions(s.verify));
        if (!s.skipIf.isEmpty()) m.put("skipIf", conditions(s.skipIf));
        if (!s.dialogueOptions.isEmpty() || s.spaceSkip != def.spaceSkip || s.leaveDialogue || s.moveOn != null || s.useInDialogue != null) {
            Map<String, Object> d = new LinkedHashMap<>();
            if (!s.dialogueOptions.isEmpty()) d.put("options", new ArrayList<Object>(s.dialogueOptions));
            d.put("spaceSkip", s.spaceSkip);
            if (s.leaveDialogue) d.put("leave", true);
            if (s.moveOn != null) d.put("moveOn", s.moveOn);
            if (s.moveOnTitle != null) d.put("moveOnTitle", s.moveOnTitle);
            if (s.useInDialogue != null) d.put("useInDialogue", s.useInDialogue);
            m.put("dialogue", d);
        }
        if (s.waitForAnimation != def.waitForAnimation || s.waitForCutscene != def.waitForCutscene
                || s.settleTicks != def.settleTicks || s.delayTicks != def.delayTicks
                || s.asyncWalk || s.whileWalking) {
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("animation", s.waitForAnimation);
            w.put("cutscene", s.waitForCutscene);
            w.put("settleTicks", (long) s.settleTicks);
            if (s.delayTicks != def.delayTicks) w.put("delayTicks", (long) s.delayTicks);
            if (s.asyncWalk) w.put("asyncWalk", true);
            if (s.whileWalking) w.put("whileWalking", true);
            m.put("wait", w);
        }
        if (s.timeoutTicks != def.timeoutTicks) m.put("timeoutTicks", (long) s.timeoutTicks);
        if (s.retries != def.retries) m.put("retries", (long) s.retries);
        if (!s.recovery.isEmpty()) {
            List<Object> rec = new ArrayList<>();
            for (Action a : s.recovery) rec.add(action(a));
            m.put("recovery", rec);
        }
        if (s.needsReview) m.put("needsReview", true);
        putIf(m, "sourceText", s.sourceText);
        return m;
    }

    private static Map<String, Object> action(Action a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", a.type.name());
        m.putAll(a.params);
        return m;
    }

    private static List<Object> conditions(List<Condition> cs) {
        List<Object> out = new ArrayList<>();
        for (Condition c : cs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", c.type.name());
            m.putAll(c.params);
            out.add(m);
        }
        return out;
    }

    // --------------------------------------------------------------- helpers

    private static void putIf(Map<String, Object> m, String k, Object v) {
        if (v != null) m.put(k, v);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o, String what) {
        if (o == null) return new LinkedHashMap<>();
        if (!(o instanceof Map)) throw new JsonException(what + " must be an object");
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o, String what) {
        if (o == null) return new ArrayList<>();
        if (!(o instanceof List)) throw new JsonException(what + " must be an array");
        return (List<Object>) o;
    }

    private static String strOr(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }

    private static int intOr(Object o, int def) {
        if (o instanceof Number) return ((Number) o).intValue();
        if (o instanceof String) {
            try {
                return Integer.parseInt(((String) o).trim());
            } catch (NumberFormatException e) {
                throw new JsonException("expected a number, got \"" + o + "\"");
            }
        }
        if (o == null) return def;
        throw new JsonException("expected a number, got " + o);
    }

    private static double dbl(Object o) {
        if (o instanceof Number) return ((Number) o).doubleValue();
        return Double.parseDouble(String.valueOf(o));
    }

    private static boolean boolOr(Object o, boolean def) {
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof String) return Boolean.parseBoolean((String) o);
        return def;
    }
}
