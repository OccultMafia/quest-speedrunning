package speedrun.core.test;

import static speedrun.core.test.TestRunner.anyContains;
import static speedrun.core.test.TestRunner.contains;
import static speedrun.core.test.TestRunner.eq;
import static speedrun.core.test.TestRunner.ok;
import static speedrun.core.test.TestRunner.throwsAny;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import speedrun.core.engine.ActionPort;
import speedrun.core.engine.Conditions;
import speedrun.core.engine.Engine;
import speedrun.core.engine.EngineState;
import speedrun.core.engine.IncidentWatch;
import speedrun.core.guide.GuideParser;
import speedrun.core.guide.Html;
import speedrun.core.guide.StepRecognizer;
import speedrun.core.json.Json;
import speedrun.core.model.Action;
import speedrun.core.model.ActionType;
import speedrun.core.model.Condition;
import speedrun.core.model.ConditionType;
import speedrun.core.model.ItemRequirement;
import speedrun.core.model.Route;
import speedrun.core.model.Split;
import speedrun.core.model.Step;
import speedrun.core.model.Tile;
import speedrun.core.quest.QuestInfo;
import speedrun.core.quest.QuestRegistry;
import speedrun.core.route.RouteCodec;
import speedrun.core.route.RouteValidator;
import speedrun.core.timing.PaceTracker;
import speedrun.core.timing.RunRecords;
import speedrun.core.timing.Ticks;

/** Every unit test of the core. {@link #run()} returns the report. */
public final class SelfTests {
    private SelfTests() {
    }

    public static TestRunner.Report run() {
        TestRunner t = new TestRunner();
        registry(t);
        ticks(t);
        json(t);
        codec(t);
        validator(t);
        html(t);
        recognizer(t);
        parser(t);
        pace(t);
        records(t);
        engine(t);
        incidents(t);
        launch(t);
        timeouts(t);
        predictive(t);
        return t.report();
    }

    // ================================================================ registry

    static void registry(TestRunner t) {
        t.group("registry");
        t.test("seeds the 15 quests with exact Diamond cutoffs", () -> {
            Object[][] want = {
                {"X Marks the Spot", "Novice", "Very Short", 100, 167},
                {"Cook's Assistant", "Novice", "Very Short", 105, 175},
                {"Vampyre Slayer", "Intermediate", "Very Short", 170, 283},
                {"Ernest the Chicken", "Novice", "Very Short", 225, 375},
                {"Black Knights' Fortress", "Intermediate", "Very Short", 300, 500},
                {"Demon Slayer", "Novice", "Short", 450, 750},
                {"Prince Ali Rescue", "Novice", "Short", 570, 950},
                {"Below Ice Mountain", "Novice", "Short", 660, 1100},
                {"Temple of the Eye", "Intermediate", "Short", 810, 1350},
                {"Dragon Slayer I", "Experienced", "Medium", 960, 1600},
                {"A Taste of Hope", "Experienced", "Medium", 1260, 2100},
                {"Beneath Cursed Sands", "Master", "Medium", 1320, 2200},
                {"A Kingdom Divided", "Experienced", "Long", 2700, 4500},
                {"Sins of the Father", "Master", "Long", 2700, 4500},
                {"Dragon Slayer II", "Grandmaster", "Very Long", 3600, 6000},
            };
            List<QuestInfo> all = QuestRegistry.all();
            eq(want.length, all.size(), "quest count");
            for (int k = 0; k < want.length; k++) {
                QuestInfo q = all.get(k);
                eq(want[k][0], q.name, "name " + k);
                eq(want[k][1], q.difficulty, q.name + " difficulty");
                eq(want[k][2], q.length, q.name + " length");
                eq(want[k][3], q.diamondSeconds, q.name + " seconds");
                eq(want[k][4], q.diamondTicks, q.name + " ticks");
                eq(Ticks.fromSeconds(q.diamondSeconds), q.diamondTicks, q.name + " ticks = round(s / 0.6)");
            }
        });
        t.test("finds quests by loose names", () -> {
            eq("Cook's Assistant", QuestRegistry.find("cooks assistant").name, "cooks");
            eq("Cook's Assistant", QuestRegistry.find("Cook's Assistant - Diamond Speedrun Guide").name, "title");
            eq("Dragon Slayer I", QuestRegistry.find("Dragon Slayer 1").name, "DS1 numeral");
            eq("Dragon Slayer II", QuestRegistry.find("Dragon Slayer II guide").name, "DS2 not DS1");
            eq("Black Knights' Fortress", QuestRegistry.find("black knights fortress").name, "apostrophe");
            ok(QuestRegistry.find("Monkey Madness") == null, "unknown quest is null");
        });
        t.test("slug and route resource", () -> {
            eq("cooks-assistant", QuestRegistry.find("Cook's Assistant").slug(), "slug");
            eq("routes/x-marks-the-spot.json", QuestRegistry.find("X Marks the Spot").routeResource(), "resource");
            contains(QuestRegistry.find("Cook's Assistant").label(), "1:45", "label shows Diamond");
            contains(QuestRegistry.find("Vampyre Slayer").label(), "2:50", "label uses exact seconds (283t = 169.8s)");
            eq("2:50", Ticks.clockOfSeconds(170), "clockOfSeconds");
        });
    }

    // =================================================================== ticks

    static void ticks(TestRunner t) {
        t.group("ticks");
        t.test("seconds to ticks rounds to nearest", () -> {
            eq(167, Ticks.fromSeconds(100), "100s");
            eq(175, Ticks.fromSeconds(105), "105s");
            eq(283, Ticks.fromSeconds(170), "170s");
            eq(6000, Ticks.fromSeconds(3600), "1h");
            eq(105.0, Ticks.toSeconds(175), "175t");
        });
        t.test("clock parsing and formatting", () -> {
            eq(105.0, Ticks.parseClock("1:45"), "m:ss");
            eq(100.0, Ticks.parseClock("0:01:40"), "h:mm:ss");
            eq(83.4, Ticks.parseClock("1:23.4"), "tenths");
            eq(-1.0, Ticks.parseClock("soon"), "not a time");
            eq("1:45", Ticks.clock(175), "175t");
            eq("1:00:00", Ticks.clock(6000), "an hour");
            eq("0:07.2", Ticks.clockTenths(12), "12t tenths");
        });
        t.test("delta strings", () -> {
            eq("+12t (+7.2s)", Ticks.delta(12), "behind");
            eq("-3t (-1.8s)", Ticks.delta(-3), "ahead");
            eq("\u00b10t", Ticks.delta(0), "even");
            eq("-5t", Ticks.deltaShort(-5), "short");
        });
    }

    // ==================================================================== json

    static void json(TestRunner t) {
        t.group("json");
        t.test("round trip keeps types and order", () -> {
            String src = "{\"b\":1,\"a\":[true,null,2.5,\"x\\\"y\\n\"],\"c\":{\"d\":-3}}";
            Object v = Json.parse(src);
            eq(src, Json.writeCompact(v), "compact round trip");
            Map<String, Object> m = Json.parseObject(src);
            eq(1L, m.get("b"), "integral is Long");
            eq(Arrays.asList("b", "a", "c"), new java.util.ArrayList<>(m.keySet()), "key order");
            eq(v, Json.parse(Json.write(v)), "pretty round trip");
        });
        t.test("errors say where", () -> {
            try {
                Json.parse("{\n\"a\": tru }");
                throw new TestRunner.Failure("no error");
            } catch (speedrun.core.json.JsonException e) {
                contains(e.getMessage(), "line 2", "line number");
            }
            throwsAny(() -> Json.parse("[1,2"), "unterminated array");
            throwsAny(() -> Json.parse("{} x"), "trailing");
        });
        t.test("unicode escapes", () -> eq("\u00e9", Json.parse("\"\\u00e9\""), "\\u escape"));
        t.test("utf-8 decoding", () -> {
            byte[] b = {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'C', 'o', 'o', 'k', (byte) 0xe2, (byte) 0x80, (byte) 0x99,
                (byte) 0xc3, (byte) 0xa9, (byte) 0xf0, (byte) 0x9f, (byte) 0x92, (byte) 0x8e, (byte) 0xe2};
            eq("Cook\u2019\u00e9\ud83d\udc8e\ufffd", Json.utf8(b), "BOM, 2/3/4-byte, truncated tail");
        });
    }

    // =================================================================== codec

    static Route sampleRoute() {
        Route r = new Route();
        r.questName = "Cook's Assistant";
        r.difficulty = "Novice";
        r.length = "Very Short";
        r.diamondCutoffSeconds = 105;
        r.diamondCutoffTicks = 175;
        r.referenceSeconds.put("platinum", 120);
        r.referenceSeconds.put("gold", 150);
        ItemRequirement pot = new ItemRequirement("Pot", 1, "inventory");
        r.requirements.add(pot);
        r.completion.add(Condition.of(ConditionType.VARP, "id", 29L, "value", 2L));
        Split a = new Split("Egg");
        a.targetTicks = 50;
        Step s1 = new Step();
        s1.stepId = "s01-01";
        s1.description = "Pick up the egg";
        s1.action = Action.of(ActionType.GROUND_ITEM, "name", "Egg", "option", "Take");
        s1.action.setTile(new Tile(3177, 3296, 0));
        s1.verify.add(Condition.of(ConditionType.HAS_ITEM, "name", "Egg"));
        a.steps.add(s1);
        Split b = new Split("Cook");
        b.targetTicks = 160;
        Step s2 = new Step();
        s2.stepId = "s02-01";
        s2.action = Action.of(ActionType.NPC, "name", "Cook", "option", "Talk-to");
        s2.dialogueOptions.add("What's wrong?");
        s2.dialogueOptions.add("#1");
        s2.recovery.add(Action.of(ActionType.WALK, "tile", Arrays.asList(3208L, 3214L, 0L)));
        s2.timeoutTicks = 30;
        b.steps.add(s2);
        r.splits.add(a);
        r.splits.add(b);
        return r;
    }

    static void codec(TestRunner t) {
        t.group("codec");
        t.test("write -> read -> write is stable", () -> {
            String first = RouteCodec.write(sampleRoute());
            Route back = RouteCodec.read(first);
            eq(first, RouteCodec.write(back), "stable JSON");
            eq("Cook's Assistant", back.questName, "quest");
            eq(2, back.splits.size(), "splits");
            Step s2 = back.splits.get(1).steps.get(0);
            eq(ActionType.NPC, s2.action.type, "action type");
            eq(Arrays.asList("What's wrong?", "#1"), s2.dialogueOptions, "dialogue");
            eq(30, s2.timeoutTicks, "timeout");
            eq(new Tile(3177, 3296, 0), back.splits.get(0).steps.get(0).action.tile(), "tile");
            eq(120, back.referenceSeconds.get("platinum"), "reference time");
        });
        t.test("targetSeconds is accepted in place of targetTicks", () -> {
            Route r = RouteCodec.read("{\"questName\":\"X\",\"splits\":[{\"name\":\"A\",\"targetSeconds\":30,"
                    + "\"steps\":[{\"stepId\":\"a\",\"action\":{\"type\":\"wait_ticks\",\"ticks\":2}}]}]}");
            eq(50, r.splits.get(0).targetTicks, "30s = 50t");
            eq(ActionType.WAIT_TICKS, r.splits.get(0).steps.get(0).action.type, "lenient type case");
        });
        t.test("rejects unknown types and newer schemas", () -> {
            throwsAny(() -> RouteCodec.read("{\"splits\":[{\"steps\":[{\"action\":{\"type\":\"TELEPORT_HOME\"}}]}]}"), "action type");
            throwsAny(() -> RouteCodec.read("{\"schemaVersion\":99}"), "schema version");
            throwsAny(() -> RouteCodec.read("{\"schema\":\"something-else\"}"), "schema name");
            throwsAny(() -> RouteCodec.read("{\"splits\":{}}"), "splits must be an array");
        });
    }

