import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import net.runelite.client.RuneLite;
import speedrun.core.json.Json;
import speedrun.core.timing.RunRecords;

/**
 * Files under ~/.runelite/pureapi/quest-speedrun/ (outside the script folder, so saving never
 * triggers the Scripter's hot reload):
 * <ul>
 *   <li>records.json: PB / SoB / attempts per quest slug</li>
 *   <li>history.jsonl: one line per finished or abandoned attempt</li>
 *   <li>routes/&lt;slug&gt;.json: routes compiled in the client (preferred over bundled ones)</li>
 * </ul>
 * Writes go to one background thread; reads are small and done where called.
 */
public final class DataStore {
    private final Path dir;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "quest-speedrun-io");
        t.setDaemon(true);
        return t;
    });
    private final Consumer<String> log;

    public DataStore(Consumer<String> log) {
        this.dir = new File(RuneLite.RUNELITE_DIR, "pureapi/quest-speedrun").toPath();
        this.log = log;
    }

    public Path dir() {
        return dir;
    }

    public Path routesDir() {
        return dir.resolve("routes");
    }

    public Path routeFile(String slug) {
        return routesDir().resolve(slug + ".json");
    }

    // --------------------------------------------------------------- records

    public Map<String, RunRecords> loadRecords() {
        Map<String, RunRecords> out = new LinkedHashMap<>();
        Path f = dir.resolve("records.json");
        if (!Files.exists(f)) return out;
        try {
            Map<String, Object> all = Json.parseObject(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
            for (Map.Entry<String, Object> e : all.entrySet()) {
                if (e.getValue() instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) e.getValue();
                    out.put(e.getKey(), RunRecords.fromMap(m));
                }
            }
        } catch (Exception e) {
            log.accept("records.json unreadable (" + e.getMessage() + "): starting fresh, old file kept as records.bad.json");
            try {
                Files.copy(f, dir.resolve("records.bad.json"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // nothing more to do
            }
        }
        return out;
    }

    /** Saves a JSON snapshot taken on the caller's thread. */
    public void saveRecords(String json) {
        io.execute(() -> {
            try {
                Files.createDirectories(dir);
                Path tmp = dir.resolve("records.json.tmp");
                Files.write(tmp, json.getBytes(StandardCharsets.UTF_8));
                Files.move(tmp, dir.resolve("records.json"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                log.accept("can't save records: " + e.getMessage());
            }
        });
    }

    public void appendHistory(Map<String, Object> entry) {
        String line = Json.writeCompact(entry) + "\n";
        io.execute(() -> {
            try {
                Files.createDirectories(dir);
                Files.write(dir.resolve("history.jsonl"), line.getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                log.accept("can't append history: " + e.getMessage());
            }
        });
    }

    // ---------------------------------------------------------------- routes

    /** A route compiled in the client, or null. */
    public String readUserRoute(String slug) throws IOException {
        Path f = routeFile(slug);
        if (!Files.exists(f)) return null;
        return new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
    }

    /** Writes a route (call from a background thread). */
    public Path writeUserRoute(String slug, String json) throws IOException {
        Files.createDirectories(routesDir());
        Path f = routeFile(slug);
        Files.write(f, json.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    public void runInBackground(Runnable r) {
        io.execute(r);
    }

    /** Finishes pending writes (up to 2 s) and stops the thread. */
    public void close() {
        io.shutdown();
        try {
            io.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
