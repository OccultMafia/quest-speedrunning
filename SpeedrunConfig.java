import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;
import org.pureapps.api.ui.plugins.Divider;
import org.pureapps.api.ui.plugins.StartButton;

/**
 * The Scripter settings page: the panel's controls. Buttons marked "(flip)" act on every change,
 * on or off, so flip them once per press.
 */
@ConfigGroup("questspeedrun")
public interface SpeedrunConfig extends Config {

    @ConfigSection(name = "Run", description = "Quest and run controls", position = 0)
    String runSection = "run";

    @ConfigSection(name = "Options", description = "Run options", position = 1)
    String optionsSection = "options";

    @ConfigSection(name = "Panel", description = "The in-game side panel", position = 2)
    String panelSection = "panel";

    @ConfigItem(keyName = "quest", name = "Quest", description = "The quest to speedrun (Diamond target shown)",
            section = runSection, position = 0)
    default QuestChoice quest() {
        return QuestChoice.COOKS_ASSISTANT;
    }

    @StartButton
    @ConfigItem(keyName = "run", name = "Start / Stop", description = "Start: setup checks, then the clock. Stop: abort the attempt",
            section = runSection, position = 1)
    default boolean run() {
        return false;
    }

    @ConfigItem(keyName = "pause", name = "Pause", description = "Hold the bot (the game clock keeps running)",
            section = runSection, position = 2)
    default boolean pause() {
        return false;
    }

    @Divider("Manual controls")
    @ConfigItem(keyName = "stepOnce", name = "Step once (flip)", description = "Pause, then run one tick of step logic",
            section = runSection, position = 3)
    default boolean stepOnce() {
        return false;
    }

    @ConfigItem(keyName = "manualAdvance", name = "Manual advance (flip)",
            description = "Mark the active step done (after doing a MANUAL step yourself, or to skip one)",
            section = runSection, position = 4)
    default boolean manualAdvance() {
        return false;
    }

    @ConfigItem(keyName = "resumeFromState", name = "Resume from state (flip)",
            description = "Start at the first step the game state doesn't prove done (doesn't count for PB)",
            section = runSection, position = 5)
    default boolean resumeFromState() {
        return false;
    }

    @ConfigItem(keyName = "dryRun", name = "Dry run", description = "Log every action instead of sending it",
            section = optionsSection, position = 0)
    default boolean dryRun() {
        return false;
    }

    @ConfigItem(keyName = "autoReset", name = "Auto-reset on missed Diamond",
            description = "Stop the attempt as soon as Diamond is mathematically out of reach",
            section = optionsSection, position = 1)
    default boolean autoReset() {
        return false;
    }

    @ConfigItem(keyName = "warnBehind", name = "Warn when behind pace", description = "Notify once when the run falls behind Diamond pace",
            section = optionsSection, position = 2)
    default boolean warnBehind() {
        return true;
    }

    @ConfigItem(keyName = "notify", name = "Desktop notifications", description = "Send alerts through RuneLite's notifier",
            section = optionsSection, position = 3)
    default boolean notifyAlerts() {
        return true;
    }

    @ConfigItem(keyName = "setupBanking", name = "Bank for missing items", description = "Withdraw missing requirements during setup",
            section = optionsSection, position = 4)
    default boolean setupBanking() {
        return true;
    }

    @ConfigItem(keyName = "selfTests", name = "Run self-tests (flip)", description = "Run the core unit tests and log the result",
            section = optionsSection, position = 5)
    default boolean selfTests() {
        return false;
    }

    @ConfigItem(keyName = "showPanel", name = "Show panel", description = "Draw the speedrun side panel",
            section = panelSection, position = 0)
    default boolean showPanel() {
        return true;
    }

    @Range(min = 225, max = 250)
    @ConfigItem(keyName = "panelWidth", name = "Width", description = "Panel width in pixels",
            section = panelSection, position = 1)
    default int panelWidth() {
        return 240;
    }

    @Range(min = 3, max = 8)
    @ConfigItem(keyName = "splitRows", name = "Split rows", description = "Visible rows in the splits list",
            section = panelSection, position = 2)
    default int splitRows() {
        return 5;
    }

    @Range(min = 0, max = 4)
    @ConfigItem(keyName = "logLines", name = "Log lines", description = "Lines in the log footer",
            section = panelSection, position = 3)
    default int logLines() {
        return 4;
    }

    /** PB / SoB / attempt records per quest, as JSON. Written by the script. */
    @ConfigItem(keyName = "records", name = "", description = "", hidden = true)
    default String records() {
        return "{}";
    }

    @ConfigItem(keyName = "records", name = "", description = "", hidden = true)
    void setRecords(String json);
}