    // =============================================================== validator

    static void validator(TestRunner t) {
        t.group("validator");
        t.test("sample route is valid", () -> {
            RouteValidator.Result v = RouteValidator.validate(sampleRoute());
            ok(v.ok(), "errors: " + v.errors);
        });
        t.test("catches cutoff mismatch, duplicates, missing params, bad ops, order", () -> {
            Route r = sampleRoute();
            r.diamondCutoffTicks = 170;
            r.splits.get(1).steps.get(0).stepId = "s01-01";
            r.splits.get(0).steps.get(0).action.params.remove("name");
            r.splits.get(0).steps.get(0).verify.get(0).params.put("op", "=~");
            r.splits.get(1).targetTicks = 10;
            RouteValidator.Result v = RouteValidator.validate(r);
            anyContains(v.errors, "differs from registry", "registry cutoff");
            anyContains(v.errors, "round(", "tick rounding");
            anyContains(v.errors, "duplicate stepId", "duplicate");
            anyContains(v.errors, "needs name or id", "required param");
            anyContains(v.errors, "bad op", "op");
            anyContains(v.errors, "before the previous split", "order");
        });
        t.test("WAIT_UNTIL needs verify; MANUAL is a warning", () -> {
            Route r = sampleRoute();
            Step w = new Step();
            w.stepId = "w";
            w.action = new Action(ActionType.WAIT_UNTIL);
            Step m = new Step();
            m.stepId = "m";
            m.action = new Action(ActionType.MANUAL);
            r.splits.get(1).steps.add(w);
            r.splits.get(1).steps.add(m);
            RouteValidator.Result v = RouteValidator.validate(r);
            anyContains(v.errors, "WAIT_UNTIL with no verify", "wait until");
            anyContains(v.warnings, "need review", "manual warning");
        });
    }

    // ==================================================================== html

    static void html(TestRunner t) {
        t.group("html");
        t.test("blocks, entities, scripts, nested lists, tables", () -> {
            Html.Document d = Html.parse("<html><head><title>T &amp; G</title><script>var x='<li>no</li>';</script></head>"
                    + "<body><h1>Cook&#39;s&nbsp;Assistant</h1><p>Intro <b>bold</b></p><ol><li>One<ul><li>Sub</li></ul></li>"
                    + "<li data-route=\"[[wait_ticks ticks=2]]\">Two</li></ol><table><tr><th>#</th><th>Step</th></tr>"
                    + "<tr><td>1</td><td>Row step</td></tr></table><!-- <li>hidden</li> --></body></html>");
            eq("T & G", d.title, "title");
            eq("h1: Cook's Assistant", d.blocks.get(0).toString(), "heading with entities");
            eq("p: Intro bold", d.blocks.get(1).toString(), "inline tags kept");
            eq("li: One", d.blocks.get(2).toString(), "outer li");
            eq(2, d.blocks.get(3).depth, "nested depth");
            eq("li: Two [[wait_ticks ticks=2]]", d.blocks.get(4).toString(), "data-route appended");
            eq("tr: 1 | Row step", d.blocks.get(6).toString(), "table row cells");
            for (Html.Block b : d.blocks) ok(!b.text.contains("no") || b.text.contains("Row"), "script removed: " + b);
            for (Html.Block b : d.blocks) ok(!b.text.contains("hidden"), "comment removed");
        });
    }

    // ============================================================== recognizer

    static Step first(String text) {
        return StepRecognizer.recognize(text).get(0).step;
    }

    static void recognizer(TestRunner t) {
        t.group("recognizer");
        t.test("talk to with dialogue options and a tile", () -> {
            Step s = first("Talk to the Cook (3208, 3214, 0) and select \"What's wrong?\" then \"I'm always happy to help a cook in distress.\"");
            eq(ActionType.NPC, s.action.type, "type");
            eq("Cook", s.action.str("name"), "name");
            eq("Talk-to", s.action.str("option"), "option");
            eq(new Tile(3208, 3214, 0), s.action.tile(), "tile");
            eq(Arrays.asList("What's wrong?", "I'm always happy to help a cook in distress."), s.dialogueOptions, "options");
        });
        t.test("pick up, use on, climb, open, equip, wait, dig", () -> {
            Step p = first("Pick up the egg");
            eq(ActionType.GROUND_ITEM, p.action.type, "pickup");
            eq("Egg", p.action.str("name"), "pickup name");
            eq(ConditionType.HAS_ITEM, p.verify.get(0).type, "pickup verify");
            Step u = first("Use the pot on the flour bin");
            eq(ActionType.ITEM_ON_OBJECT, u.action.type, "use on");
            eq("Pot", u.action.str("item"), "use item");
            eq("Flour bin", u.action.str("target"), "use target");
            Step c = first("Climb down the ladder");
            eq("Ladder", c.action.str("name"), "ladder");
            eq("Climb-down", c.action.str("option"), "climb-down");
            Step st = first("Climb up the stairs");
            eq("Staircase", st.action.str("name"), "stairs -> Staircase");
            Step o = first("Open the large door");
            eq("Large door", o.action.str("name"), "door");
            eq("Open", o.action.str("option"), "open");
            Step e = first("Wield the bronze sword");
            eq(ActionType.EQUIP, e.action.type, "equip");
            eq(ConditionType.EQUIPPED, e.verify.get(0).type, "equip verify");
            eq(3L, (long) first("Wait 3 ticks").action.integer("ticks", 0), "wait ticks");
            Step d = first("Dig at (3230, 3209)");
            eq("Dig", d.action.str("option"), "dig");
            eq(ConditionType.AT_TILE, d.pre.get(0).type, "dig needs the tile");
        });
        t.test("walk needs coordinates; unknown text is MANUAL", () -> {
            Step w = first("Run to the bank (3208, 3220, 2)");
            eq(ActionType.WALK, w.action.type, "walk");
            eq(ConditionType.AT_TILE, w.verify.get(0).type, "walk verify");
            Step m = first("Head towards Draynor");
            eq(ActionType.MANUAL, m.action.type, "no coords -> manual");
            ok(m.needsReview, "needs review");
        });
        t.test("one instruction with several actions becomes several steps", () -> {
            List<StepRecognizer.Draft> ds = StepRecognizer.recognize("Pick up the bucket, then climb up the ladder and talk to Veos (0:42)");
            eq(3, ds.size(), "three steps");
            eq(ActionType.GROUND_ITEM, ds.get(0).step.action.type, "first");
            eq(ActionType.OBJECT, ds.get(1).step.action.type, "second");
            eq(ActionType.NPC, ds.get(2).step.action.type, "third");
            eq(42.0, ds.get(2).targetSeconds, "time goes to the last step");
            eq(-1.0, ds.get(0).targetSeconds, "not to the first");
        });
        t.test("numbered dialogue keys", () -> {
            Step s = first("Talk to Veos, press 1, 3, 2");
            eq(Arrays.asList("#1", "#3", "#2"), s.dialogueOptions, "keys");
        });
        t.test("explicit directives win", () -> {
            Step s = first("Grab the key [[ground_item name=\"Key\" option=Take tile=3100,3200,1]] "
                    + "[[verify has_item name=Key]] [[step id=key timeout=20 retries=1]] [[recover walk tile=3100,3201,1]]");
            eq(ActionType.GROUND_ITEM, s.action.type, "type");
            eq(new Tile(3100, 3200, 1), s.action.tile(), "tile");
            eq("key", s.stepId, "id");
            eq(20, s.timeoutTicks, "timeout");
            eq(1, s.retries, "retries");
            eq(ConditionType.HAS_ITEM, s.verify.get(0).type, "verify");
            eq(ActionType.WALK, s.recovery.get(0).type, "recovery");
            eq("Grab the key", s.description, "directives removed from description");
        });
        t.test("modifier-only directives keep the recognised action", () -> {
            List<StepRecognizer.Draft> ds = StepRecognizer.recognize(
                    "Climb up the ladder, then talk to the Cook [[verify varp id=29 op=>= value=1]] [[step timeout=40]]");
            eq(2, ds.size(), "two steps");
            Step talk = ds.get(1).step;
            eq(ActionType.NPC, talk.action.type, "recognised action kept");
            eq(ConditionType.VARP, talk.verify.get(0).type, "verify merged into the last step");
            eq(">=", talk.verify.get(0).op(), "op");
            eq(40, talk.timeoutTicks, "step option merged");
            ok(ds.get(0).step.verify.isEmpty(), "first step untouched");
        });
    }

    // ================================================================== parser

    public static final String SAMPLE_GUIDE = "<!doctype html><html><head><title>Cook's Assistant Diamond Guide</title></head><body>"
            + "<h1>Cook&rsquo;s Assistant &ndash; Diamond Trophy Speedrun</h1>"
            + "<h2>Overview</h2><p>Talk to nobody in this section.</p>"
            + "<h2>Items required</h2><ul><li>Pot</li><li>Bucket</li><li>2x Coins (bank)</li><li>Amulet of glory (equipped)</li></ul>"
            + "<h2>Split 1: Egg (0:25)</h2><ol>"
            + "<li>Run to the chicken coop (3177, 3296, 0)</li>"
            + "<li>Pick up the egg <b>@ 0:20</b></li></ol>"
            + "<h2>Split 2: Milk</h2><ol>"
            + "<li>Use the bucket on the dairy cow (3254, 3272)</li>"
            + "<li>Hop the fence like a pro</li></ol>"
            + "<h3>Flour</h3><table><tr><th>#</th><th>Action</th><th>Time</th></tr>"
            + "<tr><td>1</td><td>Climb up the ladder</td><td>1:05</td></tr>"
            + "<tr><td>2</td><td>Use the pot on the flour bin</td><td>1:20</td></tr></table>"
            + "<h2>Finish [160t]</h2><ol><li>Talk to the Cook (3208, 3214, 0) and select \"What's wrong?\"</li>"
            + "<li data-route='[[wait_until]] [[verify varp id=29 value=2]]'>Wait for the quest to complete</li></ol>"
            + "<h2>Rewards</h2><ul><li>300 Cooking XP</li></ul>"
            + "</body></html>";

