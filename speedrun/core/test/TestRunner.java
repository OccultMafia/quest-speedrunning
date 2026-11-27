package speedrun.core.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A tiny test harness with no dependencies (no JUnit in the client or the sandbox). Tests run
 * from the CLI tool ({@code tools/RouteTool.jtool test}) and from the script's "Run self-tests"
 * setting.
 */
public final class TestRunner {

    public interface Body {
        void run() throws Exception;
    }

    public static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public Failure(String message) {
            super(message);
        }
    }

    public static final class Report {
        public int passed;
        public final List<String> failures = new ArrayList<>();
        public final List<String> lines = new ArrayList<>();

        public boolean ok() {
            return failures.isEmpty();
        }

        public String summary() {
            return passed + " passed, " + failures.size() + " failed";
        }
    }

    private final Report report = new Report();
    private String group = "";

    public void group(String name) {
        group = name;
    }

    public void test(String name, Body body) {
        String full = group.isEmpty() ? name : group + " > " + name;
        try {
            body.run();
            report.passed++;
            report.lines.add("PASS " + full);
        } catch (Failure f) {
            report.failures.add(full + ": " + f.getMessage());
            report.lines.add("FAIL " + full + ": " + f.getMessage());
        } catch (Exception | Error e) {
            String where = e.getStackTrace().length > 0 ? " at " + e.getStackTrace()[0] : "";
            report.failures.add(full + ": " + e + where);
            report.lines.add("FAIL " + full + ": " + e + where);
        }
    }

    public Report report() {
        return report;
    }

    // ------------------------------------------------------------ assertions

    public static void eq(Object expected, Object actual, String what) {
        if (!Objects.equals(normalize(expected), normalize(actual))) {
            throw new Failure(what + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void ok(boolean condition, String what) {
        if (!condition) throw new Failure(what);
    }

    public static void contains(String haystack, String needle, String what) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new Failure(what + ": <" + haystack + "> does not contain <" + needle + ">");
        }
    }

    public static void anyContains(List<String> lines, String needle, String what) {
        for (String l : lines) if (l.contains(needle)) return;
        throw new Failure(what + ": no line contains <" + needle + "> in " + lines);
    }

    public static void throwsAny(Body body, String what) {
        try {
            body.run();
        } catch (Exception e) {
            return;
        }
        throw new Failure(what + ": expected an exception");
    }

    /** Integers and longs compare by value. */
    private static Object normalize(Object o) {
        if (o instanceof Integer || o instanceof Long || o instanceof Short) return ((Number) o).longValue();
        return o;
    }
}
