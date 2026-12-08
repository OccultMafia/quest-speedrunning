package speedrun.core.guide;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import speedrun.core.model.Action;
import speedrun.core.model.ActionType;
import speedrun.core.model.Condition;
import speedrun.core.model.ConditionType;
import speedrun.core.model.Step;
import speedrun.core.model.Tile;
import speedrun.core.timing.Ticks;

/**
 * Turns one guide instruction into steps. Explicit directives ({@code [[npc name="Cook"
 * option=Talk-to tile=3208,3214,0]]}) win; otherwise common guide phrasing is recognised
 * ("Talk to the Cook", "Pick up the egg", "Use pot on flour bin", "Climb down the ladder").
 * Anything else becomes a MANUAL step flagged needsReview.
 */
public final class StepRecognizer {

    /** A step draft plus the time the guide gave for it (seconds from start, or -1). */
    public static final class Draft {
        public final Step step = new Step();
        public double targetSeconds = -1;
        public Integer targetTicks;
    }

    private static final Pattern DIRECTIVE = Pattern.compile("\\[\\[\\s*([a-zA-Z_-]+)([^\\]]*)]]");
    private static final Pattern KV = Pattern.compile("([a-zA-Z_][a-zA-Z_0-9]*)\\s*=\\s*(\"([^\"]*)\"|(\\S+))|(\\S+)");
    private static final Pattern COORD = Pattern.compile("\\(?\\s*(\\d{4})\\s*,\\s*(\\d{4})(?:\\s*,\\s*([0-3]))?\\s*\\)?");
    private static final Pattern TIME = Pattern.compile(
            "(?:[@~]|\\b(?:by|at|target|split)\\b:?)?\\s*[\\[(]?\\s*(\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\.\\d)?)\\s*[\\])]?");
    private static final Pattern TICKS = Pattern.compile("[\\[(]\\s*(\\d+)\\s*t(?:icks?)?\\s*[\\])]", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUOTED = Pattern.compile("[\"\u201c\u201d]([^\"\u201c\u201d]{1,80})[\"\u201c\u201d]");
    private static final Pattern OPTION_SINGLE = Pattern.compile(
            "(?i)\\b(?:select|choose|pick|option|answer|say|reply)\\s*:?\\s*['\u2018]([^'\u2019]{1,80})['\u2019](?=\\W|$)");
    private static final Pattern OPTION_KEYS = Pattern.compile(
            "(?i)\\b(?:press|options?|keys?|dialogue)\\s*:?\\s*((?:[1-5](?:\\s*[,\\-/]\\s*|\\s+|$))+)");
    private static final String STOP = "(?=\\s+(?:and|then|to|for|in|at|near|inside|outside|from|while|until|so|which|that|who|with|next|by|on|into|again|nearby|behind|under|using|as|before|after|once|if|north|south|east|west)\\b|[,.;:!(]|$)";

    private StepRecognizer() {
    }

    /** Recognises one instruction. Returns at least one draft. */
    public static List<Draft> recognize(String rawText) {
        List<Draft> out = new ArrayList<>();
        String text = rawText == null ? "" : rawText.replace('\u2019', '\'').replace('\u2018', '\'');

        // Explicit directives make the whole instruction one step.
        Matcher dm = DIRECTIVE.matcher(text);
        if (dm.find()) {
            Draft d = new Draft();
            dm.reset();
            while (dm.find()) applyDirective(d, dm.group(1), dm.group(2));
            String desc = Html.clean(DIRECTIVE.matcher(text).replaceAll(" "));
            if (d.step.action == null && !desc.isEmpty()) {
                // Only modifiers (verify, pre, step options...): recognise the text, then apply them
                // to the instruction's last step.
                List<Draft> drafts = recognize(desc);
                Draft last = drafts.get(drafts.size() - 1);
                merge(d, last);
                for (Draft x : drafts) x.step.sourceText = rawText;
                return drafts;
            }
            readTimes(desc, d);
            d.step.description = stripTimes(desc);
            if (d.step.description.isEmpty() && d.step.action != null) d.step.description = d.step.action.describe();
            d.step.sourceText = rawText;
            if (d.step.action == null && d.step.verify.isEmpty()) {
                d.step.action = new Action(ActionType.MANUAL);
                d.step.needsReview = true;
            }
            out.add(d);
            return out;
        }

        Draft whole = new Draft();
        readTimes(text, whole);
        String body = stripTimes(text);

        for (String clause : clauses(body)) {
            Draft d = new Draft();
            d.step.sourceText = rawText;
            d.step.description = clause;
            boolean matched = phrase(clause, d.step);
            List<String> opts = dialogueOptions(clause);
            if (!matched && !opts.isEmpty() && !out.isEmpty()) {
                // "... and select 'Yes'": attach the answers to the step before.
                out.get(out.size() - 1).step.dialogueOptions.addAll(opts);
                out.get(out.size() - 1).step.description += ", " + clause;
                continue;
            }
            d.step.dialogueOptions.addAll(opts);
            if (!matched) {
                if (!opts.isEmpty()) {
                    d.step.action = Action.of(ActionType.DIALOGUE);
                } else {
                    d.step.action = new Action(ActionType.MANUAL);
                    d.step.needsReview = true;
                }
            }
            out.add(d);
        }
        if (out.isEmpty()) {
            Draft d = new Draft();
            d.step.description = body;
            d.step.sourceText = rawText;
            d.step.action = new Action(ActionType.MANUAL);
            d.step.needsReview = true;
            out.add(d);
        }
        // The guide's time belongs to the last action of the instruction.
        Draft lastDraft = out.get(out.size() - 1);
        lastDraft.targetSeconds = whole.targetSeconds;
        lastDraft.targetTicks = whole.targetTicks;
        return out;
    }

    /** Copies directive modifiers onto a recognised step (directives win over recognised checks). */
    private static void merge(Draft from, Draft into) {
        Step f = from.step;
        Step t = into.step;
        Step def = new Step();
        if (!f.verify.isEmpty()) {
            t.verify.clear();
            t.verify.addAll(f.verify);
        }
        t.pre.addAll(f.pre);
        t.skipIf.addAll(f.skipIf);
        t.recovery.addAll(f.recovery);
        t.dialogueOptions.addAll(f.dialogueOptions);
        if (f.spaceSkip != def.spaceSkip) t.spaceSkip = f.spaceSkip;
        if (f.waitForAnimation != def.waitForAnimation) t.waitForAnimation = f.waitForAnimation;
        if (f.waitForCutscene != def.waitForCutscene) t.waitForCutscene = f.waitForCutscene;
        if (f.settleTicks != def.settleTicks) t.settleTicks = f.settleTicks;
        if (f.timeoutTicks != def.timeoutTicks) t.timeoutTicks = f.timeoutTicks;
        if (f.retries != def.retries) t.retries = f.retries;
        if (f.stepId != null) t.stepId = f.stepId;
        if (f.needsReview) t.needsReview = true;
        if (from.targetTicks != null) into.targetTicks = from.targetTicks;
        if (from.targetSeconds >= 0) into.targetSeconds = from.targetSeconds;
    }

    /** Parses "varp id=29 value=2" (a condition directive's body) into a condition, or null. */
    public static Condition condition(String body) {
        Draft d = new Draft();
        applyDirective(d, "verify", body);
        return d.step.verify.isEmpty() ? null : d.step.verify.get(0);
    }

    /** Splits "A, then B; C. D" into clauses, keeping quoted text intact. */
    static List<String> clauses(String s) {
        List<String> out = new ArrayList<>();
        String protectedText = protectQuotes(s);
        String[] parts = protectedText.split("(?i)\\s*(?:,?\\s*\\bthen\\b\\s*|;\\s*|\\.\\s+(?=[A-Z])|\\s+and\\s+(?=(?:talk|speak|pick|grab|take|use|climb|open|search|walk|run|go|head|equip|wield|wear|eat|drink|read|dig|enter|exit|kill|attack|withdraw|deposit|turn|activate|select|choose|wait|cross|board|bank)\\b))");
        for (String p : parts) {
            String c = Html.clean(unprotect(p)).replaceAll("[.!]+$", "");
            if (!c.isEmpty()) out.add(c);
        }
        return out;
    }

    private static String protectQuotes(String s) {
        Matcher m = Pattern.compile("([\"\u201c][^\"\u201d]*[\"\u201d])").matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(b, Matcher.quoteReplacement(m.group(1).replace(".", "\u0001").replace(",", "\u0002")
                    .replace(";", "\u0003").replace(" then ", "\u0004").replace(" and ", "\u0005")));
        }
        m.appendTail(b);
        return b.toString();
    }