    static void parser(TestRunner t) {
        t.group("parser");
        t.test("compiles the sample guide", () -> {
            GuideParser.Result res = GuideParser.parse(SAMPLE_GUIDE, "https://example.test/cooks", null);
            Route r = res.route;
            eq("Cook's Assistant", r.questName, "quest matched");
            eq(105, r.diamondCutoffSeconds, "cutoff s");
            eq(175, r.diamondCutoffTicks, "cutoff t");
            eq("https://example.test/cooks", r.source.get("url"), "source url");
            eq(4, r.requirements.size(), "requirements");
            eq("Coins", r.requirements.get(2).name, "qty prefix stripped");
            eq(2, r.requirements.get(2).quantity, "quantity");
            eq("owned", r.requirements.get(2).where, "bank -> owned");
            eq("equipped", r.requirements.get(3).where, "equipped");
            eq("teleport", r.requirements.get(3).kind, "glory is a teleport");
            eq(4, r.splits.size(), "splits (overview and rewards skipped)");
            eq(Arrays.asList("Egg", "Milk", "Flour", "Finish"),
                    Arrays.asList(r.splits.get(0).name, r.splits.get(1).name, r.splits.get(2).name, r.splits.get(3).name), "split names");
            eq(42, r.splits.get(0).targetTicks, "0:25 heading = 42t");
            eq(33, r.splits.get(0).steps.get(1).targetTicks, "@ 0:20 = 33t");
            eq(133, r.splits.get(2).targetTicks, "table row time 1:20 = 133t");
            eq(160, r.splits.get(3).targetTicks, "[160t]");
            eq("estimated", r.splits.get(1).targetSource, "milk estimated");
            ok(r.splits.get(1).targetTicks > 42 && r.splits.get(1).targetTicks < 133, "estimate between neighbours");
            Step hop = r.splits.get(1).steps.get(1);
            eq(ActionType.MANUAL, hop.action.type, "unrecognised step");
            ok(hop.needsReview, "flagged");
            Step cook = r.splits.get(3).steps.get(0);
            eq(Arrays.asList("What's wrong?"), cook.dialogueOptions, "cook dialogue");
            Step wait = r.splits.get(3).steps.get(1);
            eq(ActionType.WAIT_UNTIL, wait.action.type, "directive step");
            eq(ConditionType.VARP, wait.verify.get(0).type, "directive verify");
            eq("s04-02", wait.stepId, "generated id");
            RouteValidator.Result v = RouteValidator.validate(r);
            ok(v.ok(), "compiled route validates: " + v.errors);
            anyContains(v.warnings, "need review", "review warning");
            anyContains(res.messages, "need review", "parser message");
        });
        t.test("OSRS Wiki speedrun guide layout", () -> {
            String chat = "<span class=\"chat-options\">(<i title=\"Chat options\"><span><img alt=\"Chat\"/></span></i> "
                    + "<span class=\"chat-options-underline\" title=\"What&#39;s Wrong?\">1</span>&#8226;"
                    + "<span class=\"chat-options-underline\" title=\"Can I help?\">1</span>)</span>"
                    + "<span class=\"hidden js-tooltip-click\" style=\"display:none\"><b>&#8230;</b></span>"
                    + "<div class=\"hidden js-tooltip-wrapper\" data-x=\"1\"><div class=\"js-tooltip-text\"><table><tbody>"
                    + "<tr><td><b>1</b></td><td>What's Wrong?</td></tr></tbody></table></div></div>";
            String edit = "<span class=\"mw-editsection\"><span class=\"mw-editsection-bracket\">[</span><a href=\"#\">"
                    + "<span>edit</span></a><span class=\"mw-editsection-bracket\">]</span></span>";
            String page = "<h1>Cook's Assistant/Speedrun guide</h1><div class=\"mw-parser-output\">"
                    + "<table class=\"messagebox\"><tr><td>This guide is for Quest Speedrunning worlds.</td></tr></table>"
                    + "<div class=\"mw-heading mw-heading2\"><h2 id=\"Details\">Details</h2>" + edit + "</div>"
                    + "<table class=\"questdetails\"><tbody><tr><th>Start point</th><td>Speak to the Cook.</td></tr>"
                    + "<tr><th>Requirements</th><td><p>These skills are given:</p><ul><li>10 Agility</li></ul></td></tr>"
                    + "<tr><th>Items required</th><td><p>These items are provided:</p><ul><li>100 Coins</li>"
                    + "<li>Energy potion(4)</li><li>50,000 coins</li></ul></td></tr></tbody></table>"
                    + "<div class=\"mw-heading mw-heading2\"><h2 id=\"Walkthrough\">Walkthrough</h2>" + edit + "</div>"
                    + "<div class=\"lighttable checklist\"><ul>"
                    + "<li>Talk to the <a href=\"#\">Cook</a> in Lumbridge Castle's kitchen. " + chat + "</li>"
                    + "<li>Pick up a <a>pot</a> from next to the Cook.</li>"
                    + "<li>Grab the <a>Egg</a> that spawns in front of his house.</li>"
                    + "<li>Climb down and take the flour from the flour bin with an empty pot.</li></ul></div>"
                    + "<p><b>Speedrun complete!</b></p>"
                    + "<div class=\"mw-heading mw-heading2\"><h2 id=\"Optimizations\">Optimizations</h2></div>"
                    + "<ul><li>Talk to nobody here.</li></ul>"
                    + "<div class=\"mw-heading mw-heading2\"><h2 id=\"Rewards\">Rewards</h2></div>"
                    + "<table><tr><th>Bronze</th><th>Silver</th><th>Gold</th><th>Platinum</th><th>Diamond</th></tr>"
                    + "<tr><th>Time</th><td>3:30</td><td>2:45</td><td>2:15</td><td>2:00</td><td>1:45</td></tr></table></div>";
            GuideParser.Result res = GuideParser.parse(page, null, null);
            Route r = res.route;
            eq("Cook's Assistant", r.questName, "quest from the wiki title");
            eq(3, r.requirements.size(), "only the Items required list");
            eq(100, r.requirements.get(0).quantity, "100 Coins");
            eq("Energy potion(4)", r.requirements.get(1).name, "dose suffix is not a quantity");
            eq(1, r.requirements.get(1).quantity, "one potion");
            eq(50000, r.requirements.get(2).quantity, "50,000 coins");
            eq("owned", r.requirements.get(0).where, "setup items may be banked");
            eq(4, r.splits.size(), "one split per bullet (banner and Optimizations skipped)");
            Step talk = r.splits.get(0).steps.get(0);
            eq(ActionType.NPC, talk.action.type, "talk");
            eq("Cook", talk.action.str("name"), "npc name");
            eq(Arrays.asList("What's Wrong?", "Can I help?"), talk.dialogueOptions, "chat options from titles");
            ok(!talk.description.contains("1"), "no '(1•1)' left in the text: " + talk.description);
            eq(ActionType.GROUND_ITEM, r.splits.get(1).steps.get(0).action.type, "pick up from next to = ground item");
            eq("Egg", r.splits.get(2).steps.get(0).action.str("name"), "name stops at 'that'");
            for (Step s : r.splits.get(3).steps) {
                eq(ActionType.MANUAL, s.action.type, "bare climb / take-from-object left for review: " + s.description);
            }
            eq(210, r.referenceSeconds.get("bronze"), "bronze");
            eq(120, r.referenceSeconds.get("platinum"), "platinum");
            ok(!r.referenceSeconds.containsKey("diamond"), "diamond comes from the registry");
        });
        t.test("wiki pre-quest set-up becomes notes; the one timed list is split per bullet", () -> {
            String page = "<h1>Demon Slayer/Speedrun guide</h1><h2 id=\"Walkthrough\">Walkthrough</h2>"
                    + "<h3>Pre-Quest Recommended Set-up</h3><ul><li>Buy a bucket.</li><li>Bank your items.</li></ul>"
                    + "<h3>Speedrun</h3><ul><li>Talk to Aris.</li><li>Pick up the bones.</li><li>Wait 2 ticks.</li>"
                    + "<li>Note: If you are not finished by 17:50:00, restart.</li></ul>"
                    + "<h2>Rewards</h2>";
            GuideParser.Result res = GuideParser.parse(page, null, null);
            Route r = res.route;
            eq(3, r.splits.size(), "three timed splits");
            eq("Talk to Aris", r.splits.get(0).name, "named from the bullet");
            eq(Arrays.asList("Setup: Buy a bucket.", "Setup: Bank your items."), r.notes.subList(0, 2), "setup notes");
            anyContains(r.notes, "Note: If you are not finished", "a Note bullet is a note, not a step");
            ok(RouteValidator.validate(r).ok(), "valid");
        });
        t.test("compiled route survives JSON", () -> {
            Route r = GuideParser.parse(SAMPLE_GUIDE, null, null).route;
            String j = RouteCodec.write(r);
            eq(j, RouteCodec.write(RouteCodec.read(j)), "stable");
        });
        t.test("quest hint and unknown quests", () -> {
            Route r = GuideParser.parse("<h2>Go</h2><ol><li>Wait 2 ticks</li></ol>", null, "Demon Slayer").route;
            eq("Demon Slayer", r.questName, "hint");
            eq(750, r.diamondCutoffTicks, "hint cutoff");
            eq("Go", r.splits.get(0).name, "heading split");
            eq("Start", GuideParser.parse("<ol><li>Wait 2 ticks</li></ol>", null, "Demon Slayer").route.splits.get(0).name, "implicit split");
            Route c = GuideParser.parse("<h1>Cook's Assistant</h1><p>[[completion varp id=29 value=2]]</p>"
                    + "<h2>A</h2><ol><li>Wait 1 tick</li></ol>", null, null).route;
            eq(1, c.completion.size(), "completion directive");
            eq(29, c.completion.get(0).integer("id", 0), "completion varp");
            eq(1, c.stepCount(), "directive paragraph is not a step");
            GuideParser.Result u = GuideParser.parse("<h1>Monkey Madness</h1><h2>A</h2><ol><li>Wait 1 tick</li></ol>", null, null);
            anyContains(u.messages, "not in the registry", "unknown quest message");
        });
    }

    // ==================================================================== pace

    static Route paceRoute() {
        Route r = new Route();
        r.questName = "Cook's Assistant";
        r.diamondCutoffSeconds = 105;
        r.diamondCutoffTicks = 175;
        int[] targets = {50, 100, 160};
        for (int k = 0; k < 3; k++) {
            Split s = new Split("S" + (k + 1));
            s.targetTicks = targets[k];
            Step st = new Step();
            st.stepId = "s" + k;
            st.action = Action.of(ActionType.WAIT_TICKS, "ticks", 1L);
            s.steps.add(st);
            r.splits.add(s);
        }
        return r;
    }

    static void pace(TestRunner t) {
        t.group("pace");
        t.test("split deltas vs Diamond targets", () -> {
            PaceTracker p = new PaceTracker(paceRoute());
            p.start(1000, 0);
            eq(0, p.elapsed(1000), "elapsed at start");
            eq(45, p.completeSplit(0, 1045), "segment 1");
            eq(-5, p.deltaVsTarget(0), "5t ahead");
            eq(-1, p.completeSplit(2, 1100), "out of order refused");
            eq(10, p.activeSplitElapsed(1055), "active split timer");
            eq(-5, p.liveDelta(1055), "live delta keeps last split's");
            eq(PaceTracker.Pace.AHEAD, p.pace(1055, null), "ahead");
            eq(5, p.liveDelta(1105), "overrunning split 2 target (100) by 5");
            eq(PaceTracker.Pace.BEHIND, p.pace(1105, null), "behind");
            eq(1105 - 1000 + 60, p.projectedFinish(1105), "projection: elapsed + remaining target segments");
        });
        t.test("missed, lost and finished", () -> {
            PaceTracker p = new PaceTracker(paceRoute());
            p.start(0, 0);
            p.completeSplit(0, 50);
            eq(PaceTracker.Pace.MISSED, p.pace(176, null), "past cutoff");
            RunRecords rec = new RunRecords(Arrays.asList("S1", "S2", "S3"));
            rec.recordSegment(1, 50);
            rec.recordSegment(2, 60);
            eq(PaceTracker.Pace.LOST, p.pace(120, rec), "120 + 60 best remaining > 175 (split 2 overran)");
            p.completeSplit(1, 100);
            p.completeSplit(2, 158);
            p.finish(158, 0);
            eq(158, p.elapsed(500), "clock stops at finish");
            eq(PaceTracker.Pace.FINISHED_DIAMOND, p.pace(500, rec), "diamond");
        });
        t.test("PB deltas", () -> {
            RunRecords rec = new RunRecords(Arrays.asList("S1", "S2", "S3"));
            rec.finish(new int[] {48, 99, 150}, 150, 175);
            PaceTracker p = new PaceTracker(paceRoute());
            p.start(0, 0);
            p.completeSplit(0, 46);
            eq(-2, p.deltaVsPb(0, rec), "2t ahead of PB");
            eq(-2, p.liveDeltaPb(60, rec), "live vs PB");
            eq(11, p.liveDeltaPb(110, rec), "overran PB split 2 (99)");
        });
        t.test("missing split targets are spread evenly", () -> {
            Route r = paceRoute();
            r.splits.get(0).targetTicks = null;
            r.splits.get(1).targetTicks = null;
            PaceTracker p = new PaceTracker(r);
            eq(53, p.target(0), "160 / 3");
            eq(106, p.target(1), "next third");
        });
        t.test("estimated targets are not a floor for lost", () -> {
            Route r = paceRoute();
            for (Split s : r.splits) s.targetSource = "estimated";
            PaceTracker p = new PaceTracker(r);
            p.start(0, 0);
            p.completeSplit(0, 60);
            eq(PaceTracker.Pace.BEHIND, p.pace(120, null), "behind estimates, not lost");
            RunRecords rec = new RunRecords(Arrays.asList("S1", "S2", "S3"));
            rec.recordSegment(1, 50);
            rec.recordSegment(2, 70);
            eq(PaceTracker.Pace.LOST, p.pace(120, rec), "real best segments still prove it lost");
        });
    }

