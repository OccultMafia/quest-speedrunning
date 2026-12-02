import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

/**
 * Options. The run controls (Start, Pause, Stop, Step once, Advance, Resume from state) are
 * buttons on the Quest Speedrun side panel; the quest, Dry run and Auto-reset are shown there too
 * and write these same settings.
 */
@ConfigGroup(SpeedrunConfig.GROUP)
public interface SpeedrunConfig extends Config {
    String GROUP = "questspeedrun";

    @ConfigSection(name = "Run", description = "Run options", position = 0)
    String runSection = "run";

    @ConfigSection(name = "Canvas overlay", description = "Optional in-game overlay", position = 1, closedByDefault = true)
    String overlaySection = "panel";

    @ConfigItem(keyName = "quest", name = "Quest", description = "The quest to speedrun (Diamond target shown)",
            section = runSection, position = 0)
    default QuestChoice quest() {
        return QuestChoice.COOKS_ASSISTANT;
    }

    @ConfigItem(keyName = "dryRun", name = "Dry run", description = "Log every action instead of sending it",
            section = runSection, position = 1)
    default boolean dryRun() {
        return false;
    }

    @ConfigItem(keyName = "autoReset", name = "Auto-reset on missed Diamond",
            description = "Stop the attempt as soon as Diamond is mathematically out of reach",
            section = runSection, position = 2)
    default boolean autoReset() {
        return false;
    }

    @ConfigItem(keyName = "warnBehind", name = "Warn when behind pace", description = "Alert once when the run falls behind Diamond pace",
            section = runSection, position = 3)
    default boolean warnBehind() {
        return true;
    }

    @ConfigItem(keyName = "notify", name = "Desktop notifications", description = "Send alerts through RuneLite's notifier",
            section = runSection, position = 4)
    default boolean notifyAlerts() {
        return true;
    }

    @ConfigItem(keyName = "setupBanking", name = "Bank for missing items", description = "Withdraw missing requirements during setup",
            section = runSection, position = 5)
    default boolean setupBanking() {
        return true;
    }

    @ConfigItem(keyName = "speedrunPanel", name = "Use speedrun panel",
            description = "On a Quest Speedrunning world, set up and reset runs through the game's speedrun panel instead of banking",
            section = runSection, position = 6)
    default boolean speedrunPanel() {
        return true;
    }

    @ConfigItem(keyName = "showOverlay", name = "Show canvas overlay", description = "Also draw the compact panel on the game canvas",
            section = overlaySection, position = 0)
    default boolean showPanel() {
        return false;
    }

    @Range(min = 225, max = 250)
    @ConfigItem(keyName = "panelWidth", name = "Width", description = "Overlay width in pixels",
            section = overlaySection, position = 1)
    default int panelWidth() {
        return 240;
    }

    @Range(min = 3, max = 8)
    @ConfigItem(keyName = "splitRows", name = "Split rows", description = "Visible rows in the overlay's splits list",
            section = overlaySection, position = 2)
    default int splitRows() {
        return 5;
    }

    @Range(min = 0, max = 4)
    @ConfigItem(keyName = "logLines", name = "Log lines", description = "Lines in the overlay's log footer",
            section = overlaySection, position = 3)
    default int logLines() {
        return 4;
    }
}
