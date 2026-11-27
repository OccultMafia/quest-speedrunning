import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.inject.Inject;

import net.runelite.client.Notifier;
import org.pureapps.api.scripts.Script;
import org.pureapps.api.scripts.ScriptManifest;
import speedrun.core.engine.Engine;
import speedrun.core.engine.EngineState;
import speedrun.core.json.Json;
import speedrun.core.model.Route;
import speedrun.core.quest.QuestInfo;
import speedrun.core.route.RouteCodec;
import speedrun.core.route.RouteValidator;
import speedrun.core.test.SelfTests;
import speedrun.core.test.TestRunner;
import speedrun.core.timing.RunRecords;

/**
 * Quest speedrun runner: loads routes/&lt;quest&gt;.json, runs it tick by tick with the
 * {@link Engine}, and draws the {@link SpeedrunPanel}. Controls live on the Scripter settings page
 * ({@link SpeedrunConfig}).
 */
@ScriptManifest(name = "Quest Speedrunning", version = "0.1.0",
        description = "Runs compiled Diamond Trophy quest routes with live pace tracking")
public class Main extends Script {

    @Inject
    private SpeedrunConfig config;

    @Inject
    private Notifier notifier;

    private PureGameView view;
    private PureActionPort port;
    private SpeedrunPanel panel;

    private QuestChoice loadedQuest;
    private Route route;
    private String loadError;
    private Engine engine;
    private final Map<String, RunRecords> records = new LinkedHashMap<>();
    private String savedRecords = "";
    private boolean saveWarned;

    // Last seen control values: buttons act on change.
    private boolean prevRun;
    private boolean prevPause;
    private boolean prevStepOnce;
    private boolean prevAdvance;
    private boolean prevResume;
    private boolean prevTests;
    private EngineState prevState;

    @Override
    public void onStart() {
        view = new PureGameView(api, client);
        port = new PureActionPort(api);
        loadRecords();
        prevRun = config.run();
        prevPause = config.pause();
        prevStepOnce = config.stepOnce();
        prevAdvance = config.manualAdvance();
        prevResume = config.resumeFromState();
        prevTests = config.selfTests();
        loadRoute();
        panel = new SpeedrunPanel(this);
        addOverlay(panel);
        log("Started. Pick a quest and flip Start{} on the settings page.", prevRun ? " off and on again" : "");
    }

    @Override
    public void onLoop() {
        if (engine == null || !engine.isActive()) {
            if (config.quest() != loadedQuest) loadRoute();
        }
        controls();
        if (engine != null) {
            Engine.Options o = engine.options();
            o.dryRun = config.dryRun();
            o.autoReset = config.autoReset();
            o.warnBehind = config.warnBehind();
            o.setupBanking = config.setupBanking();
            engine.tick(view, port);
            if (!engine.isActive()) engine.updateReqs(view); // live checklist before Start
            EngineState st = engine.state();
            if (st != prevState) {
                prevState = st;
                saveRecords();
            }
            status(st + (engine.currentStep() != null ? ": " + engine.currentStep().title() : ""));
        } else {
            status(loadError == null ? "Idle" : loadError);
        }
    }

    @Override
    public void onStop() {
        if (engine != null && engine.isActive()) engine.stop("script stopped");
        if (api.walker.isWalking()) api.walker.cancel();
        saveRecords();
        log("Stopped");
    }

    // ================================================================ controls

    private void controls() {
        boolean run = config.run();
        if (run != prevRun) {
            prevRun = run;
            if (run) startRun(false);
            else if (engine != null && engine.isActive()) engine.stop("stopped by user");
        }
        boolean pause = config.pause();
        if (pause != prevPause) {
            prevPause = pause;
            if (engine != null) {
                if (pause) engine.pause("paused by user");
                else engine.resume();
            }
        }
        if (config.stepOnce() != prevStepOnce) {
            prevStepOnce = config.stepOnce();
            if (engine != null) engine.stepOnce();
        }
        if (config.manualAdvance() != prevAdvance) {
            prevAdvance = config.manualAdvance();
            if (engine != null) engine.manualAdvance(view);
        }
        if (config.resumeFromState() != prevResume) {
            prevResume = config.resumeFromState();
            startRun(true);
        }
        if (config.selfTests() != prevTests) {
            prevTests = config.selfTests();
            runSelfTests();
        }
    }