    // ================================================================= records

    static void records(TestRunner t) {
        t.group("records");
        t.test("PB, Sum of Best, diamonds", () -> {
            RunRecords r = new RunRecords(Arrays.asList("A", "B"));
            r.startAttempt();
            ok(r.recordSegment(0, 60), "first segment is best");
            ok(r.recordSegment(1, 100), "first segment is best");
            ok(r.finish(new int[] {60, 160}, 160, 175), "first finish is PB");
            r.startAttempt();
            ok(r.recordSegment(0, 55), "better segment");
            ok(!r.recordSegment(1, 110), "worse segment");
            ok(!r.finish(new int[] {55, 165}, 165, 175), "slower finish is no PB");
            eq(160, r.pbTicks, "PB");
            eq(155, r.sumOfBest(), "SoB = 55 + 100");
            eq(2, r.attempts, "attempts");
            eq(2, r.diamonds, "diamonds");
            r.finish(new int[] {80, 200}, 200, 175);
            eq(2, r.diamonds, "200t is no diamond");
            eq(3, r.completions, "completions");
        });
        t.test("persist and align", () -> {
            RunRecords r = new RunRecords(Arrays.asList("A", "B"));
            r.recordSegment(0, 40);
            r.finish(new int[] {40, 90}, 90, 175);
            RunRecords back = RunRecords.fromMap(Json.parseObject(Json.write(r.toMap())));
            eq(90, back.pbTicks, "pb");
            eq(40, back.bestSegment(0), "best segment");
            ok(back.sumOfBest() == null, "SoB unknown while a segment is missing");
            back.alignTo(Arrays.asList("A", "B", "C"));
            ok(back.bestSegment(0) == null, "split data dropped when splits change");
            eq(90, back.pbTicks, "PB total kept");
        });
    }

    // ================================================================== engine

    static Route engineRoute() {
        Route r = new Route();
        r.questName = "Cook's Assistant";
        r.diamondCutoffSeconds = 105;
        r.diamondCutoffTicks = 175;
        r.requirements.add(new ItemRequirement("Pot", 1, "inventory"));
        Split a = new Split("Egg");
        a.targetTicks = 40;
        Step pick = new Step();
        pick.stepId = "egg";
        pick.action = Action.of(ActionType.GROUND_ITEM, "name", "Egg");
        pick.verify.add(Condition.of(ConditionType.HAS_ITEM, "name", "Egg"));
        pick.timeoutTicks = 5;
        pick.retries = 2;
        pick.recovery.add(Action.of(ActionType.WALK, "tile", Arrays.asList(3177L, 3296L, 0L)));
        a.steps.add(pick);
        Split b = new Split("Cook");
        b.targetTicks = 120;
        Step talk = new Step();
        talk.stepId = "cook";
        talk.action = Action.of(ActionType.NPC, "name", "Cook", "option", "Talk-to");
        talk.dialogueOptions.add("What's wrong?");
        talk.dialogueOptions.add("#2");
        b.steps.add(talk);
        Step wait = new Step();
        wait.stepId = "wait";
        wait.action = Action.of(ActionType.WAIT_TICKS, "ticks", 2L);
        b.steps.add(wait);
        r.splits.add(a);
        r.splits.add(b);
        return r;
    }

    /** An engine digging on the arrival tick without a move (digThenMove off). */
    static Engine engineDigAlone(Route r, FakeGame g, RunRecords rec) {
        Engine.Options o = new Engine.Options();
        o.digThenMove = false;
        Engine e = new Engine(r, rec, o);
        e.start(g);
        return e;
    }

    static Engine engine(Route r, FakeGame g, RunRecords rec) {
        Engine e = new Engine(r, rec, new Engine.Options());
        e.start(g);
        return e;
    }

    static void ticks(Engine e, FakeGame g, int n) {
        for (int k = 0; k < n; k++) {
            g.advance();
            e.tick(g, g);
        }
    }

    /** check() plus a successful write, as Main does when the bridge writes the incident. */
    static IncidentWatch.Incident report(IncidentWatch w, Engine e) {
        IncidentWatch.Incident inc = w.check(e);
        w.sent(inc);
        return inc;
    }

    static long count(List<String> calls, String prefix) {
        return calls.stream().filter(c -> c.startsWith(prefix)).count();
    }

