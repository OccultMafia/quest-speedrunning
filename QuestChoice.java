import speedrun.core.quest.QuestInfo;
import speedrun.core.quest.QuestRegistry;

/** The settings dropdown: one entry per registered quest, labelled with its Diamond time. */
public enum QuestChoice {
    X_MARKS_THE_SPOT("X Marks the Spot"),
    COOKS_ASSISTANT("Cook's Assistant"),
    VAMPYRE_SLAYER("Vampyre Slayer"),
    ERNEST_THE_CHICKEN("Ernest the Chicken"),
    BLACK_KNIGHTS_FORTRESS("Black Knights' Fortress"),
    DEMON_SLAYER("Demon Slayer"),
    PRINCE_ALI_RESCUE("Prince Ali Rescue"),
    BELOW_ICE_MOUNTAIN("Below Ice Mountain"),
    TEMPLE_OF_THE_EYE("Temple of the Eye"),
    DRAGON_SLAYER_I("Dragon Slayer I"),
    A_TASTE_OF_HOPE("A Taste of Hope"),
    BENEATH_CURSED_SANDS("Beneath Cursed Sands"),
    A_KINGDOM_DIVIDED("A Kingdom Divided"),
    SINS_OF_THE_FATHER("Sins of the Father"),
    DRAGON_SLAYER_II("Dragon Slayer II");

    private final String questName;

    QuestChoice(String questName) {
        this.questName = questName;
    }

    public QuestInfo info() {
        return QuestRegistry.find(questName);
    }

    @Override
    public String toString() {
        QuestInfo q = info();
        return q == null ? questName : q.label();
    }
}
