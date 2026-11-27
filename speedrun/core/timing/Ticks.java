package speedrun.core.timing;

/** Tick and time arithmetic. One game tick is 600 ms. */
public final class Ticks {
    public static final int MS_PER_TICK = 600;

    private Ticks() {
    }

    /** Seconds to ticks, rounded to the nearest tick (100 s -> 167, 170 s -> 283). */
    public static int fromSeconds(double seconds) {
        return (int) Math.round(seconds * 1000.0 / MS_PER_TICK);
    }

    public static double toSeconds(long ticks) {
        return ticks * MS_PER_TICK / 1000.0;
    }

    /** "h:mm:ss" or "m:ss" (or "1:23.4" with tenths) to seconds; -1 when not a time. */
    public static double parseClock(String s) {
        if (s == null) return -1;
        String t = s.trim();
        if (!t.matches("\\d{1,2}(:\\d{1,2}){1,2}(\\.\\d+)?")) return -1;
        String[] p = t.split(":");
        double total = 0;
        for (String part : p) total = total * 60 + Double.parseDouble(part);
        return total;
    }

    /** m:ss (h:mm:ss over an hour) from ticks. */
    public static String clock(long ticks) {
        return clockSeconds(toSeconds(Math.abs(ticks)), false);
    }

    /** m:ss (h:mm:ss) from whole seconds, for cutoffs given in seconds (283t is 169.8s but 2:50). */
    public static String clockOfSeconds(long seconds) {
        return clockSeconds(Math.abs(seconds), false);
    }

    /** m:ss.t from ticks. */
    public static String clockTenths(long ticks) {
        return clockSeconds(toSeconds(Math.abs(ticks)), true);
    }

    private static String clockSeconds(double seconds, boolean tenths) {
        long tenthsTotal = Math.round(seconds * 10);
        long whole = tenthsTotal / 10;
        long h = whole / 3600;
        long m = (whole % 3600) / 60;
        long sec = whole % 60;
        StringBuilder b = new StringBuilder();
        if (h > 0) {
            b.append(h).append(':');
            if (m < 10) b.append('0');
        }
        b.append(m).append(':');
        if (sec < 10) b.append('0');
        b.append(sec);
        if (tenths) b.append('.').append(tenthsTotal % 10);
        return b.toString();
    }

    /** "+12t (+7.2s)" / "-3t (-1.8s)" / "\u00b10t". */
    public static String delta(long ticks) {
        if (ticks == 0) return "\u00b10t";
        String sign = ticks > 0 ? "+" : "-";
        double s = toSeconds(Math.abs(ticks));
        return sign + Math.abs(ticks) + "t (" + sign + trim(s) + "s)";
    }

    /** "+12t" / "-3t" / "\u00b10". */
    public static String deltaShort(long ticks) {
        if (ticks == 0) return "\u00b10";
        return (ticks > 0 ? "+" : "-") + Math.abs(ticks) + "t";
    }

    private static String trim(double d) {
        if (d == Math.rint(d)) return String.valueOf((long) d);
        return String.valueOf(Math.round(d * 10) / 10.0);
    }
}