    private static String unprotect(String s) {
        return s.replace("\u0001", ".").replace("\u0002", ",").replace("\u0003", ";").replace("\u0004", " then ")
                .replace("\u0005", " and ");
    }

    /** Recognises the clause's action into the step. Returns false when nothing matched. */
    static boolean phrase(String clause, Step step) {
        String c = clause.trim();
        Tile tile = coord(c);
        String noCoord = COORD.matcher(c).replaceAll(" ").trim();
        Matcher m;

        if ((m = rx("^(?:wait|idle)\\s+(?:for\\s+)?(\\d+)\\s*t(?:icks?)?\\b").matcher(noCoord)).find()) {
            step.action = Action.of(ActionType.WAIT_TICKS, "ticks", (long) Integer.parseInt(m.group(1)));
            return true;
        }
        if ((m = rx("^(?:talk|speak)\\s+(?:to|with)\\s+(.+?)" + STOP).matcher(noCoord)).find()) {
            step.action = target(ActionType.NPC, m.group(1), tile).with("option", "Talk-to");
            return true;
        }
        if ((m = rx("^(?:kill|attack|fight)\\s+(.+?)" + STOP).matcher(noCoord)).find()) {
            step.action = target(ActionType.NPC, m.group(1), tile).with("option", "Attack");
            step.timeoutTicks = 150;
            return true;
        }
        if (rx("^(?:pick up|grab|take|loot)\\b.*\\sfrom\\s+(?!next to|the (?:ground|floor|table)\\b)").matcher(noCoord).find()) {
            return false; // "take X from <object>" is an object option: needs a directive
        }
        if ((m = rx("^(?:pick up|grab|take|loot)\\s+(?:\\d+\\s*x?\\s+)?(.+?)" + STOP).matcher(noCoord)).find()) {
            step.action = target(ActionType.GROUND_ITEM, m.group(1), tile).with("option", "Take");
            step.verify.add(Condition.of(ConditionType.HAS_ITEM, "name", name(m.group(1))));
            return true;
        }
        if ((m = rx("^use\\s+(?:your\\s+|the\\s+|a\\s+|an\\s+)?((?:(?!\\s(?:in|to|at|from|and)\\s).)+?)\\s+(?:on|with)\\s+(.+?)" + STOP).matcher(noCoord)).find()) {
            String item = name(m.group(1));
            String target = name(m.group(2));
            Action a = Action.of(ActionType.ITEM_ON_OBJECT, "item", item, "target", target, "orNpc", true);
            if (tile != null) a.setTile(tile);
            step.action = a;
            return true;
        }
        if ((m = rx("^(?:climb|go|walk)\\s+(up|down)\\s+(?:the\\s+)?(ladder|stairs|staircase|steps|rope|trapdoor)").matcher(noCoord)).find()) {
            String obj = m.group(2).toLowerCase(Locale.ROOT);
            String nm = obj.equals("stairs") || obj.equals("steps") ? "Staircase" : capitalize(obj);
            Action a = Action.of(ActionType.OBJECT, "name", nm, "option", "Climb-" + m.group(1).toLowerCase(Locale.ROOT));
            if (tile != null) a.setTile(tile);
            step.action = a;
            return true;
        }
        if ((m = rx("^(open|close|enter|exit|search|investigate|cross|board|pull|push|squeeze through|pass)\\s+(?:through\\s+|over\\s+|into\\s+)?(.+?)" + STOP).matcher(noCoord)).find()) {
            String verb = m.group(1).toLowerCase(Locale.ROOT);
            String option = verb.equals("investigate") ? "Search" : capitalize(verb.replace(" ", "-"));
            step.action = target(ActionType.OBJECT, m.group(2), tile).with("option", option);
            return true;
        }
        if ((m = rx("^(?:equip|wield|wear)\\s+(.+?)" + STOP).matcher(noCoord)).find()) {
            String item = name(m.group(1));
            step.action = Action.of(ActionType.EQUIP, "item", item);
            step.verify.add(Condition.of(ConditionType.EQUIPPED, "name", item));
            return true;
        }
        if ((m = rx("^dig\\b").matcher(noCoord)).find()) {
            step.action = Action.of(ActionType.ITEM, "item", "Spade", "option", "Dig");
            if (tile != null) step.pre.add(atTile(tile, 0));
            return true;
        }
        if ((m = rx("^(eat|drink|read|bury|rub|fill|empty|break|open)\\s+(?:your\\s+)?(.+?)" + STOP).matcher(noCoord)).find()) {
            step.action = Action.of(ActionType.ITEM, "item", name(m.group(2)), "option", capitalize(m.group(1)));
            return true;
        }
        if ((m = rx("^(?:turn on|enable|toggle)\\s+run\\b").matcher(noCoord)).find()) {
            step.action = Action.of(ActionType.RUN, "on", true);
            return true;
        }
        if ((m = rx("^(?:activate|turn on|enable|pray)\\s+(.+?)\\s*(?:prayer)?" + STOP).matcher(noCoord)).find()) {
            step.action = Action.of(ActionType.PRAYER, "name", name(m.group(1)), "on", true);
            return true;
        }
        if (rx("^withdraw\\s+(?:the\\s+)?following\\b").matcher(noCoord).find()) return false; // a list: review
        if ((m = rx("^withdraw\\s+(?:(\\d+)\\s*x?\\s+)?(.+?)" + STOP).matcher(noCoord)).find()) {
            String item = name(m.group(2));
            step.action = Action.of(ActionType.BANK_WITHDRAW, "item", item,
                    "quantity", (long) (m.group(1) == null ? 1 : Integer.parseInt(m.group(1))));
            step.verify.add(Condition.of(ConditionType.HAS_ITEM, "name", item));
            return true;
        }
        if ((m = rx("^deposit\\s+(.+?)" + STOP).matcher(noCoord)).find()) {
            String item = m.group(1).matches("(?i)(everything|all|inventory)") ? "*" : name(m.group(1));
            step.action = Action.of(ActionType.BANK_DEPOSIT, "item", item);
            return true;
        }
        if (rx("^(?:open (?:the )?bank|bank)\\b").matcher(noCoord).find()) {
            step.action = Action.of(ActionType.BANK_OPEN);
            return true;
        }
        if (rx("^(?:continue|skip|spacebar|space)\\b.*dialogue|^(?:continue|skip) through").matcher(noCoord).find()) {
            step.action = Action.of(ActionType.DIALOGUE);
            return true;
        }
        if (tile != null && rx("^(?:walk|run|go|head|move|travel|step)\\b").matcher(noCoord).find()) {
            Action a = new Action(ActionType.WALK);
            a.setTile(tile);
            step.action = a;
            step.verify.add(atTile(tile, 2));
            return true;
        }
        if (tile != null && rx("^(?:click|stand on)\\b").matcher(noCoord).find()) {
            Action a = new Action(ActionType.CLICK_TILE);
            a.setTile(tile);
            step.action = a;
            step.verify.add(atTile(tile, 0));
            return true;
        }
        return false;
    }