    private void startRun(boolean fromState) {
        if (engine != null && engine.isActive()) {
            log("A run is already active: stop it first");
            return;
        }
        if (config.quest() != loadedQuest) loadRoute();
        if (route == null || loadError != null) {
            log("Can't start: {}", loadError == null ? "no route" : loadError);
            return;
        }
        QuestInfo q = questInfo();
        RunRecords rec = records.get(q.slug());
        if (rec == null) {
            rec = new RunRecords();
            records.put(q.slug(), rec);
        }
        engine = new Engine(route, rec, new Engine.Options());
        engine.setListener(new Engine.Listener() {
            @Override
            public void onLog(String line) {
                log("{}", line);
            }

            @Override
            public void onAlert(String text) {
                log("ALERT {}", text);
                if (config.notifyAlerts()) notifier.notify(text);
            }
        });
        if (config.pause()) log("Note: Pause is on; flip it off to run");
        if (fromState) {
            int at = engine.resumeFromState(view);
            log("Resume from state: step {}/{}", at + 1, engine.stepCount());
        } else {
            engine.start(view);
        }
        if (config.pause()) engine.pause("paused by user");
    }

    // ================================================================== routes

    private void loadRoute() {
        loadedQuest = config.quest();
        route = null;
        loadError = null;
        QuestInfo q = questInfo();
        if (q == null) {
            loadError = "unknown quest";
            engine = null;
            return;
        }
        String path = q.routeResource();
        try (InputStream in = openResource(path)) {
            if (in == null) {
                loadError = "No route file " + path + ". Compile a guide with tools/route-tool (see README).";
                engine = null;
                log(loadError);
                return;
            }
            route = RouteCodec.read(Json.utf8(in.readAllBytes()));
        } catch (Exception e) {
            loadError = "Route " + path + " is unreadable: " + e.getMessage();
            engine = null;
            log(loadError);
            return;
        }
        RouteValidator.Result v = RouteValidator.validate(route);
        for (String err : v.errors) log("route error: {}", err);
        for (String w : v.warnings) log("route warning: {}", w);
        if (!v.ok()) {
            loadError = route.questName + ": " + v.errors.size() + " route error(s), see the output";
            engine = null;
            return;
        }
        // An idle engine shows the route on the panel before Start.
        RunRecords rec = records.get(q.slug());
        if (rec == null) {
            rec = new RunRecords();
            records.put(q.slug(), rec);
        }
        engine = new Engine(route, rec, new Engine.Options());
        engine.updateReqs(view);
        log("Loaded {} route v{}: {} splits, {} steps", route.questName, route.routeVersion, route.splits.size(),
                route.stepCount());
    }

    // ================================================================= records

    private void loadRecords() {
        try {
            Map<String, Object> all = Json.parseObject(config.records());
            for (Map.Entry<String, Object> e : all.entrySet()) {
                if (e.getValue() instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) e.getValue();
                    records.put(e.getKey(), RunRecords.fromMap(m));
                }
            }
            savedRecords = config.records();
        } catch (Exception e) {
            log("Records unreadable, starting fresh: {}", e.getMessage());
        }
    }

    private void saveRecords() {
        Map<String, Object> all = new LinkedHashMap<>();
        for (Map.Entry<String, RunRecords> e : records.entrySet()) all.put(e.getKey(), e.getValue().toMap());
        String json = Json.writeCompact(all);
        if (json.equals(savedRecords)) return;
        try {
            config.setRecords(json);
            savedRecords = json;
        } catch (Exception e) {
            if (!saveWarned) {
                saveWarned = true;
                log("Can't save PB records ({}): they last until the script stops", e.getMessage());
            }
        }
    }

    // ================================================================== tests

    private void runSelfTests() {
        TestRunner.Report r = SelfTests.run();
        for (String f : r.failures) log("FAIL {}", f);
        log("Self-tests: {}", r.summary());
    }

    // ============================================================ panel access

    SpeedrunConfig config() {
        return config;
    }

    Engine engine() {
        return engine;
    }

    String loadError() {
        return loadError;
    }

    PureGameView view() {
        return view;
    }

    QuestInfo questInfo() {
        QuestChoice c = config.quest();
        return c == null ? null : c.info();
    }
}
