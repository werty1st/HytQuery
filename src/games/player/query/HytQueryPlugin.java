package games.player.query;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import java.io.IOException;
import java.util.logging.Level;
import javax.annotation.Nonnull;

public class HytQueryPlugin extends JavaPlugin {


    private MCStatusServer mcserver;

    public HytQueryPlugin(@Nonnull JavaPluginInit javaPluginInit) {
        super(javaPluginInit);
    }

    @Override
    protected void setup() {
        this.getLogger().at(Level.INFO).log("HytQuery plugin is setting up...");
        this.mcserver= new MCStatusServer(25565, this.getLogger());
        this.getLogger().at(Level.INFO).log("HytQuery setup complete!");

    }

    @Override
    protected void start() {
        this.getLogger().at(Level.INFO).log("HytQuery plugin is starting!");

        try {
            this.mcserver.start();
        } catch (IOException e) {
            this.getLogger().at(Level.SEVERE).log("MCStatusServer failed to start");
        }

        this.getLogger().at(Level.INFO).log("HytQuery started successfully!");
    }

    @Override
    protected void shutdown() {
        this.getLogger().at(Level.INFO).log("HytQuery plugin is shutting down...");
        if( this.mcserver != null) this.mcserver.stop();
    }


}
