package dev.sajid.aiplayer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class AiConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static AiConfig instance = new AiConfig();

    public int maxAiPlayers = 10;
    public boolean keepServerAwake = true;
    public boolean allowBlockBreaking = true;
    public boolean allowBuilding = true;
    public boolean fightBackAgainstPlayers = true;
    public int respawnDelaySeconds = 3;
    public int pathSearchLimit = 2500;
    public int scanRadius = 20;
    /** Names that are spawned automatically on every server start. */
    public List<String> autoSpawn = new ArrayList<>();

    public static AiConfig get() {
        return instance;
    }

    public static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("minecraft-ai-player.json");
        try {
            if (Files.exists(file)) {
                AiConfig loaded = GSON.fromJson(Files.readString(file), AiConfig.class);
                if (loaded != null) instance = loaded;
            }
            if (instance.autoSpawn == null) instance.autoSpawn = new ArrayList<>();
            instance.scanRadius = Math.clamp(instance.scanRadius, 8, 32);
            instance.pathSearchLimit = Math.clamp(instance.pathSearchLimit, 500, 20000);
            Files.writeString(file, GSON.toJson(instance));
        } catch (IOException | RuntimeException e) {
            AiPlayerMod.LOG.error("Could not load config, using previous values", e);
        }
    }
}