    static List<String> dialogueOptions(String clause) {
        List<String> out = new ArrayList<>();
        Matcher q = QUOTED.matcher(clause);
        while (q.find()) out.add(q.group(1).trim());
        Matcher s = OPTION_SINGLE.matcher(clause);
        while (s.find()) {
            if (!out.contains(s.group(1).trim())) out.add(s.group(1).trim());
        }
        if (out.isEmpty()) {
            Matcher k = OPTION_KEYS.matcher(clause);
            if (k.find()) {
                for (String n : k.group(1).split("[^1-5]+")) {
                    if (!n.isEmpty()) out.add("#" + n);
                }
            }
        }
        return out;
    }

    // -------------------------------------------------------------- directives

    static void applyDirective(Draft d, String word, String args) {
        String w = word.toLowerCase(Locale.ROOT);
        List<String[]> kvs = new ArrayList<>();
        List<String> bare = new ArrayList<>();
        Matcher m = KV.matcher(args == null ? "" : args);
        while (m.find()) {
            if (m.group(1) != null) {
                kvs.add(new String[] {m.group(1), m.group(3) != null ? m.group(3) : m.group(4)});
            } else {
                bare.add(m.group(5));
            }
        }
        Step st = d.step;
        switch (w) {
            case "verify":
            case "pre":
            case "skip":
            case "skipif": {
                ConditionType ct = bare.isEmpty() ? null : ConditionType.parse(bare.get(0));
                if (ct == null) {
                    st.needsReview = true;
                    return;
                }
                Condition c = new Condition(ct);
                for (String[] kv : kvs) c.params.put(kv[0], value(kv[0], kv[1]));
                if (w.equals("verify")) st.verify.add(c);
                else if (w.equals("pre")) st.pre.add(c);
                else st.skipIf.add(c);
                return;
            }
            case "dialogue":
            case "options": {
                boolean addedAction = false;
                for (String[] kv : kvs) {
                    if (kv[0].equals("options")) {
                        for (String o : kv[1].split("\\|")) st.dialogueOptions.add(o.trim());
                    } else if (kv[0].equals("spaceskip")) {
                        st.spaceSkip = Boolean.parseBoolean(kv[1]);
                    } else if (kv[0].equals("index")) {
                        st.dialogueOptions.add("#" + kv[1]);
                    }
                }
                if (w.equals("dialogue") && st.action == null && !addedAction) st.action = Action.of(ActionType.DIALOGUE);
                return;
            }
            case "step": {
                for (String[] kv : kvs) {
                    switch (kv[0]) {
                        case "id": st.stepId = kv[1]; break;
                        case "timeout": st.timeoutTicks = Integer.parseInt(kv[1]); break;
                        case "retries": st.retries = Integer.parseInt(kv[1]); break;
                        case "settle": st.settleTicks = Integer.parseInt(kv[1]); break;
                        case "delay": st.delayTicks = Integer.parseInt(kv[1]); break;
                        case "async": st.asyncWalk = Boolean.parseBoolean(kv[1]); break;
                        case "walking": st.whileWalking = Boolean.parseBoolean(kv[1]); break;
                        case "animation": st.waitForAnimation = Boolean.parseBoolean(kv[1]); break;
                        case "cutscene": st.waitForCutscene = Boolean.parseBoolean(kv[1]); break;
                        case "leavedialogue": st.leaveDialogue = Boolean.parseBoolean(kv[1]); break;
                        case "moveon": st.moveOn = kv[1]; break;
                        case "moveontitle": st.moveOnTitle = kv[1]; break;
                        case "dialogueuse": st.useInDialogue = kv[1]; break;
                        case "ticks": d.targetTicks = Integer.parseInt(kv[1]); break;
                        case "time": d.targetSeconds = Ticks.parseClock(kv[1]); break;
                        default: break;
                    }
                }
                return;
            }
            case "recover":
            case "recovery": {
                ActionType rt = bare.isEmpty() ? null : ActionType.parse(bare.get(0));
                if (rt == null) {
                    st.needsReview = true;
                    return;
                }
                Action a = new Action(rt);
                for (String[] kv : kvs) a.params.put(kv[0], value(kv[0], kv[1]));
                st.recovery.add(a);
                return;
            }
            default: {
                ActionType at = ActionType.parse(w);
                if (at == null) {
                    st.needsReview = true;
                    return;
                }
                Action a = new Action(at);
                for (String[] kv : kvs) a.params.put(kv[0], value(kv[0], kv[1]));
                st.action = a;
            }
        }
    }

