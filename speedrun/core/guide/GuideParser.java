package speedrun.core.guide;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import speedrun.core.model.ItemRequirement;
import speedrun.core.model.Route;
import speedrun.core.model.Split;
import speedrun.core.model.Step;
import speedrun.core.quest.QuestInfo;
import speedrun.core.quest.QuestRegistry;
import speedrun.core.timing.Ticks;

/**
 * Compiles a step-by-step guide page into a {@link Route}.
 *
 * <p>Page model: the first h1 (or the &lt;title&gt;) names the quest. Each later heading opens a
 * section: requirement headings ("Items required", "Inventory", "Setup", "Teleports") list
 * {@link ItemRequirement}s; skipped headings ("Overview", "Notes", "Rewards") are ignored; every
 * other heading is a split. A split's steps are its list items (or its paragraphs / table rows
 * when it has no list). Times like "(0:25)", "@ 1:10" or "[42t]" set Diamond targets.
 */
public final class GuideParser {
    public static final String COMPILER = "GuideParser 1.0";

    /** Parser output: the route plus what the parser noticed. */
    public static final class Result {
        public Route route;
        public final List<String> messages = new ArrayList<>();
    }

    private static final Pattern REQ_HEADING = Pattern.compile(
            "(?i)\\b(requirements?|items?( required| needed)?|inventory|gear|equipment|setup|loadout|teleports?|prerequisites?|start(ing)? (state|kit))\\b");
    private static final Pattern SKIP_HEADING = Pattern.compile(
            "(?i)^(overview|introduction|intro|notes?|tips|rewards?|credits|contents|table of contents|faq|comments|changelog|see also|references|about|video)\\b");
    private static final Pattern SETUP_HEADING = Pattern.compile(
            "(?i)\\b(pre-?quest|pre-?run|set-?up|preparation|before (?:the|you) (?:start|begin))\\b");
    private static final Pattern TIER_HEADER = Pattern.compile("(?i)bronze\\s*\\|\\s*silver\\s*\\|\\s*gold\\s*\\|\\s*platinum\\s*\\|\\s*diamond");
    private static final Pattern COMPLETION = Pattern.compile("\\[\\[\\s*completion\\s+([^\\]]*)]]", Pattern.CASE_INSENSITIVE);
    private static final Pattern ITEM_QTY_PREFIX = Pattern.compile("^x?(\\d[\\d,]*)\\s*[x\u00d7]?\\s+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ITEM_QTY_SUFFIX = Pattern.compile("^(.+?)(?:\\s*[x\u00d7]\\s*(\\d+)|\\s+\\((\\d+)\\))$", Pattern.CASE_INSENSITIVE);

    private GuideParser() {
    }

    /**
     * @param html      the guide page
     * @param sourceUrl where it came from (stored in the route), or null
     * @param questHint the quest name when the page title doesn't say, or null
     */
    public static Result parse(String html, String sourceUrl, String questHint) {
        Result res = new Result();
        Html.Document doc = Html.parse(html);
        Route r = new Route();
        res.route = r;

        String title = null;
        for (Html.Block b : doc.blocks) {
            if (b.headingLevel() == 1) {
                title = b.text;
                break;
            }
        }
        if (title == null) title = doc.title;
        QuestInfo q = QuestRegistry.find(questHint != null ? questHint : title);
        if (q == null && doc.title != null) q = QuestRegistry.find(doc.title);
        if (q != null) {
            r.questName = q.name;
            r.difficulty = q.difficulty;
            r.length = q.length;
            r.diamondCutoffSeconds = q.diamondSeconds;
            r.diamondCutoffTicks = q.diamondTicks;
        } else {
            r.questName = questHint != null ? questHint : title;
            res.messages.add("quest \"" + r.questName + "\" is not in the registry: set its Diamond cutoff by hand");
        }
        if (sourceUrl != null) r.source.put("url", sourceUrl);
        if (title != null) r.source.put("title", title);
        r.source.put("compiler", COMPILER);

        // OSRS Wiki speedrun guides: "Details" (setup), "Walkthrough" (+ h3 sub-sections), then
        // "Optimizations" / "Rewards" (trophy tier times).
        boolean wiki = false;
        for (Html.Block b : doc.blocks) {
            if (b.headingLevel() == 2 && b.text.trim().equalsIgnoreCase("Walkthrough")) wiki = true;
        }
        String phase = "pre";
        String detailsRow = "";
        boolean tierHeader = false;

        // Walk the sections.
        String mode = wiki ? "skip" : "split"; // before any heading: an implicit split (wiki: banners, skipped)
        Split cur = null;
        List<Html.Block> pending = new ArrayList<>();
        List<Split> splits = new ArrayList<>();
        List<List<Html.Block>> splitBlocks = new ArrayList<>();
        for (Html.Block raw : doc.blocks) {
            Html.Block b = raw;
            int lvl = b.headingLevel();
            if (lvl == 1) continue;
            if (lvl == 0 && b.text.contains("[[")) {
                // Route-level directives: [[completion varp id=29 value=2]].
                Matcher cm = COMPLETION.matcher(b.text);
                boolean any = false;
                while (cm.find()) {
                    speedrun.core.model.Condition c = StepRecognizer.condition(cm.group(1));
                    if (c != null) r.completion.add(c);
                    else res.messages.add("bad completion directive: " + cm.group(0));
                    any = true;
                }
                if (any) {
                    String rest = Html.clean(cm.replaceAll(" "));
                    if (rest.isEmpty()) continue;
                    b = new Html.Block(b.tag, rest, b.attrs, b.depth);
                }
            }
            if (lvl > 0) {
                if (cur != null) {
                    splits.add(cur);
                    splitBlocks.add(pending);
                }
                cur = null;
                pending = new ArrayList<>();
                String h = b.text;
                if (wiki) {
                    if (lvl == 2) {
                        if (h.trim().equalsIgnoreCase("Walkthrough")) {
                            phase = "walk";
                            mode = "split";
                            cur = new Split("Walkthrough");
                        } else if (phase.equals("walk")) {
                            phase = "post";
                            mode = "skip";
                        } else {
                            mode = h.trim().equalsIgnoreCase("Details") ? "details" : "skip";
                        }
                    } else if (phase.equals("walk")) {
                        mode = "split";
                        cur = new Split(splitName(h));
                    }
                    continue;
                }
                if (SKIP_HEADING.matcher(h).find()) {
                    mode = "skip";
                } else if (REQ_HEADING.matcher(h).find() && !h.toLowerCase(Locale.ROOT).matches(".*\\b(split|step|part)\\b.*")) {
                    mode = "req";
                } else {
                    mode = "split";
                    cur = new Split(splitName(h));
                    StepRecognizer.Draft t = new StepRecognizer.Draft();
                    StepRecognizer.readTimes(h, t);
                    if (t.targetTicks != null) cur.targetTicks = t.targetTicks;
                    else if (t.targetSeconds >= 0) cur.targetTicks = Ticks.fromSeconds(t.targetSeconds);
                }
                continue;
            }
            if (b.tag.equals("tr")) {
                // Trophy tiers: "Bronze | Silver | Gold | Platinum | Diamond" then "Time | 3:15 | ...".
                if (TIER_HEADER.matcher(b.text).find()) {
                    tierHeader = true;
                    continue;
                }
                if (tierHeader && b.text.matches("(?i)^time\\s*\\|.*")) {
                    tierHeader = false;
                    readTierTimes(b.text, r, res);
                    continue;
                }
                tierHeader = false;
            }
            if (mode.equals("details")) {
                // Only the "Items required" row's list: items the speedrun world hands out at setup.
                if (b.tag.equals("tr")) {
                    detailsRow = b.text.split("\\|")[0].trim().toLowerCase(Locale.ROOT);
                } else if (b.tag.equals("li") && detailsRow.startsWith("items required")) {
                    ItemRequirement ir = requirement(b.text);
                    if (ir != null) {
                        ir.where = "owned";
                        ir.note = ir.note == null ? "provided at setup" : ir.note;
                        r.requirements.add(ir);
                    }
                }
                continue;
            }
            if (mode.equals("skip")) continue;
            if (mode.equals("req")) {
                if (b.tag.equals("li") || b.tag.equals("tr")) {
                    ItemRequirement ir = requirement(b.text);
                    if (ir != null) r.requirements.add(ir);
                }
                continue;
            }
            if (cur == null) cur = new Split("Start");
            pending.add(b);
        }
        if (cur != null) {
            splits.add(cur);
            splitBlocks.add(pending);
        }

        // A wiki walkthrough with no sub-sections is one long list: give each bullet its own split,
        // so the splits list has something to track.
        if (wiki) {
            // Set-up sections (and the Walkthrough's own bullets above its sub-sections) happen
            // before the clock: they become setup notes, not timed splits.
            for (int si = splits.size() - 1; si >= 0; si--) {
                boolean leadIn = si == 0 && splits.size() > 1 && splits.get(0).name.equals("Walkthrough");
                if (leadIn || SETUP_HEADING.matcher(splits.get(si).name).find()) {
                    List<String> notes = new ArrayList<>();
                    for (Html.Block b : splitBlocks.get(si)) {
                        if (b.tag.equals("li")) notes.add("Setup: " + b.text.replaceAll("\\[\\[[^\\]]*]]", "").trim());
                    }
                    r.notes.addAll(0, notes);
                    if (!notes.isEmpty()) {
                        res.messages.add("\"" + splits.get(si).name + "\" (" + notes.size() + " bullets) is pre-run setup: kept as notes");
                    }
                    splits.remove(si);
                    splitBlocks.remove(si);
                }
            }
            List<Integer> withSteps = new ArrayList<>();
            for (int si = 0; si < splits.size(); si++) {
                for (Html.Block b : splitBlocks.get(si)) {
                    if (b.tag.equals("li")) {
                        withSteps.add(si);
                        break;
                    }
                }
            }
            if (withSteps.size() == 1) {
                List<Html.Block> items = new ArrayList<>();
                for (Html.Block b : splitBlocks.get(withSteps.get(0))) if (b.tag.equals("li")) items.add(b);
                if (items.size() >= 3) {
                    splits.clear();
                    splitBlocks.clear();
                    for (Html.Block b : items) {
                        splits.add(new Split(shortName(b.text)));
                        List<Html.Block> one = new ArrayList<>();
                        one.add(b);
                        splitBlocks.add(one);
                    }
                    res.messages.add("one walkthrough list: each of its " + items.size() + " bullets is a split");
                }
            }
        }

        // Steps per split.
        for (int si = 0; si < splits.size(); si++) {
            Split s = splits.get(si);
            List<Html.Block> blocks = splitBlocks.get(si);
            boolean hasList = false;
            for (Html.Block b : blocks) if (b.tag.equals("li")) hasList = true;
            boolean hasRows = false;
            for (Html.Block b : blocks) if (b.tag.equals("tr")) hasRows = true;
            int n = 0;
            for (Html.Block b : blocks) {
                boolean use = hasList ? b.tag.equals("li") : hasRows ? b.tag.equals("tr") : true;
                if (!use) continue;
                if (b.tag.equals("tr") && looksLikeHeaderRow(b.text)) continue;
                String text = b.text;
                if (b.tag.equals("tr")) text = rowText(text);
                if (text.matches("(?is)^(note|tip|hint|optional|warning)s?\\s*[:\\-].*")) {
                    r.notes.add(text); // advice, not an action
                    continue;
                }
                for (StepRecognizer.Draft d : StepRecognizer.recognize(text)) {
                    n++;
                    Step st = d.step;
                    if (st.stepId == null) {
                        st.stepId = String.format(Locale.ROOT, "s%02d-%02d", r.splits.size() + 1, n);
                    }
                    if (d.targetTicks != null) st.targetTicks = d.targetTicks;
                    else if (d.targetSeconds >= 0) st.targetTicks = Ticks.fromSeconds(d.targetSeconds);
                    if (st.targetTicks != null && r.diamondCutoffTicks > 0 && st.targetTicks > 2 * r.diamondCutoffTicks) {
                        res.messages.add("ignored time in " + st.stepId + " (far past the cutoff): " + text);
                        st.targetTicks = null;
                    }
                    s.steps.add(st);
                }
            }
            if (s.targetTicks == null) {
                for (Step st : s.steps) {
                    if (st.targetTicks != null) s.targetTicks = st.targetTicks; // last step target
                }
            }
            if (s.steps.isEmpty()) {
                res.messages.add("split \"" + s.name + "\" has no steps: dropped");
                continue;
            }
            r.splits.add(s);
        }
        estimateTargets(r, res);

        int review = 0;
        for (Step st : r.allSteps()) if (st.needsReview) review++;
        if (review > 0) {
            r.notes.add(review + " step(s) were not recognised and compiled as MANUAL: review them");
            res.messages.add(review + " of " + r.stepCount() + " steps need review");
        }
        res.messages.add("compiled " + r.splits.size() + " splits, " + r.stepCount() + " steps, "
                + r.requirements.size() + " requirements");
        return res;
    }

    /** Splits without a guide time get one spread over the steps between known targets. */
    static void estimateTargets(Route r, Result res) {
        int total = r.stepCount();
        if (total == 0) return;
        int end = r.diamondCutoffTicks > 0 ? r.diamondCutoffTicks : 0;
        boolean estimated = false;
        int stepsBefore = 0;
        int prevTarget = 0;
        int prevSteps = 0;
        for (int k = 0; k < r.splits.size(); k++) {
            Split s = r.splits.get(k);
            stepsBefore += s.steps.size();
            if (s.targetTicks != null) {
                prevTarget = s.targetTicks;
                prevSteps = stepsBefore;
                continue;
            }
            // Find the next known target (or the cutoff).
            int nextTarget = end;
            int nextSteps = total;
            int acc = stepsBefore;
            for (int j = k + 1; j < r.splits.size(); j++) {
                acc += r.splits.get(j).steps.size();
                if (r.splits.get(j).targetTicks != null) {
                    nextTarget = r.splits.get(j).targetTicks;
                    nextSteps = acc;
                    break;
                }
            }
            if (nextTarget <= 0) continue;
            double frac = (stepsBefore - prevSteps) / (double) Math.max(1, nextSteps - prevSteps);
            s.targetTicks = (int) Math.round(prevTarget + (nextTarget - prevTarget) * frac);
            s.targetSource = "estimated";
            estimated = true;
        }
        if (estimated) res.messages.add("some split targets were estimated from the Diamond cutoff");
    }

    /** Bronze..Platinum reference times (seconds); checks the page's Diamond against the registry. */
    static void readTierTimes(String row, Route r, Result res) {
        String[] cells = row.split("\\s*\\|\\s*");
        String[] tiers = {"bronze", "silver", "gold", "platinum", "diamond"};
        for (int k = 0; k < tiers.length && k + 1 < cells.length; k++) {
            double s = Ticks.parseClock(cells[k + 1]);
            if (s < 0) continue;
            if (tiers[k].equals("diamond")) {
                if (r.diamondCutoffSeconds > 0 && (int) s != r.diamondCutoffSeconds) {
                    res.messages.add("the page's Diamond time " + cells[k + 1] + " differs from the registry's "
                            + Ticks.clockOfSeconds(r.diamondCutoffSeconds));
                }
            } else {
                r.referenceSeconds.put(tiers[k], (int) s);
            }
        }
    }

    /** "Talk to the Cook in Lumbridge Castle's kitchen." -> "Talk to the Cook in..." (about 26 chars). */
    static String shortName(String text) {
        String s = Html.clean(text.replaceAll("\\[\\[[^\\]]*]]", " "));
        s = s.split("(?<=[a-z])[.;:]\\s|,\\s")[0];
        if (s.length() <= 28) return s.replaceAll("[.!]+$", "");
        int cut = s.lastIndexOf(' ', 26);
        return s.substring(0, cut > 10 ? cut : 26) + "...";
    }

    static String splitName(String heading) {
        String s = StepRecognizer.stripTimes(heading);
        s = s.replaceAll("(?i)^(?:split|part|section|step)\\s*\\d+\\s*[:.\\-]?\\s*", "");
        s = s.replaceAll("^\\d+\\s*[.):\\-]\\s*", "");
        s = Html.clean(s.replaceAll("[\\-:|]+$", ""));
        return s.isEmpty() ? Html.clean(heading) : s;
    }

    static ItemRequirement requirement(String raw) {
        String text = Html.clean(raw.replaceAll("\\s*\\|\\s*", " "));
        if (text.isEmpty()) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        String where = "inventory";
        if (lower.contains("(bank)") || lower.contains("in bank") || lower.contains("optional")) where = "owned";
        if (lower.matches(".*\\b(equipped|worn|wielded|wear|wield)\\b.*")) where = "equipped";
        String kind = lower.matches(".*\\b(teleport|tele|tablet|tab|ring of|amulet of glory|necklace of|games necklace)\\b.*") ? "teleport" : "item";
        String note = null;
        Matcher paren = Pattern.compile("\\(([^)]*[a-zA-Z][^)]*)\\)").matcher(text);
        if (paren.find()) {
            note = paren.group(1).trim();
            if (note.matches("(?i)bank|in bank|equipped|worn|wielded|optional")) note = null;
            text = Html.clean(paren.replaceAll(" "));
        }
        text = text.replaceAll("(?i)\\b(equipped|worn|wielded|in bank)\\b", " ").replaceAll("\\s*[-:]\\s*$", "");
        text = Html.clean(text.split("\\s+[-\u2013]\\s+")[0]);
        int qty = 1;
        Matcher pm = ITEM_QTY_PREFIX.matcher(text);
        Matcher sm = ITEM_QTY_SUFFIX.matcher(text);
        if (pm.matches()) {
            qty = Integer.parseInt(pm.group(1).replace(",", ""));
            text = pm.group(2);
        } else if (sm.matches()) {
            qty = Integer.parseInt(sm.group(2) != null ? sm.group(2) : sm.group(3));
            text = sm.group(1);
        }
        if (text.trim().isEmpty()) return null;
        ItemRequirement ir = new ItemRequirement(StepRecognizer.capitalize(text.trim()), qty, where);
        ir.kind = kind;
        ir.note = note;
        return ir;
    }

    private static boolean looksLikeHeaderRow(String text) {
        return text.matches("(?i)^(#|step|no\\.?)\\s*\\|.*") || text.matches("(?i)^(action|instruction)s?\\s*\\|.*");
    }

    /** "3 | Talk to the Cook | 0:25" -> "Talk to the Cook (0:25)". */
    private static String rowText(String row) {
        String[] cells = row.split("\\s*\\|\\s*");
        StringBuilder text = new StringBuilder();
        StringBuilder times = new StringBuilder();
        for (String c : cells) {
            if (c.matches("\\d{1,3}\\.?")) continue; // step number column
            if (c.matches("\\d{1,2}:\\d{2}(:\\d{2})?(\\.\\d)?")) {
                times.append(" (").append(c).append(')');
            } else if (!c.isEmpty()) {
                if (text.length() > 0) text.append(". ");
                text.append(c);
            }
        }
        return (text.toString() + times).trim();
    }
}