    static void launch(TestRunner t) {
        t.group("launch");
        t.test("speedrun world: set up once through the panel, then run without banking", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.bank = new java.util.HashMap<>();
            g.bank.put("pot", 5);
            Engine e = engine(engineRoute(), g, new RunRecords());
            eq(EngineState.LAUNCH, e.rawState(), "LAUNCH first");
            ticks(e, g, 1);
            eq(1L, count(g.calls, "SPEEDRUN_SETUP"), "pressed Set Up Speedrun");
            ticks(e, g, 1);
            eq(1L, count(g.calls, "SPEEDRUN_SETUP"), "waits between clicks");
            g.give("Pot", 1); // the game hands out the items
            ticks(e, g, 1);
            ok(e.isRunning(), "clock started: " + e.rawState());
            eq(0L, count(g.calls, "BANK"), "no banking");
            ok(e.isLaunched(), "launched");
        });
        t.test("Reset: a run that already looks set up goes through the panel again", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1); // items carried, no timer: would start at once
            Engine e = new Engine(engineRoute(), new RunRecords(), new Engine.Options());
            e.start(g, true);
            ticks(e, g, 1);
            eq(1L, count(g.calls, "SPEEDRUN_SETUP"), "Set Up pressed again");
            ok(!e.isRunning(), "not started before the panel click lands");
        });
        t.test("a run already going is reset", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 154);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 1);
            eq(1L, count(g.calls, "SPEEDRUN_RESET"), "pressed Abandon / reset");
            eq(EngineState.LAUNCH, e.rawState(), "still launching while the timer runs");
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 0);
            ticks(e, g, 1);
            ok(e.isRunning(), "running after the reset");
        });
        t.test("already set up: no click", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 1);
            ok(e.isRunning(), "running");
            eq(0L, count(g.calls, "SPEEDRUN"), "no panel click");
            eq(1L, count(g.calls, "TAB"), "inventory tab readied");
        });
        t.test("a launch that never works fails, raises an incident, and Resume retries", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            String trigger = null;
            for (int i = 0; i < 120 && e.rawState() != EngineState.FAILED; i++) {
                ticks(e, g, 1);
                IncidentWatch.Incident inc = report(w, e);
                if (inc != null) trigger = inc.trigger;
            }
            eq(EngineState.FAILED, e.rawState(), "failed");
            ok(!e.isRunning(), "clock never started");
            IncidentWatch.Incident inc = report(w, e);
            if (inc != null) trigger = inc.trigger;
            eq("failed", trigger, "incident");
            contains(e.pausedReason(), "launch failed", "reason");
            e.resume();
            eq(EngineState.LAUNCH, e.rawState(), "Resume launches again");
            e.manualAdvance(g);
            ok(e.isRunning(), "Manual Advance starts anyway");
        });
        t.test("the clock's zero moves to the game's timer start", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1);
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).timeoutTicks = 500;
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 6);
            ok(e.pace().elapsed(e.now()) >= 4, "counting from step 1");
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 154);
            ticks(e, g, 1);
            ok(e.officialStart(), "seen");
            eq(0, e.pace().elapsed(e.now()), "zeroed");
            ticks(e, g, 3);
            eq(3, e.pace().elapsed(e.now()), "counts on");
        });
        t.test("DIALOGUE_TEXT holds only while the open dialogue shows that line", () -> {
            FakeGame g = new FakeGame();
            Condition c = Condition.of(ConditionType.DIALOGUE_TEXT, "text", "give 'em here");
            g.dialogue = true;
            g.dialogueText = "Have you got all the parts?";
            ok(!Conditions.holds(c, g), "an earlier line");
            g.dialogueText = "Give 'em here then.";
            ok(Conditions.holds(c, g), "the line");
            g.dialogue = false;
            ok(!Conditions.holds(c, g), "dialogue closed");
        });
        t.test("CHAT holds for a matching game message within its window", () -> {
            FakeGame g = new FakeGame();
            Condition c = Condition.of(ConditionType.CHAT, "text", "Float to the surface");
            ok(!Conditions.allHold(Arrays.asList(c), g), "no message yet");
            g.messages.put("... then die and float to the surface.", g.tick);
            ok(Conditions.allHold(Arrays.asList(c), g), "just arrived");
            g.tick += 10;
            ok(Conditions.allHold(Arrays.asList(c), g), "10 ticks on");
            g.tick += 1;
            ok(!Conditions.allHold(Arrays.asList(c), g), "too old");
            Condition wide = Condition.of(ConditionType.CHAT, "text", "surface", "within", 20L);
            ok(Conditions.allHold(Arrays.asList(wide), g), "own window");
        });
        t.test("AREA holds only inside its rectangle on its plane", () -> {
            FakeGame g = new FakeGame();
            Condition c = Condition.of(ConditionType.AREA, "x1", 3105L, "y1", 9758L, "x2", 3112L, "y2", 9767L);
            g.tile = new Tile(3108, 9758, 0);
            ok(Conditions.allHold(Arrays.asList(c), g), "door tile inside");
            g.tile = new Tile(3108, 9757, 0);
            ok(!Conditions.allHold(Arrays.asList(c), g), "start room outside");
            g.tile = new Tile(3104, 9760, 0);
            ok(!Conditions.allHold(Arrays.asList(c), g), "middle room outside");
            g.tile = new Tile(3108, 9760, 1);
            ok(!Conditions.allHold(Arrays.asList(c), g), "other plane");
        });
        t.test("a lever confirmed by its varbit doesn't hold the next click for its leftover animation", () -> {
            FakeGame g = new FakeGame();
            g.tile = new Tile(3118, 9752, 0);
            Route r = new Route();
            r.questName = "Ernest the Chicken";
            r.diamondCutoffTicks = 375;
            Split sp = new Split("Levers");
            Step b = new Step();
            b.stepId = "b";
            b.action = Action.of(ActionType.OBJECT, "name", "Lever B", "option", "Pull", "tile", Arrays.asList(3118L, 9752L, 0L));
            b.verify.add(Condition.of(ConditionType.VARBIT, "id", 1789L, "value", 1L));
            Step a = new Step();
            a.stepId = "a";
            a.action = Action.of(ActionType.OBJECT, "name", "Lever A", "option", "Pull", "tile", Arrays.asList(3108L, 9745L, 0L));
            a.verify.add(Condition.of(ConditionType.VARBIT, "id", 1788L, "value", 1L));
            sp.steps.add(b);
            sp.steps.add(a);
            r.splits.add(sp);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            contains(g.calls.toString(), "Lever B", "lever B pulled");
            g.animating = true;
            g.varbits.put(1789, 1);
            ticks(e, g, 1);
            contains(g.calls.toString(), "Lever A", "lever A clicked on the tick B's varbit flips, mid-animation");
        });
        t.test("a style switch waits through the hand-over chat with the combat tab opened ahead", () -> {
            FakeGame g = new FakeGame();
            g.give("Rubber tube", 1);
            g.dialogue = true;
            g.dialogueText = "Have you found anything yet?";
            Route r = new Route();
            r.questName = "Ernest the Chicken";
            r.diamondCutoffTicks = 375;
            Split sp = new Split("Finish");
            Step sw = new Step();
            sw.stepId = "switch";
            sw.action = Action.of(ActionType.STYLE, "name", "SWITCH");
            sw.pre.add(Condition.of(ConditionType.NOT_HAS_ITEM, "name", "Rubber tube"));
            sw.verify.add(Condition.of(ConditionType.VARP, "id", 32L, "value", 3L, "op", ">="));
            sw.leaveDialogue = true;
            sw.timeoutTicks = 30;
            sp.steps.add(sw);
            r.splits.add(sp);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 3);
            eq(1L, g.calls.stream().filter(c -> c.contains("TAB") && c.contains("COMBAT")).count(), "combat tab opened once");
            ok(count(g.calls, "CONTINUE") >= 1, "chat continued while the tube is held");
            eq(0L, count(g.calls, "STYLE"), "no switch before the hand-over");
            g.inventory.remove("rubber tube");
            g.dialogueText = "You give the rubber tube, a pressure gauge,";
            ticks(e, g, 1);
            eq(1L, count(g.calls, "STYLE"), "switch on the hand-over line");
        });
        t.test("a door click that leaves the player idle with no effect is clicked again after 4 idle ticks", () -> {
            FakeGame g = new FakeGame();
            g.tile = new Tile(3108, 9757, 0);
            Route r = new Route();
            r.questName = "Ernest the Chicken";
            r.diamondCutoffTicks = 375;
            Split sp = new Split("Doors");
            Step d = new Step();
            d.stepId = "door1";
            d.action = Action.of(ActionType.OBJECT, "id", 144L, "name", "Door", "option", "Open", "tile", Arrays.asList(3108L, 9758L, 0L));
            d.verify.add(Condition.of(ConditionType.AREA, "x1", 3105L, "y1", 9758L, "x2", 3112L, "y2", 9767L));
            d.timeoutTicks = 12;
            sp.steps.add(d);
            r.splits.add(sp);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            eq(1L, count(g.calls, "OBJECT"), "door clicked once");
            g.moving = true;
            ticks(e, g, 2);
            g.moving = false;
            ticks(e, g, 3);
            eq(1L, count(g.calls, "OBJECT"), "3 idle ticks: still waiting");
            ticks(e, g, 3);
            eq(2L, count(g.calls, "OBJECT"), "clicked again after 4 idle ticks, well before the 12t timeout");
            eq(0, e.attempt(), "a re-click, not a retry");
        });
        t.test("an action on another floor walks first: the last pick-up's slide doesn't hold it", () -> {
            Action talk = Action.of(ActionType.NPC, "name", "Professor Oddenstein", "option", "Talk-to",
                    "tile", Arrays.asList(3116L, 3364L, 2L));
            ok(talk.walksFirst(new Tile(3111, 3367, 0)), "two floors up");
            ok(!talk.walksFirst(new Tile(3115, 3364, 2)), "same floor, near");
        });
        t.test("an async walk lets walking-flagged equips and prayers go out mid-walk", () -> {
            FakeGame g = new FakeGame();
            Route r = new Route();
            r.questName = "Vampyre Slayer";
            r.diamondCutoffTicks = 283;
            Split sp = new Split("Manor");
            Step walk = new Step();
            walk.stepId = "walk";
            walk.action = Action.of(ActionType.WALK, "tile", Arrays.asList(3077L, 9771L, 0L));
            walk.asyncWalk = true;
            Step equip = new Step();
            equip.stepId = "equip";
            equip.action = Action.of(ActionType.EQUIP, "item", "Shortbow");
            equip.verify.add(Condition.of(ConditionType.EQUIPPED, "name", "Shortbow"));
            equip.whileWalking = true;
            Step pray = new Step();
            pray.stepId = "pray";
            pray.action = Action.of(ActionType.PRAYER, "name", "Hawk Eye", "on", true);
            pray.whileWalking = true;
            Step arrive = new Step();
            arrive.stepId = "arrive";
            arrive.action = Action.of(ActionType.WAIT_UNTIL);
            arrive.verify.add(Condition.of(ConditionType.AT_TILE, "tile", Arrays.asList(3077L, 9771L, 0L), "radius", 6L));
            arrive.timeoutTicks = 150;
            sp.steps.add(walk);
            sp.steps.add(equip);
            sp.steps.add(pray);
            sp.steps.add(arrive);
            r.splits.add(sp);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.walking = true;
            g.moving = true;
            for (int i = 0; i < 12 && !g.calls.toString().contains("Hawk Eye"); i++) {
                ticks(e, g, 1);
                if (g.calls.toString().contains("Shortbow")) g.worn.add("shortbow");
            }
            contains(g.calls.toString(), "Shortbow", "equip sent while walking");
            contains(g.calls.toString(), "Hawk Eye", "prayer sent while walking");
            ticks(e, g, 4);
            ok(g.walking, "still walking");
            eq("arrive", e.currentStep().stepId, "waiting for arrival");
        });
        t.test("splits done before the game's timer (pre-quest set-up) count 0 ticks", () -> {
            speedrun.core.model.Route r = new speedrun.core.model.Route();
            speedrun.core.model.Split a = new speedrun.core.model.Split();
            a.targetTicks = 5;
            speedrun.core.model.Split b = new speedrun.core.model.Split();
            b.targetTicks = 20;
            r.splits.add(a);
            r.splits.add(b);
            r.diamondCutoffTicks = 20;
            PaceTracker p = new PaceTracker(r);
            p.start(100, 0);
            p.completeSplit(0, 112);
            p.rebase(115, 7200);
            eq(0, p.actual(0), "set-up split is 0t");
            eq(0, p.elapsed(115), "zeroed at the timer");
            p.completeSplit(1, 125);
            eq(10, p.segment(1), "next split counts from the timer");
        });
        t.test("auto-reset on a speedrun world starts the next attempt with a reset", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1);
            Engine.Options o = new Engine.Options();
            o.autoReset = true;
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).timeoutTicks = 500;
            Engine e = new Engine(r, new RunRecords(), o);
            e.start(g);
            ticks(e, g, 3);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 154);
            boolean stopped = false;
            for (int i = 0; i < 300 && !stopped; i++) {
                ticks(e, g, 1);
                stopped = e.rawState() == EngineState.IDLE;
            }
            ok(stopped, "auto-reset stopped the attempt");
            contains(e.lastResult(), "auto-reset", "reason kept for the history");
            ticks(e, g, 1);
            eq(EngineState.LAUNCH, e.rawState(), "next attempt launching");
            ticks(e, g, 1);
            eq(1L, count(g.calls, "SPEEDRUN_RESET"), "reset through the panel");
        });
        t.test("after the final click LAUNCH waits for the try's timeout instead of clicking again", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.results.put("SPEEDRUN_SETUP", ActionPort.Result.DONE); // "Set Up Speedrun" clicked
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 20); // the set up never shows (e.g. an item the game doesn't give)
            eq(1L, count(g.calls, "SPEEDRUN_SETUP"), "one set up per try");
            ticks(e, g, 10);
            eq(2L, count(g.calls, "SPEEDRUN_SETUP"), "the retry clicks again");
        });
        t.test("an item that must be worn but is carried counts as given; SETUP equips it", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            Route r = engineRoute();
            r.requirements.clear();
            r.requirements.add(new ItemRequirement("Bronze med helm", 1, "equipped"));
            g.give("Bronze med helm", 1);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 1);
            eq(EngineState.SETUP, e.rawState(), "launch done");
            eq(0L, count(g.calls, "SPEEDRUN"), "no panel click");
            ok(g.calls.stream().anyMatch(c -> c.startsWith("EQUIP")), "SETUP equips: " + g.calls);
        });
        t.test("Step Once in a failed launch doesn't start the clock", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 154);
            g.results.put("SPEEDRUN_RESET", ActionPort.Result.NOT_FOUND);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 100);
            eq(EngineState.FAILED, e.rawState(), "failed");
            e.stepOnce();
            ticks(e, g, 1);
            ok(!e.isRunning(), "clock not started");
        });
        t.test("the game's timer starting during a pause still zeroes the clock at that tick", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1);
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).timeoutTicks = 500;
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 4);
            e.pause("user");
            ticks(e, g, 2);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 154);
            ticks(e, g, 1);
            ok(e.officialStart(), "seen while paused");
            ticks(e, g, 5);
            eq(5, e.pace().elapsed(e.now()), "counted from the timer start");
        });
        t.test("a pause during LAUNCH doesn't use up the try", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.results.put("SPEEDRUN_SETUP", ActionPort.Result.DONE);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 2);
            e.pause("user");
            ticks(e, g, 40);
            e.resume();
            ticks(e, g, 5);
            eq(1L, count(g.calls, "SPEEDRUN_SETUP"), "still the first try");
            ok(!e.recentLog(60).stream().anyMatch(l -> l.contains("retry")), "no retry");
        });
        t.test("Stop on a finished run keeps its result", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.give("Egg", 1);
            Engine.Options o = new Engine.Options();
            o.dryRun = true;
            Engine e = new Engine(engineRoute(), new RunRecords(), o);
            e.start(g);
            ticks(e, g, 10);
            eq(EngineState.FINISHED, e.state(), "finished");
            String result = e.lastResult();
            e.stop("stopped by user");
            eq(EngineState.FINISHED, e.state(), "still finished");
            eq(result, e.lastResult(), "result kept");
        });
        t.test("a launch's first retry raises a recovering incident at once", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            List<String> got = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                ticks(e, g, 1);
                IncidentWatch.Incident inc = report(w, e);
                if (inc != null) got.add(inc.trigger + "@" + e.launchTries());
            }
            eq(Arrays.asList("recovering@1"), got, "one recovering after the first try");
        });
        t.test("the speedrun ends with its completion scroll: finished (the quest var resets)", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1);
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).timeoutTicks = 500;
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 154);
            ticks(e, g, 5);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 0);
            g.visibleWidgets.add(Engine.SPEEDRUN_SCROLL_GROUP + ":" + Engine.SPEEDRUN_SCROLL_TIME);
            ticks(e, g, 1);
            eq(EngineState.FINISHED, e.state(), "finished");
        });
        t.test("the speedrun ends without a scroll (abandoned): the attempt stops", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1);
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).timeoutTicks = 500;
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 154);
            ticks(e, g, 5);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 0);
            ticks(e, g, 10);
            eq(EngineState.IDLE, e.state(), "stopped");
            contains(e.lastResult(), "speedrun ended", "reason");
        });
        t.test("route versions bump their patch number", () -> {
            eq("0.1.1", Route.nextPatch("0.1.0"), "patch");
            eq("0.2.10", Route.nextPatch("0.2.9"), "two digits");
            eq("0.1.0", Route.nextPatch(null), "none");
            eq("beta.1", Route.nextPatch("beta"), "not numeric");
        });
        t.test("leavedialogue: leftover chatter is walked away from, not continued", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).leaveDialogue = true;
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 1);
            g.dialogue = true; // chatter left over, no options
            ticks(e, g, 1);
            eq(0L, count(g.calls, "CONTINUE"), "not continued");
            eq(1L, count(g.calls, "GROUND_ITEM"), "the step's action is sent");
            ticks(e, g, 1); // the action's own dialogue (still open) is continued
            ok(count(g.calls, "CONTINUE") >= 1, "the action's dialogue is continued: " + g.calls);
            Step copy = RouteCodec.read(RouteCodec.write(r)).splits.get(0).steps.get(0);
            ok(copy.leaveDialogue, "kept in route JSON");
        });
        t.test("leavedialogue waits on its preconditions: the chatter is continued until they hold", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Route r = engineRoute();
            Step s = r.splits.get(0).steps.get(0);
            s.leaveDialogue = true;
            s.pre.add(Condition.of(ConditionType.NPC_NEAR, "name", "Ernest", "distance", 10L));
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 1);
            g.dialogue = true;
            ticks(e, g, 2);
            ok(count(g.calls, "CONTINUE") >= 1, "continued while Ernest isn't there: " + g.calls);
            eq(0L, count(g.calls, "GROUND_ITEM"), "action held");
            long continues = count(g.calls, "CONTINUE");
            g.npcs.put("Ernest", new Tile(g.tile.x + 2, g.tile.y, g.tile.plane));
            ticks(e, g, 1);
            eq(continues, count(g.calls, "CONTINUE"), "no more continues");
            eq(1L, count(g.calls, "GROUND_ITEM"), "the action goes out through the dialogue");
        });
        t.test("npc_near: an NPC right beside (not diagonal) holds; distance widens it", () -> {
            FakeGame g = new FakeGame();
            g.tile = new Tile(3209, 3215, 0);
            Condition c = Condition.of(ConditionType.NPC_NEAR, "name", "Cook");
            ok(!Conditions.holds(c, g), "no Cook loaded");
            g.npcs.put("Cook", new Tile(3208, 3214, 0));
            ok(!Conditions.holds(c, g), "diagonal doesn't count");
            g.npcs.put("Cook", new Tile(3208, 3215, 0));
            ok(Conditions.holds(c, g), "west of the player");
            g.npcs.put("Cook", new Tile(3207, 3215, 0));
            ok(!Conditions.holds(c, g), "two tiles off");
            ok(Conditions.holds(Condition.of(ConditionType.NPC_NEAR, "name", "Cook", "distance", 2L), g), "within distance 2");
        });
        t.test("leavedialogue: a menu is left too when the step has no answers", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).leaveDialogue = true;
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 1);
            g.dialogue = true;
            g.options.add("Where do I find some flour?");
            g.options.add("Actually, I know where to find this stuff.");
            ticks(e, g, 1);
            eq(0L, count(g.calls, "OPTION"), "not answered");
            eq(1L, count(g.calls, "GROUND_ITEM"), "the step's action is sent");
        });
        t.test("a shop still opening (PENDING) doesn't use up walks; one that never opens recovers", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.results.put("GROUND_ITEM", ActionPort.Result.PENDING);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 6);
            eq(0, e.attempt(), "6 pendings: still the first attempt");
            ticks(e, g, 8);
            ok(e.attempt() >= 1, "recovered after too many");
        });
        t.test("a resumed attempt on a speedrun world finishes by the completion scroll", () -> {
            FakeGame g = new FakeGame();
            g.speedrunWorld = true;
            g.give("Pot", 1);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 154);
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).timeoutTicks = 500;
            Engine e = new Engine(r, new RunRecords(), new Engine.Options());
            e.resumeFromState(g);
            ok(e.isLaunched() && e.officialStart(), "launched, timer running");
            ticks(e, g, 3);
            g.varbits.put(Engine.CURRENT_SPEEDRUN_VARBIT, 0);
            g.visibleWidgets.add(Engine.SPEEDRUN_SCROLL_GROUP + ":" + Engine.SPEEDRUN_SCROLL_TIME);
            ticks(e, g, 1);
            eq(EngineState.FINISHED, e.state(), "finished");
        });
        t.test("normal world or panel off: SETUP as before", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            eq(EngineState.SETUP, e.rawState(), "normal world");
            FakeGame g2 = new FakeGame();
            g2.speedrunWorld = true;
            Engine.Options o = new Engine.Options();
            o.speedrunPanel = false;
            Engine e2 = new Engine(engineRoute(), new RunRecords(), o);
            e2.start(g2);
            eq(EngineState.SETUP, e2.rawState(), "panel off");
        });
    }

    static void timeouts(TestRunner t) {
        t.group("timeouts");
        t.test("a long walk doesn't time out while the walker walks", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords()); // egg step: timeout 5
            ticks(e, g, 2);
            g.walking = true;
            ticks(e, g, 40);
            eq(0, e.attempt(), "no recovery during a 40-tick walk");
            g.walking = false;
            g.give("Egg", 1);
            ticks(e, g, 2);
            ok(e.stepIndex() > 0, "arrived and moved on");
        });
        t.test("after a recovery the next timeout waits the full timeout again", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            g.moving = true; // busy without the walker: the timeout counts
            int i = 0;
            while (e.attempt() == 0 && i++ < 30) ticks(e, g, 1);
            eq(1, e.attempt(), "first recovery");
            ticks(e, g, 3);
            eq(1, e.attempt(), "no second recovery on the next ticks");
            ticks(e, g, 5);
            eq(2, e.attempt(), "second recovery after another timeout");
        });
        t.test("a walker that never stops still times out, after the walk allowance", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 2);
            g.walking = true;
            ticks(e, g, Engine.MAX_UNCOUNTED_WALK_TICKS + 20);
            ok(e.attempt() >= 1, "recovered: " + e.attempt());
        });
        t.test("Resume after a long pause doesn't time out at once", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 2);
            e.pause("user");
            ticks(e, g, 30);
            e.resume();
            g.moving = true;
            ticks(e, g, 3);
            eq(0, e.attempt(), "no recovery right after Resume");
        });
    }

    /** Walk to a tile, dig there (gives "Scroll"), walk on. */
    static Route digRoute() {
        Route r = new Route();
        r.questName = "Dig";
        r.diamondCutoffSeconds = 60;
        r.diamondCutoffTicks = 100;
        Split a = new Split("Dig");
        Step walk = new Step();
        walk.stepId = "walk";
        walk.action = Action.of(ActionType.WALK, "tile", Arrays.asList(3230L, 3209L, 0L));
        Condition at = new Condition(ConditionType.AT_TILE);
        at.setTile(new Tile(3230, 3209, 0));
        walk.verify.add(at);
        a.steps.add(walk);
        Step dig = new Step();
        dig.stepId = "dig";
        dig.action = Action.of(ActionType.ITEM, "item", "Spade", "option", "Dig");
        dig.verify.add(Condition.of(ConditionType.HAS_ITEM, "name", "Scroll"));
        a.steps.add(dig);
        Step on = new Step();
        on.stepId = "on";
        on.action = Action.of(ActionType.WALK, "tile", Arrays.asList(3203L, 3212L, 0L));
        Condition at2 = new Condition(ConditionType.AT_TILE);
        at2.setTile(new Tile(3203, 3212, 0));
        on.verify.add(at2);
        a.steps.add(on);
        r.splits.add(a);
        return r;
    }

    static void predictive(TestRunner t) {
        t.group("predictive");
        t.test("arriving on the true tile cancels the walker and digs that same tick", () -> {
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engine(digRoute(), g, new RunRecords());
            ticks(e, g, 2); // clock starts, walk sent
            g.walking = true;
            g.moving = true;
            ticks(e, g, 3);
            g.tile = new Tile(3230, 3209, 0); // true tile reached; walker and model still "moving"
            int before = g.calls.size();
            ticks(e, g, 1);
            ok(g.calls.subList(before, g.calls.size()).contains("CANCEL_WALK"), "walker cancelled: " + g.calls);
            eq("dig", e.currentStep().stepId, "on the dig step");
        });
        t.test("the dig goes out while the model still slides (walker stopped)", () -> {
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engineDigAlone(digRoute(), g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            g.moving = true; // sliding onto the tile; walker not walking
            int before = g.calls.size();
            ticks(e, g, 1);
            eq(1L, count(g.calls.subList(before, g.calls.size()), "ITEM Spade Dig"), "dig on the arrival tick");
        });
        t.test("the next walk isn't held by the dig's animation", () -> {
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engineDigAlone(digRoute(), g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            ticks(e, g, 1);
            g.animating = true; // digging
            ticks(e, g, 1);
            g.give("Scroll", 1); // found, still animating
            int before = g.calls.size();
            ticks(e, g, 1);
            eq("on", e.currentStep().stepId, "dig done");
            eq(1L, count(g.calls.subList(before, g.calls.size()), "WALK"), "walk sent on the same tick");
        });
        t.test("an inventory action after a dig isn't held by the dig's animation", () -> {
            Route r = digRoute();
            Step drink = r.splits.get(0).steps.get(2);
            drink.action = Action.of(ActionType.ITEM, "item", "Energy potion(4)", "option", "Drink");
            drink.verify.clear();
            drink.verify.add(Condition.of(ConditionType.HAS_ITEM, "name", "Energy potion(3)"));
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            g.give("Energy potion(4)", 1);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            ticks(e, g, 1);
            g.animating = true;
            ticks(e, g, 1);
            g.give("Scroll", 1);
            int before = g.calls.size();
            ticks(e, g, 1);
            eq(1L, count(g.calls.subList(before, g.calls.size()), "ITEM Energy potion(4) Drink"), "drink on the scroll's tick");
        });
        t.test("an NPC action far from its tile after a dig isn't held by the dig's animation", () -> {
            Route r = digRoute();
            Step use = r.splits.get(0).steps.get(2);
            use.action = Action.of(ActionType.ITEM_ON_NPC, "item", "Scroll", "target", "Veos",
                    "tile", Arrays.asList(3054L, 3245L, 0L));
            use.verify.clear();
            use.verify.add(Condition.of(ConditionType.VARBIT, "id", 8063L, "value", 8L));
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engineDigAlone(r, g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            ticks(e, g, 1);
            g.animating = true;
            ticks(e, g, 1);
            g.give("Scroll", 1);
            int before = g.calls.size();
            ticks(e, g, 1);
            eq(1L, count(g.calls.subList(before, g.calls.size()), "ITEM_ON_NPC"), "walk toward Veos on the scroll's tick: " + g.calls);
        });
        t.test("arrive delay: the dig waits the arrival tick out, then goes with a move toward the next tile", () -> {
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engine(digRoute(), g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            int before = g.calls.size();
            ticks(e, g, 1); // arrival tick: walk done, dig held
            eq(0L, count(g.calls.subList(before, g.calls.size()), "ITEM Spade Dig"), "no dig on the arrival tick");
            ticks(e, g, 1);
            eq(1L, count(g.calls.subList(before, g.calls.size()), "ITEM Spade Dig"), "dig on the next tick");
            ok(g.performed.get(g.performed.size() - 1).str("thenWalk").equals("3203,3212,0"), "sent with the next tile");
        });
        t.test("arrive delay: the next walk isn't held by the move sent with the dig", () -> {
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engine(digRoute(), g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            ticks(e, g, 2); // dig and move sent
            g.moving = true;
            g.animating = true;
            g.give("Scroll", 1);
            int before = g.calls.size();
            ticks(e, g, 1);
            eq("on", e.currentStep().stepId, "dig done");
            eq(1L, count(g.calls.subList(before, g.calls.size()), "WALK"), "walker walk sent while moving");
        });
        t.test("approach: an NPC action goes out mid-walk once its target is clickable, cancelling the walker once", () -> {
            Route r = digRoute();
            Step use = r.splits.get(0).steps.get(2);
            use.action = Action.of(ActionType.ITEM_ON_NPC, "item", "Scroll", "target", "Veos",
                    "tile", Arrays.asList(3054L, 3245L, 0L));
            use.verify.clear();
            use.verify.add(Condition.of(ConditionType.VARBIT, "id", 8063L, "value", 8L));
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            g.results.put("ITEM_ON_NPC", ActionPort.Result.WALKING); // far: the port walks first
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            ticks(e, g, 3); // dig sent
            g.give("Scroll", 1);
            ticks(e, g, 1); // on the use step: walks first
            g.walking = true;
            g.moving = true;
            g.tile = new Tile(3080, 3259, 0); // still far
            int before = g.calls.size();
            ticks(e, g, 1);
            eq(0L, count(g.calls.subList(before, g.calls.size()), "ITEM_ON_NPC"), "held while not clickable");
            g.tile = new Tile(3064, 3250, 0);
            g.ready = true; // Veos loaded and reachable
            ticks(e, g, 1);
            List<String> now = g.calls.subList(before, g.calls.size());
            ok(now.contains("CANCEL_WALK"), "walker cancelled: " + now);
            eq(1L, count(now, "ITEM_ON_NPC"), "used mid-walk");
        });
        t.test("one-tick buy: an open shop is bought from while the model slides, with a move to the next tile", () -> {
            Route r = digRoute();
            Step buy = r.splits.get(0).steps.get(0);
            buy.action = Action.of(ActionType.BUY, "item", "Spade", "quantity", 1L, "shop", "Shop keeper",
                    "tile", Arrays.asList(3212L, 3245L, 0L));
            buy.verify.clear();
            buy.verify.add(Condition.of(ConditionType.HAS_ITEM, "name", "Spade"));
            FakeGame g = new FakeGame();
            g.results.put("BUY", ActionPort.Result.PENDING); // Trade clicked, shop not open yet
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.moving = true; // walking to the counter
            g.shopOpen = true; // opened as the player arrives; the model still slides
            g.results.put("BUY", ActionPort.Result.SENT);
            int before = g.calls.size();
            ticks(e, g, 1);
            eq(1L, count(g.calls.subList(before, g.calls.size()), "BUY"), "bought while sliding");
            // The next step is a dig (inventory only, no tile): the move goes to the walk after it.
            ok("3203,3212,0".equals(g.performed.get(g.performed.size() - 1).str("thenWalk")), "with the move to the next tile");
        });
        t.test("moveon: the quest-starting answer ends the step and the next one starts moving", () -> {
            Route r = digRoute();
            Step talk = r.splits.get(0).steps.get(0);
            talk.action = Action.of(ActionType.NPC, "name", "Veos");
            talk.verify.clear();
            talk.verify.add(Condition.of(ConditionType.HAS_ITEM, "name", "Scroll"));
            talk.dialogueOptions.add("Yes.");
            talk.moveOn = "Yes.";
            talk.moveOnTitle = "quest";
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2); // talk sent
            g.dialogue = true;
            g.options.add("Yes.");
            g.options.add("No.");
            g.title = "Select an Option"; // Veos's own question: answered, the step goes on
            ticks(e, g, 1);
            ok(g.calls.contains("OPTION Yes."), "answered: " + g.calls);
            eq("walk", e.currentStep().stepId, "not the quest-start prompt: still talking");
            g.title = "Start the Dig quest?"; // the quest-start prompt opens
            ticks(e, g, 4); // past the engine's 3-tick menu settle
            ok(g.calls.contains("OPTION Yes."), "answered the prompt: " + g.calls);
            eq("dig", e.currentStep().stepId, "on to the next step without waiting for the scroll: " + e.recentLog(12));
            Step copy = RouteCodec.read(RouteCodec.write(r)).splits.get(0).steps.get(0);
            eq("Yes.", copy.moveOn, "kept in route JSON");
        });
        t.test("an object click goes out on the exact-tile arrival tick, not after the slide", () -> {
            Route r = digRoute();
            Step climb = r.splits.get(0).steps.get(1);
            climb.action = Action.of(ActionType.OBJECT, "name", "Ladder", "option", "Climb-up",
                    "tile", Arrays.asList(3230L, 3210L, 0L));
            climb.verify.clear();
            climb.verify.add(Condition.of(ConditionType.PLANE, "plane", 1L));
            FakeGame g = new FakeGame();
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2); // walk sent
            g.walking = true;
            g.moving = true;
            ticks(e, g, 2);
            g.walking = false;
            g.tile = new Tile(3230, 3209, 0); // on the exact tile, the model still sliding
            int before = g.calls.size();
            ticks(e, g, 1);
            eq(1L, count(g.calls.subList(before, g.calls.size()), "OBJECT"), "ladder clicked on arrival: " + g.calls);
        });
        t.test("delay: the action goes out exactly that many ticks after the step begins", () -> {
            Route r = digRoute();
            Step on = r.splits.get(0).steps.get(2);
            on.delayTicks = 2;
            on.waitForAnimation = false;
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            ticks(e, g, 2); // dig held a tick, then sent
            g.give("Scroll", 1);
            ticks(e, g, 1); // dig verified: "on" entered
            eq("on", e.currentStep().stepId, "on the delayed step");
            int before = g.calls.size();
            ticks(e, g, 1);
            eq(0L, count(g.calls.subList(before, g.calls.size()), "WALK"), "not after 1 tick");
            ticks(e, g, 1);
            eq(1L, count(g.calls.subList(before, g.calls.size()), "WALK"), "sent after 2 ticks");
            eq(2, RouteCodec.read(RouteCodec.write(r)).splits.get(0).steps.get(2).delayTicks, "kept in route JSON");
        });
        t.test("a walk still waits for an animation when the last step didn't end by gaining an item", () -> {
            Route r = digRoute();
            Step dig = r.splits.get(0).steps.get(1); // like an Ectophial teleport: verified by position
            dig.verify.clear();
            Condition here = new Condition(ConditionType.AT_TILE);
            here.setTile(new Tile(3230, 3209, 0));
            here.params.put("radius", 10L);
            dig.verify.add(here);
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.tile = new Tile(3230, 3209, 0);
            ticks(e, g, 1); // walk done; dig step verified at once (already there)
            g.animating = true; // the refill animation plays
            int before = g.calls.size();
            ticks(e, g, 2);
            eq(0L, count(g.calls.subList(before, g.calls.size()), "WALK"), "the walk waits for the animation");
        });
        t.test("a radius verify doesn't cancel the walker", () -> {
            Route r = digRoute();
            Step walk = r.splits.get(0).steps.get(0);
            walk.verify.get(0).params.put("radius", 5L);
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.walking = true;
            g.tile = new Tile(3227, 3209, 0); // within 5
            ticks(e, g, 1);
            eq(0L, count(g.calls, "CANCEL_WALK"), "walker left to finish");
        });
        t.test("each step's timeline is recorded (sent, done, dead ticks)", () -> {
            FakeGame g = new FakeGame();
            g.give("Spade", 1);
            Engine e = engine(digRoute(), g, new RunRecords());
            ticks(e, g, 2);
            g.walking = true;
            ticks(e, g, 4);
            g.walking = false;
            ticks(e, g, 2); // idle: dead ticks
            g.tile = new Tile(3230, 3209, 0);
            ticks(e, g, 1);
            java.util.List<Engine.StepTiming> tl = e.stepTimings();
            eq("walk", tl.get(0).stepId, "first step");
            ok(tl.get(0).sent >= 0 && tl.get(0).done > tl.get(0).sent, "sent then done");
            ok(tl.get(0).deadTicks >= 2, "dead ticks counted: " + tl.get(0).deadTicks);
            eq("dig", tl.get(1).stepId, "second step entered");
        });
    }

    static void incidents(TestRunner t) {
        t.group("incidents");
        t.test("failed and recovering fire once each", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords()); // egg step: timeout 5, retries 2, never verified
            IncidentWatch w = new IncidentWatch();
            List<String> got = new ArrayList<>();
            for (int i = 0; i < 120; i++) {
                ticks(e, g, 1);
                IncidentWatch.Incident inc = report(w, e);
                if (inc != null) got.add(inc.trigger);
            }
            eq(EngineState.FAILED, e.state(), "egg step failed");
            eq(Arrays.asList("recovering", "failed"), got, "one recovering, then one failed");
        });
        t.test("no scripted answer fires no_answer", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.give("Egg", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            ticks(e, g, 3);
            g.dialogue = true;
            g.options.addAll(Arrays.asList("Sell me a cake", "Goodbye"));
            e.route().splits.get(1).steps.get(0).dialogueOptions.clear();
            ticks(e, g, 2);
            ok(e.isPaused(), "paused on the menu");
            IncidentWatch.Incident inc = report(w, e);
            eq("no_answer", inc == null ? null : inc.trigger, "no_answer");
            ok(report(w, e) == null, "only once");

            e.resume(); // the user presses Resume without fixing anything: the same menu pauses again at once
            ticks(e, g, 1);
            ok(e.isPaused(), "paused on the menu again");
            IncidentWatch.Incident again = report(w, e);
            eq("no_answer", again == null ? null : again.trigger, "reported again after Resume");
        });
        t.test("an incident that wasn't written is offered again", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.give("Egg", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            ticks(e, g, 3);
            g.dialogue = true;
            g.options.addAll(Arrays.asList("Sell me a cake", "Goodbye"));
            e.route().splits.get(1).steps.get(0).dialogueOptions.clear();
            ticks(e, g, 2);
            IncidentWatch.Incident first = w.check(e); // the bridge throttled it: not sent
            ok(first != null, "offered");
            ticks(e, g, 1);
            IncidentWatch.Incident second = report(w, e);
            eq("no_answer", second == null ? null : second.trigger, "offered again until written");
            ok(report(w, e) == null, "not after it was written");
        });
        t.test("stuck after the longer of 2x timeout and 200 ticks; not on manual steps", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.give("Egg", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            ticks(e, g, 3);
            g.dialogue = true; // endless spacebar dialogue: the step never times out or completes
            String first = null;
            long at = -1;
            for (int i = 0; i < 260 && first == null; i++) {
                ticks(e, g, 1);
                IncidentWatch.Incident inc = report(w, e);
                if (inc != null) {
                    first = inc.trigger;
                    at = e.ticksInStep();
                }
            }
            eq("stuck", first, "stuck fires");
            ok(at > IncidentWatch.STUCK_MIN_TICKS && at <= IncidentWatch.STUCK_MIN_TICKS + 2, "at ~200 ticks: " + at);

            Route m = engineRoute();
            m.splits.get(0).steps.get(0).action = new Action(ActionType.MANUAL);
            m.splits.get(0).steps.get(0).verify.clear();
            FakeGame g2 = new FakeGame();
            g2.give("Pot", 1);
            Engine e2 = engine(m, g2, new RunRecords());
            IncidentWatch w2 = new IncidentWatch();
            boolean any = false;
            for (int i = 0; i < 400; i++) {
                ticks(e2, g2, 1);
                if (report(w2, e2) != null) any = true;
            }
            ok(!any, "a manual step waiting for the user is not an incident");
        });
        t.test("failing again after Resume is reported again", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            int failed = 0;
            boolean resumed = false;
            for (int i = 0; i < 240; i++) {
                ticks(e, g, 1);
                IncidentWatch.Incident inc = report(w, e);
                if (inc != null && inc.trigger.equals("failed")) {
                    failed++;
                    ok(!inc.summary.contains("failed: step "),"no repeated prefix: " + inc.summary);
                }
                if (e.state() == EngineState.FAILED && !resumed) {
                    e.resume();
                    resumed = true;
                }
            }
            eq(2, failed, "failed before and after Resume");
        });
        t.test("a long pause doesn't count towards stuck", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.give("Egg", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            IncidentWatch w = new IncidentWatch();
            ticks(e, g, 3);
            g.dialogue = true; // the step never times out or completes
            ticks(e, g, 1);
            report(w, e);
            e.pause("user");
            for (int i = 0; i < 300; i++) {
                ticks(e, g, 1);
                ok(report(w, e) == null, "nothing while paused");
            }
            e.resume();
            for (int i = 0; i < 50; i++) {
                ticks(e, g, 1);
                ok(report(w, e) == null, "not stuck right after Resume (tick " + i + ")");
            }
            String first = null;
            for (int i = 0; i < 200 && first == null; i++) {
                ticks(e, g, 1);
                IncidentWatch.Incident inc = report(w, e);
                if (inc != null) first = inc.trigger;
            }
            eq("stuck", first, "stuck once 200 unpaused ticks have passed");
        });
    }

    static void engine(TestRunner t) {
        t.group("engine");
        t.test("setup waits for requirements and banks them", () -> {
            FakeGame g = new FakeGame();
            RunRecords rec = new RunRecords();
            Engine e = engine(engineRoute(), g, rec);
            ticks(e, g, 1);
            eq(EngineState.SETUP, e.state(), "still setup");
            contains(e.actionStatus(), "bank not seen", "says why");
            g.bank = new HashMap<>();
            g.bank.put("pot", 1);
            ticks(e, g, 1);
            eq("BANK_OPEN", g.calls.get(g.calls.size() - 1), "opens the bank");
            g.bankOpen = true;
            ticks(e, g, 1);
            contains(g.calls.get(g.calls.size() - 1), "BANK_WITHDRAW Pot", "withdraws");
            g.give("Pot", 1);
            ticks(e, g, 1);
            eq("BANK_CLOSE", g.calls.get(g.calls.size() - 1), "closes the bank");
            g.bankOpen = false;
            ticks(e, g, 1);
            ok(e.isRunning(), "clock started");
            eq(1, rec.attempts, "attempt counted");
            ok(!e.requirements().isEmpty() && e.requirements().get(0).met, "checklist met");
        });
        t.test("advances on verify, answers dialogue, settles, waits ticks, finishes", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            RunRecords rec = new RunRecords();
            Engine e = engine(engineRoute(), g, rec);
            ticks(e, g, 1); // setup passes, clock starts
            ticks(e, g, 1); // sends pickup
            eq("GROUND_ITEM Egg", g.calls.get(g.calls.size() - 1), "pickup sent");
            eq(EngineState.INTERACTING, e.state(), "interacting");
            g.animating = true;
            ticks(e, g, 1);
            eq(EngineState.WAITING_STATE, e.state(), "waits while animating");
            int calls = g.calls.size();
            g.animating = false;
            g.give("Egg", 1);
            ticks(e, g, 1);
            eq(calls + 1, g.calls.size(), "the next step's action goes out on the verify tick");
            eq("cook", e.currentStep().stepId, "verified -> next step");
            eq(1, e.pace().splitsDone(), "split 1 done");
            eq("NPC Talk-to Cook", g.calls.get(g.calls.size() - 1), "talk sent");
            ticks(e, g, 1);
            eq(calls + 1, g.calls.size(), "not sent twice");
            ticks(e, g, 3);
            eq("cook", e.currentStep().stepId, "talk-to waits for its dialogue");
            g.dialogue = true;
            ticks(e, g, 1);
            eq("CONTINUE", g.calls.get(g.calls.size() - 1), "spacebar skip");
            eq(EngineState.DIALOGUE, e.state(), "dialogue state");
            g.options.addAll(Arrays.asList("Nothing.", "What's wrong?"));
            ticks(e, g, 1);
            eq("OPTION What's wrong?", g.calls.get(g.calls.size() - 1), "text answer");
            int answered = g.calls.size();
            ticks(e, g, 2);
            eq(answered, g.calls.size(), "the same menu a tick later isn't answered again");
            g.options.clear();
            g.options.addAll(Arrays.asList("A", "B", "C"));
            ticks(e, g, 1);
            eq("OPTION #2", g.calls.get(g.calls.size() - 1), "index answer");
            g.options.clear();
            g.dialogue = false;
            ticks(e, g, 2);
            eq("wait", e.currentStep().stepId, "settled after dialogue");
            ticks(e, g, 4);
            eq(EngineState.FINISHED, e.state(), "finished");
            eq(1, rec.completions, "completion recorded");
            ok(rec.pbTicks != null && rec.pbTicks < 175, "PB set under Diamond: " + rec.pbTicks);
            eq(1, rec.diamonds, "diamond counted");
            ok(rec.sumOfBest() != null, "SoB known");
        });
        t.test("timeout -> recovery actions -> retry -> FAILED -> resume / manual advance", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 2); // start + send pickup
            ticks(e, g, 6); // timeout 5
            eq(EngineState.RECOVERING, e.state(), "recovering");
            eq(1, e.attempt(), "attempt 1");
            ticks(e, g, 1);
            contains(g.calls.get(g.calls.size() - 1), "WALK", "recovery action runs");
            ticks(e, g, 1);
            eq("GROUND_ITEM Egg", g.calls.get(g.calls.size() - 1), "action retried");
            ticks(e, g, 30);
            eq(EngineState.FAILED, e.state(), "out of retries");
            ok(e.isPaused(), "paused on failure");
            int calls = g.calls.size();
            ticks(e, g, 3);
            eq(calls, g.calls.size(), "nothing sent while failed");
            e.manualAdvance(g);
            eq("cook", e.currentStep().stepId, "manual advance skips");
            ok(!e.isPaused(), "running again");
        });
        t.test("not found goes straight to recovery", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            g.results.put("GROUND_ITEM", ActionPort.Result.NOT_FOUND);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 2);
            eq(EngineState.RECOVERING, e.state(), "recovering");
            contains(e.actionStatus(), "not found", "reason");
        });
        t.test("pause holds; step-once runs exactly one tick", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine e = engine(engineRoute(), g, new RunRecords());
            ticks(e, g, 1);
            e.pause("test");
            ticks(e, g, 3);
            eq(0, g.calls.size(), "no actions while paused");
            eq(EngineState.PAUSED, e.state(), "badge");
            e.stepOnce();
            ticks(e, g, 3);
            eq(1, g.calls.size(), "one tick ran");
            e.resume();
            g.give("Egg", 1);
            ticks(e, g, 1);
            eq("cook", e.currentStep().stepId, "resumed");
        });
        t.test("resume from state skips verified steps and doesn't count for PB", () -> {
            FakeGame g = new FakeGame();
            g.give("Egg", 1);
            RunRecords rec = new RunRecords();
            Engine e = new Engine(engineRoute(), rec, new Engine.Options());
            eq(1, e.resumeFromState(g), "resumes at step 2");
            ok(e.isResumed(), "resumed flag");
            eq(1, e.pace().splitsDone(), "split 1 counted on target");
            eq(40, e.pace().elapsed(g.tick), "clock set to split 1's target");
            ticks(e, g, 1);
            eq("NPC Talk-to Cook", g.calls.get(g.calls.size() - 1), "acts on step 2");
            e.manualAdvance(g);
            e.manualAdvance(g);
            eq(EngineState.FINISHED, e.state(), "finished");
            ok(rec.pbTicks == null, "no PB from a resumed run");
        });
        t.test("dry run sends nothing and walks the route", () -> {
            FakeGame g = new FakeGame();
            Engine.Options o = new Engine.Options();
            o.dryRun = true;
            RunRecords rec = new RunRecords();
            Engine e = new Engine(engineRoute(), rec, o);
            e.start(g);
            ticks(e, g, 10);
            eq(EngineState.FINISHED, e.state(), "finished");
            eq(0, g.calls.size(), "no game actions");
            eq(0, rec.attempts, "dry runs don't count");
            anyContains(e.recentLog(60), "[dry] would GROUND_ITEM Egg", "logged");
        });
        t.test("auto-reset stops once Diamond is out of reach", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Engine.Options o = new Engine.Options();
            o.autoReset = true;
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).timeoutTicks = 500;
            Engine e = new Engine(r, new RunRecords(), o);
            final String[] alert = {null};
            e.setListener(new Engine.Listener() {
                @Override public void onLog(String line) { }
                @Override public void onAlert(String text) { alert[0] = text; }
            });
            e.start(g);
            ticks(e, g, 200);
            eq(EngineState.IDLE, e.state(), "stopped");
            contains(e.lastResult(), "auto-reset", "reason");
            contains(alert[0], "auto-reset", "alerted");
        });
        t.test("precondition tile walks there first; MANUAL pauses; unscripted dialogue pauses", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Route r = engineRoute();
            Step first = r.splits.get(0).steps.get(0);
            Condition at = new Condition(ConditionType.AT_TILE);
            at.setTile(new Tile(3177, 3296, 0));
            first.pre.add(at);
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            contains(g.calls.get(g.calls.size() - 1), "WALK @3177,3296,0", "walks to the precondition tile");
            eq(EngineState.PATHING, e.state(), "pathing");
            g.tile = new Tile(3177, 3296, 0);
            ticks(e, g, 1);
            eq("GROUND_ITEM Egg", g.calls.get(g.calls.size() - 1), "acts once there");

            Route m = engineRoute();
            m.splits.get(0).steps.get(0).action = new Action(ActionType.MANUAL);
            m.splits.get(0).steps.get(0).verify.clear();
            FakeGame g2 = new FakeGame();
            g2.give("Pot", 1);
            Engine e2 = engine(m, g2, new RunRecords());
            ticks(e2, g2, 2);
            ok(e2.isPaused(), "manual step pauses");
            contains(e2.pausedReason(), "manual step", "reason");
            e2.manualAdvance(g2);
            eq("cook", e2.currentStep().stepId, "advanced");
            ok(!e2.isPaused(), "unpaused after advancing a manual step");
            ticks(e2, g2, 1);
            g2.dialogue = true;
            g2.options.addAll(Arrays.asList("Sell me a cake", "Goodbye"));
            Route noAnswer = e2.route();
            noAnswer.splits.get(1).steps.get(0).dialogueOptions.clear();
            ticks(e2, g2, 1);
            ok(e2.isPaused(), "no scripted answer pauses");

            // A manual step with verify conditions completes by itself once they hold.
            Route mv = engineRoute();
            mv.splits.get(0).steps.get(0).action = new Action(ActionType.MANUAL);
            FakeGame g3 = new FakeGame();
            g3.give("Pot", 1);
            Engine e3 = engine(mv, g3, new RunRecords());
            ticks(e3, g3, 2);
            ok(e3.isPaused(), "manual step with verify pauses");
            ticks(e3, g3, 3);
            eq("egg", e3.currentStep().stepId, "still waiting while verify fails");
            g3.give("Egg", 1);
            ticks(e3, g3, 1);
            eq("cook", e3.currentStep().stepId, "verify completes the manual step");
            ok(!e3.isPaused(), "unpaused after verify");
        });
        t.test("combat interrupts a non-combat step once", () -> {
            FakeGame g = new FakeGame();
            g.give("Pot", 1);
            Route r = engineRoute();
            r.splits.get(0).steps.get(0).timeoutTicks = 100;
            Engine e = engine(r, g, new RunRecords());
            ticks(e, g, 2);
            g.combat = true;
            ticks(e, g, 4);
            eq(EngineState.RECOVERING, e.state(), "recovering from combat");
            contains(e.actionStatus(), "combat", "reason");
        });
    }
}
