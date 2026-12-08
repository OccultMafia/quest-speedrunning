import java.awt.Color;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.swing.SwingUtilities;

import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.Notifier;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.Text;
import org.pureapps.api.scripts.Script;
import org.pureapps.api.states.TickTiming;
import org.pureapps.api.scripts.ScriptManifest;
import claudebridge.ClaudeBridge;
import speedrun.core.engine.Engine;
import speedrun.core.engine.EngineState;
import speedrun.core.engine.IncidentWatch;
import speedrun.core.model.Step;
import speedrun.core.guide.GuideParser;
import speedrun.core.json.Json;
import speedrun.core.model.Route;
import speedrun.core.quest.QuestInfo;
import speedrun.core.quest.QuestRegistry;
import speedrun.core.route.RouteCodec;
import speedrun.core.route.RouteValidator;
import speedrun.core.test.SelfTests;
import speedrun.core.test.TestRunner;
import speedrun.core.timing.PaceTracker;
import speedrun.core.timing.RunRecords;

/**
 * Quest speedrun runner (Trusted: Swing side panel, files, network). Loads a route, runs it tick
 * by tick with the {@link Engine}, and shows it on the {@link SpeedrunSidePanel}.
 *
 * <p>Threads: the engine only ever runs on the client thread. The side panel (Swing thread) reads
 * the {@link UiSnapshot} published after every tick and sends button presses here as
 * {@link Cmd}s through {@code clientThread.invokeLater}. Guide compiles and file writes run on
 * background threads.
 */
@ScriptManifest(name = "Quest Speedrunning", version = "0.2.35",
        description = "Runs compiled Diamond Trophy quest routes with live pace tracking (needs Trusted)")
public class Main extends Script {

    /** Side panel buttons. */
    enum Cmd { START, PAUSE_TOGGLE, STOP, STEP_ONCE, ADVANCE, RESUME_FROM_STATE, RESET, RELOAD_ROUTE, SELF_TESTS, DUMP_CACHE }

    @Inject
    private SpeedrunConfig config;

    @Inject
    private ConfigManager configManager;

    @Inject
    private ClientToolbar clientToolbar;

    @Inject
    private Notifier notifier;

    private PureGameView view;
    private PureActionPort port;
    private DataStore store;
    private ClaudeBridge bridge;
    private final IncidentWatch incidents = new IncidentWatch();
    private ExecutorService compiler;
    private SpeedrunOverlay overlay;
    private SpeedrunSidePanel sidePanel;
    private NavigationButton navButton;

    private QuestChoice loadedQuest;
    private Route route;
    private String routeSource;
    private String loadError;
    private Engine engine;
    private final Map<String, RunRecords> records = new LinkedHashMap<>();
    private String savedRecords = "";
    private volatile UiSnapshot snapshot;

    // Attempt bookkeeping for history.jsonl.
    private boolean clockWasRunning;
    private EngineState prevState;
    /** Ticks left to wait for the completion scroll's official time; -1 when no history line waits. */
    private int historyWait = -1;
    private static final int OFFICIAL_WAIT_TICKS = 10;

