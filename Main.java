import net.runelite.api.*;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.client.eventbus.Subscribe;
import org.pureapps.api.*;
import org.pureapps.api.scripts.*;

@ScriptManifest(name = "Quest Speedrunning", version = "1.0", description = "")
public class Main extends Script {

    @Override
    public void onStart() {
        log("Started");
    }

    // Runs on the client thread once per game tick: don't sleep here.
    @Override
    public void onLoop() {
        status("Idle");
    }

    @Override
    public void onStop() {
        log("Stopped");
    }
}
