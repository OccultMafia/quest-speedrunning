package speedrun.core.quest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** The quests this script knows, with their Diamond Trophy cutoffs (1 tick = 0.6 s). */
public final class QuestRegistry {
    private static final List<QuestInfo> QUESTS;

    static {
        List<QuestInfo> q = new ArrayList<>();
        q.add(new QuestInfo("X Marks the Spot", "Novice", "Very Short", 100, 167));
        q.add(new QuestInfo("Cook's Assistant", "Novice", "Very Short", 105, 175));
        q.add(new QuestInfo("Vampyre Slayer", "Intermediate", "Very Short", 170, 283));
        q.add(new QuestInfo("Ernest the Chicken", "Novice", "Very Short", 225, 375));
        q.add(new QuestInfo("Black Knights' Fortress", "Intermediate", "Very Short", 300, 500));
        q.add(new QuestInfo("Demon Slayer", "Novice", "Short", 450, 750));
        q.add(new QuestInfo("Prince Ali Rescue", "Novice", "Short", 570, 950));
        q.add(new QuestInfo("Below Ice Mountain", "Novice", "Short", 660, 1100));
        q.add(new QuestInfo("Temple of the Eye", "Intermediate", "Short", 810, 1350));
        q.add(new QuestInfo("Dragon Slayer I", "Experienced", "Medium", 960, 1600));
        q.add(new QuestInfo("A Taste of Hope", "Experienced", "Medium", 1260, 2100));
        q.add(new QuestInfo("Beneath Cursed Sands", "Master", "Medium", 1320, 2200));
        q.add(new QuestInfo("A Kingdom Divided", "Experienced", "Long", 2700, 4500));
        q.add(new QuestInfo("Sins of the Father", "Master", "Long", 2700, 4500));
        q.add(new QuestInfo("Dragon Slayer II", "Grandmaster", "Very Long", 3600, 6000));
        QUESTS = Collections.unmodifiableList(q);
    }

    private QuestRegistry() {
    }

    public static List<QuestInfo> all() {
        return QUESTS;
    }

    /** Exact name, slug or a loose match ("cooks assistant", "Dragon Slayer 1"). */
    public static QuestInfo find(String name) {
        if (name == null) return null;
        String want = slug(name);
        for (QuestInfo q : QUESTS) {
            if (q.slug().equals(want)) return q;
        }
        // Roman numeral / "1" variants and leading "the".
        String alt = want.replaceAll("-1$", "-i").replaceAll("-2$", "-ii").replaceAll("^the-", "");
        for (QuestInfo q : QUESTS) {
            if (q.slug().equals(alt)) return q;
        }
        // Text that contains a quest name (a guide's title "Cook's Assistant Diamond Speedrun Guide").
        QuestInfo best = null;
        for (QuestInfo q : QUESTS) {
            if (("-" + want + "-").contains("-" + q.slug() + "-")
                    && (best == null || q.slug().length() > best.slug().length())) {
                best = q;
            }
        }
        return best;
    }

    /** Lower-case, apostrophes dropped, other non-alphanumerics as single dashes. */
    public static String slug(String name) {
        String s = name.toLowerCase(Locale.ROOT).replace("'", "").replace("\u2019", "");
        s = s.replaceAll("[^a-z0-9]+", "-");
        return s.replaceAll("^-+|-+$", "");
    }
}