    @Override
    public void onStart() {
        setTickTiming(TickTiming.RHYTHM); // act 20-150 ms after each tick, not 40-450: no missed ticks
        store = new DataStore(msg -> log("{}", msg));
        bridge = new ClaudeBridge("quest-speedrunning", client, msg -> log("{}", msg))
                .noProgressTicks(0) // manual steps can take any time; IncidentWatch covers stuck steps
                .dialogue(this::dialogueSnapshot)
                .state(this::bridgeState);
        compiler = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "quest-speedrun-compiler");
            t.setDaemon(true);
            return t;
        });
        view = new PureGameView(api, client);
        port = new PureActionPort(api, msg -> {
            log("{}", msg);
            if (bridge != null) bridge.log(msg); // so incidents show the panel clicks
        });
        records.putAll(store.loadRecords());
        migrateConfigRecords();
        savedRecords = recordsJson();
        loadRoute();
        overlay = new SpeedrunOverlay(this);
        addOverlay(overlay);
        publish();
        SwingUtilities.invokeLater(() -> {
            sidePanel = new SpeedrunSidePanel(this);
            navButton = NavigationButton.builder()
                    .tooltip("Quest Speedrun")
                    .icon(SpeedrunSidePanel.icon())
                    .priority(6)
                    .panel(sidePanel)
                    .build();
            clientToolbar.addNavigation(navButton);
            clientToolbar.openPanel(navButton);
        });
        log("Started. Data folder: {}", store.dir());
    }

    @Override
    public void onLoop() {
        try {
            bridge.tick();
            if ((engine == null || !engine.isActive()) && config.quest() != loadedQuest) loadRoute();
            if (engine != null) {
                syncOptions();
                engine.tick(view, port);
                eatIfLow();
                drinkIfLow();
                if (!engine.isActive()) engine.updateReqs(view); // live checklist before Start
                afterTick();
                pollOfficialTime();
                checkIncident();
                status(engine.state() + (engine.currentStep() != null ? ": " + engine.currentStep().title() : ""));
            } else {
                status(loadError == null ? "Idle" : loadError);
            }
            publish();
        } catch (RuntimeException | Error ex) {
            if (bridge != null) bridge.error(ex);
            throw ex;
        }
    }

    /** Food routes carry (Vampyre Slayer's tuna); the engine never eats on its own. */
    private static final String[] FOODS = {"Tuna", "Lobster", "Swordfish", "Salmon", "Trout", "Shrimps", "Bread"};
    private static final int EAT_BELOW_PERCENT = 45;

    /** During a run (not a dry run), eats when HP is low: a fight such as Count Draynor can hit hard. */
    private void eatIfLow() {
        if (!engine.isActive() || engine.options().dryRun) return;
        int max = client.getRealSkillLevel(net.runelite.api.Skill.HITPOINTS);
        int hp = client.getBoostedSkillLevel(net.runelite.api.Skill.HITPOINTS);
        if (max <= 0 || hp * 100 >= max * EAT_BELOW_PERCENT || !api.inventory.canEat()) return;
        if (api.combat.eatIfBelow(EAT_BELOW_PERCENT, FOODS)) log("eating at {}/{} hp", hp, max);
    }

    private static final int DRINK_BELOW_ENERGY = 40;
    /** Below this energy a sip goes out while walking far from the step's target (no click is near). */
    private static final int DRINK_EARLY_BELOW_ENERGY = 60;
    /** Tiles from the step's target beyond which its click can't come within the drink's animation. */
    private static final int DRINK_FAR_TILES = 20;

    /** The engine is walking toward the active step's target and it is still more than DRINK_FAR_TILES away. */
    private boolean farFromStepTarget() {
        if (engine.state() != EngineState.PATHING) return false;
        Step s = engine.currentStep();
        if (s == null || s.action == null || s.action.tile() == null) return false;
        net.runelite.api.coords.WorldPoint me = api.player.realLocation();
        speedrun.core.model.Tile t = s.action.tile();
        if (me == null || me.getPlane() != t.plane) return false;
        return Math.max(Math.abs(me.getX() - t.x), Math.abs(me.getY() - t.y)) > DRINK_FAR_TILES;
    }
    private static final String[] ENERGY_POTIONS = {
            "Energy potion(1)", "Energy potion(2)", "Energy potion(3)", "Energy potion(4)"};
    private int lastDrinkTick = -100;
    /** The step an early sip (energy still above DRINK_BELOW_ENERGY) last went out in. */
    private int earlySipStep = -1;

    /**
     * During a run, sips an energy potion (smallest dose first) when run energy is low, at most once per
     * 3 ticks. Drinking doesn't stop a walk, so a long run (Vampyre Slayer's Lumbridge to the manor) keeps running.
     */
    private void drinkIfLow() {
        if (!engine.isActive() || engine.options().dryRun) return;
        int tick = client.getTickCount();
        if (tick - lastDrinkTick < 3) return;
        int energy = api.run.energy();
        // Sip early while far from the step's target: a sip at the moment the walk is cut for the step's
        // click holds that click behind the drink animation (the fountain's fish food lost 9t that way).
        // One early sip per step, so the doses last for the sips below DRINK_BELOW_ENERGY.
        boolean early = energy < DRINK_EARLY_BELOW_ENERGY && engine.stepIndex() != earlySipStep && farFromStepTarget();
        if (energy >= DRINK_BELOW_ENERGY && !early) return;
        for (String p : ENERGY_POTIONS) {
            if (!api.inventory.contains(p)) continue;
            if (api.inventory.interact(p, "Drink")) {
                lastDrinkTick = tick;
                if (energy >= DRINK_BELOW_ENERGY) earlySipStep = engine.stepIndex();
                log("drinking {} at {} energy", p, energy);
            }
            return;
        }
    }

    /** Game messages feed the CHAT condition (e.g. "... then die and float to the surface."). */
    @net.runelite.client.eventbus.Subscribe
    public void onChatMessage(net.runelite.api.events.ChatMessage e) {
        if (view == null) return;
        switch (e.getType()) {
            case GAMEMESSAGE:
            case SPAM:
            case ENGINE:
            case MESBOX:
                view.onMessage(Text.removeTags(e.getMessage()));
                break;
            default:
                break;
        }
    }

    @Override
    public void onStop() {
        // First: a crash incident then shows the engine as it failed, and the bridge's I/O thread
        // stops even if the cleanup below throws.
        flushHistory(); // a finished run's history line (and its review incident) before the bridge closes
        try {
            if (bridge != null) bridge.close();
        } catch (RuntimeException ex) {
            log("Claude Bridge close failed: {}", ex.toString());
        }
        if (engine != null && engine.isActive()) {
            engine.stop("script stopped");
            afterTick();
        }
        flushHistory();
        if (api.walker.isWalking()) api.walker.cancel();
        saveRecords();
        if (compiler != null) compiler.shutdownNow();
        if (store != null) store.close();
        NavigationButton nb = navButton;
        SpeedrunSidePanel sp = sidePanel;
        SwingUtilities.invokeLater(() -> {
            if (nb != null) clientToolbar.removeNavigation(nb);
            if (sp != null) sp.dispose();
        });
        log("Stopped");
    }

    // ================================================================ commands

    /** From the Swing thread: runs the command on the client thread. */
    void command(Cmd cmd) {
        clientThread.invokeLater(() -> {
            handle(cmd);
            publish();
        });
    }

    private void handle(Cmd cmd) {
        switch (cmd) {
            case START:
                startRun(false);
                break;
            case RESUME_FROM_STATE:
                startRun(true);
                break;
            case RESET:
                // Stop whatever runs, then a fresh attempt that resets the speedrun through the panel.
                if (engine != null && engine.isActive()) {
                    engine.stop("reset by user");
                    afterTick();
                }
                log("Reset: resetting the speedrun and starting again");
                startRun(false, true);
                break;
            case PAUSE_TOGGLE:
                if (engine == null) break;
                if (engine.isPaused()) engine.resume();
                else engine.pause("paused by user");
                break;
            case STOP:
                if (engine != null) {
                    boolean wasActive = engine.isActive();
                    engine.stop("stopped by user"); // also cancels a pending auto-reset restart
                    if (wasActive) afterTick();
                }
                break;
            case STEP_ONCE:
                if (engine != null) engine.stepOnce();
                break;
            case ADVANCE:
                if (engine != null) {
                    engine.manualAdvance(view);
                    afterTick();
                }
                break;
            case RELOAD_ROUTE:
                if (engine == null || !engine.isActive()) loadRoute();
                break;
            case SELF_TESTS:
                runSelfTests();
                break;
            case DUMP_CACHE:
                if (bridge != null) bridge.dumpCache();
                break;
            default:
                break;
        }
    }

    /** From the Swing thread: the quest dropdown. */
    void setQuest(QuestChoice q) {
        configManager.setConfiguration(SpeedrunConfig.GROUP, "quest", q);
        command(Cmd.RELOAD_ROUTE);
    }

    /** From the Swing thread: a panel toggle that mirrors a config option. */
    void setOption(String key, boolean value) {
        configManager.setConfiguration(SpeedrunConfig.GROUP, key, value);
    }

    private void startRun(boolean fromState) {
        startRun(fromState, false);
    }

    private void startRun(boolean fromState, boolean reset) {
        if (engine != null && engine.isActive()) {
            log("A run is already active: stop it first");
            return;
        }
        flushHistory();
        loadRoute(); // always start from the latest route file
        if (route == null || loadError != null) {
            log("Can't start: {}", loadError == null ? "no route" : loadError);
            return;
        }
        engine = newEngine();
        syncOptions();
        if (fromState) {
            int at = engine.resumeFromState(view);
            log("Resume from state: step {}/{}", Math.min(at + 1, engine.stepCount()), engine.stepCount());
        } else {
            engine.start(view, reset);
        }
        incidents.reset();
        clockWasRunning = false;
    }

    private Engine newEngine() {
        QuestInfo q = questInfo();
        RunRecords rec = records.computeIfAbsent(q.slug(), k -> new RunRecords());
        Engine e = new Engine(route, rec, new Engine.Options());
        e.setListener(new Engine.Listener() {
            @Override
            public void onLog(String line) {
                log("{}", line);
                if (bridge != null) bridge.log(line);
            }

            @Override
            public void onAlert(String text) {
                log("ALERT {}", text);
                if (config.notifyAlerts()) notifier.notify("Quest Speedrun: " + text);
            }
        });
        return e;
    }

    private void syncOptions() {
        Engine.Options o = engine.options();
        if (!engine.isActive()) o.dryRun = config.dryRun(); // dry run is fixed for an attempt
        o.autoReset = config.autoReset();
        o.warnBehind = config.warnBehind();
        o.setupBanking = config.setupBanking();
        if (!engine.isActive()) o.speedrunPanel = config.speedrunPanel(); // fixed for an attempt
    }

    /** Saves records on state changes and appends finished/abandoned attempts to the history. */
    private void afterTick() {
        if (engine.isRunning()) clockWasRunning = true;
        EngineState st = engine.rawState();
        if (st == prevState) return;
        if ((st == EngineState.FINISHED || st == EngineState.IDLE) && clockWasRunning) {
            // A finished speedrun waits (up to OFFICIAL_WAIT_TICKS) for the completion scroll's time.
            if (st == EngineState.FINISHED && engine.isLaunched() && !engine.options().dryRun) historyWait = OFFICIAL_WAIT_TICKS;
            else appendHistory(null);
            clockWasRunning = false;
        }
        prevState = st;
        saveRecords();
    }

    /** Finished speedrun: reads the completion scroll's time, then writes the history line. */
    private void pollOfficialTime() {
        if (historyWait < 0) return;
        String time = widgetText(InterfaceID.QuestscrollSpeedrun.TIME_TEXT);
        if (time == null && historyWait-- > 0) return;
        if (time != null) log("Official time: {} (best {})", time, widgetText(InterfaceID.QuestscrollSpeedrun.BEST_TEXT));
        else log("Official time: completion scroll not seen");
        historyWait = -1;
        appendHistory(time);
    }

    /** A history line still waiting for the official time is written now (a new run or a stop). */
    private void flushHistory() {
        if (historyWait < 0) return;
        historyWait = -1;
        appendHistory(null);
    }

    /** A visible widget's text without tags, or null. */
    private String widgetText(int componentId) {
        Widget w = client.getWidget(componentId);
        if (w == null || w.isHidden() || w.getText() == null) return null;
        String t = Text.removeTags(w.getText()).trim();
        return t.isEmpty() ? null : t;
    }

    private void appendHistory(String officialTime) {
        if (engine == null || engine.options().dryRun) return;
        PaceTracker p = engine.pace();
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("at", Instant.now().toString());
        h.put("quest", route.questName);
        h.put("routeVersion", route.routeVersion);
        h.put("result", engine.lastResult());
        h.put("finished", engine.rawState() == EngineState.FINISHED);
        int total = p.elapsed(engine.now());
        h.put("ticks", (long) total);
        h.put("diamond", engine.rawState() == EngineState.FINISHED && total <= route.diamondCutoffTicks);
        h.put("resumed", engine.isResumed());
        if (engine.isLaunched()) h.put("speedrunPanel", true);
        if (officialTime != null) h.put("officialTime", officialTime);
        List<Object> splits = new ArrayList<>();
        for (int k = 0; k < p.splitCount(); k++) splits.add(p.actual(k) < 0 ? null : (Object) (long) p.actual(k));
        h.put("splits", splits);
        List<Object> timeline = timeline();
        h.put("timeline", timeline);
        store.appendHistory(h);
        boolean finished = engine.rawState() == EngineState.FINISHED;
        // Not for runs a human slowed down (pauses, manual steps, failures): their gaps aren't the route's.
        if (finished && total > route.diamondCutoffTicks && !engine.isResumed() && engine.pauseCount() == 0
                && bridge != null) {
            // Missed Diamond: Claude reviews the run (timeline below) and tightens the route.
            Map<String, Object> review = bridgeState();
            review.put("totalTicks", (long) total);
            review.put("diamondTicks", (long) route.diamondCutoffTicks);
            review.put("officialTime", officialTime);
            review.put("splits", splits);
            review.put("timeline", timeline);
            bridge.incident("review", route.questName + " finished in " + total + "t, Diamond " + route.diamondCutoffTicks
                    + "t: " + (total - route.diamondCutoffTicks) + "t over" + (officialTime != null ? " (official " + officialTime + ")" : ""), review);
        }
    }

    /** Each step's ticks this attempt: total, until its action went out, dead (idle) ticks, run energy. */
    private List<Object> timeline() {
        List<Object> out = new ArrayList<>();
        for (Engine.StepTiming t : engine.stepTimings()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("step", t.stepId);
            long end = t.done >= 0 ? t.done : engine.now();
            m.put("ticks", end - t.entered);
            m.put("toAction", t.sent >= 0 ? (Object) (t.sent - t.entered) : null);
            m.put("dead", (long) t.deadTicks);
            m.put("energy", (long) t.energyAtStart);
            m.put("energyEnd", (long) t.energyAtEnd);
            m.put("runOff", (long) t.runOffTicks);
            out.add(m);
        }
        return out;
    }

    // ================================================================== routes

    /** Loads the selected quest's route: the user's compiled one first, else the bundled one. */
    private void loadRoute() {
        flushHistory(); // a finished run's line still waiting for the official time
        loadedQuest = config.quest();
        route = null;
        routeSource = null;
        loadError = null;
        engine = null;
        QuestInfo q = questInfo();
        if (q == null) {
            loadError = "Unknown quest";
            return;
        }
        String json = null;
        try {
            json = store.readUserRoute(q.slug());
            if (json != null) routeSource = "user";
        } catch (Exception e) {
            log("User route for {} unreadable: {}", q.name, e.getMessage());
        }
        if (json == null) {
            try (InputStream in = openResource(q.routeResource())) {
                if (in != null) {
                    json = Json.utf8(in.readAllBytes());
                    routeSource = "bundled";
                }
            } catch (Exception e) {
                loadError = "Bundled route unreadable: " + e.getMessage();
                return;
            }
        }
        if (json == null) {
            loadError = "No route for " + q.name + " yet: compile a guide below.";
            return;
        }
        try {
            route = RouteCodec.read(json);
        } catch (Exception e) {
            loadError = "Route unreadable: " + e.getMessage();
            route = null;
            return;
        }
        RouteValidator.Result v = RouteValidator.validate(route);
        for (String err : v.errors) log("route error: {}", err);
        if (!v.ok()) {
            loadError = v.errors.size() + " route error(s): " + v.errors.get(0);
            route = null;
            return;
        }
        engine = newEngine(); // idle: shows the route before Start
        engine.updateReqs(view);
        prevState = engine.rawState();
        log("Loaded {} route v{} ({}): {} splits, {} steps, {} warning(s)", route.questName, route.routeVersion,
                routeSource, route.splits.size(), route.stepCount(), v.warnings.size());
    }

    /**
     * From the Swing thread: compiles a guide page (URL or file) on a background thread, writes it
     * to the data folder's routes/, and reloads it when it's for the selected quest.
     */
    void compileGuide(String source, boolean isUrl) {
        String selected = questInfo() == null ? null : questInfo().name;
        compiler.execute(() -> {
            String text;
            Color colour = SpeedrunSidePanel.GREEN;
            try {
                String html;
                String src;
                if (isUrl) {
                    html = fetch(source);
                    src = source;
                } else {
                    Path f = Paths.get(source);
                    html = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
                    src = f.toUri().toString();
                }
                GuideParser.Result res = GuideParser.parse(html, src, null);
                if (QuestRegistry.find(res.route.questName) == null && selected != null) {
                    // The page doesn't name a registered quest: compile it for the selected one.
                    res = GuideParser.parse(html, src, selected);
                }
                Route r = res.route;
                r.source.put("compiledAt", Instant.now().toString());
                RouteValidator.Result v = RouteValidator.validate(r);
                QuestInfo q = QuestRegistry.find(r.questName);
                String slug = q != null ? q.slug() : QuestRegistry.slug(String.valueOf(r.questName));
                Path out = store.writeUserRoute(slug, RouteCodec.write(r) + "\n");
                int review = 0;
                for (speedrun.core.model.Step s : r.allSteps()) if (s.needsReview) review++;
                text = r.questName + ": " + r.splits.size() + " splits, " + r.stepCount() + " steps"
                        + (review > 0 ? ", " + review + " need review" : "")
                        + (v.ok() ? "" : ", " + v.errors.size() + " ERROR(S): " + v.errors.get(0))
                        + ". Saved " + out.getFileName() + ".";
                if (!v.ok()) colour = SpeedrunSidePanel.RED;
                else if (review > 0 || !v.warnings.isEmpty()) colour = SpeedrunSidePanel.YELLOW;
                List<String> notes = new ArrayList<>(res.messages);
                notes.addAll(v.errors);
                notes.addAll(v.warnings);
                clientThread.invokeLater(() -> {
                    log("Compiled guide -> {}", out);
                    for (String n : notes) log("  {}", n);
                    QuestInfo sel = questInfo();
                    if (sel != null && sel.slug().equals(slug) && (engine == null || !engine.isActive())) loadRoute();
                    publish();
                });
            } catch (Exception e) {
                text = "Compile failed: " + e.getMessage();
                colour = SpeedrunSidePanel.RED;
                String msg = text;
                clientThread.invokeLater(() -> log("{}", msg));
            }
            String t = text;
            Color c = colour;
            SwingUtilities.invokeLater(() -> {
                if (sidePanel != null) sidePanel.showCompileResult(t, c);
            });
        });
    }

    private static String fetch(String url) throws Exception {
        HttpClient c = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", "quest-route-compiler/1.0").GET().build();
        HttpResponse<String> resp = c.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() / 100 != 2) throw new IllegalStateException("HTTP " + resp.statusCode());
        return resp.body();
    }

    /** The script's guides/ folder (for the file chooser), or the data folder. */
    File guidesDir() {
        try {
            File f = resource("guides");
            if (f != null && f.isDirectory()) return f;
        } catch (Exception ignored) {
            // imported from GitHub: no local folder
        }
        return store.dir().toFile();
    }

    // ================================================================= records

    private String recordsJson() {
        Map<String, Object> all = new LinkedHashMap<>();
        for (Map.Entry<String, RunRecords> e : records.entrySet()) all.put(e.getKey(), e.getValue().toMap());
        return Json.write(all);
    }

    private void saveRecords() {
        String json = recordsJson();
        if (json.equals(savedRecords)) return;
        savedRecords = json;
        store.saveRecords(json);
    }

    /** v0.1 kept records in a hidden config key: move them to records.json once. */
    private void migrateConfigRecords() {
        String old = configManager.getConfiguration(SpeedrunConfig.GROUP, "records");
        if (old == null || old.trim().isEmpty() || old.trim().equals("{}")) return;
        try {
            Map<String, Object> all = Json.parseObject(old);
            for (Map.Entry<String, Object> e : all.entrySet()) {
                if (e.getValue() instanceof Map && !records.containsKey(e.getKey())) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) e.getValue();
                    records.put(e.getKey(), RunRecords.fromMap(m));
                }
            }
            store.saveRecords(recordsJson());
            configManager.unsetConfiguration(SpeedrunConfig.GROUP, "records");
            log("Moved old records from the config to records.json");
        } catch (Exception e) {
            log("Old config records unreadable: {}", e.getMessage());
        }
    }

    // ================================================================== tests

    private void runSelfTests() {
        TestRunner.Report r = SelfTests.run();
        for (String f : r.failures) log("FAIL {}", f);
        log("Self-tests: {}", r.summary());
    }

    // ================================================================ snapshot

    private void publish() {
        snapshot = UiSnapshot.of(this);
    }

    UiSnapshot snapshot() {
        return snapshot;
    }

    SpeedrunConfig config() {
        return config;
    }

    Engine engine() {
        return engine;
    }

    String loadError() {
        return loadError;
    }

    String routeSource() {
        return routeSource;
    }

    PureGameView view() {
        return view;
    }

    QuestInfo questInfo() {
        QuestChoice c = config.quest();
        return c == null ? null : c.info();
    }

    // ============================================================ Claude Bridge

    private void checkIncident() {
        IncidentWatch.Incident inc = incidents.check(engine);
        // Throttled by the bridge (one per trigger per 100 ticks): offered again next tick.
        // null extra: the bridge calls bridgeState() only after its throttle check.
        if (inc != null && bridge.incident(inc.trigger, inc.summary, null)) incidents.sent(inc);
    }

    /** Script context for Claude Bridge incidents and state queries (client thread). */
    private Map<String, Object> bridgeState() {
        Map<String, Object> m = new LinkedHashMap<>();
        QuestInfo q = questInfo();
        m.put("quest", route == null ? null : route.questName);
        m.put("routeSlug", q == null ? null : q.slug());
        m.put("routeSource", routeSource);
        m.put("guideFile", q == null ? null : "guides/" + q.slug() + ".html");
        m.put("loadError", loadError);
        m.put("speedrunWorld", view != null && view.speedrunWorld());
        m.put("currentSpeedrun", client.getVarbitValue(Engine.CURRENT_SPEEDRUN_VARBIT));
        if (engine != null) {
            Map<String, Object> en = new LinkedHashMap<>();
            en.put("state", String.valueOf(engine.state()));
            en.put("pausedReason", engine.pausedReason());
            en.put("actionStatus", engine.actionStatus());
            en.put("attempt", engine.attempt());
            en.put("stepIndex", engine.stepIndex());
            en.put("stepCount", engine.stepCount());
            en.put("ticksInStep", engine.ticksInStep());
            en.put("launched", engine.isLaunched());
            en.put("officialStart", engine.officialStart());
            m.put("engine", en);
            Step s = engine.currentStep();
            if (s != null && route != null) {
                m.put("step", RouteCodec.stepToMap(s));
                int split = engine.currentSplit();
                if (split >= 0 && split < route.splits.size()) m.put("split", route.splits.get(split).name);
            }
            m.put("engineLog", engine.recentLog(200));
        }
        return m;
    }

    /** The open dialogue for Claude Bridge (client thread); null when none is open. */
    private Map<String, Object> dialogueSnapshot() {
        if (!api.dialogue.isOpen()) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("speaker", api.dialogue.getSpeaker());
        m.put("text", api.dialogue.getText());
        m.put("optionsTitle", api.dialogue.getOptionsTitle());
        m.put("options", api.dialogue.hasOptions() ? api.dialogue.getOptions() : new ArrayList<String>());
        return m;
    }
}
