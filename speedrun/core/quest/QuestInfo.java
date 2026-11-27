package speedrun.core.quest;

import speedrun.core.timing.Ticks;

/** A registered speedrun quest with its Diamond Trophy cutoff. */
public final class QuestInfo {
    public final String name;
    public final String difficulty;
    public final String length;
    public final int diamondSeconds;
    public final int diamondTicks;

    public QuestInfo(String name, String difficulty, String length, int diamondSeconds, int diamondTicks) {
        this.name = name;
        this.difficulty = difficulty;
        this.length = length;
        this.diamondSeconds = diamondSeconds;
        this.diamondTicks = diamondTicks;
    }

    /** "cooks-assistant": the route file is routes/&lt;slug&gt;.json. */
    public String slug() {
        return QuestRegistry.slug(name);
    }

    public String routeResource() {
        return "routes/" + slug() + ".json";
    }

    /** "Cook's Assistant  \u25c6 1:45". */
    public String label() {
        return name + "  \u25c6 " + Ticks.clockOfSeconds(diamondSeconds);
    }
}