    private static Object value(String key, String v) {
        if (key.equals("tile")) {
            Tile t = Tile.parse(v);
            if (t != null) {
                List<Object> l = new ArrayList<>();
                l.add((long) t.x);
                l.add((long) t.y);
                l.add((long) t.plane);
                return l;
            }
            return v;
        }
        if (key.equals("options")) {
            List<Object> l = new ArrayList<>();
            for (String o : v.split("\\|")) l.add(o.trim());
            return l;
        }
        if (v.matches("-?\\d+")) return Long.parseLong(v);
        if (v.equals("true") || v.equals("false")) return Boolean.parseBoolean(v);
        return v;
    }

    // -------------------------------------------------------------- helpers

    static void readTimes(String text, Draft d) {
        Matcher t = TICKS.matcher(text);
        if (t.find()) d.targetTicks = Integer.parseInt(t.group(1));
        Matcher m = TIME.matcher(text);
        while (m.find()) {
            double s = Ticks.parseClock(m.group(1));
            if (s >= 0) d.targetSeconds = s; // the last time in the text wins
        }
    }

    static String stripTimes(String text) {
        String s = TICKS.matcher(text).replaceAll(" ");
        s = s.replaceAll("[\\[(]\\s*(?:[@~]|by|at|target|split)?:?\\s*\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\.\\d)?\\s*[\\])]", " ");
        s = s.replaceAll("(?i)(?:[@~]|\\b(?:by|at|target|split)\\b:?)\\s*\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\.\\d)?", " ");
        s = s.replaceAll("^\\s*\\d{1,2}:\\d{2}(?:\\.\\d)?\\s*[-:|]?\\s*", " ");
        s = s.replaceAll("\\s*[-|]\\s*\\d{1,2}:\\d{2}(?:\\.\\d)?\\s*$", " ");
        return Html.clean(s);
    }

    static Tile coord(String s) {
        Matcher m = COORD.matcher(s);
        if (!m.find()) return null;
        return new Tile(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                m.group(3) == null ? 0 : Integer.parseInt(m.group(3)));
    }

    private static Action target(ActionType type, String rawName, Tile tile) {
        Action a = Action.of(type, "name", name(rawName));
        if (tile != null) a.setTile(tile);
        return a;
    }

    private static Condition atTile(Tile t, int radius) {
        Condition c = new Condition(ConditionType.AT_TILE);
        c.setTile(t);
        c.params.put("radius", (long) radius);
        return c;
    }

    /** "the Cook's" -> "Cook", "a bucket of milk" -> "Bucket of milk". */
    static String name(String raw) {
        String s = raw.trim().replaceAll("[\"\u201c\u201d]", "");
        s = s.replaceAll("(?i)^(?:the|a|an|your|some|\\d+x?)\\s+", "");
        s = s.replaceAll("(?i)\\s+(?:npc|object)$", "");
        s = s.replaceAll("'s$", "");
        s = s.replaceAll("[.,;:!]+$", "").trim();
        return capitalize(s);
    }

    static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static Pattern rx(String p) {
        return Pattern.compile(p, Pattern.CASE_INSENSITIVE);
    }
}
