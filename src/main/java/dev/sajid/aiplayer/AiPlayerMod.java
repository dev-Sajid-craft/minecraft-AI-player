package dev.sajid.aiplayer;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AiPlayerMod implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("MinecraftAIPlayer");
    private static volatile AiManager manager;

    @Override
    public void onInitialize() {
        AiConfig.load();
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> AiCommands.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            manager = new AiManager(server);
            manager.restore();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (manager != null) manager.tick();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (manager != null) manager.shutdown();
            manager = null;
        });
    }

    public static AiManager manager() {
        return manager;
    }

    public static boolean keepServerAwake() {
        AiManager m = manager;
        return AiConfig.get().keepServerAwake && m != null && m.hasBots();
    }
}
